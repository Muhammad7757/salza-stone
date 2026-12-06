package com.example

import android.content.Context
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
import androidx.room.withTransaction
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.data.repository.TransactionStagingBundle
import com.example.ui.screens.TransactionEntryDialog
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

/**
 * Isolated Robolectric + In-Memory Room Database test suite verifying:
 * 1. Cancelling/closing a partial Purchase (even after quick-creating block/party/color) leaves ZERO DB traces.
 * 2. Saving a Purchase commits staged entities, transaction, double-entry journals, and raw block atomically.
 * 3. Mid-transaction failures roll back cleanly without leaving orphaned inventory.
 * 4. Orphaned unpurchased stock detector identifies ONLY unlinked stock and removes ONLY confirmed items.
 */
@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class PurchaseCancellationAndReconciliationTest {

    @get:Rule
    val composeTestRule = createComposeRule()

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
    fun testCancellingPartialPurchaseWithQuickCreateBlockWritesNothingToDatabase() = runBlocking {
        val initialAccountsCount = db.accountDao().getAllAccountsSync().size
        var showDialog by mutableStateOf(true)
        var saveInvoked = false

        composeTestRule.setContent {
            if (showDialog) {
                TransactionEntryDialog(
                    allAccounts = emptyList(),
                    rawBlocks = emptyList(),
                    finishedSlabs = emptyList(),
                    initialType = TransactionType.PURCHASE,
                    onDismiss = { showDialog = false },
                    onSaveTransaction = { txn, staging ->
                        saveInvoked = true
                        runBlocking { repository.recordTransaction(txn, staging) }
                        showDialog = false
                    },
                    masterStoneColors = emptyList()
                )
            }
        }

        composeTestRule.waitForIdle()

        // 1. Quick-create a new Stone Color during partial purchase
        composeTestRule.onNodeWithTag("dropdown_stone_variety_/_color").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("Temp Cancel Gold")
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithText("ADD & SELECT COLOR").performClick()
        composeTestRule.waitForIdle()

        // 2. Open Block Number dropdown and type a new block number
        composeTestRule.onNodeWithTag("dropdown_block_number").performScrollTo().performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("dropdown_search_input").performTextInput("BLK-CANCEL-99")
        composeTestRule.waitForIdle()

        // Click Quick Create Block option
        composeTestRule.onNodeWithTag("quick_create_option").performClick()
        composeTestRule.waitForIdle()

        // Enter block details in QuickCreateBlockDialog and press ADD & SELECT BLOCK
        composeTestRule.onAllNodesWithText("Weight (Tons)").onLast().performTextInput("12.5")
        composeTestRule.onAllNodesWithText("Rate / Ton").onLast().performTextInput("20000")
        composeTestRule.onNodeWithText("ADD & SELECT BLOCK").performClick()
        composeTestRule.waitForIdle()

        // Confirm it staged in UI, NOT yet in DB
        assertEquals(0, db.inventoryDao().getAllRawBlocksSync().size)
        assertEquals(0, db.stoneColorDao().getAllStoneColorsSync().size)

        // Now CLOSE / CROSS the purchase dialog without pressing Save Purchase
        composeTestRule.onNodeWithTag("close_txn_dialog").performScrollTo().performClick()
        composeTestRule.waitForIdle()

        // Verify dialog closed and ZERO records were added anywhere in SQLite
        assertFalse(showDialog)
        assertFalse(saveInvoked)
        assertEquals("No raw blocks may be created when purchase is cancelled", 0, db.inventoryDao().getAllRawBlocksSync().size)
        assertEquals("No transactions may be created when purchase is cancelled", 0, db.transactionDao().getAllTransactionsSync().size)
        assertEquals("No journal entries may be created when purchase is cancelled", 0, db.journalDao().getAllJournalEntriesSync().size)
        assertEquals("No journal lines may be created when purchase is cancelled", 0, db.journalDao().getAllJournalLinesSync().size)
        assertEquals("No stone colors may be persisted when purchase is cancelled", 0, db.stoneColorDao().getAllStoneColorsSync().size)
        assertEquals("No extra accounts may be created when purchase is cancelled", initialAccountsCount, db.accountDao().getAllAccountsSync().size)
    }

    @Test
    fun testExplicitSavePurchaseCommitsStagedItemsTransactionInventoryAndBalancedJournalsAtomically() = runBlocking {
        val stagedSupplier = AccountEntity(
            id = "acc_supp_staged_khan",
            code = "2100-KHA",
            name = "Khan Quarry – Supplier Payable",
            category = AccountCategory.LIABILITY.name,
            subCategory = AccountSubCategory.PAYABLE.name,
            partyType = "SUPPLIER",
            isSystem = false
        )
        val stagedColor = StoneColorEntity(
            name = "Teakwood Gold",
            description = "Staged color"
        )
        val stagedBlock = RawBlockEntity(
            blockNumber = "BLK-SAVE-101",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-12",
            supplierName = "Khan Quarry",
            stoneColor = "Teakwood Gold",
            vehicleNumber = "TL-901",
            weightTons = 10.0,
            ratePerTon = 20000.0,
            purchaseCost = 200000.0,
            freightCost = 0.0,
            totalLandedCost = 200000.0
        )

        val purchaseTxn = TransactionEntity(
            id = "TXN-PUR-101",
            date = System.currentTimeMillis(),
            dateString = "2026-11-12",
            type = TransactionType.PURCHASE.name,
            partyName = "Khan Quarry",
            description = "Purchase BLK-SAVE-101",
            amount = 215000.0,
            paymentMethod = "Credit",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Teakwood Gold",
            blockNumber = "BLK-SAVE-101",
            vehicleNumber = "TL-901",
            weightTons = 10.0,
            ratePerTon = 20000.0,
            freightAmount = 15000.0,
            paidAmount = 0.0
        )

        repository.recordTransaction(
            txn = purchaseTxn,
            staging = TransactionStagingBundle(
                stagedAccounts = listOf(stagedSupplier),
                stagedColors = listOf(stagedColor),
                stagedBlocks = listOf(stagedBlock)
            )
        )

        val savedBlock = db.inventoryDao().getRawBlock("BLK-SAVE-101")
        assertNotNull("Saved block must exist in inventory after Save Purchase", savedBlock)
        assertEquals(200000.0, savedBlock!!.purchaseCost, 0.01)
        assertEquals(15000.0, savedBlock.freightCost, 0.01)
        assertEquals(215000.0, savedBlock.totalLandedCost, 0.01)

        val savedTxn = db.transactionDao().getTransactionById("TXN-PUR-101")
        assertNotNull("Saved purchase transaction must exist", savedTxn)

        val savedColors = db.stoneColorDao().getAllStoneColorsSync()
        assertTrue(savedColors.any { it.name == "Teakwood Gold" })

        val lines = db.journalDao().getAllJournalLinesSync()
        val totalDr = lines.sumOf { it.debit }
        val totalCr = lines.sumOf { it.credit }
        assertEquals(215000.0, totalDr, 0.01)
        assertEquals(215000.0, totalCr, 0.01)
    }

    @Test
    fun testAtomicTransactionRollbackOnFailureLeavesNoPartialInventory() = runBlocking {
        try {
            db.withTransaction {
                db.inventoryDao().insertRawBlock(
                    RawBlockEntity(
                        blockNumber = "BLK-ROLLBACK-01",
                        purchaseDate = System.currentTimeMillis(),
                        purchaseDateString = "2026-11-12",
                        supplierName = "Test",
                        stoneColor = "Black",
                        vehicleNumber = "",
                        weightTons = 5.0,
                        ratePerTon = 10000.0,
                        purchaseCost = 50000.0,
                        freightCost = 0.0,
                        totalLandedCost = 50000.0
                    )
                )
                throw RuntimeException("Simulated failure before purchase commit")
            }
        } catch (_: RuntimeException) {
            // Expected rollback
        }

        assertNull(
            "Block inserted inside failed atomic transaction must be rolled back",
            db.inventoryDao().getRawBlock("BLK-ROLLBACK-01")
        )
    }

    @Test
    fun testIdentifyAndSafelyRemoveOnlyOrphanedUnpurchasedBlockPreservingValidData() = runBlocking {
        // 1. Valid purchased block (must NEVER be flagged or deleted)
        val validPurchase = TransactionEntity(
            id = "TXN-VALID-1",
            date = System.currentTimeMillis(),
            dateString = "2026-11-10",
            type = TransactionType.PURCHASE.name,
            partyName = "Sohail",
            description = "Valid Block Purchase",
            amount = 200000.0,
            paymentMethod = "Credit",
            stoneColor = "Black Gold",
            blockNumber = "BLK-VALID-01",
            weightTons = 10.0,
            ratePerTon = 20000.0,
            freightAmount = 0.0,
            paidAmount = 0.0
        )
        repository.recordTransaction(validPurchase)

        // 2. Valid block sent for cutting (must NEVER be flagged or deleted)
        val validCutPurchase = TransactionEntity(
            id = "TXN-VALID-2",
            date = System.currentTimeMillis(),
            dateString = "2026-11-10",
            type = TransactionType.PURCHASE.name,
            partyName = "Sohail",
            description = "Cut Block Purchase",
            amount = 150000.0,
            paymentMethod = "Credit",
            stoneColor = "Verona",
            blockNumber = "BLK-CUT-02",
            weightTons = 10.0,
            ratePerTon = 15000.0,
            freightAmount = 0.0,
            paidAmount = 0.0
        )
        repository.recordTransaction(validCutPurchase)
        db.inventoryDao().insertCuttingRecord(
            CuttingRecordEntity(
                id = "CUT-02",
                blockNumber = "BLK-CUT-02",
                cuttingDate = System.currentTimeMillis(),
                cuttingDateString = "2026-11-11",
                cutterCharges = 50000.0,
                cutterName = "Al-Noor Gang Saw",
                producedSqft = 0.0,
                wasteTons = 0.0,
                status = "IN_PROGRESS"
            )
        )

        // 3. Simulate the exact orphaned block left behind by the old cancelled purchase bug
        val orphanedBlock = RawBlockEntity(
            blockNumber = "BLK-ORPHAN-999",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-12",
            supplierName = "Partial Supplier",
            stoneColor = "Ziarat White",
            vehicleNumber = "",
            weightTons = 14.0,
            ratePerTon = 18000.0,
            purchaseCost = 252000.0,
            freightCost = 0.0,
            totalLandedCost = 252000.0,
            cuttingStatus = "RAW"
        )
        db.inventoryDao().insertRawBlock(orphanedBlock)

        // Verify detector finds ONLY BLK-ORPHAN-999
        val detected = SalzaRepository.findOrphanedUnpurchasedBlocks(
            rawBlocks = db.inventoryDao().getAllRawBlocksSync(),
            transactions = db.transactionDao().getAllTransactionsSync(),
            cuttingRecords = db.inventoryDao().getAllCuttingRecordsSync(),
            finishedSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        )
        assertEquals(1, detected.size)
        assertEquals("BLK-ORPHAN-999", detected[0].blockNumber)

        // Verify Integrity Audit flags the orphaned stock
        val preAudit = backupManager.performIntegrityAudit()
        assertFalse(preAudit.isBalanced)
        assertTrue(preAudit.issues.any { it.contains("BLK-ORPHAN-999") })

        // Verify safety guard BLOCKS removal of a valid purchased block
        val blockedResult = repository.removeOrphanedUnpurchasedBlock("BLK-VALID-01")
        assertTrue("Safety guard must refuse deleting valid purchased block", blockedResult.isFailure)
        assertNotNull(db.inventoryDao().getRawBlock("BLK-VALID-01"))

        // Execute confirmed removal of ONLY BLK-ORPHAN-999
        val removeResult = repository.removeOrphanedUnpurchasedBlock("BLK-ORPHAN-999")
        assertTrue(removeResult.isSuccess)
        assertNull("Orphaned block must be deleted", db.inventoryDao().getRawBlock("BLK-ORPHAN-999"))

        // Verify ALL valid blocks, transactions, cutting records, and accounting remain untouched
        assertNotNull(db.inventoryDao().getRawBlock("BLK-VALID-01"))
        assertNotNull(db.inventoryDao().getRawBlock("BLK-CUT-02"))
        assertEquals(2, db.transactionDao().getAllTransactionsSync().size)

        // Verify Integrity Audit is now 100% clean and balanced
        val postAudit = backupManager.performIntegrityAudit()
        assertTrue("Audit should pass with zero issues after orphan removal: ${postAudit.issues}", postAudit.isBalanced)
        assertEquals(0.0, postAudit.delta, 0.001)

        // Verify audit log recorded the safe removal
        val logs = db.auditDao().getAllLogsSync()
        assertTrue(logs.any { it.action == "ORPHAN_UNPURCHASED_BLOCK_REMOVED" && it.details.contains("BLK-ORPHAN-999") })
    }
}
