package com.example

import android.app.Application
import android.content.Context
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.FirestoreCollections
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.ui.SalzaViewModel
import com.google.firebase.FirebaseApp
import com.google.firebase.FirebaseOptions
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreSettings
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import android.os.Looper
import org.robolectric.RobolectricTestRunner
import org.robolectric.Shadows
import org.robolectric.annotation.Config
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.TimeZone
import kotlin.math.abs
import org.json.JSONObject

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3dTwoWaySyncAndMigrationTest {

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

    private fun ensureTestFirebaseApp(): FirebaseFirestore {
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

    private fun buildAuthManager(
        uid: String?,
        email: String?,
        role: String? = "ADMIN",
        isActive: Boolean = true,
        includeMemberDoc: Boolean = true
    ): CloudAuthManager {
        val identity = uid?.let { CloudAuthManager.AuthIdentity(uid = it, email = email, displayName = "Test User") }
        return CloudAuthManager(
            firestoreDatabaseId = CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID,
            currentIdentityOverride = { identity },
            documentFetcherOverride = { path ->
                when (path) {
                    "organizations/salza_hq/members/$uid" -> if (includeMemberDoc && uid != null) {
                        mapOf(
                            "uid" to uid,
                            "email" to email,
                            "role" to role,
                            "isActive" to isActive,
                            "displayName" to "Test User"
                        )
                    } else null
                    "organizations/salza_hq" -> mapOf(
                        "orgId" to "salza_hq",
                        "ownerUid" to "owner_uid_001",
                        "isActive" to true
                    )
                    else -> null
                }
            }
        )
    }

    @Test
    fun testSyncQueueDaoInsertFetchAndUpdate() = runBlocking {
        val syncQueueDao = db.syncQueueDao()
        assertNotNull(syncQueueDao)

        val queueItem = SyncQueueEntity(
            entityType = "TRANSACTION",
            entityId = "TXN-ANDROID-001",
            payloadJson = "{\"amount\": 150000.0, \"type\": \"PURCHASE\"}",
            operation = "INSERT"
        )

        val insertedId = syncQueueDao.insertQueueItem(queueItem)
        assertTrue(insertedId > 0)

        val pending = syncQueueDao.getPendingItems()
        assertEquals(1, pending.size)
        assertEquals("TXN-ANDROID-001", pending[0].entityId)
        assertEquals("PENDING", pending[0].status)
        assertEquals(0, pending[0].retryCount)

        syncQueueDao.updateStatus(pending[0].id, "SYNCED")
        assertEquals(0, syncQueueDao.getPendingItems().size)
        syncQueueDao.clearSyncedItems()
    }

    @Test
    fun testListenerActivationGatingAndLifecycleCleanup() = runBlocking {
        val firestore = ensureTestFirebaseApp()
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine,
            firestoreOverride = firestore
        )

        // 1. Direct startListening() without verified membership MUST fail closed
        assertFalse(inboundManager.startListening())
        assertFalse(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHENTICATED,
            inboundManager.syncState.value.status
        )

        // 2. Unauthenticated user -> blocked
        val unauthManager = buildAuthManager(uid = null, email = null)
        assertFalse(inboundManager.startListeningIfAuthorized(unauthManager))
        assertFalse(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHENTICATED,
            inboundManager.syncState.value.status
        )

        // 3. Deactivated member -> denied & listener stays inactive
        val inactiveManager = buildAuthManager(uid = "uid_inactive", email = "inactive@salza.com", isActive = false)
        assertFalse(inboundManager.startListeningIfAuthorized(inactiveManager))
        assertFalse(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED,
            inboundManager.syncState.value.status
        )

        // 4. Missing membership doc -> pending & listener stays inactive
        val pendingManager = buildAuthManager(uid = "uid_pending", email = "pending@salza.com", includeMemberDoc = false)
        assertFalse(inboundManager.startListeningIfAuthorized(pendingManager))
        assertFalse(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED,
            inboundManager.syncState.value.status
        )

        // 5. STAFF role (prohibited from reading financial transactions collection by firestore.rules) -> blocked
        val staffManager = buildAuthManager(uid = "uid_staff", email = "staff@salza.com", role = "STAFF", isActive = true)
        assertFalse(inboundManager.startListeningIfAuthorized(staffManager))
        assertFalse(inboundManager.isListening())
        assertEquals(
            FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED,
            inboundManager.syncState.value.status
        )

        // 6. Verified active ADMIN -> starts listening and exposes verified UID/status
        val adminManager = buildAuthManager(uid = "owner_uid_001", email = "owner@salza.com", role = "ADMIN", isActive = true)
        assertTrue(inboundManager.startListeningIfAuthorized(adminManager))
        assertTrue(inboundManager.isListening())
        assertEquals(FirestoreInboundSyncManager.InboundSyncStatus.LISTENING, inboundManager.syncState.value.status)
        assertEquals("owner_uid_001", inboundManager.syncState.value.authorizedUid)

        // 7. Re-invoking startListening() while already active is idempotent
        assertTrue(inboundManager.startListening())
        assertTrue(inboundManager.isListening())

        // 8. stopListening() & shutdown() detach listener and reset state cleanly
        inboundManager.stopListening()
        assertFalse(inboundManager.isListening())
        assertEquals(FirestoreInboundSyncManager.InboundSyncStatus.IDLE, inboundManager.syncState.value.status)
        assertNull(inboundManager.syncState.value.authorizedUid)

        inboundManager.shutdown()
        assertFalse(inboundManager.isListening())
    }

    @Test
    fun testSalzaViewModelActivatesAndCleansUpListenerLifecycle() = runBlocking {
        ensureTestFirebaseApp()
        val app = ApplicationProvider.getApplicationContext<Application>()
        val vm = SalzaViewModel(app)

        // Initially unauthenticated -> listener must NOT be active
        val initialResult = vm.refreshCloudAuthAndSync(buildAuthManager(uid = null, email = null))
        assertFalse(initialResult)
        assertFalse(vm.inboundSyncManager.isListening())

        // Verified MANAGER -> listener activates cleanly
        val managerAuth = buildAuthManager(
            uid = "mgr_uid_001",
            email = "mgr@salzastone.com",
            role = "MANAGER",
            isActive = true
        )
        val authorizedResult = vm.refreshCloudAuthAndSync(managerAuth)
        assertTrue(authorizedResult)
        assertTrue(vm.inboundSyncManager.isListening())
        assertEquals(
            CloudAuthManager.MembershipStatus.MEMBERSHIP_VERIFIED,
            vm.cloudMembership.value?.status
        )

        // ViewModel.onCleared() must clean up listener
        val onClearedMethod = vm::class.java.getDeclaredMethod("onCleared")
        onClearedMethod.isAccessible = true
        onClearedMethod.invoke(vm)

        assertFalse("onCleared() must stop Firestore inbound listener", vm.inboundSyncManager.isListening())
    }

    @Test
    fun testHistoricalTimestampMappingAcrossFormatsWithoutCurrentTimeOverwrite() = runBlocking {
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        // 1. Firestore Timestamp preserves exact historical epoch millis
        val historicalTs = Timestamp(1705318200L, 450_000_000) // 2024-01-15T11:30:00.450Z
        val txnFromTs = inboundManager.mapDocumentToTransaction(
            "TXN-TS-1",
            mapOf(
                "date" to historicalTs,
                "createdAt" to Timestamp(1705318260L, 0),
                "type" to "CASH_EXPENSE",
                "amount" to 5000.0
            )
        )
        assertEquals(1705318200450L, txnFromTs.date)
        assertEquals(1705318260000L, txnFromTs.createdAt)

        // 2. Map with _seconds/_nanoseconds (serialized Firebase Functions / JSON Timestamp)
        val txnFromMap = inboundManager.mapDocumentToTransaction(
            "TXN-TS-2",
            mapOf(
                "date" to mapOf("_seconds" to 1700000000L, "_nanoseconds" to 250_000_000L),
                "type" to "CASH_EXPENSE",
                "amount" to 1000.0
            )
        )
        assertEquals(1700000000250L, txnFromMap.date)

        // 3. Placeholder 0L date with historical dateString falls back to dateString (never System.currentTimeMillis())
        val txnFromDateStringFallback = inboundManager.mapDocumentToTransaction(
            "TXN-TS-3",
            mapOf(
                "date" to 0L,
                "dateString" to "2024-06-15",
                "type" to "CASH_EXPENSE",
                "amount" to 2500.0
            )
        )
        assertEquals("2024-06-15", txnFromDateStringFallback.dateString)
        assertTrue(
            "Date must stay in 2024, not System.currentTimeMillis()",
            txnFromDateStringFallback.date < 1735689600000L
        )

        // 4. ISO-8601 'Z' string MUST be parsed as UTC regardless of device local timezone
        val origTz = TimeZone.getDefault()
        try {
            TimeZone.setDefault(TimeZone.getTimeZone("Asia/Karachi")) // UTC+5
            val parsedUtcMs = inboundManager.parseTimestampMs("2025-03-15T10:30:00.250Z")
            assertEquals(1742034600250L, parsedUtcMs)

            // Microseconds from REST / Python / JSON ISO
            val parsedMicrosMs = inboundManager.parseTimestampMs("2025-03-15T10:30:00.250987Z")
            assertEquals(1742034600250L, parsedMicrosMs)
        } finally {
            TimeZone.setDefault(origTz)
        }

        // 5. Updating an existing transaction where remote doc lacks valid timestamps preserves existing dates
        val existingHistorical = TransactionEntity(
            id = "TXN-TS-EXIST",
            date = 1690000000000L,
            dateString = "2023-07-22",
            type = "CASH_EXPENSE",
            description = "Old expense",
            amount = 1200.0,
            createdAt = 1690000005000L
        )
        val mappedUpdate = inboundManager.mapDocumentToTransaction(
            "TXN-TS-EXIST",
            mapOf("type" to "CASH_EXPENSE", "description" to "Updated note", "amount" to 1200.0),
            existingTxn = existingHistorical
        )
        assertEquals(1690000000000L, mappedUpdate.date)
        assertEquals(1690000005000L, mappedUpdate.createdAt)
        assertEquals("2023-07-22", mappedUpdate.dateString)
    }

    @Test
    fun testInboundModificationDuplicatePreventionAndEchoPrevention() = runBlocking {
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        val remoteDocData = mapOf<String, Any?>(
            "id" to "TXN-WEB-555",
            "date" to 1700000000000L,
            "dateString" to "2026-11-23",
            "type" to "EXPENSE",
            "partyName" to "Electric Company",
            "description" to "Factory Electricity Bill via Web ERP",
            "amount" to 85000.0,
            "paymentMethod" to "Cash",
            "cashAccountId" to "acc_cash_muhammad",
            "paidAmount" to 85000.0
        )

        // 1. Initial ADDED event
        assertTrue(inboundManager.processInboundDocument("TXN-WEB-555", remoteDocData))

        val savedTxn = db.transactionDao().getTransactionById("TXN-WEB-555")
        assertNotNull(savedTxn)
        assertEquals(85000.0, savedTxn?.amount ?: 0.0, 0.001)

        val journalEntry = db.journalDao().getEntryByTxnId("TXN-WEB-555")
        assertNotNull(journalEntry)
        val initialLines = db.journalDao().getLinesByEntryId(journalEntry!!.id)
        assertEquals(2, initialLines.size)
        assertEquals(85000.0, initialLines.sumOf { it.debit }, 0.001)
        assertEquals(85000.0, initialLines.sumOf { it.credit }, 0.001)

        // 2. Duplicate snapshot delivery (even with omitted paymentStatus/invoiceNumber) -> must be skipped
        assertFalse(inboundManager.processInboundDocument("TXN-WEB-555", remoteDocData))
        assertEquals(1, inboundManager.syncState.value.skippedDuplicateCount)
        assertEquals(2, db.journalDao().getLinesByEntryId(journalEntry.id).size)

        // 3. MODIFIED event updating amount & notes -> replaces journal cleanly without duplicate lines
        val modifiedDocData = remoteDocData + mapOf(
            "amount" to 92500.0,
            "paidAmount" to 92500.0,
            "notes" to "Updated electricity surcharge"
        )
        assertTrue(inboundManager.processInboundDocument("TXN-WEB-555", modifiedDocData))

        val updatedTxn = db.transactionDao().getTransactionById("TXN-WEB-555")
        assertEquals(92500.0, updatedTxn?.amount ?: 0.0, 0.001)
        assertEquals("Updated electricity surcharge", updatedTxn?.notes)

        val allEntriesForTxn = db.journalDao().getEntriesByTxnId("TXN-WEB-555")
        assertEquals("Exactly one journal header must exist after MODIFIED", 1, allEntriesForTxn.size)
        val updatedLines = db.journalDao().getLinesByEntryId(journalEntry.id)
        assertEquals("Must replace old journal lines without duplicates", 2, updatedLines.size)
        assertEquals(92500.0, updatedLines.sumOf { it.debit }, 0.001)
        assertEquals(92500.0, updatedLines.sumOf { it.credit }, 0.001)

        // 4. Echo upload prevention: sync_queue must remain empty
        assertTrue(db.syncQueueDao().getPendingItems().isEmpty())
    }

    @Test
    fun testInboundModifiedSaleAndReversalAvoidDoubleInventoryDeduction() = runBlocking {
        // Seed raw block + finished slab
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-SYNC-1",
                purchaseDate = 1700000000000L,
                purchaseDateString = "2026-11-20",
                supplierName = "Quetta Quarry",
                stoneColor = "Ziarat White",
                vehicleNumber = "QA-101",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                purchaseCost = 100000.0,
                freightCost = 10000.0,
                totalLandedCost = 110000.0,
                cuttingStatus = "SLICED"
            )
        )
        db.inventoryDao().insertFinishedSlab(
            FinishedSlabEntity(
                slabId = "BLK-SYNC-1-LOT",
                blockNumber = "BLK-SYNC-1",
                stoneColor = "Ziarat White",
                dateProduced = 1700000000000L,
                totalSqft = 100.0,
                soldSqft = 0.0,
                availableSqft = 100.0,
                costPerSqft = 1100.0,
                sellingRatePerSqft = 2000.0,
                status = "IN_STOCK",
                lengthInches = 72.0,
                widthInches = 24.0,
                quantityPieces = 8
            )
        )

        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        // 1. Inbound SALE of 60 sqft (unpaid)
        val saleDoc = mapOf<String, Any?>(
            "id" to "TXN-SALE-WEB-1",
            "date" to 1700000500000L,
            "dateString" to "2026-11-22",
            "type" to TransactionType.SALE.name,
            "partyName" to "Al-Noor Builders",
            "description" to "Ziarat White Slabs",
            "amount" to 120000.0,
            "paymentMethod" to "Credit",
            "cashAccountId" to "acc_cash_muhammad",
            "stoneColor" to "Ziarat White",
            "slabId" to "BLK-SYNC-1-LOT",
            "squareFeet" to 60.0,
            "ratePerSqft" to 2000.0,
            "paidAmount" to 0.0,
            "saleCategory" to "SLAB_SALE"
        )
        assertTrue(inboundManager.processInboundDocument("TXN-SALE-WEB-1", saleDoc))

        val slabAfterSale = db.inventoryDao().getFinishedSlab("BLK-SYNC-1-LOT")!!
        assertEquals(60.0, slabAfterSale.soldSqft, 0.001)
        assertEquals(40.0, slabAfterSale.availableSqft, 0.001)
        assertEquals("PARTIALLY_SOLD", slabAfterSale.status)

        // 2. MODIFIED SALE updating paidAmount to 120,000 -> MUST NOT deduct another 60 sqft!
        val modifiedPaidSaleDoc = saleDoc + mapOf(
            "paidAmount" to 120000.0,
            "paymentMethod" to "Cash",
            "notes" to "Settled on Web ERP"
        )
        assertTrue(inboundManager.processInboundDocument("TXN-SALE-WEB-1", modifiedPaidSaleDoc))

        val slabAfterModify = db.inventoryDao().getFinishedSlab("BLK-SYNC-1-LOT")!!
        assertEquals("MODIFIED sale must not double-deduct stock", 60.0, slabAfterModify.soldSqft, 0.001)
        assertEquals(40.0, slabAfterModify.availableSqft, 0.001)

        val saleLines = db.journalDao().getLinesByEntryId("JE-TXN-SALE-WEB-1")
        assertTrue(abs(saleLines.sumOf { it.debit } - saleLines.sumOf { it.credit }) < 0.01)

        // 3. MODIFIED SALE marked isReversed = true -> must reverse cleanly and restore slab stock to 100 sqft!
        val reversedSaleDoc = modifiedPaidSaleDoc + mapOf(
            "isReversed" to true,
            "notes" to "Order cancelled remotely"
        )
        assertTrue(inboundManager.processInboundDocument("TXN-SALE-WEB-1", reversedSaleDoc))

        val origAfterReversal = db.transactionDao().getTransactionById("TXN-SALE-WEB-1")!!
        assertTrue(origAfterReversal.isReversed)
        val revVoucher = db.transactionDao().getTransactionById("REV-TXN-SALE-WEB-1")
        assertNotNull("Offsetting REV-* audit voucher must exist", revVoucher)

        val slabAfterReversal = db.inventoryDao().getFinishedSlab("BLK-SYNC-1-LOT")!!
        assertEquals("Reversed sale must restore soldSqft to 0", 0.0, slabAfterReversal.soldSqft, 0.001)
        assertEquals("Reversed sale must restore availableSqft to 100", 100.0, slabAfterReversal.availableSqft, 0.001)
        assertEquals("IN_STOCK", slabAfterReversal.status)

        // Check global journal balance (Debits == Credits)
        val allLines = db.journalDao().getAllJournalLinesSync()
        assertEquals(allLines.sumOf { it.debit }, allLines.sumOf { it.credit }, 0.01)

        // 4. Subsequent duplicate REV-TXN-SALE-WEB-1 delivery must be skipped without duplicating lines
        val revDocData = reversedSaleDoc + mapOf(
            "id" to "REV-TXN-SALE-WEB-1",
            "reversalOfTxnId" to "TXN-SALE-WEB-1"
        )
        assertFalse(inboundManager.processInboundDocument("REV-TXN-SALE-WEB-1", revDocData))
        assertEquals(allLines.size, db.journalDao().getAllJournalLinesSync().size)
    }

    @Test
    fun testAtomicRollbackPreventsPartialFinancialImport() = runBlocking {
        val inboundManager = FirestoreInboundSyncManager(
            context = context,
            db = db,
            accountingEngine = repository.accountingEngine
        )

        val initialTxnCount = db.transactionDao().countTransactions()
        val initialLinesCount = db.journalDao().getAllJournalLinesSync().size

        // Inbound SLAB_SALE referencing a missing slab causes prepareAndValidateSale to fail mid-posting;
        // db.withTransaction must roll back cleanly so zero partial rows persist.
        val invalidSaleDoc = mapOf<String, Any?>(
            "id" to "TXN-INVALID-SLAB-99",
            "date" to 1700000000000L,
            "dateString" to "2026-11-23",
            "type" to TransactionType.SALE.name,
            "partyName" to "Customer X",
            "description" to "Missing slab",
            "amount" to 50000.0,
            "saleCategory" to "SLAB_SALE",
            "slabId" to "NON-EXISTENT-SLAB-404",
            "squareFeet" to 25.0
        )

        inboundManager.processSnapshotBatch(listOf("TXN-INVALID-SLAB-99" to invalidSaleDoc))

        assertNull(db.transactionDao().getTransactionById("TXN-INVALID-SLAB-99"))
        assertNull(db.journalDao().getEntryByTxnId("TXN-INVALID-SLAB-99"))
        assertEquals(initialTxnCount, db.transactionDao().countTransactions())
        assertEquals(initialLinesCount, db.journalDao().getAllJournalLinesSync().size)
    }

    @Test
    fun testMigration5To6PreservesHistoricalRoomV5Data() = runBlocking {
        val dbName = "test_salza_v5_to_v6.db"
        context.deleteDatabase(dbName)

        // 1. Build a real Room v5 SQLite database with historical financial & inventory records
        val openHelper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(5) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL("CREATE TABLE IF NOT EXISTS accounts (id TEXT NOT NULL PRIMARY KEY, code TEXT NOT NULL, name TEXT NOT NULL, category TEXT NOT NULL, subCategory TEXT NOT NULL, partyType TEXT, isSystem INTEGER NOT NULL, isActive INTEGER NOT NULL, openingBalance REAL NOT NULL)")
                        db.execSQL("CREATE UNIQUE INDEX IF NOT EXISTS index_accounts_name ON accounts (name)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS transactions (id TEXT NOT NULL PRIMARY KEY, date INTEGER NOT NULL, dateString TEXT NOT NULL, type TEXT NOT NULL, partyName TEXT, description TEXT NOT NULL, amount REAL NOT NULL, paymentMethod TEXT NOT NULL, cashAccountId TEXT, targetCashAccountId TEXT, stoneColor TEXT, blockNumber TEXT, slabId TEXT, vehicleNumber TEXT, weightTons REAL, ratePerTon REAL, squareFeet REAL, ratePerSqft REAL, freightAmount REAL, paidAmount REAL, notes TEXT, createdAt INTEGER NOT NULL, isReversed INTEGER NOT NULL, reversalOfTxnId TEXT, invoiceNumber TEXT, saleCategory TEXT, parentInvoiceId TEXT, paymentStatus TEXT, purchaseStatus TEXT NOT NULL DEFAULT 'FINALIZED')")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_date ON transactions (date)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_type ON transactions (type)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_partyName ON transactions (partyName)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_blockNumber ON transactions (blockNumber)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_transactions_parentInvoiceId ON transactions (parentInvoiceId)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS journal_entries (id TEXT NOT NULL PRIMARY KEY, transactionId TEXT NOT NULL, date INTEGER NOT NULL, reference TEXT NOT NULL, description TEXT NOT NULL)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_journal_entries_transactionId ON journal_entries (transactionId)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS journal_lines (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, journalEntryId TEXT NOT NULL, accountId TEXT NOT NULL, accountName TEXT NOT NULL, debit REAL NOT NULL, credit REAL NOT NULL, description TEXT NOT NULL)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_journal_lines_journalEntryId ON journal_lines (journalEntryId)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_journal_lines_accountId ON journal_lines (accountId)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS raw_blocks (blockNumber TEXT NOT NULL PRIMARY KEY, purchaseDate INTEGER NOT NULL, purchaseDateString TEXT NOT NULL, supplierName TEXT NOT NULL, stoneColor TEXT NOT NULL, vehicleNumber TEXT NOT NULL, weightTons REAL NOT NULL, ratePerTon REAL NOT NULL, purchaseCost REAL NOT NULL, freightCost REAL NOT NULL, totalLandedCost REAL NOT NULL, cuttingStatus TEXT NOT NULL, notes TEXT NOT NULL, cuttingCompany TEXT, cuttingCost REAL NOT NULL, additionalCuttingCharges REAL NOT NULL, totalProductionCost REAL NOT NULL, saleDateString TEXT, saleAmount REAL, buyerName TEXT, producedSqft REAL NOT NULL, costPerSqft REAL NOT NULL, purchaseStatus TEXT NOT NULL DEFAULT 'FINALIZED', provisionalRate REAL NOT NULL DEFAULT 0.0, auditHistoryJson TEXT NOT NULL DEFAULT '[]')")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_raw_blocks_supplierName ON raw_blocks (supplierName)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_raw_blocks_stoneColor ON raw_blocks (stoneColor)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_raw_blocks_cuttingStatus ON raw_blocks (cuttingStatus)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS finished_slabs (slabId TEXT NOT NULL PRIMARY KEY, blockNumber TEXT NOT NULL, stoneColor TEXT NOT NULL, dateProduced INTEGER NOT NULL, totalSqft REAL NOT NULL, soldSqft REAL NOT NULL, availableSqft REAL NOT NULL, costPerSqft REAL NOT NULL, sellingRatePerSqft REAL NOT NULL, status TEXT NOT NULL, lengthInches REAL NOT NULL, widthInches REAL NOT NULL, quantityPieces INTEGER NOT NULL, notes TEXT NOT NULL)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_finished_slabs_blockNumber ON finished_slabs (blockNumber)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_finished_slabs_stoneColor ON finished_slabs (stoneColor)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_finished_slabs_status ON finished_slabs (status)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS cutting_records (id TEXT NOT NULL PRIMARY KEY, blockNumber TEXT NOT NULL, cuttingDate INTEGER NOT NULL, cuttingDateString TEXT NOT NULL, cutterCharges REAL NOT NULL, cutterName TEXT NOT NULL, producedSqft REAL NOT NULL, wasteTons REAL NOT NULL, status TEXT NOT NULL, notes TEXT NOT NULL, cuttingRatePerTon REAL NOT NULL, dispatchWeightTons REAL NOT NULL, bladeCharges REAL NOT NULL, laborCharges REAL NOT NULL, loadingUnloadingCharges REAL NOT NULL, transportCharges REAL NOT NULL, totalCuttingCost REAL NOT NULL, paidAmount REAL NOT NULL, completionDateString TEXT, wastageSqft REAL NOT NULL)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_cutting_records_blockNumber ON cutting_records (blockNumber)")
                        db.execSQL("CREATE INDEX IF NOT EXISTS index_cutting_records_cutterName ON cutting_records (cutterName)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS stone_colors (name TEXT NOT NULL PRIMARY KEY, description TEXT NOT NULL, isActive INTEGER NOT NULL, hexCode TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS audit_logs (id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL, timestamp INTEGER NOT NULL, action TEXT NOT NULL, details TEXT NOT NULL)")
                        db.execSQL("CREATE TABLE IF NOT EXISTS slab_widths (widthInches REAL NOT NULL PRIMARY KEY, isCustom INTEGER NOT NULL, isActive INTEGER NOT NULL)")
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )

        val v5Db = openHelper.writableDatabase
        v5Db.execSQL("INSERT INTO accounts VALUES ('acc_cash_muhammad', '1010', 'Muhammad Account', 'ASSET', 'CASH', 'CASH_HOLDER', 1, 1, 250000.0)")
        v5Db.execSQL("INSERT INTO raw_blocks VALUES ('BLK-V5-01', 1700000000000, '2026-10-05', 'Kohsar Mines', 'Black & Gold', 'QA-99', 20.0, 12000.0, 240000.0, 15000.0, 255000.0, 'RAW', 'v5 stock', NULL, 0.0, 0.0, 0.0, NULL, NULL, NULL, 0.0, 0.0, 'FINALIZED', 0.0, '[]')")
        v5Db.execSQL("INSERT INTO transactions VALUES ('TXN-V5-01', 1700000000000, '2026-10-05', 'PURCHASE', 'Kohsar Mines', 'Historical v5 purchase', 255000.0, 'Credit', 'acc_cash_muhammad', NULL, 'Black & Gold', 'BLK-V5-01', NULL, 'QA-99', 20.0, 12000.0, NULL, NULL, 15000.0, 15000.0, 'v5 note', 1700000000000, 0, NULL, 'TXN-V5-01', NULL, NULL, 'PARTIALLY_PAID', 'FINALIZED')")
        v5Db.execSQL("INSERT INTO journal_entries VALUES ('JE-TXN-V5-01', 'TXN-V5-01', 1700000000000, 'TXN-V5-01', 'Historical v5 purchase')")
        v5Db.execSQL("INSERT INTO journal_lines (journalEntryId, accountId, accountName, debit, credit, description) VALUES ('JE-TXN-V5-01', 'acc_inv_raw_blocks', 'Raw Block Inventory', 255000.0, 0.0, 'v5 debit')")
        v5Db.execSQL("INSERT INTO journal_lines (journalEntryId, accountId, accountName, debit, credit, description) VALUES ('JE-TXN-V5-01', 'acc_cash_muhammad', 'Muhammad Account', 0.0, 255000.0, 'v5 credit')")
        openHelper.close()

        // 2. Open with Room v6 using MIGRATION_4_5 and MIGRATION_5_6
        val migratedDb = Room.databaseBuilder(context, SalzaDatabase::class.java, dbName)
            .addMigrations(SalzaDatabase.MIGRATION_4_5, SalzaDatabase.MIGRATION_5_6)
            .allowMainThreadQueries()
            .build()

        try {
            val migratedTxn = migratedDb.transactionDao().getTransactionById("TXN-V5-01")
            assertNotNull("v5 transaction must survive MIGRATION_5_6", migratedTxn)
            assertEquals(255000.0, migratedTxn!!.amount, 0.01)
            assertEquals(1700000000000L, migratedTxn.date)

            val migratedBlock = migratedDb.inventoryDao().getRawBlock("BLK-V5-01")
            assertNotNull("v5 raw block must survive MIGRATION_5_6", migratedBlock)
            assertEquals(20.0, migratedBlock!!.weightTons, 0.01)

            val migratedLines = migratedDb.journalDao().getLinesByEntryId("JE-TXN-V5-01")
            assertEquals(2, migratedLines.size)

            // Verify newly created sync_queue works immediately after migration
            val qId = migratedDb.syncQueueDao().insertQueueItem(
                SyncQueueEntity(
                    entityType = "TRANSACTION",
                    entityId = "TXN-AFTER-MIG",
                    payloadJson = "{}",
                    operation = "INSERT"
                )
            )
            assertTrue(qId > 0)
        } finally {
            migratedDb.close()
            context.deleteDatabase(dbName)
            File(context.getDatabasePath(dbName).absolutePath).delete()
        }
    }

    @Test
    fun testLiveFirestoreEmulatorSyncModifyReconnectAndPermissionDenial() = runBlocking {
        val emulatorBase =
            "http://127.0.0.1:8085/v1/projects/demo-no-project/databases/ai-studio-android-salzasto-e3ac1931-709d-4d25-9d9c-4261ba312a17/documents/organizations/salza_hq/transactions"

        val httpClient = HttpClient.newBuilder()
            .connectTimeout(Duration.ofMillis(2000))
            .build()

        // Check emulator availability cleanly
        val emulatorReachable = runCatching {
            val pingReq = HttpRequest.newBuilder()
                .uri(URI.create("http://127.0.0.1:8085/"))
                .timeout(Duration.ofMillis(2000))
                .GET()
                .build()
            httpClient.send(pingReq, HttpResponse.BodyHandlers.discarding()).statusCode() in 200..499
        }.getOrDefault(false)
        org.junit.Assume.assumeTrue("Firestore emulator must be running on 127.0.0.1:8085", emulatorReachable)

        fun emulatorRequest(method: String, urlStr: String, body: JSONObject? = null): JSONObject {
            val builder = HttpRequest.newBuilder()
                .uri(URI.create(urlStr))
                .timeout(Duration.ofMillis(5000))
                .header("Authorization", "Bearer owner")
                .header("Content-Type", "application/json")
            val req = if (body != null) {
                builder.method(method, HttpRequest.BodyPublishers.ofString(body.toString()))
            } else {
                builder.method(method, HttpRequest.BodyPublishers.noBody())
            }.build()
            val resp = httpClient.send(req, HttpResponse.BodyHandlers.ofString())
            val code = resp.statusCode()
            val text = resp.body() ?: "{}"
            assertTrue("Emulator $method $urlStr failed ($code): $text", code in 200..299)
            return if (text.isBlank()) JSONObject() else JSONObject(text)
        }

        fun decodeEmulatorDocument(docJson: JSONObject): Map<String, Any?> {
            val fields = docJson.optJSONObject("fields") ?: return emptyMap()
            val out = mutableMapOf<String, Any?>()
            for (key in fields.keys()) {
                val v = fields.getJSONObject(key)
                out[key] = when {
                    v.has("stringValue") -> v.getString("stringValue")
                    v.has("timestampValue") -> v.getString("timestampValue")
                    v.has("doubleValue") -> v.getDouble("doubleValue")
                    v.has("integerValue") -> v.getString("integerValue").toLong()
                    v.has("booleanValue") -> v.getBoolean("booleanValue")
                    else -> null
                }
            }
            return out
        }

        val txn1Id = "TXN-EMU-LIVE-1"
        val txn2Id = "TXN-EMU-LIVE-2"

        try {
            // 1. Write new remote transaction into live Firestore Emulator
            val doc1Payload = JSONObject().put(
                "fields",
                JSONObject()
                    .put("id", JSONObject().put("stringValue", txn1Id))
                    .put("date", JSONObject().put("timestampValue", "2025-05-10T09:15:30.250Z"))
                    .put("createdAt", JSONObject().put("timestampValue", "2025-05-10T09:16:00.000Z"))
                    .put("dateString", JSONObject().put("stringValue", "2025-05-10"))
                    .put("type", JSONObject().put("stringValue", "CASH_EXPENSE"))
                    .put("partyName", JSONObject().put("stringValue", "Emulator Power Grid"))
                    .put("description", JSONObject().put("stringValue", "Live Emulator Remote Expense"))
                    .put("amount", JSONObject().put("doubleValue", 45000.0))
                    .put("paymentMethod", JSONObject().put("stringValue", "Cash"))
                    .put("cashAccountId", JSONObject().put("stringValue", "acc_cash_muhammad"))
                    .put("paidAmount", JSONObject().put("doubleValue", 45000.0))
                    .put("isReversed", JSONObject().put("booleanValue", false))
            )
            emulatorRequest("PATCH", "$emulatorBase/$txn1Id", doc1Payload)

            val inboundManager = FirestoreInboundSyncManager(
                context = context,
                db = db,
                accountingEngine = repository.accountingEngine,
                firestoreOverride = ensureTestFirebaseApp()
            )
            val adminAuth = buildAuthManager(uid = "owner_uid_001", email = "owner@salza.com", role = "ADMIN")
            assertTrue(inboundManager.startListeningIfAuthorized(adminAuth))

            val fetchedDoc1 = decodeEmulatorDocument(emulatorRequest("GET", "$emulatorBase/$txn1Id"))
            inboundManager.processSnapshotBatch(listOf(txn1Id to fetchedDoc1))

            val saved1 = db.transactionDao().getTransactionById(txn1Id)
            assertNotNull("Emulator transaction must persist in Room", saved1)
            assertEquals(1746868530250L, saved1!!.date)
            assertEquals(45000.0, saved1.amount, 0.01)
            val lines1 = db.journalDao().getLinesByEntryId("JE-$txn1Id")
            assertEquals(2, lines1.size)
            assertEquals(lines1.sumOf { it.debit }, lines1.sumOf { it.credit }, 0.01)

            // 2. Modify existing remote transaction in live Firestore Emulator
            val modifiedPayload = JSONObject().put(
                "fields",
                doc1Payload.getJSONObject("fields")
                    .put("amount", JSONObject().put("doubleValue", 52000.0))
                    .put("paidAmount", JSONObject().put("doubleValue", 52000.0))
                    .put("notes", JSONObject().put("stringValue", "Updated in Firestore Emulator"))
            )
            emulatorRequest("PATCH", "$emulatorBase/$txn1Id", modifiedPayload)

            val fetchedModifiedDoc1 = decodeEmulatorDocument(emulatorRequest("GET", "$emulatorBase/$txn1Id"))
            inboundManager.processSnapshotBatch(listOf(txn1Id to fetchedModifiedDoc1))

            val updated1 = db.transactionDao().getTransactionById(txn1Id)!!
            assertEquals(52000.0, updated1.amount, 0.01)
            assertEquals("Updated in Firestore Emulator", updated1.notes)
            val updatedLines1 = db.journalDao().getLinesByEntryId("JE-$txn1Id")
            assertEquals("MODIFIED emulator transaction must keep exactly 2 journal lines", 2, updatedLines1.size)
            assertEquals(52000.0, updatedLines1.sumOf { it.debit }, 0.01)
            assertEquals(52000.0, updatedLines1.sumOf { it.credit }, 0.01)

            // 3. Listener interruption -> remote write while disconnected -> reconnect & replay
            inboundManager.stopListening()
            assertFalse(inboundManager.isListening())

            val doc2Payload = JSONObject().put(
                "fields",
                JSONObject()
                    .put("id", JSONObject().put("stringValue", txn2Id))
                    .put("date", JSONObject().put("timestampValue", "2025-05-11T12:00:00.000Z"))
                    .put("dateString", JSONObject().put("stringValue", "2025-05-11"))
                    .put("type", JSONObject().put("stringValue", "CASH_EXPENSE"))
                    .put("partyName", JSONObject().put("stringValue", "Reconnect Vendor"))
                    .put("description", JSONObject().put("stringValue", "Created while listener stopped"))
                    .put("amount", JSONObject().put("doubleValue", 18000.0))
                    .put("paymentMethod", JSONObject().put("stringValue", "Cash"))
                    .put("cashAccountId", JSONObject().put("stringValue", "acc_cash_muhammad"))
                    .put("paidAmount", JSONObject().put("doubleValue", 18000.0))
                    .put("isReversed", JSONObject().put("booleanValue", false))
            )
            emulatorRequest("PATCH", "$emulatorBase/$txn2Id", doc2Payload)

            assertTrue(inboundManager.startListeningIfAuthorized(adminAuth))
            val listJson = emulatorRequest("GET", emulatorBase)
            val docsArray = listJson.optJSONArray("documents")
            assertNotNull(docsArray)
            val replayBatch = mutableListOf<Pair<String, Map<String, Any?>>>()
            for (i in 0 until docsArray!!.length()) {
                val docObj = docsArray.getJSONObject(i)
                val fullName = docObj.getString("name")
                val id = fullName.substringAfterLast('/')
                if (id == txn1Id || id == txn2Id) {
                    replayBatch += id to decodeEmulatorDocument(docObj)
                }
            }

            // Replaying both existing doc1 (duplicate) and missed doc2
            inboundManager.processSnapshotBatch(replayBatch)
            val saved2 = db.transactionDao().getTransactionById(txn2Id)
            assertNotNull("Missed offline transaction must sync after reconnect", saved2)
            assertEquals(18000.0, saved2!!.amount, 0.01)
            assertTrue(
                "Duplicate doc1 must be skipped on reconnect replay",
                inboundManager.syncState.value.skippedDuplicateCount >= 1
            )

            // Global journal integrity + zero echo to sync_queue
            val allLines = db.journalDao().getAllJournalLinesSync()
            assertEquals(allLines.sumOf { it.debit }, allLines.sumOf { it.credit }, 0.01)
            assertTrue("Inbound emulator sync must not enqueue echo uploads", db.syncQueueDao().getPendingItems().isEmpty())

            // 4. Verify live Firestore Emulator gRPC listener rejects unauthenticated FirebaseFirestore SDK cleanly
            var waited = 0
            while (inboundManager.syncState.value.status == FirestoreInboundSyncManager.InboundSyncStatus.LISTENING && waited < 5000) {
                Shadows.shadowOf(Looper.getMainLooper()).idle()
                Thread.sleep(100)
                waited += 100
            }
            Shadows.shadowOf(Looper.getMainLooper()).idle()
            assertEquals(
                "Live Emulator rules must trigger BLOCKED_UNAUTHORIZED when FirebaseAuth token is absent (lastError=${inboundManager.syncState.value.lastError})",
                FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED,
                inboundManager.syncState.value.status
            )
            inboundManager.shutdown()
            println("=== LIVE FIRESTORE EMULATOR INBOUND SYNC VERIFICATION PASSED ===")
        } finally {
            runCatching { emulatorRequest("DELETE", "$emulatorBase/$txn1Id") }
            runCatching { emulatorRequest("DELETE", "$emulatorBase/$txn2Id") }
        }
    }

    @Test
    fun testAndroidOutboundCollectionMappingValidationRetryAndWriteGuard() = runBlocking {
        // 1. Exact singular/plural Firestore collection mapping
        assertEquals(FirestoreCollections.TRANSACTIONS, SalzaSyncWorker.resolveCollectionName("TRANSACTION"))
        assertEquals(FirestoreCollections.TRANSACTIONS, SalzaSyncWorker.resolveCollectionName("transactions"))
        assertEquals(FirestoreCollections.RAW_BLOCKS, SalzaSyncWorker.resolveCollectionName("RAW_BLOCK"))
        assertEquals(FirestoreCollections.FINISHED_SLABS, SalzaSyncWorker.resolveCollectionName("FINISHED_SLAB"))
        assertEquals(FirestoreCollections.CUTTING_RECORDS, SalzaSyncWorker.resolveCollectionName("CUTTING_RECORD"))
        assertEquals(
            FirestoreCollections.CUTTING_RECORD_FINANCIALS,
            SalzaSyncWorker.resolveCollectionName("CUTTING_RECORD_FINANCIAL")
        )
        assertNull(SalzaSyncWorker.resolveCollectionName("UNKNOWN_TABLE"))

        // 2. LIVE_PRODUCTION_WRITES_ENABLED must be true for live two-way Android <-> Cloud Firestore sync
        assertTrue(SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED)

        // 3. Incomplete transaction payload (no Room entity & missing date/type/amount) must fail validation safely
        assertNull(SalzaSyncWorker.buildValidatedTransactionCreatePayload("TXN-BAD-1", null, "{}"))
        assertNull(
            SalzaSyncWorker.buildValidatedTransactionCreatePayload(
                "TXN-BAD-2",
                null,
                """{"id":"TXN-BAD-2","type":"INVALID_TYPE","date":1700000000000,"amount":500.0}"""
            )
        )

        // 4. Valid Room transaction maps to exact Firestore create & whitelisted update schemas
        val validTxn = TransactionEntity(
            id = "TXN-OUT-VALID-1",
            date = 1746868530000L,
            dateString = "2025-05-10",
            type = TransactionType.CASH_EXPENSE.name,
            partyName = "Yard Fuel Station",
            description = "Diesel generator fuel",
            amount = 18500.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            paidAmount = 10000.0,
            notes = "Initial diesel purchase",
            createdAt = 1746868530500L,
            isReversed = false,
            paymentStatus = "PARTIALLY_PAID",
            purchaseStatus = "FINALIZED"
        )
        val createPayload = SalzaSyncWorker.buildValidatedTransactionCreatePayload(
            entityId = validTxn.id,
            roomTxn = validTxn,
            payloadJson = """{"idempotencyKey":"idem_out_valid_1"}"""
        )
        assertNotNull(createPayload)
        assertEquals("TXN-OUT-VALID-1", createPayload!!["id"])
        assertEquals(1746868530000L, createPayload["date"])
        assertEquals("CASH_EXPENSE", createPayload["type"])
        assertEquals(18500.0, createPayload["amount"] as Double, 0.01)
        assertEquals(false, createPayload["isReversed"])
        assertEquals("FINALIZED", createPayload["purchaseStatus"])
        assertEquals(1L, createPayload["version"])
        assertEquals("idem_out_valid_1", createPayload["idempotencyKey"])

        val updatePayload = SalzaSyncWorker.buildWhitelistedTransactionUpdatePayload(
            entityId = validTxn.id,
            remoteSnapshot = null,
            remoteVersion = 2L,
            roomTxn = validTxn.copy(paidAmount = 18500.0, paymentStatus = "PAID", notes = "Settled in full"),
            payloadJson = "{}"
        )
        assertNotNull(updatePayload)
        assertEquals(3L, updatePayload!!["version"])
        assertEquals(18500.0, updatePayload["paidAmount"] as Double, 0.01)
        assertEquals("PAID", updatePayload["paymentStatus"])
        assertTrue(
            "Update payload keys must be strictly within Firestore rules whitelist",
            updatePayload.keys.all { it in SalzaSyncWorker.TRANSACTION_UPDATE_WHITELIST }
        )

        // 5. Retryable queue query and write guard behavior
        val syncDao = db.syncQueueDao()
        val pendingId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = validTxn.id,
                payloadJson = "{}",
                operation = "INSERT"
            )
        )
        val failedId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-RETRY-2",
                payloadJson = """{"date":1746868530000,"type":"CASH_EXPENSE","amount":1200.0}""",
                operation = "INSERT",
                status = "FAILED",
                retryCount = 1
            )
        )
        val exhaustedId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "TRANSACTION",
                entityId = "TXN-EXHAUSTED-3",
                payloadJson = "{}",
                operation = "INSERT",
                status = "FAILED",
                retryCount = 5
            )
        )
        assertEquals(1, syncDao.getPendingItems().size)
        val retryable = syncDao.getRetryableItems(SalzaSyncWorker.MAX_RETRY_COUNT)
        assertEquals(listOf(pendingId, failedId), retryable.map { it.id })

        val firestore = ensureTestFirebaseApp()

        // When allowEmulatorWrite = false while unauthenticated -> blocked safely without touching queue
        val unauthAdmin = buildAuthManager(uid = null, email = null, role = null)
        val blockedResult = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = unauthAdmin,
            firestoreOverride = firestore,
            allowEmulatorWrite = false
        )
        assertEquals(0, blockedResult.attempted)
        assertTrue(blockedResult.deferredByAuthOrGuard)
        assertEquals(2, syncDao.getRetryableItems(SalzaSyncWorker.MAX_RETRY_COUNT).size)

        // When STAFF tries to run outbound worker -> blocked before touching queue
        val staffAuth = buildAuthManager(uid = "uid_staff", email = "staff@salza.com", role = "STAFF")
        val staffResult = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = staffAuth,
            firestoreOverride = firestore,
            allowEmulatorWrite = true
        )
        assertEquals(0, staffResult.attempted)

        // Permanent failure on corrupt/unknown items keeps exhausted/bad items out of retryable queue
        val badId = syncDao.insertQueueItem(
            SyncQueueEntity(
                entityType = "UNKNOWN_ENTITY",
                entityId = "BAD-1",
                payloadJson = "{}",
                operation = "INSERT"
            )
        )
        syncDao.deleteItem(pendingId)
        syncDao.deleteItem(failedId)
        syncDao.deleteItem(exhaustedId)

        val adminAuth = buildAuthManager(uid = "uid_admin", email = "admin@salza.com", role = "ADMIN")
        val badResult = SalzaSyncWorker.processPendingQueue(
            context = context,
            db = db,
            authManager = adminAuth,
            firestoreOverride = firestore,
            allowEmulatorWrite = true
        )
        assertEquals(1, badResult.attempted)
        assertEquals(1, badResult.failedPermanent)
        assertTrue(syncDao.getRetryableItems(SalzaSyncWorker.MAX_RETRY_COUNT).none { it.id == badId })
    }
}
