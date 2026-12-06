package com.example

import android.app.Application
import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasText
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.ui.SalzaViewModel
import com.example.ui.screens.InventoryScreen
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class HistoricalPendingRateReconciliationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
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
        db.close()
    }

    @Test
    fun testHistoricalPendingRateReconciliationRestoresMissingBlocksAndIsIdempotent() = runBlocking {
        // 1. Seed older historical Pending Rate Purchase transaction whose RawBlock was NEVER created (pre-fix state)
        val missingBlockPurchase = TransactionEntity(
            id = "TXN-PENDING-HIST-101",
            date = 1760500000000L,
            dateString = "2026-10-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Old Quarry",
            description = "Pending Rate Purchase of Block #BLK-HIST-101 from Sibi Old Quarry",
            amount = 28000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black & Gold",
            blockNumber = "#BLK-HIST-101",
            vehicleNumber = "QTA-991",
            weightTons = 22.5,
            ratePerTon = 0.0,
            freightAmount = 28000.0,
            paidAmount = 28000.0,
            notes = "Historical pending rate entry before block inventory fix",
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID"
        )
        db.transactionDao().insertTransaction(missingBlockPurchase)

        // Linked Freight Expense & Cash payment posted at original purchase time (no Supplier Payable)
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-FRT-BLK-HIST-101",
                date = 1760500000000L,
                dateString = "2026-10-15",
                type = TransactionType.FREIGHT.name,
                partyName = "Sibi Old Quarry",
                description = "Freight Paid for Pending Block #BLK-HIST-101",
                amount = 28000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black & Gold",
                blockNumber = "BLK-HIST-101",
                vehicleNumber = "QTA-991",
                freightAmount = 28000.0,
                paidAmount = 28000.0,
                parentInvoiceId = "TXN-PENDING-HIST-101",
                paymentStatus = "PAID",
                purchaseStatus = "FINALIZED"
            )
        )
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = "JE-TXN-FRT-BLK-HIST-101",
                transactionId = "TXN-FRT-BLK-HIST-101",
                date = 1760500000000L,
                reference = "TXN-FRT-BLK-HIST-101",
                description = "Freight Expense for Pending Block #BLK-HIST-101"
            )
        )
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = "JE-TXN-FRT-BLK-HIST-101",
                    accountId = "acc_exp_freight",
                    accountName = "Freight & Transportation Expense",
                    debit = 28000.0,
                    credit = 0.0,
                    description = "Freight Expense for pending block #BLK-HIST-101"
                ),
                JournalLineEntity(
                    journalEntryId = "JE-TXN-FRT-BLK-HIST-101",
                    accountId = "acc_cash_muhammad",
                    accountName = "Muhammad Cash Account",
                    debit = 0.0,
                    credit = 28000.0,
                    description = "Freight paid from cash"
                )
            )
        )

        // 2. Seed an already-present valid Pending Rate Purchase + Block (must be SKIPPED, no duplicate)
        val okPendingTxn = TransactionEntity(
            id = "TXN-PENDING-OK-102",
            date = 1760600000000L,
            dateString = "2026-10-16",
            type = TransactionType.PURCHASE.name,
            partyName = "Ziarat Quarry",
            description = "Valid Pending Block BLK-OK-102",
            amount = 15000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-OK-102",
            weightTons = 18.0,
            ratePerTon = 0.0,
            freightAmount = 15000.0,
            paidAmount = 15000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(okPendingTxn)

        // 3. Seed a REVERSED Pending Rate Purchase (must remain untouched & NEVER restored to active inventory)
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-REV-103",
                date = 1760700000000L,
                dateString = "2026-10-17",
                type = TransactionType.PURCHASE.name,
                partyName = "Cancelled Quarry",
                description = "Reversed Pending Purchase BLK-REV-103",
                amount = 10000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Verona",
                blockNumber = "BLK-REV-103",
                weightTons = 14.0,
                ratePerTon = 0.0,
                freightAmount = 10000.0,
                paidAmount = 10000.0,
                isReversed = true,
                purchaseStatus = "REVERSED",
                paymentStatus = "PAID"
            )
        )

        // 4. Seed an already-FINALIZED Purchase (must be SKIPPED and preserved untouched)
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PENDING-FIN-104",
                date = 1760800000000L,
                dateString = "2026-10-18",
                type = TransactionType.PURCHASE.name,
                partyName = "Khyber Quarry",
                description = "Previously Pending Block BLK-FIN-104",
                amount = 12000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black Zebra",
                blockNumber = "BLK-FIN-104",
                weightTons = 20.0,
                ratePerTon = 0.0,
                freightAmount = 12000.0,
                paidAmount = 12000.0,
                purchaseStatus = "PENDING_RATE",
                paymentStatus = "PAID"
            )
        )
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-FIN-104", 15000.0))

        // 5. Seed a broken pending transaction missing any block number (must count as FAILED safely)
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-BROKEN-105",
                date = 1760900000000L,
                dateString = "2026-10-19",
                type = TransactionType.PURCHASE.name,
                partyName = "Unknown Quarry",
                description = "Incomplete historical entry without identifier",
                amount = 5000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = null,
                weightTons = 10.0,
                ratePerTon = 0.0,
                freightAmount = 5000.0,
                paidAmount = 5000.0,
                purchaseStatus = "PENDING_RATE",
                paymentStatus = "PAID"
            )
        )

        // Pre-check: BLK-HIST-101 is indeed missing from RawBlock inventory & integrity audit flags it
        assertNull(db.inventoryDao().getRawBlock("BLK-HIST-101"))
        val preAudit = BackupManager(db).performIntegrityAudit()
        assertFalse(preAudit.isBalanced)
        assertTrue(preAudit.issues.any { it.contains("TXN-PENDING-HIST-101") })

        // ACT 1: Run Historical Reconciliation
        val report1 = repository.reconcileHistoricalReversals()

        // ASSERT 1: Verification Report Counts
        assertEquals(2, report1.missingPendingBlocksFound) // BLK-HIST-101 + BROKEN-105
        assertEquals(1, report1.restoredPendingBlocksCount) // BLK-HIST-101
        assertEquals(3, report1.skippedPendingBlocksCount) // OK-102, REV-103, FIN-104
        assertEquals(1, report1.failedPendingBlocksCount) // BROKEN-105

        val restoredItem = report1.pendingReconciliationItems.first { it.transactionId == "TXN-PENDING-HIST-101" }
        assertEquals("RESTORED", restoredItem.status)
        assertEquals("BLK-HIST-101", restoredItem.blockNumber)

        val failedItem = report1.pendingReconciliationItems.first { it.transactionId == "TXN-PENDING-BROKEN-105" }
        assertEquals("FAILED", failedItem.status)

        // ASSERT 2: Restored Raw Block preserves all original fields and has ZERO supplier payable
        val restoredBlock = db.inventoryDao().getRawBlock("BLK-HIST-101")
        assertNotNull("Missing historical block must be restored into RawBlock inventory", restoredBlock)
        assertEquals("BLK-HIST-101", restoredBlock!!.blockNumber)
        assertEquals(1760500000000L, restoredBlock.purchaseDate)
        assertEquals("2026-10-15", restoredBlock.purchaseDateString)
        assertEquals("Sibi Old Quarry", restoredBlock.supplierName)
        assertEquals("Black & Gold", restoredBlock.stoneColor)
        assertEquals("QTA-991", restoredBlock.vehicleNumber)
        assertEquals(22.5, restoredBlock.weightTons, 0.01)
        assertEquals(0.0, restoredBlock.ratePerTon, 0.01)
        assertEquals(0.0, restoredBlock.purchaseCost, 0.01)
        assertEquals(28000.0, restoredBlock.freightCost, 0.01)
        assertEquals(28000.0, restoredBlock.totalLandedCost, 0.01)
        assertEquals("PENDING_RATE", restoredBlock.purchaseStatus)
        assertEquals("RAW", restoredBlock.cuttingStatus)
        assertEquals("Historical pending rate entry before block inventory fix", restoredBlock.notes)

        // ASSERT 3: Original Transaction & Payment Records preserved intact, zero Supplier Payable created
        val preservedTxn = db.transactionDao().getTransactionById("TXN-PENDING-HIST-101")!!
        assertEquals("TXN-PENDING-HIST-101", preservedTxn.id)
        assertEquals(28000.0, preservedTxn.freightAmount ?: 0.0, 0.01)
        assertEquals(28000.0, preservedTxn.paidAmount ?: 0.0, 0.01)
        assertEquals("PAID", preservedTxn.paymentStatus)
        assertEquals("Sibi Old Quarry", preservedTxn.partyName)
        assertNull(db.accountDao().getAccountByName("Sibi Old Quarry – Supplier Payable"))

        // ASSERT 4: Reversed transaction NOT restored; finalized purchase untouched; zero duplicates
        assertNull(db.inventoryDao().getRawBlock("BLK-REV-103"))
        val untouchedFin = db.inventoryDao().getRawBlock("BLK-FIN-104")!!
        assertEquals("FINALIZED", untouchedFin.purchaseStatus)
        assertEquals(15000.0, untouchedFin.ratePerTon, 0.01)
        assertEquals(300000.0, untouchedFin.purchaseCost, 0.01)
        assertEquals(1, db.inventoryDao().getAllRawBlocksSync().count { it.blockNumber == "BLK-OK-102" })
        assertEquals(1, db.inventoryDao().getAllRawBlocksSync().count { it.blockNumber == "BLK-HIST-101" })

        // ACT 2: Remove the deliberately unresolvable broken record and re-run twice for Idempotency Check
        db.transactionDao().deleteTransaction("TXN-PENDING-BROKEN-105")
        val report2 = repository.reconcileHistoricalReversals()
        val report3 = repository.reconcileHistoricalReversals()

        assertEquals(0, report2.missingPendingBlocksFound)
        assertEquals(0, report2.restoredPendingBlocksCount)
        assertEquals(4, report2.skippedPendingBlocksCount) // HIST-101, OK-102, REV-103, FIN-104
        assertEquals(0, report2.failedPendingBlocksCount)

        assertEquals(0, report3.restoredPendingBlocksCount)
        assertEquals(0, report3.failedPendingBlocksCount)
        assertEquals(3, db.inventoryDao().getAllRawBlocksSync().size) // BLK-HIST-101, BLK-OK-102, BLK-FIN-104

        // Final integrity audit passes 100% cleanly
        val postAudit = BackupManager(db).performIntegrityAudit()
        assertTrue("Expected zero audit issues, found: ${postAudit.issues}", postAudit.isBalanced)
    }

    @Test
    fun testReconcilerExtractsBlockFromDescriptionLinksCuttingAndMigratedBlocks() = runBlocking {
        // Case A: Older pending purchase with null blockNumber (only in description) + already dispatched for cutting
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-DESC-201",
                date = 1760500000000L,
                dateString = "2026-10-20",
                type = TransactionType.PURCHASE.name,
                partyName = "Swat Marble",
                description = "Pending Rate Purchase of Block #BLK-DESC-201",
                amount = 18000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Swat White",
                blockNumber = null,
                weightTons = null,
                ratePerTon = 0.0,
                freightAmount = 18000.0,
                paidAmount = 18000.0,
                purchaseStatus = "RATE_PENDING",
                paymentStatus = "PAID"
            )
        )
        db.inventoryDao().insertCuttingRecord(
            CuttingRecordEntity(
                id = "CUT-BLK-DESC-201",
                blockNumber = "BLK-DESC-201",
                cuttingDate = 1760550000000L,
                cuttingDateString = "2026-10-21",
                cutterCharges = 190000.0,
                cutterName = "Apex Gangsaw",
                dispatchWeightTons = 19.0,
                totalCuttingCost = 190000.0,
                status = "PROCESSING"
            )
        )

        // Case B: Pre-v5 migrated raw block defaulted to FINALIZED even though rate == 0 and TXN-PENDING-* was never finalized
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-MIG-202",
                date = 1760500000000L,
                dateString = "2026-10-20",
                type = TransactionType.PURCHASE.name,
                partyName = "Buner Quarry",
                description = "Pending Rate Purchase BLK-MIG-202",
                amount = 14000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Buner Gold",
                blockNumber = "BLK-MIG-202",
                weightTons = 16.0,
                ratePerTon = 0.0,
                freightAmount = 14000.0,
                paidAmount = 14000.0,
                purchaseStatus = "FINALIZED",
                paymentStatus = "PAID"
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-MIG-202",
                purchaseDate = 1760500000000L,
                purchaseDateString = "2026-10-20",
                supplierName = "Buner Quarry",
                stoneColor = "Buner Gold",
                vehicleNumber = "BN-11",
                weightTons = 16.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 14000.0,
                totalLandedCost = 14000.0,
                cuttingStatus = "RAW",
                purchaseStatus = "FINALIZED"
            )
        )

        val report = repository.reconcileHistoricalReversals()
        assertEquals(2, report.missingPendingBlocksFound)
        assertEquals(2, report.restoredPendingBlocksCount)
        assertEquals(0, report.failedPendingBlocksCount)

        val blkA = db.inventoryDao().getRawBlock("BLK-DESC-201")!!
        assertEquals("PENDING_RATE", blkA.purchaseStatus)
        assertEquals("PROCESSING", blkA.cuttingStatus)
        assertEquals("Apex Gangsaw", blkA.cuttingCompany)
        assertEquals(19.0, blkA.weightTons, 0.01)
        assertEquals(18000.0, blkA.freightCost, 0.01)

        val blkB = db.inventoryDao().getRawBlock("BLK-MIG-202")!!
        assertEquals("PENDING_RATE", blkB.purchaseStatus)
        assertEquals("PENDING_RATE", db.transactionDao().getTransactionById("TXN-PENDING-MIG-202")!!.purchaseStatus)

        // Neither block must be flagged as orphaned unpurchased stock
        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun testRestoredHistoricalPendingBlockVisibleInInventoryAndPendingFilterAcrossAppRestart() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        resetSalzaDatabaseSingleton()
        app.deleteDatabase("salza_stone.db")

        try {
            // Simulate pre-update persistent DB containing older Pending Rate Purchase transaction WITHOUT RawBlock row
            runBlocking {
                val preUpdateDb = SalzaDatabase.getInstance(app)
                val preRepo = SalzaRepository(preUpdateDb)
                InitialDataSeeder.seedIfEmpty(preUpdateDb, preRepo.accountingEngine)
                preUpdateDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-PENDING-RESTART-909",
                        date = 1760500000000L,
                        dateString = "2026-10-12",
                        type = TransactionType.PURCHASE.name,
                        partyName = "Historical Quarry Co",
                        description = "Pending Rate Block #BLK-RESTART-909",
                        amount = 32000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Ziyarat White",
                        blockNumber = "BLK-RESTART-909",
                        vehicleNumber = "KHI-909",
                        weightTons = 24.0,
                        ratePerTon = 0.0,
                        freightAmount = 32000.0,
                        paidAmount = 32000.0,
                        purchaseStatus = "PENDING_RATE",
                        paymentStatus = "PAID"
                    )
                )
                assertNull(preUpdateDb.inventoryDao().getRawBlock("BLK-RESTART-909"))
                preUpdateDb.close()
                resetSalzaDatabaseSingleton()
            }

            // Restart 1: Boot SalzaViewModel (runs startup reconciliation automatically in init)
            val viewModel1 = SalzaViewModel(app)
            runBlocking {
                // Ensure startup reconciliation coroutine finished
                val summary1 = viewModel1.runHistoricalReconciliationNow()
                val reopenedDb = SalzaDatabase.getInstance(app)
                val restoredBlock = reopenedDb.inventoryDao().getRawBlock("BLK-RESTART-909")
                assertNotNull("Block must exist after startup reconciliation", restoredBlock)
                assertEquals("PENDING_RATE", restoredBlock!!.purchaseStatus)
                assertEquals("RAW", restoredBlock.cuttingStatus)
                assertEquals(24.0, restoredBlock.weightTons, 0.01)
                assertEquals(32000.0, restoredBlock.freightCost, 0.01)

                // Check summary on ViewModel (either initial init or explicit run restored it; at least 1 block in DB)
                assertEquals(1, reopenedDb.inventoryDao().getAllRawBlocksSync().count { it.blockNumber == "BLK-RESTART-909" })
                assertEquals(0, summary1.failedPendingBlocksCount)
            }

            // Simulate full Restart 2 (process death & relaunch)
            SalzaDatabase.getInstance(app).close()
            resetSalzaDatabaseSingleton()
            val viewModel2 = SalzaViewModel(app)

            composeTestRule.setContent {
                val blocks by viewModel2.rawBlocks.collectAsState()
                val slabs by viewModel2.finishedSlabs.collectAsState()
                val cutting by viewModel2.cuttingRecords.collectAsState()
                val colors by viewModel2.stoneColors.collectAsState()
                val accounts by viewModel2.accounts.collectAsState()

                InventoryScreen(
                    rawBlocks = blocks,
                    finishedSlabs = slabs,
                    cuttingRecords = cutting,
                    stoneColors = colors,
                    accounts = accounts,
                    onAddBlockClick = {},
                    onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onCompleteCutting = { _, _, _, _, _, _, _ -> },
                    onAdjustSlabInventory = { _, _, _ -> },
                    onSaveStoneColor = {},
                    onDeleteStoneColor = {}
                )
            }

            composeTestRule.waitUntil(timeoutMillis = 5000) {
                composeTestRule.onAllNodesWithText("BLK-RESTART-909").fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.waitForIdle()

            // Verify restored historical block appears in Inventory "All" tab
            composeTestRule.onNodeWithText("BLK-RESTART-909").performScrollTo().assertIsDisplayed()

            // Switch to "Rate Pending" filter and verify visibility + action buttons
            composeTestRule.onNodeWithText("Rate Pending").performClick()
            composeTestRule.waitForIdle()

            composeTestRule.onNodeWithText("BLK-RESTART-909").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithText("RATE PENDING").performScrollTo().assertIsDisplayed()
            composeTestRule.onNodeWithTag("btn_finalize_rate_BLK-RESTART-909").performScrollTo().assertIsDisplayed()

            // Verify second restart idempotency check
            runBlocking {
                val summaryAfterRestart2 = viewModel2.runHistoricalReconciliationNow()
                assertEquals(0, summaryAfterRestart2.missingPendingBlocksFound)
                assertEquals(0, summaryAfterRestart2.restoredPendingBlocksCount)
                assertEquals(1, summaryAfterRestart2.skippedPendingBlocksCount)
                assertEquals(0, summaryAfterRestart2.failedPendingBlocksCount)
                assertEquals(1, viewModel2.rawBlocks.first { it.isNotEmpty() }.count { it.blockNumber == "BLK-RESTART-909" })
            }
        } finally {
            try {
                SalzaDatabase.getInstance(app).close()
            } catch (_: Exception) {
            }
            resetSalzaDatabaseSingleton()
            app.deleteDatabase("salza_stone.db")
        }
    }

    @Test
    fun testPersistentSqliteRepairsAllPendingRateVisibilityEdgeCasesWithoutDuplicatingFreightOrPayables() {
        val app = ApplicationProvider.getApplicationContext<Application>()
        resetSalzaDatabaseSingleton()
        app.deleteDatabase("salza_stone.db")

        try {
            // Seed a persistent SQLite database reproducing all real-world invisibility bugs
            runBlocking {
                val preDb = SalzaDatabase.getInstance(app)
                val preRepo = SalzaRepository(preDb)
                InitialDataSeeder.seedIfEmpty(preDb, preRepo.accountingEngine)

                // Scenario 1: Active PENDING_RATE Purchase with provisional ratePerTon > 0 and missing RawBlockEntity,
                // PLUS an existing recorded Freight payment & Cash journal entry
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-PENDING-PROV-301",
                        date = 1761000000000L,
                        dateString = "2026-10-21",
                        type = TransactionType.PURCHASE.name,
                        partyName = "Khuzdar Quarry",
                        description = "Pending Rate Block #BLK-PROV-301",
                        amount = 35000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Black & Gold",
                        blockNumber = "Block #BLK-PROV-301",
                        vehicleNumber = "QTA-301",
                        weightTons = 21.0,
                        ratePerTon = 12000.0, // Provisional rate stored while purchaseStatus=PENDING_RATE
                        freightAmount = 35000.0,
                        paidAmount = 35000.0,
                        purchaseStatus = "PENDING_RATE",
                        paymentStatus = "PAID"
                    )
                )
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-FRT-BLK-PROV-301",
                        date = 1761000000000L,
                        dateString = "2026-10-21",
                        type = TransactionType.FREIGHT.name,
                        partyName = "Khuzdar Quarry",
                        description = "Freight Paid for Pending Block #BLK-PROV-301",
                        amount = 35000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Black & Gold",
                        blockNumber = "BLK-PROV-301",
                        vehicleNumber = "QTA-301",
                        freightAmount = 35000.0,
                        paidAmount = 35000.0,
                        parentInvoiceId = "TXN-PENDING-PROV-301",
                        paymentStatus = "PAID",
                        purchaseStatus = "FINALIZED"
                    )
                )
                preDb.journalDao().insertJournalEntry(
                    JournalEntryEntity(
                        id = "JE-TXN-FRT-BLK-PROV-301",
                        transactionId = "TXN-FRT-BLK-PROV-301",
                        date = 1761000000000L,
                        reference = "TXN-FRT-BLK-PROV-301",
                        description = "Freight for BLK-PROV-301"
                    )
                )
                preDb.journalDao().insertJournalLines(
                    listOf(
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-PROV-301",
                            accountId = "acc_exp_freight",
                            accountName = "Freight & Transportation Expense",
                            debit = 35000.0,
                            credit = 0.0,
                            description = "Freight expense BLK-PROV-301"
                        ),
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-PROV-301",
                            accountId = "acc_cash_muhammad",
                            accountName = "Muhammad Account",
                            debit = 0.0,
                            credit = 35000.0,
                            description = "Freight cash paid BLK-PROV-301"
                        )
                    )
                )

                // Scenario 2: Active PENDING_RATE Purchase + recorded Freight where RawBlockEntity was misflagged REVERSED
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-PENDING-MISREV-302",
                        date = 1761100000000L,
                        dateString = "2026-10-22",
                        type = TransactionType.PURCHASE.name,
                        partyName = "Loralai Mines",
                        description = "Pending Rate Block #BLK-MISREV-302",
                        amount = 22000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_salman",
                        stoneColor = "Ziyarat White",
                        blockNumber = "BLK-MISREV-302",
                        vehicleNumber = "LHR-302",
                        weightTons = 19.5,
                        ratePerTon = 0.0,
                        freightAmount = 22000.0,
                        paidAmount = 22000.0,
                        purchaseStatus = "PENDING_RATE",
                        paymentStatus = "PAID"
                    )
                )
                preDb.inventoryDao().insertRawBlock(
                    RawBlockEntity(
                        blockNumber = "BLK-MISREV-302",
                        purchaseDate = 1761100000000L,
                        purchaseDateString = "2026-10-22",
                        supplierName = "Loralai Mines",
                        stoneColor = "Ziyarat White",
                        vehicleNumber = "LHR-302",
                        weightTons = 19.5,
                        ratePerTon = 0.0,
                        purchaseCost = 0.0,
                        freightCost = 22000.0,
                        totalLandedCost = 22000.0,
                        cuttingStatus = "REVERSED",
                        purchaseStatus = "REVERSED"
                    )
                )
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-FRT-BLK-MISREV-302",
                        date = 1761100000000L,
                        dateString = "2026-10-22",
                        type = TransactionType.FREIGHT.name,
                        partyName = "Loralai Mines",
                        description = "Freight Paid for BLK-MISREV-302",
                        amount = 22000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_salman",
                        stoneColor = "Ziyarat White",
                        blockNumber = "BLK-MISREV-302",
                        vehicleNumber = "LHR-302",
                        freightAmount = 22000.0,
                        paidAmount = 22000.0,
                        parentInvoiceId = "TXN-PENDING-MISREV-302",
                        paymentStatus = "PAID",
                        purchaseStatus = "FINALIZED"
                    )
                )
                preDb.journalDao().insertJournalEntry(
                    JournalEntryEntity(
                        id = "JE-TXN-FRT-BLK-MISREV-302",
                        transactionId = "TXN-FRT-BLK-MISREV-302",
                        date = 1761100000000L,
                        reference = "TXN-FRT-BLK-MISREV-302",
                        description = "Freight for BLK-MISREV-302"
                    )
                )
                preDb.journalDao().insertJournalLines(
                    listOf(
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-MISREV-302",
                            accountId = "acc_exp_freight",
                            accountName = "Freight & Transportation Expense",
                            debit = 22000.0,
                            credit = 0.0,
                            description = "Freight expense BLK-MISREV-302"
                        ),
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-MISREV-302",
                            accountId = "acc_cash_salman",
                            accountName = "Salman Sb Account",
                            debit = 0.0,
                            credit = 22000.0,
                            description = "Freight cash paid BLK-MISREV-302"
                        )
                    )
                )

                // Scenario 3: RawBlock exists with purchaseStatus=FINALIZED and purchaseCost=25000 (freight mistakenly copied to purchaseCost) while ratePerTon=0
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-PENDING-MISMATCH-303",
                        date = 1761200000000L,
                        dateString = "2026-10-23",
                        type = TransactionType.PURCHASE.name,
                        partyName = "Mardan Marble",
                        description = "Pending Rate Block #BLK-MISMATCH-303",
                        amount = 25000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Sunny Grey",
                        blockNumber = "BLK-MISMATCH-303",
                        vehicleNumber = "MRD-303",
                        weightTons = 20.0,
                        ratePerTon = 0.0,
                        freightAmount = 25000.0,
                        paidAmount = 25000.0,
                        purchaseStatus = "PENDING_RATE",
                        paymentStatus = "PAID"
                    )
                )
                preDb.inventoryDao().insertRawBlock(
                    RawBlockEntity(
                        blockNumber = "BLK-MISMATCH-303",
                        purchaseDate = 1761200000000L,
                        purchaseDateString = "2026-10-23",
                        supplierName = "Mardan Marble",
                        stoneColor = "Sunny Grey",
                        vehicleNumber = "MRD-303",
                        weightTons = 20.0,
                        ratePerTon = 0.0,
                        purchaseCost = 25000.0, // Freight erroneously copied into purchaseCost by legacy code
                        freightCost = 25000.0,
                        totalLandedCost = 25000.0,
                        cuttingStatus = "RAW",
                        purchaseStatus = "FINALIZED" // Hidden from Rate Pending filter
                    )
                )

                // Scenario 4: Purchase txn has blank blockNumber & neutral description, block ID lives only on linked FREIGHT txn
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-PENDING-FRTONLY-304",
                        date = 1761300000000L,
                        dateString = "2026-10-24",
                        type = TransactionType.PURCHASE.name,
                        partyName = "Chitral Stone",
                        description = "Pending Rate Purchase from Chitral Stone",
                        amount = 19000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Chitral Beige",
                        blockNumber = null,
                        vehicleNumber = "CHT-304",
                        weightTons = 17.5,
                        ratePerTon = 0.0,
                        freightAmount = 19000.0,
                        paidAmount = 19000.0,
                        purchaseStatus = "PENDING_RATE",
                        paymentStatus = "PAID"
                    )
                )
                preDb.transactionDao().insertTransaction(
                    TransactionEntity(
                        id = "TXN-FRT-BLK-FRTONLY-304",
                        date = 1761300000000L,
                        dateString = "2026-10-24",
                        type = TransactionType.FREIGHT.name,
                        partyName = "Chitral Stone",
                        description = "Freight Paid",
                        amount = 19000.0,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad",
                        stoneColor = "Chitral Beige",
                        blockNumber = "BLK-FRTONLY-304",
                        vehicleNumber = "CHT-304",
                        freightAmount = 19000.0,
                        paidAmount = 19000.0,
                        parentInvoiceId = "TXN-PENDING-FRTONLY-304",
                        paymentStatus = "PAID",
                        purchaseStatus = "FINALIZED"
                    )
                )
                preDb.journalDao().insertJournalEntry(
                    JournalEntryEntity(
                        id = "JE-TXN-FRT-BLK-FRTONLY-304",
                        transactionId = "TXN-FRT-BLK-FRTONLY-304",
                        date = 1761300000000L,
                        reference = "TXN-FRT-BLK-FRTONLY-304",
                        description = "Freight for BLK-FRTONLY-304"
                    )
                )
                preDb.journalDao().insertJournalLines(
                    listOf(
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-FRTONLY-304",
                            accountId = "acc_exp_freight",
                            accountName = "Freight & Transportation Expense",
                            debit = 19000.0,
                            credit = 0.0,
                            description = "Freight expense BLK-FRTONLY-304"
                        ),
                        JournalLineEntity(
                            journalEntryId = "JE-TXN-FRT-BLK-FRTONLY-304",
                            accountId = "acc_cash_muhammad",
                            accountName = "Muhammad Account",
                            debit = 0.0,
                            credit = 19000.0,
                            description = "Freight cash paid BLK-FRTONLY-304"
                        )
                    )
                )

                preDb.close()
                resetSalzaDatabaseSingleton()
            }

            // Restart 1: Reopen persistent SQLite via SalzaViewModel and run reconciliation
            val vm1 = SalzaViewModel(app)
            runBlocking {
                val diagSummary = vm1.runHistoricalReconciliationNow()
                val reopenedDb = SalzaDatabase.getInstance(app)

                // Check all 4 blocks exist in raw_blocks with canonical PENDING_RATE & active RAW status
                val b1 = reopenedDb.inventoryDao().getRawBlock("BLK-PROV-301")!!
                val b2 = reopenedDb.inventoryDao().getRawBlock("BLK-MISREV-302")!!
                val b3 = reopenedDb.inventoryDao().getRawBlock("BLK-MISMATCH-303")!!
                val b4 = reopenedDb.inventoryDao().getRawBlock("BLK-FRTONLY-304")!!

                listOf(b1, b2, b3, b4).forEach { blk ->
                    assertEquals("PENDING_RATE", blk.purchaseStatus)
                    assertEquals("RAW", blk.cuttingStatus)
                    assertEquals(0.0, blk.ratePerTon, 0.01)
                    assertEquals(0.0, blk.purchaseCost, 0.01)
                }
                assertEquals(35000.0, b1.freightCost, 0.01)
                assertEquals(22000.0, b2.freightCost, 0.01)
                assertEquals(25000.0, b3.freightCost, 0.01)
                assertEquals(19000.0, b4.freightCost, 0.01)

                // Zero duplicate blocks
                assertEquals(4, reopenedDb.inventoryDao().getAllRawBlocksSync().size)

                // Zero duplicate freight transactions & zero supplier payables
                val allTxns = reopenedDb.transactionDao().getAllTransactionsSync()
                assertEquals(1, allTxns.count { it.type == TransactionType.FREIGHT.name && it.blockNumber == "BLK-PROV-301" })
                assertEquals(1, allTxns.count { it.type == TransactionType.FREIGHT.name && it.blockNumber == "BLK-MISREV-302" })
                assertEquals(1, allTxns.count { it.type == TransactionType.FREIGHT.name && it.blockNumber == "BLK-FRTONLY-304" })
                assertNull(reopenedDb.accountDao().getAccountByName("Khuzdar Quarry – Supplier Payable"))
                assertNull(reopenedDb.accountDao().getAccountByName("Loralai Mines – Supplier Payable"))
                assertNull(reopenedDb.accountDao().getAccountByName("Mardan Marble – Supplier Payable"))
                assertNull(reopenedDb.accountDao().getAccountByName("Chitral Stone – Supplier Payable"))

                // Full integrity audit passes with zero issues and balanced debits == credits
                val audit = BackupManager(reopenedDb).performIntegrityAudit()
                assertTrue("Expected zero audit issues, got: ${audit.issues}", audit.isBalanced)

                // Diagnostic report items contain Txn ID, Block #, RawBlockEntity ID, purchaseStatus, linkage, failure reason
                assertEquals(4, diagSummary.totalPendingPurchaseTxnsScanned)
                assertEquals(0, diagSummary.failedPendingBlocksCount)
                val d1 = diagSummary.pendingReconciliationItems.first { it.transactionId == "TXN-PENDING-PROV-301" }
                assertEquals("BLK-PROV-301", d1.blockNumber)
                assertEquals("BLK-PROV-301", d1.rawBlockId)
                assertEquals("PENDING_RATE", d1.purchaseStatus)
                assertTrue(d1.inventoryLinkage.isNotBlank())
                assertTrue(d1.visibilityFailureReason.isNotBlank())
            }

            // Simulate process death & Restart 2: verify InventoryScreen UI shows all 4 blocks in "All" and "Rate Pending"
            SalzaDatabase.getInstance(app).close()
            resetSalzaDatabaseSingleton()
            val vm2 = SalzaViewModel(app)

            composeTestRule.setContent {
                val blocks by vm2.rawBlocks.collectAsState()
                val slabs by vm2.finishedSlabs.collectAsState()
                val cutting by vm2.cuttingRecords.collectAsState()
                val colors by vm2.stoneColors.collectAsState()
                val accounts by vm2.accounts.collectAsState()

                InventoryScreen(
                    rawBlocks = blocks,
                    finishedSlabs = slabs,
                    cuttingRecords = cutting,
                    stoneColors = colors,
                    accounts = accounts,
                    onAddBlockClick = {},
                    onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                    onCompleteCutting = { _, _, _, _, _, _, _ -> },
                    onAdjustSlabInventory = { _, _, _ -> },
                    onSaveStoneColor = {},
                    onDeleteStoneColor = {}
                )
            }

            composeTestRule.waitUntil(timeoutMillis = 5000) {
                composeTestRule.onAllNodesWithText("4 Blocks  •", substring = true).fetchSemanticsNodes().isNotEmpty()
            }
            composeTestRule.waitForIdle()

            // Verify all 4 visible in All Inventory (scrolling LazyColumn cleanly)
            listOf("BLK-FRTONLY-304", "BLK-MISMATCH-303", "BLK-MISREV-302", "BLK-PROV-301").forEach { blk ->
                composeTestRule.onNodeWithTag("raw_blocks_list").performScrollToNode(hasText(blk))
                composeTestRule.onNodeWithText(blk).assertIsDisplayed()
            }

            // Switch to Rate Pending filter and confirm all 4 visible there too
            composeTestRule.onNodeWithTag("raw_blocks_list").performScrollToNode(hasText("Rate Pending"))
            composeTestRule.onNodeWithText("Rate Pending").performClick()
            composeTestRule.waitForIdle()

            listOf("BLK-FRTONLY-304", "BLK-MISMATCH-303", "BLK-MISREV-302", "BLK-PROV-301").forEach { blk ->
                composeTestRule.onNodeWithTag("raw_blocks_list").performScrollToNode(hasText(blk))
                composeTestRule.onNodeWithText(blk).assertIsDisplayed()
            }
        } finally {
            try {
                SalzaDatabase.getInstance(app).close()
            } catch (_: Exception) {
            }
            resetSalzaDatabaseSingleton()
            app.deleteDatabase("salza_stone.db")
        }
    }

    private fun resetSalzaDatabaseSingleton() {
        val field = SalzaDatabase::class.java.getDeclaredField("INSTANCE")
        field.isAccessible = true
        field.set(null, null)
    }
}
