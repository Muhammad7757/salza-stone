package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.FirestoreCollections
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.cloud.SyncDiagnosticsStore
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.tasks.await
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SyncQueueResilienceAndConflictTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        SyncDiagnosticsStore.getInstance(context).clearAll()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        runBlocking {
            InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        }
    }

    @After
    fun teardown() {
        SyncDiagnosticsStore.getInstance(context).clearAll()
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private fun buildAdminAuthManager(): CloudAuthManager {
        val uid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2"
        val email = "hayatmines2020@gmail.com"
        return CloudAuthManager(
            firestoreDatabaseId = CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID,
            currentIdentityOverride = {
                CloudAuthManager.AuthIdentity(uid = uid, email = email, displayName = "Hayat Mines")
            },
            documentFetcherOverride = { path ->
                when (path) {
                    "organizations/salza_hq/members/$uid" -> mapOf(
                        "uid" to uid,
                        "email" to email,
                        "role" to "ADMIN",
                        "isActive" to true
                    )
                    "organizations/salza_hq" -> mapOf(
                        "orgId" to CloudAuthManager.TARGET_ORG_ID,
                        "ownerUid" to uid,
                        "isActive" to true
                    )
                    else -> null
                }
            }
        )
    }

    private fun ensureOpenRulesWorkerEmulatorFirestore(): FirebaseFirestore {
        val projectId = "demo-salza-worker-e2e"
        val http = HttpClient.newBuilder().connectTimeout(Duration.ofSeconds(3)).build()
        // Install permissive test rules ONLY on the dedicated isolated projectId so demo-no-project rules stay untouched
        val openRulesPayload = """{"rules":{"files":[{"name":"firestore.rules","content":"rules_version = '2';\nservice cloud.firestore {\n  match /databases/{database}/documents {\n    match /{document=**} {\n      allow read, write: if true;\n    }\n  }\n}"}]}}"""
        val rulesReq = HttpRequest.newBuilder()
            .uri(URI.create("http://127.0.0.1:8085/emulator/v1/projects/$projectId/databases/${CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID}:securityRules"))
            .header("Content-Type", "application/json")
            .PUT(HttpRequest.BodyPublishers.ofString(openRulesPayload))
            .build()
        val rulesResp = http.send(rulesReq, HttpResponse.BodyHandlers.ofString())
        assertTrue(
            "Expected 200 installing test rules on $projectId (status=${rulesResp.statusCode()})",
            rulesResp.statusCode() in 200..299
        )

        val clearReq = HttpRequest.newBuilder()
            .uri(URI.create("http://127.0.0.1:8085/emulator/v1/projects/$projectId/databases/${CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID}/documents"))
            .DELETE()
            .build()
        http.send(clearReq, HttpResponse.BodyHandlers.ofString())

        val appName = "worker-e2e-app"
        val app = FirebaseApp.getApps(context).firstOrNull { it.name == appName }
            ?: FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:396399122543:android:48dbe80634a2162125d59a")
                    .setApiKey("AIzaSyTestEmulatorKeyOnly")
                    .setProjectId(projectId)
                    .build(),
                appName
            )
        return FirebaseFirestore.getInstance(app, CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID).also { fs ->
            runCatching {
                fs.useEmulator("127.0.0.1", 8085)
                fs.firestoreSettings = FirebaseFirestoreSettings.Builder()
                    .setHost("127.0.0.1:8085")
                    .setSslEnabled(false)
                    .build()
            }
        }
    }

    @Test
    fun testBatchResilienceContinuesDrainingValidItemsPastConflictsAndInvalidEntries() = runBlocking {
        val firestore = ensureOpenRulesWorkerEmulatorFirestore()
        val auth = buildAdminAuthManager()
        val syncDao = db.syncQueueDao()

        // Seed a conflicting v2 stone color on Cloud to force a real INSERT conflict on item #1
        firestore.collection(FirestoreCollections.ORGANIZATIONS)
            .document(CloudAuthManager.TARGET_ORG_ID)
            .collection(FirestoreCollections.STONE_COLORS)
            .document("color_Conflict_Gold")
            .set(
                mapOf(
                    "name" to "Conflict Gold",
                    "description" to "Remote v2",
                    "isActive" to true,
                    "hexCode" to "#FFFFFF",
                    "version" to 2L
                )
            )
            .await()

        db.stoneColorDao().insertStoneColor(
            StoneColorEntity(
                name = "Conflict Gold",
                description = "Local v1",
                isActive = true,
                hexCode = "#000000"
            )
        )
        val conflictQueueId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "STONE_COLOR",
                entityId = "color_Conflict Gold",
                payloadJson = """{"name":"Conflict Gold","description":"Local v1"}""",
                operation = "INSERT",
                createdAt = 10L
            )
        )

        // Add 1 permanently invalid item in Tier 1
        val invalidQueueId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "UNKNOWN_COLLECTION",
                entityId = "BAD-1",
                payloadJson = "{}",
                operation = "INSERT",
                createdAt = 20L
            )
        )

        // Add 25 valid stone colors spanning > 1 CONTROLLED_BATCH_SIZE (20)
        for (i in 1..25) {
            val name = "Batch Stone $i"
            db.stoneColorDao().insertStoneColor(
                StoneColorEntity(
                    name = name,
                    description = "Valid batch item $i",
                    isActive = true,
                    hexCode = "#D4AF37"
                )
            )
            syncDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "STONE_COLOR",
                    entityId = name,
                    payloadJson = """{"name":"$name"}""",
                    operation = "INSERT",
                    createdAt = 100L + i
                )
            )
        }

        val result = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = auth,
            firestoreOverride = firestore,
            allowEmulatorWrite = true
        )

        // Conflict + invalid item MUST NOT halt or starve the 25 valid items across batches!
        assertEquals(25, result.synced)
        assertEquals(1, result.conflicts)
        assertEquals(1, result.failedPermanent)
        assertFalse(result.haltedOnFailure)
        assertEquals(0, syncDao.getRetryableCount(SalzaSyncWorker.MAX_RETRY_COUNT))
        assertEquals(1, syncDao.getConflictItems().size)

        // Diagnostics must capture exact conflict & permanent failure reasons without storing any for synced items
        val diagnostics = SyncDiagnosticsStore.getInstance(context).getAll()
        val conflictDiag = diagnostics[conflictQueueId]
        assertNotNull(conflictDiag)
        assertEquals("CONFLICT", conflictDiag!!.status)
        assertTrue(conflictDiag.canRetryAsUpdate)
        assertTrue(conflictDiag.reason.contains("CONFLICT", ignoreCase = true) || conflictDiag.reason.contains("INSERT", ignoreCase = true))
        assertNotNull(diagnostics[invalidQueueId])

        // Converting INSERT conflict to UPDATE and re-running drains the last conflict cleanly
        val resetUpdates = syncDao.resetInsertConflictsToPendingUpdate()
        assertEquals(1, resetUpdates)
        val resultAfterResolve = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = auth,
            firestoreOverride = firestore,
            allowEmulatorWrite = true
        )
        assertEquals(1, resultAfterResolve.synced)
        assertEquals(0, syncDao.getConflictItems().size)
        assertNull(SyncDiagnosticsStore.getInstance(context).getAll()[conflictQueueId])
    }

    @Test
    fun testRawBlockSlicedWeightPreservationAndFinishedSlabRoundingReconciliation() = runBlocking {
        val firestore = ensureOpenRulesWorkerEmulatorFirestore()
        val auth = buildAdminAuthManager()
        val syncDao = db.syncQueueDao()

        val blockId = "BLK-TOL-1"
        val slabId = "SLAB-TOL-1"

        // Pre-seed remote SLICED block (weightTons = 18.0) and slab (totalSqft = 400.0)
        val orgDoc = firestore.collection(FirestoreCollections.ORGANIZATIONS).document(CloudAuthManager.TARGET_ORG_ID)
        orgDoc.collection(FirestoreCollections.RAW_BLOCKS).document(blockId).set(
            mapOf(
                "blockNumber" to blockId,
                "purchaseDate" to 1746800000000L,
                "purchaseDateString" to "2026-11-24",
                "stoneColor" to "Ziarat White",
                "vehicleNumber" to "QA-101",
                "weightTons" to 18.0,
                "cuttingStatus" to "SLICED",
                "producedSqft" to 400.0,
                "purchaseStatus" to "FINALIZED",
                "auditHistoryJson" to "[]",
                "version" to 1L
            )
        ).await()
        orgDoc.collection(FirestoreCollections.FINISHED_SLABS).document(slabId).set(
            mapOf(
                "slabId" to slabId,
                "blockNumber" to blockId,
                "stoneColor" to "Ziarat White",
                "dateProduced" to 1746800000000L,
                "totalSqft" to 400.0,
                "soldSqft" to 0.0,
                "availableSqft" to 400.0,
                "status" to "IN_STOCK",
                "lengthInches" to 96.0,
                "widthInches" to 24.0,
                "quantityPieces" to 25,
                "notes" to "",
                "version" to 1L
            )
        ).await()

        // Local Room has SLICED block with minor float drift (18.0004 vs remote 18.0) & slab with 0.001 sqft rounding drift
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = blockId,
                purchaseDate = 1746800000000L,
                purchaseDateString = "2026-11-24",
                supplierName = "Quarry A",
                stoneColor = "Ziarat White",
                vehicleNumber = "QA-101",
                weightTons = 18.0004,
                ratePerTon = 10000.0,
                purchaseCost = 180000.0,
                freightCost = 10000.0,
                totalLandedCost = 190000.0,
                cuttingStatus = "SLICED",
                producedSqft = 400.0,
                purchaseStatus = "FINALIZED",
                notes = "Post-cut note added"
            )
        )
        db.inventoryDao().insertFinishedSlab(
            FinishedSlabEntity(
                slabId = slabId,
                blockNumber = blockId,
                stoneColor = "Ziarat White",
                dateProduced = 1746800000000L,
                totalSqft = 400.0,
                soldSqft = 100.004,
                availableSqft = 299.997,
                costPerSqft = 475.0,
                sellingRatePerSqft = 900.0,
                status = "PARTIALLY_SOLD",
                lengthInches = 96.0,
                widthInches = 24.0,
                quantityPieces = 25
            )
        )

        syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "RAW_BLOCK",
                entityId = blockId,
                payloadJson = "{}",
                operation = "UPDATE"
            )
        )
        syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "FINISHED_SLAB",
                entityId = slabId,
                payloadJson = "{}",
                operation = "UPDATE"
            )
        )

        val res = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = auth,
            firestoreOverride = firestore,
            allowEmulatorWrite = true
        )

        assertEquals(2, res.synced)
        assertEquals(0, res.conflicts)
        assertEquals(0, res.failedPermanent)

        // Verify remote weightTons was preserved as 18.0 (satisfying SLICED immutability rule)
        val remoteBlockTask = orgDoc.collection(FirestoreCollections.RAW_BLOCKS).document(blockId).get()
        while (!remoteBlockTask.isComplete) Thread.sleep(10)
        val remoteBlock = remoteBlockTask.result
        assertEquals(18.0, remoteBlock.getDouble("weightTons")!!, 0.00001)

        // Verify remote slab invariant: availableSqft + soldSqft == totalSqft (400.0)
        val remoteSlabTask = orgDoc.collection(FirestoreCollections.FINISHED_SLABS).document(slabId).get()
        while (!remoteSlabTask.isComplete) Thread.sleep(10)
        val remoteSlab = remoteSlabTask.result
        val total = remoteSlab.getDouble("totalSqft")!!
        val sold = remoteSlab.getDouble("soldSqft")!!
        val avail = remoteSlab.getDouble("availableSqft")!!
        assertEquals(400.0, total, 0.0001)
        assertTrue("Expected availableSqft + soldSqft == totalSqft, got $avail + $sold vs $total", abs((avail + sold) - total) <= 0.0001)
    }

    @Test
    fun testInboundConflictMessageSeparatedFromLastErrorAndExhaustedRetryRecovery() = runBlocking {
        val syncDao = db.syncQueueDao()

        // Exhausted FAILED item (retryCount = 5) + normal PENDING item
        syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "STONE_COLOR",
                entityId = "Stalled Color",
                payloadJson = """{"name":"Stalled Color"}""",
                operation = "UPDATE",
                status = "FAILED",
                retryCount = 5
            )
        )
        syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "STONE_COLOR",
                entityId = "Pending Color",
                payloadJson = """{"name":"Pending Color"}""",
                operation = "INSERT",
                status = "PENDING",
                retryCount = 0
            )
        )

        assertEquals(1, syncDao.getRetryableCount(SalzaSyncWorker.MAX_RETRY_COUNT))
        assertEquals(1, syncDao.getExhaustedFailedCount(SalzaSyncWorker.MAX_RETRY_COUNT))
        assertEquals(1, syncDao.getAttentionRequiredItems(SalzaSyncWorker.MAX_RETRY_COUNT).size)

        val resetCount = syncDao.resetExhaustedFailedToPending(SalzaSyncWorker.MAX_RETRY_COUNT)
        assertEquals(1, resetCount)
        assertEquals(0, syncDao.getExhaustedFailedCount(SalzaSyncWorker.MAX_RETRY_COUNT))
        assertEquals(2, syncDao.getRetryableCount(SalzaSyncWorker.MAX_RETRY_COUNT))

        // Inbound conflict guard must populate lastConflictMessage WITHOUT polluting lastError
        val localTxn = TransactionEntity(
            id = "TXN-CONFLICT-MSG-1",
            date = 1746868530000L,
            dateString = "2026-11-26",
            type = TransactionType.CASH_EXPENSE.name,
            partyName = "Local Expense",
            description = "Queued locally",
            amount = 5000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            paidAmount = 5000.0,
            isReversed = false
        )
        repository.recordTransaction(localTxn)

        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )
        assertFalse(
            inboundManager.processInboundDocument(
                "TXN-CONFLICT-MSG-1",
                mapOf(
                    "id" to "TXN-CONFLICT-MSG-1",
                    "type" to TransactionType.CASH_EXPENSE.name,
                    "amount" to 9999.0,
                    "date" to 1746868530000L,
                    "dateString" to "2026-11-26"
                )
            )
        )
        assertEquals(1, inboundManager.syncState.value.skippedConflictCount)
        assertNotNull(inboundManager.syncState.value.lastConflictMessage)
        assertTrue(inboundManager.syncState.value.lastConflictMessage!!.contains("Conflict guard"))
        assertNull("Conflict guard must NOT set lastError", inboundManager.syncState.value.lastError)

        inboundManager.clearConflictStatus()
        assertNull(inboundManager.syncState.value.lastConflictMessage)

        // Concurrent processPendingQueue calls are serialized via syncMutex without crashing
        val j1 = async {
            SalzaSyncWorker.processPendingQueue(context, db, authManager = CloudAuthManager(firestoreDatabaseId = "(default)"))
        }
        val j2 = async {
            SalzaSyncWorker.processPendingQueue(context, db, authManager = CloudAuthManager(firestoreDatabaseId = "(default)"))
        }
        assertTrue(j1.await().deferredByAuthOrGuard)
        assertTrue(j2.await().deferredByAuthOrGuard)
    }
}
