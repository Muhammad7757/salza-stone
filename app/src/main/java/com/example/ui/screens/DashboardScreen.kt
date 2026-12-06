package com.example.ui.screens

import androidx.compose.foundation.Image
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.CallMade
import androidx.compose.material.icons.filled.CallReceived
import androidx.compose.material.icons.filled.Category
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ChevronRight
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Engineering
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.Paid
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.example.R
import com.example.data.model.DashboardSummary
import com.example.data.model.MonthlyTrendItem
import com.example.data.model.StoneColorBreakdown
import com.example.data.model.TransactionEntity
import com.example.ui.components.CashAccountSplitCard
import com.example.ui.components.CurrencyText
import com.example.ui.components.MetricCard
import com.example.ui.components.MonthlyTrendChart
import com.example.ui.components.SectionHeader
import com.example.ui.components.StatusBadge
import com.example.ui.components.StoneDistributionCard
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.JournalLineEntity
import com.example.data.model.UserRole

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun DashboardScreen(
    summary: DashboardSummary,
    monthlyTrends: List<MonthlyTrendItem>,
    stoneBreakdowns: List<StoneColorBreakdown>,
    recentTransactions: List<TransactionEntity>,
    onAddTransactionClick: () -> Unit,
    onNavigateToTransactions: () -> Unit,
    onNavigateToInventory: () -> Unit,
    onNavigateToAccounts: () -> Unit,
    onNavigateToAi: () -> Unit,
    onTransactionClick: (TransactionEntity) -> Unit,
    currentRole: UserRole = UserRole.OWNER,
    onRoleSwitchClick: () -> Unit = {},
    accounts: List<AccountEntity> = emptyList(),
    journalLines: List<JournalLineEntity> = emptyList(),
    cloudMembership: CloudAuthManager.CloudMembershipResult? = null,
    inboundSyncState: FirestoreInboundSyncManager.InboundSyncState = FirestoreInboundSyncManager.InboundSyncState(),
    pendingSyncCount: Int = 0,
    onCloudStatusClick: () -> Unit = {}
) {
    val cashBankBalances = accounts
        .filter {
            it.isActive &&
                it.category == AccountCategory.ASSET.name && (
                it.subCategory == AccountSubCategory.CASH.name ||
                    it.subCategory == AccountSubCategory.BANK.name ||
                    it.partyType == "CASH_HOLDER"
                )
        }
        .map { acc ->
            val net = journalLines.filter { it.accountId == acc.id }.sumOf { it.debit - it.credit }
            acc.name to (acc.openingBalance + net)
        }
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .padding(horizontal = 16.dp)
            .testTag("dashboard_screen"),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // App Hero Header
        item {
            Spacer(modifier = Modifier.height(12.dp))
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(20.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.4f)))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(18.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        FlowRow(
                            horizontalArrangement = Arrangement.spacedBy(6.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp)
                        ) {
                            Text(
                                text = "SalZa Stone",
                                color = TextPrimary,
                                fontSize = 22.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                modifier = Modifier.align(Alignment.CenterVertically)
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(GoldPrimary.copy(alpha = 0.2f))
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = "LIVE ERP",
                                    color = GoldPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            val roleColor = when (currentRole) {
                                UserRole.OWNER -> GoldPrimary
                                UserRole.ACCOUNTANT -> SkyBlue
                                UserRole.YARD_MANAGER -> ProfitGreen
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(roleColor.copy(alpha = 0.2f))
                                    .clickable { onRoleSwitchClick() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                            ) {
                                Text(
                                    text = currentRole.title,
                                    color = roleColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                            val isCloudAuthorized = cloudMembership?.isAuthorized == true
                            val isCloudListening = inboundSyncState.isListening
                            val cloudBadgeColor = when {
                                isCloudListening -> ProfitGreen
                                isCloudAuthorized -> SkyBlue
                                else -> AmberPending
                            }
                            val cloudLabel = buildString {
                                append(
                                    when {
                                        isCloudListening -> "CLOUD LIVE"
                                        isCloudAuthorized -> "CLOUD READY"
                                        else -> "CLOUD OFFLINE"
                                    }
                                )
                                if (pendingSyncCount > 0) {
                                    append(" • ${pendingSyncCount}Q")
                                }
                            }
                            Box(
                                modifier = Modifier
                                    .align(Alignment.CenterVertically)
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(cloudBadgeColor.copy(alpha = 0.18f))
                                    .clickable { onCloudStatusClick() }
                                    .padding(horizontal = 6.dp, vertical = 2.dp)
                                    .testTag("dashboard_cloud_status_badge")
                            ) {
                                Text(
                                    text = cloudLabel,
                                    color = cloudBadgeColor,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Smart Double-Entry Business Management",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceElevated)
                                .clickable { onNavigateToAi() }
                                .padding(horizontal = 10.dp, vertical = 6.dp)
                        ) {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = GoldPrimary,
                                modifier = Modifier.size(16.dp)
                            )
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Ask AI: Profit, Receivables, Stock",
                                color = GoldLight,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.width(12.dp))

                    // Logo preview
                    Box(
                        modifier = Modifier
                            .size(54.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(SurfaceElevated)
                            .border(1.dp, GoldPrimary.copy(alpha = 0.3f), RoundedCornerShape(14.dp)),
                        contentAlignment = Alignment.Center
                    ) {
                        Image(
                            painter = painterResource(id = R.drawable.ic_salza_logo),
                            contentDescription = "SalZa Stone Logo",
                            modifier = Modifier.size(44.dp)
                        )
                    }
                }
            }
        }

        // Key Financial Metrics Grid
        item {
            SectionHeader(title = "Financial Overview", icon = Icons.Default.TrendingUp)

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricCard(
                    title = "Total Sales",
                    amount = summary.totalSales,
                    icon = Icons.Default.CallMade,
                    accentColor = ProfitGreen,
                    subtitle = "Finished slab billing",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onNavigateToTransactions
                )
                MetricCard(
                    title = "Cash & Bank",
                    amount = summary.cashInHand,
                    icon = Icons.Default.Paid,
                    accentColor = GoldPrimary,
                    subtitle = "Cash in Hand & Bank Accounts",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onNavigateToAccounts
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricCard(
                    title = if (summary.hasProvisionalProfitLoss) "Net Profit (Provisional)" else "Net Profit",
                    amount = summary.netProfit,
                    icon = Icons.Default.TrendingUp,
                    accentColor = when {
                        summary.hasProvisionalProfitLoss -> AmberPending
                        summary.netProfit >= 0 -> ProfitGreen
                        else -> LossRed
                    },
                    subtitle = if (summary.hasProvisionalProfitLoss) {
                        "Provisional • ${summary.pendingRateBlocksCount} pending block(s) sold"
                    } else {
                        "Gross: Rs. " + String.format(Locale.US, "%,.0f", summary.grossProfit)
                    },
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
                MetricCard(
                    title = "Total Expenses",
                    amount = summary.totalExpenses,
                    icon = Icons.Default.ReceiptLong,
                    accentColor = LossRed,
                    subtitle = "Operating expenditures",
                    modifier = Modifier.weight(1f).fillMaxHeight()
                )
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(IntrinsicSize.Max),
                horizontalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                MetricCard(
                    title = "Customer Receivables",
                    amount = summary.totalReceivables,
                    icon = Icons.Default.CallReceived,
                    accentColor = SkyBlue,
                    subtitle = "Pending from customers",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onNavigateToAccounts
                )
                MetricCard(
                    title = "Supplier Payables",
                    amount = summary.totalPayables,
                    icon = Icons.Default.CallMade,
                    accentColor = AmberPending,
                    subtitle = "Suppliers & cutting payables",
                    modifier = Modifier.weight(1f).fillMaxHeight(),
                    onClick = onNavigateToAccounts
                )
            }
        }

        // Inventory Stock Valuation Card
        item {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable { onNavigateToInventory() },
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
                                    .size(36.dp)
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SkyBlue.copy(alpha = 0.15f)),
                                contentAlignment = Alignment.Center
                            ) {
                                Icon(Icons.Default.Inventory2, contentDescription = null, tint = SkyBlue, modifier = Modifier.size(20.dp))
                            }
                            Spacer(modifier = Modifier.width(10.dp))
                            Column {
                                Text(
                                    text = "Total Inventory Valuation",
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                                Text(
                                    text = "Raw Blocks + Finished Slabs",
                                    color = TextMuted,
                                    fontSize = 11.sp,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis
                                )
                            }
                        }

                        Spacer(modifier = Modifier.width(8.dp))
                        Icon(Icons.Default.ChevronRight, contentDescription = null, tint = TextMuted)
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        CurrencyText(
                            amount = summary.rawBlockStockValue + summary.finishedSlabStockValue,
                            color = if (summary.hasProvisionalValuation) AmberPending else GoldPrimary,
                            fontSize = 22,
                            fontWeight = FontWeight.Bold
                        )
                        if (summary.hasProvisionalValuation || summary.pendingRateBlocksCount > 0) {
                            StatusBadge(status = "PROVISIONAL (${summary.pendingRateBlocksCount})")
                        }
                    }
                    if (summary.pendingRateBlocksCount > 0) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "${summary.pendingRateBlocksCount} block(s) rate pending — stone rate not included (Freight only: Rs. ${String.format(Locale.US, "%,.0f", summary.pendingRateFreightTotal)})",
                            color = AmberPending,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp)
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(text = "Raw Blocks in Yard", color = TextSecondary, fontSize = 11.sp, maxLines = 1)
                            Text(
                                text = "${summary.rawBlockCount} blocks (${String.format(Locale.US, "%.1f", summary.rawBlockWeightTons)} tons)",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            CurrencyText(amount = summary.rawBlockStockValue, color = SkyBlue, fontSize = 13)
                        }

                        Column(
                            modifier = Modifier.weight(1f),
                            horizontalAlignment = Alignment.End
                        ) {
                            Text(text = "Finished Slabs Available", color = TextSecondary, fontSize = 11.sp, maxLines = 1)
                            Text(
                                text = "${String.format(Locale.US, "%,.0f", summary.availableSlabsSqft)} sqft ready",
                                color = TextPrimary,
                                fontSize = 13.sp,
                                fontWeight = FontWeight.Medium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                            CurrencyText(amount = summary.finishedSlabStockValue, color = ProfitGreen, fontSize = 13)
                        }
                    }
                }
            }
        }

        // Cash & Bank Accounts Split
        item {
            CashAccountSplitCard(
                muhammadCash = summary.muhammadCash,
                salmanCash = summary.salmanCash,
                cashBankBalances = cashBankBalances
            )
        }

        // Financial Trend Chart
        item {
            MonthlyTrendChart(trends = monthlyTrends)
        }

        // Stone Inventory Share
        item {
            StoneDistributionCard(breakdowns = stoneBreakdowns)
        }

        // Recent Transactions Section
        item {
            SectionHeader(
                title = "Recent Transactions",
                icon = Icons.Default.ReceiptLong,
                actionLabel = "View All",
                onActionClick = onNavigateToTransactions
            )
        }

        if (recentTransactions.isEmpty()) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable { onAddTransactionClick() },
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                ) {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(20.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No transactions recorded yet.",
                            color = TextSecondary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Tap + to record a sale, block purchase, payment, or expense.",
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        } else {
            items(recentTransactions.take(5)) { txn ->
                RecentTransactionItemCard(txn = txn, accounts = accounts, onClick = { onTransactionClick(txn) })
            }
        }

        item {
            Spacer(modifier = Modifier.height(80.dp))
        }
    }
}

@Composable
fun RecentTransactionItemCard(
    txn: TransactionEntity,
    accounts: List<AccountEntity> = emptyList(),
    onClick: () -> Unit
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(12.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp)
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    StatusBadge(status = txn.type)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = txn.dateString,
                        color = TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.height(6.dp))

                Text(
                    text = txn.description,
                    color = TextPrimary,
                    fontSize = 13.sp,
                    fontWeight = FontWeight.Medium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )

                if (!txn.partyName.isNullOrBlank()) {
                    Text(
                        text = "Party: ${txn.partyName}",
                        color = TextSecondary,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Column(horizontalAlignment = Alignment.End) {
                val isIncome = txn.type == "SALE" || txn.type == "CUSTOMER_PAYMENT" || txn.type == "CASH_RECEIVED" || txn.type == "OWNER_INVESTMENT"
                val amountColor = if (isIncome) ProfitGreen else TextPrimary
                val prefix = if (isIncome) "+Rs. " else "Rs. "

                CurrencyText(
                    amount = txn.amount,
                    color = amountColor,
                    fontSize = 15,
                    fontWeight = FontWeight.Bold,
                    prefix = prefix
                )

                val accName = txn.cashAccountId?.let { id ->
                    accounts.find { it.id == id }?.name
                } ?: when {
                    txn.cashAccountId?.contains("salman") == true -> "Salman Sb"
                    txn.cashAccountId?.contains("muhammad") == true -> "Muhammad"
                    !txn.cashAccountId.isNullOrBlank() -> txn.cashAccountId.removePrefix("acc_bank_").removePrefix("acc_cash_").replace("_", " ")
                    else -> "Credit"
                }
                Text(
                    text = accName,
                    color = GoldLight,
                    fontSize = 10.sp,
                    maxLines = 1
                )
            }
        }
    }
}
