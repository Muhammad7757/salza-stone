package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.Configuration
import androidx.work.WorkInfo
import androidx.work.WorkManager
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.FirestoreCollections
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.cloud.SalzaSyncScheduler
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class LiveSyncEndToEndSafetyTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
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
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private fun buildAuthManager(
        uid: String?,
        email: String?,
        role: String? = "ADMIN",
        isActive: Boolean = true,
        orgActive: Boolean = true,
        orgDocId: String = CloudAuthManager.TARGET_ORG_ID,
        ownerUid: String = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
        databaseId: String = CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID
    ): CloudAuthManager {
        val identity = uid?.let {
            CloudAuthManager.AuthIdentity(uid = it, email = email, displayName = "Hayat Mines")
        }
        return CloudAuthManager(
            firestoreDatabaseId = databaseId,
            currentIdentityOverride = { identity },
            documentFetcherOverride = { path ->
                when (path) {
                    "organizations/salza_hq/members/$uid" -> if (uid != null) {
                        mapOf(
                            "uid" to uid,
                            "email" to email,
                            "role" to role,
                            "isActive" to isActive,
                            "displayName" to "Hayat Mines"
                        )
                    } else null
                    "organizations/salza_hq" -> mapOf(
                        "orgId" to orgDocId,
                        "ownerUid" to ownerUid,
                        "isActive" to orgActive
                    )
                    else -> null
                }
            }
        )
    }

    private fun ensureEmulatorFirestore(): FirebaseFirestore {
        if (FirebaseApp.getApps(context).isEmpty()) {
            FirebaseApp.initializeApp(
                context,
                FirebaseOptions.Builder()
                    .setApplicationId("1:396399122543:android:48dbe80634a2162125d59a")
                    .setApiKey("AIzaSyTestEmulatorKeyOnly")
                    .setProjectId("demo-no-project")
                    .build()
            )
        }
        val dbId = context.getString(R.string.firestore_database_id)
        return FirebaseFirestore.getInstance(dbId).also { fs ->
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
    fun testGoogleAuthMembershipDatabaseAndRoleVerification() = runBlocking {
        // 1. Verified Root Owner ADMIN on exact named database passes all gates
        val rootOwnerAuth = buildAuthManager(
            uid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
            email = "hayatmines2020@gmail.com",
            role = "ADMIN"
        )
        val rootResult = rootOwnerAuth.verifyCurrentUserMembership()
        assertEquals(CloudAuthManager.MembershipStatus.MEMBERSHIP_VERIFIED, rootResult.status)
        assertTrue(rootResult.isAuthorized)
        assertTrue(rootResult.isAdminAuthorized)
        assertTrue(rootResult.isRootOwner)
        assertTrue(rootResult.isExpectedDatabase)
        assertTrue(rootOwnerAuth.isVerifiedAdmin(rootResult))
        assertEquals(CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID, rootResult.firestoreDatabaseId)

        // 2. "(default)" database must be strictly refused even for ADMIN
        val defaultDbAuth = buildAuthManager(
            uid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
            email = "hayatmines2020@gmail.com",
            role = "ADMIN",
            databaseId = "(default)"
        )
        val defaultDbResult = defaultDbAuth.verifyCurrentUserMembership()
        assertEquals(CloudAuthManager.MembershipStatus.DENIED, defaultDbResult.status)
        assertFalse(defaultDbResult.isAuthorized)
        assertFalse(defaultDbAuth.isVerifiedAdmin(defaultDbResult))

        // 3. Wrong named DB ID must be refused
        val wrongDbAuth = buildAuthManager(
            uid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
            email = "hayatmines2020@gmail.com",
            role = "ADMIN",
            databaseId = "some-other-firestore-db"
        )
        val wrongDbResult = wrongDbAuth.verifyCurrentUserMembership()
        assertEquals(CloudAuthManager.MembershipStatus.DENIED, wrongDbResult.status)
        assertFalse(wrongDbResult.isAuthorized)

        // 4. Inactive organization must reject ADMIN, MANAGER, and STAFF equally
        for (role in listOf("ADMIN", "MANAGER", "STAFF")) {
            val inactiveOrgAuth = buildAuthManager(
                uid = "uid_$role",
                email = "$role@salzastone.com",
                role = role,
                orgActive = false
            )
            val res = inactiveOrgAuth.verifyCurrentUserMembership()
            assertEquals("Inactive org must deny $role", CloudAuthManager.MembershipStatus.DENIED, res.status)
            assertFalse(res.isAuthorized)
        }

        // 5. Organization orgId mismatch rejects membership
        val mismatchOrgAuth = buildAuthManager(
            uid = "mgr_uid",
            email = "mgr@salzastone.com",
            role = "MANAGER",
            orgDocId = "wrong_org"
        )
        val mismatchRes = mismatchOrgAuth.verifyCurrentUserMembership()
        assertEquals(CloudAuthManager.MembershipStatus.DENIED, mismatchRes.status)
        assertFalse(mismatchRes.isAuthorized)

        // 6. MANAGER is authorized for inbound financial reads but NOT outbound ADMIN sync
        val managerAuth = buildAuthManager(
            uid = "mgr_uid",
            email = "mgr@salzastone.com",
            role = "MANAGER"
        )
        val managerRes = managerAuth.verifyCurrentUserMembership()
        assertTrue(managerRes.isAuthorized)
        assertTrue(managerAuth.canModifyFinancials(managerRes))
        assertFalse(managerAuth.isVerifiedAdmin(managerRes))

        // 7. Outbound worker must defer cleanly (not crash or burn retries) if wrong DB or non-ADMIN
        val wrongDbWorkerResult = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = wrongDbAuth,
            firestoreOverride = ensureEmulatorFirestore(),
            allowEmulatorWrite = true
        )
        assertTrue(wrongDbWorkerResult.deferredByAuthOrGuard)
        assertEquals(0, wrongDbWorkerResult.attempted)
    }

    @Test
    fun testOutbound782QueueCoalescingOrderingAndStoneColorDocIds() = runBlocking {
        val syncDao = db.syncQueueDao()

        // Enqueue 782 items simulating pending production backlog with repeated edits & causal dependencies
        val insertedIds = mutableListOf<Long>()
        // Reversal intentionally inserted BEFORE target txn to verify causal reordering puts REV-* last
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "REV-TXN-CAUSAL-1",
                payloadJson = """{"id":"REV-TXN-CAUSAL-1","type":"SALE","date":1746000500000,"amount":50000,"isReversed":true,"reversalOfTxnId":"TXN-CAUSAL-1"}""",
                operation = "INSERT",
                createdAt = 100L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "AUDIT_LOG",
                entityId = "log_early",
                payloadJson = """{"action":"TRANSACTION_POSTED","details":"test"}""",
                operation = "INSERT",
                createdAt = 110L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-CAUSAL-1",
                payloadJson = """{"id":"TXN-CAUSAL-1","type":"SALE","date":1746000300000,"amount":50000,"isReversed":false}""",
                operation = "INSERT",
                createdAt = 200L
            )
        )
        // Mixed INSERT then UPDATE for the same transaction -> coalesced group must keep UPDATE
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-CAUSAL-1",
                payloadJson = """{"id":"TXN-CAUSAL-1","type":"SALE","date":1746000300000,"amount":50000,"paidAmount":50000,"isReversed":false}""",
                operation = "UPDATE",
                createdAt = 201L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-FREIGHT-1",
                payloadJson = """{"id":"TXN-FREIGHT-1","type":"FREIGHT","date":1746000200000,"amount":8000,"isReversed":false}""",
                operation = "INSERT",
                createdAt = 300L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-PURCH-1",
                payloadJson = """{"id":"TXN-PURCH-1","type":"PURCHASE","date":1746000100000,"amount":120000,"isReversed":false}""",
                operation = "INSERT",
                createdAt = 400L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "STONE_COLOR",
                entityId = "Red Fantasy",
                payloadJson = """{"name":"Red Fantasy","description":"Normalized","isActive":true}""",
                operation = "INSERT",
                createdAt = 500L
            )
        )
        insertedIds += syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "STONE_COLOR",
                entityId = "color_Red Fantasy",
                payloadJson = """{"name":"Red Fantasy","description":"Updated desc","isActive":true}""",
                operation = "UPDATE",
                createdAt = 510L
            )
        )

        // Pad remaining entries to reach exact 782 items across inventory/transactions/journal lines
        var idx = 0
        while (insertedIds.size < 782) {
            val logicalNum = idx % 190
            val type = when (idx % 4) {
                0 -> "RAW_BLOCK"
                1 -> "RAW_BLOCK_FINANCIAL"
                2 -> "TRANSACTION"
                else -> "JOURNAL_LINE"
            }
            val entityId = when (type) {
                "JOURNAL_LINE" -> "JL-$idx"
                "TRANSACTION" -> "TXN-BULK-$logicalNum"
                else -> "BLK-BULK-$logicalNum"
            }
            val op = if (idx >= 380 && type != "JOURNAL_LINE") "UPDATE" else "INSERT"
            insertedIds += syncDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = type,
                    entityId = entityId,
                    payloadJson = """{"id":"$entityId","type":"CASH_EXPENSE","date":1746000000000,"amount":1000.0}""",
                    operation = op,
                    createdAt = 1000L + idx
                )
            )
            idx++
        }

        assertEquals(782, syncDao.getRetryableCount(SalzaSyncWorker.MAX_RETRY_COUNT))
        val retryable = syncDao.getRetryableItems(SalzaSyncWorker.MAX_RETRY_COUNT)
        assertEquals(782, retryable.size)

        val groups = SalzaSyncWorker.coalesceQueueItems(retryable)
        assertTrue("Coalescing must reduce duplicate 782 backlog significantly", groups.size < 782)

        // Check STONE_COLORS doc ID matches CloudMigrationDryRunEngine ("color_Red_Fantasy") & coalesced both entries
        val colorGroups = groups.filter { it.collectionName == FirestoreCollections.STONE_COLORS }
        assertEquals(1, colorGroups.size)
        assertEquals(
            CloudMigrationDryRunEngine.sanitizeFirestoreDocId("color_Red Fantasy"),
            colorGroups.first().canonicalDocId
        )
        assertEquals("UPDATE", colorGroups.first().primaryItem.operation)
        assertEquals(1, colorGroups.first().supersededIds.size)

        // Check Tier 1 -> 2 -> 3 -> 4 order is strictly monotonic
        val tiers = groups.map { SalzaSyncWorker.collectionTier(it.collectionName) }
        assertEquals(tiers.sorted(), tiers)

        // Check causal transaction ordering: PURCHASE before FREIGHT before SALE before REV-*
        val txnDocIds = groups
            .filter { it.collectionName == FirestoreCollections.TRANSACTIONS }
            .map { it.canonicalDocId }
        assertTrue(txnDocIds.indexOf("TXN-PURCH-1") < txnDocIds.indexOf("TXN-FREIGHT-1"))
        assertTrue(txnDocIds.indexOf("TXN-FREIGHT-1") < txnDocIds.indexOf("TXN-CAUSAL-1"))
        assertTrue(txnDocIds.indexOf("TXN-CAUSAL-1") < txnDocIds.indexOf("REV-TXN-CAUSAL-1"))

        // Batch markManySynced marks superseded items without leaving orphans
        val batchSuperseded = colorGroups.first().supersededIds
        syncDao.markManySynced(batchSuperseded)
        assertEquals(782 - batchSuperseded.size, syncDao.getRetryableCount(SalzaSyncWorker.MAX_RETRY_COUNT))
    }

    @Test
    fun testInboundConflictProtectionPreservesUnsyncedLocalChangesAndPreventsEchoLoops() = runBlocking {
        // Seed slab and local pending transaction via repository (places TRANSACTION + FINISHED_SLAB into sync_queue)
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-CONF-1",
                purchaseDate = 1746800000000L,
                purchaseDateString = "2026-11-25",
                supplierName = "Quetta Quarry",
                stoneColor = "Ziarat White",
                vehicleNumber = "QA-500",
                weightTons = 12.0,
                ratePerTon = 10000.0,
                purchaseCost = 120000.0,
                freightCost = 10000.0,
                totalLandedCost = 130000.0,
                cuttingStatus = "SLICED"
            )
        )
        db.inventoryDao().insertFinishedSlab(
            FinishedSlabEntity(
                slabId = "SLAB-CONF-1",
                blockNumber = "BLK-CONF-1",
                stoneColor = "Ziarat White",
                dateProduced = 1746800000000L,
                totalSqft = 100.0,
                soldSqft = 0.0,
                availableSqft = 100.0,
                costPerSqft = 1300.0,
                sellingRatePerSqft = 2200.0,
                status = "IN_STOCK",
                lengthInches = 72.0,
                widthInches = 24.0,
                quantityPieces = 5
            )
        )

        val localTxn = TransactionEntity(
            id = "TXN-LOCAL-EDIT-1",
            date = 1746868530000L,
            dateString = "2026-11-26",
            type = TransactionType.CASH_EXPENSE.name,
            partyName = "Local Yard Fuel",
            description = "Offline local edit pending upload",
            amount = 25000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            paidAmount = 25000.0,
            notes = "Local Room v6 truth",
            createdAt = 1746868530000L,
            isReversed = false,
            paymentStatus = "PAID",
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(localTxn)

        assertTrue(
            "Local edit must be queued in sync_queue",
            db.syncQueueDao().getUnsyncedItemsForEntity(listOf("TRANSACTION"), "TXN-LOCAL-EDIT-1").isNotEmpty()
        )

        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        // 1. Conflicting remote update for the same unsynced transaction must be blocked
        val conflictingRemoteDoc = mapOf<String, Any?>(
            "id" to "TXN-LOCAL-EDIT-1",
            "date" to 1746868530000L,
            "dateString" to "2026-11-26",
            "type" to TransactionType.CASH_EXPENSE.name,
            "partyName" to "Remote Overwrite",
            "description" to "Conflicting Web Edit",
            "amount" to 99000.0,
            "paymentMethod" to "Cash",
            "cashAccountId" to "acc_cash_muhammad",
            "paidAmount" to 99000.0,
            "notes" to "Should NOT overwrite local",
            "isReversed" to false
        )
        assertFalse(inboundManager.processInboundDocument("TXN-LOCAL-EDIT-1", conflictingRemoteDoc))
        assertEquals(1, inboundManager.syncState.value.skippedConflictCount)
        assertEquals(25000.0, db.transactionDao().getTransactionById("TXN-LOCAL-EDIT-1")!!.amount, 0.001)
        assertEquals("Local Room v6 truth", db.transactionDao().getTransactionById("TXN-LOCAL-EDIT-1")!!.notes)

        // 2. Conflicting remote reversal for an unsynced local transaction must ALSO be blocked
        val conflictingReversalDoc = mapOf<String, Any?>(
            "id" to "REV-TXN-LOCAL-EDIT-1",
            "date" to 1746868600000L,
            "dateString" to "2026-11-26",
            "type" to TransactionType.CASH_EXPENSE.name,
            "description" to "Remote reversal",
            "amount" to 25000.0,
            "isReversed" to true,
            "reversalOfTxnId" to "TXN-LOCAL-EDIT-1"
        )
        assertFalse(inboundManager.processInboundDocument("REV-TXN-LOCAL-EDIT-1", conflictingReversalDoc))
        assertEquals(2, inboundManager.syncState.value.skippedConflictCount)
        assertFalse(db.transactionDao().getTransactionById("TXN-LOCAL-EDIT-1")!!.isReversed)

        // 3. Unchanged echo of TXN-LOCAL-EDIT-1 skips cleanly as duplicate without loop
        val queueCountBeforeEcho = db.syncQueueDao().getPendingItems().size
        val echoDoc = mapOf<String, Any?>(
            "id" to "TXN-LOCAL-EDIT-1",
            "date" to 1746868530000L,
            "dateString" to "2026-11-26",
            "type" to TransactionType.CASH_EXPENSE.name,
            "partyName" to "Local Yard Fuel",
            "description" to "Offline local edit pending upload",
            "amount" to 25000.0,
            "paymentMethod" to "Cash",
            "cashAccountId" to "acc_cash_muhammad",
            "paidAmount" to 25000.0,
            "notes" to "Local Room v6 truth",
            "isReversed" to false
        )
        assertFalse(inboundManager.processInboundDocument("TXN-LOCAL-EDIT-1", echoDoc))
        assertEquals(1, inboundManager.syncState.value.skippedDuplicateCount)
        assertEquals(queueCountBeforeEcho, db.syncQueueDao().getPendingItems().size)

        // 4. Local unsynced FINISHED_SLAB change blocks incoming remote SLAB_SALE on that slab
        db.syncQueueDao().insertQueueItem(
            SyncQueueEntity(
                entityType = "FINISHED_SLAB",
                entityId = "SLAB-CONF-1",
                payloadJson = """{"slabId":"SLAB-CONF-1"}""",
                operation = "UPDATE"
            )
        )
        val remoteSlabSaleDoc = mapOf<String, Any?>(
            "id" to "TXN-REMOTE-SLAB-SALE",
            "date" to 1746869000000L,
            "dateString" to "2026-11-26",
            "type" to TransactionType.SALE.name,
            "partyName" to "Remote Customer",
            "description" to "Slab sale on locally edited slab",
            "amount" to 44000.0,
            "slabId" to "SLAB-CONF-1",
            "squareFeet" to 20.0,
            "ratePerSqft" to 2200.0,
            "saleCategory" to "SLAB_SALE",
            "paidAmount" to 0.0,
            "isReversed" to false
        )
        assertFalse(inboundManager.processInboundDocument("TXN-REMOTE-SLAB-SALE", remoteSlabSaleDoc))
        assertEquals(3, inboundManager.syncState.value.skippedConflictCount)
        assertEquals(100.0, db.inventoryDao().getFinishedSlab("SLAB-CONF-1")!!.availableSqft, 0.001)
    }

    @Test
    fun testSalzaSyncSchedulerEnqueuePeriodicAndCancelWithWorkManager() {
        runCatching {
            WorkManager.initialize(context, Configuration.Builder().build())
        }
        val wm = WorkManager.getInstance(context)

        assertTrue(SalzaSyncScheduler.enqueuePendingSync(context, replaceExisting = false))
        assertTrue(SalzaSyncScheduler.schedulePeriodicCatchUpSync(context))

        val oneTimeInfos = wm.getWorkInfosForUniqueWork(SalzaSyncScheduler.UNIQUE_SYNC_WORK_NAME).get()
        assertTrue("One-time sync work must be enqueued", oneTimeInfos.isNotEmpty())

        val periodicInfos = wm.getWorkInfosForUniqueWork(SalzaSyncScheduler.PERIODIC_SYNC_WORK_NAME).get()
        assertTrue("Periodic catch-up sync work must be enqueued", periodicInfos.isNotEmpty())

        SalzaSyncScheduler.cancelScheduledSync(context)
        val afterCancel = wm.getWorkInfosForUniqueWork(SalzaSyncScheduler.UNIQUE_SYNC_WORK_NAME).get()
        assertTrue(
            afterCancel.isEmpty() || afterCancel.all {
                it.state == WorkInfo.State.CANCELLED || it.state.isFinished
            }
        )
    }

    @Test
    fun testInboundListenerDoesNotGetStuckAtVerifyingAuthOnRepeatedOrFailingCalls() = runBlocking {
        val firestore = ensureEmulatorFirestore()
        val adminAuth = buildAuthManager(
            uid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
            email = "hayatmines2020@gmail.com",
            role = "ADMIN"
        )
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine,
            firestoreOverride = firestore
        )

        // 1. First activation moves IDLE -> LISTENING
        assertTrue(inboundManager.startListeningIfAuthorized(adminAuth))
        assertTrue(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.LISTENING,
            inboundManager.syncState.value.status
        )

        // 2. Repeated startListeningIfAuthorized (simulating AuthStateListener + silent sign-in + Verify & Sync)
        // MUST keep status = LISTENING, NEVER leaving it stuck at VERIFYING_AUTH!
        assertTrue(inboundManager.startListeningIfAuthorized(adminAuth))
        assertTrue(inboundManager.isListening())
        assertEquals(
            "Re-invoking startListeningIfAuthorized must stay LISTENING, not stuck at VERIFYING_AUTH",
            FirestoreInboundSyncManager.InboundSyncStatus.LISTENING,
            inboundManager.syncState.value.status
        )

        val verified = adminAuth.verifyCurrentUserMembership()
        assertTrue(inboundManager.startListeningIfAuthorized(adminAuth, preverifiedMembership = verified))
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.LISTENING,
            inboundManager.syncState.value.status
        )

        inboundManager.shutdown()

        // 3. Unexpected verification failure MUST transition cleanly to ERROR/BLOCKED with a clear message,
        // never sticking at VERIFYING_AUTH.
        val explodingAuth = CloudAuthManager(
            firestoreDatabaseId = CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID,
            currentIdentityOverride = { throw IllegalStateException("Simulated FirebaseAuth failure") }
        )
        val freshManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine,
            firestoreOverride = firestore
        )
        assertFalse(freshManager.startListeningIfAuthorized(explodingAuth))
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.ERROR,
            freshManager.syncState.value.status
        )
        assertNotNull(freshManager.syncState.value.lastError)
        assertTrue(freshManager.syncState.value.lastError!!.contains("Simulated FirebaseAuth failure"))
        freshManager.shutdown()
    }

    @Test
    fun testMultiCollectionInboundSyncSplitMergeAndConflictGuards() = runBlocking {
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        // 1. Stone color & slab width inbound from Web -> Room
        assertTrue(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.STONE_COLORS,
                "color_Emerald_Green",
                mapOf(
                    "name" to "Emerald Green",
                    "description" to "Added on Web ERP",
                    "isActive" to true,
                    "hexCode" to "#10B981"
                )
            )
        )
        assertTrue(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.SLAB_WIDTHS,
                "width_36_50",
                mapOf(
                    "widthInches" to 36.5,
                    "isCustom" to true,
                    "isActive" to true
                )
            )
        )
        assertTrue(db.stoneColorDao().getAllStoneColorsSync().any { it.name == "Emerald Green" })
        assertTrue(db.slabWidthDao().getAllWidthsSync().any { kotlin.math.abs(it.widthInches - 36.5) < 0.001 })

        // 2. Financial companion arrives BEFORE operational parent -> cached & merged seamlessly when operational arrives
        assertFalse(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.FINISHED_SLAB_FINANCIALS,
                "SLAB-WEB-CUT1-ABCD",
                mapOf(
                    "slabId" to "SLAB-WEB-CUT1-ABCD",
                    "blockNumber" to "BLK-WEB-900",
                    "costPerSqft" to 950.0,
                    "sellingRatePerSqft" to 1650.0,
                    "totalValuation" to 380000.0
                )
            )
        )
        assertTrue(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.FINISHED_SLABS,
                "SLAB-WEB-CUT1-ABCD",
                mapOf(
                    "slabId" to "SLAB-WEB-CUT1-ABCD",
                    "blockNumber" to "BLK-WEB-900",
                    "stoneColor" to "Emerald Green",
                    "dateProduced" to 1746900000000L,
                    "totalSqft" to 400.0,
                    "soldSqft" to 0.0,
                    "availableSqft" to 400.0,
                    "status" to "IN_STOCK",
                    "lengthInches" to 96.0,
                    "widthInches" to 60.0,
                    "quantityPieces" to 8,
                    "notes" to "Created on Web cutting completion"
                )
            )
        )
        val mergedSlab = db.inventoryDao().getFinishedSlab("SLAB-WEB-CUT1-ABCD")
        assertNotNull(mergedSlab)
        assertEquals(400.0, mergedSlab!!.availableSqft, 0.001)
        assertEquals(950.0, mergedSlab.costPerSqft, 0.001)
        assertEquals(1650.0, mergedSlab.sellingRatePerSqft, 0.001)

        // 3. Re-delivering identical slab snapshot is skipped cleanly as duplicate
        assertFalse(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.FINISHED_SLABS,
                "SLAB-WEB-CUT1-ABCD",
                mapOf(
                    "slabId" to "SLAB-WEB-CUT1-ABCD",
                    "blockNumber" to "BLK-WEB-900",
                    "stoneColor" to "Emerald Green",
                    "dateProduced" to 1746900000000L,
                    "totalSqft" to 400.0,
                    "soldSqft" to 0.0,
                    "availableSqft" to 400.0,
                    "status" to "IN_STOCK",
                    "lengthInches" to 96.0,
                    "widthInches" to 60.0,
                    "quantityPieces" to 8,
                    "notes" to "Created on Web cutting completion"
                )
            )
        )

        // 4. Raw block operational + financial merge + conflict guard when sync_queue has local pending edit
        assertTrue(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.RAW_BLOCKS,
                "BLK-WEB-900",
                mapOf(
                    "blockNumber" to "BLK-WEB-900",
                    "purchaseDate" to 1746800000000L,
                    "purchaseDateString" to "2026-11-24",
                    "stoneColor" to "Emerald Green",
                    "vehicleNumber" to "TK-900",
                    "weightTons" to 18.0,
                    "cuttingStatus" to "SLICED",
                    "producedSqft" to 400.0,
                    "purchaseStatus" to "FINALIZED",
                    "auditHistoryJson" to "[]"
                )
            )
        )
        assertTrue(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.RAW_BLOCK_FINANCIALS,
                "BLK-WEB-900",
                mapOf(
                    "blockNumber" to "BLK-WEB-900",
                    "supplierName" to "Swat Marble Co",
                    "ratePerTon" to 12000.0,
                    "purchaseCost" to 216000.0,
                    "freightCost" to 20000.0,
                    "totalLandedCost" to 236000.0,
                    "cuttingCost" to 144000.0,
                    "totalProductionCost" to 380000.0,
                    "costPerSqft" to 950.0
                )
            )
        )
        val mergedBlock = db.inventoryDao().getRawBlock("BLK-WEB-900")
        assertNotNull(mergedBlock)
        assertEquals(18.0, mergedBlock!!.weightTons, 0.001)
        assertEquals("Swat Marble Co", mergedBlock.supplierName)
        assertEquals(380000.0, mergedBlock.totalProductionCost, 0.001)

        // Queue a local edit for BLK-WEB-900 -> incoming remote overwrite MUST be skipped by conflict guard
        db.syncQueueDao().insertQueueItem(
            SyncQueueEntity(
                entityType = "RAW_BLOCK",
                entityId = "BLK-WEB-900",
                payloadJson = """{"blockNumber":"BLK-WEB-900"}""",
                operation = "UPDATE"
            )
        )
        assertFalse(
            inboundManager.processInboundNonTransactionDocument(
                FirestoreCollections.RAW_BLOCKS,
                "BLK-WEB-900",
                mapOf(
                    "blockNumber" to "BLK-WEB-900",
                    "weightTons" to 99.0,
                    "cuttingStatus" to "RAW"
                )
            )
        )
        assertEquals(18.0, db.inventoryDao().getRawBlock("BLK-WEB-900")!!.weightTons, 0.001)
        assertTrue(inboundManager.syncState.value.skippedConflictCount >= 1)
        assertNotNull(inboundManager.syncState.value.lastSyncedAtMs)

        // Inbound sync must NEVER echo-enqueue into sync_queue (only our manual RAW_BLOCK queue entry exists)
        val allQueued = db.syncQueueDao().getPendingItems()
        assertEquals(1, allQueued.size)
        assertEquals("BLK-WEB-900", allQueued.first().entityId)

        inboundManager.shutdown()
    }
}
