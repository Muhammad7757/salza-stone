package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextInput
import androidx.room.Database
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.DashboardSummary
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.model.UserRole
import com.example.data.preferences.ThemePreferences
import com.example.data.repository.SalzaRepository
import com.example.domain.AiAssistantEngine
import com.example.ui.screens.BulkSlabProductionDialog
import com.example.ui.screens.ReportsAndAiScreen
import com.example.ui.screens.TransactionEntryDialog
import com.example.ui.theme.SalzaTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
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
class AggregateModeProductionAndSaleTest {

    @get:Rule
    val composeRule = createComposeRule()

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
            val prefs = ThemePreferences(context)
            prefs.setFinishedSlabProductionMode("DIMENSION")
            prefs.setFinishedSlabSaleMode("DIMENSION")
        }
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun test1_independentModePersistenceAndSettingsUiSelection() = runBlocking {
        val prefs = ThemePreferences(context)
        assertEquals("DIMENSION", prefs.finishedSlabProductionModeFlow.first())
        assertEquals("DIMENSION", prefs.finishedSlabSaleModeFlow.first())

        // Switch Production independently to AGGREGATE while Sale remains DIMENSION
        prefs.setFinishedSlabProductionMode("AGGREGATE")
        assertEquals("AGGREGATE", prefs.finishedSlabProductionModeFlow.first())
        assertEquals("DIMENSION", prefs.finishedSlabSaleModeFlow.first())

        // Switch Sale independently to AGGREGATE, then switch Production back to DIMENSION
        prefs.setFinishedSlabSaleMode("AGGREGATE")
        prefs.setFinishedSlabProductionMode("DIMENSION")
        assertEquals("DIMENSION", prefs.finishedSlabProductionModeFlow.first())
        assertEquals("AGGREGATE", prefs.finishedSlabSaleModeFlow.first())

        // Verify Settings UI toggles independently
        var prodMode by mutableStateOf("DIMENSION")
        var saleMode by mutableStateOf("DIMENSION")
        val aiEngine = AiAssistantEngine(repository)

        composeRule.setContent {
            SalzaTheme {
                ReportsAndAiScreen(
                    summary = DashboardSummary(),
                    aiEngine = aiEngine,
                    onLoadProfitAndLoss = { repository.getProfitAndLoss() },
                    onLoadBalanceSheet = { repository.getBalanceSheet() },
                    onLoadTrialBalance = { repository.getTrialBalance() },
                    currentRole = UserRole.OWNER,
                    finishedSlabProductionMode = prodMode,
                    finishedSlabSaleMode = saleMode,
                    onFinishedSlabProductionModeSelected = { prodMode = it },
                    onFinishedSlabSaleModeSelected = { saleMode = it },
                    selectedTab = 3,
                    onTabSelected = {}
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("qa_backups_lazy_column")
            .performScrollToNode(hasTestTag("settings_erp_modes_card"))
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("prod_mode_AGGREGATE").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("AGGREGATE", prodMode)
        assertEquals("DIMENSION", saleMode)

        composeRule.onNodeWithTag("sale_mode_AGGREGATE").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertEquals("AGGREGATE", prodMode)
        assertEquals("AGGREGATE", saleMode)
    }

    @Test
    fun test2_aggregateProductionAccountingInventoryCostAndSyncQueue() = runBlocking {
        val purchase = TransactionEntity(
            id = "TXN-PUR-AGG-01",
            date = System.currentTimeMillis(),
            dateString = "2026-12-01",
            type = TransactionType.PURCHASE.name,
            partyName = "Chagai Marble Mines",
            description = "Purchase Block BLK-AGG-10",
            amount = 200000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black Marble",
            blockNumber = "BLK-AGG-10",
            vehicleNumber = "QTA-900",
            weightTons = 20.0,
            ratePerTon = 9000.0,
            freightAmount = 20000.0,
            paidAmount = 200000.0,
            invoiceNumber = "INV-PUR-AGG-10",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(purchase)

        repository.sendBlockForCutting(
            blockNumber = "BLK-AGG-10",
            cutterName = "Salza Saw Mill",
            dispatchDateString = "2026-12-02",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 2500.0, // 50,000 cutting charge
            paidNowAmount = 50000.0,
            cashAccountId = "acc_cash_muhammad"
        )

        // Total capitalized cost = 200,000 landed + 50,000 cutting = 250,000
        // First partial aggregate batch: 15 pieces, 600 sqft -> keep block in PROCESSING
        val batch1 = repository.aggregateProduceSlabs(
            blockNumber = "BLK-AGG-10",
            completionDateString = "2026-12-03",
            totalPieces = 15,
            producedSqft = 600.0,
            estimatedSellingRate = 550.0,
            wasteTons = 0.5,
            wasteSqft = 10.0,
            isPartial = true,
            notes = "First aggregate batch"
        )
        assertEquals(1, batch1.size)
        val slab1 = batch1.first()
        assertEquals(0.0, slab1.lengthInches, 0.001)
        assertEquals(0.0, slab1.widthInches, 0.001)
        assertEquals(15, slab1.quantityPieces)
        assertEquals(600.0, slab1.totalSqft, 0.001)
        assertEquals(600.0, slab1.availableSqft, 0.001)
        assertEquals(250000.0 / 600.0, slab1.costPerSqft, 0.01)

        val blockMid = db.inventoryDao().getRawBlock("BLK-AGG-10")!!
        assertEquals("PROCESSING", blockMid.cuttingStatus)
        assertEquals(600.0, blockMid.producedSqft, 0.01)

        // Second final aggregate batch: 10 pieces, 400 sqft -> cumulative 1,000 sqft -> 250 Rs./sqft
        val batch2 = repository.aggregateProduceSlabs(
            blockNumber = "BLK-AGG-10",
            completionDateString = "2026-12-04",
            totalPieces = 10,
            producedSqft = 400.0,
            estimatedSellingRate = 550.0,
            wasteTons = 0.5,
            wasteSqft = 15.0,
            isPartial = false,
            notes = "Final aggregate batch"
        )
        assertEquals(1, batch2.size)
        val updatedSlab1 = db.inventoryDao().getFinishedSlab(slab1.slabId)!!
        val updatedSlab2 = db.inventoryDao().getFinishedSlab(batch2.first().slabId)!!
        assertEquals(250.0, updatedSlab1.costPerSqft, 0.01)
        assertEquals(250.0, updatedSlab2.costPerSqft, 0.01)

        val blockDone = db.inventoryDao().getRawBlock("BLK-AGG-10")!!
        assertEquals("SLICED", blockDone.cuttingStatus)
        assertEquals(1000.0, blockDone.producedSqft, 0.01)
        assertEquals(250.0, blockDone.costPerSqft, 0.01)

        val cuttingRec = db.inventoryDao().getCuttingRecordByBlock("BLK-AGG-10")!!
        assertEquals("COMPLETED", cuttingRec.status)
        assertEquals(1000.0, cuttingRec.producedSqft, 0.01)

        val syncQueue = db.syncQueueDao().getPendingItems()
        assertTrue(syncQueue.any { it.entityType == "FINISHED_SLAB" && it.entityId == slab1.slabId })
        assertTrue(syncQueue.any { it.entityType == "RAW_BLOCK" && it.entityId == "BLK-AGG-10" })
        assertTrue(syncQueue.any { it.entityType == "AUDIT_LOG" })

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced && audit.issues.isEmpty())
    }

    @Test
    fun test3_aggregateSalePartialFullAndReversalUpdatesStockPiecesAndCogs() = runBlocking {
        val aggLot = FinishedSlabEntity(
            slabId = "BLK-AGG-20-AGG-001",
            blockNumber = "BLK-AGG-20",
            stoneColor = "Golden Onyx",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 1000.0,
            soldSqft = 0.0,
            availableSqft = 1000.0,
            costPerSqft = 200.0,
            sellingRatePerSqft = 500.0,
            status = "IN_STOCK",
            lengthInches = 0.0,
            widthInches = 0.0,
            quantityPieces = 25,
            notes = "Aggregate stock"
        )
        db.inventoryDao().insertFinishedSlab(aggLot)

        // Partial sale of 400 sqft @ 500/sqft = 200,000
        val sale1 = TransactionEntity(
            id = "TXN-AGG-SALE-1",
            date = System.currentTimeMillis(),
            dateString = "2026-12-05",
            type = TransactionType.SALE.name,
            partyName = "Metro Builders",
            description = "Aggregate Slab Sale: 400.0 sqft",
            amount = 200000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Golden Onyx",
            blockNumber = "BLK-AGG-20",
            slabId = aggLot.slabId,
            squareFeet = 400.0,
            ratePerSqft = 500.0,
            paidAmount = 200000.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-AGG-1",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(sale1)

        val afterSale1 = db.inventoryDao().getFinishedSlab(aggLot.slabId)!!
        assertEquals(400.0, afterSale1.soldSqft, 0.01)
        assertEquals(600.0, afterSale1.availableSqft, 0.01)
        assertEquals(15, afterSale1.quantityPieces)
        assertEquals("PARTIALLY_SOLD", afterSale1.status)

        // Verify COGS journal lines = 400 * 200 = 80,000
        val lines1 = db.journalDao().getLinesByEntryId("JE-TXN-AGG-SALE-1")
        val cogsLine = lines1.first { it.accountId == "acc_cogs_stone" }
        assertEquals(80000.0, cogsLine.debit, 0.01)

        // Full remaining sale of 600 sqft @ 520/sqft = 312,000 (on credit)
        val sale2 = TransactionEntity(
            id = "TXN-AGG-SALE-2",
            date = System.currentTimeMillis(),
            dateString = "2026-12-06",
            type = TransactionType.SALE.name,
            partyName = "Apex Developers",
            description = "Aggregate Slab Sale: 600.0 sqft",
            amount = 312000.0,
            paymentMethod = "Credit",
            cashAccountId = null,
            stoneColor = "Golden Onyx",
            blockNumber = "BLK-AGG-20",
            slabId = aggLot.slabId,
            squareFeet = 600.0,
            ratePerSqft = 520.0,
            paidAmount = 0.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-AGG-2",
            paymentStatus = "UNPAID"
        )
        repository.recordTransaction(sale2)

        val afterSale2 = db.inventoryDao().getFinishedSlab(aggLot.slabId)!!
        assertEquals(1000.0, afterSale2.soldSqft, 0.01)
        assertEquals(0.0, afterSale2.availableSqft, 0.01)
        assertEquals(0, afterSale2.quantityPieces)
        assertEquals("SOLD_OUT", afterSale2.status)

        // Reverse second sale -> restores 600 sqft and 15 pieces cleanly
        val reversed = repository.reverseTransaction("TXN-AGG-SALE-2", "Cancelled order")
        assertTrue(reversed)
        val afterRev = db.inventoryDao().getFinishedSlab(aggLot.slabId)!!
        assertEquals(400.0, afterRev.soldSqft, 0.01)
        assertEquals(600.0, afterRev.availableSqft, 0.01)
        assertEquals(15, afterRev.quantityPieces)
        assertEquals("PARTIALLY_SOLD", afterRev.status)

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced && audit.issues.isEmpty())
    }

    @Test
    fun test4_aggregateProductionAndSaleDialogsSubmitExactPayloads() {
        val rawBlock = RawBlockEntity(
            blockNumber = "BLK-UI-77",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-12-05",
            supplierName = "Quarry Partner",
            stoneColor = "Ziarat White",
            vehicleNumber = "ABC-77",
            weightTons = 12.0,
            ratePerTon = 10000.0,
            purchaseCost = 120000.0,
            freightCost = 12000.0,
            totalLandedCost = 132000.0,
            cuttingStatus = "PROCESSING",
            purchaseStatus = "FINALIZED"
        )

        var prodBlock = ""
        var prodPieces = 0
        var prodSqft = 0.0

        composeRule.setContent {
            SalzaTheme {
                BulkSlabProductionDialog(
                    rawBlocks = listOf(rawBlock),
                    cuttingRecords = emptyList(),
                    preselectedBlock = rawBlock,
                    slabWidths = emptyList(),
                    productionMode = "AGGREGATE",
                    onDismiss = {},
                    onAddCustomWidth = {},
                    onConfirmBulkProduction = { _, _, _, _, _, _, _, _ -> },
                    onConfirmAggregateProduction = { blk, _, pcs, sqft, _, _, _, _, _ ->
                        prodBlock = blk
                        prodPieces = pcs
                        prodSqft = sqft
                    }
                )
            }
        }

        composeRule.waitForIdle()
        composeRule.onNodeWithTag("aggregate_production_dialog").assertIsDisplayed()
        composeRule.onNodeWithTag("agg_pieces_input").performScrollTo().performTextInput("18")
        composeRule.onNodeWithTag("agg_sqft_input").performScrollTo().performTextInput("840")
        composeRule.onNodeWithTag("agg_confirm_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertEquals("BLK-UI-77", prodBlock)
        assertEquals(18, prodPieces)
        assertEquals(840.0, prodSqft, 0.001)
    }

    @Test
    fun test5_aggregateSaleDialogDoesNotRenderDimensionLinesAndSubmitsCleanly() = runBlocking {
        val testCustomer = AccountEntity(
            id = "acc_cust_alpha_marble",
            code = "1105",
            name = "Alpha Marble Gallery – Customer Receivable",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.RECEIVABLE.name,
            partyType = "CUSTOMER",
            isSystem = false,
            isActive = true
        )
        db.accountDao().insertAccount(testCustomer)
        val accounts = db.accountDao().getAllAccountsSync()
        val slab = FinishedSlabEntity(
            slabId = "BLK-UI-88-AGG-001",
            blockNumber = "BLK-UI-88",
            stoneColor = "Golden Onyx",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 500.0,
            soldSqft = 0.0,
            availableSqft = 500.0,
            costPerSqft = 220.0,
            sellingRatePerSqft = 500.0,
            status = "IN_STOCK",
            lengthInches = 0.0,
            widthInches = 0.0,
            quantityPieces = 12
        )

        var savedTxn: TransactionEntity? = null

        composeRule.setContent {
            SalzaTheme {
                TransactionEntryDialog(
                    allAccounts = accounts,
                    rawBlocks = emptyList(),
                    finishedSlabs = listOf(slab),
                    initialType = TransactionType.SALE,
                    initialSaleCategory = "SLAB_SALE",
                    saleMode = "AGGREGATE",
                    onDismiss = {},
                    onSaveTransaction = { txn, _ -> savedTxn = txn }
                )
            }
        }

        composeRule.waitForIdle()
        // Dimension bulk lengths input must NOT exist when saleMode == AGGREGATE
        assertTrue(composeRule.onAllNodesWithText("Multi-Block Slab Bulk Sales").fetchSemanticsNodes().isEmpty())

        // Select customer via party dropdown
        composeRule.onNodeWithText("Search or select Customer...").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Alpha Marble Gallery", substring = true)
            .performClick()
        composeRule.waitForIdle()

        // Select finished stock lot from Aggregate dropdown
        composeRule.onNodeWithTag("agg_sale_stock_dropdown").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(slab.slabId, substring = true).performClick()
        composeRule.waitForIdle()

        // Enter sqft sold
        composeRule.onNodeWithTag("agg_sale_sqft_input").performScrollTo().performTextInput("250")
        composeRule.waitForIdle()

        // Click save
        composeRule.onNodeWithTag("save_transaction_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNotNull(savedTxn)
        assertEquals(slab.slabId, savedTxn?.slabId)
        assertEquals("BLK-UI-88", savedTxn?.blockNumber)
        assertEquals(250.0, savedTxn?.squareFeet ?: 0.0, 0.001)
        assertEquals(500.0, savedTxn?.ratePerSqft ?: 0.0, 0.001)
        assertEquals(125000.0, savedTxn?.amount ?: 0.0, 0.01)

        // Confirm Room v6 schema version is preserved
        assertEquals(6, db.openHelper.readableDatabase.version)

        // Also ensure existing Dimension bulkProduceSlabs stays intact
        val blkDim = RawBlockEntity(
            blockNumber = "BLK-DIM-99",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-12-01",
            supplierName = "Chagai Quarry",
            stoneColor = "Black Marble",
            vehicleNumber = "KHI-99",
            weightTons = 10.0,
            ratePerTon = 10000.0,
            purchaseCost = 100000.0,
            freightCost = 10000.0,
            totalLandedCost = 110000.0,
            cuttingStatus = "PROCESSING",
            purchaseStatus = "FINALIZED"
        )
        db.inventoryDao().insertRawBlock(blkDim)
        val dimSlabs = repository.bulkProduceSlabs(
            blockNumber = "BLK-DIM-99",
            completionDateString = "2026-12-02",
            slabs = listOf(BulkSlabItemInput(24.0, 72.0, 12.0)),
            estimatedSellingRate = 480.0
        )
        assertEquals(1, dimSlabs.size)
        assertEquals(24.0, dimSlabs.first().widthInches, 0.001)
        assertEquals(72.0, dimSlabs.first().lengthInches, 0.001)
    }
}
