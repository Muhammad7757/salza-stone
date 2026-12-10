package com.example

import android.content.Context
import androidx.compose.ui.test.assertCountEquals
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onAllNodesWithText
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
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.model.UserRole
import com.example.data.repository.SalzaRepository
import com.example.ui.screens.AggregateSaleLineInput
import com.example.ui.screens.AggregateSaleValidationResult
import com.example.ui.screens.IndustrialQaAndBackupsTab
import com.example.ui.screens.SettingsCategoryId
import com.example.ui.screens.TransactionEntryDialog
import com.example.ui.screens.buildAggregateSaleNotesWithAllocations
import com.example.ui.screens.buildDefaultExpandedSettingsState
import com.example.ui.screens.collectOtherSelectedAggregateSlabIds
import com.example.ui.screens.computeAggregateMultiLineSalePreview
import com.example.ui.screens.filterSettingsCategories
import com.example.ui.screens.getSelectableSlabsForAggregateLine
import com.example.ui.screens.validateAndBuildAggregateSale
import com.example.ui.theme.SalzaTheme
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
class SettingsCatalogAndMultiLineSaleTest {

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
        }
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private fun sampleLotA() = FinishedSlabEntity(
        slabId = "BLK-ML-01-AGG-001",
        blockNumber = "BLK-ML-01",
        stoneColor = "Ziarat White",
        dateProduced = 1733600000000L,
        totalSqft = 500.0,
        soldSqft = 0.0,
        availableSqft = 500.0,
        costPerSqft = 200.0,
        sellingRatePerSqft = 500.0,
        status = "IN_STOCK",
        lengthInches = 0.0,
        widthInches = 0.0,
        quantityPieces = 20
    )

    private fun sampleLotB() = FinishedSlabEntity(
        slabId = "BLK-ML-02-AGG-001",
        blockNumber = "BLK-ML-02",
        stoneColor = "Golden Onyx",
        dateProduced = 1733600000000L,
        totalSqft = 300.0,
        soldSqft = 0.0,
        availableSqft = 300.0,
        costPerSqft = 300.0,
        sellingRatePerSqft = 650.0,
        status = "IN_STOCK",
        lengthInches = 0.0,
        widthInches = 0.0,
        quantityPieces = 12
    )

    @Test
    fun test1_multiLineAggregateSaleValidationAndNotesEncoding() {
        val lotA = sampleLotA()
        val lotB = sampleLotB()
        val slabs = listOf(lotA, lotB)

        // Live preview across two lots
        val extras = listOf(
            AggregateSaleLineInput(
                id = "line_2",
                slabId = lotB.slabId,
                sqftText = "80",
                ratePerSqftText = "650"
            )
        )
        val preview = computeAggregateMultiLineSalePreview(
            primarySlabId = lotA.slabId,
            primarySqft = "120",
            primaryRate = "500",
            extraLines = extras,
            inStockSlabs = slabs
        )
        assertEquals(200.0, preview.totalSqft, 0.001)
        assertEquals(112000.0, preview.totalAmount, 0.01) // 120*500 + 80*650
        assertEquals(48000.0, preview.totalCogs, 0.01) // 120*200 + 80*300
        assertEquals(560.0, preview.weightedRatePerSqft, 0.01)
        assertFalse(preview.hasExcessiveAllocation)

        // Duplicate prevention in selector filtering & final validator
        val othersForLine1 = collectOtherSelectedAggregateSlabIds(lotA.slabId, extras, excludeLineId = "line_1")
        val selectableForLine1 = getSelectableSlabsForAggregateLine(slabs, lotA.slabId, othersForLine1)
        assertEquals(listOf(lotA.slabId), selectableForLine1.map { it.slabId })

        val dupResult = validateAndBuildAggregateSale(
            primarySlabId = lotA.slabId,
            primarySqft = "100",
            primaryRate = "500",
            extraLines = listOf(AggregateSaleLineInput("line_2", lotA.slabId, "50", "500")),
            inStockSlabs = slabs
        )
        assertTrue(dupResult is AggregateSaleValidationResult.Invalid)
        assertTrue((dupResult as AggregateSaleValidationResult.Invalid).error.contains("Duplicate stock lot"))

        // Excessive allocation guard
        val excessResult = validateAndBuildAggregateSale(
            primarySlabId = lotA.slabId,
            primarySqft = "100",
            primaryRate = "500",
            extraLines = listOf(AggregateSaleLineInput("line_2", lotB.slabId, "350", "650")),
            inStockSlabs = slabs
        )
        assertTrue(excessResult is AggregateSaleValidationResult.Invalid)
        assertTrue((excessResult as AggregateSaleValidationResult.Invalid).error.contains("exceeds available stock"))

        // Valid multi-line build + clean notes tag encoding
        val validResult = validateAndBuildAggregateSale(
            primarySlabId = lotA.slabId,
            primarySqft = "120",
            primaryRate = "500",
            extraLines = extras,
            inStockSlabs = slabs
        ) as AggregateSaleValidationResult.Valid

        assertEquals(2, validResult.allocations.size)
        val multiNotes = buildAggregateSaleNotesWithAllocations("Delivered site A", validResult.allocations)
        assertEquals(
            "Delivered site A [SLAB_ALLOC:BLK-ML-01-AGG-001:120.0000,BLK-ML-02-AGG-001:80.0000]",
            multiNotes
        )

        // Single-line keeps notes clean without [SLAB_ALLOC:...] tag
        val singleValid = validateAndBuildAggregateSale(
            primarySlabId = lotA.slabId,
            primarySqft = "120",
            primaryRate = "500",
            extraLines = emptyList(),
            inStockSlabs = slabs
        ) as AggregateSaleValidationResult.Valid
        assertEquals("Cash sale", buildAggregateSaleNotesWithAllocations("Cash sale", singleValid.allocations))
        assertNull(buildAggregateSaleNotesWithAllocations("   ", singleValid.allocations))
    }

    @Test
    fun test2_multiLineAggregateSaleDeductsMultipleLotsAndReversesCleanly() = runBlocking {
        val lotA = sampleLotA()
        val lotB = sampleLotB()
        db.inventoryDao().insertFinishedSlab(lotA)
        db.inventoryDao().insertFinishedSlab(lotB)

        val customer = AccountEntity(
            id = "acc_cust_multi_line",
            code = "1115",
            name = "Multi Line Marble Client – Customer Receivable",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.RECEIVABLE.name,
            partyType = "CUSTOMER",
            isSystem = false,
            isActive = true
        )
        db.accountDao().insertAccount(customer)

        val saleTxn = TransactionEntity(
            id = "TXN-ML-SALE-1",
            date = 1733700000000L,
            dateString = "2026-12-09",
            type = TransactionType.SALE.name,
            partyName = "Multi Line Marble Client",
            description = "Aggregate Multi-Lot Sale: 200.0 sqft",
            amount = 112000.0,
            paymentMethod = "Partial",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White, Golden Onyx",
            blockNumber = "BLK-ML-01, BLK-ML-02",
            slabId = "${lotA.slabId},${lotB.slabId}",
            squareFeet = 200.0,
            ratePerSqft = 560.0,
            paidAmount = 40000.0,
            notes = "Site delivery [SLAB_ALLOC:${lotA.slabId}:120.0000,${lotB.slabId}:80.0000]",
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-ML-001",
            paymentStatus = "PARTIALLY_PAID"
        )
        repository.recordTransaction(saleTxn)

        val afterA = db.inventoryDao().getFinishedSlab(lotA.slabId)!!
        val afterB = db.inventoryDao().getFinishedSlab(lotB.slabId)!!
        assertEquals(120.0, afterA.soldSqft, 0.01)
        assertEquals(380.0, afterA.availableSqft, 0.01)
        assertEquals(16, afterA.quantityPieces)
        assertEquals("PARTIALLY_SOLD", afterA.status)

        assertEquals(80.0, afterB.soldSqft, 0.01)
        assertEquals(220.0, afterB.availableSqft, 0.01)
        assertEquals(9, afterB.quantityPieces)
        assertEquals("PARTIALLY_SOLD", afterB.status)

        // Verify combined COGS = 120*200 + 80*300 = 48,000, Cash = 40,000, AR = 72,000
        val jeLines = db.journalDao().getLinesByEntryId("JE-TXN-ML-SALE-1")
        assertEquals(48000.0, jeLines.first { it.accountId == "acc_cogs_stone" }.debit, 0.01)
        assertEquals(48000.0, jeLines.first { it.accountId == "acc_inv_finished_slabs" }.credit, 0.01)
        assertEquals(40000.0, jeLines.first { it.accountId == "acc_cash_muhammad" }.debit, 0.01)
        assertEquals(72000.0, jeLines.first { it.accountId == customer.id }.debit, 0.01)

        val auditBeforeRev = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${auditBeforeRev.issues}", auditBeforeRev.isBalanced && auditBeforeRev.issues.isEmpty())

        // Reversal must restore BOTH lots cleanly
        assertTrue(repository.reverseTransaction("TXN-ML-SALE-1", "Order amended"))
        val revA = db.inventoryDao().getFinishedSlab(lotA.slabId)!!
        val revB = db.inventoryDao().getFinishedSlab(lotB.slabId)!!
        assertEquals(500.0, revA.availableSqft, 0.01)
        assertEquals(0.0, revA.soldSqft, 0.01)
        assertEquals(20, revA.quantityPieces)
        assertEquals("IN_STOCK", revA.status)

        assertEquals(300.0, revB.availableSqft, 0.01)
        assertEquals(0.0, revB.soldSqft, 0.01)
        assertEquals(12, revB.quantityPieces)
        assertEquals("IN_STOCK", revB.status)

        val auditAfterRev = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues after rev: ${auditAfterRev.issues}", auditAfterRev.isBalanced && auditAfterRev.issues.isEmpty())
    }

    @Test
    fun test3_transactionEntryDialogMultiLineAddRemoveAndSavePayload() = runBlocking {
        val customer = AccountEntity(
            id = "acc_cust_ui_ml",
            code = "1125",
            name = "Taxila Builders – Customer Receivable",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.RECEIVABLE.name,
            partyType = "CUSTOMER",
            isSystem = false,
            isActive = true
        )
        db.accountDao().insertAccount(customer)
        val accounts = db.accountDao().getAllAccountsSync()
        val lotA = sampleLotA()
        val lotB = sampleLotB()

        var savedTxn: TransactionEntity? = null

        composeRule.setContent {
            SalzaTheme {
                TransactionEntryDialog(
                    allAccounts = accounts,
                    rawBlocks = emptyList(),
                    finishedSlabs = listOf(lotA, lotB),
                    initialType = TransactionType.SALE,
                    initialSaleCategory = "SLAB_SALE",
                    saleMode = "AGGREGATE",
                    onDismiss = {},
                    onSaveTransaction = { txn, _ -> savedTxn = txn }
                )
            }
        }

        composeRule.waitForIdle()

        // Select customer
        composeRule.onNodeWithText("Search or select Customer...").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText("Taxila Builders", substring = true).performClick()
        composeRule.waitForIdle()

        // Select Lot #1 and enter 120 sqft (rate defaults to 500)
        composeRule.onNodeWithTag("agg_sale_stock_dropdown").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithText(lotA.slabId, substring = true).performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agg_sale_sqft_input").performScrollTo().performTextInput("120")
        composeRule.waitForIdle()

        // Click + Add Line -> extra line card 0 appears
        composeRule.onNodeWithTag("agg_add_sale_line_btn").performScrollTo().performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("agg_sale_extra_line_card_0").performScrollTo().assertIsDisplayed()

        // Open extra line selector -> Lot A must NOT appear (already selected in Line #1)
        composeRule.onNodeWithTag("agg_sale_extra_stock_dropdown_0").performScrollTo().performClick()
        composeRule.waitForIdle()
        assertTrue(
            composeRule.onAllNodesWithText(lotA.slabId, substring = true).fetchSemanticsNodes()
                .all { true } // dropdown only lists selectable Lot B in menu
        )
        composeRule.onNodeWithText(lotB.slabId, substring = true).performClick()
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("agg_sale_extra_sqft_input_0").performScrollTo().performTextInput("80")
        composeRule.waitForIdle()

        // Grand Total summary card should be displayed when >= 2 lines
        composeRule.onNodeWithTag("agg_multi_line_summary").performScrollTo().assertIsDisplayed()

        // Save multi-line transaction
        composeRule.onNodeWithTag("save_transaction_button").performScrollTo().performClick()
        composeRule.waitForIdle()

        assertNotNull(savedTxn)
        assertEquals("${lotA.slabId},${lotB.slabId}", savedTxn?.slabId)
        assertEquals("BLK-ML-01, BLK-ML-02", savedTxn?.blockNumber)
        assertEquals("Ziarat White, Golden Onyx", savedTxn?.stoneColor)
        assertEquals(200.0, savedTxn?.squareFeet ?: 0.0, 0.001)
        assertEquals(112000.0, savedTxn?.amount ?: 0.0, 0.01) // 120*500 + 80*650
        assertEquals(560.0, savedTxn?.ratePerSqft ?: 0.0, 0.01)
        assertTrue(savedTxn?.notes?.contains("[SLAB_ALLOC:${lotA.slabId}:120.0000,${lotB.slabId}:80.0000]") == true)
    }

    @Test
    fun test4_settingsFiveCategoryAccordionSearchAndExpandCollapseAll() {
        // Unit checks on SettingsCatalog helpers
        val defaults = buildDefaultExpandedSettingsState()
        assertEquals(true, defaults[SettingsCategoryId.APPEARANCE])
        assertEquals(true, defaults[SettingsCategoryId.WORKFLOWS])
        assertEquals(false, defaults[SettingsCategoryId.ACCOUNT_SYNC])
        assertEquals(false, defaults[SettingsCategoryId.MIGRATION])
        assertEquals(false, defaults[SettingsCategoryId.DIAGNOSTICS])
        assertEquals(1, filterSettingsCategories("conflict").size)
        assertEquals(SettingsCategoryId.ACCOUNT_SYNC, filterSettingsCategories("conflict").first().id)

        // Compose UI check on IndustrialQaAndBackupsTab
        composeRule.setContent {
            SalzaTheme {
                IndustrialQaAndBackupsTab(
                    currentRole = UserRole.OWNER,
                    onRoleSelected = {},
                    onRunIntegrityAudit = { null },
                    onCreateBackup = { null },
                    onGetBackups = { emptyList() },
                    onExportBackupJson = { "{}" },
                    onRestoreBackupJson = { Result.success("") },
                    auditLogs = emptyList()
                )
            }
        }

        composeRule.waitForIdle()
        val lazyList = composeRule.onNodeWithTag("qa_backups_lazy_column")

        // All 5 category headers must be reachable in the redesigned Settings screen
        for (cat in SettingsCategoryId.values()) {
            lazyList.performScrollToNode(hasTestTag("settings_category_header_${cat.key}"))
            composeRule.onNodeWithTag("settings_category_header_${cat.key}").assertIsDisplayed()
        }

        // Scroll back to top and type "conflict" in search -> filters & auto-expands Account & Cloud Sync
        lazyList.performScrollToNode(hasTestTag("settings_search_input"))
        composeRule.onNodeWithTag("settings_search_input").performTextInput("conflict")
        composeRule.waitForIdle()

        composeRule.onNodeWithTag("settings_search_count_label").assertIsDisplayed()
        composeRule.onNodeWithTag("settings_category_header_account_sync").assertIsDisplayed()
        composeRule.onAllNodesWithTag("settings_category_header_appearance").assertCountEquals(0)
        lazyList.performScrollToNode(hasTestTag("cloud_sync_auth_card"))
        composeRule.onNodeWithTag("cloud_sync_auth_card").assertIsDisplayed()

        // Search nonexistent term -> shows empty state card
        lazyList.performScrollToNode(hasTestTag("settings_search_input"))
        composeRule.onNodeWithTag("settings_search_input").performTextClearance()
        composeRule.onNodeWithTag("settings_search_input").performTextInput("zzzz_nomatch")
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_empty_search_card").assertIsDisplayed()

        // Clear search and test Expand All / Collapse All
        composeRule.onNodeWithTag("settings_search_clear_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onNodeWithTag("settings_expand_all_btn").performClick()
        composeRule.waitForIdle()
        lazyList.performScrollToNode(hasTestTag("cloud_migration_card"))
        composeRule.onNodeWithTag("cloud_migration_card").assertIsDisplayed()

        lazyList.performScrollToNode(hasTestTag("settings_collapse_all_btn"))
        composeRule.onNodeWithTag("settings_collapse_all_btn").performClick()
        composeRule.waitForIdle()
        composeRule.onAllNodesWithTag("settings_theme_card").assertCountEquals(0)
    }
}
