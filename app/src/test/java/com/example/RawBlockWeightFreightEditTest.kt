package com.example

import android.content.Context
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
import androidx.compose.ui.test.onLast
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.compose.ui.test.performScrollToNode
import androidx.compose.ui.test.performTextClearance
import androidx.compose.ui.test.performTextInput
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.ProducedSlabEntryInput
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
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class RawBlockWeightFreightEditTest {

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

    private suspend fun assertAccountingAndAuditHealthy(label: String) {
        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue(
            "$label integrity audit failed: issues=${audit.issues}, debit=${audit.totalDebits}, credit=${audit.totalCredits}",
            audit.isBalanced && audit.issues.isEmpty()
        )
        val tb = repository.getTrialBalance()
        val tbDebit = tb.sumOf { it.debit }
        val tbCredit = tb.sumOf { it.credit }
        assertEquals("$label Trial Balance D == C", tbDebit, tbCredit, 0.05)

        val bs = repository.getBalanceSheet()
        assertEquals(
            "$label Balance Sheet A == L + E",
            bs.totalAssets,
            bs.totalLiabilitiesAndEquity,
            0.05
        )
    }

    @Test
    fun testFinalizedRawBlockWeightAndFreightIncreaseAndDecreaseKeepsFreightOutOfSupplierPayable() = runBlocking {
        // 1. Purchase block on Credit: 20T @ 10,000 + Freight 15,000 = 215,000 landed
        val purchaseTxn = TransactionEntity(
            id = "TXN-PUR-RAW-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-24",
            type = TransactionType.PURCHASE.name,
            partyName = "Aimal Khan",
            description = "Purchase BLK-RAW-01",
            amount = 215000.0,
            paymentMethod = "Credit",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            blockNumber = "BLK-RAW-01",
            vehicleNumber = "TK-101",
            weightTons = 20.0,
            ratePerTon = 10000.0,
            freightAmount = 15000.0,
            paidAmount = 0.0,
            purchaseStatus = "FINALIZED",
            paymentStatus = "UNPAID"
        )
        repository.recordTransaction(purchaseTxn)

        // Increase weight 20 -> 24T (+40,000 stone) and freight 15,000 -> 20,000 (+5,000 freight)
        val incOk = repository.editRawBlockWeightAndFreight(
            blockNumber = "BLK-RAW-01",
            newWeightTons = 24.0,
            newFreightCost = 20000.0,
            reason = "Weighbridge & carriage slip correction",
            dateString = "2026-11-25"
        )
        assertTrue(incOk)

        val blockAfterInc = db.inventoryDao().getRawBlock("BLK-RAW-01")!!
        assertEquals(24.0, blockAfterInc.weightTons, 0.001)
        assertEquals(240000.0, blockAfterInc.purchaseCost, 0.01)
        assertEquals(20000.0, blockAfterInc.freightCost, 0.01)
        assertEquals(260000.0, blockAfterInc.totalLandedCost, 0.01)
        assertEquals(260000.0 / 24.0, blockAfterInc.totalLandedCost / blockAfterInc.weightTons, 0.01)

        // Original purchase txn reflects new weight & freight, AND history STOCK_ADJUSTMENT is created
        val updatedOrig = db.transactionDao().getTransactionById("TXN-PUR-RAW-01")!!
        assertEquals(24.0, updatedOrig.weightTons ?: 0.0, 0.001)
        assertEquals(20000.0, updatedOrig.freightAmount ?: 0.0, 0.01)
        assertEquals(260000.0, updatedOrig.amount, 0.01)
        val editVouchers = db.transactionDao().getAllTransactionsSync().filter { it.id.startsWith("TXN-EDIT-BLK-RAW-01") }
        assertEquals(1, editVouchers.size)

        // Supplier payable must strictly be 240,000 (Freight 20,000 MUST NOT be added!)
        val supplierAcc = db.accountDao().getAllAccountsSync().first { it.name.contains("Aimal Khan") }
        val supplierLines = db.journalDao().getAllJournalLinesSync().filter { it.accountId == supplierAcc.id }
        val supplierPayable = supplierLines.sumOf { it.credit - it.debit }
        assertEquals(240000.0, supplierPayable, 0.01)

        // Freight Payable must remain ZERO (freight is paid immediately from Cash/Bank)
        val freightPayable = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_freight_payable" }
            .sumOf { it.credit - it.debit }
        assertEquals(0.0, freightPayable, 0.01)

        val cashReductionAfterInc = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_cash_muhammad" }
            .sumOf { it.credit - it.debit }
        assertEquals(20000.0, cashReductionAfterInc, 0.01)

        // Decrease weight 24 -> 18T (-60,000 stone) and freight 20,000 -> 12,000 (-8,000 freight)
        val decOk = repository.editRawBlockWeightAndFreight(
            blockNumber = "BLK-RAW-01",
            newWeightTons = 18.0,
            newFreightCost = 12000.0,
            reason = "Moisture & freight discount",
            dateString = "2026-11-25"
        )
        assertTrue(decOk)

        val blockAfterDec = db.inventoryDao().getRawBlock("BLK-RAW-01")!!
        assertEquals(18.0, blockAfterDec.weightTons, 0.001)
        assertEquals(180000.0, blockAfterDec.purchaseCost, 0.01)
        assertEquals(12000.0, blockAfterDec.freightCost, 0.01)
        assertEquals(192000.0, blockAfterDec.totalLandedCost, 0.01)

        val supplierPayableDec = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == supplierAcc.id }
            .sumOf { it.credit - it.debit }
        assertEquals(180000.0, supplierPayableDec, 0.01)

        val freightPayableDec = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_freight_payable" }
            .sumOf { it.credit - it.debit }
        assertEquals(0.0, freightPayableDec, 0.01)

        val cashReductionAfterDec = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_cash_muhammad" }
            .sumOf { it.credit - it.debit }
        assertEquals(12000.0, cashReductionAfterDec, 0.01)

        val auditLogs = db.auditDao().getAllLogs().first()
        assertEquals(2, auditLogs.count { it.action == "BLOCK_WEIGHT_FREIGHT_EDITED" })
        assertTrue(blockAfterDec.auditHistoryJson.contains("Moisture & freight discount"))

        assertAccountingAndAuditHealthy("Finalized RAW Inc/Dec")
    }

    @Test
    fun testPendingRateEditThenFinalizationAndPostFinalizationEditReconcilesFreightExpenseAndSupplierPayable() = runBlocking {
        // 1. Save pending rate block: 20T, freight 18,000 paid via cash
        val pendingTxn = TransactionEntity(
            id = "TXN-PUR-PEND-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-24",
            type = TransactionType.PURCHASE.name,
            partyName = "Ziarat Mines",
            description = "Pending block BLK-PEND-01",
            amount = 18000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            blockNumber = "BLK-PEND-01",
            vehicleNumber = "TK-202",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 18000.0,
            paidAmount = 18000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(pendingTxn)

        // Edit while PENDING_RATE: 20 -> 25T, freight 18,000 -> 25,000
        assertTrue(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-PEND-01",
                newWeightTons = 25.0,
                newFreightCost = 25000.0,
                reason = "Scale re-check while rate pending",
                dateString = "2026-11-25"
            )
        )

        val pendingBlock = db.inventoryDao().getRawBlock("BLK-PEND-01")!!
        assertEquals("PENDING_RATE", pendingBlock.purchaseStatus)
        assertEquals(25.0, pendingBlock.weightTons, 0.001)
        assertEquals(25000.0, pendingBlock.freightCost, 0.01)
        assertEquals(0.0, pendingBlock.purchaseCost, 0.01)

        // Freight expense account must now reflect 25,000
        val expFrtBeforeFin = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_exp_freight" }
            .sumOf { it.debit - it.credit }
        assertEquals(25000.0, expFrtBeforeFin, 0.01)

        // Now finalize rate @ 12,000/Ton -> stone purchase = 25 * 12,000 = 300,000
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-PEND-01", 12000.0, "2026-11-25"))
        val finBlock = db.inventoryDao().getRawBlock("BLK-PEND-01")!!
        assertEquals(300000.0, finBlock.purchaseCost, 0.01)
        assertEquals(325000.0, finBlock.totalLandedCost, 0.01)

        // Now edit again AFTER finalization (TXN-FIN-BLK-PEND-01): weight 25 -> 22T, freight 25,000 -> 21,000
        assertTrue(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-PEND-01",
                newWeightTons = 22.0,
                newFreightCost = 21000.0,
                reason = "Post-finalization correction",
                dateString = "2026-11-25"
            )
        )

        val postFinBlock = db.inventoryDao().getRawBlock("BLK-PEND-01")!!
        assertEquals(22.0, postFinBlock.weightTons, 0.001)
        assertEquals(264000.0, postFinBlock.purchaseCost, 0.01)
        assertEquals(21000.0, postFinBlock.freightCost, 0.01)
        assertEquals(285000.0, postFinBlock.totalLandedCost, 0.01)

        // Supplier payable must strictly be 264,000 (stone only)
        val suppAcc = db.accountDao().getAllAccountsSync().first { it.name.contains("Ziarat Mines") }
        val suppBal = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == suppAcc.id }
            .sumOf { it.credit - it.debit }
        assertEquals(264000.0, suppBal, 0.01)

        // Expensed freight net = 21,000
        val expFrtAfterFin = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_exp_freight" }
            .sumOf { it.debit - it.credit }
        assertEquals(21000.0, expFrtAfterFin, 0.01)

        assertAccountingAndAuditHealthy("Pending Rate Edit & Post-Finalization Edit")
    }

    @Test
    fun testBlockInCuttingUpdatesCuttingRecordWipCutterPayableAndRejectsAfterSliced() = runBlocking {
        // 1. Purchase block 20T @ 10,000 + Freight 10,000 = 210,000 landed
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PUR-CUT-01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-24",
                type = TransactionType.PURCHASE.name,
                partyName = "Suleman Stone",
                description = "Block BLK-CUT-01",
                amount = 210000.0,
                paymentMethod = "Credit",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Ziarat White",
                blockNumber = "BLK-CUT-01",
                weightTons = 20.0,
                ratePerTon = 10000.0,
                freightAmount = 10000.0,
                paidAmount = 0.0,
                purchaseStatus = "FINALIZED",
                paymentStatus = "UNPAID"
            )
        )

        // Dispatch for cutting @ Rs. 5,000/T -> initial cuttingCost = 100,000
        val cr = repository.sendBlockForCutting(
            blockNumber = "BLK-CUT-01",
            cutterName = "Alps Cutting",
            dispatchDateString = "2026-11-24",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 5000.0,
            bladeCharges = 5000.0
        )

        // Edit while IN_CUTTING / PROCESSING: weight 20 -> 26T, freight 10,000 -> 14,000
        assertTrue(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-CUT-01",
                newWeightTons = 26.0,
                newFreightCost = 14000.0,
                reason = "Scale discrepancy at cutter gate",
                dateString = "2026-11-25"
            )
        )

        val updatedCr = db.inventoryDao().getCuttingRecordById(cr.id)!!
        assertEquals(26.0, updatedCr.dispatchWeightTons, 0.001)
        assertEquals(130000.0, updatedCr.cutterCharges, 0.01) // 26 * 5,000
        assertEquals(135000.0, updatedCr.totalCuttingCost, 0.01) // 130k + 5k blade

        val linkedCutTxn = db.transactionDao().getTransactionById("TXN-${cr.id}")!!
        assertEquals(135000.0, linkedCutTxn.amount, 0.01)
        assertEquals(26.0, linkedCutTxn.weightTons ?: 0.0, 0.001)

        // Cutter payable ledger & Cutting WIP must both reflect 135,000
        val cutterAcc = db.accountDao().getAllAccountsSync().first { it.name.contains("Alps Cutting") }
        val cutterBal = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == cutterAcc.id }
            .sumOf { it.credit - it.debit }
        assertEquals(135000.0, cutterBal, 0.01)

        val wipBal = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_cogs_cutting" }
            .sumOf { it.debit - it.credit }
        assertEquals(135000.0, wipBal, 0.01)

        assertAccountingAndAuditHealthy("Block in Cutting WIP Update")

        // Complete cutting -> status becomes SLICED
        repository.completeCutting(
            blockNumber = "BLK-CUT-01",
            completionDateString = "2026-11-25",
            producedSlabs = listOf(
                ProducedSlabEntryInput(
                    slabId = "SLAB-CUT-01",
                    stoneColor = "Ziarat White",
                    lengthInches = 96.0,
                    widthInches = 48.0,
                    quantityPieces = 10,
                    directSqft = 400.0,
                    estimatedSellingRate = 1200.0
                )
            ),
            wastageTons = 1.0,
            wastageSqft = 20.0,
            isPartial = false
        )

        val slicedBlock = db.inventoryDao().getRawBlock("BLK-CUT-01")!!
        assertEquals("SLICED", slicedBlock.cuttingStatus)

        // Editing SLICED block MUST be rejected
        assertFalse(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-CUT-01",
                newWeightTons = 30.0,
                newFreightCost = 20000.0,
                reason = "Should be blocked after slicing"
            )
        )
        assertEquals(26.0, db.inventoryDao().getRawBlock("BLK-CUT-01")!!.weightTons, 0.001)
    }

    @Test
    fun testPartialCuttingWithProducedAndSoldSlabsRevaluesSlabInventoryAndCogs() = runBlocking {
        // 1. Purchase block 10T @ 10,000 + Freight 20,000 = 120,000 landed
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PUR-PART-01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-24",
                type = TransactionType.PURCHASE.name,
                partyName = "Quetta Quarry",
                description = "Block BLK-PART-01",
                amount = 120000.0,
                paymentMethod = "Credit",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Ziarat White",
                blockNumber = "BLK-PART-01",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                freightAmount = 20000.0,
                paidAmount = 0.0,
                purchaseStatus = "FINALIZED",
                paymentStatus = "UNPAID"
            )
        )

        repository.sendBlockForCutting(
            blockNumber = "BLK-PART-01",
            cutterName = "Star Saw",
            dispatchDateString = "2026-11-24",
            dispatchWeightTons = 10.0,
            cuttingRatePerTon = 8000.0 // 80,000 cutting
        )

        // Partial cutting produces 200 sqft (status stays PROCESSING), initial prod cost = 120k + 80k = 200k => Rs. 1,000/sqft
        repository.completeCutting(
            blockNumber = "BLK-PART-01",
            completionDateString = "2026-11-24",
            producedSlabs = listOf(
                ProducedSlabEntryInput(
                    slabId = "SLAB-PART-01",
                    stoneColor = "Ziarat White",
                    lengthInches = 96.0,
                    widthInches = 60.0,
                    quantityPieces = 5,
                    directSqft = 200.0,
                    estimatedSellingRate = 1500.0
                )
            ),
            wastageTons = 0.5,
            wastageSqft = 10.0,
            isPartial = true
        )

        // Sell 100 sqft (50%) before weight/freight edit
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-SALE-PART-01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-24",
                type = TransactionType.SALE.name,
                partyName = "Lahore Marble",
                description = "Sale of partial slabs",
                amount = 150000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Ziarat White",
                slabId = "SLAB-PART-01",
                squareFeet = 100.0,
                ratePerSqft = 1500.0,
                paidAmount = 150000.0
            )
        )

        // Now edit weight 10 -> 14T (+40,000 stone + 32,000 cutting = +72,000 total) and keep freight 20,000
        // New total prod cost = 140k + 20k + 112k = 272,000 / 200 sqft = Rs. 1,360/sqft
        assertTrue(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-PART-01",
                newWeightTons = 14.0,
                newFreightCost = 20000.0,
                reason = "Partial cut weight correction",
                dateString = "2026-11-25"
            )
        )

        val updatedSlab = db.inventoryDao().getFinishedSlab("SLAB-PART-01")!!
        assertEquals(1360.0, updatedSlab.costPerSqft, 0.01)

        // 50% sold (COGS) & 50% unsold (Finished Slab Inventory) -> 136,000 each
        val finishedInvBal = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_inv_finished_slabs" }
            .sumOf { it.debit - it.credit }
        val cogsStoneBal = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_cogs_stone" }
            .sumOf { it.debit - it.credit }
        assertEquals(136000.0, finishedInvBal, 0.05)
        assertEquals(136000.0, cogsStoneBal, 0.05)

        assertAccountingAndAuditHealthy("Partial Cutting Slab Revaluation")
    }

    @Test
    fun testSoldRawRejectionUiVisibilityAndLiveSyncFlagSafety() = runBlocking {
        assertTrue(
            "Live two-way production writes must be enabled",
            SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED
        )

        // Seed 1 RAW block and 1 SOLD_RAW / SLICED block
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-UI-RAW",
                date = System.currentTimeMillis(),
                dateString = "2026-11-24",
                type = TransactionType.PURCHASE.name,
                partyName = "Mine UI",
                description = "UI RAW",
                amount = 110000.0,
                paymentMethod = "Credit",
                stoneColor = "Ziarat White",
                blockNumber = "BLK-UI-EDITABLE",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                freightAmount = 10000.0,
                paidAmount = 0.0
            )
        )
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-UI-SOLD",
                date = System.currentTimeMillis(),
                dateString = "2026-11-24",
                type = TransactionType.PURCHASE.name,
                partyName = "Mine UI",
                description = "UI SOLD RAW",
                amount = 100000.0,
                paymentMethod = "Credit",
                stoneColor = "Ziarat White",
                blockNumber = "BLK-UI-SOLD",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                freightAmount = 0.0,
                paidAmount = 0.0
            )
        )
        val soldBlk = db.inventoryDao().getRawBlock("BLK-UI-SOLD")!!
        db.inventoryDao().insertRawBlock(soldBlk.copy(cuttingStatus = "SOLD_RAW"))

        assertFalse(
            repository.editRawBlockWeightAndFreight(
                blockNumber = "BLK-UI-SOLD",
                newWeightTons = 15.0,
                newFreightCost = 5000.0,
                reason = "Blocked on SOLD_RAW"
            )
        )

        var confirmedBlock: String? = null
        var confirmedWeight = 0.0
        var confirmedFreight = 0.0

        val blocksSnapshot = db.inventoryDao().getAllRawBlocksSync()
        val slabsSnapshot = db.inventoryDao().getAllFinishedSlabsSync()
        val cutsSnapshot = db.inventoryDao().getAllCuttingRecordsSync()
        val colorsSnapshot = db.stoneColorDao().getAllStoneColorsSync()
        val accsSnapshot = db.accountDao().getAllAccountsSync()

        composeTestRule.setContent {
            InventoryScreen(
                rawBlocks = blocksSnapshot,
                finishedSlabs = slabsSnapshot,
                cuttingRecords = cutsSnapshot,
                stoneColors = colorsSnapshot,
                accounts = accsSnapshot,
                onAddBlockClick = {},
                onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                onCompleteCutting = { _, _, _, _, _, _, _ -> },
                onAdjustSlabInventory = { _, _, _ -> },
                onSaveStoneColor = {},
                onDeleteStoneColor = {},
                onEditWeightFreight = { b, w, f, _ ->
                    confirmedBlock = b
                    confirmedWeight = w
                    confirmedFreight = f
                }
            )
        }

        composeTestRule.waitForIdle()

        // Editable RAW block shows Edit Wt/Frt button; SOLD_RAW block does NOT
        composeTestRule.onNodeWithTag("raw_blocks_list")
            .performScrollToNode(hasTestTag("btn_edit_weight_freight_BLK-UI-EDITABLE"))
        composeTestRule.onNodeWithTag("btn_edit_weight_freight_BLK-UI-EDITABLE")
            .performScrollTo()
            .assertIsDisplayed()
        composeTestRule.onAllNodesWithTag("btn_edit_weight_freight_BLK-UI-SOLD").assertCountEquals(0)

        // Open dialog and edit weight & freight
        composeTestRule.onNodeWithTag("btn_edit_weight_freight_BLK-UI-EDITABLE")
            .performScrollTo()
            .performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("input_edit_weight").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("input_edit_weight").performTextInput("12.5")
        composeTestRule.onNodeWithTag("input_edit_freight").performScrollTo().performTextClearance()
        composeTestRule.onNodeWithTag("input_edit_freight").performTextInput("14000")
        composeTestRule.onNodeWithTag("input_edit_reason").performScrollTo().performTextInput("UI verify")
        composeTestRule.onNodeWithTag("btn_confirm_edit_weight_freight").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertEquals("BLK-UI-EDITABLE", confirmedBlock)
        assertEquals(12.5, confirmedWeight, 0.001)
        assertEquals(14000.0, confirmedFreight, 0.01)
    }

    @Test
    fun testImmediateFreightPurchaseViaUiDialogUsesSelectedCashInHandWithZeroFreightPayable() = runBlocking {
        // Seed explicit "Cash in Hand" account alongside Bank account
        val cashInHandAcc = AccountEntity(
            id = "acc_cash_in_hand_test",
            code = "1015",
            name = "Cash in Hand",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.CASH.name,
            isSystem = false,
            isActive = true,
            openingBalance = 0.0
        )
        val bankAcc = AccountEntity(
            id = "acc_bank_hbl_test",
            code = "1055",
            name = "HBL Business Bank",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.BANK.name,
            isSystem = false,
            isActive = true,
            openingBalance = 0.0
        )
        repository.saveAccount(cashInHandAcc)
        repository.saveAccount(bankAcc)

        var showDialog by mutableStateOf(true)
        var savedTxnId: String? = null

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
                        savedTxnId = txn.id
                        runBlocking { repository.recordTransaction(txn, staging) }
                        showDialog = false
                    }
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Create Supplier "Khyber Mines"
        composeTestRule.onNodeWithTag("dropdown_supplier").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("Khyber Mines")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("SAVE & LINK LEDGER").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 2. Create Block "BLK-IMM-100K" (10 Tons)
        composeTestRule.onNodeWithTag("dropdown_block_number").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("BLK-IMM-100K")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onAllNodesWithText("Weight (Tons)").onLast().performTextInput("10")
        composeTestRule.onNodeWithText("ADD & SELECT BLOCK").performClick()
        composeTestRule.waitForIdle()

        // 3. Enter Rate/Ton = 10,000 (Stone = 100,000) & Freight = 10,000
        composeTestRule.onAllNodesWithText("Rate / Ton").onLast().performScrollTo().performTextInput("10000")
        composeTestRule.onAllNodesWithText("Freight").onLast().performScrollTo().performTextInput("10000")
        composeTestRule.waitForIdle()

        // 4. Select Credit for Stone (Freight must STILL be paid immediately from Cash in Hand!)
        composeTestRule.onNodeWithText("Credit / Unpaid").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // 5. Select "Cash in Hand" (Code: 1015) in Paid From (Cash / Bank) dropdown
        composeTestRule.onNodeWithTag("dropdown_freight_paid_from").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("Code: 1015", substring = true).performClick()
        composeTestRule.waitForIdle()

        // 6. Post & Generate Invoice
        composeTestRule.onNodeWithText("POST & GENERATE INVOICE").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        assertFalse("Dialog must close after saving", showDialog)
        assertNotNull(savedTxnId)

        // Verify Raw Block landed cost = 100,000 + 10,000 = 110,000
        val blk = db.inventoryDao().getRawBlock("BLK-IMM-100K")!!
        assertEquals(100000.0, blk.purchaseCost, 0.01)
        assertEquals(10000.0, blk.freightCost, 0.01)
        assertEquals(110000.0, blk.totalLandedCost, 0.01)
        assertEquals("FINALIZED", blk.purchaseStatus)

        // Verify Journal lines for this purchase
        val jeLines = db.journalDao().getLinesByEntryId("JE-$savedTxnId")
        val debits = jeLines.sumOf { it.debit }
        val credits = jeLines.sumOf { it.credit }
        assertEquals("Journal Debits must equal Credits", debits, credits, 0.01)
        assertEquals(110000.0, debits, 0.01)

        // Stone Supplier Payable MUST be 100,000 (freight excluded)
        val suppAcc = db.accountDao().getAllAccountsSync().first { it.name.contains("Khyber Mines") }
        val suppBalance = jeLines.filter { it.accountId == suppAcc.id }.sumOf { it.credit - it.debit }
        assertEquals(100000.0, suppBalance, 0.01)

        // Cash in Hand MUST be credited immediately by 10,000 (balance reduced by 10,000)
        val cashReduction = jeLines.filter { it.accountId == cashInHandAcc.id }.sumOf { it.credit - it.debit }
        assertEquals(10000.0, cashReduction, 0.01)

        // Freight Payable MUST remain ZERO and acc_freight_payable must NOT exist
        val allFrtPayable = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_freight_payable" }
            .sumOf { it.credit - it.debit }
        assertEquals(0.0, allFrtPayable, 0.01)

        // Also test Partial stone payment via Bank + Freight via Cash in Hand on a second purchase
        repository.recordTransaction(
            TransactionEntity(
                id = "TXN-PARTIAL-SPLIT-01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-25",
                type = TransactionType.PURCHASE.name,
                partyName = "Khyber Mines",
                description = "Split account purchase",
                amount = 110000.0,
                paymentMethod = "Cash",
                cashAccountId = bankAcc.id,
                targetCashAccountId = cashInHandAcc.id,
                stoneColor = "Ziarat White",
                blockNumber = "BLK-SPLIT-01",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                freightAmount = 10000.0,
                paidAmount = 40000.0, // 30k stone + 10k freight
                purchaseStatus = "FINALIZED"
            )
        )
        val splitLines = db.journalDao().getLinesByEntryId("JE-TXN-PARTIAL-SPLIT-01")
        assertEquals(70000.0, splitLines.filter { it.accountId == suppAcc.id }.sumOf { it.credit - it.debit }, 0.01)
        assertEquals(30000.0, splitLines.filter { it.accountId == bankAcc.id }.sumOf { it.credit - it.debit }, 0.01)
        assertEquals(10000.0, splitLines.filter { it.accountId == cashInHandAcc.id }.sumOf { it.credit - it.debit }, 0.01)
        assertEquals(0.0, splitLines.filter { it.accountId == "acc_freight_payable" }.sumOf { it.credit - it.debit }, 0.01)

        assertAccountingAndAuditHealthy("Immediate Freight UI + Split Account Purchase")
    }
}
