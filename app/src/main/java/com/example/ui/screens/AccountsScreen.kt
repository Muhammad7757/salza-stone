package com.example.ui.screens

import android.app.DatePickerDialog
import android.widget.Toast
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.ContentCut
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.Group
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Receipt
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExposedDropdownMenuBox
import androidx.compose.material3.ExposedDropdownMenuDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.FilterChipDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Surface
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults.SecondaryIndicator
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.JournalLineEntity
import com.example.data.model.LedgerReport
import com.example.ui.components.CurrencyText
import com.example.ui.ledger.LedgerDatePreset
import com.example.ui.ledger.LedgerPdfGenerator
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import kotlinx.coroutines.launch
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun AccountsScreen(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onLoadLedger: suspend (String) -> LedgerReport,
    onSaveNewAccount: (AccountEntity) -> Unit,
    onLoadCutterSummaries: suspend () -> List<com.example.data.model.CuttingCompanySummary> = { emptyList() }
) {
    val coroutineScope = rememberCoroutineScope()
    var selectedTab by remember { mutableIntStateOf(0) }
    var selectedLedgerReport by remember { mutableStateOf<LedgerReport?>(null) }
    var showCreateAccountDialog by remember { mutableStateOf(false) }
    var cutterSummaries by remember { mutableStateOf<List<com.example.data.model.CuttingCompanySummary>>(emptyList()) }

    LaunchedEffect(selectedTab) {
        if (selectedTab == 4) {
            cutterSummaries = onLoadCutterSummaries()
        }
    }

    val tabs = listOf("Cash & Bank", "Customers", "Suppliers", "Expenses", "Cutting Companies", "Chart of Accounts")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .padding(horizontal = 16.dp)
            .testTag("accounts_screen")
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Financial Accounts & Ledgers",
                    color = TextPrimary,
                    fontSize = 20.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
                Text(
                    text = "Ledgers, Date Statements & A4 PDF Export",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            Spacer(modifier = Modifier.width(8.dp))

            OutlinedButton(
                onClick = {
                    coroutineScope.launch {
                        selectedLedgerReport = onLoadLedger("GENERAL_LEDGER")
                    }
                },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier
                    .height(44.dp)
                    .testTag("open_general_ledger_button")
            ) {
                Icon(Icons.Default.Print, contentDescription = "General Ledger PDF", tint = GoldPrimary, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("General", color = GoldPrimary, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
            }

            Spacer(modifier = Modifier.width(6.dp))

            Button(
                onClick = { showCreateAccountDialog = true },
                shape = RoundedCornerShape(10.dp),
                colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                modifier = Modifier.height(44.dp)
            ) {
                Icon(Icons.Default.Add, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                Spacer(modifier = Modifier.width(4.dp))
                Text("New", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        ScrollableTabRow(
            selectedTabIndex = selectedTab,
            edgePadding = 0.dp,
            containerColor = SurfaceDark,
            contentColor = GoldPrimary,
            indicator = { tabPositions ->
                SecondaryIndicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[selectedTab]),
                    color = GoldPrimary,
                    height = 3.dp
                )
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = selectedTab == index,
                    onClick = { selectedTab = index },
                    text = {
                        Text(
                            text = title,
                            color = if (selectedTab == index) GoldPrimary else TextSecondary,
                            fontWeight = if (selectedTab == index) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            softWrap = false
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (selectedTab) {
            0 -> CashAccountsTab(accounts, journalLines, onSelectAccount = { _ -> }, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
            1 -> CustomersTab(accounts, journalLines, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
            2 -> SuppliersTab(accounts, journalLines, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
            3 -> ExpensesLedgerTab(accounts, journalLines, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
            4 -> CuttingCompaniesTab(cutterSummaries, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
            5 -> ChartOfAccountsTab(accounts, journalLines, onShowLedgerModal = { report -> selectedLedgerReport = report }, onLoadLedger = onLoadLedger)
        }
    }

    // Ledger Modal Statement Viewer
    selectedLedgerReport?.let { report ->
        LedgerStatementDialog(report = report, onDismiss = { selectedLedgerReport = null })
    }

    // Create Account Dialog
    if (showCreateAccountDialog) {
        CreateAccountDialog(
            onDismiss = { showCreateAccountDialog = false },
            onSave = { acc ->
                onSaveNewAccount(acc)
                showCreateAccountDialog = false
            }
        )
    }
}

@Composable
fun CashAccountsTab(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onSelectAccount: (String) -> Unit,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    val cashAccounts = accounts.filter {
        it.isActive &&
            it.category == AccountCategory.ASSET.name && (
            it.subCategory == AccountSubCategory.CASH.name ||
                it.subCategory == AccountSubCategory.BANK.name ||
                it.partyType == "CASH_HOLDER"
            )
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        items(cashAccounts, key = { it.id }) { acc ->
            val lines = journalLines.filter { it.accountId == acc.id }
            val totalIn = lines.sumOf { it.debit }
            val totalOut = lines.sumOf { it.credit }
            val balance = acc.openingBalance + totalIn - totalOut
            val isBank = acc.subCategory == AccountSubCategory.BANK.name || acc.id.contains("bank", ignoreCase = true)

            var loading by remember { mutableStateOf(false) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        loading = true
                    },
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(40.dp)
                                    .clip(RoundedCornerShape(12.dp))
                                    .background(GoldPrimary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(
                                    imageVector = if (isBank) Icons.Default.AccountBalance else Icons.Default.Payments,
                                    contentDescription = null,
                                    tint = GoldPrimary,
                                    modifier = Modifier.size(22.dp)
                                )
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = acc.name,
                                    color = TextPrimary,
                                    fontSize = 16.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Code: ${acc.code}  •  ${if (isBank) "Bank Account" else "Cash in Hand"}",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))
                        CurrencyText(amount = balance, color = GoldPrimary, fontSize = 18, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(14.dp))
                    HorizontalDivider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ArrowDownward, contentDescription = null, tint = ProfitGreen, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Total Cash In", color = TextSecondary, fontSize = 11.sp)
                            }
                            CurrencyText(amount = totalIn, color = ProfitGreen, fontSize = 13)
                        }

                        Column(horizontalAlignment = Alignment.End) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.ArrowUpward, contentDescription = null, tint = LossRed, modifier = Modifier.size(14.dp))
                                Spacer(modifier = Modifier.width(4.dp))
                                Text("Total Cash Out", color = TextSecondary, fontSize = 11.sp)
                            }
                            CurrencyText(amount = totalOut, color = LossRed, fontSize = 13)
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tap to view statement, filter dates & export PDF →",
                            color = GoldLight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(16.dp))
                    }
                }
            }

            if (loading) {
                LaunchedEffect(acc.id) {
                    val report = onLoadLedger(acc.id)
                    onShowLedgerModal(report)
                    loading = false
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun CustomersTab(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    val customerAccounts = accounts.filter {
        it.subCategory == AccountSubCategory.RECEIVABLE.name || it.partyType == "CUSTOMER" || it.id.startsWith("acc_cust_")
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (customerAccounts.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No customer receivable accounts recorded yet.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            }
        }
        items(customerAccounts, key = { it.id }) { acc ->
            val lines = journalLines.filter { it.accountId == acc.id }
            val totalInvoiced = lines.sumOf { it.debit }
            val totalReceived = lines.sumOf { it.credit }
            val pendingReceivable = (totalInvoiced - totalReceived).coerceAtLeast(0.0)

            var loading by remember { mutableStateOf(false) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { loading = true },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = acc.name.replace("– Customer Receivable", "").trim(),
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        CurrencyText(amount = pendingReceivable, color = if (pendingReceivable > 0) SkyBlue else ProfitGreen, fontSize = 16)
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = "Code: ${acc.code}  •  Customer Receivable", color = TextMuted, fontSize = 11.sp)

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Total Invoiced: Rs. " + String.format(Locale.US, "%,.0f", totalInvoiced), color = TextSecondary, fontSize = 11.sp)
                        Text(text = "Total Received: Rs. " + String.format(Locale.US, "%,.0f", totalReceived), color = ProfitGreen, fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Tap to view Customer Ledger & PDF Export →", color = GoldLight, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (loading) {
                LaunchedEffect(acc.id) {
                    val report = onLoadLedger(acc.id)
                    onShowLedgerModal(report)
                    loading = false
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun SuppliersTab(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    val supplierAccounts = accounts.filter {
        (it.subCategory == AccountSubCategory.PAYABLE.name || it.partyType == "SUPPLIER" || it.id.startsWith("acc_supp_")) &&
            it.partyType != "CUTTING_COMPANY" &&
            !it.id.startsWith("acc_cutter_") &&
            it.id != "acc_freight_payable"
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (supplierAccounts.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = "No supplier payable accounts recorded yet.",
                        color = TextMuted,
                        fontSize = 13.sp
                    )
                }
            }
        }
        items(supplierAccounts, key = { it.id }) { acc ->
            val lines = journalLines.filter { it.accountId == acc.id }
            val totalPurchased = lines.sumOf { it.credit }
            val totalPaid = lines.sumOf { it.debit }
            val pendingPayable = (totalPurchased - totalPaid).coerceAtLeast(0.0)

            var loading by remember { mutableStateOf(false) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { loading = true },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = acc.name.replace("– Supplier Payable", "").trim(),
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(10.dp))
                        CurrencyText(amount = pendingPayable, color = AmberPending, fontSize = 16)
                    }

                    Spacer(modifier = Modifier.height(4.dp))
                    Text(text = "Code: ${acc.code}  •  Supplier Payable", color = TextMuted, fontSize = 11.sp)

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(text = "Purchases: Rs. " + String.format(Locale.US, "%,.0f", totalPurchased), color = TextSecondary, fontSize = 11.sp)
                        Text(text = "Paid: Rs. " + String.format(Locale.US, "%,.0f", totalPaid), color = ProfitGreen, fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(text = "Tap to view Supplier Ledger & PDF Export →", color = GoldLight, fontSize = 11.sp, modifier = Modifier.weight(1f))
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (loading) {
                LaunchedEffect(acc.id) {
                    val report = onLoadLedger(acc.id)
                    onShowLedgerModal(report)
                    loading = false
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun ExpensesLedgerTab(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    val coroutineScope = rememberCoroutineScope()
    val expenseAccounts = accounts.filter {
        it.category == AccountCategory.EXPENSE.name || it.id.startsWith("acc_exp_")
    }
    val totalAllExpenses = expenseAccounts.sumOf { acc ->
        val lines = journalLines.filter { it.accountId == acc.id }
        acc.openingBalance + lines.sumOf { it.debit - it.credit }
    }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        coroutineScope.launch {
                            onShowLedgerModal(onLoadLedger("CONSOLIDATED_EXPENSES"))
                        }
                    }
                    .testTag("consolidated_expense_ledger_card"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.55f)))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("All Operating & Freight Expenses", color = GoldPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("Consolidated Expense Ledger Statement", color = TextSecondary, fontSize = 11.sp)
                        }
                        CurrencyText(amount = totalAllExpenses, color = GoldPrimary, fontSize = 16, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tap to view complete Expense Ledger & export PDF →", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(16.dp))
                    }
                }
            }
        }

        if (expenseAccounts.isEmpty()) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth().padding(32.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text("No expense accounts found.", color = TextMuted, fontSize = 13.sp)
                }
            }
        }

        items(expenseAccounts, key = { it.id }) { acc ->
            val lines = journalLines.filter { it.accountId == acc.id }
            val netSpent = acc.openingBalance + lines.sumOf { it.debit - it.credit }
            var loading by remember { mutableStateOf(false) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { loading = true },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(acc.name, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                            Text("Code: ${acc.code}  •  Expense Account (${lines.size} entries)", color = TextMuted, fontSize = 11.sp)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        CurrencyText(amount = netSpent, color = AmberPending, fontSize = 15, fontWeight = FontWeight.Bold)
                    }
                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Tap to open Expense Ledger & export PDF →", color = GoldLight, fontSize = 11.sp)
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (loading) {
                LaunchedEffect(acc.id) {
                    val report = onLoadLedger(acc.id)
                    onShowLedgerModal(report)
                    loading = false
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun CuttingCompaniesTab(
    cutterSummaries: List<com.example.data.model.CuttingCompanySummary>,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.35f)))
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(
                        text = "Third-Party Cutting & Gangsaw Ledgers",
                        color = GoldPrimary,
                        fontSize = 13.sp,
                        fontWeight = FontWeight.Bold
                    )
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = "Standard Cutting Rate: PKR 10,000 / ton • Custom rates & extra costs (blade, labor, loading, transport) allocated per block",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                }
            }
        }

        if (cutterSummaries.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(40.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Column(horizontalAlignment = Alignment.CenterHorizontally) {
                        Icon(Icons.Default.ContentCut, contentDescription = null, tint = TextMuted, modifier = Modifier.size(42.dp))
                        Spacer(modifier = Modifier.height(8.dp))
                        Text("No cutting companies recorded yet.", color = TextMuted, fontSize = 13.sp)
                        Text("Dispatch a block for cutting from Inventory to start a cutter ledger.", color = TextSecondary, fontSize = 11.sp)
                    }
                }
            }
        }

        items(cutterSummaries, key = { it.cutterName }) { cutter ->
            var loading by remember { mutableStateOf(false) }

            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { loading = true },
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(
                    brush = androidx.compose.ui.graphics.SolidColor(
                        if (cutter.outstandingBalance > 0) AmberPending.copy(alpha = 0.6f) else BorderSubtle
                    )
                )
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Box(
                                modifier = Modifier
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(GoldPrimary.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.ContentCut, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = cutter.cutterName,
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Default Rate: Rs. " + String.format(Locale.US, "%,.0f", cutter.defaultRatePerTon) + " / ton",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(10.dp))

                        Column(horizontalAlignment = Alignment.End) {
                            Text("Payable Balance", color = TextSecondary, fontSize = 10.sp)
                            CurrencyText(
                                amount = cutter.outstandingBalance,
                                color = if (cutter.outstandingBalance > 0) AmberPending else ProfitGreen,
                                fontSize = 16,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    HorizontalDivider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Dispatched: ${cutter.totalBlocksDispatched} blocks (${String.format(Locale.US, "%.1f", cutter.totalTonsDispatched)} tons)",
                            color = TextSecondary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                            modifier = Modifier.weight(1f)
                        )
                        Text(
                            text = "Total Charges: Rs. " + String.format(Locale.US, "%,.0f", cutter.totalCuttingCharges),
                            color = TextPrimary,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.SemiBold,
                            maxLines = 1
                        )
                    }

                    Spacer(modifier = Modifier.height(4.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        Text(
                            text = "Total Paid: Rs. " + String.format(Locale.US, "%,.0f", cutter.totalPaid),
                            color = ProfitGreen,
                            fontSize = 11.sp,
                            maxLines = 1
                        )
                        if (cutter.activeBlocks.isNotEmpty()) {
                            Text(
                                text = "At Gang Saw: ${cutter.activeBlocks.joinToString(", ")}",
                                color = SkyBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "Tap to open Cutting Ledger & export PDF →",
                            color = GoldLight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium,
                            modifier = Modifier.weight(1f)
                        )
                        Icon(Icons.Default.Print, contentDescription = "Export PDF / Print", tint = SkyBlue, modifier = Modifier.size(15.dp))
                    }
                }
            }

            if (loading) {
                LaunchedEffect(cutter.accountId) {
                    val report = onLoadLedger(cutter.accountId)
                    onShowLedgerModal(report)
                    loading = false
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun ChartOfAccountsTab(
    accounts: List<AccountEntity>,
    journalLines: List<JournalLineEntity>,
    onShowLedgerModal: (LedgerReport) -> Unit,
    onLoadLedger: suspend (String) -> LedgerReport
) {
    val coroutineScope = rememberCoroutineScope()
    val categories = listOf(
        AccountCategory.ASSET.name,
        AccountCategory.LIABILITY.name,
        AccountCategory.EQUITY.name,
        AccountCategory.REVENUE.name,
        AccountCategory.COGS.name,
        AccountCategory.EXPENSE.name
    )

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        coroutineScope.launch {
                            onShowLedgerModal(onLoadLedger("GENERAL_LEDGER"))
                        }
                    }
                    .testTag("general_ledger_coa_card"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceElevated),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.6f)))
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth().padding(14.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text("General Ledger (All Accounts)", color = GoldPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        Text("Complete chronological double-entry journal & A4 PDF Export", color = TextSecondary, fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Icon(Icons.Default.Print, contentDescription = "Export General Ledger PDF", tint = GoldPrimary, modifier = Modifier.size(20.dp))
                }
            }
        }

        categories.forEach { category ->
            val catAccounts = accounts.filter { it.category == category }
            if (catAccounts.isNotEmpty()) {
                item {
                    Text(
                        text = category.replace("_", " "),
                        color = GoldPrimary,
                        fontSize = 14.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.padding(top = 8.dp)
                    )
                }

                items(catAccounts, key = { it.id }) { acc ->
                    var loading by remember { mutableStateOf(false) }

                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(SurfaceCard)
                            .clickable { loading = true }
                            .padding(12.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = acc.name, color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Medium)
                            Text(text = "Code: ${acc.code}  •  ${acc.subCategory.replace("_", " ")}", color = TextMuted, fontSize = 11.sp)
                        }

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.Print, contentDescription = "Print / Export PDF", tint = SkyBlue, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Icon(Icons.Default.Receipt, contentDescription = null, tint = TextMuted, modifier = Modifier.size(16.dp))
                        }
                    }

                    if (loading) {
                        LaunchedEffect(acc.id) {
                            val report = onLoadLedger(acc.id)
                            onShowLedgerModal(report)
                            loading = false
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun LedgerStatementDialog(
    report: LedgerReport,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val todayStr = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var selectedPreset by remember(report.accountId) { mutableStateOf(LedgerDatePreset.ALL) }
    var customStart by remember(report.accountId) { mutableStateOf(todayStr.take(7) + "-01") }
    var customEnd by remember(report.accountId) { mutableStateOf(todayStr) }

    val statement = remember(report, selectedPreset, customStart, customEnd) {
        LedgerPdfGenerator.filterLedgerReport(
            report = report,
            preset = selectedPreset,
            customStart = customStart,
            customEnd = customEnd
        )
    }

    fun pickDate(initial: String, onPicked: (String) -> Unit) {
        val cal = Calendar.getInstance()
        try {
            SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(initial)?.let { cal.time = it }
        } catch (_: Exception) { }
        DatePickerDialog(
            context,
            { _, year, month, day ->
                onPicked(String.format(Locale.US, "%04d-%02d-%02d", year, month + 1, day))
            },
            cal.get(Calendar.YEAR),
            cal.get(Calendar.MONTH),
            cal.get(Calendar.DAY_OF_MONTH)
        ).show()
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .heightIn(max = 680.dp)
                .clip(RoundedCornerShape(18.dp))
                .testTag("ledger_statement_dialog"),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = statement.accountName,
                            color = TextPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Account Ledger Statement • ${statement.dateRangeLabel}",
                            color = GoldPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Spacer(modifier = Modifier.width(8.dp))

                    IconButton(
                        onClick = onDismiss,
                        modifier = Modifier.size(48.dp)
                    ) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(6.dp))

                // Date Range Filter Chips
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                    modifier = Modifier.fillMaxWidth()
                ) {
                    items(LedgerDatePreset.values().toList()) { preset ->
                        val isSelected = selectedPreset == preset
                        FilterChip(
                            selected = isSelected,
                            onClick = { selectedPreset = preset },
                            label = {
                                Text(
                                    text = preset.label,
                                    fontSize = 11.sp,
                                    fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Normal
                                )
                            },
                            colors = FilterChipDefaults.filterChipColors(
                                selectedContainerColor = GoldPrimary,
                                selectedLabelColor = OnGoldAccent,
                                containerColor = SurfaceCard,
                                labelColor = TextSecondary
                            ),
                            modifier = Modifier.testTag("ledger_filter_${preset.name}")
                        )
                    }
                }

                if (selectedPreset == LedgerDatePreset.CUSTOM) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedTextField(
                            value = customStart,
                            onValueChange = { customStart = it },
                            label = { Text("From (yyyy-MM-dd)", fontSize = 11.sp) },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(onClick = { pickDate(customStart) { customStart = it } }) {
                                    Icon(Icons.Default.DateRange, contentDescription = "Pick start date", tint = GoldPrimary, modifier = Modifier.size(18.dp))
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ledger_custom_start_input")
                        )
                        OutlinedTextField(
                            value = customEnd,
                            onValueChange = { customEnd = it },
                            label = { Text("To (yyyy-MM-dd)", fontSize = 11.sp) },
                            singleLine = true,
                            trailingIcon = {
                                IconButton(onClick = { pickDate(customEnd) { customEnd = it } }) {
                                    Icon(Icons.Default.DateRange, contentDescription = "Pick end date", tint = GoldPrimary, modifier = Modifier.size(18.dp))
                                }
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = OutlinedTextFieldDefaults.colors(
                                focusedBorderColor = GoldPrimary,
                                unfocusedBorderColor = BorderSubtle,
                                focusedTextColor = TextPrimary,
                                unfocusedTextColor = TextPrimary
                            ),
                            modifier = Modifier
                                .weight(1f)
                                .testTag("ledger_custom_end_input")
                        )
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))

                // Summary Strip matching PDF totals verbatim
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(10.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                ) {
                    Column(modifier = Modifier.padding(10.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Opening Balance:", color = TextSecondary, fontSize = 12.sp)
                            CurrencyText(amount = statement.openingBalance, color = TextPrimary, fontSize = 13, fontWeight = FontWeight.SemiBold)
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text(
                                text = "Total Debit: Rs. " + String.format(Locale.US, "%,.0f", statement.totalDebit),
                                color = ProfitGreen,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.weight(1f)
                            )
                            Text(
                                text = "Total Credit: Rs. " + String.format(Locale.US, "%,.0f", statement.totalCredit),
                                color = SkyBlue,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Closing Balance:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                            CurrencyText(amount = statement.closingBalance, color = GoldPrimary, fontSize = 15, fontWeight = FontWeight.Bold)
                        }
                    }
                }

                Spacer(modifier = Modifier.height(10.dp))
                HorizontalDivider(color = BorderSubtle)
                Spacer(modifier = Modifier.height(8.dp))

                LazyColumn(
                    modifier = Modifier
                        .fillMaxWidth()
                        .weight(1f, fill = false)
                        .heightIn(min = 72.dp, max = 260.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    if (statement.items.isEmpty()) {
                        item {
                            Text("No transaction entries in the selected date range.", color = TextMuted, fontSize = 13.sp)
                        }
                    }

                    items(statement.items) { item ->
                        Card(
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(8.dp),
                            colors = CardDefaults.cardColors(containerColor = SurfaceCard)
                        ) {
                            Column(modifier = Modifier.padding(10.dp)) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Text(text = item.date, color = TextMuted, fontSize = 11.sp)
                                    Text(text = "Txn: ${item.reference}", color = GoldLight, fontSize = 10.sp)
                                }

                                Spacer(modifier = Modifier.height(2.dp))
                                Text(text = item.description, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)

                                Spacer(modifier = Modifier.height(4.dp))

                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween
                                ) {
                                    Row {
                                        if (item.debit > 0) {
                                            Text(text = "Dr: Rs. " + String.format(Locale.US, "%,.0f", item.debit), color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                            Spacer(modifier = Modifier.width(6.dp))
                                        }
                                        if (item.credit > 0) {
                                            Text(text = "Cr: Rs. " + String.format(Locale.US, "%,.0f", item.credit), color = SkyBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                        }
                                    }

                                    Text(text = "Bal: Rs. " + String.format(Locale.US, "%,.0f", item.balance), color = GoldPrimary, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // PDF Export Controls: Save, Share, Print
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            val res = LedgerPdfGenerator.saveLedgerPdf(context, statement)
                            val msg = res.getOrElse { "Save failed: ${it.message}" }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("ledger_save_pdf_button")
                    ) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Save PDF", color = GoldPrimary, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }

                    OutlinedButton(
                        onClick = { LedgerPdfGenerator.shareLedgerPdf(context, statement) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SkyBlue),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("ledger_share_pdf_button")
                    ) {
                        Icon(Icons.Default.Share, contentDescription = null, tint = SkyBlue, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Share", color = SkyBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }

                    Button(
                        onClick = { LedgerPdfGenerator.printLedgerPdf(context, statement) },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        contentPadding = PaddingValues(horizontal = 8.dp),
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("ledger_print_pdf_button")
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(4.dp))
                        Text("Print", color = OnGoldAccent, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                    }
                }
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun CreateAccountDialog(
    onDismiss: () -> Unit,
    onSave: (AccountEntity) -> Unit
) {
    var accountName by remember { mutableStateOf("") }
    var accountCode by remember { mutableStateOf("") }
    var selectedCategory by remember { mutableStateOf(AccountCategory.EXPENSE) }
    var selectedSubCategory by remember { mutableStateOf(AccountSubCategory.OPERATING_EXPENSE) }
    var catExpanded by remember { mutableStateOf(false) }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(18.dp)),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp)) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        text = "Create Chart of Account Entry",
                        color = TextPrimary,
                        fontSize = 16.sp,
                        fontWeight = FontWeight.Bold,
                        modifier = Modifier.weight(1f)
                    )
                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }
                Spacer(modifier = Modifier.height(12.dp))

                OutlinedTextField(
                    value = accountName,
                    onValueChange = { accountName = it },
                    label = { Text("Account Name") },
                    placeholder = { Text("e.g. ABC Stone Suppliers or Diesel Expense") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                OutlinedTextField(
                    value = accountCode,
                    onValueChange = { accountCode = it },
                    label = { Text("Account Code") },
                    placeholder = { Text("e.g. 6080") },
                    singleLine = true,
                    shape = RoundedCornerShape(12.dp),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(10.dp))

                ExposedDropdownMenuBox(
                    expanded = catExpanded,
                    onExpandedChange = { catExpanded = it }
                ) {
                    OutlinedTextField(
                        value = selectedCategory.displayName,
                        onValueChange = {},
                        readOnly = true,
                        label = { Text("Account Category") },
                        trailingIcon = { ExposedDropdownMenuDefaults.TrailingIcon(expanded = catExpanded) },
                        shape = RoundedCornerShape(12.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary
                        ),
                        modifier = Modifier
                            .fillMaxWidth()
                            .menuAnchor()
                    )

                    ExposedDropdownMenu(
                        expanded = catExpanded,
                        onDismissRequest = { catExpanded = false }
                    ) {
                        AccountCategory.values().forEach { cat ->
                            DropdownMenuItem(
                                text = { Text(cat.displayName) },
                                onClick = {
                                    selectedCategory = cat
                                    selectedSubCategory = when (cat) {
                                        AccountCategory.ASSET -> AccountSubCategory.BANK
                                        AccountCategory.LIABILITY -> AccountSubCategory.PAYABLE
                                        AccountCategory.EQUITY -> AccountSubCategory.CAPITAL
                                        AccountCategory.REVENUE -> AccountSubCategory.SALES
                                        AccountCategory.COGS -> AccountSubCategory.PURCHASES
                                        AccountCategory.EXPENSE -> AccountSubCategory.OPERATING_EXPENSE
                                    }
                                    catExpanded = false
                                }
                            )
                        }
                    }
                }

                if (selectedCategory == AccountCategory.ASSET) {
                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        val isBankSub = selectedSubCategory == AccountSubCategory.BANK
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (!isBankSub) GoldPrimary else SurfaceElevated)
                                .clickable { selectedSubCategory = AccountSubCategory.CASH }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Cash in Hand",
                                color = if (!isBankSub) OnGoldAccent else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                        Box(
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 40.dp)
                                .clip(RoundedCornerShape(8.dp))
                                .background(if (isBankSub) GoldPrimary else SurfaceElevated)
                                .clickable { selectedSubCategory = AccountSubCategory.BANK }
                                .padding(vertical = 8.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Text(
                                text = "Bank Account",
                                color = if (isBankSub) OnGoldAccent else TextSecondary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(18.dp))

                Button(
                    onClick = {
                        if (accountName.isBlank()) return@Button
                        val slug = accountName.trim().lowercase().replace("[^a-z0-9]".toRegex(), "_")
                        val id = when {
                            selectedCategory == AccountCategory.ASSET && selectedSubCategory == AccountSubCategory.BANK -> "acc_bank_$slug"
                            selectedCategory == AccountCategory.ASSET && selectedSubCategory == AccountSubCategory.CASH -> "acc_cash_$slug"
                            else -> "acc_$slug"
                        }
                        val code = accountCode.ifBlank { (1000..9000).random().toString() }
                        val partyType = if (selectedCategory == AccountCategory.ASSET &&
                            (selectedSubCategory == AccountSubCategory.CASH || selectedSubCategory == AccountSubCategory.BANK)
                        ) "CASH_HOLDER" else null
                        val account = AccountEntity(
                            id = id,
                            code = code,
                            name = accountName.trim(),
                            category = selectedCategory.name,
                            subCategory = selectedSubCategory.name,
                            partyType = partyType,
                            isSystem = false,
                            isActive = true
                        )
                        onSave(account)
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp),
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text("Save Account", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                }
            }
        }
    }
}
