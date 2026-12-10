package com.example.ui.screens

import android.content.ClipData
import android.content.ClipboardManager
import android.content.Context
import android.net.Uri
import android.os.Build
import android.widget.Toast
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Balance
import androidx.compose.material.icons.filled.BrightnessAuto
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.ContentCopy
import androidx.compose.material.icons.filled.DarkMode
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.FileDownload
import androidx.compose.material.icons.filled.FileUpload
import androidx.compose.material.icons.filled.LightMode
import androidx.compose.material.icons.filled.Palette
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Send
import androidx.compose.material.icons.filled.TrendingUp
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.ScrollableTabRow
import androidx.compose.material3.Tab
import androidx.compose.material3.TabRowDefaults
import androidx.compose.material3.TabRowDefaults.tabIndicatorOffset
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.BalanceSheetReport
import com.example.data.model.DashboardSummary
import com.example.data.model.ProfitAndLossReport
import com.example.data.model.TrialBalanceRow
import com.example.data.preferences.AppThemeMode
import com.example.domain.AiAssistantEngine
import com.example.domain.AiMessage
import com.example.ui.components.CurrencyText
import com.example.ui.components.StatusBadge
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
import java.util.Locale

import androidx.credentials.CredentialManager
import com.example.data.backup.BackupFileInfo
import com.example.data.backup.CompleteBackupExportPayload
import com.example.data.backup.DownloadsExportResult
import com.example.data.backup.IntegrityReport
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.CloudMigrationScript
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.cloud.GoogleAuthHelper
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.cloud.SyncDiagnosticsStore
import com.example.data.model.AuditLogEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.UserRole
import com.example.data.repository.HistoricalReconciliationSummary
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date

@Composable
fun ReportsAndAiScreen(
    summary: DashboardSummary,
    aiEngine: AiAssistantEngine,
    onLoadProfitAndLoss: suspend () -> ProfitAndLossReport,
    onLoadBalanceSheet: suspend () -> BalanceSheetReport,
    onLoadTrialBalance: suspend () -> List<TrialBalanceRow>,
    currentRole: UserRole = UserRole.OWNER,
    onRoleSelected: (UserRole) -> Unit = {},
    onRunIntegrityAudit: suspend () -> IntegrityReport? = { null },
    onCreateBackup: suspend () -> File? = { null },
    onGetBackups: () -> List<BackupFileInfo> = { emptyList() },
    onExportBackupJson: suspend () -> String = { "" },
    onPrepareCompleteBackupPayload: suspend () -> CompleteBackupExportPayload? = { null },
    onExportBackupToDownloadsMediaStore: suspend (CompleteBackupExportPayload) -> Result<DownloadsExportResult> = {
        Result.failure(UnsupportedOperationException("Downloads export not configured"))
    },
    onWriteBackupToSafUri: suspend (Uri, CompleteBackupExportPayload) -> Result<DownloadsExportResult> = { _, _ ->
        Result.failure(UnsupportedOperationException("SAF export not configured"))
    },
    onRestoreBackupJson: suspend (String) -> Result<String> = { Result.success("") },
    onClearFinancialData: () -> Unit = {},
    auditLogs: List<AuditLogEntity> = emptyList(),
    reconciliationSummary: HistoricalReconciliationSummary? = null,
    onRunHistoricalReconciliation: suspend () -> HistoricalReconciliationSummary? = { null },
    transactions: List<TransactionEntity> = emptyList(),
    currentThemeMode: AppThemeMode = AppThemeMode.DARK,
    onThemeModeSelected: (AppThemeMode) -> Unit = {},
    finishedSlabProductionMode: String = "DIMENSION",
    finishedSlabSaleMode: String = "DIMENSION",
    onFinishedSlabProductionModeSelected: (String) -> Unit = {},
    onFinishedSlabSaleModeSelected: (String) -> Unit = {},
    selectedTab: Int? = null,
    onTabSelected: ((Int) -> Unit)? = null,
    cloudMembership: CloudAuthManager.CloudMembershipResult? = null,
    inboundSyncState: FirestoreInboundSyncManager.InboundSyncState = FirestoreInboundSyncManager.InboundSyncState(),
    pendingSyncCount: Int = 0,
    exhaustedFailedSyncCount: Int = 0,
    conflictSyncCount: Int = 0,
    attentionSyncItems: List<SyncQueueEntity> = emptyList(),
    syncDiagnostics: Map<Long, SyncDiagnosticsStore.SyncDiagnosticRecord> = emptyMap(),
    isOutboundSyncing: Boolean = false,
    lastOutboundSyncResult: SalzaSyncWorker.OutboundSyncResult? = null,
    outboundSyncStatusMessage: String? = null,
    onRefreshCloudSync: () -> Unit = {},
    onTriggerOutboundSync: () -> Unit = {},
    onRetryAllConflicts: () -> Unit = {},
    onRetrySingleConflict: (SyncQueueEntity, Boolean) -> Unit = { _, _ -> },
    onAcceptCloudConflict: (SyncQueueEntity) -> Unit = {},
    onAcceptAllCloudConflicts: () -> Unit = {},
    onSignOutCloud: () -> Unit = {},
    migrationDryRunReport: CloudMigrationDryRunEngine.MigrationDryRunReport? = null,
    migrationDiffManifest: CloudMigrationScript.PreMigrationDiffManifest? = null,
    migrationCheckpoint: CloudMigrationScript.MigrationCheckpoint? = null,
    migrationExecutionResult: CloudMigrationScript.LiveMigrationResult? = null,
    isRunningMigration: Boolean = false,
    migrationStatusMessage: String? = null,
    onRunMigrationDryRun: () -> Unit = {},
    onCompareCloudMigration: () -> Unit = {},
    onExecuteGuardedMigration: () -> Unit = {}
) {
    var internalSelectedTab by remember { mutableIntStateOf(0) }
    val activeTab = selectedTab ?: internalSelectedTab
    val setActiveTab: (Int) -> Unit = { idx ->
        internalSelectedTab = idx
        onTabSelected?.invoke(idx)
    }
    val tabs = listOf("Financial Reports", "AI Assistant", "Data & Export", "Settings & QA")

    Column(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground)
            .padding(horizontal = 16.dp)
            .testTag("reports_and_ai_screen")
    ) {
        Spacer(modifier = Modifier.height(12.dp))

        Text(
            text = "Reports, AI & Settings",
            color = TextPrimary,
            fontSize = 20.sp,
            fontWeight = FontWeight.Bold
        )
        Text(
            text = "P&L, Balance Sheet, Theme Settings, Backups & Role Security",
            color = TextSecondary,
            fontSize = 12.sp
        )

        Spacer(modifier = Modifier.height(12.dp))

        ScrollableTabRow(
            selectedTabIndex = activeTab,
            containerColor = SurfaceDark,
            contentColor = GoldPrimary,
            edgePadding = 0.dp,
            indicator = { tabPositions ->
                TabRowDefaults.Indicator(
                    modifier = Modifier.tabIndicatorOffset(tabPositions[activeTab]),
                    color = GoldPrimary,
                    height = 3.dp
                )
            }
        ) {
            tabs.forEachIndexed { index, title ->
                Tab(
                    selected = activeTab == index,
                    onClick = { setActiveTab(index) },
                    modifier = Modifier.testTag("reports_tab_$index"),
                    text = {
                        Text(
                            text = title,
                            color = if (activeTab == index) GoldPrimary else TextSecondary,
                            fontWeight = if (activeTab == index) FontWeight.Bold else FontWeight.Medium,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                )
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (activeTab) {
            0 -> FinancialReportsTab(summary, onLoadProfitAndLoss, onLoadBalanceSheet, onLoadTrialBalance)
            1 -> AiAssistantTab(summary, aiEngine)
            2 -> ExcelImportExportTab(
                summary = summary,
                transactions = transactions,
                onRunIntegrityAudit = onRunIntegrityAudit
            )
            3 -> IndustrialQaAndBackupsTab(
                currentRole = currentRole,
                onRoleSelected = onRoleSelected,
                onRunIntegrityAudit = onRunIntegrityAudit,
                onCreateBackup = onCreateBackup,
                onGetBackups = onGetBackups,
                onExportBackupJson = onExportBackupJson,
                onPrepareCompleteBackupPayload = onPrepareCompleteBackupPayload,
                onExportBackupToDownloadsMediaStore = onExportBackupToDownloadsMediaStore,
                onWriteBackupToSafUri = onWriteBackupToSafUri,
                onRestoreBackupJson = onRestoreBackupJson,
                onClearFinancialData = onClearFinancialData,
                auditLogs = auditLogs,
                reconciliationSummary = reconciliationSummary,
                onRunHistoricalReconciliation = onRunHistoricalReconciliation,
                currentThemeMode = currentThemeMode,
                onThemeModeSelected = onThemeModeSelected,
                finishedSlabProductionMode = finishedSlabProductionMode,
                finishedSlabSaleMode = finishedSlabSaleMode,
                onFinishedSlabProductionModeSelected = onFinishedSlabProductionModeSelected,
                onFinishedSlabSaleModeSelected = onFinishedSlabSaleModeSelected,
                cloudMembership = cloudMembership,
                inboundSyncState = inboundSyncState,
                pendingSyncCount = pendingSyncCount,
                exhaustedFailedSyncCount = exhaustedFailedSyncCount,
                conflictSyncCount = conflictSyncCount,
                attentionSyncItems = attentionSyncItems,
                syncDiagnostics = syncDiagnostics,
                isOutboundSyncing = isOutboundSyncing,
                lastOutboundSyncResult = lastOutboundSyncResult,
                outboundSyncStatusMessage = outboundSyncStatusMessage,
                onRefreshCloudSync = onRefreshCloudSync,
                onTriggerOutboundSync = onTriggerOutboundSync,
                onRetryAllConflicts = onRetryAllConflicts,
                onRetrySingleConflict = onRetrySingleConflict,
                onAcceptCloudConflict = onAcceptCloudConflict,
                onAcceptAllCloudConflicts = onAcceptAllCloudConflicts,
                onSignOutCloud = onSignOutCloud,
                migrationDryRunReport = migrationDryRunReport,
                migrationDiffManifest = migrationDiffManifest,
                migrationCheckpoint = migrationCheckpoint,
                migrationExecutionResult = migrationExecutionResult,
                isRunningMigration = isRunningMigration,
                migrationStatusMessage = migrationStatusMessage,
                onRunMigrationDryRun = onRunMigrationDryRun,
                onCompareCloudMigration = onCompareCloudMigration,
                onExecuteGuardedMigration = onExecuteGuardedMigration
            )
        }
    }
}

@Composable
fun FinancialReportsTab(
    summary: DashboardSummary,
    onLoadProfitAndLoss: suspend () -> ProfitAndLossReport,
    onLoadBalanceSheet: suspend () -> BalanceSheetReport,
    onLoadTrialBalance: suspend () -> List<TrialBalanceRow>
) {
    var reportSubTab by remember { mutableIntStateOf(0) }
    val subTabs = listOf("Profit & Loss", "Balance Sheet", "Trial Balance")

    var pnl by remember { mutableStateOf<ProfitAndLossReport?>(null) }
    var balanceSheet by remember { mutableStateOf<BalanceSheetReport?>(null) }
    var trialBalance by remember { mutableStateOf<List<TrialBalanceRow>?>(null) }

    LaunchedEffect(reportSubTab, summary) {
        when (reportSubTab) {
            0 -> pnl = onLoadProfitAndLoss()
            1 -> balanceSheet = onLoadBalanceSheet()
            2 -> trialBalance = onLoadTrialBalance()
        }
    }

    Column(modifier = Modifier.fillMaxSize()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            subTabs.forEachIndexed { idx, name ->
                val isSel = reportSubTab == idx
                Box(
                    modifier = Modifier
                        .weight(1f)
                        .heightIn(min = 38.dp)
                        .clip(RoundedCornerShape(8.dp))
                        .background(if (isSel) GoldPrimary else SurfaceCard)
                        .clickable { reportSubTab = idx }
                        .padding(horizontal = 6.dp, vertical = 8.dp),
                    contentAlignment = Alignment.Center
                ) {
                    Text(
                        text = name,
                        color = if (isSel) OnGoldAccent else TextSecondary,
                        fontSize = 12.sp,
                        fontWeight = if (isSel) FontWeight.Bold else FontWeight.Medium,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }
        }

        Spacer(modifier = Modifier.height(12.dp))

        when (reportSubTab) {
            0 -> pnl?.let { ProfitAndLossView(it) }
            1 -> balanceSheet?.let { BalanceSheetView(it) }
            2 -> trialBalance?.let { TrialBalanceView(it) }
        }
    }
}

@Composable
fun ProfitAndLossView(report: ProfitAndLossReport) {
    val context = LocalContext.current

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        if (report.pendingRateBlocksCount > 0) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("pnl_pending_rate_notice"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AmberPending.copy(alpha = 0.14f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberPending)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = if (report.hasProvisionalCosts) {
                                "PROVISIONAL PROFIT & LOSS (${report.pendingRateBlocksCount} Pending-Rate Block)"
                            } else {
                                "Pending-Rate Blocks in Inventory (${report.pendingRateBlocksCount})"
                            },
                            color = AmberPending,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Blocks with pending supplier rate: ${report.pendingRateBlockNumbers.joinToString(", ")}",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = if (report.hasProvisionalCosts) {
                                "Sales include pending-rate stone without a finalized supplier rate. COGS and Net Profit are provisional/incomplete (unknown purchase rate is NOT zero actual cost) until rates are finalized."
                            } else {
                                "Stone purchase cost for these blocks is marked Pending (freight/cutting recorded separately). P&L COGS will reflect actual cost once sold & rate finalized."
                            },
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        // Segregated Trading Breakdown 1: Raw Block Trading
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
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
                            Text("Raw Block Trading Profit", color = GoldPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("Direct resale of unprocessed quarry blocks", color = TextSecondary, fontSize = 11.sp)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (report.rawBlockTradingProfit >= 0) ProfitGreen.copy(alpha = 0.18f) else LossRed.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (report.rawBlockTradingProfit >= 0) "Profitable" else "Loss",
                                color = if (report.rawBlockTradingProfit >= 0) ProfitGreen else LossRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    ReportLine("Raw Block Sales Revenue", report.rawBlockSalesRevenue, color = ProfitGreen)
                    ReportLine("Raw Block Landed Cost (COGS)", report.rawBlockTradingCOGS, color = SkyBlue)

                    val marginPct = if (report.rawBlockSalesRevenue > 0) {
                        (report.rawBlockTradingProfit / report.rawBlockSalesRevenue * 100.0)
                    } else 0.0

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Raw Block Gross Profit", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (report.rawBlockSalesRevenue > 0) {
                                Text(String.format(Locale.US, "Margin: %.1f%%", marginPct), color = TextMuted, fontSize = 10.sp)
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        CurrencyText(
                            amount = report.rawBlockTradingProfit,
                            color = if (report.rawBlockTradingProfit >= 0) ProfitGreen else LossRed,
                            fontSize = 15,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Segregated Trading Breakdown 2: Finished Slab Trading
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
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
                            Text("Finished Slab Trading Profit", color = SkyBlue, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            Text("Processed slabs (Gang saw sliced & dressed)", color = TextSecondary, fontSize = 11.sp)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(if (report.finishedSlabTradingProfit >= 0) ProfitGreen.copy(alpha = 0.18f) else LossRed.copy(alpha = 0.18f))
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (report.finishedSlabTradingProfit >= 0) "Profitable" else "Loss",
                                color = if (report.finishedSlabTradingProfit >= 0) ProfitGreen else LossRed,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    ReportLine("Finished Slab Sales Revenue", report.finishedSlabSalesRevenue, color = ProfitGreen)
                    ReportLine("Allocated Production Cost (COGS)", report.finishedSlabCOGS, color = SkyBlue)

                    val slabMarginPct = if (report.finishedSlabSalesRevenue > 0) {
                        (report.finishedSlabTradingProfit / report.finishedSlabSalesRevenue * 100.0)
                    } else 0.0

                    Spacer(modifier = Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text("Finished Slab Gross Profit", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            if (report.finishedSlabSalesRevenue > 0) {
                                Text(String.format(Locale.US, "Margin: %.1f%%", slabMarginPct), color = TextMuted, fontSize = 10.sp)
                            }
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                        CurrencyText(
                            amount = report.finishedSlabTradingProfit,
                            color = if (report.finishedSlabTradingProfit >= 0) ProfitGreen else LossRed,
                            fontSize = 15,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        // Consolidated P&L Statement & Net Profit
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.4f)))
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            val currentMonthLabel = SimpleDateFormat("MMMM yyyy", Locale.US).format(Date())
                            Text("Consolidated Profit & Loss", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                            Text("$currentMonthLabel • Full Double-Entry Audit", color = TextMuted, fontSize = 11.sp)
                        }
                        IconButton(onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val clip = ClipData.newPlainText(
                                "P&L Summary",
                                "Raw Block Sales: ${report.rawBlockSalesRevenue}\nRaw Block Profit: ${report.rawBlockTradingProfit}\nSlab Sales: ${report.finishedSlabSalesRevenue}\nSlab Profit: ${report.finishedSlabTradingProfit}\nCombined Gross Profit: ${report.grossProfit}\nOperating Expenses: ${report.totalOperatingExpenses}\nNet Profit: ${report.netProfit}"
                            )
                            clipboard.setPrimaryClip(clip)
                            Toast.makeText(context, "Copied statement to clipboard", Toast.LENGTH_SHORT).show()
                        }) {
                            Icon(Icons.Default.ContentCopy, contentDescription = "Copy", tint = GoldPrimary, modifier = Modifier.size(18.dp))
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    ReportLine("Total Sales Revenue", report.salesRevenue, color = ProfitGreen)
                    if (report.otherIncome > 0) {
                        ReportLine("Other Income", report.otherIncome, color = ProfitGreen)
                    }
                    ReportLine("Total Revenue", report.totalRevenue, color = TextPrimary, isBold = true)

                    Spacer(modifier = Modifier.height(8.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    ReportLine("Combined Cost of Goods Sold (COGS)", report.costOfGoodsSold, color = SkyBlue)
                    ReportLine("COMBINED GROSS PROFIT", report.grossProfit, color = if (report.grossProfit >= 0) ProfitGreen else LossRed, isBold = true)

                    Spacer(modifier = Modifier.height(8.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(8.dp))

                    Text("Operating Expenses Breakdown", color = GoldLight, fontSize = 12.sp, fontWeight = FontWeight.SemiBold)
                    report.operatingExpenses.forEach { exp ->
                        ReportLine("  • ${exp.categoryName}", exp.amount, color = TextSecondary)
                    }
                    ReportLine("Total Operating Expenses", report.totalOperatingExpenses, color = LossRed, isBold = true)

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = GoldPrimary.copy(alpha = 0.5f), thickness = 2.dp)
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = if (report.hasProvisionalCosts) "FINAL NET PROFIT (PROVISIONAL)" else "FINAL NET PROFIT",
                            color = if (report.hasProvisionalCosts) AmberPending else GoldPrimary,
                            fontSize = 16.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        CurrencyText(
                            amount = report.netProfit,
                            color = when {
                                report.hasProvisionalCosts -> AmberPending
                                report.netProfit >= 0 -> ProfitGreen
                                else -> LossRed
                            },
                            fontSize = 18,
                            fontWeight = FontWeight.Bold
                        )
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun BalanceSheetView(sheet: BalanceSheetReport) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        if (sheet.pendingRateBlocksCount > 0) {
            item {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("balance_sheet_pending_rate_notice"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = AmberPending.copy(alpha = 0.14f)),
                    border = androidx.compose.foundation.BorderStroke(1.dp, AmberPending)
                ) {
                    Column(modifier = Modifier.padding(14.dp)) {
                        Text(
                            text = if (sheet.hasProvisionalValuation) {
                                "PROVISIONAL INVENTORY VALUATION (${sheet.pendingRateBlocksCount} Pending-Rate Blocks)"
                            } else {
                                "Pending-Rate Blocks Notice (${sheet.pendingRateBlocksCount})"
                            },
                            color = AmberPending,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Pending Rate Blocks: ${sheet.pendingRateBlockNumbers.joinToString(", ")} • Recorded Freight: Rs. ${String.format(Locale.US, "%,.0f", sheet.pendingRateFreightTotal)}",
                            color = TextPrimary,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = "Inventory asset valuation and supplier payables exclude unfinalized stone rates (cutting only; freight paid immediately is recorded under Freight Expense). Finalize block rates to complete valuation.",
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard)
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text("Balance Sheet", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Text("As of ${SimpleDateFormat("MMM dd, yyyy", Locale.US).format(Date())}", color = TextMuted, fontSize = 11.sp)

                    Spacer(modifier = Modifier.height(12.dp))
                    Text("ASSETS", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    sheet.currentAssets.forEach {
                        ReportLine(it.name, it.amount)
                    }
                    ReportLine("TOTAL ASSETS", sheet.totalAssets, color = ProfitGreen, isBold = true)

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(10.dp))

                    Text("LIABILITIES", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    sheet.currentLiabilities.forEach {
                        ReportLine(it.name, it.amount)
                    }
                    ReportLine("TOTAL LIABILITIES", sheet.totalLiabilities, color = AmberPending, isBold = true)

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = BorderSubtle)
                    Spacer(modifier = Modifier.height(10.dp))

                    Text("OWNER'S EQUITY", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                    sheet.equityItems.forEach {
                        ReportLine(it.name, it.amount)
                    }
                    ReportLine("Retained Earnings (Net P&L)", sheet.retainedEarnings, color = ProfitGreen)
                    ReportLine("TOTAL OWNER'S EQUITY", sheet.totalEquity, color = GoldLight, isBold = true)

                    Spacer(modifier = Modifier.height(10.dp))
                    Divider(color = GoldPrimary, thickness = 2.dp)
                    Spacer(modifier = Modifier.height(10.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text(
                            text = "TOTAL LIABILITIES & EQUITY",
                            color = TextPrimary,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.weight(1f)
                        )
                        Spacer(modifier = Modifier.width(8.dp))
                        CurrencyText(amount = sheet.totalLiabilitiesAndEquity, color = GoldPrimary, fontSize = 15, fontWeight = FontWeight.Bold)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun TrialBalanceView(rows: List<TrialBalanceRow>) {
    val totalDebit = rows.sumOf { it.debit }
    val totalCredit = rows.sumOf { it.credit }
    val isBalanced = Math.abs(totalDebit - totalCredit) < 1.0

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(8.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(12.dp),
                colors = CardDefaults.cardColors(containerColor = if (isBalanced) ProfitGreen.copy(alpha = 0.15f) else LossRed.copy(alpha = 0.15f)),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(if (isBalanced) ProfitGreen else LossRed))
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(12.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = if (isBalanced) "✓ Double-Entry Books Balanced" else "⚠️ Out of Balance Difference",
                            color = if (isBalanced) ProfitGreen else LossRed,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(text = "Total Debit: Rs. " + String.format(Locale.US, "%,.0f", totalDebit), color = TextSecondary, fontSize = 11.sp)
                    }
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(text = "Total Credit: Rs. " + String.format(Locale.US, "%,.0f", totalCredit), color = SkyBlue, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                }
            }
        }

        items(rows) { row ->
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(8.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard)
            ) {
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(10.dp),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(text = row.accountName, color = TextPrimary, fontSize = 12.sp, fontWeight = FontWeight.Medium)
                        Text(text = "${row.code}  •  ${row.category}", color = TextMuted, fontSize = 10.sp)
                    }
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (row.debit > 0) {
                            Text("Dr Rs. " + String.format(Locale.US, "%,.0f", row.debit), color = ProfitGreen, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            if (row.credit > 0) Spacer(modifier = Modifier.width(6.dp))
                        }
                        if (row.credit > 0) {
                            Text("Cr Rs. " + String.format(Locale.US, "%,.0f", row.credit), color = SkyBlue, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
private fun ReportLine(
    title: String,
    amount: Double,
    color: androidx.compose.ui.graphics.Color = TextPrimary,
    isBold: Boolean = false
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 3.dp),
        horizontalArrangement = Arrangement.SpaceBetween,
        verticalAlignment = Alignment.CenterVertically
    ) {
        Text(
            text = title,
            color = if (isBold) TextPrimary else TextSecondary,
            fontSize = if (isBold) 13.sp else 12.sp,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Normal,
            modifier = Modifier.weight(1f).padding(end = 8.dp)
        )
        CurrencyText(
            amount = amount,
            color = color,
            fontSize = if (isBold) 14 else 12,
            fontWeight = if (isBold) FontWeight.Bold else FontWeight.Medium
        )
    }
}

@Composable
fun AiAssistantTab(
    summary: DashboardSummary,
    aiEngine: AiAssistantEngine
) {
    val coroutineScope = rememberCoroutineScope()
    var userQuery by remember { mutableStateOf("") }
    val messages = remember {
        mutableStateListOf(
            AiMessage(
                isUser = false,
                text = "Welcome to SalZa Stone AI Assistant! I am connected to your live double-entry books. Ask me about your profits, receivables, payables, stock in yard, or cash accounts."
            )
        )
    }

    val samplePrompts = listOf(
        "How much profit did we make?",
        "Show supplier payables & pending blocks",
        "Show pending customer receivables",
        "What are our operating expenses?",
        "How much cash and bank balance do we have?",
        "How much stock is available?",
        "Show complete financial summary"
    )

    Column(modifier = Modifier.fillMaxSize()) {
        // Quick Chips
        Text(text = "Quick Queries", color = TextMuted, fontSize = 11.sp)
        Spacer(modifier = Modifier.height(4.dp))
        LazyRow(
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            modifier = Modifier.fillMaxWidth()
        ) {
            items(samplePrompts) { prompt ->
                Box(
                    modifier = Modifier
                        .clip(RoundedCornerShape(8.dp))
                        .background(SurfaceCard)
                        .clickable {
                            messages.add(AiMessage(isUser = true, text = prompt))
                            coroutineScope.launch {
                                val reply = aiEngine.processQuery(prompt, summary)
                                messages.add(AiMessage(isUser = false, text = reply))
                            }
                        }
                        .padding(horizontal = 10.dp, vertical = 6.dp)
                ) {
                    Text(text = prompt, color = GoldLight, fontSize = 11.sp)
                }
            }
        }

        Spacer(modifier = Modifier.height(10.dp))

        // Message List
        LazyColumn(
            modifier = Modifier
                .weight(1f)
                .fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            items(messages) { msg ->
                val alignEnd = msg.isUser
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = if (alignEnd) Arrangement.End else Arrangement.Start
                ) {
                    Card(
                        modifier = Modifier.fillMaxWidth(0.9f),
                        shape = RoundedCornerShape(12.dp),
                        colors = CardDefaults.cardColors(
                            containerColor = if (msg.isUser) GoldDark.copy(alpha = 0.4f) else SurfaceCard
                        ),
                        border = CardDefaults.outlinedCardBorder().copy(
                            brush = androidx.compose.ui.graphics.SolidColor(if (msg.isUser) GoldPrimary else BorderSubtle)
                        )
                    ) {
                        Column(modifier = Modifier.padding(12.dp)) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(
                                    imageVector = if (msg.isUser) Icons.Default.TrendingUp else Icons.Default.AutoAwesome,
                                    contentDescription = null,
                                    tint = GoldPrimary,
                                    modifier = Modifier.size(16.dp)
                                )
                                Spacer(modifier = Modifier.width(6.dp))
                                Text(
                                    text = if (msg.isUser) "You" else "SalZa Stone AI",
                                    color = GoldPrimary,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = msg.text,
                                color = TextPrimary,
                                fontSize = 13.sp,
                                lineHeight = 18.sp
                            )
                        }
                    }
                }
            }
        }

        Spacer(modifier = Modifier.height(8.dp))

        // Query Input Field
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 16.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            OutlinedTextField(
                value = userQuery,
                onValueChange = { userQuery = it },
                placeholder = { Text("Ask anything about your business...", color = TextMuted) },
                modifier = Modifier
                    .weight(1f)
                    .testTag("ai_query_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GoldPrimary,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedContainerColor = SurfaceCard,
                    unfocusedContainerColor = SurfaceCard
                ),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.width(8.dp))

            IconButton(
                onClick = {
                    if (userQuery.isNotBlank()) {
                        val q = userQuery.trim()
                        userQuery = ""
                        messages.add(AiMessage(isUser = true, text = q))
                        coroutineScope.launch {
                            val reply = aiEngine.processQuery(q, summary)
                            messages.add(AiMessage(isUser = false, text = reply))
                        }
                    }
                },
                modifier = Modifier
                    .size(56.dp)
                    .clip(RoundedCornerShape(12.dp))
                    .background(GoldPrimary)
                    .testTag("ai_send_button")
            ) {
                Icon(Icons.Default.Send, contentDescription = "Send", tint = OnGoldAccent)
            }
        }
    }
}

@Composable
fun ExcelImportExportTab(
    summary: DashboardSummary,
    transactions: List<TransactionEntity> = emptyList(),
    onRunIntegrityAudit: suspend () -> IntegrityReport? = { null }
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()
    var verificationReport by remember { mutableStateOf<IntegrityReport?>(null) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp)
    ) {
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = GoldPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Live Database & Double-Entry Verification", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Audits every posted journal voucher, inventory block linkage, and debit/credit balance against the local SQLite database.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                val report = onRunIntegrityAudit()
                                verificationReport = report
                                val passed = report != null && report.isBalanced && report.issues.isEmpty()
                                val msg = if (passed) {
                                    "Books balanced (${report!!.transactionCount} transactions verified)"
                                } else {
                                    "Audit completed — see issues below"
                                }
                                Toast.makeText(context, msg, Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                    ) {
                        Text("Verify Live Double-Entry Books", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    verificationReport?.let { rep ->
                        Spacer(modifier = Modifier.height(10.dp))
                        val passed = rep.isBalanced && rep.issues.isEmpty()
                        Text(
                            text = if (passed) {
                                "Verified ${rep.accountCount} accounts across ${rep.transactionCount} transactions (${rep.rawBlockCount} blocks, ${rep.finishedSlabCount} slabs): Debits = Credits (Delta: Rs. ${String.format(Locale.US, "%.2f", rep.delta)})"
                            } else {
                                "Detected ${rep.issues.size} issue(s): ${rep.issues.take(3).joinToString("; ")}"
                            },
                            color = if (passed) ProfitGreen else LossRed,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }

        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, tint = SkyBlue)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Export Financial Statements & Transactions (CSV)", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Generates a full CSV extract of live KPIs and ${transactions.size} recorded transactions for Excel, accounting software, or archiving.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                            val sb = StringBuilder()
                            sb.appendLine("SalZa Stone ERP - Financial Summary")
                            sb.appendLine("Metric,Amount (PKR)")
                            sb.appendLine("Total Sales,${summary.totalSales}")
                            sb.appendLine("Finalized Purchases,${summary.totalPurchases}")
                            sb.appendLine("Operating Expenses,${summary.totalExpenses}")
                            sb.appendLine("Net Profit,${summary.netProfit}")
                            sb.appendLine("Cash & Bank Balance,${summary.cashInHand}")
                            sb.appendLine("Total Receivables,${summary.totalReceivables}")
                            sb.appendLine("Total Payables,${summary.totalPayables}")
                            sb.appendLine("Stock Value,${summary.rawBlockStockValue + summary.finishedSlabStockValue}")
                            sb.appendLine()
                            sb.appendLine("ID,Date,Type,Party,Block,Stone Color,Amount,Paid,Status,Purchase Status,Reversed,Description")
                            transactions.forEach { t ->
                                val cleanParty = (t.partyName ?: "").replace(",", " ")
                                val cleanDesc = t.description.replace(",", " ")
                                sb.appendLine("${t.id},${t.dateString},${t.type},$cleanParty,${t.blockNumber ?: ""},${t.stoneColor ?: ""},${t.amount},${t.paidAmount ?: 0.0},${t.paymentStatus ?: ""},${t.purchaseStatus},${t.isReversed},$cleanDesc")
                            }
                            clipboard.setPrimaryClip(ClipData.newPlainText("SalZa CSV Export", sb.toString()))
                            Toast.makeText(context, "Exported summary & ${transactions.size} transactions as CSV to clipboard", Toast.LENGTH_LONG).show()
                        },
                        modifier = Modifier.fillMaxWidth().height(48.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SkyBlue)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Export Summary & Ledger CSV", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }
                }
            }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }
}

@Composable
fun IndustrialQaAndBackupsTab(
    currentRole: UserRole,
    onRoleSelected: (UserRole) -> Unit,
    onRunIntegrityAudit: suspend () -> IntegrityReport?,
    onCreateBackup: suspend () -> File?,
    onGetBackups: () -> List<BackupFileInfo>,
    onExportBackupJson: suspend () -> String,
    onPrepareCompleteBackupPayload: suspend () -> CompleteBackupExportPayload? = { null },
    onExportBackupToDownloadsMediaStore: suspend (CompleteBackupExportPayload) -> Result<DownloadsExportResult> = {
        Result.failure(UnsupportedOperationException("Downloads export not configured"))
    },
    onWriteBackupToSafUri: suspend (Uri, CompleteBackupExportPayload) -> Result<DownloadsExportResult> = { _, _ ->
        Result.failure(UnsupportedOperationException("SAF export not configured"))
    },
    onRestoreBackupJson: suspend (String) -> Result<String>,
    onClearFinancialData: () -> Unit = {},
    auditLogs: List<AuditLogEntity>,
    reconciliationSummary: HistoricalReconciliationSummary? = null,
    onRunHistoricalReconciliation: suspend () -> HistoricalReconciliationSummary? = { null },
    currentThemeMode: AppThemeMode = AppThemeMode.DARK,
    onThemeModeSelected: (AppThemeMode) -> Unit = {},
    finishedSlabProductionMode: String = "DIMENSION",
    finishedSlabSaleMode: String = "DIMENSION",
    onFinishedSlabProductionModeSelected: (String) -> Unit = {},
    onFinishedSlabSaleModeSelected: (String) -> Unit = {},
    cloudMembership: CloudAuthManager.CloudMembershipResult? = null,
    inboundSyncState: FirestoreInboundSyncManager.InboundSyncState = FirestoreInboundSyncManager.InboundSyncState(),
    pendingSyncCount: Int = 0,
    exhaustedFailedSyncCount: Int = 0,
    conflictSyncCount: Int = 0,
    attentionSyncItems: List<SyncQueueEntity> = emptyList(),
    syncDiagnostics: Map<Long, SyncDiagnosticsStore.SyncDiagnosticRecord> = emptyMap(),
    isOutboundSyncing: Boolean = false,
    lastOutboundSyncResult: SalzaSyncWorker.OutboundSyncResult? = null,
    outboundSyncStatusMessage: String? = null,
    onRefreshCloudSync: () -> Unit = {},
    onTriggerOutboundSync: () -> Unit = {},
    onRetryAllConflicts: () -> Unit = {},
    onRetrySingleConflict: (SyncQueueEntity, Boolean) -> Unit = { _, _ -> },
    onAcceptCloudConflict: (SyncQueueEntity) -> Unit = {},
    onAcceptAllCloudConflicts: () -> Unit = {},
    onSignOutCloud: () -> Unit = {},
    migrationDryRunReport: CloudMigrationDryRunEngine.MigrationDryRunReport? = null,
    migrationDiffManifest: CloudMigrationScript.PreMigrationDiffManifest? = null,
    migrationCheckpoint: CloudMigrationScript.MigrationCheckpoint? = null,
    migrationExecutionResult: CloudMigrationScript.LiveMigrationResult? = null,
    isRunningMigration: Boolean = false,
    migrationStatusMessage: String? = null,
    onRunMigrationDryRun: () -> Unit = {},
    onCompareCloudMigration: () -> Unit = {},
    onExecuteGuardedMigration: () -> Unit = {}
) {
    val context = LocalContext.current
    val coroutineScope = rememberCoroutineScope()

    var integrityReport by remember { mutableStateOf<IntegrityReport?>(null) }
    var isCheckingIntegrity by remember { mutableStateOf(false) }

    var activeReconciliation by remember(reconciliationSummary) { mutableStateOf(reconciliationSummary) }
    var isRunningReconciliation by remember { mutableStateOf(false) }

    var backupStatusMessage by remember { mutableStateOf<String?>(null) }
    var backupStatusIsError by remember { mutableStateOf(false) }
    var isExportingToDownloads by remember { mutableStateOf(false) }
    var pendingSafPayload by remember { mutableStateOf<CompleteBackupExportPayload?>(null) }
    var savedBackups by remember { mutableStateOf(onGetBackups()) }

    val safCreateDocumentLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.CreateDocument("application/json")
    ) { uri: Uri? ->
        val payload = pendingSafPayload
        pendingSafPayload = null
        if (uri == null || payload == null) {
            isExportingToDownloads = false
            return@rememberLauncherForActivityResult
        }
        coroutineScope.launch {
            val res = onWriteBackupToSafUri(uri, payload)
            isExportingToDownloads = false
            res.onSuccess { exported ->
                backupStatusIsError = false
                backupStatusMessage = "✓ Exported verified backup: ${exported.fileName} (${exported.sizeBytes / 1024} KB, ${exported.totalRecords} records parsed & verified)"
                Toast.makeText(
                    context,
                    "Exported & verified: ${exported.fileName}",
                    Toast.LENGTH_LONG
                ).show()
            }.onFailure { err ->
                backupStatusIsError = true
                backupStatusMessage = "Export verification failed: ${err.message}"
                Toast.makeText(context, "Backup export failed: ${err.message}", Toast.LENGTH_LONG).show()
            }
        }
    }

    var showRestoreDialog by remember { mutableStateOf(false) }
    var restoreJsonInput by remember { mutableStateOf("") }
    var restoreError by remember { mutableStateOf<String?>(null) }

    var showClearConfirmationDialog by remember { mutableStateOf(false) }
    var isFinancialDataCleared by remember { mutableStateOf(false) }
    var showSyncConflictsDialog by remember { mutableStateOf(false) }

    var settingsSearchQuery by remember { mutableStateOf("") }
    var expandedCategories by remember { mutableStateOf(buildDefaultExpandedSettingsState()) }

    val isSearchActive = settingsSearchQuery.isNotBlank()
    val filteredCategories = remember(settingsSearchQuery) {
        filterSettingsCategories(settingsSearchQuery)
    }
    val visibleCategoryIds = remember(filteredCategories) {
        filteredCategories.map { it.id }.toSet()
    }
    fun isCategoryExpanded(id: SettingsCategoryId): Boolean =
        isSearchActive || (expandedCategories[id] == true)
    val allCategoriesExpanded = SETTINGS_CATEGORIES.all { expandedCategories[it.id] == true }

    // Run integrity audit on initial launch
    LaunchedEffect(Unit) {
        integrityReport = onRunIntegrityAudit()
        if (activeReconciliation == null) {
            activeReconciliation = onRunHistoricalReconciliation()
        }
    }

    val appearanceDescriptor = SETTINGS_CATEGORIES.first { it.id == SettingsCategoryId.APPEARANCE }
    val workflowsDescriptor = SETTINGS_CATEGORIES.first { it.id == SettingsCategoryId.WORKFLOWS }
    val accountSyncDescriptor = SETTINGS_CATEGORIES.first { it.id == SettingsCategoryId.ACCOUNT_SYNC }
    val migrationDescriptor = SETTINGS_CATEGORIES.first { it.id == SettingsCategoryId.MIGRATION }
    val diagnosticsDescriptor = SETTINGS_CATEGORIES.first { it.id == SettingsCategoryId.DIAGNOSTICS }

    val totalSyncAttentionCount = maxOf(attentionSyncItems.size, conflictSyncCount + exhaustedFailedSyncCount)
    val roleShortLabel = when (currentRole) {
        UserRole.OWNER -> "Owner"
        UserRole.ACCOUNTANT -> "Accountant"
        UserRole.YARD_MANAGER -> "Yard Mgr"
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .testTag("qa_backups_lazy_column"),
        contentPadding = PaddingValues(bottom = 96.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        item(key = "settings_search_toolbar") {
            SettingsSearchAndControlsBar(
                searchQuery = settingsSearchQuery,
                onSearchQueryChange = { settingsSearchQuery = it },
                visibleCount = filteredCategories.size,
                totalCount = SETTINGS_CATEGORIES.size,
                allExpanded = allCategoriesExpanded,
                onExpandAll = { expandedCategories = setAllSettingsExpanded(true) },
                onCollapseAll = { expandedCategories = setAllSettingsExpanded(false) }
            )
        }

        if (filteredCategories.isEmpty()) {
            item(key = "settings_empty_search") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_empty_search_card"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                ) {
                    Column(
                        modifier = Modifier.padding(18.dp),
                        horizontalAlignment = Alignment.CenterHorizontally
                    ) {
                        Text(
                            text = "No matching settings found for \"${settingsSearchQuery.trim()}\"",
                            color = TextPrimary,
                            fontSize = 14.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Spacer(modifier = Modifier.padding(top = 4.dp))
                        Text(
                            text = "Try searching for theme, aggregate, sync, backup, integrity, or reset.",
                            color = TextSecondary,
                            fontSize = 12.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedButton(
                            onClick = { settingsSearchQuery = "" },
                            modifier = Modifier.heightIn(min = 48.dp)
                        ) {
                            Text("Clear Search", color = GoldPrimary, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }

        // CATEGORY 1: Appearance & Security Profile
        if (SettingsCategoryId.APPEARANCE in visibleCategoryIds) {
            item(key = "header_appearance") {
                SettingsAccordionCategoryHeader(
                    descriptor = appearanceDescriptor,
                    expanded = isCategoryExpanded(SettingsCategoryId.APPEARANCE),
                    statusBadgeText = "${currentThemeMode.name} • $roleShortLabel",
                    statusBadgeColor = GoldPrimary,
                    onToggle = {
                        expandedCategories = expandedCategories.toMutableMap().apply {
                            this[SettingsCategoryId.APPEARANCE] = !(this[SettingsCategoryId.APPEARANCE] ?: true)
                        }
                    }
                )
            }
        }

        if (SettingsCategoryId.APPEARANCE in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.APPEARANCE)) {
            // 0. Appearance & Theme Settings Card
            item(key = "card_appearance_theme") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_theme_card"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                                Icon(Icons.Default.Palette, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Column {
                                    Text(
                                        text = "Appearance & Theme Settings",
                                        color = TextPrimary,
                                        fontSize = 14.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                    Text(
                                        text = "Saved automatically across app restarts",
                                        color = TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(GoldPrimary.copy(alpha = 0.16f))
                                    .padding(horizontal = 8.dp, vertical = 3.dp)
                            ) {
                                Text(
                                    text = currentThemeMode.name,
                                    color = GoldPrimary,
                                    fontSize = 10.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            AppThemeMode.entries.forEach { mode ->
                                val isSelected = currentThemeMode == mode
                                val icon = when (mode) {
                                    AppThemeMode.DARK -> Icons.Default.DarkMode
                                    AppThemeMode.LIGHT -> Icons.Default.LightMode
                                    AppThemeMode.SYSTEM -> Icons.Default.BrightnessAuto
                                }
                                val shortLabel = when (mode) {
                                    AppThemeMode.DARK -> "Dark"
                                    AppThemeMode.LIGHT -> "Light"
                                    AppThemeMode.SYSTEM -> "System"
                                }
                                Column(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 54.dp)
                                        .clip(RoundedCornerShape(10.dp))
                                        .background(if (isSelected) GoldPrimary.copy(alpha = 0.14f) else SurfaceElevated)
                                        .border(
                                            width = if (isSelected) 1.5.dp else 1.dp,
                                            color = if (isSelected) GoldPrimary else BorderSubtle,
                                            shape = RoundedCornerShape(10.dp)
                                        )
                                        .clickable {
                                            onThemeModeSelected(mode)
                                            Toast.makeText(context, "Theme set to ${mode.title}", Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(horizontal = 6.dp, vertical = 8.dp)
                                        .testTag("theme_option_${mode.name}"),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.Center
                                ) {
                                    Row(
                                        verticalAlignment = Alignment.CenterVertically,
                                        horizontalArrangement = Arrangement.Center
                                    ) {
                                        Icon(
                                            imageVector = icon,
                                            contentDescription = mode.title,
                                            tint = if (isSelected) GoldPrimary else TextSecondary,
                                            modifier = Modifier.size(16.dp)
                                        )
                                        Spacer(modifier = Modifier.width(4.dp))
                                        Text(
                                            text = shortLabel,
                                            color = if (isSelected) GoldPrimary else TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Text(
                                        text = if (isSelected) "Active" else "Tap",
                                        color = if (isSelected) GoldPrimary else TextMuted,
                                        fontSize = 9.sp,
                                        maxLines = 1
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // Role card (second item in APPEARANCE category, below Theme card so theme options stay at top)
        // Rendered immediately after workflows? Wait: keep Role inside APPEARANCE below Theme card!
        if (SettingsCategoryId.APPEARANCE in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.APPEARANCE)) {
            item(key = "card_role_profile") {
                val roleColor = when (currentRole) {
                    UserRole.OWNER -> GoldPrimary
                    UserRole.ACCOUNTANT -> SkyBlue
                    UserRole.YARD_MANAGER -> ProfitGreen
                }
                Card(
                    modifier = Modifier.fillMaxWidth(),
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
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                Icon(Icons.Default.CheckCircle, contentDescription = null, tint = GoldPrimary)
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Security Profile & Role", color = TextPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(roleColor.copy(alpha = 0.2f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = currentRole.title,
                                    color = roleColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = currentRole.description,
                            color = TextSecondary,
                            fontSize = 11.sp
                        )

                        Spacer(modifier = Modifier.height(10.dp))
                        Text("Switch Active Role Profile:", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            UserRole.values().forEach { role ->
                                val isSelected = role == currentRole
                                Box(
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(if (isSelected) GoldPrimary else SurfaceElevated)
                                        .clickable {
                                            onRoleSelected(role)
                                            Toast.makeText(context, "Switched to ${role.title}", Toast.LENGTH_SHORT).show()
                                        }
                                        .padding(horizontal = 4.dp, vertical = 8.dp),
                                    contentAlignment = Alignment.Center
                                ) {
                                    Text(
                                        text = role.name.replace("_", " "),
                                        color = if (isSelected) OnGoldAccent else TextPrimary,
                                        fontSize = 10.sp,
                                        fontWeight = FontWeight.Bold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }

        // CATEGORY 2: Production & Sales Workflows
        if (SettingsCategoryId.WORKFLOWS in visibleCategoryIds) {
            item(key = "header_workflows") {
                val prodShort = if (finishedSlabProductionMode == "AGGREGATE") "Agg" else "Dim"
                val saleShort = if (finishedSlabSaleMode == "AGGREGATE") "Agg" else "Dim"
                SettingsAccordionCategoryHeader(
                    descriptor = workflowsDescriptor,
                    expanded = isCategoryExpanded(SettingsCategoryId.WORKFLOWS),
                    statusBadgeText = "Prod: $prodShort • Sale: $saleShort",
                    statusBadgeColor = SkyBlue,
                    onToggle = {
                        expandedCategories = expandedCategories.toMutableMap().apply {
                            this[SettingsCategoryId.WORKFLOWS] = !(this[SettingsCategoryId.WORKFLOWS] ?: true)
                        }
                    }
                )
            }
        }

        if (SettingsCategoryId.WORKFLOWS in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.WORKFLOWS)) {
            item(key = "card_erp_modes") {
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("settings_erp_modes_card"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "ERP Operation Modes",
                                    color = TextPrimary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Select Production and Sale calculation modes independently",
                                    color = TextMuted,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Text("Finished Slab Production", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (finishedSlabProductionMode == "AGGREGATE") {
                                "Aggregate Mode: Select block, enter total pieces & total produced sqft directly"
                            } else {
                                "Dimension Mode: Enter each slab's length & standard width to auto-compute sqft"
                            },
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("DIMENSION" to "Dimension Mode", "AGGREGATE" to "Aggregate Sqft").forEach { (valKey, title) ->
                                val isSel = finishedSlabProductionMode == valKey
                                Button(
                                    onClick = {
                                        onFinishedSlabProductionModeSelected(valKey)
                                        Toast.makeText(
                                            context,
                                            "Slab Production Mode set to ${if (valKey == "AGGREGATE") "Aggregate Sqft" else "Dimension"}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("prod_mode_$valKey"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isSel) GoldPrimary else SurfaceElevated,
                                        contentColor = if (isSel) OnGoldAccent else TextPrimary
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(16.dp))

                        Text("Finished Slab Sale", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.SemiBold)
                        Text(
                            text = if (finishedSlabSaleMode == "AGGREGATE") {
                                "Aggregate Mode: Select finished stock lot(s) with + Add Line, enter sold sqft & rate/sqft"
                            } else {
                                "Existing Mode: Match slab widths & individual lengths from inventory"
                            },
                            color = TextSecondary,
                            fontSize = 11.sp
                        )
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            listOf("DIMENSION" to "Existing / Dimension", "AGGREGATE" to "Aggregate Sqft").forEach { (valKey, title) ->
                                val isSel = finishedSlabSaleMode == valKey
                                Button(
                                    onClick = {
                                        onFinishedSlabSaleModeSelected(valKey)
                                        Toast.makeText(
                                            context,
                                            "Slab Sale Mode set to ${if (valKey == "AGGREGATE") "Aggregate Sqft" else "Existing Dimension"}",
                                            Toast.LENGTH_SHORT
                                        ).show()
                                    },
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("sale_mode_$valKey"),
                                    colors = ButtonDefaults.buttonColors(
                                        containerColor = if (isSel) GoldPrimary else SurfaceElevated,
                                        contentColor = if (isSel) OnGoldAccent else TextPrimary
                                    ),
                                    shape = RoundedCornerShape(8.dp)
                                ) {
                                    Text(title, fontSize = 12.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                        }
                    }
                }
            }
        }

        // CATEGORY 3: Account & Cloud Sync
        if (SettingsCategoryId.ACCOUNT_SYNC in visibleCategoryIds) {
            item(key = "header_account_sync") {
                val syncBadgeText = when {
                    totalSyncAttentionCount > 0 -> "$totalSyncAttentionCount issue(s)"
                    pendingSyncCount > 0 -> "$pendingSyncCount pending"
                    inboundSyncState.isListening -> "LIVE"
                    cloudMembership?.isAuthorized == true -> "VERIFIED"
                    else -> "OFFLINE"
                }
                val syncBadgeColor = when {
                    totalSyncAttentionCount > 0 -> AmberPending
                    inboundSyncState.isListening -> ProfitGreen
                    cloudMembership?.isAuthorized == true -> SkyBlue
                    else -> AmberPending
                }
                SettingsAccordionCategoryHeader(
                    descriptor = accountSyncDescriptor,
                    expanded = isCategoryExpanded(SettingsCategoryId.ACCOUNT_SYNC),
                    statusBadgeText = syncBadgeText,
                    statusBadgeColor = syncBadgeColor,
                    onToggle = {
                        expandedCategories = expandedCategories.toMutableMap().apply {
                            this[SettingsCategoryId.ACCOUNT_SYNC] = !(this[SettingsCategoryId.ACCOUNT_SYNC] ?: false)
                        }
                    }
                )
            }
        }

        if (SettingsCategoryId.ACCOUNT_SYNC in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.ACCOUNT_SYNC)) {
            item(key = "card_cloud_sync") {
                var isSigningIn by remember { mutableStateOf(false) }
                var authErrorMsg by remember { mutableStateOf<String?>(null) }
                val membershipStatus = cloudMembership?.status ?: CloudAuthManager.MembershipStatus.UNAUTHENTICATED
                val isAuthorized = cloudMembership?.isAuthorized == true
                val isAdminAuthorized = cloudMembership?.isAdminAuthorized == true
                val isExpectedDb = cloudMembership?.isExpectedDatabase ?: true
                val syncActive = inboundSyncState.isListening
                val launchInteractiveGoogleSignIn = {
                    isSigningIn = true
                    authErrorMsg = null
                    val credentialManager = CredentialManager.create(context)
                    coroutineScope.launch {
                        when (val outcome = GoogleAuthHelper.signInInteractively(context, credentialManager)) {
                            is GoogleAuthHelper.AuthOutcome.SignedIn -> {
                                onRefreshCloudSync()
                            }
                            is GoogleAuthHelper.AuthOutcome.Cancelled,
                            GoogleAuthHelper.AuthOutcome.NoSavedSession -> {
                                // User cancelled; keep offline Room UI responsive
                            }
                            is GoogleAuthHelper.AuthOutcome.Failed -> {
                                authErrorMsg = outcome.message
                            }
                        }
                        isSigningIn = false
                    }
                }

                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("cloud_sync_auth_card"),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(
                        brush = androidx.compose.ui.graphics.SolidColor(
                            if (syncActive) ProfitGreen.copy(alpha = 0.6f) else BorderSubtle
                        )
                    )
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Cloud Organization Sync (${CloudAuthManager.TARGET_ORG_ID})",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = buildString {
                                    append("Membership: ${membershipStatus.name} • Inbound: ${inboundSyncState.status.name}")
                                    if (inboundSyncState.activeCollectionCount > 0) {
                                        append(" (${inboundSyncState.activeCollectionCount} streams)")
                                    }
                                },
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                            Text(
                                text = "Named DB: ...${CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID.takeLast(12)} (${if (isExpectedDb) "VERIFIED" else "MISMATCH"})",
                                color = if (isExpectedDb) TextMuted else LossRed,
                                fontSize = 10.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    when {
                                        syncActive -> ProfitGreen.copy(alpha = 0.2f)
                                        isAuthorized -> SkyBlue.copy(alpha = 0.2f)
                                        else -> AmberPending.copy(alpha = 0.2f)
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = when {
                                    syncActive && isAdminAuthorized -> "LIVE ADMIN"
                                    syncActive -> "LIVE"
                                    isAuthorized -> "VERIFIED"
                                    else -> "OFFLINE"
                                },
                                color = when {
                                    syncActive -> ProfitGreen
                                    isAuthorized -> SkyBlue
                                    else -> AmberPending
                                },
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = cloudMembership?.reason
                            ?: "Room v6 local database active. Sign in with an authorized Google account to enable two-way Firestore sync.",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )
                    if (!cloudMembership?.email.isNullOrBlank() || !cloudMembership?.uid.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val roleLabel = buildString {
                            append(cloudMembership?.role?.name ?: "UNASSIGNED")
                            if (cloudMembership?.isRootOwner == true) append(" (Root Owner)")
                        }
                        Text(
                            text = buildString {
                                append("Account: ${cloudMembership?.email ?: "—"} • Role: $roleLabel • Queue: $pendingSyncCount pending")
                                if (exhaustedFailedSyncCount > 0) {
                                    append(" • $exhaustedFailedSyncCount stalled")
                                }
                                append(" • Cloud Writes: ${if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) "ENABLED" else "READ-ONLY GUARDED"}")
                            },
                            color = GoldLight,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    } else {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(
                            text = buildString {
                                append("Offline Queue: $pendingSyncCount pending")
                                if (exhaustedFailedSyncCount > 0) {
                                    append(" • $exhaustedFailedSyncCount stalled")
                                }
                                append(" Room v6 change(s) • Cloud Writes: ${if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) "ENABLED" else "READ-ONLY GUARDED"}")
                            },
                            color = TextMuted,
                            fontSize = 11.sp
                        )
                    }
                    inboundSyncState.lastSyncedAtMs?.let { syncedAtMs ->
                        Spacer(modifier = Modifier.height(4.dp))
                        val formattedSyncedAt = remember(syncedAtMs) {
                            java.text.SimpleDateFormat("MMM dd, HH:mm:ss", java.util.Locale.US)
                                .format(java.util.Date(syncedAtMs))
                        }
                        Text(
                            text = "Last Cloud Sync: $formattedSyncedAt (${inboundSyncState.processedCount} applied, ${inboundSyncState.skippedDuplicateCount} unchanged)",
                            color = TextMuted,
                            fontSize = 10.sp
                        )
                    }
                    val totalAttentionCount = maxOf(attentionSyncItems.size, conflictSyncCount + exhaustedFailedSyncCount)
                    if (totalAttentionCount > 0 || inboundSyncState.skippedConflictCount > 0 || !inboundSyncState.lastConflictMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(AmberPending.copy(alpha = 0.12f))
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                        ) {
                            Text(
                                text = buildString {
                                    append("Conflict Protection Active: $conflictSyncCount outbound conflict(s)")
                                    if (exhaustedFailedSyncCount > 0) {
                                        append(", $exhaustedFailedSyncCount retry-stalled")
                                    }
                                    append(", ${inboundSyncState.skippedConflictCount} inbound guard skip(s) preserved safely in Room.")
                                },
                                color = AmberPending,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                            inboundSyncState.lastConflictMessage?.takeIf { it.isNotBlank() }?.let { guardNote ->
                                Spacer(modifier = Modifier.height(2.dp))
                                Text(
                                    text = guardNote,
                                    color = TextSecondary,
                                    fontSize = 10.sp
                                )
                            }
                        }
                    }
                    if (isOutboundSyncing || !outboundSyncStatusMessage.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(6.dp))
                        val res = lastOutboundSyncResult
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceDark)
                                .padding(horizontal = 10.dp, vertical = 8.dp)
                                .testTag("outbound_sync_status_message"),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            if (isOutboundSyncing) {
                                CircularProgressIndicator(
                                    modifier = Modifier.size(14.dp),
                                    color = SkyBlue,
                                    strokeWidth = 2.dp
                                )
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = outboundSyncStatusMessage ?: "Syncing queue...",
                                color = when {
                                    isOutboundSyncing -> SkyBlue
                                    res != null && (res.conflicts > 0 || res.failedPermanent > 0) -> AmberPending
                                    res != null && res.synced > 0 -> ProfitGreen
                                    else -> TextSecondary
                                },
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Medium
                            )
                        }
                    }
                    if (inboundSyncState.processedCount > 0 ||
                        !inboundSyncState.lastError.isNullOrBlank() ||
                        inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.ERROR ||
                        inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED
                    ) {
                        Spacer(modifier = Modifier.height(4.dp))
                        val hasTrueError = !inboundSyncState.lastError.isNullOrBlank() ||
                            inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.ERROR ||
                            inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED
                        val statusMsg = when {
                            !inboundSyncState.lastError.isNullOrBlank() -> inboundSyncState.lastError!!
                            inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.ERROR ->
                                "Inbound Firestore listener failed to start. Tap Verify & Sync to retry."
                            inboundSyncState.status == FirestoreInboundSyncManager.InboundSyncStatus.BLOCKED_UNAUTHORIZED ->
                                "Inbound listener blocked: missing Firestore permissions or ADMIN/MANAGER access."
                            else ->
                                "Synced ${inboundSyncState.processedCount} remote events (${inboundSyncState.skippedDuplicateCount} duplicates skipped)"
                        }
                        Text(
                            text = statusMsg,
                            color = if (hasTrueError) LossRed else ProfitGreen,
                            fontSize = 11.sp
                        )
                    }
                    if (!authErrorMsg.isNullOrBlank()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text(text = authErrorMsg!!, color = LossRed, fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    if (!isAuthorized && membershipStatus == CloudAuthManager.MembershipStatus.UNAUTHENTICATED) {
                        Button(
                            onClick = { launchInteractiveGoogleSignIn() },
                            enabled = !isSigningIn,
                            modifier = Modifier
                                .fillMaxWidth()
                                .heightIn(min = 48.dp)
                                .testTag("btn_google_sign_in"),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                        ) {
                            if (isSigningIn) {
                                CircularProgressIndicator(modifier = Modifier.size(18.dp), color = OnGoldAccent, strokeWidth = 2.dp)
                                Spacer(modifier = Modifier.width(8.dp))
                            }
                            Text(
                                text = if (isSigningIn) "Signing in..." else "Sign in with Google",
                                color = OnGoldAccent,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        }
                    } else if (!isAuthorized) {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                Button(
                                    onClick = { launchInteractiveGoogleSignIn() },
                                    enabled = !isSigningIn,
                                    modifier = Modifier
                                        .weight(1.2f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_switch_google_account"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                                ) {
                                    Text(
                                        text = if (isSigningIn) "Switching..." else "Switch Account",
                                        color = OnGoldAccent,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                OutlinedButton(
                                    onClick = onRefreshCloudSync,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_refresh_cloud_sync"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = "Retry Verify",
                                        color = GoldPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                            }
                            Row(modifier = Modifier.fillMaxWidth()) {
                                OutlinedButton(
                                    onClick = onSignOutCloud,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_cloud_sign_out"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 12.dp, vertical = 8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, LossRed.copy(alpha = 0.6f))
                                ) {
                                    Text("Sign Out", color = LossRed, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1)
                                }
                            }
                        }
                    } else {
                        Column(
                            modifier = Modifier.fillMaxWidth(),
                            verticalArrangement = Arrangement.spacedBy(8.dp)
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                OutlinedButton(
                                    onClick = onRefreshCloudSync,
                                    enabled = !isOutboundSyncing,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_refresh_cloud_sync"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = "Verify & Sync",
                                        color = GoldPrimary,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                }
                                Button(
                                    onClick = onTriggerOutboundSync,
                                    enabled = !isOutboundSyncing,
                                    modifier = Modifier
                                        .weight(1.15f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_queue_outbound_sync"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = SkyBlue)
                                ) {
                                    if (isOutboundSyncing) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            color = OnGoldAccent,
                                            strokeWidth = 2.dp
                                        )
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text(
                                            text = "Syncing...",
                                            color = OnGoldAccent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1
                                        )
                                    } else {
                                        Text(
                                            text = "Sync Queue ($pendingSyncCount)",
                                            color = OnGoldAccent,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp)
                            ) {
                                if (totalAttentionCount > 0) {
                                    OutlinedButton(
                                        onClick = { showSyncConflictsDialog = true },
                                        enabled = !isOutboundSyncing,
                                        modifier = Modifier
                                            .weight(1.25f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_inspect_sync_conflicts"),
                                        shape = RoundedCornerShape(10.dp),
                                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, AmberPending.copy(alpha = 0.8f))
                                    ) {
                                        Text(
                                            text = "Resolve Issues ($totalAttentionCount)",
                                            color = AmberPending,
                                            fontWeight = FontWeight.Bold,
                                            fontSize = 12.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                }
                                OutlinedButton(
                                    onClick = onSignOutCloud,
                                    modifier = Modifier
                                        .weight(1f)
                                        .heightIn(min = 48.dp)
                                        .testTag("btn_cloud_sign_out"),
                                    shape = RoundedCornerShape(10.dp),
                                    contentPadding = PaddingValues(horizontal = 10.dp, vertical = 8.dp),
                                    border = androidx.compose.foundation.BorderStroke(1.dp, LossRed.copy(alpha = 0.6f))
                                ) {
                                    Text(
                                        text = "Sign Out",
                                        color = LossRed,
                                        fontWeight = FontWeight.Bold,
                                        fontSize = 12.sp,
                                        maxLines = 1
                                    )
                                }
                                if (totalAttentionCount == 0) {
                                    Spacer(modifier = Modifier.weight(1f))
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // CATEGORY 4: Backup & Historical Migration
        if (SettingsCategoryId.MIGRATION in visibleCategoryIds) {
            item(key = "header_migration") {
                val migBadgeText = when {
                    backupStatusMessage != null -> "Exported"
                    migrationDiffManifest != null && migrationDiffManifest.totalPendingUploads > 0 -> "${migrationDiffManifest.totalPendingUploads} to upload"
                    savedBackups.isNotEmpty() -> "${savedBackups.size} snapshots"
                    SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED -> "Ready"
                    else -> "Guarded"
                }
                val migBadgeColor = if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) ProfitGreen else GoldPrimary
                SettingsAccordionCategoryHeader(
                    descriptor = migrationDescriptor,
                    expanded = isCategoryExpanded(SettingsCategoryId.MIGRATION),
                    statusBadgeText = migBadgeText,
                    statusBadgeColor = migBadgeColor,
                    onToggle = {
                        expandedCategories = expandedCategories.toMutableMap().apply {
                            this[SettingsCategoryId.MIGRATION] = !(this[SettingsCategoryId.MIGRATION] ?: false)
                        }
                    }
                )
            }
        }

        // 1c. Historical Room v6 -> Firestore Migration & Diff Control Card
        if (SettingsCategoryId.MIGRATION in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.MIGRATION)) {
        item(key = "card_historical_migration") {
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("cloud_migration_card"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = "Historical Data Migration (Room v6 -> Cloud)",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold
                            )
                            Text(
                                text = "Deterministic IDs • Checkpoint Resume • Zero Overwrites",
                                color = TextSecondary,
                                fontSize = 11.sp
                            )
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(
                                    if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) {
                                        ProfitGreen.copy(alpha = 0.2f)
                                    } else {
                                        AmberPending.copy(alpha = 0.2f)
                                    }
                                )
                                .padding(horizontal = 8.dp, vertical = 4.dp)
                        ) {
                            Text(
                                text = if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) "LIVE ENABLED" else "WRITE GUARDED",
                                color = if (SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) ProfitGreen else AmberPending,
                                fontSize = 10.sp,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Reads live Room v6 tables directly, consolidates duplicate stone colors (e.g. Red Fantasy / Ocean Green), and verifies remote state before committing ADMIN batches.",
                        color = TextSecondary,
                        fontSize = 11.sp
                    )

                    migrationDryRunReport?.let { rep ->
                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(8.dp))
                                .background(SurfaceDark)
                                .padding(10.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column {
                                Text("Room Records", color = TextMuted, fontSize = 10.sp)
                                Text("${rep.totalSourceRecords}", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Column {
                                Text("Firestore Docs", color = TextMuted, fontSize = 10.sp)
                                Text("${rep.totalProjectedFirestoreDocs}", color = GoldPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.End) {
                                Text("Colors Merged", color = TextMuted, fontSize = 10.sp)
                                Text("${rep.duplicateStoneColorsMerged}", color = ProfitGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold)
                            }
                        }
                    }

                    migrationDiffManifest?.let { diff ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Remote Diff: ${diff.totalRemoteExisting} already in Firestore • ${diff.totalPendingUploads} pending upload",
                            color = SkyBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }

                    migrationCheckpoint?.let { cp ->
                        if (cp.completedBatchIds.isNotEmpty() || cp.appliedDocumentPaths.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Text(
                                text = "Checkpoint: ${cp.completedBatchIds.size} batches • ${cp.appliedDocumentPaths.size} doc paths recorded",
                                color = TextMuted,
                                fontSize = 10.sp
                            )
                        }
                    }

                    migrationStatusMessage?.let { msg ->
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = msg,
                            color = if (migrationExecutionResult?.blockedByGuardOrAuth == true) AmberPending else GoldLight,
                            fontSize = 11.sp
                        )
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onRunMigrationDryRun,
                            enabled = !isRunningMigration,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_analyze_migration"),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.6f))
                        ) {
                            Text("Analyze Room v6", color = GoldPrimary, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                        }
                        OutlinedButton(
                            onClick = onCompareCloudMigration,
                            enabled = !isRunningMigration,
                            modifier = Modifier
                                .weight(1f)
                                .height(48.dp)
                                .testTag("btn_compare_remote_migration"),
                            shape = RoundedCornerShape(10.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, SkyBlue.copy(alpha = 0.6f))
                        ) {
                            Text("Compare Remote", color = SkyBlue, fontWeight = FontWeight.Bold, fontSize = 11.sp, maxLines = 1)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = onExecuteGuardedMigration,
                        enabled = !isRunningMigration && cloudMembership?.role == CloudAuthManager.UserRole.ADMIN,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("btn_execute_live_migration"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated)
                    ) {
                        if (isRunningMigration) {
                            CircularProgressIndicator(modifier = Modifier.size(16.dp), color = GoldPrimary, strokeWidth = 2.dp)
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text(
                            text = when {
                                isRunningMigration -> "Processing Migration..."
                                cloudMembership?.role != CloudAuthManager.UserRole.ADMIN -> "Live Migration Requires ADMIN Sign-In"
                                !SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED -> "Run Guarded Live Migration (Write Guard Active)"
                                else -> "Execute Live Room v6 -> Cloud Migration"
                            },
                            color = GoldPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
        }

        // 3. Database Backup & Disaster Recovery Card (inside Backup & Historical Migration category)
        if (SettingsCategoryId.MIGRATION in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.MIGRATION)) {
        item(key = "card_database_backup_restore") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.FileDownload, contentDescription = null, tint = GoldPrimary)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Automated Database Backup & Restore", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Export and snapshot the entire SalZa Stone database (Accounts, Invoices, Transactions, Blocks, Slabs, and Journals) to persistent storage.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Button(
                            onClick = {
                                coroutineScope.launch {
                                    val file = onCreateBackup()
                                    if (file != null) {
                                        savedBackups = onGetBackups()
                                        backupStatusIsError = false
                                        backupStatusMessage = "✓ Created backup snapshot: ${file.name} (${file.length() / 1024} KB)"
                                        Toast.makeText(context, "Backup snapshot created successfully", Toast.LENGTH_SHORT).show()
                                    }
                                }
                            },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                        ) {
                            Text("Create Backup", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }

                        Button(
                            onClick = {
                                coroutineScope.launch {
                                    val json = onExportBackupJson()
                                    val clipboard = context.getSystemService(Context.CLIPBOARD_SERVICE) as ClipboardManager
                                    clipboard.setPrimaryClip(ClipData.newPlainText("SalZa Database Backup", json))
                                    Toast.makeText(context, "Full Backup JSON copied to clipboard (${json.length / 1024} KB)", Toast.LENGTH_LONG).show()
                                }
                            },
                            modifier = Modifier.weight(1f).height(44.dp),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated)
                        ) {
                            Icon(Icons.Default.ContentCopy, contentDescription = null, tint = GoldLight, modifier = Modifier.size(14.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("Copy JSON", color = GoldLight, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))

                    OutlinedButton(
                        onClick = {
                            if (isExportingToDownloads) return@OutlinedButton
                            isExportingToDownloads = true
                            coroutineScope.launch {
                                try {
                                    val payload = onPrepareCompleteBackupPayload()
                                    if (payload == null) {
                                        isExportingToDownloads = false
                                        backupStatusIsError = true
                                        backupStatusMessage = "Failed to generate complete Room database backup."
                                        Toast.makeText(context, "Backup generation failed", Toast.LENGTH_LONG).show()
                                        return@launch
                                    }

                                    // Prefer MediaStore.Downloads directly on Android 10+; fall back cleanly to SAF CreateDocument on older Android or restricted storage
                                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                                        val mediaResult = onExportBackupToDownloadsMediaStore(payload)
                                        if (mediaResult.isSuccess) {
                                            val exported = mediaResult.getOrThrow()
                                            isExportingToDownloads = false
                                            backupStatusIsError = false
                                            backupStatusMessage = "✓ Exported to Downloads: ${exported.fileName} (${exported.sizeBytes / 1024} KB, ${exported.totalRecords} records parsed & verified)"
                                            Toast.makeText(
                                                context,
                                                "Saved to Downloads: ${exported.fileName}",
                                                Toast.LENGTH_LONG
                                            ).show()
                                            return@launch
                                        }
                                    }

                                    // Storage Access Framework fallback
                                    pendingSafPayload = payload
                                    safCreateDocumentLauncher.launch(payload.suggestedFileName)
                                } catch (e: Exception) {
                                    isExportingToDownloads = false
                                    backupStatusIsError = true
                                    backupStatusMessage = "Export failed: ${e.message}"
                                    Toast.makeText(context, "Export failed: ${e.message}", Toast.LENGTH_LONG).show()
                                }
                            }
                        },
                        enabled = !isExportingToDownloads,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("export_backup_json_downloads_button"),
                        shape = RoundedCornerShape(10.dp),
                        border = androidx.compose.foundation.BorderStroke(1.dp, GoldPrimary.copy(alpha = 0.7f)),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary)
                    ) {
                        if (isExportingToDownloads) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(16.dp),
                                color = GoldPrimary,
                                strokeWidth = 2.dp
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Exporting & Verifying JSON...",
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp
                            )
                        } else {
                            Icon(Icons.Default.Download, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text(
                                text = "Export Backup JSON to Downloads",
                                color = GoldPrimary,
                                fontWeight = FontWeight.Bold,
                                fontSize = 12.sp,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    if (backupStatusMessage != null) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = backupStatusMessage!!,
                            color = if (backupStatusIsError) LossRed else ProfitGreen,
                            fontSize = 11.sp,
                            modifier = Modifier.testTag("backup_export_status_message")
                        )
                    }

                    Spacer(modifier = Modifier.height(12.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Text("Saved Local Snapshots (${savedBackups.size}):", color = TextMuted, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                        Text(
                            text = "+ Paste / Restore JSON",
                            color = SkyBlue,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Bold,
                            modifier = Modifier.clickable { showRestoreDialog = true }
                        )
                    }

                    if (savedBackups.isEmpty()) {
                        Spacer(modifier = Modifier.height(4.dp))
                        Text("No backup snapshots created yet. Tap 'Create Backup' to make one.", color = TextMuted, fontSize = 11.sp)
                    } else {
                        Spacer(modifier = Modifier.height(6.dp))
                        savedBackups.take(5).forEach { bFile ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceDark)
                                    .padding(horizontal = 10.dp, vertical = 6.dp),
                                horizontalArrangement = Arrangement.SpaceBetween,
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(bFile.fileName, color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium, maxLines = 1)
                                    Text("${bFile.formattedDate} • ${bFile.sizeBytes / 1024} KB", color = TextSecondary, fontSize = 10.sp)
                                }
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(SkyBlue.copy(alpha = 0.2f))
                                        .clickable {
                                            coroutineScope.launch {
                                                try {
                                                    val content = File(bFile.filePath).readText()
                                                    val res = onRestoreBackupJson(content)
                                                    if (res.isSuccess) {
                                                        integrityReport = onRunIntegrityAudit()
                                                        Toast.makeText(context, "Restored snapshot ${bFile.fileName}", Toast.LENGTH_SHORT).show()
                                                    } else {
                                                        Toast.makeText(context, "Restore failed: ${res.exceptionOrNull()?.message}", Toast.LENGTH_LONG).show()
                                                    }
                                                } catch (e: Exception) {
                                                    Toast.makeText(context, "Error reading backup file", Toast.LENGTH_SHORT).show()
                                                }
                                            }
                                        }
                                        .padding(horizontal = 8.dp, vertical = 4.dp)
                                ) {
                                    Text("Restore", color = SkyBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // CATEGORY 5: Integrity, Audit & System Reset
        if (SettingsCategoryId.DIAGNOSTICS in visibleCategoryIds) {
            item(key = "header_diagnostics") {
                val diagBalanced = integrityReport?.isBalanced ?: true
                val pendingReconIssues = activeReconciliation?.failedPendingBlocksCount ?: 0
                val diagBadgeText = when {
                    !diagBalanced || pendingReconIssues > 0 -> "Attention"
                    integrityReport != null -> "Balanced"
                    else -> "${auditLogs.size} logs"
                }
                val diagBadgeColor = if (!diagBalanced || pendingReconIssues > 0) LossRed else ProfitGreen
                SettingsAccordionCategoryHeader(
                    descriptor = diagnosticsDescriptor,
                    expanded = isCategoryExpanded(SettingsCategoryId.DIAGNOSTICS),
                    statusBadgeText = diagBadgeText,
                    statusBadgeColor = diagBadgeColor,
                    onToggle = {
                        expandedCategories = expandedCategories.toMutableMap().apply {
                            this[SettingsCategoryId.DIAGNOSTICS] = !(this[SettingsCategoryId.DIAGNOSTICS] ?: false)
                        }
                    }
                )
            }
        }

        // 2. Mathematical Double-Entry Integrity Checker Card
        if (SettingsCategoryId.DIAGNOSTICS in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.DIAGNOSTICS)) {
        item(key = "card_double_entry_integrity") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(
                    brush = androidx.compose.ui.graphics.SolidColor(
                        if (integrityReport?.isBalanced == true) ProfitGreen.copy(alpha = 0.6f) else BorderSubtle
                    )
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f).padding(end = 8.dp)
                        ) {
                            Icon(Icons.Default.Balance, contentDescription = null, tint = GoldPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Double-Entry Mathematical Integrity",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        if (integrityReport != null) {
                            val balanced = integrityReport!!.isBalanced
                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(6.dp))
                                    .background(if (balanced) ProfitGreen.copy(alpha = 0.2f) else LossRed.copy(alpha = 0.2f))
                                    .padding(horizontal = 8.dp, vertical = 4.dp)
                            ) {
                                Text(
                                    text = if (balanced) "✓ 100% BALANCED" else "⚠ VARIANCE DETECTED",
                                    color = if (balanced) ProfitGreen else LossRed,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold,
                                    maxLines = 1
                                )
                            }
                        }
                    }

                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        text = "Real-time ledger audit verifying Σ Debits = Σ Credits across all journals, ensuring non-negative block & slab stock, and reconciling cash accounts.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    if (integrityReport != null) {
                        val report = integrityReport!!
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceDark)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text("Total Debits", color = TextMuted, fontSize = 11.sp)
                                CurrencyText(amount = report.totalDebits, color = SkyBlue, fontSize = 13, fontWeight = FontWeight.Bold)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.CenterHorizontally
                            ) {
                                Text("Total Credits", color = TextMuted, fontSize = 11.sp)
                                CurrencyText(amount = report.totalCredits, color = SkyBlue, fontSize = 13, fontWeight = FontWeight.Bold)
                            }
                            Column(
                                modifier = Modifier.weight(1f),
                                horizontalAlignment = Alignment.End
                            ) {
                                Text("Variance (Δ)", color = TextMuted, fontSize = 11.sp)
                                Text(
                                    text = if (report.delta < 0.01) "Rs. 0.00 (Zero)" else "Rs. ${"%.2f".format(report.delta)}",
                                    color = if (report.delta < 0.01) ProfitGreen else LossRed,
                                    fontSize = 13.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Text("Accounts: ${report.accountCount} | Txns: ${report.transactionCount}", color = TextSecondary, fontSize = 11.sp)
                            Text("Blocks: ${report.rawBlockCount} | Slabs: ${report.finishedSlabCount}", color = TextSecondary, fontSize = 11.sp)
                        }

                        if (report.issues.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("Anomalies Found:", color = LossRed, fontSize = 12.sp, fontWeight = FontWeight.Bold)
                            report.issues.forEach { issue ->
                                Text("• $issue", color = LossRed, fontSize = 11.sp)
                            }
                        } else {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text("✓ Zero variance. All ledgers, stock, and journals perfectly balanced.", color = ProfitGreen, fontSize = 11.sp)
                        }
                    }

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isCheckingIntegrity = true
                                integrityReport = onRunIntegrityAudit()
                                isCheckingIntegrity = false
                                Toast.makeText(context, "Integrity audit completed", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier.fillMaxWidth(),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        enabled = !isCheckingIntegrity
                    ) {
                        Icon(Icons.Default.CheckCircle, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = if (isCheckingIntegrity) "Auditing All Ledgers..." else "Run Deep Audit & Verify Balance",
                            color = OnGoldAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 13.sp
                        )
                    }
                }
            }
        }
        }

        // 2b. Historical Pending-Rate Inventory Reconciliation Verification Report Card
        if (SettingsCategoryId.DIAGNOSTICS in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.DIAGNOSTICS)) {
        item(key = "card_pending_rate_reconciliation") {
            val rec = activeReconciliation
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("pending_rate_reconciliation_card"),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(
                    brush = androidx.compose.ui.graphics.SolidColor(
                        if ((rec?.failedPendingBlocksCount ?: 0) > 0) AmberPending.copy(alpha = 0.7f) else BorderSubtle
                    )
                )
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.weight(1f)) {
                            Icon(Icons.Default.CheckCircle, contentDescription = null, tint = GoldPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text(
                                text = "Historical Pending-Rate Reconciliation",
                                color = TextPrimary,
                                fontSize = 15.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Verifies older Pending Rate Purchase transactions are safely linked to Block Inventory without creating duplicates or supplier payables.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))
                    if (rec != null) {
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(10.dp))
                                .background(SurfaceDark)
                                .padding(12.dp),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                Text("Found", color = TextMuted, fontSize = 11.sp)
                                Text("${rec.missingPendingBlocksFound}", color = AmberPending, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                Text("Restored", color = TextMuted, fontSize = 11.sp)
                                Text("${rec.restoredPendingBlocksCount}", color = ProfitGreen, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                Text("Skipped", color = TextMuted, fontSize = 11.sp)
                                Text("${rec.skippedPendingBlocksCount}", color = SkyBlue, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                            }
                            Column(horizontalAlignment = Alignment.CenterHorizontally, modifier = Modifier.weight(1f)) {
                                Text("Failed", color = TextMuted, fontSize = 11.sp)
                                Text(
                                    text = "${rec.failedPendingBlocksCount}",
                                    color = if (rec.failedPendingBlocksCount > 0) LossRed else TextSecondary,
                                    fontSize = 15.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        if (rec.pendingReconciliationItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(8.dp))
                            rec.pendingReconciliationItems.take(12).forEach { item ->
                                val statusColor = when (item.status) {
                                    "RESTORED" -> ProfitGreen
                                    "FAILED" -> LossRed
                                    else -> SkyBlue
                                }
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 3.dp)
                                        .clip(RoundedCornerShape(8.dp))
                                        .background(SurfaceDark)
                                        .padding(horizontal = 10.dp, vertical = 8.dp)
                                        .testTag("diag_item_${item.transactionId}"),
                                    verticalAlignment = Alignment.Top
                                ) {
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(statusColor.copy(alpha = 0.2f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(item.status, color = statusColor, fontSize = 9.sp, fontWeight = FontWeight.Bold)
                                    }
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                        Text(
                                            text = "Txn: ${item.transactionId} • Block #${item.blockNumber}",
                                            color = TextPrimary,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.SemiBold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = "RawBlock ID: ${item.rawBlockId ?: "(None)"} • Status: ${item.purchaseStatus} • Linkage: ${item.inventoryLinkage}",
                                            color = GoldLight,
                                            fontSize = 10.sp,
                                            fontWeight = FontWeight.Medium
                                        )
                                        if (item.visibilityFailureReason.isNotBlank()) {
                                            Text(
                                                text = "Diagnosis: ${item.visibilityFailureReason}",
                                                color = TextSecondary,
                                                fontSize = 10.sp
                                            )
                                        }
                                        Text(item.reason, color = TextMuted, fontSize = 10.sp)
                                    }
                                }
                            }
                        } else {
                            Spacer(modifier = Modifier.height(8.dp))
                            Text(
                                text = "✓ All pending-rate purchases are in sync with Block Inventory.",
                                color = ProfitGreen,
                                fontSize = 11.sp
                            )
                        }
                    }

                    Spacer(modifier = Modifier.height(10.dp))
                    Button(
                        onClick = {
                            coroutineScope.launch {
                                isRunningReconciliation = true
                                activeReconciliation = onRunHistoricalReconciliation()
                                integrityReport = onRunIntegrityAudit()
                                isRunningReconciliation = false
                                Toast.makeText(context, "Historical reconciliation verification completed", Toast.LENGTH_SHORT).show()
                            }
                        },
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("btn_run_pending_reconciliation"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated),
                        enabled = !isRunningReconciliation
                    ) {
                        Text(
                            text = if (isRunningReconciliation) "Verifying Historical Records..." else "Re-Verify Pending Rate Sync",
                            color = GoldPrimary,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp
                        )
                    }
                }
            }
        }
        }

        // 4. Industrial Audit Trail (Real-Time Logs)
        if (SettingsCategoryId.DIAGNOSTICS in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.DIAGNOSTICS)) {
        item(key = "card_operational_audit_trail") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = GoldPrimary)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Operational Audit Trail", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }

                        Text("${auditLogs.size} Events Logged", color = TextMuted, fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Immutable chronological record of transactions posted, reversed, blocks dispatched, slabs produced, and database operations.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(10.dp))

                    if (auditLogs.isEmpty()) {
                        Text("No operational events logged yet.", color = TextMuted, fontSize = 11.sp)
                    } else {
                        auditLogs.take(20).forEach { log ->
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(vertical = 4.dp)
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(SurfaceDark)
                                    .padding(horizontal = 10.dp, vertical = 8.dp),
                                verticalAlignment = Alignment.Top
                            ) {
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(4.dp))
                                        .background(
                                            when {
                                                log.action.contains("REVERSE") -> LossRed.copy(alpha = 0.2f)
                                                log.action.contains("BACKUP") || log.action.contains("RESTORE") -> SkyBlue.copy(alpha = 0.2f)
                                                else -> GoldPrimary.copy(alpha = 0.2f)
                                            }
                                        )
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text(
                                        text = log.action,
                                        color = when {
                                            log.action.contains("REVERSE") -> LossRed
                                            log.action.contains("BACKUP") || log.action.contains("RESTORE") -> SkyBlue
                                            else -> GoldPrimary
                                        },
                                        fontSize = 9.sp,
                                        fontWeight = FontWeight.Bold
                                    )
                                }

                                Spacer(modifier = Modifier.width(8.dp))

                                Column(modifier = Modifier.weight(1f)) {
                                    Text(text = log.details, color = TextPrimary, fontSize = 11.sp)
                                    Text(
                                        text = SimpleDateFormat("MMM dd, yyyy HH:mm:ss", Locale.US).format(Date(log.timestamp)),
                                        color = TextMuted,
                                        fontSize = 10.sp
                                    )
                                }
                            }
                        }
                    }
                }
            }
        }
        }

        // 5. Fresh Start / Clear Financial Records Card
        if (SettingsCategoryId.DIAGNOSTICS in visibleCategoryIds && isCategoryExpanded(SettingsCategoryId.DIAGNOSTICS)) {
        item(key = "card_system_reset") {
            Card(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(LossRed.copy(alpha = 0.5f)))
            ) {
                Column(modifier = Modifier.padding(16.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically
                    ) {
                        Row(
                            verticalAlignment = Alignment.CenterVertically,
                            modifier = Modifier.weight(1f)
                        ) {
                            Icon(Icons.Default.Delete, contentDescription = null, tint = LossRed)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Reset System (Brand-New Production Start)", color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.Bold)
                        }
                    }

                    Spacer(modifier = Modifier.height(6.dp))
                    Text(
                        text = "Reset all transactions, invoices, payments, journals, blocks, slabs, and non-system accounts. All financial balances start at zero with empty master data ready for fresh operations.",
                        color = TextSecondary,
                        fontSize = 12.sp
                    )

                    Spacer(modifier = Modifier.height(12.dp))

                    Button(
                        onClick = { showClearConfirmationDialog = true },
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = LossRed),
                        modifier = Modifier.fillMaxWidth().height(46.dp).testTag("btn_clear_financial_data")
                    ) {
                        Icon(Icons.Default.Delete, contentDescription = null, tint = androidx.compose.ui.graphics.Color.White)
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Reset to Zero (Clean System)", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                    }

                    if (isFinancialDataCleared) {
                        Spacer(modifier = Modifier.height(8.dp))
                        Text(
                            text = "All financial records and ledgers have been cleared successfully (0 balance).",
                            color = ProfitGreen,
                            fontSize = 11.sp,
                            fontWeight = FontWeight.Medium
                        )
                    }
                }
            }
        }
        }

        item { Spacer(modifier = Modifier.height(90.dp)) }
    }

    if (showClearConfirmationDialog) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showClearConfirmationDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.94f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(LossRed))
            ) {
                Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                    Text("Confirm System Reset (Brand-New Start)", color = LossRed, fontSize = 18.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(8.dp))
                    Text(
                        "Are you sure you want to perform a complete system reset?\n\nThis will permanently delete all transaction vouchers, invoices, payments, inventory (blocks and slabs), and journal entries. All accounts will return to zero balance.\n\nOnly the clean core system accounts will remain, ready for brand-new operations.",
                        color = TextSecondary,
                        fontSize = 13.sp
                    )
                    Spacer(modifier = Modifier.height(16.dp))
                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        OutlinedButton(
                            onClick = { showClearConfirmationDialog = false },
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Text("Cancel", color = TextSecondary)
                        }
                        Button(
                            onClick = {
                                onClearFinancialData()
                                showClearConfirmationDialog = false
                                isFinancialDataCleared = true
                                Toast.makeText(context, "All financial records cleared successfully", Toast.LENGTH_SHORT).show()
                            },
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = LossRed),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Text("Yes, Clear All", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold)
                        }
                    }
                }
            }
        }
    }

    if (showRestoreDialog) {
        androidx.compose.ui.window.Dialog(
            onDismissRequest = { showRestoreDialog = false },
            properties = DialogProperties(usePlatformDefaultWidth = false)
        ) {
            Card(
                modifier = Modifier
                    .fillMaxWidth(0.94f),
                shape = RoundedCornerShape(16.dp),
                colors = CardDefaults.cardColors(containerColor = SurfaceDark),
                border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary))
            ) {
                Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                    Text("Restore Database from JSON", color = TextPrimary, fontSize = 16.sp, fontWeight = FontWeight.Bold)
                    Spacer(modifier = Modifier.height(6.dp))
                    Text("Paste the full JSON backup payload below. This will replace existing tables with the backup contents.", color = TextSecondary, fontSize = 12.sp)

                    Spacer(modifier = Modifier.height(10.dp))

                    OutlinedTextField(
                        value = restoreJsonInput,
                        onValueChange = { restoreJsonInput = it },
                        placeholder = { Text("Paste JSON payload here...", color = TextMuted, fontSize = 11.sp) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(180.dp),
                        colors = OutlinedTextFieldDefaults.colors(
                            focusedBorderColor = GoldPrimary,
                            unfocusedBorderColor = BorderSubtle,
                            focusedTextColor = TextPrimary,
                            unfocusedTextColor = TextPrimary,
                            focusedContainerColor = SurfaceCard,
                            unfocusedContainerColor = SurfaceCard
                        ),
                        shape = RoundedCornerShape(12.dp)
                    )

                    if (restoreError != null) {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(text = restoreError!!, color = LossRed, fontSize = 11.sp)
                    }

                    Spacer(modifier = Modifier.height(14.dp))

                    Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                        Button(
                            onClick = { showRestoreDialog = false },
                            colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Text("Cancel", color = TextSecondary, fontSize = 12.sp)
                        }

                        Button(
                            onClick = {
                                if (restoreJsonInput.isBlank()) {
                                    restoreError = "Please paste JSON backup payload"
                                    return@Button
                                }
                                coroutineScope.launch {
                                    val res = onRestoreBackupJson(restoreJsonInput)
                                    if (res.isSuccess) {
                                        showRestoreDialog = false
                                        restoreJsonInput = ""
                                        restoreError = null
                                        integrityReport = onRunIntegrityAudit()
                                        savedBackups = onGetBackups()
                                        Toast.makeText(context, "Database restored successfully!", Toast.LENGTH_SHORT).show()
                                    } else {
                                        restoreError = res.exceptionOrNull()?.message ?: "Restore failed"
                                    }
                                }
                            },
                            colors = ButtonDefaults.buttonColors(containerColor = LossRed),
                            shape = RoundedCornerShape(10.dp),
                            modifier = Modifier.weight(1f).height(46.dp)
                        ) {
                            Text("Confirm & Restore", color = androidx.compose.ui.graphics.Color.White, fontWeight = FontWeight.Bold, fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                        }
                    }
                }
            }
        }
    }

    if (showSyncConflictsDialog) {
        SyncConflictsInspectorDialog(
            attentionSyncItems = attentionSyncItems,
            syncDiagnostics = syncDiagnostics,
            isOutboundSyncing = isOutboundSyncing,
            onRetrySingleConflict = onRetrySingleConflict,
            onAcceptCloudConflict = onAcceptCloudConflict,
            onRetryAllConflicts = onRetryAllConflicts,
            onAcceptAllCloudConflicts = onAcceptAllCloudConflicts,
            onDismiss = { showSyncConflictsDialog = false }
        )
    }
}

@Composable
private fun SyncConflictsInspectorDialog(
    attentionSyncItems: List<SyncQueueEntity>,
    syncDiagnostics: Map<Long, SyncDiagnosticsStore.SyncDiagnosticRecord>,
    isOutboundSyncing: Boolean,
    onRetrySingleConflict: (SyncQueueEntity, Boolean) -> Unit,
    onAcceptCloudConflict: (SyncQueueEntity) -> Unit,
    onRetryAllConflicts: () -> Unit,
    onAcceptAllCloudConflicts: () -> Unit,
    onDismiss: () -> Unit
) {
    androidx.compose.ui.window.Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Card(
            modifier = Modifier
                .fillMaxWidth(0.95f)
                .testTag("sync_conflicts_inspector_dialog"),
            shape = RoundedCornerShape(16.dp),
            colors = CardDefaults.cardColors(containerColor = SurfaceDark),
            border = CardDefaults.outlinedCardBorder().copy(
                brush = androidx.compose.ui.graphics.SolidColor(AmberPending.copy(alpha = 0.8f))
            )
        ) {
            Column(modifier = Modifier.padding(16.dp)) {
                Text(
                    text = "Sync Conflicts & Stalled Items (${attentionSyncItems.size})",
                    color = TextPrimary,
                    fontSize = 16.sp,
                    fontWeight = FontWeight.Bold
                )
                Spacer(modifier = Modifier.height(4.dp))
                Text(
                    text = "Local unsynced items are preserved safely whenever Cloud already has newer versions or rule-protected fields. Push Local as an update or accept the Cloud version.",
                    color = TextSecondary,
                    fontSize = 11.sp
                )
                Spacer(modifier = Modifier.height(10.dp))

                if (attentionSyncItems.isEmpty()) {
                    Box(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clip(RoundedCornerShape(10.dp))
                            .background(ProfitGreen.copy(alpha = 0.12f))
                            .padding(14.dp)
                    ) {
                        Text(
                            text = "All queued conflicts and stalled items are cleared.",
                            color = ProfitGreen,
                            fontSize = 12.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                    }
                } else {
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 360.dp),
                        verticalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        items(attentionSyncItems, key = { it.id }) { item ->
                            val diag = syncDiagnostics[item.id]
                            val badgeColor = when (item.status) {
                                "CONFLICT" -> AmberPending
                                "FAILED_PERMANENT" -> LossRed
                                else -> SkyBlue
                            }
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(SurfaceCard)
                                    .border(1.dp, BorderSubtle, RoundedCornerShape(10.dp))
                                    .padding(10.dp)
                                    .testTag("conflict_item_${item.id}")
                            ) {
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Text(
                                        text = "${item.entityType} • ${item.entityId}",
                                        color = TextPrimary,
                                        fontSize = 12.sp,
                                        fontWeight = FontWeight.Bold,
                                        modifier = Modifier.weight(1f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis
                                    )
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Box(
                                        modifier = Modifier
                                            .clip(RoundedCornerShape(4.dp))
                                            .background(badgeColor.copy(alpha = 0.18f))
                                            .padding(horizontal = 6.dp, vertical = 2.dp)
                                    ) {
                                        Text(
                                            text = "${item.status} (${item.operation})",
                                            color = badgeColor,
                                            fontSize = 9.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                    }
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = diag?.reason ?: "Requires attention after ${item.retryCount} attempt(s). Choose Push Local or Use Cloud.",
                                    color = if (item.status == "FAILED_PERMANENT") LossRed else AmberPending,
                                    fontSize = 11.sp
                                )
                                if (!diag?.localSummary.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "Local: ${diag?.localSummary}",
                                        color = TextSecondary,
                                        fontSize = 10.sp
                                    )
                                }
                                if (!diag?.remoteSummary.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.height(2.dp))
                                    Text(
                                        text = "Cloud: ${diag?.remoteSummary}",
                                        color = SkyBlue,
                                        fontSize = 10.sp
                                    )
                                }
                                Spacer(modifier = Modifier.height(8.dp))
                                Row(
                                    modifier = Modifier.fillMaxWidth(),
                                    horizontalArrangement = Arrangement.spacedBy(8.dp)
                                ) {
                                    OutlinedButton(
                                        onClick = { onAcceptCloudConflict(item) },
                                        enabled = !isOutboundSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_use_cloud_${item.id}"),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        border = androidx.compose.foundation.BorderStroke(1.dp, SkyBlue.copy(alpha = 0.6f))
                                    ) {
                                        Text(
                                            text = "Use Cloud",
                                            color = SkyBlue,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                    Button(
                                        onClick = { onRetrySingleConflict(item, true) },
                                        enabled = !isOutboundSyncing,
                                        modifier = Modifier
                                            .weight(1f)
                                            .heightIn(min = 48.dp)
                                            .testTag("btn_push_local_${item.id}"),
                                        shape = RoundedCornerShape(8.dp),
                                        contentPadding = PaddingValues(horizontal = 8.dp, vertical = 6.dp),
                                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                                    ) {
                                        Text(
                                            text = "Push Local",
                                            color = OnGoldAccent,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1
                                        )
                                    }
                                }
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))
                if (attentionSyncItems.isNotEmpty()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                    ) {
                        OutlinedButton(
                            onClick = onAcceptAllCloudConflicts,
                            enabled = !isOutboundSyncing,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_accept_all_cloud"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            border = androidx.compose.foundation.BorderStroke(1.dp, SkyBlue.copy(alpha = 0.6f))
                        ) {
                            Text(
                                text = "Use Cloud (All)",
                                color = SkyBlue,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                        Button(
                            onClick = onRetryAllConflicts,
                            enabled = !isOutboundSyncing,
                            modifier = Modifier
                                .weight(1f)
                                .heightIn(min = 48.dp)
                                .testTag("btn_retry_all_conflicts"),
                            shape = RoundedCornerShape(10.dp),
                            contentPadding = PaddingValues(horizontal = 8.dp, vertical = 8.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                        ) {
                            Text(
                                text = "Retry All Updates",
                                color = OnGoldAccent,
                                fontSize = 11.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }
                    }
                    Spacer(modifier = Modifier.height(8.dp))
                }
                OutlinedButton(
                    onClick = onDismiss,
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 48.dp)
                        .testTag("btn_close_conflicts_dialog"),
                    shape = RoundedCornerShape(10.dp),
                    border = androidx.compose.foundation.BorderStroke(1.dp, BorderSubtle)
                ) {
                    Text("Close", color = TextSecondary, fontWeight = FontWeight.Bold, fontSize = 12.sp)
                }
            }
        }
    }
}
