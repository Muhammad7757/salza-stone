package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.CloudMigrationScript
import com.example.data.cloud.FirestoreCollections
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase3c8AccountingAndMigrationFixTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupFile: File
    private lateinit var backupJson: String

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)

        val candidates = listOf(
            File("public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json"),
            File("../public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
        )
        backupFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate production backup JSON in ${candidates.map { it.absolutePath }}")
        backupJson = backupFile.readText(Charsets.UTF_8)
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testProductionBackupDryRunMappingFinancialSplitAndDeterministicIds() = runBlocking {
        val actorUid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2"
        val actorEmail = "hayatmines2020@gmail.com"

        val report1 = CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = backupJson,
            sourcePath = backupFile.name,
            orgId = "salza_hq",
            migrationActorUid = actorUid,
            migrationActorEmail = actorEmail
        )
        val report2 = CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = backupJson,
            sourcePath = backupFile.name,
            orgId = "salza_hq",
            migrationActorUid = actorUid,
            migrationActorEmail = actorEmail
        )

        assertTrue("Errors must be empty: ${report1.errors}", report1.errors.isEmpty())
        assertTrue(report1.canSafelyProceedToLiveMigration)
        assertTrue(report1.isDryRunOnly)
        assertEquals(358, report1.totalSourceRecords)
        assertEquals(411, report1.totalProjectedFirestoreDocs)
        assertEquals(13, report1.tableMappings.size)
        assertTrue(report1.migrationPlan.batches.all { it.operationCount <= CloudMigrationScript.MAX_OPS_PER_BATCH })

        val allDocs1 = report1.migrationPlan.batches.flatMap { it.operations }
        val allDocs2 = report2.migrationPlan.batches.flatMap { it.operations }

        // Repeated dry-runs must be 100% deterministic in doc IDs, idempotency keys, and payloads
        assertEquals(
            allDocs1.map { Triple(it.fullPath, it.idempotencyKey, it.payload.toString()) },
            allDocs2.map { Triple(it.fullPath, it.idempotencyKey, it.payload.toString()) }
        )

        // Required `id` fields present in accounts, transactions, journal_entries, journal_lines, cutting_records
        val requiredIdCollections = setOf(
            FirestoreCollections.ACCOUNTS,
            FirestoreCollections.TRANSACTIONS,
            FirestoreCollections.JOURNAL_ENTRIES,
            FirestoreCollections.JOURNAL_LINES,
            FirestoreCollections.CUTTING_RECORDS
        )
        allDocs1.filter { it.collection in requiredIdCollections }.forEach { doc ->
            assertEquals(
                "Document ${doc.fullPath} must include matching `id` field",
                doc.documentId,
                doc.payload["id"]
            )
        }

        // Financial fields must be stripped from operational raw_blocks & finished_slabs
        val forbiddenRawFinKeys = setOf(
            "supplierName", "ratePerTon", "purchaseCost", "freightCost", "totalLandedCost",
            "cuttingCost", "additionalCuttingCharges", "totalProductionCost",
            "costPerSqft", "saleAmount", "buyerName", "provisionalRate"
        )
        val rawDocs = allDocs1.filter { it.collection == FirestoreCollections.RAW_BLOCKS }
        val rawFinDocs = allDocs1.filter { it.collection == FirestoreCollections.RAW_BLOCK_FINANCIALS }
        assertEquals(10, rawDocs.size)
        assertEquals(10, rawFinDocs.size)
        rawDocs.forEach { doc ->
            assertTrue(
                "Operational raw_blocks doc ${doc.documentId} leaked financial fields",
                doc.payload.keys.intersect(forbiddenRawFinKeys).isEmpty()
            )
        }
        rawFinDocs.forEach { doc ->
            assertTrue("Financial companion ${doc.documentId} missing supplierName", doc.payload.containsKey("supplierName"))
            assertTrue("Financial companion ${doc.documentId} missing totalLandedCost", doc.payload.containsKey("totalLandedCost"))
        }

        val forbiddenSlabFinKeys = setOf("costPerSqft", "sellingRatePerSqft", "totalValuation")
        val slabDocs = allDocs1.filter { it.collection == FirestoreCollections.FINISHED_SLABS }
        val slabFinDocs = allDocs1.filter { it.collection == FirestoreCollections.FINISHED_SLAB_FINANCIALS }
        assertEquals(40, slabDocs.size)
        assertEquals(40, slabFinDocs.size)
        slabDocs.forEach { doc ->
            assertTrue(
                "Operational finished_slabs doc ${doc.documentId} leaked financial fields",
                doc.payload.keys.intersect(forbiddenSlabFinKeys).isEmpty()
            )
        }
        slabFinDocs.forEach { doc ->
            assertTrue("Slab financial companion ${doc.documentId} missing costPerSqft", doc.payload.containsKey("costPerSqft"))
        }

        // Audit logs must preserve historicalTimestampMs, use authenticated migrationActor, and NEVER invent authorUid
        val logDocs = allDocs1.filter { it.collection == FirestoreCollections.AUDIT_LOGS }
        assertEquals(72, logDocs.size)
        logDocs.forEach { doc ->
            assertEquals(true, doc.payload["isMigratedHistoricalLog"])
            val ts = doc.payload["timestamp"] as com.google.firebase.Timestamp
            assertEquals(ts.toDate().time, doc.payload["historicalTimestampMs"])
            assertEquals(actorUid, doc.payload["migrationActorUid"])
            assertEquals(actorEmail, doc.payload["migrationActorEmail"])
            assertNull("Must never invent historical authorUid", doc.payload["authorUid"])
            assertNull("Must never invent historical authorEmail", doc.payload["authorEmail"])
        }

        // Offline dry run without actor must not invent actor identities either
        val unauthReport = CloudMigrationDryRunEngine.executeDryRunFromJson(backupJson, backupFile.name, orgId = "salza_hq")
        val unauthLogs = unauthReport.migrationPlan.batches.flatMap { it.operations }
            .filter { it.collection == FirestoreCollections.AUDIT_LOGS }
        unauthLogs.forEach { doc ->
            assertNull(doc.payload["authorUid"])
            assertNull(doc.payload["migrationActorUid"])
        }
    }

    @Test
    fun testShuffledAuditLogsAndJournalLinesProduceIdenticalDocumentIdsAndSkipExistingImmutableDocs() = runBlocking {
        val baseline = CloudMigrationDryRunEngine.executeDryRunFromJson(backupJson, "baseline.json", orgId = "salza_hq")

        val root = JSONObject(backupJson)
        val reversedLogs = JSONArray().apply {
            val orig = root.getJSONArray("audit_logs")
            for (i in orig.length() - 1 downTo 0) {
                put(orig.getJSONObject(i))
            }
        }
        val reversedLines = JSONArray().apply {
            val orig = root.getJSONArray("journal_lines")
            for (i in orig.length() - 1 downTo 0) {
                val obj = JSONObject(orig.getJSONObject(i).toString())
                obj.remove("id") // Even if SQLite auto-IDs are absent/renumbered
                put(obj)
            }
        }
        root.put("audit_logs", reversedLogs)
        root.put("journal_lines", reversedLines)

        val shuffled = CloudMigrationDryRunEngine.executeDryRunFromJson(root.toString(), "shuffled.json", orgId = "salza_hq")

        val baselineAudit = baseline.migrationPlan.batches.flatMap { it.operations }
            .filter { it.collection == FirestoreCollections.AUDIT_LOGS }
            .associate { it.documentId to it.idempotencyKey }
        val shuffledAudit = shuffled.migrationPlan.batches.flatMap { it.operations }
            .filter { it.collection == FirestoreCollections.AUDIT_LOGS }
            .associate { it.documentId to it.idempotencyKey }
        assertEquals("Audit log doc IDs must be content-based, never array-position dependent", baselineAudit, shuffledAudit)

        val baselineLines = baseline.migrationPlan.batches.flatMap { it.operations }
            .filter { it.collection == FirestoreCollections.JOURNAL_LINES }
            .associate { it.documentId to it.idempotencyKey }
        val shuffledLines = shuffled.migrationPlan.batches.flatMap { it.operations }
            .filter { it.collection == FirestoreCollections.JOURNAL_LINES }
            .associate { it.documentId to it.idempotencyKey }
        assertEquals("Journal line doc IDs must survive array reordering and renumbering", baselineLines, shuffledLines)

        // Verify immutable & existing doc skip logic even with a fresh checkpoint
        val allOps = baseline.migrationPlan.batches.flatMap { it.operations }
        val existingSamplePaths = setOf(
            allOps.first { it.collection == FirestoreCollections.JOURNAL_ENTRIES }.fullPath,
            allOps.first { it.collection == FirestoreCollections.JOURNAL_LINES }.fullPath,
            allOps.first { it.collection == FirestoreCollections.AUDIT_LOGS }.fullPath
        )
        val freshCheckpoint = CloudMigrationScript.MigrationCheckpoint("salza_hq")
        val execResult = CloudMigrationScript.simulateDryRunExecution(
            plan = baseline.migrationPlan,
            checkpoint = freshCheckpoint,
            existingDocumentPaths = existingSamplePaths
        )
        assertTrue(execResult.success)
        assertEquals(0, execResult.liveWritesPerformed)
        assertEquals(3, execResult.skippedExistingDocuments)
        assertEquals(baseline.totalProjectedFirestoreDocs - 3, execResult.simulatedOperationsProcessed)
    }

    @Test
    fun testProductionBackupAccountingFixesMatchAndroidAndWebTargets() = runBlocking {
        val snap = CloudMigrationDryRunEngine.parseBackupJson(backupJson, backupFile.name)

        // Load exact production snapshot into in-memory Room DB read-only
        db.accountDao().insertAccounts(snap.accounts)
        snap.stoneColors.forEach { db.stoneColorDao().insertStoneColor(it) }
        snap.slabWidths.forEach { db.slabWidthDao().insertWidth(it) }
        snap.rawBlocks.forEach { db.inventoryDao().insertRawBlock(it) }
        snap.finishedSlabs.forEach { db.inventoryDao().insertFinishedSlab(it) }
        snap.cuttingRecords.forEach { db.inventoryDao().insertCuttingRecord(it) }
        snap.transactions.forEach { db.transactionDao().insertTransaction(it) }
        snap.journalEntries.forEach { db.journalDao().insertJournalEntry(it) }
        db.journalDao().insertJournalLines(snap.journalLines)
        snap.auditLogs.forEach { db.auditDao().insertLog(it) }

        // 1. P&L remains unchanged (-116,840.00)
        val pnl = repository.getProfitAndLoss()
        assertEquals(-116840.0, pnl.netProfit, 0.01)

        // 2. Balance Sheet difference of Rs. 561,450 is resolved via Cutting Work-in-Progress (Unallocated)
        val bs = repository.getBalanceSheet()
        assertEquals(-70130.0, bs.totalAssets, 0.01)
        assertEquals(-70130.0, bs.totalLiabilitiesAndEquity, 0.01)
        assertTrue("Balance Sheet must balance to 0.00", abs(bs.totalAssets - bs.totalLiabilitiesAndEquity) < 0.01)
        val wipItem = bs.currentAssets.firstOrNull { it.name == "Cutting Work-in-Progress (Unallocated)" }
        assertEquals(561450.0, wipItem?.amount ?: 0.0, 0.01)

        // 3. Cash in Hand excludes EXPENSE accounts containing "cash" in ID (+165,931 overstatement fixed)
        val dash = repository.dashboardSummary.first()
        assertEquals(-1356360.0, dash.cashInHand, 0.01)
        assertEquals(-654731.0, dash.muhammadCash, 0.01)
        assertEquals(-701629.0, dash.salmanCash, 0.01)

        // 4. Cutter Ledger activeBlocks aligns with Web (includes PARTIAL PR005 plus PROCESSING RF003 & GR001)
        val cutters = repository.getCutterLedgerSummaries()
        val allActiveBlocks = cutters.flatMap { it.activeBlocks }.toSet()
        assertTrue("activeBlocks must include PARTIAL PR005", "PR005" in allActiveBlocks)
        assertTrue("activeBlocks must include PROCESSING RF003", "RF003" in allActiveBlocks)
        assertTrue("activeBlocks must include PROCESSING GR001", "GR001" in allActiveBlocks)

        // 5. Stone color breakdown merges "Red Fantasy" and "red fantasy" case-insensitively
        val breakdown = repository.getStoneBreakdown()
        val redFantasyRows = breakdown.filter { it.color.equals("Red Fantasy", ignoreCase = true) }
        assertEquals("Duplicate Red Fantasy variants must merge into one row", 1, redFantasyRows.size)
        assertEquals("Red Fantasy", redFantasyRows.first().color)
        assertFalse(
            "Breakdown must have unique lowercase color names",
            breakdown.map { it.color.lowercase() }.distinct().size != breakdown.size
        )

        // Verify Trial Balance stays balanced
        val tb = repository.getTrialBalance()
        assertTrue(abs(tb.sumOf { it.debit } - tb.sumOf { it.credit }) < 0.01)
    }

    @Test
    fun testCashExpenseAccountCannotInflateDashboardCashEvenIfIdContainsCashOrBank() = runBlocking {
        db.accountDao().insertAccounts(
            listOf(
                AccountEntity("acc_cash_muhammad", "1010", "Muhammad Account", AccountCategory.ASSET.name, AccountSubCategory.CASH.name, "CASH_HOLDER", isSystem = true, openingBalance = 100000.0),
                AccountEntity("acc_exp_cash_petty", "6CAS", "Cash Expense: Petty", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, "EXPENSE_PARTY", isSystem = false, openingBalance = 0.0),
                AccountEntity("acc_exp_bank_fee", "6BNK", "Bank Charges Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, "EXPENSE_PARTY", isSystem = false, openingBalance = 0.0)
            )
        )
        val dash = repository.dashboardSummary.first()
        assertEquals(100000.0, dash.cashInHand, 0.01)
    }
}
