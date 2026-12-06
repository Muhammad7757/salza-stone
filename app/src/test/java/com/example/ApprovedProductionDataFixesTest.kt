package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.ProductionDataFixer
import com.example.data.repository.SalzaRepository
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
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApprovedProductionDataFixesTest {

    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        backupManager = BackupManager(db)
        runBlocking {
            InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        }
    }

    @After
    fun teardown() {
        db.close()
    }

    @Test
    fun pr005CompletionJournalDescriptionUpdatesTo40SlabsAnd60117SqftWithoutAlteringAmountsOrCreatingExtraEntries() = runBlocking {
        // Seed PR005 purchase + cutting cost totaling Rs. 221,600 and 40 slabs (25 + 15 = 601.17 sqft)
        val pr005Txn = TransactionEntity(
            id = "TXN-PUR-PR005",
            date = 1760500000000L,
            dateString = "2026-10-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "PR005 Raw Block Purchase",
            amount = 171600.0,
            paymentMethod = "Credit",
            stoneColor = "Black & Gold",
            blockNumber = "PR005",
            weightTons = 17.16,
            ratePerTon = 10000.0,
            freightAmount = 0.0,
            paidAmount = 0.0,
            purchaseStatus = "FINALIZED"
        )
        val pr005Block = RawBlockEntity(
            blockNumber = "PR005",
            purchaseDate = 1760500000000L,
            purchaseDateString = "2026-10-15",
            supplierName = "Sibi Quarry",
            stoneColor = "Black & Gold",
            vehicleNumber = "QTA-101",
            weightTons = 17.16,
            ratePerTon = 10000.0,
            purchaseCost = 171600.0,
            freightCost = 0.0,
            totalLandedCost = 171600.0,
            cuttingStatus = "SLICED",
            cuttingCompany = "Al-Madina Saw",
            cuttingCost = 50000.0,
            totalProductionCost = 221600.0,
            producedSqft = 601.17,
            costPerSqft = 221600.0 / 601.17,
            purchaseStatus = "FINALIZED"
        )
        db.transactionDao().insertTransaction(pr005Txn)
        db.inventoryDao().insertRawBlock(pr005Block)

        val costPerSqft = 221600.0 / 601.17
        val batch1 = FinishedSlabEntity(
            slabId = "SLB-PR005-B1",
            blockNumber = "PR005",
            stoneColor = "Black & Gold",
            dateProduced = 1760600000000L,
            totalSqft = 374.83,
            soldSqft = 0.0,
            availableSqft = 374.83,
            costPerSqft = costPerSqft,
            sellingRatePerSqft = 600.0,
            status = "IN_STOCK",
            lengthInches = 90.0,
            widthInches = 24.0,
            quantityPieces = 25
        )
        val batch2 = FinishedSlabEntity(
            slabId = "SLB-PR005-B2",
            blockNumber = "PR005",
            stoneColor = "Black & Gold",
            dateProduced = 1760700000000L,
            totalSqft = 226.34,
            soldSqft = 0.0,
            availableSqft = 226.34,
            costPerSqft = costPerSqft,
            sellingRatePerSqft = 600.0,
            status = "IN_STOCK",
            lengthInches = 90.0,
            widthInches = 24.0,
            quantityPieces = 15
        )
        db.inventoryDao().insertFinishedSlab(batch1)
        db.inventoryDao().insertFinishedSlab(batch2)

        val jeId = "JE-COMPLETION-PR005-1234-567"
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = jeId,
                transactionId = "COMPLETION-PR005",
                date = 1760600000000L,
                reference = "PR005",
                description = "Cutting Completion for PR005: 374.83 sqft (25 slabs) produced"
            )
        )
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = jeId,
                    accountId = "acc_inv_finished_slabs",
                    accountName = "Finished Slab Inventory",
                    debit = 221600.0,
                    credit = 0.0,
                    description = "Production output: 374.83 sqft from Block PR005"
                ),
                JournalLineEntity(
                    journalEntryId = jeId,
                    accountId = "acc_inv_raw_blocks",
                    accountName = "Raw Block Inventory",
                    debit = 0.0,
                    credit = 171600.0,
                    description = "Raw Block PR005 transferred to finished production"
                ),
                JournalLineEntity(
                    journalEntryId = jeId,
                    accountId = "acc_cogs_cutting",
                    accountName = "Cutting & Processing Cost",
                    debit = 0.0,
                    credit = 50000.0,
                    description = "Cutting charges capitalized into Finished Slabs"
                )
            )
        )

        val preEntriesCount = db.journalDao().getAllJournalEntriesSync().size
        val preLines = db.journalDao().getLinesByEntryId(jeId)

        // Apply approved fix
        val summary1 = repository.applyApprovedProductionDataFixes()
        assertTrue(summary1.pr005DescriptionUpdated)
        assertEquals(jeId, summary1.pr005JournalEntryId)

        // Verify updated description reflects 40 slabs and 601.17 sqft
        val updatedJe = db.journalDao().getEntryById(jeId)!!
        assertTrue("Updated description should include 40 slabs: ${updatedJe.description}", updatedJe.description.contains("40 slabs"))
        assertTrue("Updated description should include 601.17 sqft: ${updatedJe.description}", updatedJe.description.contains("601.17 sqft"))

        // Verify NO extra journal entry created, NO debit/credit line edits, NO cost/inventory/txn changes
        assertEquals(preEntriesCount, db.journalDao().getAllJournalEntriesSync().size)
        val postLines = db.journalDao().getLinesByEntryId(jeId)
        assertEquals(preLines, postLines)
        assertEquals(221600.0, postLines.sumOf { it.debit }, 0.001)
        assertEquals(221600.0, postLines.sumOf { it.credit }, 0.001)
        assertEquals(pr005Block, db.inventoryDao().getRawBlock("PR005"))
        assertEquals(costPerSqft, db.inventoryDao().getFinishedSlab("SLB-PR005-B1")!!.costPerSqft, 0.0001)
        assertEquals(costPerSqft, db.inventoryDao().getFinishedSlab("SLB-PR005-B2")!!.costPerSqft, 0.0001)
        assertEquals(pr005Txn, db.transactionDao().getTransactionById("TXN-PUR-PR005"))

        // Verify audit log recorded
        val logsAfterFirst = db.auditDao().getAllLogsUnboundedSync()
        assertEquals(1, logsAfterFirst.count { it.action == "PR005_JOURNAL_DESCRIPTION_CORRECTED" })

        // Verify idempotency on repeated execution
        val summary2 = repository.applyApprovedProductionDataFixes()
        assertFalse(summary2.pr005DescriptionUpdated)
        assertEquals(1, db.auditDao().getAllLogsUnboundedSync().count { it.action == "PR005_JOURNAL_DESCRIPTION_CORRECTED" })
    }

    @Test
    fun emptyLegacyJournalHeaderIsDeletedOnlyWhenZeroLinesAndPendingRatePurchaseVerified() = runBlocking {
        // Seed historical PENDING_RATE purchase + linked freight + empty JE-TXN-PENDING-923976-369
        val pendingTxn = TransactionEntity(
            id = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
            date = 1760550000000L,
            dateString = "2026-10-16",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "Pending Rate Block BLK-923",
            amount = 25000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Verona",
            blockNumber = "BLK-923",
            weightTons = 16.0,
            ratePerTon = 0.0,
            freightAmount = 25000.0,
            paidAmount = 25000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        // Inject legacy empty journal header
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID,
                transactionId = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
                date = 1760550000000L,
                reference = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
                description = "Empty legacy header"
            )
        )

        val preAudit = backupManager.performIntegrityAudit()
        assertFalse(preAudit.isBalanced)

        val summary1 = repository.applyApprovedProductionDataFixes()
        assertTrue(summary1.emptyPendingJournalRemoved)
        assertEquals(ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID, summary1.removedJournalEntryId)

        // Verify empty header deleted, purchase & linked freight untouched, audit logged, integrity restored
        assertNull(db.journalDao().getEntryById(ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID))
        assertNotNull(db.transactionDao().getTransactionById(ProductionDataFixer.TARGET_EMPTY_TXN_ID))
        val linkedFreight = db.transactionDao().getTransactionById("TXN-FRT-BLK-923")
        assertNotNull(linkedFreight)
        assertFalse(linkedFreight!!.isReversed)
        assertEquals(2, db.journalDao().getLinesByEntryId("JE-TXN-FRT-BLK-923").size)

        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit should now pass with no issues: ${audit.issues}", audit.isBalanced)
        assertEquals(1, db.auditDao().getAllLogsUnboundedSync().count { it.action == "EMPTY_LEGACY_JOURNAL_CLEANED" })

        // Verify idempotency
        val summary2 = repository.applyApprovedProductionDataFixes()
        assertFalse(summary2.emptyPendingJournalRemoved)
        assertEquals(1, db.auditDao().getAllLogsUnboundedSync().count { it.action == "EMPTY_LEGACY_JOURNAL_CLEANED" })
    }

    @Test
    fun emptyJournalHeaderCleanupAbortsIfLinesExistOrLinkedTxnIsNotPendingRatePurchase() = runBlocking {
        // Case A: Header has non-zero lines -> MUST NOT delete
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
                date = 1760550000000L,
                dateString = "2026-10-16",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "Pending purchase with existing line",
                amount = 5000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                purchaseStatus = "PENDING_RATE"
            )
        )
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID,
                transactionId = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
                date = 1760550000000L,
                reference = ProductionDataFixer.TARGET_EMPTY_TXN_ID,
                description = "Has line"
            )
        )
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID,
                    accountId = "acc_exp_freight",
                    accountName = "Freight",
                    debit = 5000.0,
                    credit = 0.0,
                    description = "Existing line"
                )
            )
        )

        val resWithLine = repository.applyApprovedProductionDataFixes()
        assertFalse(resWithLine.emptyPendingJournalRemoved)
        assertNotNull(db.journalDao().getEntryById(ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID))
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "EMPTY_LEGACY_JOURNAL_CLEANED" })

        // Case B: Header has 0 lines, but linked transaction is FINALIZED (not PENDING_RATE) -> MUST NOT delete
        db.journalDao().deleteLinesByEntryId(ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID)
        db.transactionDao().insertTransaction(
            db.transactionDao().getTransactionById(ProductionDataFixer.TARGET_EMPTY_TXN_ID)!!
                .copy(purchaseStatus = "FINALIZED")
        )

        val resNotPending = repository.applyApprovedProductionDataFixes()
        assertFalse(resNotPending.emptyPendingJournalRemoved)
        assertNotNull(db.journalDao().getEntryById(ProductionDataFixer.TARGET_EMPTY_JOURNAL_ID))
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "EMPTY_LEGACY_JOURNAL_CLEANED" })
    }

    @Test
    fun gr001ProductionBackupFixCorrectsOnlyCuttingCostAndPreservesAllFinancialAndOtherBlockRecords() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val backupFile = java.io.File("public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
            .takeIf { it.exists() }
            ?: java.io.File("/app/applet/public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
        assertTrue("Production backup JSON should exist for read-only verification", backupFile.exists())

        val restoreResult = backupManager.restoreBackupFromJson(backupFile.readText())
        assertTrue("Backup restore into isolated in-memory DB should succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)

        // Pre-fix assertions on exact production snapshot
        val preGr001 = db.inventoryDao().getRawBlock("GR001")!!
        assertEquals(479200.0, preGr001.cuttingCost, 0.001)
        val preCutRecord = db.inventoryDao().getCuttingRecordById("CUT-GR001-3907")!!
        assertEquals(239600.0, preCutRecord.totalCuttingCost, 0.001)
        val preCutTxn = db.transactionDao().getTransactionById("TXN-CUT-GR001-3907")!!
        assertEquals(239600.0, preCutTxn.amount, 0.001)
        val preCutJeLines = db.journalDao().getLinesByEntryId("JE-TXN-CUT-GR001-3907")
        assertEquals(239600.0, preCutJeLines.sumOf { it.debit }, 0.001)
        assertEquals(239600.0, preCutJeLines.sumOf { it.credit }, 0.001)

        // Snapshots of all other records to verify zero collateral mutation
        val preOtherBlocks = db.inventoryDao().getAllRawBlocksSync().filter { it.blockNumber != "GR001" && it.blockNumber != "RF003" }
        val preTransactions = db.transactionDao().getAllTransactionsSync()
        val preJournalEntries = db.journalDao().getAllJournalEntriesSync()
        val preJournalLines = db.journalDao().getAllJournalLinesSync()
        val preCuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()
        val preFinishedSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        val preAccounts = db.accountDao().getAllAccountsSync()

        // Apply approved fix with backupContext (creates recoverable pre-fix backup file before mutating)
        val summary1 = repository.applyApprovedProductionDataFixes(context)
        assertTrue("GR001 correction should apply when all checks pass: ${summary1.gr001VerificationMessage}", summary1.gr001CuttingCostCorrected)
        assertEquals(479200.0, summary1.gr001OldCuttingCost!!, 0.001)
        assertEquals(239600.0, summary1.gr001NewCuttingCost!!, 0.001)
        assertNotNull("Recoverable pre-fix backup file should be written before updating GR001", summary1.gr001BackupFilePath)
        assertTrue(java.io.File(summary1.gr001BackupFilePath!!).exists())

        // Verify ONLY GR001.cuttingCost changed (and RF003 approved supplier/date fix)
        val postGr001 = db.inventoryDao().getRawBlock("GR001")!!
        assertEquals(239600.0, postGr001.cuttingCost, 0.001)
        assertEquals(preGr001.copy(cuttingCost = 239600.0), postGr001)
        assertTrue("RF003 correction should also apply on production backup", summary1.rf003SupplierCorrected)

        // Verify PR005, other blocks, transactions, journal entries/lines, cutting records, slabs, accounts unchanged
        assertEquals(preOtherBlocks, db.inventoryDao().getAllRawBlocksSync().filter { it.blockNumber != "GR001" && it.blockNumber != "RF003" })
        assertEquals(preTransactions, db.transactionDao().getAllTransactionsSync())
        assertEquals(preJournalEntries, db.journalDao().getAllJournalEntriesSync())
        assertEquals(preJournalLines, db.journalDao().getAllJournalLinesSync())
        assertEquals(preCuttingRecords, db.inventoryDao().getAllCuttingRecordsSync())
        assertEquals(preFinishedSlabs, db.inventoryDao().getAllFinishedSlabsSync())
        assertEquals(preAccounts, db.accountDao().getAllAccountsSync())

        // Verify global accounting integrity
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Global accounting integrity must pass with zero issues: ${audit.issues}", audit.isBalanced)
        assertEquals(0.0, audit.delta, 0.001)

        // Verify audit log recorded
        val gr001Logs = db.auditDao().getAllLogsUnboundedSync().filter { it.action == "GR001_CUTTING_COST_CORRECTED" }
        assertEquals(1, gr001Logs.size)
        assertTrue(gr001Logs.first().details.contains("479,200.00"))
        assertTrue(gr001Logs.first().details.contains("239,600.00"))

        // Verify idempotency
        val summary2 = repository.applyApprovedProductionDataFixes(context)
        assertFalse(summary2.gr001CuttingCostCorrected)
        assertEquals(1, db.auditDao().getAllLogsUnboundedSync().count { it.action == "GR001_CUTTING_COST_CORRECTED" })
    }

    @Test
    fun gr001CorrectionAbortsSafelyIfAnyVerificationFails() = runBlocking {
        val backupFile = java.io.File("public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
            .takeIf { it.exists() }
            ?: java.io.File("/app/applet/public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
        assertTrue(backupFile.exists())
        assertTrue(backupManager.restoreBackupFromJson(backupFile.readText()).isSuccess)

        // Tamper CUT-GR001-3907 amount so verification fails
        val cutRec = db.inventoryDao().getCuttingRecordById("CUT-GR001-3907")!!
        db.inventoryDao().updateCuttingRecord(cutRec.copy(totalCuttingCost = 250000.0))

        val summary = repository.applyApprovedProductionDataFixes()
        assertFalse(summary.gr001CuttingCostCorrected)
        assertEquals(479200.0, db.inventoryDao().getRawBlock("GR001")!!.cuttingCost, 0.001)
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "GR001_CUTTING_COST_CORRECTED" })
    }
}
