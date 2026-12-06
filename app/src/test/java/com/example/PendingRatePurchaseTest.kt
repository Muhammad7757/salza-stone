package com.example

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.TransactionEntryDialog
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PendingRatePurchaseTest {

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
    fun testSavePendingRateViaUiDialogPersistsPendingBlockAndFreightWithoutSupplierPayable() = runBlocking {
        var showDialog by mutableStateOf(true)

        composeTestRule.setContent {
            val accounts by repository.accounts.collectAsState(initial = emptyList())
            val blocks by repository.rawBlocks.collectAsState(initial = emptyList())
            val slabs by repository.finishedSlabs.collectAsState(initial = emptyList())
            val colors by repository.stoneColors.collectAsState(initial = emptyList())
            if (showDialog) {
                TransactionEntryDialog(
                    allAccounts = accounts,
                    rawBlocks = blocks,
                    finishedSlabs = slabs,
                    masterStoneColors = colors,
                    initialType = TransactionType.PURCHASE,
                    onDismiss = { showDialog = false },
                    onSaveTransaction = { txn, staging ->
                        runBlocking { repository.recordTransaction(txn, staging) }
                        showDialog = false
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Verify Credit / Unpaid option is NOT shown when rate is not finalized
        composeTestRule.onNodeWithText("Credit / Unpaid").assertDoesNotExist()

        // Quick-create Supplier
        composeTestRule.onNodeWithTag("dropdown_supplier").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("Al-Noor Quarry")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SAVE & LINK LEDGER").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Quick-create Block
        composeTestRule.onNodeWithTag("dropdown_block_number").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("BLK-PEND-UI")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Weight (Tons)").onLast().performTextInput("25.0")
        composeTestRule.onNodeWithText("ADD & SELECT BLOCK").performClick()
        composeTestRule.waitForIdle()

        // Enter Freight Cost
        composeTestRule.onAllNodesWithText("Freight").onLast().performScrollTo().performTextInput("35000")
        composeTestRule.waitForIdle()

        // Mandatory Paid From validation: clicking SAVE AS PENDING RATE before selecting account must fail cleanly
        composeTestRule.onNodeWithTag("save_pending_rate_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertTrue(showDialog)
        composeTestRule.onNodeWithTag("pending_rate_error_text").performScrollTo().assertIsDisplayed()

        // Select Paid From Cash Account ("Muhammad Account")
        composeTestRule.onNodeWithTag("dropdown_freight_paid_from").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Muhammad Account").performClick()
        composeTestRule.waitForIdle()

        // Click SAVE AS PENDING RATE
        composeTestRule.onNodeWithTag("save_pending_rate_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertFalse(showDialog)

        val savedBlock = db.inventoryDao().getRawBlock("BLK-PEND-UI")
        assertNotNull(savedBlock)
        assertEquals("PENDING_RATE", savedBlock!!.purchaseStatus)
        assertEquals(25.0, savedBlock.weightTons, 0.01)
        assertEquals(0.0, savedBlock.ratePerTon, 0.01)
        assertEquals(0.0, savedBlock.purchaseCost, 0.01)
        assertEquals(35000.0, savedBlock.freightCost, 0.01)
        assertEquals(35000.0, savedBlock.totalLandedCost, 0.01)

        // Verify linked FREIGHT transaction saved once, Freight Expense debited, Cash credited, zero Supplier Payable & zero Freight Payable
        val freightTxn = db.transactionDao().getTransactionById("TXN-FRT-BLK-PEND-UI")
        assertNotNull(freightTxn)
        assertEquals(TransactionType.FREIGHT.name, freightTxn!!.type)
        assertEquals("acc_cash_muhammad", freightTxn.cashAccountId)
        assertEquals(35000.0, freightTxn.amount, 0.01)
        assertEquals("PAID", freightTxn.paymentStatus)

        val lines = db.journalDao().getAllJournalLinesSync()
        val supplierPayableLines = lines.filter { it.accountId.startsWith("acc_supp_") }
        assertEquals(0, supplierPayableLines.size)

        val freightExpBalance = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        assertEquals(35000.0, freightExpBalance, 0.01)

        val cashCredited = lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.credit - it.debit }
        assertEquals(35000.0, cashCredited, 0.01)

        val rawInvBalance = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }
        assertEquals(0.0, rawInvBalance, 0.01)
        assertEquals(lines.sumOf { it.debit }, lines.sumOf { it.credit }, 0.01)

        val pnl = repository.getProfitAndLoss()
        assertEquals(35000.0, pnl.totalOperatingExpenses, 0.01)
        assertTrue(BackupManager(db).performIntegrityAudit().isBalanced)
    }

    @Test
    fun testInventoryScreenFinalizeRateButtonAndDialogCompletesWorkflowAndPreventsDuplicates() = runBlocking {
        // Seed a PENDING_RATE purchase transaction & raw block
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-UI101",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Marble Quarry",
            description = "Pending Rate Purchase BLK-UI-101",
            amount = 40000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-UI-101",
            weightTons = 30.0,
            ratePerTon = 0.0,
            freightAmount = 40000.0,
            paidAmount = 40000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "UNPAID"
        )
        repository.recordTransaction(pendingTxn)

        var lastFinalizeResult: Boolean? = null

        composeTestRule.setContent {
            val blocks by repository.rawBlocks.collectAsState(initial = emptyList())
            val slabs by repository.finishedSlabs.collectAsState(initial = emptyList())
            val cutting by repository.cuttingRecords.collectAsState(initial = emptyList())
            val colors by repository.stoneColors.collectAsState(initial = emptyList())
            val accounts by repository.accounts.collectAsState(initial = emptyList())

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
                onDeleteStoneColor = {},
                onFinalizeBlockRate = { blockNum, perTonRate ->
                    runBlocking {
                        lastFinalizeResult = repository.finalizeBlockPurchaseRate(blockNum, perTonRate)
                    }
                },
                onReviseBlockRate = { blockNum, newRate, reason ->
                    runBlocking {
                        repository.reviseBlockPurchaseRate(blockNum, newRate, reason)
                    }
                }
            )
        }

        composeTestRule.waitForIdle()

        // 1. Verify "Finalize Rate" button is visible on the PENDING_RATE block card
        composeTestRule.onNodeWithTag("btn_finalize_rate_BLK-UI-101").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithTag("btn_finalize_rate_BLK-UI-101").performClick()
        composeTestRule.waitForIdle()

        // 2. Verify Dialog displays block number, supplier, weight, freight, and rate input
        composeTestRule.onNodeWithText("Finalize Block Rate").assertIsDisplayed()
        composeTestRule.onNodeWithText("Marble Quarry").assertIsDisplayed()
        composeTestRule.onNodeWithText("30.00 Tons").assertIsDisplayed()
        composeTestRule.onNodeWithTag("input_final_per_ton_rate").assertIsDisplayed()

        // 3. Enter final per-ton rate = 16000 and verify calculated preview values
        composeTestRule.onNodeWithTag("input_final_per_ton_rate").performScrollTo().performTextInput("16000")
        composeTestRule.waitForIdle()

        composeTestRule.onNodeWithText("Rs. 480,000").performScrollTo().assertIsDisplayed()
        composeTestRule.onNodeWithText("Rs. 520,000").performScrollTo().assertIsDisplayed()

        // 4. Confirm & Finalize
        composeTestRule.onNodeWithTag("btn_confirm_finalize_rate").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals(true, lastFinalizeResult)

        // 5. Verify database state after finalization
        val finalizedBlock = db.inventoryDao().getRawBlock("BLK-UI-101")
        assertNotNull(finalizedBlock)
        assertEquals("FINALIZED", finalizedBlock!!.purchaseStatus)
        assertEquals(16000.0, finalizedBlock.ratePerTon, 0.01)
        assertEquals(480000.0, finalizedBlock.purchaseCost, 0.01)
        assertEquals(40000.0, finalizedBlock.freightCost, 0.01)
        assertEquals(520000.0, finalizedBlock.totalLandedCost, 0.01)

        // Verify supplier payable posted ONCE for stone amount only (480,000), cash credited only once for freight (40,000)
        val lines = db.journalDao().getAllJournalLinesSync()
        val supplierAcc = db.accountDao().getAccountByName("Marble Quarry – Supplier Payable")
        assertNotNull(supplierAcc)
        val supplierPayable = lines.filter { it.accountId == supplierAcc!!.id }.sumOf { it.credit - it.debit }
        assertEquals(480000.0, supplierPayable, 0.01)

        val rawInvBalance = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }
        assertEquals(480000.0, rawInvBalance, 0.01)

        val freightExpBalance = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        assertEquals(40000.0, freightExpBalance, 0.01)

        val cashPaid = lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.credit - it.debit }
        assertEquals(40000.0, cashPaid, 0.01) // Freight NOT duplicated!

        val freightTxns = db.transactionDao().getAllTransactionsSync().filter { !it.isReversed && it.type == TransactionType.FREIGHT.name }
        assertEquals(1, freightTxns.size)

        // 6. Verify button switches from Finalize Rate to Revise Rate in UI
        composeTestRule.onNodeWithTag("btn_finalize_rate_BLK-UI-101").assertDoesNotExist()
        composeTestRule.onNodeWithTag("btn_revise_rate_BLK-UI-101").assertIsDisplayed()

        // 7. Attempt duplicate finalization -> must fail and leave accounting unchanged
        val secondAttempt = repository.finalizeBlockPurchaseRate("BLK-UI-101", 19000.0)
        assertFalse(secondAttempt)
        val linesAfter = db.journalDao().getAllJournalLinesSync()
        assertEquals(lines.size, linesAfter.size)
    }

    @Test
    fun testPendingRateBlockCuttingSoldSlabsAndThenFinalizingAllocatesCostWithoutAlteringHistoricalSale() = runBlocking {
        // 1. Purchase block as PENDING_RATE (20 tons, Rs. 25,000 cash freight)
        val pendingTxn = TransactionEntity(
            id = "TXN-PEND-CUT-202",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Ziarat Quarry",
            description = "Pending Rate Block BLK-CUT-202",
            amount = 25000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            blockNumber = "BLK-CUT-202",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 25000.0,
            paidAmount = 25000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        // 2. Send for cutting (20 tons @ 10,000 = 200,000) & complete cutting (1,000 sqft)
        repository.sendBlockForCutting(
            blockNumber = "BLK-CUT-202",
            cutterName = "Apex Gang Saw",
            dispatchDateString = "2026-11-15",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 10000.0
        )
        val slabsProduced = repository.completeCutting(
            blockNumber = "BLK-CUT-202",
            completionDateString = "2026-11-15",
            producedSlabs = listOf(
                ProducedSlabEntryInput(
                    slabId = "SLAB-CUT-202-1",
                    stoneColor = "Ziarat White",
                    lengthInches = 96.0,
                    widthInches = 60.0,
                    quantityPieces = 25,
                    estimatedSellingRate = 400.0
                )
            ),
            wastageTons = 1.0,
            wastageSqft = 0.0
        )
        assertEquals(1, slabsProduced.size)
        val slabId = slabsProduced.first().slabId
        val totalSqft = slabsProduced.first().totalSqft // 25 * (96*60/144) = 1000.0 sqft
        assertEquals(1000.0, totalSqft, 0.01)

        // 3. Sell 400 sqft while block purchase rate is still PENDING_RATE
        val saleTxn = TransactionEntity(
            id = "TXN-SALE-PREFIN-202",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.SALE.name,
            partyName = "Lahore Builders",
            description = "Sale of 400 sqft before rate finalization",
            amount = 160000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            slabId = slabId,
            squareFeet = 400.0,
            ratePerSqft = 400.0,
            paidAmount = 160000.0
        )
        repository.recordTransaction(saleTxn)

        // 4. Finalize block rate at Rs. 15,000/ton -> Purchase = 300,000, Landed = 325,000, Total Prod = 525,000 (525/sqft)
        val finalized = repository.finalizeBlockPurchaseRate("BLK-CUT-202", 15000.0)
        assertTrue(finalized)

        // Verify historical sale invoice is completely preserved
        val storedSale = db.transactionDao().getTransactionById("TXN-SALE-PREFIN-202")
        assertNotNull(storedSale)
        assertEquals(160000.0, storedSale!!.amount, 0.01)
        assertEquals(400.0, storedSale.squareFeet ?: 0.0, 0.01)

        // Verify updated slab costing (capitalized cost = 300,000 stone + 200,000 cutting = 500,000 -> 500/sqft; 25,000 freight already expensed)
        val updatedSlab = db.inventoryDao().getFinishedSlab(slabId)!!
        assertEquals(400.0, updatedSlab.soldSqft, 0.01)
        assertEquals(600.0, updatedSlab.availableSqft, 0.01)
        assertEquals(500.0, updatedSlab.costPerSqft, 0.01)

        val finalizedBlock = db.inventoryDao().getRawBlock("BLK-CUT-202")!!
        assertEquals(325000.0, finalizedBlock.totalLandedCost, 0.01)
        assertEquals(525000.0, finalizedBlock.totalProductionCost, 0.01)

        // Verify double-entry balances across Raw Block Inv, Finished Slab Inv, COGS, Freight Expense, and Supplier Payable
        val lines = db.journalDao().getAllJournalLinesSync()
        val rawInv = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }
        val finishedInv = lines.filter { it.accountId == "acc_inv_finished_slabs" }.sumOf { it.debit - it.credit }
        val cogsStone = lines.filter { it.accountId == "acc_cogs_stone" }.sumOf { it.debit - it.credit }
        val freightExp = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        val supplierAcc = db.accountDao().getAccountByName("Ziarat Quarry – Supplier Payable")!!
        val supplierBal = lines.filter { it.accountId == supplierAcc.id }.sumOf { it.credit - it.debit }

        assertEquals(0.0, rawInv, 0.01)
        assertEquals(300000.0, finishedInv, 0.01) // 600 sqft * 500
        assertEquals(200000.0, cogsStone, 0.01)   // 400 sqft * 500
        assertEquals(25000.0, freightExp, 0.01)
        assertEquals(300000.0, supplierBal, 0.01)
        assertEquals(lines.sumOf { it.debit }, lines.sumOf { it.credit }, 0.01)
        assertTrue(BackupManager(db).performIntegrityAudit().isBalanced)
    }

    @Test
    fun testRateRevisionUpwardAndDownwardBalancesJournalsAndUpdatesAuditHistory() = runBlocking {
        val pendingTxn = TransactionEntity(
            id = "TXN-PEND-REV-303",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "Block BLK-REV-303",
            amount = 10000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black & Gold",
            blockNumber = "BLK-REV-303",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 10000.0,
            paidAmount = 10000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-REV-303", 15000.0)) // 300,000

        // Revise UP to 17,000 (+40,000)
        assertTrue(repository.reviseBlockPurchaseRate("BLK-REV-303", 17000.0, "Grade upgrade"))
        // Revise DOWN to 16,000 (-20,000)
        assertTrue(repository.reviseBlockPurchaseRate("BLK-REV-303", 16000.0, "Moisture deduction"))

        val block = db.inventoryDao().getRawBlock("BLK-REV-303")!!
        assertEquals("REVISED", block.purchaseStatus)
        assertEquals(16000.0, block.ratePerTon, 0.01)
        assertEquals(320000.0, block.purchaseCost, 0.01)
        assertEquals(330000.0, block.totalLandedCost, 0.01)
        assertTrue(block.auditHistoryJson.contains("Grade upgrade"))
        assertTrue(block.auditHistoryJson.contains("Moisture deduction"))

        val supplierAcc = db.accountDao().getAccountByName("Sibi Quarry – Supplier Payable")!!
        val lines = db.journalDao().getAllJournalLinesSync()
        val supplierBal = lines.filter { it.accountId == supplierAcc.id }.sumOf { it.credit - it.debit }
        val rawInv = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }
        val freightExp = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        val cashPaid = lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.credit - it.debit }

        assertEquals(320000.0, supplierBal, 0.01)
        assertEquals(320000.0, rawInv, 0.01)
        assertEquals(10000.0, freightExp, 0.01)
        assertEquals(10000.0, cashPaid, 0.01)
        assertEquals(1, db.transactionDao().getAllTransactionsSync().count { !it.isReversed && it.type == TransactionType.FREIGHT.name })
        assertEquals(lines.sumOf { it.debit }, lines.sumOf { it.credit }, 0.01)
    }

    @Test
    fun testMigration4To5PreservesExistingBlocksAndTransactionsAsFinalized() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val dbName = "migration_4_5_test.db"
        context.deleteDatabase(dbName)

        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbName)
                .callback(object : SupportSQLiteOpenHelper.Callback(4) {
                    override fun onCreate(db: SupportSQLiteDatabase) {
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS raw_blocks (
                                blockNumber TEXT NOT NULL PRIMARY KEY,
                                purchaseDate INTEGER NOT NULL,
                                purchaseDateString TEXT NOT NULL,
                                supplierName TEXT NOT NULL,
                                stoneColor TEXT NOT NULL,
                                vehicleNumber TEXT NOT NULL,
                                weightTons REAL NOT NULL,
                                ratePerTon REAL NOT NULL,
                                purchaseCost REAL NOT NULL,
                                freightCost REAL NOT NULL,
                                totalLandedCost REAL NOT NULL,
                                cuttingStatus TEXT NOT NULL,
                                cuttingCompany TEXT,
                                cuttingCost REAL NOT NULL,
                                additionalCuttingCharges REAL NOT NULL,
                                totalProductionCost REAL NOT NULL,
                                saleDateString TEXT,
                                saleAmount REAL,
                                buyerName TEXT,
                                producedSqft REAL NOT NULL,
                                costPerSqft REAL NOT NULL,
                                notes TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                        db.execSQL(
                            """
                            CREATE TABLE IF NOT EXISTS transactions (
                                id TEXT NOT NULL PRIMARY KEY,
                                date INTEGER NOT NULL,
                                dateString TEXT NOT NULL,
                                type TEXT NOT NULL,
                                partyName TEXT,
                                description TEXT NOT NULL,
                                amount REAL NOT NULL,
                                paymentMethod TEXT NOT NULL,
                                cashAccountId TEXT,
                                targetCashAccountId TEXT,
                                stoneColor TEXT,
                                blockNumber TEXT,
                                slabId TEXT,
                                vehicleNumber TEXT,
                                weightTons REAL,
                                ratePerTon REAL,
                                freightAmount REAL,
                                squareFeet REAL,
                                ratePerSqft REAL,
                                paidAmount REAL,
                                notes TEXT,
                                cuttingCompany TEXT,
                                isReversed INTEGER NOT NULL,
                                reversalReason TEXT,
                                createdAt INTEGER NOT NULL,
                                parentInvoiceId TEXT,
                                paymentStatus TEXT NOT NULL
                            )
                            """.trimIndent()
                        )
                    }

                    override fun onUpgrade(db: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) {}
                })
                .build()
        )

        val sqliteDb = helper.writableDatabase
        sqliteDb.execSQL(
            """
            INSERT INTO raw_blocks VALUES (
                'BLK-LEGACY-1', 1700000000000, '2026-10-01', 'Legacy Quarry', 'Ziyarat White',
                'LE-101', 18.0, 14000.0, 252000.0, 18000.0, 270000.0,
                'RAW', NULL, 0.0, 0.0, 0.0, NULL, NULL, NULL, 0.0, 0.0, ''
            )
            """.trimIndent()
        )
        sqliteDb.execSQL(
            """
            INSERT INTO transactions VALUES (
                'TXN-LEGACY-1', 1700000000000, '2026-10-01', 'PURCHASE', 'Legacy Quarry',
                'Legacy purchase', 270000.0, 'Credit', NULL, NULL, 'Ziyarat White',
                'BLK-LEGACY-1', NULL, 'LE-101', 18.0, 14000.0, 18000.0, NULL, NULL,
                0.0, '', NULL, 0, NULL, 1700000000000, NULL, 'UNPAID'
            )
            """.trimIndent()
        )

        SalzaDatabase.MIGRATION_4_5.migrate(sqliteDb)

        sqliteDb.query("SELECT blockNumber, purchaseCost, purchaseStatus, provisionalRate, auditHistoryJson FROM raw_blocks WHERE blockNumber = 'BLK-LEGACY-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("BLK-LEGACY-1", cursor.getString(0))
            assertEquals(252000.0, cursor.getDouble(1), 0.01)
            assertEquals("FINALIZED", cursor.getString(2))
            assertEquals(0.0, cursor.getDouble(3), 0.01)
            assertEquals("[]", cursor.getString(4))
        }

        sqliteDb.query("SELECT id, amount, purchaseStatus FROM transactions WHERE id = 'TXN-LEGACY-1'").use { cursor ->
            assertTrue(cursor.moveToFirst())
            assertEquals("TXN-LEGACY-1", cursor.getString(0))
            assertEquals(270000.0, cursor.getDouble(1), 0.01)
            assertEquals("FINALIZED", cursor.getString(2))
        }

        helper.close()
        context.deleteDatabase(dbName)
    }

    @Test
    fun testFinalizeBeforeAndDuringCuttingAndMultiBatchBulkProductionNoDoubleCounting() = runBlocking {
        // Part A: Finalize BEFORE cutting (RAW) + multi-batch bulkProduceSlabs
        val pendingA = TransactionEntity(
            id = "TXN-PENDING-A1",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Quetta Quarry",
            description = "Pending A",
            amount = 15000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black & Gold",
            blockNumber = "BLK-A1",
            weightTons = 10.0,
            ratePerTon = 0.0,
            freightAmount = 15000.0,
            paidAmount = 15000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingA)

        // Finalize BEFORE cutting at 12,000/T -> Purchase = 120,000, Landed = 135,000
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-A1", 12000.0))
        assertEquals("FINALIZED_LATER", db.transactionDao().getTransactionById("TXN-PENDING-A1")!!.purchaseStatus)

        // Send for cutting (10T @ 10,000 = 100,000)
        repository.sendBlockForCutting("BLK-A1", "Best Gang Saw", "2026-11-15", 10.0, 10000.0)

        // Batch 1: 10 pieces of 72" x 60" = 300 sqft (partial)
        repository.bulkProduceSlabs(
            blockNumber = "BLK-A1",
            completionDateString = "2026-11-15",
            slabs = List(10) { BulkSlabItemInput(widthInches = 60.0, lengthInches = 72.0, computedSqft = 30.0) },
            isPartial = true
        )
        // Batch 2: 20 pieces of 72" x 60" = 600 sqft (final) -> Total 900 sqft, no double credit!
        repository.bulkProduceSlabs(
            blockNumber = "BLK-A1",
            completionDateString = "2026-11-15",
            slabs = List(20) { BulkSlabItemInput(widthInches = 60.0, lengthInches = 72.0, computedSqft = 30.0) },
            isPartial = false
        )

        val blockA = db.inventoryDao().getRawBlock("BLK-A1")!!
        assertEquals(135000.0, blockA.totalLandedCost, 0.01)
        assertEquals(100000.0, blockA.cuttingCost, 0.01)
        assertEquals(235000.0, blockA.totalProductionCost, 0.01)
        assertEquals(900.0, blockA.producedSqft, 0.01)

        // Part B: Finalize DURING cutting (PROCESSING)
        val pendingB = TransactionEntity(
            id = "TXN-PENDING-B2",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Quetta Quarry",
            description = "Pending B",
            amount = 20000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-B2",
            weightTons = 15.0,
            ratePerTon = 0.0,
            freightAmount = 20000.0,
            paidAmount = 20000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingB)
        repository.sendBlockForCutting("BLK-B2", "Best Gang Saw", "2026-11-15", 15.0, 10000.0) // 150,000 cutting

        // Finalize while PROCESSING at 14,000/T -> Purchase = 210,000, Landed = 230,000
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-B2", 14000.0))

        // Complete cutting (1,000 sqft -> Total Prod = 230,000 + 150,000 = 380,000)
        repository.completeCutting(
            blockNumber = "BLK-B2",
            completionDateString = "2026-11-15",
            producedSlabs = listOf(ProducedSlabEntryInput("SLAB-B2-1", "Ziyarat White", 96.0, 60.0, 25)),
            wastageTons = 0.5,
            wastageSqft = 0.0
        )

        val lines = db.journalDao().getAllJournalLinesSync()
        val rawInv = lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }
        val cuttingUnabsorbed = lines.filter { it.accountId == "acc_cogs_cutting" }.sumOf { it.debit - it.credit }
        val finishedInv = lines.filter { it.accountId == "acc_inv_finished_slabs" }.sumOf { it.debit - it.credit }
        val freightExp = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        val supplierAcc = db.accountDao().getAccountByName("Quetta Quarry – Supplier Payable")!!
        val supplierPayable = lines.filter { it.accountId == supplierAcc.id }.sumOf { it.credit - it.debit }

        assertEquals(0.0, rawInv, 0.01)
        assertEquals(0.0, cuttingUnabsorbed, 0.01)
        assertEquals(580000.0, finishedInv, 0.01) // (120,000 + 100,000) + (210,000 + 150,000)
        assertEquals(35000.0, freightExp, 0.01) // 15,000 + 20,000
        assertEquals(330000.0, supplierPayable, 0.01) // 120,000 + 210,000
        assertEquals(lines.sumOf { it.debit }, lines.sumOf { it.credit }, 0.01)
    }

    @Test
    fun testReportsAndDashboardProvisionalFlagsTrackPendingRateAndPreserveLegacyBlocks() = runBlocking {
        // Add a pre-existing finalized block
        val legacyFinalized = TransactionEntity(
            id = "TXN-FIN-LEGACY",
            date = System.currentTimeMillis(),
            dateString = "2026-11-10",
            type = TransactionType.PURCHASE.name,
            partyName = "Old Quarry",
            description = "Legacy Block",
            amount = 110000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Verona",
            blockNumber = "BLK-OLD-FIN",
            weightTons = 10.0,
            ratePerTon = 10000.0,
            freightAmount = 10000.0,
            paidAmount = 110000.0,
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(legacyFinalized)

        // Add a pending-rate block
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-REP",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "New Quarry",
            description = "Pending Report Block",
            amount = 20000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-REP-1",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 20000.0,
            paidAmount = 20000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        // Before selling pending block: Balance Sheet & Dashboard show provisional valuation, P&L lists pending block but COGS unaffected
        var summary = repository.dashboardSummary.first()
        var pnl = repository.getProfitAndLoss()
        var sheet = repository.getBalanceSheet()
        assertEquals(1, summary.pendingRateBlocksCount)
        assertTrue(summary.hasProvisionalValuation)
        assertFalse(summary.hasProvisionalProfitLoss)
        assertEquals(1, pnl.pendingRateBlocksCount)
        assertTrue(pnl.pendingRateBlockNumbers.contains("BLK-REP-1"))
        assertFalse(pnl.hasProvisionalCosts)
        assertTrue(sheet.hasProvisionalValuation)
        assertEquals(20000.0, sheet.pendingRateFreightTotal, 0.01)

        // Produce and sell part of pending block -> P&L becomes provisional
        repository.sendBlockForCutting("BLK-REP-1", "Apex Cutter", "2026-11-15", 20.0, 10000.0)
        val slabs = repository.completeCutting(
            blockNumber = "BLK-REP-1",
            completionDateString = "2026-11-15",
            producedSlabs = listOf(ProducedSlabEntryInput("SLAB-REP-1", "Ziyarat White", 96.0, 60.0, 25)),
            wastageTons = 0.0,
            wastageSqft = 0.0
        )
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-SALE-REP-1",
                date = System.currentTimeMillis(),
                dateString = "2026-11-15",
                type = TransactionType.SALE.name,
                partyName = "Client A",
                description = "Slab sale",
                amount = 200000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Ziyarat White",
                slabId = slabs.first().slabId,
                squareFeet = 400.0,
                ratePerSqft = 500.0,
                paidAmount = 200000.0
            )
        )

        summary = repository.dashboardSummary.first()
        pnl = repository.getProfitAndLoss()
        assertTrue(summary.hasProvisionalProfitLoss)
        assertTrue(pnl.hasProvisionalCosts)

        // Finalize pending block -> provisional flags clear AND legacy finalized block untouched
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-REP-1", 15000.0))
        summary = repository.dashboardSummary.first()
        pnl = repository.getProfitAndLoss()
        sheet = repository.getBalanceSheet()
        assertEquals(0, summary.pendingRateBlocksCount)
        assertFalse(summary.hasProvisionalValuation)
        assertFalse(summary.hasProvisionalProfitLoss)
        assertEquals(0, pnl.pendingRateBlocksCount)
        assertFalse(pnl.hasProvisionalCosts)
        assertFalse(sheet.hasProvisionalValuation)

        val untouchedOldBlock = db.inventoryDao().getRawBlock("BLK-OLD-FIN")!!
        assertEquals("FINALIZED", untouchedOldBlock.purchaseStatus)
        assertEquals(10000.0, untouchedOldBlock.ratePerTon, 0.01)
        assertEquals(110000.0, untouchedOldBlock.totalLandedCost, 0.01)
    }

    @Test
    fun testBackupRoundTripAndFinalizationReversalPreserveIntegrity() = runBlocking {
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PENDING-BKP",
                date = System.currentTimeMillis(),
                dateString = "2026-11-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "Backup test block",
                amount = 10000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black & Gold",
                blockNumber = "BLK-BKP-1",
                weightTons = 10.0,
                ratePerTon = 0.0,
                freightAmount = 10000.0,
                paidAmount = 10000.0,
                purchaseStatus = "PENDING_RATE"
            )
        )
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-BKP-1", 15000.0))
        assertTrue(repository.reviseBlockPurchaseRate("BLK-BKP-1", 16000.0, "Adjusted weight"))

        val backupManager = BackupManager(db)
        val json = backupManager.createBackupJson()
        val restoreResult = backupManager.restoreBackupFromJson(json)
        assertTrue(restoreResult.isSuccess)

        val restoredBlock = db.inventoryDao().getRawBlock("BLK-BKP-1")!!
        assertEquals("REVISED", restoredBlock.purchaseStatus)
        assertEquals(16000.0, restoredBlock.ratePerTon, 0.01)
        assertTrue(restoredBlock.auditHistoryJson.contains("Adjusted weight"))

        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)

        // Test reversing TXN-FIN on a fresh finalized block reverts it back to PENDING_RATE cleanly
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PENDING-REVFIN",
                date = System.currentTimeMillis(),
                dateString = "2026-11-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "RevFin test",
                amount = 5000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black & Gold",
                blockNumber = "BLK-REVFIN",
                weightTons = 10.0,
                ratePerTon = 0.0,
                freightAmount = 5000.0,
                paidAmount = 5000.0,
                purchaseStatus = "PENDING_RATE"
            )
        )
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-REVFIN", 14000.0))
        assertTrue(repository.reverseTransaction("TXN-FIN-BLK-REVFIN", "Wrong supplier quote"))

        val revertedBlock = db.inventoryDao().getRawBlock("BLK-REVFIN")!!
        assertEquals("PENDING_RATE", revertedBlock.purchaseStatus)
        assertEquals("RAW", revertedBlock.cuttingStatus)
        assertEquals(0.0, revertedBlock.ratePerTon, 0.01)
        assertEquals(5000.0, revertedBlock.totalLandedCost, 0.01)
        assertEquals("PENDING_RATE", db.transactionDao().getTransactionById("TXN-PENDING-REVFIN")!!.purchaseStatus)

        val postReverseAudit = backupManager.performIntegrityAudit()
        assertTrue("Post-reverse audit issues: ${postReverseAudit.issues}", postReverseAudit.isBalanced)
    }

    @Test
    fun testPendingRateFreightPaidFromBankAccountUpdatesBankBalanceExpenseReportAndLandedCost() = runBlocking {
        // Seed an available Bank Account with Rs. 500,000 opening balance
        db.accountDao().insertAccount(
            AccountEntity(
                id = "acc_bank_meezan",
                code = "1030",
                name = "Meezan Bank",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                isSystem = false,
                openingBalance = 500000.0
            )
        )

        var showDialog by mutableStateOf(true)
        composeTestRule.setContent {
            val accounts by repository.accounts.collectAsState(initial = emptyList())
            val blocks by repository.rawBlocks.collectAsState(initial = emptyList())
            val slabs by repository.finishedSlabs.collectAsState(initial = emptyList())
            val colors by repository.stoneColors.collectAsState(initial = emptyList())
            if (showDialog) {
                TransactionEntryDialog(
                    allAccounts = accounts,
                    rawBlocks = blocks,
                    finishedSlabs = slabs,
                    masterStoneColors = colors,
                    initialType = TransactionType.PURCHASE,
                    onDismiss = { showDialog = false },
                    onSaveTransaction = { txn, staging ->
                        runBlocking { repository.recordTransaction(txn, staging) }
                        showDialog = false
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // Quick-create Supplier
        composeTestRule.onNodeWithTag("dropdown_supplier").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("Kohistan Quarry")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SAVE & LINK LEDGER").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Quick-create Block
        composeTestRule.onNodeWithTag("dropdown_block_number").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("BLK-BANK-01")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Weight (Tons)").onLast().performTextInput("18.0")
        composeTestRule.onNodeWithText("ADD & SELECT BLOCK").performClick()
        composeTestRule.waitForIdle()

        // Enter Freight Cost = 45,000
        composeTestRule.onAllNodesWithText("Freight").onLast().performScrollTo().performTextInput("45000")
        composeTestRule.waitForIdle()

        // Select Meezan Bank from Paid From dropdown
        composeTestRule.onNodeWithTag("dropdown_freight_paid_from").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Meezan Bank").performClick()
        composeTestRule.waitForIdle()

        // Save Pending Rate Purchase
        composeTestRule.onNodeWithTag("save_pending_rate_button").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        assertFalse(showDialog)

        // 1. Bank balance deducted accurately (500,000 - 45,000 = 455,000) & dashboard cash/bank includes it
        val bankLedger = repository.getLedgerReport("acc_bank_meezan")
        assertEquals(455000.0, bankLedger.closingBalance, 0.01)
        val summary = repository.dashboardSummary.first()
        assertEquals(455000.0, summary.cashInHand, 0.01)
        assertEquals(45000.0, summary.totalExpenses, 0.01)

        // 2. Expense report shows Freight & Transportation Expense
        val pnl = repository.getProfitAndLoss()
        assertEquals(45000.0, pnl.totalOperatingExpenses, 0.01)
        assertEquals(45000.0, pnl.operatingExpenses.first { it.categoryName == "Freight & Transportation Expense" }.amount, 0.01)

        // 3. Linked freight transaction history exists & NO Freight Payable or Supplier Payable
        val freightTxn = db.transactionDao().getTransactionById("TXN-FRT-BLK-BANK-01")
        assertNotNull(freightTxn)
        assertEquals("acc_bank_meezan", freightTxn!!.cashAccountId)
        assertEquals(45000.0, freightTxn.amount, 0.01)
        assertEquals(45000.0, freightTxn.paidAmount ?: 0.0, 0.01)
        assertEquals("PAID", freightTxn.paymentStatus)

        // 4. Block landed cost equals freight provisionally
        val block = db.inventoryDao().getRawBlock("BLK-BANK-01")!!
        assertEquals(45000.0, block.freightCost, 0.01)
        assertEquals(45000.0, block.totalLandedCost, 0.01)

        val lines = db.journalDao().getAllJournalLinesSync()
        assertEquals(0, lines.count { it.accountId.startsWith("acc_supp_") })
        assertTrue(BackupManager(db).performIntegrityAudit().isBalanced)
    }

    @Test
    fun testEditingFinalizingAndRevisingPendingPurchaseNeverDuplicatesFreightOrPayables() = runBlocking {
        db.accountDao().insertAccount(
            AccountEntity(
                id = "acc_bank_hbl",
                code = "1035",
                name = "HBL Business",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                isSystem = false,
                openingBalance = 200000.0
            )
        )

        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-DEDUP-1",
            date = System.currentTimeMillis(),
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Swat Quarry",
            description = "Pending Dedup Block",
            amount = 20000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Swat White",
            blockNumber = "BLK-DEDUP-1",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 20000.0,
            paidAmount = 20000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(pendingTxn)

        // Edit pending purchase: change freight 20,000 -> 25,000 and switch Paid From Muhammad Cash -> HBL Bank
        repository.modifyTransaction(
            pendingTxn.copy(
                amount = 25000.0,
                freightAmount = 25000.0,
                paidAmount = 25000.0,
                cashAccountId = "acc_bank_hbl"
            )
        )

        // Finalize block @ 15,000/T -> Purchase = 300,000
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-DEDUP-1", 15000.0))
        // Revise rate up to 16,500/T -> Purchase = 330,000
        assertTrue(repository.reviseBlockPurchaseRate("BLK-DEDUP-1", 16500.0, "Quarry grade revision"))
        // Revise rate down to 16,000/T -> Purchase = 320,000
        assertTrue(repository.reviseBlockPurchaseRate("BLK-DEDUP-1", 16000.0, "Weight tolerance"))

        // Verify ZERO duplicate freight txns, exact Cash/Bank balances, exact Freight Expense, exact Supplier Payable
        val activeFreightTxns = db.transactionDao().getAllTransactionsSync()
            .filter { !it.isReversed && it.type == TransactionType.FREIGHT.name && it.blockNumber == "BLK-DEDUP-1" }
        assertEquals(1, activeFreightTxns.size)
        assertEquals("acc_bank_hbl", activeFreightTxns.first().cashAccountId)
        assertEquals(25000.0, activeFreightTxns.first().amount, 0.01)

        val muhammadLedger = repository.getLedgerReport("acc_cash_muhammad")
        assertEquals(0.0, muhammadLedger.closingBalance, 0.01)

        val hblLedger = repository.getLedgerReport("acc_bank_hbl")
        assertEquals(175000.0, hblLedger.closingBalance, 0.01)

        val lines = db.journalDao().getAllJournalLinesSync()
        val freightExpense = lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        assertEquals(25000.0, freightExpense, 0.01)

        val supplierAcc = db.accountDao().getAccountByName("Swat Quarry – Supplier Payable")!!
        val supplierPayable = lines.filter { it.accountId == supplierAcc.id }.sumOf { it.credit - it.debit }
        assertEquals(320000.0, supplierPayable, 0.01)

        val block = db.inventoryDao().getRawBlock("BLK-DEDUP-1")!!
        assertEquals(320000.0, block.purchaseCost, 0.01)
        assertEquals(25000.0, block.freightCost, 0.01)
        assertEquals(345000.0, block.totalLandedCost, 0.01)

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun testPendingRatePurchaseAppearsInInventoryAndPendingFilter() = runBlocking {
        val blockNum = "BLK-INV-VISIBILITY-01"
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-INV-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-16",
            type = TransactionType.PURCHASE.name,
            partyName = "Khyber Marbles",
            description = "Pending block inventory visibility test",
            amount = 15000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black Zebra",
            blockNumber = blockNum,
            weightTons = 18.0,
            ratePerTon = 0.0,
            freightAmount = 15000.0,
            paidAmount = 15000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(pendingTxn)

        // 1. Verify block is saved in raw_blocks table
        val blockInDb = db.inventoryDao().getRawBlock(blockNum)
        assertNotNull("Raw block must exist in database", blockInDb)
        assertEquals("PENDING_RATE", blockInDb!!.purchaseStatus)
        assertEquals("RAW", blockInDb.cuttingStatus)
        assertEquals(18.0, blockInDb.weightTons, 0.01)

        // 2. Verify block appears in repository rawBlocks flow / list
        val allBlocks = db.inventoryDao().getAllRawBlocksSync()
        assertTrue("Block inventory must contain pending block", allBlocks.any { it.blockNumber == blockNum && it.purchaseStatus == "PENDING_RATE" })

        // 3. Verify summary counts pending rate blocks correctly
        val summary = repository.dashboardSummary.first()
        assertEquals(1, summary.pendingRateBlocksCount)
        assertTrue(summary.hasProvisionalValuation)

        // 4. Verify block remains available for cutting before rate finalization
        val cuttingRecord = repository.sendBlockForCutting(
            blockNumber = blockNum,
            cutterName = "Al-Madina Gangsaw",
            dispatchDateString = "2026-11-16",
            dispatchWeightTons = 18.0,
            cuttingRatePerTon = 3000.0
        )
        assertNotNull("Pending rate block must be allowed to enter cutting", cuttingRecord)

        val cutBlock = db.inventoryDao().getRawBlock(blockNum)!!
        assertEquals("PROCESSING", cutBlock.cuttingStatus)
        assertEquals("PENDING_RATE", cutBlock.purchaseStatus)
    }
}
