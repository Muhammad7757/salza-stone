package com.example

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollTo
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.DashboardSummary
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.LedgerReport
import com.example.data.model.LedgerStatementItem
import com.example.data.model.MonthlyTrendItem
import com.example.data.model.RawBlockEntity
import com.example.data.model.StoneColorBreakdown
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.model.UserRole
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ThemePreferences
import com.example.data.repository.SalzaRepository
import com.example.domain.AiAssistantEngine
import com.example.ui.invoice.InvoicePreviewDialog
import com.example.ui.invoice.RecordPaymentDialog
import com.example.ui.screens.AccountsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.LedgerStatementDialog
import com.example.ui.screens.ReportsAndAiScreen
import com.example.ui.screens.TransactionEntryDialog
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.DarkSalzaColors
import com.example.ui.theme.LightSalzaColors
import com.example.ui.theme.LocalSalzaColors
import com.example.ui.theme.SalzaColors
import com.example.ui.theme.SalzaTheme
import com.example.ui.theme.resolveIsDarkTheme
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.max
import kotlin.math.min

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ThemeModeAndLightUiTest {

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
            ThemePreferences(context).setThemeMode(AppThemeMode.DARK)
        }
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    private fun contrastRatio(fg: Color, bg: Color): Double {
        val l1 = fg.luminance().toDouble()
        val l2 = bg.luminance().toDouble()
        val bright = max(l1, l2)
        val dark = min(l1, l2)
        return (bright + 0.05) / (dark + 0.05)
    }

    @Test
    fun test1_themePreferencesPersistAcrossInstancesAndFallbackSafely() = runBlocking {
        val prefsFirst = ThemePreferences(context)
        assertEquals(AppThemeMode.DARK, prefsFirst.themeModeFlow.first())

        prefsFirst.setThemeMode(AppThemeMode.LIGHT)
        val prefsReopened = ThemePreferences(context)
        assertEquals(AppThemeMode.LIGHT, prefsReopened.themeModeFlow.first())

        prefsReopened.setThemeMode(AppThemeMode.SYSTEM)
        val prefsThird = ThemePreferences(context)
        assertEquals(AppThemeMode.SYSTEM, prefsThird.themeModeFlow.first())

        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStoredValue(null))
        assertEquals(AppThemeMode.DARK, AppThemeMode.fromStoredValue("UNKNOWN_MODE"))
        assertEquals(AppThemeMode.LIGHT, AppThemeMode.fromStoredValue("light"))
    }

    @Test
    fun test2_dualPalettePreservesDarkModeAndEnsuresLightContrast() {
        // Dark Mode hex preservation check
        assertEquals(Color(0xFF0D0F14), DarkSalzaColors.obsidianBackground)
        assertEquals(Color(0xFF141820), DarkSalzaColors.surfaceDark)
        assertEquals(Color(0xFF1C222D), DarkSalzaColors.surfaceElevated)
        assertEquals(Color(0xFF222836), DarkSalzaColors.surfaceCard)
        assertEquals(Color(0xFFD4AF37), DarkSalzaColors.goldPrimary)
        assertEquals(Color(0xFFF3E5AB), DarkSalzaColors.goldLight)
        assertEquals(Color(0xFFF8FAFC), DarkSalzaColors.textPrimary)

        // Theme resolution checks
        assertTrue(resolveIsDarkTheme(AppThemeMode.DARK, systemInDarkTheme = false))
        assertFalse(resolveIsDarkTheme(AppThemeMode.LIGHT, systemInDarkTheme = true))
        assertTrue(resolveIsDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = true))
        assertFalse(resolveIsDarkTheme(AppThemeMode.SYSTEM, systemInDarkTheme = false))

        // Light Mode WCAG contrast assertions
        assertTrue(LightSalzaColors.obsidianBackground.luminance() > 0.85f)
        assertTrue(LightSalzaColors.surfaceCard.luminance() > 0.95f)
        assertTrue(contrastRatio(LightSalzaColors.textPrimary, LightSalzaColors.surfaceCard) >= 12.0)
        assertTrue(contrastRatio(LightSalzaColors.textSecondary, LightSalzaColors.surfaceCard) >= 5.0)
        assertTrue(contrastRatio(LightSalzaColors.textMuted, LightSalzaColors.surfaceElevated) >= 4.0)
        assertTrue(contrastRatio(LightSalzaColors.onGoldAccent, LightSalzaColors.goldPrimary) >= 4.5)
        assertTrue(contrastRatio(LightSalzaColors.goldPrimary, LightSalzaColors.surfaceCard) >= 4.5)
        assertTrue(contrastRatio(LightSalzaColors.profitGreen, LightSalzaColors.surfaceCard) >= 4.5)
        assertTrue(contrastRatio(LightSalzaColors.lossRed, LightSalzaColors.surfaceCard) >= 4.5)
        assertTrue(contrastRatio(LightSalzaColors.skyBlue, LightSalzaColors.surfaceCard) >= 4.5)
        assertTrue(contrastRatio(LightSalzaColors.amberPending, LightSalzaColors.surfaceCard) >= 4.5)
    }

    @Test
    fun test3_settingsTabAllowsSwitchingBetweenDarkLightAndSystemThemes() {
        var activeThemeMode by mutableStateOf(AppThemeMode.DARK)
        var capturedColors: SalzaColors? = null
        val aiEngine = AiAssistantEngine(repository)

        composeRule.setContent {
            SalzaTheme(themeMode = activeThemeMode) {
                capturedColors = LocalSalzaColors.current
                ReportsAndAiScreen(
                    summary = DashboardSummary(),
                    aiEngine = aiEngine,
                    onLoadProfitAndLoss = { repository.getProfitAndLoss() },
                    onLoadBalanceSheet = { repository.getBalanceSheet() },
                    onLoadTrialBalance = { repository.getTrialBalance() },
                    currentRole = UserRole.OWNER,
                    currentThemeMode = activeThemeMode,
                    onThemeModeSelected = { activeThemeMode = it },
                    selectedTab = 3,
                    onTabSelected = {}
                )
            }
        }

        composeRule.waitForIdle()
        assertEquals(DarkSalzaColors, capturedColors)
        composeRule.onNodeWithTag("settings_theme_card").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_option_DARK").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_option_LIGHT").assertIsDisplayed()
        composeRule.onNodeWithTag("theme_option_SYSTEM").assertIsDisplayed()

        // Switch to Light Mode
        composeRule.onNodeWithTag("theme_option_LIGHT").performClick()
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.LIGHT, activeThemeMode)
        assertEquals(LightSalzaColors, capturedColors)

        // Switch to System Default (Robolectric non-night resolves to Light)
        composeRule.onNodeWithTag("theme_option_SYSTEM").performClick()
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.SYSTEM, activeThemeMode)

        // Switch back to Dark Mode
        composeRule.onNodeWithTag("theme_option_DARK").performClick()
        composeRule.waitForIdle()
        assertEquals(AppThemeMode.DARK, activeThemeMode)
        assertEquals(DarkSalzaColors, capturedColors)
    }

    @Test
    fun test4_allScreensAndDialogsRenderCleanlyInBothDarkAndLightModes() {
        val sampleCustomer = AccountEntity(
            id = "acc_cust_test",
            code = "1101",
            name = "Royal Marble Traders",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.RECEIVABLE.name,
            partyType = "CUSTOMER",
            openingBalance = 0.0
        )
        val cashAcc = AccountEntity(
            id = "acc_cash_muhammad",
            code = "1001",
            name = "Muhammad Cash",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.CASH.name,
            partyType = "CASH_HOLDER",
            isSystem = true
        )
        val bankAcc = AccountEntity(
            id = "acc_bank_hbl",
            code = "1010",
            name = "HBL Business",
            category = AccountCategory.ASSET.name,
            subCategory = AccountSubCategory.BANK.name,
            partyType = "CASH_HOLDER"
        )
        val sampleBlock = RawBlockEntity(
            blockNumber = "BLK-901",
            purchaseDate = 1762000000000L,
            purchaseDateString = "2026-11-02",
            supplierName = "Quarry Masters",
            stoneColor = "Ziarat White",
            vehicleNumber = "ABC-123",
            weightTons = 22.0,
            ratePerTon = 15000.0,
            purchaseCost = 330000.0,
            freightCost = 18000.0,
            totalLandedCost = 348000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "PENDING_RATE"
        )
        val sampleSlab = FinishedSlabEntity(
            slabId = "SLB-901-A",
            blockNumber = "BLK-900",
            stoneColor = "Black & Gold",
            dateProduced = 1762000000000L,
            totalSqft = 400.0,
            soldSqft = 100.0,
            availableSqft = 300.0,
            costPerSqft = 220.0,
            sellingRatePerSqft = 480.0,
            widthInches = 60.0,
            lengthInches = 96.0,
            quantityPieces = 10
        )
        val sampleSale = TransactionEntity(
            id = "TXN-SAL-901",
            date = 1762100000000L,
            dateString = "2026-11-05",
            type = TransactionType.SALE.name,
            partyName = "Royal Marble Traders",
            description = "Slab Sale SLB-901-A",
            amount = 48000.0,
            paidAmount = 20000.0,
            paymentMethod = "Partial",
            paymentStatus = "PARTIAL",
            cashAccountId = "acc_cash_muhammad",
            slabId = "SLB-901-A",
            squareFeet = 100.0,
            ratePerSqft = 480.0,
            stoneColor = "Black & Gold"
        )
        val sampleLedgerReport = LedgerReport(
            accountId = sampleCustomer.id,
            accountName = sampleCustomer.name,
            accountCategory = sampleCustomer.category,
            openingBalance = 0.0,
            items = listOf(
                LedgerStatementItem(
                    date = "2026-11-05",
                    reference = "TXN-SAL-901",
                    description = "Sale Invoice TXN-SAL-901",
                    debit = 48000.0,
                    credit = 0.0,
                    balance = 48000.0
                )
            ),
            totalDebit = 48000.0,
            totalCredit = 0.0,
            closingBalance = 48000.0
        )
        val aiEngine = AiAssistantEngine(repository)

        var activeMode by mutableStateOf(AppThemeMode.LIGHT)
        var screenStage by mutableStateOf("DASHBOARD")

        composeRule.setContent {
            SalzaTheme(themeMode = activeMode) {
                when (screenStage) {
                    "DASHBOARD" -> DashboardScreen(
                        summary = DashboardSummary(
                            totalSales = 48000.0,
                            totalPurchases = 330000.0,
                            totalExpenses = 18000.0,
                            netProfit = 12000.0,
                            cashInHand = 150000.0,
                            totalReceivables = 28000.0,
                            totalPayables = 0.0,
                            rawBlockStockValue = 348000.0
                        ),
                        monthlyTrends = listOf(
                            MonthlyTrendItem(
                                monthName = "Nov",
                                sales = 48000.0,
                                purchases = 330000.0,
                                expenses = 18000.0,
                                netProfit = 12000.0
                            )
                        ),
                        stoneBreakdowns = listOf(
                            StoneColorBreakdown(
                                color = "Black & Gold",
                                rawTons = 22.0,
                                rawValue = 348000.0,
                                slabSqft = 300.0,
                                slabValue = 66000.0
                            )
                        ),
                        recentTransactions = listOf(sampleSale),
                        accounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        onAddTransactionClick = {},
                        onNavigateToTransactions = {},
                        onNavigateToInventory = {},
                        onNavigateToAccounts = {},
                        onNavigateToAi = {},
                        onTransactionClick = {}
                    )
                    "TRANSACTIONS" -> TransactionsScreen(
                        transactions = listOf(sampleSale),
                        journalLines = emptyList(),
                        accounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        onAddTransactionClick = {},
                        onReverseTransaction = { _, _, _ -> },
                        onModifyTransaction = {}
                    )
                    "INVENTORY" -> InventoryScreen(
                        rawBlocks = listOf(sampleBlock),
                        finishedSlabs = listOf(sampleSlab),
                        cuttingRecords = emptyList(),
                        stoneColors = emptyList(),
                        accounts = listOf(cashAcc, bankAcc),
                        onAddBlockClick = {},
                        onSendBlockForCutting = { _, _, _, _, _, _, _, _, _, _, _, _ -> },
                        onCompleteCutting = { _, _, _, _, _, _, _ -> },
                        onBulkProduceSlabs = { _, _, _, _, _, _, _, _ -> },
                        onAdjustSlabInventory = { _, _, _ -> },
                        onSaveStoneColor = {},
                        onDeleteStoneColor = {}
                    )
                    "ACCOUNTS" -> AccountsScreen(
                        accounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        journalLines = emptyList(),
                        onLoadLedger = { sampleLedgerReport },
                        onSaveNewAccount = {}
                    )
                    "LEDGER_DIALOG" -> LedgerStatementDialog(
                        report = sampleLedgerReport,
                        onDismiss = {}
                    )
                    "INVOICE_DIALOG" -> InvoicePreviewDialog(
                        transaction = sampleSale,
                        followUpPayments = emptyList(),
                        allAccounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        onDismiss = {},
                        onRecordPayment = {}
                    )
                    "PAYMENT_DIALOG" -> RecordPaymentDialog(
                        invoice = sampleSale,
                        cumulativePaid = 20000.0,
                        allAccounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        onDismiss = {},
                        onSavePayment = { _, _, _, _ -> }
                    )
                    "ENTRY_DIALOG" -> TransactionEntryDialog(
                        allAccounts = listOf(cashAcc, bankAcc, sampleCustomer),
                        rawBlocks = listOf(sampleBlock),
                        finishedSlabs = listOf(sampleSlab),
                        masterStoneColors = emptyList(),
                        onDismiss = {},
                        onSaveTransaction = { _, _ -> }
                    )
                    "REPORTS" -> ReportsAndAiScreen(
                        summary = DashboardSummary(),
                        aiEngine = aiEngine,
                        onLoadProfitAndLoss = { repository.getProfitAndLoss() },
                        onLoadBalanceSheet = { repository.getBalanceSheet() },
                        onLoadTrialBalance = { repository.getTrialBalance() },
                        currentThemeMode = activeMode,
                        onThemeModeSelected = { activeMode = it },
                        selectedTab = 3,
                        onTabSelected = {}
                    )
                }
            }
        }

        listOf(AppThemeMode.LIGHT, AppThemeMode.DARK).forEach { mode ->
            activeMode = mode

            screenStage = "DASHBOARD"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("dashboard_screen").assertIsDisplayed()
            composeRule.onNodeWithText("SalZa Stone").assertIsDisplayed()

            screenStage = "TRANSACTIONS"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("transactions_screen").assertIsDisplayed()

            screenStage = "INVENTORY"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("inventory_screen").assertIsDisplayed()

            screenStage = "ACCOUNTS"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("accounts_screen").assertIsDisplayed()

            screenStage = "LEDGER_DIALOG"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("ledger_statement_dialog").assertIsDisplayed()

            screenStage = "INVOICE_DIALOG"
            composeRule.waitForIdle()
            composeRule.onNodeWithText("Official Sales Invoice").assertIsDisplayed()

            screenStage = "PAYMENT_DIALOG"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_invoice_payment_button").performScrollTo().assertIsDisplayed()

            screenStage = "ENTRY_DIALOG"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("save_transaction_button").performScrollTo().assertIsDisplayed()

            screenStage = "REPORTS"
            composeRule.waitForIdle()
            composeRule.onNodeWithTag("reports_and_ai_screen").assertIsDisplayed()
            composeRule.onNodeWithTag("settings_theme_card").assertIsDisplayed()
        }
    }
}
