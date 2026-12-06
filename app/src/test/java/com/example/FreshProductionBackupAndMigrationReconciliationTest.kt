package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.FirestoreCollections
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.json.JSONArray
import org.json.JSONObject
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
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class FreshProductionBackupAndMigrationReconciliationTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupManager: BackupManager

    private lateinit var oldBackupFile: File
    private lateinit var oldBackupJson: String

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db, context)
        backupManager = BackupManager(db)

        val candidates = listOf(
            File("public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json"),
            File("../public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
        )
        oldBackupFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate November 22 backup JSON in ${candidates.map { it.absolutePath }}")
        oldBackupJson = oldBackupFile.readText(Charsets.UTF_8)
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private fun sha256(bytes: ByteArray): String {
        val digest = MessageDigest.getInstance("SHA-256")
        return digest.digest(bytes).joinToString("") { "%02x".format(it) }
    }

    @Test
    fun executeFreshProductionBackupAndFullReconciliation() = runBlocking {
        println("=== STAGE 1: RESTORING ORIGINAL PRODUCTION BACKUP INTO ROOM V6 ===")
        val restoreOldResult = backupManager.restoreBackupFromJson(oldBackupJson)
        assertTrue("Restoring original backup must succeed: ${restoreOldResult.exceptionOrNull()}", restoreOldResult.isSuccess)

        val preAudit = backupManager.performIntegrityAudit()
        assertTrue("Pre-audit must be balanced: delta=${preAudit.delta}", preAudit.isBalanced)
        println("Pre-reconciliation global delta: ${preAudit.delta}")

        println("=== STAGE 2: EXECUTING STARTUP RECONCILIATION & APPROVED FIXES ===")
        val reconciliationSummary = repository.reconcileHistoricalReversals()
        println("Historical reversals: repairedBlocks=${reconciliationSummary.repairedBlocksCount}, restoredPending=${reconciliationSummary.restoredPendingBlocksCount}")

        val approvedFixSummary = repository.applyApprovedProductionDataFixes(context)
        println("PR005 description updated: ${approvedFixSummary.pr005DescriptionUpdated}")
        println("Empty legacy journal removed: ${approvedFixSummary.emptyPendingJournalRemoved} (${approvedFixSummary.removedJournalEntryId})")
        println("GR001 cutting cost corrected: ${approvedFixSummary.gr001CuttingCostCorrected} (from ${approvedFixSummary.gr001OldCuttingCost} to ${approvedFixSummary.gr001NewCuttingCost})")
        println("RF003 supplier corrected: ${approvedFixSummary.rf003SupplierCorrected} (from ${approvedFixSummary.rf003OldSupplierName} to ${approvedFixSummary.rf003NewSupplierName}, date=${approvedFixSummary.rf003NewPurchaseDateString})")

        val postAudit = backupManager.performIntegrityAudit()
        assertTrue("Post-audit must be balanced: delta=${postAudit.delta}", postAudit.isBalanced)
        assertEquals(0.0, postAudit.delta, 0.001)

        println("=== STAGE 3: GENERATING FRESH COMPLETE BACKUP PAYLOAD ===")
        val freshPayload = backupManager.createCompleteBackupPayload()
        val freshJson = freshPayload.jsonString
        val freshCounts = freshPayload.expectedCounts

        val verifyCompleteness = backupManager.verifyBackupJsonCompleteness(freshJson, freshCounts)
        assertTrue("Fresh backup completeness verification failed: ${verifyCompleteness.exceptionOrNull()}", verifyCompleteness.isSuccess)

        val freshBytes = freshJson.toByteArray(Charsets.UTF_8)
        val freshSha256 = sha256(freshBytes)
        val hashPrefix = freshSha256.take(8)
        val timestampStr = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val freshFileName = "SalZaStone_Backup_${timestampStr}_$hashPrefix.json"

        val targetDir = oldBackupFile.parentFile ?: File("public/assets/aistudio")
        val freshBackupFile = File(targetDir, freshFileName)
        freshBackupFile.writeText(freshJson, Charsets.UTF_8)
        println("Fresh backup written to: ${freshBackupFile.absolutePath}")
        println("File size: ${freshBackupFile.length()} bytes")
        println("SHA-256: $freshSha256")

        println("=== STAGE 4: GENERATING MIGRATION MANIFESTS FOR BOTH BACKUPS ===")
        val actorUid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2"
        val actorEmail = "hayatmines2020@gmail.com"

        val oldReport = CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = oldBackupJson,
            sourcePath = oldBackupFile.name,
            orgId = "salza_hq",
            migrationActorUid = actorUid,
            migrationActorEmail = actorEmail
        )

        val freshReport = CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = freshJson,
            sourcePath = freshFileName,
            orgId = "salza_hq",
            migrationActorUid = actorUid,
            migrationActorEmail = actorEmail
        )

        assertTrue("Old report can proceed", oldReport.canSafelyProceedToLiveMigration)
        assertTrue("Fresh report can proceed: errors=${freshReport.errors}", freshReport.canSafelyProceedToLiveMigration)
        assertTrue("Fresh report errors must be empty: ${freshReport.errors}", freshReport.errors.isEmpty())

        println("OLD Backup Record Counts: ${oldReport.recordCounts}")
        println("FRESH Backup Record Counts: ${freshReport.recordCounts}")
        println("OLD Projected Firestore Docs: ${oldReport.totalProjectedFirestoreDocs}")
        println("FRESH Projected Firestore Docs: ${freshReport.totalProjectedFirestoreDocs}")

        println("=== STAGE 5: COMPARING NOVEMBER 22 VS FRESH BACKUP MANIFEST ===")
        // Compare record counts by table
        val oldParsed = JSONObject(oldBackupJson)
        val freshParsed = JSONObject(freshJson)

        val tables = listOf(
            "accounts", "transactions", "journal_entries", "journal_lines",
            "raw_blocks", "finished_slabs", "cutting_records", "stone_colors",
            "slab_widths", "audit_logs"
        )

        for (table in tables) {
            val oldCount = oldParsed.getJSONArray(table).length()
            val freshCount = freshParsed.getJSONArray(table).length()
            val diff = freshCount - oldCount
            println("Table '$table': Old=$oldCount, Fresh=$freshCount, Diff=$diff")
        }

        // Compare Firestore collections
        val oldCollCounts = oldReport.collectionPreviews.associate { it.firestoreCollection to it.projectedDocumentCount }
        val freshCollCounts = freshReport.collectionPreviews.associate { it.firestoreCollection to it.projectedDocumentCount }

        println("\n--- FIRESTORE COLLECTION COUNTS COMPARISON ---")
        for ((coll, freshC) in freshCollCounts) {
            val oldC = oldCollCounts[coll] ?: 0
            println("Collection '$coll': Old=$oldC, Fresh=$freshC (Diff=${freshC - oldC})")
        }

        println("=== STAGE 6: RECALCULATING FINANCIAL TOTALS & TRIAL BALANCE ===")
        val allAccounts = db.accountDao().getAllAccountsSync()
        val allJournalLines = db.journalDao().getAllJournalLinesSync()
        val allRawBlocks = db.inventoryDao().getAllRawBlocksSync()
        val allFinishedSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        val allCuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()

        val totalDebits = allJournalLines.sumOf { it.debit }
        val totalCredits = allJournalLines.sumOf { it.credit }
        val delta = abs(totalDebits - totalCredits)
        println("Trial Balance: Total Debits = Rs. $totalDebits, Total Credits = Rs. $totalCredits, Delta = Rs. $delta")
        assertEquals(0.0, delta, 0.001)

        // Raw Block Inventory Valuation
        val rawBlocksInYard = allRawBlocks.filter { it.cuttingStatus == "RAW" || it.cuttingStatus == "PROCESSING" }
        val rawYardTons = rawBlocksInYard.sumOf { it.weightTons }
        val rawYardLandedValue = rawBlocksInYard.sumOf { it.totalLandedCost }
        println("Raw Block Yard Inventory: ${rawBlocksInYard.size} blocks, $rawYardTons tons, Landed Value = Rs. $rawYardLandedValue")

        // Finished Slab Inventory Valuation
        val availableSlabs = allFinishedSlabs.filter { it.availableSqft > 0 && it.status != "REVERSED" && it.status != "SOLD_OUT" }
        val availablePieces = availableSlabs.sumOf { it.quantityPieces }
        val availableSqft = availableSlabs.sumOf { it.availableSqft }
        val slabCostValuation = availableSlabs.sumOf { it.availableSqft * it.costPerSqft }
        println("Finished Slab Inventory: ${availableSlabs.size} lots, $availablePieces pieces, $availableSqft sqft, Cost Valuation = Rs. $slabCostValuation")

        // WIP Cutting Valuation
        val wipCuttingRecords = allCuttingRecords.filter { it.status == "DISPATCHED" || it.status == "PROCESSING" || it.status == "PARTIAL" }
        val wipTotalCost = wipCuttingRecords.sumOf { it.totalCuttingCost }
        println("Cutting WIP: ${wipCuttingRecords.size} active records, Total Cutting Charges = Rs. $wipTotalCost")

        // Supplier Balances (Credit minus Debit for Liabilities)
        val supplierAccounts = allAccounts.filter { it.category == AccountCategory.LIABILITY.name && it.subCategory == "PAYABLE" }
        println("\n--- SUPPLIER & CREDITOR BALANCES ---")
        for (acc in supplierAccounts) {
            val lines = allJournalLines.filter { it.accountId == acc.id }
            val netBalance = acc.openingBalance + lines.sumOf { it.credit } - lines.sumOf { it.debit }
            println("Account ${acc.code} (${acc.name}): Net Payable = Rs. $netBalance")
        }

        // Freight Accounts
        val freightExpenseLines = allJournalLines.filter { it.accountId == "acc_exp_freight" }
        val totalFreightExpense = freightExpenseLines.sumOf { it.debit } - freightExpenseLines.sumOf { it.credit }
        val freightPayableLines = allJournalLines.filter { it.accountId == "acc_freight_payable" }
        val freightPayableAcc = allAccounts.find { it.id == "acc_freight_payable" }
        val totalFreightPayable = (freightPayableAcc?.openingBalance ?: 0.0) + freightPayableLines.sumOf { it.credit } - freightPayableLines.sumOf { it.debit }
        println("Total Freight Expense: Rs. $totalFreightExpense")
        println("Total Freight Payable: Rs. $totalFreightPayable (Must be 0.00)")
        assertEquals(0.0, totalFreightPayable, 0.001)

        // Profit & Loss
        val revAccounts = allAccounts.filter { it.category == AccountCategory.REVENUE.name }
        val totalRevenue = revAccounts.sumOf { acc ->
            val lines = allJournalLines.filter { it.accountId == acc.id }
            lines.sumOf { it.credit } - lines.sumOf { it.debit }
        }
        val cogsAccounts = allAccounts.filter { it.category == AccountCategory.COGS.name }
        val totalCogs = cogsAccounts.sumOf { acc ->
            val lines = allJournalLines.filter { it.accountId == acc.id }
            lines.sumOf { it.debit } - lines.sumOf { it.credit }
        }
        val grossProfit = totalRevenue - totalCogs

        val expAccounts = allAccounts.filter { it.category == AccountCategory.EXPENSE.name }
        val totalExpenses = expAccounts.sumOf { acc ->
            val lines = allJournalLines.filter { it.accountId == acc.id }
            lines.sumOf { it.debit } - lines.sumOf { it.credit }
        }
        val netProfit = grossProfit - totalExpenses
        println("\n--- PROFIT & LOSS SUMMARY ---")
        println("Total Sales Revenue : Rs. $totalRevenue")
        println("Total COGS          : Rs. $totalCogs")
        println("Gross Profit        : Rs. $grossProfit")
        println("Operating Expenses  : Rs. $totalExpenses")
        println("Net Profit / (Loss) : Rs. $netProfit")

        println("=== STAGE 7: RESTORING NEW BACKUP IN ISOLATED TEST DB ===")
        val isolatedDb = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val isolatedBackupManager = BackupManager(isolatedDb)

        val restoreResult = isolatedBackupManager.restoreBackupFromJson(freshJson)
        assertTrue("Restoring fresh backup in isolated DB must succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)

        val isolatedAudit = isolatedBackupManager.performIntegrityAudit()
        assertTrue("Isolated restored DB must be perfectly balanced: delta=${isolatedAudit.delta}", isolatedAudit.isBalanced)
        assertEquals(0.0, isolatedAudit.delta, 0.001)

        val restoredLines = isolatedDb.journalDao().getAllJournalLinesSync()
        assertEquals(allJournalLines.size, restoredLines.size)
        assertEquals(totalDebits, restoredLines.sumOf { it.debit }, 0.001)
        assertEquals(totalCredits, restoredLines.sumOf { it.credit }, 0.001)
        isolatedDb.close()

        println("=== RECONCILIATION COMPLETE & VERIFIED 100% ===")
    }
}
