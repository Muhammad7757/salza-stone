package com.example.ui

import android.app.Application
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountEntity
import com.example.data.model.BalanceSheetReport
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.CuttingCompanySummary
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.DashboardSummary
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.LedgerReport
import com.example.data.model.MonthlyTrendItem
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.ProfitAndLossReport
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorBreakdown
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TrialBalanceRow
import com.example.data.repository.HistoricalReconciliationSummary
import com.example.data.repository.SalzaRepository
import com.example.data.repository.TransactionStagingBundle
import com.example.domain.AiAssistantEngine
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.launch

import android.net.Uri
import android.util.Log
import androidx.credentials.ClearCredentialStateRequest
import androidx.credentials.CredentialManager
import com.example.data.backup.BackupFileInfo
import com.example.data.backup.BackupManager
import com.example.data.backup.CompleteBackupExportPayload
import com.example.data.backup.DownloadsExportResult
import com.example.data.backup.IntegrityReport
import com.example.data.cloud.CloudAuthManager
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.CloudMigrationScript
import com.example.data.cloud.CloudSyncManager
import com.example.data.cloud.FirestoreInboundSyncManager
import com.example.data.cloud.GoogleAuthHelper
import com.example.data.cloud.SalzaSyncScheduler
import com.example.data.cloud.SalzaSyncWorker
import com.example.data.model.AuditLogEntity
import com.example.data.model.UserRole
import com.example.data.preferences.AppThemeMode
import com.example.data.preferences.ThemePreferences
import com.google.firebase.auth.FirebaseAuth
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.io.File

class SalzaViewModel(application: Application) : AndroidViewModel(application) {

    private val database = SalzaDatabase.getInstance(application)
    private val themePreferences = ThemePreferences(application)
    val repository = SalzaRepository(database, application)
    val aiEngine = AiAssistantEngine(repository)
    val backupManager = BackupManager(database)
    val cloudSyncManager = CloudSyncManager(application, database)

    val cloudAuthManager = CloudAuthManager.fromContext(application)
    val inboundSyncManager = FirestoreInboundSyncManager(
        context = application,
        db = database,
        accountingEngine = repository.accountingEngine
    )

    private val databaseReady = CompletableDeferred<Unit>()
    private val cloudAuthRefreshMutex = Mutex()
    private var firebaseAuth: FirebaseAuth? = null
    private var authStateListener: FirebaseAuth.AuthStateListener? = null

    private val _cloudMembership = MutableStateFlow<CloudAuthManager.CloudMembershipResult?>(null)
    val cloudMembership: StateFlow<CloudAuthManager.CloudMembershipResult?> = _cloudMembership

    val inboundSyncState: StateFlow<FirestoreInboundSyncManager.InboundSyncState> = inboundSyncManager.syncState

    val pendingSyncCount: StateFlow<Int> = database.syncQueueDao().observeSyncQueue()
        .map { list -> list.count { it.status == "PENDING" || it.status == "FAILED" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    val conflictSyncCount: StateFlow<Int> = database.syncQueueDao().observeSyncQueue()
        .map { list -> list.count { it.status == "CONFLICT" } }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), 0)

    private val _migrationDryRunReport = MutableStateFlow<CloudMigrationDryRunEngine.MigrationDryRunReport?>(null)
    val migrationDryRunReport: StateFlow<CloudMigrationDryRunEngine.MigrationDryRunReport?> = _migrationDryRunReport

    private val _migrationDiffManifest = MutableStateFlow<CloudMigrationScript.PreMigrationDiffManifest?>(null)
    val migrationDiffManifest: StateFlow<CloudMigrationScript.PreMigrationDiffManifest?> = _migrationDiffManifest

    private val _migrationCheckpoint = MutableStateFlow<CloudMigrationScript.MigrationCheckpoint?>(
        cloudSyncManager.loadMigrationCheckpoint()
    )
    val migrationCheckpoint: StateFlow<CloudMigrationScript.MigrationCheckpoint?> = _migrationCheckpoint

    private val _migrationExecutionResult = MutableStateFlow<CloudMigrationScript.LiveMigrationResult?>(null)
    val migrationExecutionResult: StateFlow<CloudMigrationScript.LiveMigrationResult?> = _migrationExecutionResult

    private val _isRunningMigration = MutableStateFlow(false)
    val isRunningMigration: StateFlow<Boolean> = _isRunningMigration

    private val _migrationStatusMessage = MutableStateFlow<String?>(null)
    val migrationStatusMessage: StateFlow<String?> = _migrationStatusMessage

    private val _userRole = MutableStateFlow(UserRole.OWNER)
    val userRole: StateFlow<UserRole> = _userRole

    val themeMode: StateFlow<AppThemeMode> = themePreferences.themeModeFlow
        .stateIn(viewModelScope, SharingStarted.Eagerly, AppThemeMode.DARK)

    val auditLogs: StateFlow<List<AuditLogEntity>> = repository.auditLogs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val summary: StateFlow<DashboardSummary> = repository.dashboardSummary
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), DashboardSummary())

    val transactions: StateFlow<List<TransactionEntity>> = repository.transactions
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val accounts: StateFlow<List<AccountEntity>> = repository.accounts
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val rawBlocks: StateFlow<List<RawBlockEntity>> = repository.rawBlocks
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val finishedSlabs: StateFlow<List<FinishedSlabEntity>> = repository.finishedSlabs
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val cuttingRecords: StateFlow<List<CuttingRecordEntity>> = repository.cuttingRecords
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val stoneColors: StateFlow<List<StoneColorEntity>> = repository.stoneColors
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val journalLines: StateFlow<List<JournalLineEntity>> = repository.journalLines
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val slabWidths: StateFlow<List<SlabWidthEntity>> = repository.slabWidths
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    val unpurchasedOrphanedBlocks: StateFlow<List<RawBlockEntity>> = combine(
        repository.rawBlocks,
        repository.transactions,
        repository.cuttingRecords,
        repository.finishedSlabs
    ) { blocks, txns, cutting, slabs ->
        SalzaRepository.findOrphanedUnpurchasedBlocks(
            rawBlocks = blocks,
            transactions = txns,
            cuttingRecords = cutting,
            finishedSlabs = slabs
        )
    }.stateIn(viewModelScope, SharingStarted.WhileSubscribed(5000), emptyList())

    private val _monthlyTrends = MutableStateFlow<List<MonthlyTrendItem>>(emptyList())
    val monthlyTrends: StateFlow<List<MonthlyTrendItem>> = _monthlyTrends

    private val _stoneBreakdowns = MutableStateFlow<List<StoneColorBreakdown>>(emptyList())
    val stoneBreakdowns: StateFlow<List<StoneColorBreakdown>> = _stoneBreakdowns

    private val _lastReconciliationSummary = MutableStateFlow<HistoricalReconciliationSummary?>(null)
    val lastReconciliationSummary: StateFlow<HistoricalReconciliationSummary?> = _lastReconciliationSummary

    private suspend fun refreshAnalytics() {
        _monthlyTrends.value = repository.getMonthlyTrends()
        _stoneBreakdowns.value = repository.getStoneBreakdown()
    }

    init {
        viewModelScope.launch(Dispatchers.IO) {
            try {
                // Seed base configuration if database is empty
                InitialDataSeeder.seedIfEmpty(database, repository.accountingEngine)
                // Reconcile historical reversals and missing pending-rate blocks safely and non-destructively on startup
                _lastReconciliationSummary.value = repository.reconcileHistoricalReversals()
                // Apply ONLY approved, runtime-verified production data fixes idempotently (with pre-fix backup)
                repository.applyApprovedProductionDataFixes(getApplication())
                refreshAnalytics()
            } finally {
                if (!databaseReady.isCompleted) {
                    databaseReady.complete(Unit)
                }
            }
            refreshCloudAuthAndSync()
        }

        firebaseAuth = runCatching { FirebaseAuth.getInstance() }.getOrNull()
        firebaseAuth?.let { auth ->
            val listener = FirebaseAuth.AuthStateListener {
                viewModelScope.launch(Dispatchers.IO) {
                    refreshCloudAuthAndSync()
                }
            }
            authStateListener = listener
            auth.addAuthStateListener(listener)
        }
    }

    fun attemptSilentCloudSignIn(credentialManager: CredentialManager) {
        viewModelScope.launch(Dispatchers.IO) {
            databaseReady.await()
            if (cloudAuthManager.isUserAuthenticated()) {
                refreshCloudAuthAndSync()
                return@launch
            }
            val outcome = GoogleAuthHelper.attemptSilentSignIn(getApplication(), credentialManager)
            if (outcome is GoogleAuthHelper.AuthOutcome.SignedIn) {
                refreshCloudAuthAndSync()
            }
        }
    }

    suspend fun refreshCloudAuthAndSync(authManagerOverride: CloudAuthManager = cloudAuthManager): Boolean {
        databaseReady.await()
        return cloudAuthRefreshMutex.withLock {
            if (!authManagerOverride.isUserAuthenticated()) {
                inboundSyncManager.stopListening()
                SalzaSyncScheduler.cancelScheduledSync(getApplication())
                _cloudMembership.value = CloudAuthManager.CloudMembershipResult(
                    status = CloudAuthManager.MembershipStatus.UNAUTHENTICATED,
                    uid = null,
                    email = null,
                    orgId = null,
                    role = null,
                    reason = "Not signed in to Google / Firebase. Local Room v6 ERP remains fully active offline.",
                    firestoreDatabaseId = authManagerOverride.getConfiguredDatabaseId()
                )
                return@withLock false
            }

            val membership = authManagerOverride.verifyCurrentUserMembership()
            _cloudMembership.value = membership
            if (membership.isAuthorized) {
                val listening = inboundSyncManager.startListeningIfAuthorized(
                    authManager = authManagerOverride,
                    preverifiedMembership = membership
                )
                if (listening && authManagerOverride.isVerifiedAdmin(membership)) {
                    SalzaSyncScheduler.enqueuePendingSync(getApplication())
                    SalzaSyncScheduler.schedulePeriodicCatchUpSync(getApplication())
                } else if (!authManagerOverride.isVerifiedAdmin(membership)) {
                    SalzaSyncScheduler.cancelScheduledSync(getApplication())
                }
                listening
            } else {
                inboundSyncManager.stopListening()
                SalzaSyncScheduler.cancelScheduledSync(getApplication())
                false
            }
        }
    }

    fun triggerCloudSyncRefresh() {
        viewModelScope.launch(Dispatchers.IO) {
            refreshCloudAuthAndSync()
        }
    }

    fun triggerManualOutboundSync() {
        viewModelScope.launch(Dispatchers.IO) {
            databaseReady.await()
            val membership = cloudAuthManager.verifyCurrentUserMembership()
            _cloudMembership.value = membership
            if (!cloudAuthManager.isVerifiedAdmin(membership)) {
                _migrationStatusMessage.value =
                    "Outbound sync requires verified ADMIN membership on database ${CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID}."
                return@launch
            }
            val enqueued = SalzaSyncScheduler.enqueuePendingSync(getApplication(), replaceExisting = true)
            SalzaSyncScheduler.schedulePeriodicCatchUpSync(getApplication())
            _migrationStatusMessage.value = if (!SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED) {
                "Outbound sync queued (WorkManager=$enqueued); production writes remain guarded (LIVE_PRODUCTION_WRITES_ENABLED=false)."
            } else if (enqueued) {
                "Outbound sync scheduled via WorkManager."
            } else {
                "Outbound sync queued in Room sync_queue."
            }
        }
    }

    fun runCloudMigrationDryRun() {
        if (_isRunningMigration.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isRunningMigration.value = true
            try {
                databaseReady.await()
                val identity = cloudAuthManager.getCurrentIdentity()
                val report = cloudSyncManager.runLiveDatabaseMigrationDryRun(
                    orgId = CloudAuthManager.TARGET_ORG_ID,
                    actorUid = identity?.uid,
                    actorEmail = identity?.email
                )
                _migrationDryRunReport.value = report
                _migrationCheckpoint.value = cloudSyncManager.loadMigrationCheckpoint(report.orgId)
                _migrationStatusMessage.value = buildString {
                    append("Room v6 Dry Run: ${report.totalSourceRecords} records -> ${report.totalProjectedFirestoreDocs} Firestore docs")
                    if (report.duplicateStoneColorsMerged > 0) {
                        append(" (${report.duplicateStoneColorsMerged} duplicate stone color(s) consolidated)")
                    }
                    append(".")
                }
            } catch (e: Exception) {
                Log.e("CloudMigration", "Dry-run failed", e)
                _migrationStatusMessage.value = "Migration dry-run failed: ${e.localizedMessage ?: "Unknown error"}"
            } finally {
                _isRunningMigration.value = false
            }
        }
    }

    fun compareCloudMigrationState() {
        if (_isRunningMigration.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isRunningMigration.value = true
            try {
                databaseReady.await()
                val membership = cloudAuthManager.verifyCurrentUserMembership()
                _cloudMembership.value = membership
                if (!membership.isAuthorized) {
                    _migrationStatusMessage.value = "Remote comparison requires Google Sign-In & active salza_hq membership."
                    return@launch
                }
                val report = _migrationDryRunReport.value ?: cloudSyncManager.runLiveDatabaseMigrationDryRun(
                    orgId = CloudAuthManager.TARGET_ORG_ID,
                    actorUid = membership.uid,
                    actorEmail = membership.email
                ).also { _migrationDryRunReport.value = it }
                val diff = cloudSyncManager.compareRoomWithRemoteFirestore(report)
                _migrationDiffManifest.value = diff
                _migrationCheckpoint.value = cloudSyncManager.loadMigrationCheckpoint(report.orgId)
                _migrationStatusMessage.value =
                    "Remote Diff: ${diff.totalRemoteExisting} existing in Firestore, ${diff.totalPendingUploads} pending upload (${diff.totalLocalProjected} total projected)."
            } catch (e: Exception) {
                Log.e("CloudMigration", "Remote compare failed", e)
                _migrationStatusMessage.value = "Remote compare failed: ${e.localizedMessage ?: "Unknown error"}"
            } finally {
                _isRunningMigration.value = false
            }
        }
    }

    fun executeGuardedCloudMigration() {
        if (_isRunningMigration.value) return
        viewModelScope.launch(Dispatchers.IO) {
            _isRunningMigration.value = true
            try {
                databaseReady.await()
                val membership = cloudAuthManager.verifyCurrentUserMembership()
                _cloudMembership.value = membership
                val result = cloudSyncManager.executeGuardedLiveMigrationFromRoom(
                    authManager = cloudAuthManager,
                    orgId = CloudAuthManager.TARGET_ORG_ID,
                    allowEmulatorWrite = false
                )
                _migrationExecutionResult.value = result
                _migrationCheckpoint.value = result.checkpoint
                _migrationStatusMessage.value = result.logMessages.lastOrNull()
                    ?: if (result.blockedByGuardOrAuth) {
                        "Migration blocked by active production write guard or missing ADMIN authorization."
                    } else {
                        "Migration completed: ${result.liveWritesPerformed} writes, ${result.skippedExistingDocuments} existing skipped."
                    }
            } catch (e: Exception) {
                Log.e("CloudMigration", "Guarded migration failed", e)
                _migrationStatusMessage.value = "Migration failed: ${e.localizedMessage ?: "Unknown error"}"
            } finally {
                _isRunningMigration.value = false
            }
        }
    }

    fun signOutCloud(credentialManager: CredentialManager, onSignOutComplete: () -> Unit = {}) {
        viewModelScope.launch {
            inboundSyncManager.stopListening()
            SalzaSyncScheduler.cancelScheduledSync(getApplication())
            GoogleAuthHelper.signOut(credentialManager, firebaseAuth)
            _cloudMembership.value = CloudAuthManager.CloudMembershipResult(
                status = CloudAuthManager.MembershipStatus.UNAUTHENTICATED,
                uid = null,
                email = null,
                orgId = null,
                role = null,
                reason = "Signed out. Local Room v6 ERP remains fully active offline.",
                firestoreDatabaseId = cloudAuthManager.getConfiguredDatabaseId()
            )
            onSignOutComplete()
        }
    }

    override fun onCleared() {
        authStateListener?.let { listener ->
            runCatching { firebaseAuth?.removeAuthStateListener(listener) }
        }
        authStateListener = null
        inboundSyncManager.shutdown()
        super.onCleared()
    }

    suspend fun runHistoricalReconciliationNow(): HistoricalReconciliationSummary {
        val summary = repository.reconcileHistoricalReversals()
        _lastReconciliationSummary.value = summary
        refreshAnalytics()
        return summary
    }

    fun postTransaction(
        txn: TransactionEntity,
        staging: TransactionStagingBundle = TransactionStagingBundle()
    ) {
        viewModelScope.launch {
            repository.recordTransaction(txn, staging)
            refreshAnalytics()
        }
    }

    fun removeOrphanedUnpurchasedBlock(
        blockNumber: String,
        onResult: (Result<RawBlockEntity>) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = repository.removeOrphanedUnpurchasedBlock(blockNumber)
            refreshAnalytics()
            onResult(result)
        }
    }

    fun modifyTransaction(txn: TransactionEntity) {
        viewModelScope.launch {
            repository.modifyTransaction(txn)
            refreshAnalytics()
        }
    }

    fun reverseTransaction(
        txnId: String,
        reason: String,
        onResult: (com.example.data.model.ReversalResult) -> Unit = {}
    ) {
        viewModelScope.launch {
            val result = repository.reverseTransactionWithResult(txnId, reason)
            if (result.success) {
                refreshAnalytics()
            }
            onResult(result)
        }
    }

    fun sendBlockForCutting(
        blockNumber: String,
        cutterName: String,
        dispatchDateString: String,
        dispatchWeightTons: Double,
        cuttingRatePerTon: Double = 10000.0,
        bladeCharges: Double = 0.0,
        laborCharges: Double = 0.0,
        loadingUnloadingCharges: Double = 0.0,
        transportCharges: Double = 0.0,
        paidNowAmount: Double = 0.0,
        cashAccountId: String = "acc_cash_muhammad",
        notes: String = ""
    ) {
        viewModelScope.launch {
            repository.sendBlockForCutting(
                blockNumber = blockNumber,
                cutterName = cutterName,
                dispatchDateString = dispatchDateString,
                dispatchWeightTons = dispatchWeightTons,
                cuttingRatePerTon = cuttingRatePerTon,
                bladeCharges = bladeCharges,
                laborCharges = laborCharges,
                loadingUnloadingCharges = loadingUnloadingCharges,
                transportCharges = transportCharges,
                paidNowAmount = paidNowAmount,
                cashAccountId = cashAccountId,
                notes = notes
            )
            refreshAnalytics()
        }
    }

    fun finalizeBlockRate(blockNumber: String, rate: Double, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.finalizeBlockPurchaseRate(blockNumber, rate)
            refreshAnalytics()
            onResult(success)
        }
    }

    fun reviseBlockRate(blockNumber: String, newRate: Double, reason: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.reviseBlockPurchaseRate(blockNumber, newRate, reason)
            refreshAnalytics()
            onResult(success)
        }
    }

    fun editBlockWeightAndFreight(blockNumber: String, newWeightTons: Double, newFreightCost: Double, reason: String, onResult: (Boolean) -> Unit = {}) {
        viewModelScope.launch {
            val success = repository.editRawBlockWeightAndFreight(blockNumber, newWeightTons, newFreightCost, reason)
            refreshAnalytics()
            onResult(success)
        }
    }

    fun completeCutting(
        blockNumber: String,
        completionDateString: String,
        producedSlabs: List<ProducedSlabEntryInput>,
        wastageTons: Double,
        wastageSqft: Double,
        isPartial: Boolean = false,
        notes: String = ""
    ) {
        viewModelScope.launch {
            repository.completeCutting(
                blockNumber = blockNumber,
                completionDateString = completionDateString,
                producedSlabs = producedSlabs,
                wastageTons = wastageTons,
                wastageSqft = wastageSqft,
                isPartial = isPartial,
                notes = notes
            )
            refreshAnalytics()
        }
    }

    fun adjustSlabInventory(slabId: String, adjustmentSqft: Double, reason: String) {
        viewModelScope.launch {
            repository.adjustSlabInventory(slabId, adjustmentSqft, reason)
            refreshAnalytics()
        }
    }

    fun saveStoneColor(color: StoneColorEntity) {
        viewModelScope.launch {
            repository.saveStoneColor(color)
            _stoneBreakdowns.value = repository.getStoneBreakdown()
        }
    }

    fun deleteStoneColor(name: String) {
        viewModelScope.launch {
            repository.deleteStoneColor(name)
            _stoneBreakdowns.value = repository.getStoneBreakdown()
        }
    }

    fun saveAccount(account: AccountEntity) {
        viewModelScope.launch {
            repository.saveAccount(account)
        }
    }

    fun saveRawBlock(block: RawBlockEntity) {
        viewModelScope.launch {
            repository.saveRawBlock(block)
            refreshAnalytics()
        }
    }

    suspend fun getCutterSummaries(): List<CuttingCompanySummary> {
        return repository.getCutterLedgerSummaries()
    }

    suspend fun getLedgerReport(accountId: String): LedgerReport {
        return when (accountId) {
            "GENERAL_LEDGER" -> repository.getGeneralLedgerReport()
            "CONSOLIDATED_EXPENSES" -> repository.getConsolidatedExpenseLedgerReport()
            else -> repository.getLedgerReport(accountId)
        }
    }

    suspend fun getProfitAndLoss(): ProfitAndLossReport {
        return repository.getProfitAndLoss()
    }

    suspend fun getBalanceSheet(): BalanceSheetReport {
        return repository.getBalanceSheet()
    }

    suspend fun getTrialBalance(): List<TrialBalanceRow> {
        return repository.getTrialBalance()
    }

    suspend fun getInvoicePayments(invoiceId: String): List<TransactionEntity> {
        return repository.getPaymentsForInvoice(invoiceId)
    }

    fun recordInvoicePayment(
        invoice: TransactionEntity,
        paymentAmount: Double,
        dateString: String,
        cashAccountId: String,
        notes: String
    ) {
        viewModelScope.launch {
            repository.recordInvoicePayment(
                invoice = invoice,
                paymentAmount = paymentAmount,
                dateString = dateString,
                cashAccountId = cashAccountId,
                notes = notes
            )
            refreshAnalytics()
        }
    }

    fun setUserRole(role: UserRole) {
        _userRole.value = role
    }

    fun setThemeMode(mode: AppThemeMode) {
        viewModelScope.launch {
            themePreferences.setThemeMode(mode)
        }
    }

    suspend fun runIntegrityAudit(): IntegrityReport {
        return backupManager.performIntegrityAudit()
    }

    suspend fun createAndSaveBackup(): File {
        val json = backupManager.createBackupJson()
        return backupManager.saveBackupToFile(getApplication(), json)
    }

    fun getSavedBackups(): List<BackupFileInfo> {
        return backupManager.listBackups(getApplication())
    }

    suspend fun exportBackupJson(): String {
        return backupManager.createBackupJson()
    }

    suspend fun createCompleteBackupPayload(): CompleteBackupExportPayload {
        return backupManager.createCompleteBackupPayload()
    }

    suspend fun exportBackupJsonToDownloadsMediaStore(
        payload: CompleteBackupExportPayload
    ): Result<DownloadsExportResult> {
        return backupManager.exportBackupJsonToDownloadsMediaStore(getApplication(), payload)
    }

    suspend fun writeAndVerifyBackupToUri(
        uri: Uri,
        payload: CompleteBackupExportPayload
    ): Result<DownloadsExportResult> {
        return backupManager.writeAndVerifyBackupToUri(getApplication(), uri, payload)
    }

    suspend fun restoreDatabase(json: String): Result<String> {
        val result = backupManager.restoreBackupFromJson(json)
        if (result.isSuccess) {
            refreshAnalytics()
        }
        return result
    }

    fun addCustomWidth(width: Double) {
        viewModelScope.launch {
            repository.addCustomWidth(width)
        }
    }

    fun toggleWidthActive(width: Double, isActive: Boolean) {
        viewModelScope.launch {
            repository.toggleWidthActive(width, isActive)
        }
    }

    fun deleteCustomWidth(width: Double) {
        viewModelScope.launch {
            repository.deleteCustomWidth(width)
        }
    }

    fun bulkProduceSlabs(
        blockNumber: String,
        completionDateString: String,
        slabs: List<BulkSlabItemInput>,
        estimatedSellingRate: Double = 0.0,
        wasteTons: Double = 0.0,
        wasteSqft: Double = 0.0,
        isPartial: Boolean = false,
        notes: String = ""
    ) {
        viewModelScope.launch {
            repository.bulkProduceSlabs(
                blockNumber = blockNumber,
                completionDateString = completionDateString,
                slabs = slabs,
                estimatedSellingRate = estimatedSellingRate,
                wasteTons = wasteTons,
                wasteSqft = wasteSqft,
                isPartial = isPartial,
                notes = notes
            )
            refreshAnalytics()
        }
    }

    fun clearFinancialData() {
        viewModelScope.launch {
            repository.clearAllFinancialData()
            refreshAnalytics()
        }
    }
}
