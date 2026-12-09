package com.example.ui

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AccountBalance
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Dashboard
import androidx.compose.material.icons.filled.Inventory2
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.outlined.AccountBalance
import androidx.compose.material.icons.outlined.AutoAwesome
import androidx.compose.material.icons.outlined.Dashboard
import androidx.compose.material.icons.outlined.Inventory2
import androidx.compose.material.icons.outlined.ReceiptLong
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.FloatingActionButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import android.widget.Toast
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.example.data.model.AccountSubCategory
import com.example.data.model.TransactionEntity
import com.example.ui.invoice.InvoicePreviewDialog
import com.example.ui.invoice.RecordPaymentDialog
import com.example.ui.screens.AccountsScreen
import com.example.ui.screens.DashboardScreen
import com.example.ui.screens.InventoryScreen
import com.example.ui.screens.ReportsAndAiScreen
import com.example.ui.screens.TransactionEntryDialog
import com.example.ui.screens.TransactionsScreen
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@Composable
fun SalzaMainScreen(viewModel: SalzaViewModel) {
    var selectedScreenIndex by remember { mutableIntStateOf(0) }
    var reportsSelectedTab by remember { mutableIntStateOf(0) }
    var showTransactionDialog by remember { mutableStateOf(false) }
    var invoiceToPreview by remember { mutableStateOf<TransactionEntity?>(null) }
    var invoiceForPayment by remember { mutableStateOf<TransactionEntity?>(null) }

    val summary by viewModel.summary.collectAsStateWithLifecycle()
    val transactions by viewModel.transactions.collectAsStateWithLifecycle()
    val accounts by viewModel.accounts.collectAsStateWithLifecycle()
    val rawBlocks by viewModel.rawBlocks.collectAsStateWithLifecycle()
    val finishedSlabs by viewModel.finishedSlabs.collectAsStateWithLifecycle()
    val cuttingRecords by viewModel.cuttingRecords.collectAsStateWithLifecycle()
    val journalLines by viewModel.journalLines.collectAsStateWithLifecycle()
    val stoneColors by viewModel.stoneColors.collectAsStateWithLifecycle()
    val monthlyTrends by viewModel.monthlyTrends.collectAsStateWithLifecycle()
    val stoneBreakdowns by viewModel.stoneBreakdowns.collectAsStateWithLifecycle()
    val userRole by viewModel.userRole.collectAsStateWithLifecycle()
    val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
    val auditLogs by viewModel.auditLogs.collectAsStateWithLifecycle()
    val slabWidths by viewModel.slabWidths.collectAsStateWithLifecycle()
    val unpurchasedOrphanedBlocks by viewModel.unpurchasedOrphanedBlocks.collectAsStateWithLifecycle()
    val reconciliationSummary by viewModel.lastReconciliationSummary.collectAsStateWithLifecycle()
    val cloudMembership by viewModel.cloudMembership.collectAsStateWithLifecycle()
    val inboundSyncState by viewModel.inboundSyncState.collectAsStateWithLifecycle()
    val pendingSyncCount by viewModel.pendingSyncCount.collectAsStateWithLifecycle()
    val exhaustedFailedSyncCount by viewModel.exhaustedFailedSyncCount.collectAsStateWithLifecycle()
    val conflictSyncCount by viewModel.conflictSyncCount.collectAsStateWithLifecycle()
    val attentionSyncItems by viewModel.attentionSyncItems.collectAsStateWithLifecycle()
    val syncDiagnostics by viewModel.syncDiagnostics.collectAsStateWithLifecycle()
    val isOutboundSyncing by viewModel.isOutboundSyncing.collectAsStateWithLifecycle()
    val lastOutboundSyncResult by viewModel.lastOutboundSyncResult.collectAsStateWithLifecycle()
    val outboundSyncStatusMessage by viewModel.outboundSyncStatusMessage.collectAsStateWithLifecycle()
    val migrationDryRunReport by viewModel.migrationDryRunReport.collectAsStateWithLifecycle()
    val migrationDiffManifest by viewModel.migrationDiffManifest.collectAsStateWithLifecycle()
    val migrationCheckpoint by viewModel.migrationCheckpoint.collectAsStateWithLifecycle()
    val migrationExecutionResult by viewModel.migrationExecutionResult.collectAsStateWithLifecycle()
    val isRunningMigration by viewModel.isRunningMigration.collectAsStateWithLifecycle()
    val migrationStatusMessage by viewModel.migrationStatusMessage.collectAsStateWithLifecycle()
    val finishedSlabProductionMode by viewModel.finishedSlabProductionMode.collectAsStateWithLifecycle()
    val finishedSlabSaleMode by viewModel.finishedSlabSaleMode.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val credentialManager = remember(context) { androidx.credentials.CredentialManager.create(context) }

    LaunchedEffect(credentialManager) {
        viewModel.attemptSilentCloudSignIn(credentialManager)
    }

    val navItems = listOf(
        Triple("Home", Icons.Filled.Dashboard, Icons.Outlined.Dashboard),
        Triple("Transactions", Icons.Filled.ReceiptLong, Icons.Outlined.ReceiptLong),
        Triple("Inventory", Icons.Filled.Inventory2, Icons.Outlined.Inventory2),
        Triple("Accounts", Icons.Filled.AccountBalance, Icons.Outlined.AccountBalance),
        Triple("Reports & AI", Icons.Filled.AutoAwesome, Icons.Outlined.AutoAwesome)
    )

    Scaffold(
        modifier = Modifier
            .fillMaxSize()
            .background(ObsidianBackground),
        containerColor = ObsidianBackground,
        contentWindowInsets = WindowInsets.safeDrawing,
        floatingActionButton = {
            FloatingActionButton(
                onClick = { showTransactionDialog = true },
                containerColor = GoldPrimary,
                contentColor = OnGoldAccent,
                shape = CircleShape,
                elevation = FloatingActionButtonDefaults.elevation(8.dp),
                modifier = Modifier
                    .testTag("fab_add_transaction")
                    .size(56.dp)
            ) {
                Icon(
                    imageVector = Icons.Default.Add,
                    contentDescription = "Record Transaction",
                    modifier = Modifier.size(28.dp)
                )
            }
        },
        bottomBar = {
            NavigationBar(
                containerColor = SurfaceDark,
                contentColor = GoldPrimary,
                tonalElevation = 8.dp
            ) {
                navItems.forEachIndexed { index, (label, filledIcon, outlinedIcon) ->
                    val isSelected = selectedScreenIndex == index
                    NavigationBarItem(
                        selected = isSelected,
                        onClick = { selectedScreenIndex = index },
                        alwaysShowLabel = true,
                        icon = {
                            Icon(
                                imageVector = if (isSelected) filledIcon else outlinedIcon,
                                contentDescription = label,
                                modifier = Modifier.size(22.dp)
                            )
                        },
                        label = {
                            Text(
                                text = label,
                                fontSize = 10.sp,
                                maxLines = 1,
                                softWrap = false,
                                overflow = TextOverflow.Ellipsis
                            )
                        },
                        colors = NavigationBarItemDefaults.colors(
                            selectedIconColor = OnGoldAccent,
                            selectedTextColor = GoldPrimary,
                            indicatorColor = GoldPrimary,
                            unselectedIconColor = TextMuted,
                            unselectedTextColor = TextMuted
                        ),
                        modifier = Modifier.testTag("nav_${label.lowercase().replace(" ", "_").replace("&", "and")}")
                    )
                }
            }
        }
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
        ) {
            when (selectedScreenIndex) {
                0 -> DashboardScreen(
                    summary = summary,
                    monthlyTrends = monthlyTrends,
                    stoneBreakdowns = stoneBreakdowns,
                    recentTransactions = transactions.filter { !it.isReversed && it.reversalOfTxnId.isNullOrBlank() && !it.id.startsWith("REV-") },
                    accounts = accounts,
                    journalLines = journalLines,
                    onAddTransactionClick = { showTransactionDialog = true },
                    onNavigateToTransactions = { selectedScreenIndex = 1 },
                    onNavigateToInventory = { selectedScreenIndex = 2 },
                    onNavigateToAccounts = { selectedScreenIndex = 3 },
                    onNavigateToAi = {
                        reportsSelectedTab = 1
                        selectedScreenIndex = 4
                    },
                    onTransactionClick = { selectedScreenIndex = 1 },
                    currentRole = userRole,
                    onRoleSwitchClick = {
                        reportsSelectedTab = 3
                        selectedScreenIndex = 4
                    },
                    cloudMembership = cloudMembership,
                    inboundSyncState = inboundSyncState,
                    pendingSyncCount = pendingSyncCount,
                    onCloudStatusClick = {
                        reportsSelectedTab = 3
                        selectedScreenIndex = 4
                    }
                )
                1 -> TransactionsScreen(
                    transactions = transactions,
                    journalLines = journalLines,
                    accounts = accounts,
                    onAddTransactionClick = { showTransactionDialog = true },
                    onReverseTransaction = { id, reason, onResult ->
                        viewModel.reverseTransaction(id, reason, onResult)
                    },
                    onModifyTransaction = { txn ->
                        viewModel.modifyTransaction(txn)
                    },
                    onViewInvoice = { txn ->
                        invoiceToPreview = txn
                    },
                    onRecordPayment = { txn ->
                        invoiceForPayment = txn
                    }
                )
                2 -> InventoryScreen(
                    rawBlocks = rawBlocks,
                    finishedSlabs = finishedSlabs,
                    cuttingRecords = cuttingRecords,
                    stoneColors = stoneColors,
                    accounts = accounts,
                    slabWidths = slabWidths,
                    productionMode = finishedSlabProductionMode,
                    onAggregateProduceSlabs = { blockNum, compDate, pieces, sqft, estRate, wasteT, wasteSq, isPart, nts ->
                        viewModel.aggregateProduceSlabs(
                            blockNumber = blockNum,
                            completionDateString = compDate,
                            totalPieces = pieces,
                            producedSqft = sqft,
                            estimatedSellingRate = estRate,
                            wasteTons = wasteT,
                            wasteSqft = wasteSq,
                            isPartial = isPart,
                            notes = nts
                        ) { created ->
                            val msg = if (created.isNotEmpty()) {
                                "Added aggregate stock: $pieces pcs (${String.format(java.util.Locale.US, "%.1f", sqft)} sqft) for Block #$blockNum"
                            } else {
                                "Unable to produce aggregate slabs for Block #$blockNum"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onAddBlockClick = { showTransactionDialog = true },
                    onSendBlockForCutting = { blockNum, cutterName, date, weight, rate, blade, labor, loading, transport, paid, cashAcc, notes ->
                        viewModel.sendBlockForCutting(
                            blockNumber = blockNum,
                            cutterName = cutterName,
                            dispatchDateString = date,
                            dispatchWeightTons = weight,
                            cuttingRatePerTon = rate,
                            bladeCharges = blade,
                            laborCharges = labor,
                            loadingUnloadingCharges = loading,
                            transportCharges = transport,
                            paidNowAmount = paid,
                            cashAccountId = cashAcc,
                            notes = notes
                        )
                    },
                    onCompleteCutting = { blockNum, compDate, slabs, wasteTons, wasteSqft, isPartial, notes ->
                        viewModel.completeCutting(
                            blockNumber = blockNum,
                            completionDateString = compDate,
                            producedSlabs = slabs,
                            wastageTons = wasteTons,
                            wastageSqft = wasteSqft,
                            isPartial = isPartial,
                            notes = notes
                        )
                    },
                    onBulkProduceSlabs = { blockNum, compDate, slabs, estRate, wasteTons, wasteSqft, isPartial, notes ->
                        viewModel.bulkProduceSlabs(
                            blockNumber = blockNum,
                            completionDateString = compDate,
                            slabs = slabs,
                            estimatedSellingRate = estRate,
                            wasteTons = wasteTons,
                            wasteSqft = wasteSqft,
                            isPartial = isPartial,
                            notes = notes
                        )
                    },
                    onAdjustSlabInventory = { slabId, adjSqft, reason ->
                        viewModel.adjustSlabInventory(slabId, adjSqft, reason)
                    },
                    onSaveStoneColor = { color ->
                        viewModel.saveStoneColor(color)
                    },
                    onDeleteStoneColor = { colorName ->
                        viewModel.deleteStoneColor(colorName)
                    },
                    onAddCustomWidth = { width ->
                        viewModel.addCustomWidth(width)
                    },
                    onToggleWidthActive = { width, active ->
                        viewModel.toggleWidthActive(width, active)
                    },
                    onDeleteCustomWidth = { width ->
                        viewModel.deleteCustomWidth(width)
                    },
                    unpurchasedOrphanedBlocks = unpurchasedOrphanedBlocks,
                    onRemoveOrphanedBlock = { blockNum ->
                        viewModel.removeOrphanedUnpurchasedBlock(blockNum) { result ->
                            result.onSuccess { removed ->
                                Toast.makeText(
                                    context,
                                    "Removed unpurchased Block #${removed.blockNumber}",
                                    Toast.LENGTH_LONG
                                ).show()
                            }.onFailure { err ->
                                Toast.makeText(
                                    context,
                                    err.message ?: "Unable to remove block",
                                    Toast.LENGTH_LONG
                                ).show()
                            }
                        }
                    },
                    onFinalizeBlockRate = { blockNum, perTonRate ->
                        viewModel.finalizeBlockRate(blockNum, perTonRate) { success ->
                            val msg = if (success) {
                                "Block #$blockNum rate finalized & supplier ledger posted"
                            } else {
                                "Block #$blockNum is already finalized or rate is invalid"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onReviseBlockRate = { blockNum, newRate, reason ->
                        viewModel.reviseBlockRate(blockNum, newRate, reason) { success ->
                            val msg = if (success) {
                                "Block #$blockNum rate revised & ledger reconciled"
                            } else {
                                "Unable to revise Block #$blockNum rate"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    },
                    onEditWeightFreight = { blockNum, newWeight, newFreight, reason ->
                        viewModel.editBlockWeightAndFreight(blockNum, newWeight, newFreight, reason) { success ->
                            val msg = if (success) {
                                "Block #$blockNum weight & freight updated & reconciled"
                            } else {
                                "Unable to update Block #$blockNum (finalized or invalid)"
                            }
                            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
                        }
                    }
                )
                3 -> AccountsScreen(
                    accounts = accounts,
                    journalLines = journalLines,
                    onLoadLedger = { accId -> viewModel.getLedgerReport(accId) },
                    onSaveNewAccount = { acc -> viewModel.saveAccount(acc) },
                    onLoadCutterSummaries = { viewModel.getCutterSummaries() }
                )
                4 -> ReportsAndAiScreen(
                    summary = summary,
                    aiEngine = viewModel.aiEngine,
                    onLoadProfitAndLoss = { viewModel.getProfitAndLoss() },
                    onLoadBalanceSheet = { viewModel.getBalanceSheet() },
                    onLoadTrialBalance = { viewModel.getTrialBalance() },
                    currentRole = userRole,
                    onRoleSelected = { viewModel.setUserRole(it) },
                    onRunIntegrityAudit = { viewModel.runIntegrityAudit() },
                    onCreateBackup = { viewModel.createAndSaveBackup() },
                    onGetBackups = { viewModel.getSavedBackups() },
                    onExportBackupJson = { viewModel.exportBackupJson() },
                    onPrepareCompleteBackupPayload = { viewModel.createCompleteBackupPayload() },
                    onExportBackupToDownloadsMediaStore = { viewModel.exportBackupJsonToDownloadsMediaStore(it) },
                    onWriteBackupToSafUri = { uri, payload -> viewModel.writeAndVerifyBackupToUri(uri, payload) },
                    onRestoreBackupJson = { viewModel.restoreDatabase(it) },
                    onClearFinancialData = { viewModel.clearFinancialData() },
                    auditLogs = auditLogs,
                    reconciliationSummary = reconciliationSummary,
                    onRunHistoricalReconciliation = { viewModel.runHistoricalReconciliationNow() },
                    transactions = transactions,
                    currentThemeMode = themeMode,
                    onThemeModeSelected = { viewModel.setThemeMode(it) },
                    finishedSlabProductionMode = finishedSlabProductionMode,
                    finishedSlabSaleMode = finishedSlabSaleMode,
                    onFinishedSlabProductionModeSelected = { viewModel.setFinishedSlabProductionMode(it) },
                    onFinishedSlabSaleModeSelected = { viewModel.setFinishedSlabSaleMode(it) },
                    selectedTab = reportsSelectedTab,
                    onTabSelected = { reportsSelectedTab = it },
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
                    onRefreshCloudSync = { viewModel.triggerCloudSyncRefresh() },
                    onTriggerOutboundSync = { viewModel.triggerManualOutboundSync() },
                    onRetryAllConflicts = { viewModel.retryAllConflicts(convertInsertToUpdate = true) },
                    onRetrySingleConflict = { item, forceUpdateOp -> viewModel.retrySingleSyncItem(item, forceUpdateOp) },
                    onAcceptCloudConflict = { item -> viewModel.acceptCloudForConflictItem(item) },
                    onAcceptAllCloudConflicts = { viewModel.acceptCloudForAllConflicts() },
                    onSignOutCloud = { viewModel.signOutCloud(credentialManager) },
                    migrationDryRunReport = migrationDryRunReport,
                    migrationDiffManifest = migrationDiffManifest,
                    migrationCheckpoint = migrationCheckpoint,
                    migrationExecutionResult = migrationExecutionResult,
                    isRunningMigration = isRunningMigration,
                    migrationStatusMessage = migrationStatusMessage,
                    onRunMigrationDryRun = { viewModel.runCloudMigrationDryRun() },
                    onCompareCloudMigration = { viewModel.compareCloudMigrationState() },
                    onExecuteGuardedMigration = { viewModel.executeGuardedCloudMigration() }
                )
            }
        }
    }

    if (showTransactionDialog) {
        TransactionEntryDialog(
            allAccounts = accounts,
            rawBlocks = rawBlocks,
            finishedSlabs = finishedSlabs,
            masterStoneColors = stoneColors,
            saleMode = finishedSlabSaleMode,
            onDismiss = { showTransactionDialog = false },
            onSaveTransaction = { txn, staging ->
                viewModel.postTransaction(txn, staging)
                showTransactionDialog = false
            },
            onViewInvoice = { txn ->
                invoiceToPreview = txn
            }
        )
    }

    // Modal PDF Invoice Viewer & Printer
    invoiceToPreview?.let { txn ->
        val invoiceFollowUps = transactions.filter {
            it.parentInvoiceId == txn.id &&
                !it.isReversed &&
                it.reversalOfTxnId.isNullOrBlank() &&
                !it.id.startsWith("REV-") &&
                (it.type == "CUSTOMER_PAYMENT" || it.type == "SUPPLIER_PAYMENT")
        }
        InvoicePreviewDialog(
            transaction = txn,
            followUpPayments = invoiceFollowUps,
            allAccounts = accounts,
            onDismiss = { invoiceToPreview = null },
            onRecordPayment = { target ->
                invoiceToPreview = null
                invoiceForPayment = target
            }
        )
    }

    // Modal Partial / Full Payment Dialog against Invoice
    invoiceForPayment?.let { parentInvoice ->
        val invoiceFollowUps = transactions.filter {
            it.parentInvoiceId == parentInvoice.id &&
                !it.isReversed &&
                it.reversalOfTxnId.isNullOrBlank() &&
                !it.id.startsWith("REV-") &&
                (it.type == "CUSTOMER_PAYMENT" || it.type == "SUPPLIER_PAYMENT")
        }
        val followUpTotal = invoiceFollowUps.sumOf { it.amount }
        val cumulativePaid = (parentInvoice.paidAmount ?: 0.0).coerceAtLeast(followUpTotal)

        RecordPaymentDialog(
            invoice = parentInvoice,
            cumulativePaid = cumulativePaid,
            allAccounts = accounts,
            onDismiss = { invoiceForPayment = null },
            onSavePayment = { amount, dateStr, cashAccId, noteStr ->
                viewModel.recordInvoicePayment(
                    invoice = parentInvoice,
                    paymentAmount = amount,
                    dateString = dateStr,
                    cashAccountId = cashAccId,
                    notes = noteStr
                )
                invoiceForPayment = null
            }
        )
    }
}
