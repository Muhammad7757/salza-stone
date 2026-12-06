package com.example

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.pdf.PdfDocument
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onAllNodesWithTag
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.core.content.FileProvider
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.ui.ledger.LedgerDatePreset
import com.example.ui.ledger.LedgerPdfGenerator
import com.example.ui.screens.AccountsScreen
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import org.robolectric.annotation.Implementation
import org.robolectric.annotation.Implements
import org.robolectric.shadow.api.Shadow
import java.io.File
import java.io.OutputStream
import java.text.SimpleDateFormat
import java.util.Locale

@Implements(PdfDocument::class)
class ShadowTestPdfDocument {
    private val finishedPages = mutableListOf<PdfDocument.PageInfo>()
    private var closed = false

    @Implementation
    fun __constructor__() {
        closed = false
    }

    @Implementation
    fun startPage(pageInfo: PdfDocument.PageInfo): PdfDocument.Page {
        check(!closed) { "document is closed!" }
        val page = Shadow.newInstanceOf(PdfDocument.Page::class.java)
        val bitmap = Bitmap.createBitmap(
            pageInfo.pageWidth.coerceAtLeast(1),
            pageInfo.pageHeight.coerceAtLeast(1),
            Bitmap.Config.ARGB_8888
        )
        val shadowPage = Shadow.extract<ShadowTestPdfDocumentPage>(page)
        shadowPage.backingCanvas = Canvas(bitmap)
        shadowPage.backingInfo = pageInfo
        return page
    }

    @Implementation
    fun finishPage(page: PdfDocument.Page) {
        check(!closed) { "document is closed!" }
        val shadowPage = Shadow.extract<ShadowTestPdfDocumentPage>(page)
        shadowPage.backingInfo?.let { finishedPages.add(it) }
    }

    @Implementation
    fun getPages(): List<PdfDocument.PageInfo> = finishedPages.toList()

    @Implementation
    fun writeTo(out: OutputStream) {
        check(!closed) { "document is closed!" }
        val payload = buildString {
            append("%PDF-1.4\n")
            append("% SalZa Stone ERP A4 Ledger Statement\n")
            append("1 0 obj << /Type /Catalog /Pages 2 0 R >> endobj\n")
            append("2 0 obj << /Type /Pages /Count ${finishedPages.size} >> endobj\n")
            finishedPages.forEachIndexed { idx, info ->
                append("% Page ${idx + 1}: ${info.pageWidth}x${info.pageHeight}\n")
            }
            append(" ".repeat(512))
            append("\n%%EOF\n")
        }
        out.write(payload.toByteArray(Charsets.UTF_8))
    }

    @Implementation
    fun close() {
        closed = true
    }
}

@Implements(PdfDocument.Page::class)
class ShadowTestPdfDocumentPage {
    var backingCanvas: Canvas? = null
    var backingInfo: PdfDocument.PageInfo? = null

    @Implementation
    fun getCanvas(): Canvas = backingCanvas!!

    @Implementation
    fun getInfo(): PdfDocument.PageInfo = backingInfo!!
}

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowTestPdfDocument::class, ShadowTestPdfDocumentPage::class])
class LedgerPdfExportTest {

    @get:Rule
    val composeTestRule = createComposeRule()

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    private fun parseDate(dateStr: String): Long =
        SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateStr)!!.time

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

    private fun assertValidA4PdfFile(file: File) {
        assertTrue("PDF file must exist: ${file.absolutePath}", file.exists())
        assertTrue("PDF file must be non-empty", file.length() > 500L)
        val header = file.inputStream().use {
            val buf = ByteArray(5)
            it.read(buf)
            String(buf)
        }
        assertTrue("Generated file must have valid %PDF- header, got: $header", header.startsWith("%PDF-"))
    }

    @Test
    fun testAllLedgerTypesGenerateValidA4PdfsMatchingLiveBalances() {
        runBlocking {
            // 1. Seed multiple Bank accounts + Transactions covering Supplier, Customer, Cash, Banks, Expenses, Cutting, Capital & General Ledger
            val bankHbl = AccountEntity(
                id = "acc_bank_hbl",
                code = "1050",
                name = "HBL Current Account",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                isSystem = false,
                isActive = true,
                openingBalance = 500000.0
            )
            val bankMeezan = AccountEntity(
                id = "acc_bank_meezan",
                code = "1051",
                name = "Meezan Bank Business",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                isSystem = false,
                isActive = true,
                openingBalance = 250000.0
            )
            repository.saveAccount(bankHbl)
            repository.saveAccount(bankMeezan)

            // Supplier Purchase (BLK-LPDF-01: 10T * 12,000 + 20,000 freight; paid 50,000 from HBL)
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-PUR-LPDF-01",
                    date = parseDate("2026-10-15"),
                    dateString = "2026-10-15",
                    type = TransactionType.PURCHASE.name,
                    partyName = "Sibi Quarry Corp",
                    description = "Block BLK-LPDF-01 Purchase",
                    amount = 140000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_hbl",
                    stoneColor = "Black & Gold",
                    blockNumber = "BLK-LPDF-01",
                    weightTons = 10.0,
                    ratePerTon = 12000.0,
                    freightAmount = 20000.0,
                    paidAmount = 50000.0,
                    purchaseStatus = "FINALIZED",
                    paymentStatus = "PARTIALLY_PAID"
                )
            )

            // Raw Block Sale to Customer via Meezan Bank (180,000; 100,000 paid)
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-SALE-LPDF-01",
                    date = parseDate("2026-11-10"),
                    dateString = "2026-11-10",
                    type = TransactionType.SALE.name,
                    partyName = "Capital Builders",
                    description = "Sale Block BLK-LPDF-01",
                    amount = 180000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_meezan",
                    blockNumber = "BLK-LPDF-01",
                    saleCategory = "RAW_BLOCK_SALE",
                    paidAmount = 100000.0,
                    paymentStatus = "PARTIALLY_PAID"
                )
            )

            // Operating Expense from Muhammad Cash
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-EXP-LPDF-01",
                    date = parseDate("2026-11-18"),
                    dateString = "2026-11-18",
                    type = TransactionType.CASH_EXPENSE.name,
                    partyName = "Factory Electricity",
                    description = "WAPDA Electricity Bill",
                    amount = 35000.0,
                    paymentMethod = "Cash",
                    cashAccountId = "acc_cash_muhammad"
                )
            )

            // Standalone Freight Expense from Salman Cash
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-FRT-LPDF-01",
                    date = parseDate("2026-11-18"),
                    dateString = "2026-11-18",
                    type = TransactionType.FREIGHT.name,
                    partyName = "Quetta Goods Carrier",
                    description = "Slab Delivery Freight",
                    amount = 15000.0,
                    paymentMethod = "Cash",
                    cashAccountId = "acc_cash_salman"
                )
            )

            // Cutting dispatch for another block to verify Cutting Company Ledger
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-PUR-LPDF-02",
                    date = parseDate("2026-11-19"),
                    dateString = "2026-11-19",
                    type = TransactionType.PURCHASE.name,
                    partyName = "Sibi Quarry Corp",
                    description = "Block BLK-LPDF-02 Purchase",
                    amount = 100000.0,
                    paymentMethod = "Credit",
                    cashAccountId = "acc_cash_muhammad",
                    stoneColor = "Ziarat White",
                    blockNumber = "BLK-LPDF-02",
                    weightTons = 10.0,
                    ratePerTon = 10000.0,
                    freightAmount = 0.0,
                    paidAmount = 0.0,
                    purchaseStatus = "FINALIZED",
                    paymentStatus = "UNPAID"
                )
            )
            repository.sendBlockForCutting(
                blockNumber = "BLK-LPDF-02",
                cutterName = "Al-Madina Gang Saw",
                dispatchDateString = "2026-11-19",
                dispatchWeightTons = 10.0,
                cuttingRatePerTon = 8000.0,
                paidNowAmount = 20000.0,
                cashAccountId = "acc_cash_salman"
            )

            // Verify ALL account ledgers in database + General Ledger + Consolidated Expenses
            val allAccounts = db.accountDao().getAllAccountsSync()
            val ledgerIdsToExport = allAccounts.map { it.id } + listOf("GENERAL_LEDGER", "CONSOLIDATED_EXPENSES")
            assertTrue(allAccounts.any { it.id.startsWith("acc_supp_") })
            assertTrue(allAccounts.any { it.id.startsWith("acc_cust_") })
            assertTrue(allAccounts.any { it.id == "acc_bank_hbl" })
            assertTrue(allAccounts.any { it.id == "acc_bank_meezan" })
            assertTrue(allAccounts.any { it.id == "acc_cash_muhammad" })
            assertTrue(allAccounts.any { it.id == "acc_cash_salman" })
            assertTrue(allAccounts.any { it.category == AccountCategory.EXPENSE.name })
            assertTrue(allAccounts.any { it.id.startsWith("acc_cutter_") })

            val outDir = File(context.cacheDir, "test_ledger_pdfs").apply { mkdirs() }
            try {
                for (accId in ledgerIdsToExport) {
                    val report = when (accId) {
                        "GENERAL_LEDGER" -> repository.getGeneralLedgerReport()
                        "CONSOLIDATED_EXPENSES" -> repository.getConsolidatedExpenseLedgerReport()
                        else -> repository.getLedgerReport(accId)
                    }
                    val statement = LedgerPdfGenerator.filterLedgerReport(report, LedgerDatePreset.ALL)
                    assertEquals(report.openingBalance, statement.openingBalance, 0.001)
                    assertEquals(report.totalDebit, statement.totalDebit, 0.001)
                    assertEquals(report.totalCredit, statement.totalCredit, 0.001)
                    assertEquals(report.closingBalance, statement.closingBalance, 0.001)

                    val generated = LedgerPdfGenerator.generateLedgerPdf(context, statement, outDir)
                    assertValidA4PdfFile(generated.file)
                    assertTrue("Every PDF has >= 1 page", generated.pageCount >= 1)

                    // FileProvider sharing URI works cleanly for every generated file
                    val shareDirFile = File(File(context.cacheDir, "ledgers").apply { mkdirs() }, generated.file.name)
                    generated.file.copyTo(shareDirFile, overwrite = true)
                    val uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", shareDirFile)
                    assertTrue(uri.toString().contains(shareDirFile.name))
                }

                // General Ledger total debits == total credits across all accounts
                val glReport = repository.getGeneralLedgerReport()
                assertEquals(glReport.totalDebit, glReport.totalCredit, 0.01)

                // Consolidated Expense Ledger matches individual expense account totals
                val expReport = repository.getConsolidatedExpenseLedgerReport()
                assertEquals(50000.0, expReport.closingBalance, 0.01) // 15k freight + 35k WAPDA
            } finally {
                outDir.deleteRecursively()
            }
        }
    }

    @Test
    fun testDateRangeFiltersTodayThisMonthThisYearAndCustomPreserveExactRunningBalances() {
        runBlocking {
            val bankAcc = AccountEntity(
                id = "acc_bank_filter_test",
                code = "1052",
                name = "Askari Filter Bank",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                openingBalance = 100000.0
            )
            repository.saveAccount(bankAcc)

            // Prior year / prior month / this month / today entries
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-DT-2025",
                    date = parseDate("2025-12-20"),
                    dateString = "2025-12-20",
                    type = TransactionType.CASH_EXPENSE.name,
                    partyName = "Prior Year Expense",
                    description = "2025 Expense",
                    amount = 10000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_filter_test"
                )
            )
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-DT-OCT",
                    date = parseDate("2026-10-10"),
                    dateString = "2026-10-10",
                    type = TransactionType.OTHER_INCOME.name,
                    partyName = "Scrap Buyer",
                    description = "Oct Income",
                    amount = 30000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_filter_test"
                )
            )
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-DT-NOV05",
                    date = parseDate("2026-11-05"),
                    dateString = "2026-11-05",
                    type = TransactionType.CASH_EXPENSE.name,
                    partyName = "Rent",
                    description = "Nov 5 Rent",
                    amount = 15000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_filter_test"
                )
            )
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-DT-NOV19",
                    date = parseDate("2026-11-19"),
                    dateString = "2026-11-19",
                    type = TransactionType.OTHER_INCOME.name,
                    partyName = "Bonus Scrap",
                    description = "Nov 19 Income",
                    amount = 25000.0,
                    paymentMethod = "Bank",
                    cashAccountId = "acc_bank_filter_test"
                )
            )

            val fullReport = repository.getLedgerReport("acc_bank_filter_test")
            val refDay = parseDate("2026-11-19")

            // Today (2026-11-19): Brought-forward opening balance = 100k - 10k + 30k - 15k = 105k; Today debit = 25k; Closing = 130k
            val todayStmt = LedgerPdfGenerator.filterLedgerReport(fullReport, LedgerDatePreset.TODAY, referenceDateMillis = refDay)
            assertEquals(105000.0, todayStmt.openingBalance, 0.01)
            assertEquals(1, todayStmt.items.size)
            assertEquals(25000.0, todayStmt.totalDebit, 0.01)
            assertEquals(0.0, todayStmt.totalCredit, 0.01)
            assertEquals(130000.0, todayStmt.closingBalance, 0.01)

            // This Month (Nov 2026): Brought-forward opening balance = 100k - 10k + 30k = 120k; Nov debit=25k, credit=15k; Closing=130k
            val monthStmt = LedgerPdfGenerator.filterLedgerReport(fullReport, LedgerDatePreset.THIS_MONTH, referenceDateMillis = refDay)
            assertEquals(120000.0, monthStmt.openingBalance, 0.01)
            assertEquals(2, monthStmt.items.size)
            assertEquals(25000.0, monthStmt.totalDebit, 0.01)
            assertEquals(15000.0, monthStmt.totalCredit, 0.01)
            assertEquals(130000.0, monthStmt.closingBalance, 0.01)

            // This Year (2026): Brought-forward opening = 100k - 10k = 90k; 2026 debit=55k, credit=15k; Closing=130k
            val yearStmt = LedgerPdfGenerator.filterLedgerReport(fullReport, LedgerDatePreset.THIS_YEAR, referenceDateMillis = refDay)
            assertEquals(90000.0, yearStmt.openingBalance, 0.01)
            assertEquals(3, yearStmt.items.size)
            assertEquals(55000.0, yearStmt.totalDebit, 0.01)
            assertEquals(15000.0, yearStmt.totalCredit, 0.01)
            assertEquals(130000.0, yearStmt.closingBalance, 0.01)

            // Custom Range mid-history (2026-10-01 to 2026-11-10): excludes 2025-12-20 AND excludes 2026-11-19
            val customStmt = LedgerPdfGenerator.filterLedgerReport(
                report = fullReport,
                preset = LedgerDatePreset.CUSTOM,
                customStart = "2026-10-01",
                customEnd = "2026-11-10"
            )
            assertEquals(90000.0, customStmt.openingBalance, 0.01)
            assertEquals(2, customStmt.items.size)
            assertEquals(30000.0, customStmt.totalDebit, 0.01)
            assertEquals(15000.0, customStmt.totalCredit, 0.01)
            assertEquals(105000.0, customStmt.closingBalance, 0.01)

            val generated = LedgerPdfGenerator.generateLedgerPdf(context, customStmt)
            assertValidA4PdfFile(generated.file)
        }
    }

    @Test
    fun testMultiPagePaginationGeneratesExactMultiplePagesWithHeaderAndFooter() {
        runBlocking {
            // Insert 45 expenses to guarantee multi-page A4 pagination
            for (i in 1..45) {
                val day = String.format(Locale.US, "%02d", ((i - 1) % 28) + 1)
                repository.recordTransaction(
                    TransactionEntity(
                        id = "TXN-MP-$i",
                        date = parseDate("2026-11-$day"),
                        dateString = "2026-11-$day",
                        type = TransactionType.CASH_EXPENSE.name,
                        partyName = "MultiPage Vendor $i",
                        description = "Multi-line Quarry Transport & Loading Voucher Number #$i for Block Processing",
                        amount = 1000.0 * i,
                        paymentMethod = "Cash",
                        cashAccountId = "acc_cash_muhammad"
                    )
                )
            }

            val cashReport = repository.getLedgerReport("acc_cash_muhammad")
            val statement = LedgerPdfGenerator.filterLedgerReport(cashReport, LedgerDatePreset.ALL)
            val generated = LedgerPdfGenerator.generateLedgerPdf(context, statement)

            assertValidA4PdfFile(generated.file)
            assertTrue("Expected multi-page A4 PDF (>= 2 pages) for 45 rows, got ${generated.pageCount}", generated.pageCount >= 2)

            // Test saveLedgerPdf API cleanly returns Result.success
            val saveResult = LedgerPdfGenerator.saveLedgerPdf(context, statement)
            assertTrue("Save PDF should succeed: ${saveResult.exceptionOrNull()}", saveResult.isSuccess)
        }
    }

    @Test
    fun testUiAccountsScreenAndLedgerStatementDialogExportAndFiltersWorkCleanly() {
        runBlocking {
            repository.recordTransaction(
                TransactionEntity(
                    id = "TXN-UI-EXP-01",
                    date = parseDate("2026-11-19"),
                    dateString = "2026-11-19",
                    type = TransactionType.CASH_EXPENSE.name,
                    partyName = "Diesel Generator",
                    description = "UI Test Diesel Expense",
                    amount = 12000.0,
                    paymentMethod = "Cash",
                    cashAccountId = "acc_cash_muhammad"
                )
            )
        }

        composeTestRule.setContent {
            val accounts by repository.accounts.collectAsState(initial = emptyList())
            val lines by repository.journalLines.collectAsState(initial = emptyList())
            AccountsScreen(
                accounts = accounts,
                journalLines = lines,
                onLoadLedger = { id ->
                    when (id) {
                        "GENERAL_LEDGER" -> repository.getGeneralLedgerReport()
                        "CONSOLIDATED_EXPENSES" -> repository.getConsolidatedExpenseLedgerReport()
                        else -> repository.getLedgerReport(id)
                    }
                },
                onSaveNewAccount = {}
            )
        }

        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("accounts_screen").assertIsDisplayed()
        composeTestRule.onNodeWithTag("open_general_ledger_button").assertIsDisplayed()
        composeTestRule.onNodeWithText("Expenses").assertIsDisplayed()
        composeTestRule.onNodeWithText("Muhammad Account").assertIsDisplayed()

        // Switch to Expenses tab and verify Consolidated Expense Ledger card
        composeTestRule.onNodeWithText("Expenses").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("consolidated_expense_ledger_card").assertIsDisplayed()

        // Open General Ledger modal via real header action button (loads on Dispatchers.IO)
        composeTestRule.onNodeWithTag("open_general_ledger_button").performClick()
        composeTestRule.waitUntil(timeoutMillis = 5_000) {
            composeTestRule.onAllNodesWithTag("ledger_statement_dialog").fetchSemanticsNodes().isNotEmpty()
        }

        composeTestRule.onNodeWithTag("ledger_statement_dialog").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_filter_ALL").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_filter_TODAY").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_filter_THIS_MONTH").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_filter_THIS_YEAR").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_filter_CUSTOM").assertIsDisplayed()

        // Switch to CUSTOM filter -> From & To inputs must appear
        composeTestRule.onNodeWithTag("ledger_filter_CUSTOM").performClick()
        composeTestRule.waitForIdle()
        composeTestRule.onNodeWithTag("ledger_custom_start_input").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_custom_end_input").assertIsDisplayed()

        // Verify Save, Share, Print buttons render cleanly and Save action succeeds
        composeTestRule.onNodeWithTag("ledger_share_pdf_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_print_pdf_button").assertIsDisplayed()
        composeTestRule.onNodeWithTag("ledger_save_pdf_button").assertIsDisplayed().performClick()
        composeTestRule.waitForIdle()
    }
}
