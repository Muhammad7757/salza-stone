package com.example.data.cloud

import android.content.Context
import android.util.Log
import androidx.room.withTransaction
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountEntity
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.AccountingEngine
import com.google.firebase.Timestamp
import com.google.firebase.firestore.DocumentChange
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.FirebaseFirestoreException
import com.google.firebase.firestore.ListenerRegistration
import com.google.firebase.firestore.Source
import kotlinx.coroutines.tasks.await
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import java.util.TimeZone
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

/**
 * Salza Stone ERP — Real-Time Firestore Inbound Synchronization Manager (Phase 3D-4)
 *
 * Responsibilities:
 * 1. Safe Authentication: Verified UID, active membership (`isActive == true`), and ADMIN/MANAGER role in `salza_hq` required before sync.
 * 2. Real-time Listening: Listens to all authorized operational, master catalog, inventory, cutting, financial companion, and transaction collections under `organizations/{orgId}`.
 * 3. Timestamp Preservation: Supports Firestore Timestamp, numeric ms, Date, Map, and ISO/Android date strings without overwriting historical dates.
 * 4. Atomic Accounting & Inventory: Wraps inbound transaction, journal header, journal lines, and operational/financial inventory merges inside `db.withTransaction`.
 * 5. Conflict Protection & Modified Records: Preserves unsynced local `sync_queue` mutations and updates existing records cleanly without duplicate journal lines or double inventory effects.
 * 6. Echo Upload Prevention: Inbound updates from Firestore are never placed into `sync_queue`.
 * 7. Offline Reconnection & Lifecycle Cleanup: Serializes snapshot replays with a Mutex and cleanly tears down listeners/scopes on sign-out or ViewModel clear.
 */
class FirestoreInboundSyncManager(
    private val context: Context,
    private val db: SalzaDatabase,
    private val accountingEngine: AccountingEngine,
    private val firestoreOverride: FirebaseFirestore? = null,
    private val orgId: String = CloudAuthManager.TARGET_ORG_ID
) {
    companion object {
        private const val TAG = "FirestoreInboundSync"
        private val ISO_FRACTIONAL_TAIL_REGEX = Regex("""(\.\d{3})\d+(Z|[+-]\d{2}:?\d{2})$""")

        val ADMIN_MANAGER_LIVE_COLLECTIONS = listOf(
            FirestoreCollections.STONE_COLORS,
            FirestoreCollections.SLAB_WIDTHS,
            FirestoreCollections.ACCOUNTS,
            FirestoreCollections.RAW_BLOCKS,
            FirestoreCollections.RAW_BLOCK_FINANCIALS,
            FirestoreCollections.FINISHED_SLABS,
            FirestoreCollections.FINISHED_SLAB_FINANCIALS,
            FirestoreCollections.CUTTING_RECORDS,
            FirestoreCollections.CUTTING_RECORD_FINANCIALS,
            FirestoreCollections.TRANSACTIONS
        )
    }

    enum class InboundSyncStatus {
        IDLE,
        VERIFYING_AUTH,
        BLOCKED_UNAUTHENTICATED,
        BLOCKED_UNAUTHORIZED,
        LISTENING,
        ERROR
    }

    data class InboundSyncState(
        val status: InboundSyncStatus = InboundSyncStatus.IDLE,
        val authorizedUid: String? = null,
        val membershipStatus: CloudAuthManager.MembershipStatus = CloudAuthManager.MembershipStatus.UNAUTHENTICATED,
        val role: CloudAuthManager.UserRole? = null,
        val isListening: Boolean = false,
        val lastError: String? = null,
        val lastConflictMessage: String? = null,
        val processedCount: Int = 0,
        val skippedDuplicateCount: Int = 0,
        val skippedConflictCount: Int = 0,
        val lastSyncedAtMs: Long? = null,
        val activeCollectionCount: Int = 0
    )

    private val rootJob = SupervisorJob()
    private val listenerLock = Any()
    private val authActivationMutex = Mutex()
    private val processingMutex = Mutex()

    @Volatile
    private var activeSessionJob: Job? = null

    private val listenerRegistrations = mutableListOf<ListenerRegistration>()

    // Holds financial companion docs that arrive slightly before their operational parent document
    private val pendingRawBlockFinancials = ConcurrentHashMap<String, Map<String, Any?>>()
    private val pendingFinishedSlabFinancials = ConcurrentHashMap<String, Map<String, Any?>>()
    private val pendingCuttingRecordFinancials = ConcurrentHashMap<String, Map<String, Any?>>()

    @Volatile
    private var verifiedMembership: CloudAuthManager.CloudMembershipResult? = null

    private val _syncState = MutableStateFlow(InboundSyncState())
    val syncState: StateFlow<InboundSyncState> = _syncState.asStateFlow()

    private fun getFirestore(): FirebaseFirestore? {
        if (firestoreOverride != null) return firestoreOverride
        return runCatching {
            val dbId = context.getString(com.example.R.string.firestore_database_id).trim()
            if (dbId.isEmpty() || dbId == "(default)") {
                Log.w(TAG, "Refusing '(default)' Firestore database; named database is required.")
                return null
            }
            FirebaseFirestore.getInstance(dbId)
        }.getOrElse { e ->
            Log.w(TAG, "Failed to initialize Firestore with named database ID", e)
            null
        }
    }

    /**
     * Verifies authenticated UID, active organization membership, and financial read permissions
     * before activating the Firestore inbound snapshot listeners.
     */
    suspend fun startListeningIfAuthorized(
        authManager: CloudAuthManager,
        preverifiedMembership: CloudAuthManager.CloudMembershipResult? = null
    ): Boolean = authActivationMutex.withLock {
        val currentIdentity = runCatching { authManager.getCurrentIdentity() }.getOrNull()
        val alreadyActiveForSameUser = preverifiedMembership?.isAuthorized == true &&
            isListening() &&
            verifiedMembership?.uid == (currentIdentity?.uid ?: preverifiedMembership.uid)
        if (!alreadyActiveForSameUser) {
            _syncState.update { it.copy(status = InboundSyncStatus.VERIFYING_AUTH, lastError = null) }
        }

        try {
            if (!authManager.isUserAuthenticated()) {
                Log.w(TAG, "Inbound sync blocked: No authenticated Firebase user.")
                stopListeningWithState(
                    status = InboundSyncStatus.BLOCKED_UNAUTHENTICATED,
                    membershipStatus = CloudAuthManager.MembershipStatus.UNAUTHENTICATED,
                    role = null,
                    error = "Authentication required before starting inbound sync."
                )
                return@withLock false
            }

            val membership = preverifiedMembership ?: authManager.verifyCurrentUserMembership()
            if (!membership.isAuthorized) {
                Log.w(TAG, "Inbound sync blocked: User is not an authorized member of $orgId (${membership.reason})")
                stopListeningWithState(
                    status = if (membership.status == CloudAuthManager.MembershipStatus.UNAUTHENTICATED) {
                        InboundSyncStatus.BLOCKED_UNAUTHENTICATED
                    } else {
                        InboundSyncStatus.BLOCKED_UNAUTHORIZED
                    },
                    membershipStatus = membership.status,
                    role = membership.role,
                    error = membership.reason
                )
                return@withLock false
            }

            if (!authManager.canModifyFinancials(membership)) {
                val msg = "Inbound transaction sync requires ADMIN or MANAGER role (current: ${membership.role})."
                Log.w(TAG, msg)
                stopListeningWithState(
                    status = InboundSyncStatus.BLOCKED_UNAUTHORIZED,
                    membershipStatus = membership.status,
                    role = membership.role,
                    error = msg
                )
                return@withLock false
            }

            val previousUid = verifiedMembership?.uid
            if (previousUid != null && previousUid != membership.uid) {
                // Account switched: tear down prior user's listeners cleanly before attaching new ones
                stopListening()
            }

            verifiedMembership = membership
            startListening()
        } catch (ce: CancellationException) {
            _syncState.update { current ->
                if (current.status == InboundSyncStatus.VERIFYING_AUTH) {
                    if (isListening()) {
                        current.copy(status = InboundSyncStatus.LISTENING)
                    } else {
                        current.copy(
                            status = InboundSyncStatus.ERROR,
                            isListening = false,
                            lastError = "Inbound listener auth check cancelled before completion."
                        )
                    }
                } else {
                    current
                }
            }
            throw ce
        } catch (t: Throwable) {
            val errMsg = "Inbound listener auth/startup failed: ${t.message ?: t::class.java.simpleName}"
            Log.e(TAG, errMsg, t)
            stopListeningWithState(
                status = InboundSyncStatus.ERROR,
                membershipStatus = preverifiedMembership?.status ?: CloudAuthManager.MembershipStatus.DENIED,
                role = preverifiedMembership?.role,
                error = errMsg
            )
            false
        }
    }

    /**
     * Starts listening to remote changes across all authorized collections from Firestore.
     * Fails closed unless `startListeningIfAuthorized` has verified active ADMIN/MANAGER membership.
     */
    fun startListening(): Boolean {
        synchronized(listenerLock) {
            val activeAuth = verifiedMembership
            if (activeAuth == null || !activeAuth.isAuthorized || activeAuth.role !in setOf(
                    CloudAuthManager.UserRole.ADMIN,
                    CloudAuthManager.UserRole.MANAGER
                )
            ) {
                val blockedStatus = if (activeAuth == null || activeAuth.uid.isNullOrBlank()) {
                    InboundSyncStatus.BLOCKED_UNAUTHENTICATED
                } else {
                    InboundSyncStatus.BLOCKED_UNAUTHORIZED
                }
                Log.w(TAG, "Refusing startListening() without verified active membership in $orgId.")
                _syncState.update {
                    it.copy(
                        status = blockedStatus,
                        isListening = false,
                        activeCollectionCount = 0,
                        lastError = "Inbound listener requires verified organization membership."
                    )
                }
                return false
            }

            if (listenerRegistrations.isNotEmpty()) {
                Log.d(TAG, "Inbound listeners are already active for uid=${activeAuth.uid}")
                _syncState.update {
                    it.copy(
                        status = InboundSyncStatus.LISTENING,
                        authorizedUid = activeAuth.uid,
                        membershipStatus = activeAuth.status,
                        role = activeAuth.role,
                        isListening = true,
                        activeCollectionCount = listenerRegistrations.size,
                        lastError = null
                    )
                }
                return true
            }

            val firestore = getFirestore()
            if (firestore == null) {
                _syncState.update {
                    it.copy(
                        status = InboundSyncStatus.ERROR,
                        isListening = false,
                        activeCollectionCount = 0,
                        lastError = "Named Firestore instance is unavailable."
                    )
                }
                return false
            }

            val sessionJob = SupervisorJob(rootJob)
            val sessionScope = CoroutineScope(sessionJob + Dispatchers.IO)
            activeSessionJob = sessionJob

            val orgRef = firestore
                .collection(FirestoreCollections.ORGANIZATIONS)
                .document(orgId)

            val createdRegs = mutableListOf<ListenerRegistration>()
            try {
                for (collectionName in ADMIN_MANAGER_LIVE_COLLECTIONS) {
                    val reg = orgRef.collection(collectionName).addSnapshotListener { snapshot, error ->
                        if (error != null) {
                            Log.e(
                                TAG,
                                "Firestore snapshot listener error on $collectionName (${error.code}): ${error.message}",
                                error
                            )
                            if (error.code == FirebaseFirestoreException.Code.PERMISSION_DENIED ||
                                error.code == FirebaseFirestoreException.Code.UNAUTHENTICATED
                            ) {
                                stopListeningWithState(
                                    status = InboundSyncStatus.BLOCKED_UNAUTHORIZED,
                                    membershipStatus = activeAuth.status,
                                    role = activeAuth.role,
                                    error = error.message ?: "Firestore permission denied."
                                )
                            } else {
                                _syncState.update {
                                    it.copy(
                                        lastError = error.message ?: "Temporary sync interruption; waiting for reconnect."
                                    )
                                }
                            }
                            return@addSnapshotListener
                        }

                        _syncState.update { current ->
                            if (current.status == InboundSyncStatus.BLOCKED_UNAUTHORIZED ||
                                current.status == InboundSyncStatus.BLOCKED_UNAUTHENTICATED ||
                                activeSessionJob !== sessionJob
                            ) {
                                current
                            } else {
                                current.copy(
                                    status = InboundSyncStatus.LISTENING,
                                    isListening = true,
                                    lastError = null
                                )
                            }
                        }

                        if (snapshot == null || snapshot.documentChanges.isEmpty()) {
                            return@addSnapshotListener
                        }

                        val relevantDocs = snapshot.documentChanges
                            .filter {
                                (it.type == DocumentChange.Type.ADDED || it.type == DocumentChange.Type.MODIFIED) &&
                                    !it.document.metadata.hasPendingWrites()
                            }
                            .map { it.document.id to it.document.data }

                        if (relevantDocs.isEmpty()) return@addSnapshotListener

                        sessionScope.launch {
                            if (activeSessionJob !== sessionJob) return@launch
                            processInboundCollectionSnapshot(collectionName, relevantDocs)
                        }
                    }
                    createdRegs += reg
                }
            } catch (t: Throwable) {
                createdRegs.forEach { runCatching { it.remove() } }
                sessionJob.cancel()
                activeSessionJob = null
                val errMsg = "Failed to register Firestore listeners: ${t.message ?: t::class.java.simpleName}"
                Log.e(TAG, errMsg, t)
                _syncState.update {
                    it.copy(
                        status = InboundSyncStatus.ERROR,
                        authorizedUid = activeAuth.uid,
                        membershipStatus = activeAuth.status,
                        role = activeAuth.role,
                        isListening = false,
                        activeCollectionCount = 0,
                        lastError = errMsg
                    )
                }
                return false
            }

            listenerRegistrations.addAll(createdRegs)
            _syncState.update {
                it.copy(
                    status = InboundSyncStatus.LISTENING,
                    authorizedUid = activeAuth.uid,
                    membershipStatus = activeAuth.status,
                    role = activeAuth.role,
                    isListening = true,
                    activeCollectionCount = listenerRegistrations.size,
                    lastError = null
                )
            }
            Log.i(
                TAG,
                "Started ${listenerRegistrations.size} Firestore inbound snapshot listeners for organizations/$orgId (uid=${activeAuth.uid})"
            )
            return true
        }
    }

    /**
     * Stops listening to remote changes and cancels active snapshot jobs.
     */
    fun stopListening() {
        stopListeningWithState(
            status = InboundSyncStatus.IDLE,
            membershipStatus = CloudAuthManager.MembershipStatus.UNAUTHENTICATED,
            role = null,
            error = null
        )
    }

    /**
     * Complete lifecycle teardown (for ViewModel.onCleared()).
     */
    fun shutdown() {
        stopListening()
        pendingRawBlockFinancials.clear()
        pendingFinishedSlabFinancials.clear()
        pendingCuttingRecordFinancials.clear()
        rootJob.cancel()
        Log.i(TAG, "Shutdown FirestoreInboundSyncManager and cancelled root coroutine scope")
    }

    private fun stopListeningWithState(
        status: InboundSyncStatus,
        membershipStatus: CloudAuthManager.MembershipStatus,
        role: CloudAuthManager.UserRole?,
        error: String?
    ) {
        synchronized(listenerLock) {
            listenerRegistrations.forEach { runCatching { it.remove() } }
            listenerRegistrations.clear()
            activeSessionJob?.cancel()
            activeSessionJob = null
            verifiedMembership = null
            _syncState.update {
                it.copy(
                    status = status,
                    authorizedUid = null,
                    membershipStatus = membershipStatus,
                    role = role,
                    isListening = false,
                    activeCollectionCount = 0,
                    lastError = error,
                    lastConflictMessage = if (status == InboundSyncStatus.IDLE || status == InboundSyncStatus.BLOCKED_UNAUTHENTICATED) {
                        null
                    } else {
                        it.lastConflictMessage
                    }
                )
            }
            Log.i(TAG, "Stopped Firestore inbound snapshot listeners (status=$status)")
        }
    }

    /**
     * Checks if listeners are currently active.
     */
    fun isListening(): Boolean = synchronized(listenerLock) { listenerRegistrations.isNotEmpty() }

    /**
     * Routes an inbound Firestore collection snapshot batch to the matching Room v6 merge handler.
     */
    suspend fun processInboundCollectionSnapshot(
        collectionName: String,
        documents: List<Pair<String, Map<String, Any?>>>
    ) {
        if (documents.isEmpty()) return
        if (collectionName == FirestoreCollections.TRANSACTIONS) {
            processSnapshotBatch(documents)
            return
        }
        val ordered = documents.sortedBy { it.first }
        for ((docId, data) in ordered) {
            try {
                processInboundNonTransactionDocument(collectionName, docId, data)
            } catch (e: Exception) {
                Log.e(TAG, "Error processing inbound $collectionName/$docId", e)
                _syncState.update { it.copy(lastError = "Failed processing $collectionName/$docId: ${e.message}") }
            }
        }
    }

    suspend fun processInboundNonTransactionDocument(
        collectionName: String,
        docId: String,
        data: Map<String, Any?>
    ): Boolean = withContext(Dispatchers.IO) {
        processingMutex.withLock {
            db.withTransaction {
                when (collectionName) {
                    FirestoreCollections.STONE_COLORS -> applyInboundStoneColorInternal(docId, data)
                    FirestoreCollections.SLAB_WIDTHS -> applyInboundSlabWidthInternal(docId, data)
                    FirestoreCollections.ACCOUNTS -> applyInboundAccountInternal(docId, data)
                    FirestoreCollections.RAW_BLOCKS -> applyInboundRawBlockInternal(docId, data)
                    FirestoreCollections.RAW_BLOCK_FINANCIALS -> applyInboundRawBlockFinancialInternal(docId, data)
                    FirestoreCollections.FINISHED_SLABS -> applyInboundFinishedSlabInternal(docId, data)
                    FirestoreCollections.FINISHED_SLAB_FINANCIALS -> applyInboundFinishedSlabFinancialInternal(docId, data)
                    FirestoreCollections.CUTTING_RECORDS -> applyInboundCuttingRecordInternal(docId, data)
                    FirestoreCollections.CUTTING_RECORD_FINANCIALS -> applyInboundCuttingRecordFinancialInternal(docId, data)
                    else -> false
                }
            }
        }
    }

    /**
     * Processes a batch of remote Firestore documents in deterministic accounting order
     * (purchases -> freight/cutting -> sales/payments -> reversal entries last).
     */
    suspend fun processSnapshotBatch(documents: List<Pair<String, Map<String, Any?>>>) {
        if (documents.isEmpty()) return
        val sortedDocs = documents.sortedWith(
            compareBy<Pair<String, Map<String, Any?>>> { (docId, data) ->
                val isReversalDoc = docId.startsWith("REV-") ||
                    !(data["reversalOfTxnId"] as? String).isNullOrBlank() ||
                    (data["isReversed"] as? Boolean == true)
                when {
                    isReversalDoc -> 4
                    (data["type"] as? String).equals(TransactionType.PURCHASE.name, ignoreCase = true) -> 0
                    (data["type"] as? String).equals(TransactionType.FREIGHT.name, ignoreCase = true) ||
                        (data["type"] as? String).equals(TransactionType.CUTTING_CHARGES.name, ignoreCase = true) -> 1
                    else -> 2
                }
            }.thenBy { (_, data) ->
                parseTimestampMs(data["createdAt"], data["dateString"] as? String)
                    .takeIf { it > 0L } ?: parseTimestampMs(data["date"], data["dateString"] as? String)
            }.thenBy { it.first }
        )

        for ((docId, data) in sortedDocs) {
            try {
                processInboundDocument(docId, data)
            } catch (e: Exception) {
                Log.e(TAG, "Error processing inbound transaction $docId", e)
                _syncState.update { it.copy(lastError = "Failed processing $docId: ${e.message}") }
            }
        }
    }

    /**
     * Maps and atomically applies a raw Firestore document map inside `processingMutex` and `db.withTransaction`.
     */
    suspend fun processInboundDocument(docId: String, data: Map<String, Any?>): Boolean =
        withContext(Dispatchers.IO) {
            processingMutex.withLock {
                db.withTransaction {
                    val resolvedId = (data["id"] as? String)?.takeIf { it.isNotBlank() } ?: docId
                    val existing = db.transactionDao().getTransactionById(resolvedId)
                    val mapped = mapDocumentToTransaction(docId, data, existing)
                    processInboundTransactionInternal(mapped, existing)
                }
            }
        }

    /**
     * Safely and atomically applies the remote transaction to Room without echo-uploading back to Firestore.
     */
    suspend fun processInboundTransaction(incomingTxn: TransactionEntity): Boolean =
        withContext(Dispatchers.IO) {
            processingMutex.withLock {
                db.withTransaction {
                    val existing = db.transactionDao().getTransactionById(incomingTxn.id)
                    processInboundTransactionInternal(incomingTxn, existing)
                }
            }
        }

    private suspend fun processInboundTransactionInternal(
        incomingTxn: TransactionEntity,
        existing: TransactionEntity?
    ): Boolean {
        val normalized = normalizeIncomingTransaction(incomingTxn, existing)

        // 1. Dedicated reversal audit record (`REV-*` or `reversalOfTxnId != null`):
        // Never pass a `REV-*` voucher to `AccountingEngine.postTransaction` (that would post forward entries!).
        if (normalized.id.startsWith("REV-") || !normalized.reversalOfTxnId.isNullOrBlank()) {
            if (existing != null) {
                Log.d(TAG, "Skipping duplicate inbound reversal audit record: ${normalized.id}")
                _syncState.update { it.copy(skippedDuplicateCount = it.skippedDuplicateCount + 1) }
                return false
            }

            val targetId = normalized.reversalOfTxnId?.takeIf { it.isNotBlank() }
                ?: normalized.id.removePrefix("REV-")
            val targetTxn = db.transactionDao().getTransactionById(targetId)

            if (targetTxn != null && !targetTxn.isReversed) {
                if (hasUnsyncedLocalEntityChanges(targetId, targetTxn.blockNumber, targetTxn.slabId)) {
                    val conflictMsg = "Conflict guard: skipped remote reversal ${normalized.id}; local changes for $targetId are still pending upload."
                    Log.w(TAG, conflictMsg)
                    _syncState.update {
                        it.copy(
                            skippedConflictCount = it.skippedConflictCount + 1,
                            lastConflictMessage = conflictMsg
                        )
                    }
                    return false
                }
                val reason = normalized.notes?.takeIf { it.isNotBlank() }
                    ?: normalized.description.ifBlank { "Remote reversal synced from Firestore" }
                val revResult = accountingEngine.reverseTransactionWithResult(targetId, reason)
                if (!revResult.success) {
                    Log.w(TAG, "Inbound reversal for $targetId blocked: ${revResult.message}")
                    _syncState.update { it.copy(lastError = revResult.message) }
                    return false
                }
                _syncState.update {
                    it.copy(
                        processedCount = it.processedCount + 1,
                        lastSyncedAtMs = System.currentTimeMillis()
                    )
                }
                return true
            }

            // Target already reversed (e.g., via parent MODIFIED isReversed=true) or absent:
            // Persist the reversal audit row idempotently without adding duplicate journal lines.
            db.transactionDao().insertTransaction(normalized.copy(isReversed = true))
            _syncState.update {
                it.copy(
                    processedCount = it.processedCount + 1,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
            }
            return true
        }

        // 2. Duplicate / unchanged echo detection across ALL business fields
        if (existing != null && areTransactionsEquivalent(existing, normalized)) {
            Log.d(TAG, "Skipping duplicate or unchanged echo transaction: ${normalized.id}")
            _syncState.update { it.copy(skippedDuplicateCount = it.skippedDuplicateCount + 1) }
            return false
        }

        // 2b. Unsynced local edit conflict protection: never overwrite Room v6 records that have
        // pending, failed, or conflicted outbound mutations waiting in sync_queue.
        if (hasUnsyncedLocalEntityChanges(
                txnId = normalized.id,
                blockNumber = normalized.blockNumber ?: existing?.blockNumber,
                slabId = normalized.slabId ?: existing?.slabId
            )
        ) {
            val conflictMsg = "Conflict guard: preserved local unsynced changes for ${normalized.id}; remote update skipped."
            Log.w(TAG, conflictMsg)
            _syncState.update {
                it.copy(
                    skippedConflictCount = it.skippedConflictCount + 1,
                    lastConflictMessage = conflictMsg
                )
            }
            return false
        }

        // 3. Remote modification marking an active transaction as reversed (`isReversed = true`)
        if (existing != null && !existing.isReversed && normalized.isReversed) {
            val reason = normalized.notes?.takeIf { it.isNotBlank() }
                ?: "Reversed remotely via Firestore"
            val revResult = accountingEngine.reverseTransactionWithResult(existing.id, reason)
            if (!revResult.success) {
                Log.w(TAG, "Inbound reversal for ${existing.id} blocked: ${revResult.message}")
                _syncState.update { it.copy(lastError = revResult.message) }
                return false
            }
            _syncState.update {
                it.copy(
                    processedCount = it.processedCount + 1,
                    lastSyncedAtMs = System.currentTimeMillis()
                )
            }
            return true
        }

        // 4. Already reversed locally — never un-reverse or re-post accounting lines
        if (existing != null && existing.isReversed) {
            Log.d(TAG, "Ignoring modification to already-reversed transaction: ${existing.id}")
            _syncState.update { it.copy(skippedDuplicateCount = it.skippedDuplicateCount + 1) }
            return false
        }

        // 5. Brand-new transaction arriving already flagged `isReversed = true`
        if (existing == null && normalized.isReversed) {
            val existingRev = db.transactionDao().getTransactionById("REV-${normalized.id}")
            if (existingRev != null) {
                db.transactionDao().insertTransaction(normalized.copy(isReversed = true))
                _syncState.update {
                    it.copy(
                        processedCount = it.processedCount + 1,
                        lastSyncedAtMs = System.currentTimeMillis()
                    )
                }
                return true
            }
            // Post forward then immediately reverse atomically inside the same Room transaction
            accountingEngine.postTransaction(normalized.copy(isReversed = false))
            val revResult = accountingEngine.reverseTransactionWithResult(
                normalized.id,
                normalized.notes?.takeIf { it.isNotBlank() } ?: "Historical remote reversal"
            )
            if (revResult.success) {
                _syncState.update {
                    it.copy(
                        processedCount = it.processedCount + 1,
                        lastSyncedAtMs = System.currentTimeMillis()
                    )
                }
            } else {
                _syncState.update { it.copy(lastError = revResult.message) }
            }
            return revResult.success
        }

        // 6. Active transaction (ADDED or MODIFIED):
        // AccountingEngine.postTransaction atomically deletes old JE-${txn.id} lines & header
        // and applies exact inventory/payment deltas so edits never duplicate journal lines or stock deductions.
        Log.i(TAG, "Applying inbound remote transaction ${normalized.id} (${normalized.type}) atomically...")
        accountingEngine.postTransaction(normalized)

        // Note: Inbound transactions from Firestore are NOT added to sync_queue, preventing echo upload loops.
        _syncState.update {
            it.copy(
                processedCount = it.processedCount + 1,
                lastSyncedAtMs = System.currentTimeMillis()
            )
        }
        Log.i(TAG, "Successfully processed inbound transaction ${normalized.id} atomically")
        return true
    }

    private suspend fun hasUnsyncedLocalEntityChanges(
        txnId: String,
        blockNumber: String?,
        slabId: String?
    ): Boolean {
        if (hasUnsyncedQueueItems(listOf("TRANSACTION", "TRANSACTIONS"), txnId)) {
            return true
        }
        val cleanBlock = blockNumber?.trim()?.takeIf { it.isNotBlank() }
        if (cleanBlock != null &&
            hasUnsyncedQueueItems(
                listOf("RAW_BLOCK", "RAW_BLOCKS", "RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS"),
                cleanBlock,
                CloudMigrationDryRunEngine.sanitizeFirestoreDocId(cleanBlock)
            )
        ) {
            return true
        }
        val cleanSlab = slabId?.trim()?.takeIf { it.isNotBlank() }
        if (cleanSlab != null &&
            hasUnsyncedQueueItems(
                listOf("FINISHED_SLAB", "FINISHED_SLABS", "FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS"),
                cleanSlab,
                CloudMigrationDryRunEngine.sanitizeFirestoreDocId(cleanSlab)
            )
        ) {
            return true
        }
        return false
    }

    private suspend fun hasUnsyncedQueueItems(
        entityTypes: List<String>,
        vararg candidateIds: String?
    ): Boolean {
        val syncDao = db.syncQueueDao()
        val ids = candidateIds.mapNotNull { it?.trim()?.takeIf { s -> s.isNotBlank() } }.distinct()
        for (id in ids) {
            if (syncDao.getUnsyncedItemsForEntity(entityTypes, id).isNotEmpty()) {
                return true
            }
        }
        return false
    }

    fun clearConflictStatus() {
        _syncState.update { it.copy(lastConflictMessage = null) }
    }

    suspend fun fetchAndApplySingleDocument(
        collectionName: String,
        docId: String
    ): Boolean = withContext(Dispatchers.IO) {
        val fs = getFirestore() ?: return@withContext false
        val ref = fs.collection(FirestoreCollections.ORGANIZATIONS)
            .document(orgId)
            .collection(collectionName)
            .document(docId)
        val snap = runCatching { ref.get(Source.SERVER).await() }.getOrElse {
            runCatching { ref.get().await() }.getOrNull()
        } ?: return@withContext false
        if (!snap.exists()) return@withContext false
        val data = snap.data ?: return@withContext false
        val applied = if (collectionName == FirestoreCollections.TRANSACTIONS) {
            processInboundDocument(snap.id, data)
        } else {
            processInboundNonTransactionDocument(collectionName, snap.id, data)
        }
        if (db.syncQueueDao().getUnsyncedCountAll() == 0) {
            clearConflictStatus()
        }
        applied
    }

    private fun recordInboundProcessed() {
        _syncState.update {
            it.copy(
                processedCount = it.processedCount + 1,
                lastSyncedAtMs = System.currentTimeMillis(),
                lastError = null
            )
        }
    }

    private fun recordInboundDuplicate(): Boolean {
        _syncState.update { it.copy(skippedDuplicateCount = it.skippedDuplicateCount + 1) }
        return false
    }

    private fun recordInboundConflict(entityLabel: String): Boolean {
        val conflictMsg = "Conflict guard: preserved local unsynced changes for $entityLabel; remote update skipped."
        Log.w(TAG, conflictMsg)
        _syncState.update {
            it.copy(
                skippedConflictCount = it.skippedConflictCount + 1,
                lastConflictMessage = conflictMsg
            )
        }
        return false
    }

    private fun approxEq(a: Double?, b: Double?): Boolean {
        if (a == null && b == null) return true
        return abs((a ?: 0.0) - (b ?: 0.0)) < 0.0001
    }

    private fun textEq(a: String?, b: String?): Boolean = (a ?: "") == (b ?: "")

    private suspend fun applyInboundStoneColorInternal(docId: String, data: Map<String, Any?>): Boolean {
        val rawName = (data["name"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: docId.removePrefix("color_").replace("_", " ").trim()
        if (rawName.isBlank()) return false

        if (hasUnsyncedQueueItems(listOf("STONE_COLOR", "STONE_COLORS"), rawName, docId, "color_$rawName")) {
            return recordInboundConflict("STONE_COLOR/$rawName")
        }

        val description = (data["description"] as? String) ?: ""
        val isActive = (data["isActive"] as? Boolean) ?: true
        val hexCode = (data["hexCode"] as? String)?.takeIf { it.isNotBlank() } ?: "#D4AF37"

        val existing = db.stoneColorDao().getAllStoneColorsSync()
            .firstOrNull { it.name.trim().equals(rawName, ignoreCase = true) }
        val resolvedName = existing?.name ?: rawName
        val incoming = StoneColorEntity(
            name = resolvedName,
            description = description,
            isActive = isActive,
            hexCode = hexCode
        )
        if (existing != null &&
            existing.description == incoming.description &&
            existing.isActive == incoming.isActive &&
            existing.hexCode == incoming.hexCode
        ) {
            return recordInboundDuplicate()
        }

        db.stoneColorDao().insertStoneColor(incoming)
        recordInboundProcessed()
        return true
    }

    private suspend fun applyInboundSlabWidthInternal(docId: String, data: Map<String, Any?>): Boolean {
        val widthInches = (data["widthInches"] as? Number)?.toDouble()
            ?: docId.removePrefix("width_").replace("_", ".").toDoubleOrNull()
            ?: return false
        if (!widthInches.isFinite() || widthInches <= 0.0) return false

        val widthKey = String.format(Locale.US, "%.2f", widthInches).replace(".", "_")
        if (hasUnsyncedQueueItems(listOf("SLAB_WIDTH", "SLAB_WIDTHS"), docId, "width_$widthKey", widthInches.toString())) {
            return recordInboundConflict("SLAB_WIDTH/$widthInches")
        }

        val isCustom = (data["isCustom"] as? Boolean) ?: true
        val isActive = (data["isActive"] as? Boolean) ?: true
        val existing = db.slabWidthDao().getAllWidthsSync()
            .firstOrNull { abs(it.widthInches - widthInches) < 0.001 }
        if (existing != null && existing.isCustom == isCustom && existing.isActive == isActive) {
            return recordInboundDuplicate()
        }

        db.slabWidthDao().insertWidth(
            SlabWidthEntity(
                widthInches = existing?.widthInches ?: widthInches,
                isCustom = isCustom,
                isActive = isActive
            )
        )
        recordInboundProcessed()
        return true
    }

    private suspend fun applyInboundAccountInternal(docId: String, data: Map<String, Any?>): Boolean {
        val resolvedId = (data["id"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: docId
        if (hasUnsyncedQueueItems(listOf("ACCOUNT", "ACCOUNTS"), resolvedId, docId)) {
            return recordInboundConflict("ACCOUNT/$resolvedId")
        }

        val existingById = db.accountDao().getAccountById(resolvedId)
        val rawName = (data["name"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: existingById?.name
            ?: resolvedId
        val existingByName = if (existingById == null) db.accountDao().getAccountByName(rawName) else null
        val existing = existingById ?: existingByName

        // Respect unique(name) Room index if another account already holds this exact name
        val incoming = AccountEntity(
            id = existing?.id ?: resolvedId,
            code = (data["code"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.code ?: "",
            name = rawName,
            category = (data["category"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.category ?: "ASSET",
            subCategory = (data["subCategory"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.subCategory ?: "CASH",
            partyType = (data["partyType"] as? String) ?: existing?.partyType,
            isSystem = (data["isSystem"] as? Boolean) ?: existing?.isSystem ?: false,
            isActive = (data["isActive"] as? Boolean) ?: existing?.isActive ?: true,
            openingBalance = (data["openingBalance"] as? Number)?.toDouble() ?: existing?.openingBalance ?: 0.0
        )

        if (existing != null &&
            existing.code == incoming.code &&
            existing.name == incoming.name &&
            existing.category == incoming.category &&
            existing.subCategory == incoming.subCategory &&
            textEq(existing.partyType, incoming.partyType) &&
            existing.isSystem == incoming.isSystem &&
            existing.isActive == incoming.isActive &&
            approxEq(existing.openingBalance, incoming.openingBalance)
        ) {
            return recordInboundDuplicate()
        }

        db.accountDao().insertAccount(incoming)
        recordInboundProcessed()
        return true
    }

    private suspend fun findExistingRawBlock(blockNumber: String, docId: String): RawBlockEntity? {
        return db.inventoryDao().getRawBlock(blockNumber)
            ?: db.inventoryDao().getRawBlock(docId)
            ?: db.inventoryDao().getAllRawBlocksSync().firstOrNull {
                it.blockNumber.trim().equals(blockNumber.trim(), ignoreCase = true) ||
                    CloudMigrationDryRunEngine.sanitizeFirestoreDocId(it.blockNumber) == docId
            }
    }

    private suspend fun applyInboundRawBlockInternal(docId: String, data: Map<String, Any?>): Boolean {
        val blockNumber = (data["blockNumber"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: docId
        if (hasUnsyncedQueueItems(
                listOf("RAW_BLOCK", "RAW_BLOCKS", "RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS"),
                blockNumber,
                docId
            )
        ) {
            return recordInboundConflict("RAW_BLOCK/$blockNumber")
        }

        val existing = findExistingRawBlock(blockNumber, docId)
        val cachedFin = pendingRawBlockFinancials.remove(docId)
            ?: pendingRawBlockFinancials.remove(blockNumber)

        val purchaseDate = parseTimestampMs(data["purchaseDate"], data["purchaseDateString"] as? String)
            .takeIf { it > 0L } ?: existing?.purchaseDate ?: System.currentTimeMillis()
        val purchaseDateString = (data["purchaseDateString"] as? String)?.takeIf { it.isNotBlank() }
            ?: existing?.purchaseDateString
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(purchaseDate))

        val base = existing ?: RawBlockEntity(
            blockNumber = blockNumber,
            purchaseDate = purchaseDate,
            purchaseDateString = purchaseDateString,
            supplierName = (cachedFin?.get("supplierName") as? String) ?: "",
            stoneColor = (data["stoneColor"] as? String) ?: "Stone",
            vehicleNumber = (data["vehicleNumber"] as? String) ?: "",
            weightTons = (data["weightTons"] as? Number)?.toDouble() ?: 0.0,
            ratePerTon = (cachedFin?.get("ratePerTon") as? Number)?.toDouble() ?: 0.0,
            purchaseCost = (cachedFin?.get("purchaseCost") as? Number)?.toDouble() ?: 0.0,
            freightCost = (cachedFin?.get("freightCost") as? Number)?.toDouble() ?: 0.0,
            totalLandedCost = (cachedFin?.get("totalLandedCost") as? Number)?.toDouble() ?: 0.0,
            cuttingCost = (cachedFin?.get("cuttingCost") as? Number)?.toDouble() ?: 0.0,
            additionalCuttingCharges = (cachedFin?.get("additionalCuttingCharges") as? Number)?.toDouble() ?: 0.0,
            totalProductionCost = (cachedFin?.get("totalProductionCost") as? Number)?.toDouble() ?: 0.0,
            saleAmount = (cachedFin?.get("saleAmount") as? Number)?.toDouble(),
            buyerName = cachedFin?.get("buyerName") as? String,
            costPerSqft = (cachedFin?.get("costPerSqft") as? Number)?.toDouble() ?: 0.0,
            provisionalRate = (cachedFin?.get("provisionalRate") as? Number)?.toDouble() ?: 0.0
        )

        val mergedWithPendingFin = if (cachedFin != null && existing != null) {
            mergeRawBlockFinancialFields(base, cachedFin)
        } else {
            base
        }

        val merged = mergedWithPendingFin.copy(
            purchaseDate = purchaseDate,
            purchaseDateString = purchaseDateString,
            stoneColor = (data["stoneColor"] as? String)?.takeIf { it.isNotBlank() } ?: mergedWithPendingFin.stoneColor,
            vehicleNumber = (data["vehicleNumber"] as? String) ?: mergedWithPendingFin.vehicleNumber,
            weightTons = (data["weightTons"] as? Number)?.toDouble() ?: mergedWithPendingFin.weightTons,
            cuttingStatus = (data["cuttingStatus"] as? String)?.takeIf { it.isNotBlank() } ?: mergedWithPendingFin.cuttingStatus,
            notes = (data["notes"] as? String) ?: mergedWithPendingFin.notes,
            cuttingCompany = if (data.containsKey("cuttingCompany")) data["cuttingCompany"] as? String else mergedWithPendingFin.cuttingCompany,
            saleDateString = if (data.containsKey("saleDateString")) data["saleDateString"] as? String else mergedWithPendingFin.saleDateString,
            producedSqft = (data["producedSqft"] as? Number)?.toDouble() ?: mergedWithPendingFin.producedSqft,
            purchaseStatus = (data["purchaseStatus"] as? String)?.takeIf { it.isNotBlank() } ?: mergedWithPendingFin.purchaseStatus,
            auditHistoryJson = (data["auditHistoryJson"] as? String) ?: mergedWithPendingFin.auditHistoryJson
        )

        if (existing != null && existing == merged) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertRawBlock(merged)
        recordInboundProcessed()
        return true
    }

    private fun mergeRawBlockFinancialFields(base: RawBlockEntity, data: Map<String, Any?>): RawBlockEntity {
        return base.copy(
            supplierName = (data["supplierName"] as? String) ?: base.supplierName,
            ratePerTon = (data["ratePerTon"] as? Number)?.toDouble() ?: base.ratePerTon,
            purchaseCost = (data["purchaseCost"] as? Number)?.toDouble() ?: base.purchaseCost,
            freightCost = (data["freightCost"] as? Number)?.toDouble() ?: base.freightCost,
            totalLandedCost = (data["totalLandedCost"] as? Number)?.toDouble() ?: base.totalLandedCost,
            cuttingCost = (data["cuttingCost"] as? Number)?.toDouble() ?: base.cuttingCost,
            additionalCuttingCharges = (data["additionalCuttingCharges"] as? Number)?.toDouble() ?: base.additionalCuttingCharges,
            totalProductionCost = (data["totalProductionCost"] as? Number)?.toDouble() ?: base.totalProductionCost,
            costPerSqft = (data["costPerSqft"] as? Number)?.toDouble() ?: base.costPerSqft,
            saleAmount = if (data.containsKey("saleAmount")) (data["saleAmount"] as? Number)?.toDouble() else base.saleAmount,
            buyerName = if (data.containsKey("buyerName")) data["buyerName"] as? String else base.buyerName,
            provisionalRate = (data["provisionalRate"] as? Number)?.toDouble() ?: base.provisionalRate
        )
    }

    private suspend fun applyInboundRawBlockFinancialInternal(docId: String, data: Map<String, Any?>): Boolean {
        val blockNumber = (data["blockNumber"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: docId
        if (hasUnsyncedQueueItems(
                listOf("RAW_BLOCK", "RAW_BLOCKS", "RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS"),
                blockNumber,
                docId
            )
        ) {
            return recordInboundConflict("RAW_BLOCK_FINANCIAL/$blockNumber")
        }

        val existing = findExistingRawBlock(blockNumber, docId)
        if (existing == null) {
            pendingRawBlockFinancials[docId] = data
            return false
        }

        val updated = mergeRawBlockFinancialFields(existing, data)
        if (existing == updated) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertRawBlock(updated)
        recordInboundProcessed()
        return true
    }

    private suspend fun findExistingFinishedSlab(slabId: String, docId: String): FinishedSlabEntity? {
        return db.inventoryDao().getFinishedSlab(slabId)
            ?: db.inventoryDao().getFinishedSlab(docId)
            ?: db.inventoryDao().getAllFinishedSlabsSync().firstOrNull {
                CloudMigrationDryRunEngine.sanitizeFirestoreDocId(it.slabId) == docId
            }
    }

    private suspend fun applyInboundFinishedSlabInternal(docId: String, data: Map<String, Any?>): Boolean {
        val slabId = (data["slabId"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: docId
        if (hasUnsyncedQueueItems(
                listOf("FINISHED_SLAB", "FINISHED_SLABS", "FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS"),
                slabId,
                docId
            )
        ) {
            return recordInboundConflict("FINISHED_SLAB/$slabId")
        }

        val existing = findExistingFinishedSlab(slabId, docId)
        val cachedFin = pendingFinishedSlabFinancials.remove(docId)
            ?: pendingFinishedSlabFinancials.remove(slabId)

        val dateProduced = parseTimestampMs(data["dateProduced"])
            .takeIf { it > 0L } ?: existing?.dateProduced ?: System.currentTimeMillis()
        val costPerSqft = (cachedFin?.get("costPerSqft") as? Number)?.toDouble()
            ?: existing?.costPerSqft ?: 0.0
        val sellingRatePerSqft = (cachedFin?.get("sellingRatePerSqft") as? Number)?.toDouble()
            ?: existing?.sellingRatePerSqft ?: 0.0

        val totalSqft = (data["totalSqft"] as? Number)?.toDouble() ?: existing?.totalSqft ?: 0.0
        val soldSqft = (data["soldSqft"] as? Number)?.toDouble() ?: existing?.soldSqft ?: 0.0
        val availableSqft = (data["availableSqft"] as? Number)?.toDouble()
            ?: existing?.availableSqft
            ?: (totalSqft - soldSqft).coerceAtLeast(0.0)

        val merged = FinishedSlabEntity(
            slabId = existing?.slabId ?: slabId,
            blockNumber = (data["blockNumber"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.blockNumber ?: "",
            stoneColor = (data["stoneColor"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.stoneColor ?: "Stone",
            dateProduced = dateProduced,
            totalSqft = totalSqft,
            soldSqft = soldSqft,
            availableSqft = availableSqft,
            costPerSqft = costPerSqft,
            sellingRatePerSqft = sellingRatePerSqft,
            status = (data["status"] as? String)?.takeIf { it.isNotBlank() } ?: existing?.status ?: "IN_STOCK",
            lengthInches = (data["lengthInches"] as? Number)?.toDouble() ?: existing?.lengthInches ?: 0.0,
            widthInches = (data["widthInches"] as? Number)?.toDouble() ?: existing?.widthInches ?: 0.0,
            quantityPieces = (data["quantityPieces"] as? Number)?.toInt() ?: existing?.quantityPieces ?: 1,
            notes = (data["notes"] as? String) ?: existing?.notes ?: ""
        )

        if (existing != null && existing == merged) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertFinishedSlab(merged)
        recordInboundProcessed()
        return true
    }

    private suspend fun applyInboundFinishedSlabFinancialInternal(docId: String, data: Map<String, Any?>): Boolean {
        val slabId = (data["slabId"] as? String)?.trim()?.takeIf { it.isNotBlank() } ?: docId
        if (hasUnsyncedQueueItems(
                listOf("FINISHED_SLAB", "FINISHED_SLABS", "FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS"),
                slabId,
                docId
            )
        ) {
            return recordInboundConflict("FINISHED_SLAB_FINANCIAL/$slabId")
        }

        val existing = findExistingFinishedSlab(slabId, docId)
        if (existing == null) {
            pendingFinishedSlabFinancials[docId] = data
            return false
        }

        val updated = existing.copy(
            costPerSqft = (data["costPerSqft"] as? Number)?.toDouble() ?: existing.costPerSqft,
            sellingRatePerSqft = (data["sellingRatePerSqft"] as? Number)?.toDouble() ?: existing.sellingRatePerSqft
        )
        if (existing == updated) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertFinishedSlab(updated)
        recordInboundProcessed()
        return true
    }

    private suspend fun findExistingCuttingRecord(recordId: String, docId: String): CuttingRecordEntity? {
        return db.inventoryDao().getCuttingRecordById(recordId)
            ?: db.inventoryDao().getCuttingRecordById(docId)
            ?: db.inventoryDao().getAllCuttingRecordsSync().firstOrNull {
                CloudMigrationDryRunEngine.sanitizeFirestoreDocId(it.id) == docId
            }
    }

    private fun mergeCuttingFinancialFields(base: CuttingRecordEntity, data: Map<String, Any?>): CuttingRecordEntity {
        return base.copy(
            cutterCharges = (data["cutterCharges"] as? Number)?.toDouble() ?: base.cutterCharges,
            cuttingRatePerTon = (data["cuttingRatePerTon"] as? Number)?.toDouble() ?: base.cuttingRatePerTon,
            bladeCharges = (data["bladeCharges"] as? Number)?.toDouble() ?: base.bladeCharges,
            laborCharges = (data["laborCharges"] as? Number)?.toDouble() ?: base.laborCharges,
            loadingUnloadingCharges = (data["loadingUnloadingCharges"] as? Number)?.toDouble() ?: base.loadingUnloadingCharges,
            transportCharges = (data["transportCharges"] as? Number)?.toDouble() ?: base.transportCharges,
            totalCuttingCost = (data["totalCuttingCost"] as? Number)?.toDouble() ?: base.totalCuttingCost,
            paidAmount = (data["paidAmount"] as? Number)?.toDouble() ?: base.paidAmount
        )
    }

    private suspend fun applyInboundCuttingRecordInternal(docId: String, data: Map<String, Any?>): Boolean {
        val recordId = (data["id"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: (data["recordId"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: docId
        if (hasUnsyncedQueueItems(
                listOf("CUTTING_RECORD", "CUTTING_RECORDS", "CUTTING_RECORD_FINANCIAL", "CUTTING_RECORD_FINANCIALS"),
                recordId,
                docId
            )
        ) {
            return recordInboundConflict("CUTTING_RECORD/$recordId")
        }

        val existing = findExistingCuttingRecord(recordId, docId)
        val cachedFin = pendingCuttingRecordFinancials.remove(docId)
            ?: pendingCuttingRecordFinancials.remove(recordId)

        val cuttingDate = parseTimestampMs(data["cuttingDate"], data["cuttingDateString"] as? String)
            .takeIf { it > 0L } ?: existing?.cuttingDate ?: System.currentTimeMillis()
        val cuttingDateString = (data["cuttingDateString"] as? String)?.takeIf { it.isNotBlank() }
            ?: existing?.cuttingDateString
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(cuttingDate))

        val base = existing ?: CuttingRecordEntity(
            id = recordId,
            blockNumber = (data["blockNumber"] as? String) ?: "",
            cuttingDate = cuttingDate,
            cuttingDateString = cuttingDateString,
            cutterCharges = (data["cutterCharges"] as? Number)?.toDouble() ?: 0.0,
            cutterName = (data["cutterName"] as? String) ?: "",
            status = (data["status"] as? String) ?: "PROCESSING"
        )

        val withCachedFin = if (cachedFin != null) mergeCuttingFinancialFields(base, cachedFin) else base
        val merged = mergeCuttingFinancialFields(withCachedFin, data).copy(
            blockNumber = (data["blockNumber"] as? String)?.takeIf { it.isNotBlank() } ?: withCachedFin.blockNumber,
            cuttingDate = cuttingDate,
            cuttingDateString = cuttingDateString,
            cutterName = (data["cutterName"] as? String)?.takeIf { it.isNotBlank() } ?: withCachedFin.cutterName,
            producedSqft = (data["producedSqft"] as? Number)?.toDouble() ?: withCachedFin.producedSqft,
            wasteTons = (data["wasteTons"] as? Number)?.toDouble() ?: withCachedFin.wasteTons,
            status = (data["status"] as? String)?.takeIf { it.isNotBlank() } ?: withCachedFin.status,
            notes = (data["notes"] as? String) ?: withCachedFin.notes,
            dispatchWeightTons = (data["dispatchWeightTons"] as? Number)?.toDouble() ?: withCachedFin.dispatchWeightTons,
            completionDateString = if (data.containsKey("completionDateString")) {
                data["completionDateString"] as? String
            } else {
                withCachedFin.completionDateString
            },
            wastageSqft = (data["wastageSqft"] as? Number)?.toDouble() ?: withCachedFin.wastageSqft
        )

        if (existing != null && existing == merged) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertCuttingRecord(merged)
        recordInboundProcessed()
        return true
    }

    private suspend fun applyInboundCuttingRecordFinancialInternal(docId: String, data: Map<String, Any?>): Boolean {
        val recordId = (data["recordId"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: (data["id"] as? String)?.trim()?.takeIf { it.isNotBlank() }
            ?: docId
        if (hasUnsyncedQueueItems(
                listOf("CUTTING_RECORD", "CUTTING_RECORDS", "CUTTING_RECORD_FINANCIAL", "CUTTING_RECORD_FINANCIALS"),
                recordId,
                docId
            )
        ) {
            return recordInboundConflict("CUTTING_RECORD_FINANCIAL/$recordId")
        }

        val existing = findExistingCuttingRecord(recordId, docId)
        if (existing == null) {
            pendingCuttingRecordFinancials[docId] = data
            return false
        }

        val updated = mergeCuttingFinancialFields(existing, data)
        if (existing == updated) {
            return recordInboundDuplicate()
        }

        db.inventoryDao().insertCuttingRecord(updated)
        recordInboundProcessed()
        return true
    }

    private fun normalizeIncomingTransaction(
        incoming: TransactionEntity,
        existing: TransactionEntity?
    ): TransactionEntity {
        val paid = incoming.paidAmount ?: 0.0
        val computedPaymentStatus = when {
            paid >= incoming.amount - 0.01 -> "PAID"
            paid <= 0.01 -> "UNPAID"
            else -> "PARTIALLY_PAID"
        }
        val normalizedDate = when {
            incoming.date > 0L -> incoming.date
            existing != null && existing.date > 0L -> existing.date
            else -> System.currentTimeMillis()
        }
        val normalizedCreatedAt = when {
            incoming.createdAt > 0L -> incoming.createdAt
            existing != null && existing.createdAt > 0L -> existing.createdAt
            else -> normalizedDate
        }
        val normalizedDateString = incoming.dateString.takeIf { it.isNotBlank() }
            ?: existing?.dateString?.takeIf { it.isNotBlank() }
            ?: SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(normalizedDate))

        return incoming.copy(
            date = normalizedDate,
            dateString = normalizedDateString,
            createdAt = normalizedCreatedAt,
            invoiceNumber = incoming.invoiceNumber ?: incoming.id,
            paymentStatus = incoming.paymentStatus ?: computedPaymentStatus
        )
    }

    private fun areTransactionsEquivalent(a: TransactionEntity, b: TransactionEntity): Boolean {
        fun sameDouble(x: Double?, y: Double?): Boolean {
            if (x == null && y == null) return true
            return abs((x ?: 0.0) - (y ?: 0.0)) < 0.0001
        }
        fun sameText(x: String?, y: String?): Boolean = (x ?: "") == (y ?: "")

        return a.id == b.id &&
            a.date == b.date &&
            a.dateString == b.dateString &&
            a.type == b.type &&
            sameText(a.partyName, b.partyName) &&
            a.description == b.description &&
            sameDouble(a.amount, b.amount) &&
            a.paymentMethod == b.paymentMethod &&
            sameText(a.cashAccountId, b.cashAccountId) &&
            sameText(a.targetCashAccountId, b.targetCashAccountId) &&
            sameText(a.stoneColor, b.stoneColor) &&
            sameText(a.blockNumber, b.blockNumber) &&
            sameText(a.slabId, b.slabId) &&
            sameText(a.vehicleNumber, b.vehicleNumber) &&
            sameDouble(a.weightTons, b.weightTons) &&
            sameDouble(a.ratePerTon, b.ratePerTon) &&
            sameDouble(a.squareFeet, b.squareFeet) &&
            sameDouble(a.ratePerSqft, b.ratePerSqft) &&
            sameDouble(a.freightAmount, b.freightAmount) &&
            sameDouble(a.paidAmount, b.paidAmount) &&
            sameText(a.notes, b.notes) &&
            a.isReversed == b.isReversed &&
            sameText(a.reversalOfTxnId, b.reversalOfTxnId) &&
            sameText(a.invoiceNumber, b.invoiceNumber) &&
            sameText(a.saleCategory, b.saleCategory) &&
            sameText(a.parentInvoiceId, b.parentInvoiceId) &&
            sameText(a.paymentStatus, b.paymentStatus) &&
            a.purchaseStatus == b.purchaseStatus
    }

    /**
     * Robust timestamp parser supporting Firestore Timestamp, numeric ms, Date, Map (`seconds`/`_seconds` + nanos),
     * ISO-8601 UTC/offset strings, and Android date string formats.
     * Returns 0L if no valid positive timestamp could be resolved so callers can fall back to `dateString`/`existing`.
     */
    fun parseTimestampMs(value: Any?, fallbackDateString: String? = null): Long {
        when (value) {
            is Timestamp -> {
                val ms = (value.seconds * 1000L) + (value.nanoseconds / 1_000_000L)
                if (ms > 0L) return ms
            }
            is Number -> {
                val ms = value.toLong()
                if (ms > 0L) return ms
            }
            is Date -> {
                if (value.time > 0L) return value.time
            }
            is Map<*, *> -> {
                val seconds = (value["_seconds"] as? Number ?: value["seconds"] as? Number)?.toLong()
                val nanos = (value["_nanoseconds"] as? Number ?: value["nanoseconds"] as? Number)?.toLong() ?: 0L
                if (seconds != null && seconds > 0L) {
                    return (seconds * 1000L) + (nanos / 1_000_000L)
                }
            }
            is String -> {
                val parsed = parseDateTimeStringMs(value)
                if (parsed > 0L) return parsed
            }
        }

        if (!fallbackDateString.isNullOrBlank()) {
            val parsedFallback = parseDateTimeStringMs(fallbackDateString)
            if (parsedFallback > 0L) return parsedFallback
        }

        return 0L
    }

    private fun parseDateTimeStringMs(raw: String): Long {
        val trimmed = raw.trim()
        if (trimmed.isEmpty()) return 0L

        val numeric = trimmed.toLongOrNull()
        if (numeric != null && numeric > 0L) return numeric

        // Normalize >3 fractional digits (microseconds/nanoseconds) to 3 digits for SimpleDateFormat
        val normalizedIso = ISO_FRACTIONAL_TAIL_REGEX.replace(trimmed, "$1$2")

        val utcFormats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSS'Z'",
            "yyyy-MM-dd'T'HH:mm:ss'Z'"
        )
        for (fmt in utcFormats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply {
                    isLenient = false
                    timeZone = TimeZone.getTimeZone("UTC")
                }
                val parsed = sdf.parse(normalizedIso)
                if (parsed != null && parsed.time > 0L) return parsed.time
            } catch (_: Exception) {}
        }

        val tzOrLocalFormats = listOf(
            "yyyy-MM-dd'T'HH:mm:ss.SSSXXX",
            "yyyy-MM-dd'T'HH:mm:ssXXX",
            "yyyy-MM-dd'T'HH:mm:ss.SSSZ",
            "yyyy-MM-dd'T'HH:mm:ssZ",
            "yyyy-MM-dd'T'HH:mm:ss.SSS",
            "yyyy-MM-dd'T'HH:mm:ss",
            "yyyy-MM-dd HH:mm:ss",
            "yyyy-MM-dd",
            "yyyy/MM/dd",
            "dd-MM-yyyy",
            "dd/MM/yyyy"
        )
        for (fmt in tzOrLocalFormats) {
            try {
                val sdf = SimpleDateFormat(fmt, Locale.US).apply {
                    isLenient = false
                }
                val parsed = sdf.parse(normalizedIso)
                if (parsed != null && parsed.time > 0L) return parsed.time
            } catch (_: Exception) {}
        }

        return 0L
    }

    /**
     * Maps Firestore document field map to Room TransactionEntity without silently clobbering historical timestamps.
     */
    fun mapDocumentToTransaction(
        docId: String,
        data: Map<String, Any?>,
        existingTxn: TransactionEntity? = null
    ): TransactionEntity {
        val rawType = (data["type"] as? String) ?: "CASH_EXPENSE"
        val normalizedType = if (rawType.equals("EXPENSE", ignoreCase = true)) "CASH_EXPENSE" else rawType

        val rawDateString = (data["dateString"] as? String)?.trim()
        val parsedDateMs = parseTimestampMs(data["date"], rawDateString)
        val parsedCreatedAtMs = parseTimestampMs(data["createdAt"])

        val finalDate = when {
            parsedDateMs > 0L -> parsedDateMs
            existingTxn != null && existingTxn.date > 0L -> existingTxn.date
            parsedCreatedAtMs > 0L -> parsedCreatedAtMs
            else -> System.currentTimeMillis()
        }

        val finalCreatedAt = when {
            parsedCreatedAtMs > 0L -> parsedCreatedAtMs
            existingTxn != null && existingTxn.createdAt > 0L -> existingTxn.createdAt
            else -> finalDate
        }

        val derivedDateString = run {
            val rawDateValue = data["date"] as? String
            val useUtcFormatting = rawDateValue != null && rawDateValue.trim().endsWith("Z")
            SimpleDateFormat("yyyy-MM-dd", Locale.US).apply {
                if (useUtcFormatting) timeZone = TimeZone.getTimeZone("UTC")
            }.format(Date(finalDate))
        }
        val finalDateString = rawDateString?.takeIf { it.isNotBlank() }
            ?: existingTxn?.dateString?.takeIf { it.isNotBlank() }
            ?: derivedDateString

        return TransactionEntity(
            id = (data["id"] as? String)?.takeIf { it.isNotBlank() } ?: docId,
            date = finalDate,
            dateString = finalDateString,
            type = normalizedType,
            partyName = data["partyName"] as? String,
            description = (data["description"] as? String) ?: "",
            amount = (data["amount"] as? Number)?.toDouble() ?: 0.0,
            paymentMethod = (data["paymentMethod"] as? String) ?: "Cash",
            cashAccountId = data["cashAccountId"] as? String,
            targetCashAccountId = data["targetCashAccountId"] as? String,
            stoneColor = data["stoneColor"] as? String,
            blockNumber = data["blockNumber"] as? String,
            slabId = data["slabId"] as? String,
            vehicleNumber = data["vehicleNumber"] as? String,
            weightTons = (data["weightTons"] as? Number)?.toDouble(),
            ratePerTon = (data["ratePerTon"] as? Number)?.toDouble(),
            squareFeet = (data["squareFeet"] as? Number)?.toDouble(),
            ratePerSqft = (data["ratePerSqft"] as? Number)?.toDouble(),
            freightAmount = (data["freightAmount"] as? Number)?.toDouble(),
            paidAmount = (data["paidAmount"] as? Number)?.toDouble(),
            notes = data["notes"] as? String,
            createdAt = finalCreatedAt,
            isReversed = (data["isReversed"] as? Boolean) ?: false,
            reversalOfTxnId = data["reversalOfTxnId"] as? String,
            invoiceNumber = data["invoiceNumber"] as? String,
            saleCategory = data["saleCategory"] as? String,
            parentInvoiceId = data["parentInvoiceId"] as? String,
            paymentStatus = data["paymentStatus"] as? String,
            purchaseStatus = (data["purchaseStatus"] as? String) ?: "FINALIZED"
        )
    }
}
