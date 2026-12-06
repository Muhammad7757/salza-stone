package com.example.data.cloud

import android.content.Context
import com.google.firebase.Timestamp
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import kotlinx.coroutines.delay
import kotlinx.coroutines.tasks.await
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import kotlin.math.pow

/**
 * Salza Stone ERP – Phase 4/5: Idempotent Cloud Migration Script, Persistent Checkpoints & Live Batch Runner
 *
 * - Default mode remains `DRY_RUN_ONLY`; live execution requires `ADMIN` membership + explicit write gate.
 * - Splits mapped documents by dependency tier and Firestore 500-op WriteBatch limits (450 ops/batch).
 * - Uses deterministic SHA-256 `idempotencyKey` and atomic file-backed `MigrationCheckpoint` state so crashes
 *   or transient network failures resume safely from the exact incomplete batch with 0 overwrites.
 */
object CloudMigrationScript {

    const val MAX_OPS_PER_BATCH = 450 // Safe margin under Firestore's 500-write batch limit

    enum class ExecutionMode {
        DRY_RUN_ONLY,
        LIVE_MIGRATION
    }

    data class RetryPolicy(
        val maxRetries: Int = 3,
        val initialBackoffMs: Long = 500L,
        val backoffMultiplier: Double = 2.0
    )

    data class MigrationBatch(
        val batchId: String,
        val sequenceNumber: Int,
        val syncOrderTier: Int,
        val collection: String,
        val operations: List<CloudMigrationDryRunEngine.FirestoreDocumentPreview>
    ) {
        val operationCount: Int get() = operations.size
    }

    data class MigrationBatchPlan(
        val orgId: String,
        val backupTimestamp: Long,
        val createdDate: String,
        val executionMode: ExecutionMode = ExecutionMode.DRY_RUN_ONLY,
        val retryPolicy: RetryPolicy = RetryPolicy(),
        val batches: List<MigrationBatch>,
        val totalOperations: Int
    )

    data class MigrationCheckpoint(
        val orgId: String,
        val completedBatchIds: MutableSet<String> = linkedSetOf(),
        val appliedIdempotencyKeys: MutableSet<String> = linkedSetOf(),
        val appliedDocumentPaths: MutableSet<String> = linkedSetOf(),
        val failedBatchIds: MutableSet<String> = linkedSetOf(),
        var totalRetryAttempts: Int = 0,
        var skippedDuplicateOps: Int = 0,
        var skippedExistingDocs: Int = 0,
        var simulatedUploadedOps: Int = 0
    )

    data class DryRunExecutionResult(
        val mode: ExecutionMode,
        val success: Boolean,
        val checkpoint: MigrationCheckpoint,
        val executedBatches: Int,
        val skippedBatches: Int,
        val totalOperationsPlanned: Int,
        val simulatedOperationsProcessed: Int,
        val skippedIdempotentDuplicates: Int,
        val skippedExistingDocuments: Int,
        val retryAttemptsUsed: Int,
        val liveWritesPerformed: Int, // Always 0 in DRY_RUN_ONLY
        val logMessages: List<String>
    )

    data class CollectionDiffRow(
        val collection: String,
        val localProjectedCount: Int,
        val remoteExistingCount: Int,
        val alreadyMatchedCount: Int,
        val pendingUploadCount: Int
    )

    data class PreMigrationDiffManifest(
        val orgId: String,
        val checkedAtMs: Long,
        val totalLocalProjected: Int,
        val totalRemoteExisting: Int,
        val totalPendingUploads: Int,
        val rows: List<CollectionDiffRow>
    )

    data class LiveMigrationResult(
        val mode: ExecutionMode,
        val success: Boolean,
        val blockedByGuardOrAuth: Boolean,
        val actorUid: String?,
        val actorEmail: String?,
        val checkpoint: MigrationCheckpoint,
        val executedBatches: Int,
        val skippedBatches: Int,
        val totalOperationsPlanned: Int,
        val liveWritesPerformed: Int,
        val skippedExistingDocuments: Int,
        val skippedCheckpointDuplicates: Int,
        val retryAttemptsUsed: Int,
        val checkpointPath: String?,
        val logMessages: List<String>
    )

    fun checkpointFile(context: Context, orgId: String = CloudAuthManager.TARGET_ORG_ID): File {
        val dir = File(context.filesDir, "migration_checkpoints")
        if (!dir.exists()) dir.mkdirs()
        val safeOrg = orgId.replace(Regex("[^a-zA-Z0-9_-]"), "_")
        return File(dir, "salza_migration_checkpoint_$safeOrg.json")
    }

    fun saveCheckpointToFile(checkpoint: MigrationCheckpoint, file: File) {
        file.parentFile?.let { if (!it.exists()) it.mkdirs() }
        val json = JSONObject().apply {
            put("orgId", checkpoint.orgId)
            put("completedBatchIds", JSONArray(checkpoint.completedBatchIds.toList()))
            put("appliedIdempotencyKeys", JSONArray(checkpoint.appliedIdempotencyKeys.toList()))
            put("appliedDocumentPaths", JSONArray(checkpoint.appliedDocumentPaths.toList()))
            put("failedBatchIds", JSONArray(checkpoint.failedBatchIds.toList()))
            put("totalRetryAttempts", checkpoint.totalRetryAttempts)
            put("skippedDuplicateOps", checkpoint.skippedDuplicateOps)
            put("skippedExistingDocs", checkpoint.skippedExistingDocs)
            put("simulatedUploadedOps", checkpoint.simulatedUploadedOps)
            put("updatedAtMs", System.currentTimeMillis())
        }
        val tmpFile = File(file.parentFile, "${file.name}.tmp")
        tmpFile.writeText(json.toString(2), Charsets.UTF_8)
        if (!tmpFile.renameTo(file)) {
            file.writeText(json.toString(2), Charsets.UTF_8)
            tmpFile.delete()
        }
    }

    fun loadCheckpointFromFile(file: File, orgId: String = CloudAuthManager.TARGET_ORG_ID): MigrationCheckpoint {
        if (!file.exists() || !file.canRead() || file.length() == 0L) {
            return MigrationCheckpoint(orgId = orgId)
        }
        return try {
            val obj = JSONObject(file.readText(Charsets.UTF_8))
            val resolvedOrg = obj.optString("orgId", orgId).ifBlank { orgId }
            MigrationCheckpoint(
                orgId = resolvedOrg,
                completedBatchIds = obj.optJSONArray("completedBatchIds").toMutableStringSet(),
                appliedIdempotencyKeys = obj.optJSONArray("appliedIdempotencyKeys").toMutableStringSet(),
                appliedDocumentPaths = obj.optJSONArray("appliedDocumentPaths").toMutableStringSet(),
                failedBatchIds = obj.optJSONArray("failedBatchIds").toMutableStringSet(),
                totalRetryAttempts = obj.optInt("totalRetryAttempts", 0),
                skippedDuplicateOps = obj.optInt("skippedDuplicateOps", 0),
                skippedExistingDocs = obj.optInt("skippedExistingDocs", 0),
                simulatedUploadedOps = obj.optInt("simulatedUploadedOps", 0)
            )
        } catch (_: Exception) {
            MigrationCheckpoint(orgId = orgId)
        }
    }

    private fun JSONArray?.toMutableStringSet(): MutableSet<String> {
        val result = linkedSetOf<String>()
        if (this == null) return result
        for (i in 0 until length()) {
            val s = optString(i)
            if (s.isNotBlank()) result.add(s)
        }
        return result
    }

    fun buildIdempotentBatchPlan(
        orgId: String,
        documents: List<CloudMigrationDryRunEngine.FirestoreDocumentPreview>,
        backupMetadata: CloudMigrationDryRunEngine.BackupMetadata,
        retryPolicy: RetryPolicy = RetryPolicy()
    ): MigrationBatchPlan {
        val batches = mutableListOf<MigrationBatch>()
        var seq = 1

        // Group strictly by dependency tier then collection order
        val orderedByTier = documents.groupBy { it.syncOrderTier }.toSortedMap()
        for ((tier, tierDocs) in orderedByTier) {
            val byCollection = tierDocs.groupBy { it.collection }
            for ((collection, colDocs) in byCollection) {
                colDocs.chunked(MAX_OPS_PER_BATCH).forEachIndexed { chunkIdx, chunk ->
                    batches.add(
                        MigrationBatch(
                            batchId = "tier${tier}_${collection}_batch_${chunkIdx + 1}",
                            sequenceNumber = seq++,
                            syncOrderTier = tier,
                            collection = collection,
                            operations = chunk
                        )
                    )
                }
            }
        }

        return MigrationBatchPlan(
            orgId = orgId,
            backupTimestamp = backupMetadata.timestamp,
            createdDate = backupMetadata.createdDate,
            executionMode = ExecutionMode.DRY_RUN_ONLY,
            retryPolicy = retryPolicy,
            batches = batches,
            totalOperations = documents.size
        )
    }

    /**
     * Evaluates candidate batch operations against existing Firestore document paths and checkpoints.
     * Guarantees existing documents—especially immutable collections (journal_entries, journal_lines,
     * audit_logs)—are NEVER overwritten.
     */
    fun partitionSafeOperations(
        operations: List<CloudMigrationDryRunEngine.FirestoreDocumentPreview>,
        existingRemotePaths: Set<String>,
        checkpoint: MigrationCheckpoint
    ): Pair<List<CloudMigrationDryRunEngine.FirestoreDocumentPreview>, List<String>> {
        val toCreate = mutableListOf<CloudMigrationDryRunEngine.FirestoreDocumentPreview>()
        val skipReasons = mutableListOf<String>()

        for (op in operations) {
            when {
                op.fullPath in existingRemotePaths -> {
                    skipReasons.add("SKIP_EXISTING_REMOTE:${op.fullPath} (immutable=${op.collection in FirestoreCollections.IMMUTABLE_COLLECTIONS})")
                }
                op.fullPath in checkpoint.appliedDocumentPaths -> {
                    skipReasons.add("SKIP_CHECKPOINT_PATH:${op.fullPath}")
                }
                op.idempotencyKey in checkpoint.appliedIdempotencyKeys -> {
                    skipReasons.add("SKIP_IDEMPOTENCY_KEY:${op.idempotencyKey}")
                }
                else -> toCreate.add(op)
            }
        }
        return toCreate to skipReasons
    }

    /**
     * Simulates an idempotent batch migration using the provided checkpoint and retry policy.
     * Supports injecting transient batch failures in tests to prove safe idempotent retry & resume
     * as well as `existingDocumentPaths` to verify zero overwrites of existing or immutable documents.
     * NEVER performs any live Firebase writes.
     */
    suspend fun simulateDryRunExecution(
        plan: MigrationBatchPlan,
        checkpoint: MigrationCheckpoint = MigrationCheckpoint(plan.orgId),
        existingDocumentPaths: Set<String> = emptySet(),
        transientFailureInjector: ((batch: MigrationBatch, attempt: Int) -> Boolean)? = null,
        skipDelayForTests: Boolean = true
    ): DryRunExecutionResult {
        val logs = mutableListOf<String>()
        var executedBatches = 0
        var skippedBatches = 0

        logs.add("Starting Phase 4 Idempotent Migration Simulation [Mode=${plan.executionMode}, TotalBatches=${plan.batches.size}, TotalOps=${plan.totalOperations}]")

        for (batch in plan.batches) {
            if (batch.batchId in checkpoint.completedBatchIds) {
                skippedBatches++
                checkpoint.skippedDuplicateOps += batch.operationCount
                logs.add("SKIPPED completed batch '${batch.batchId}' (${batch.operationCount} ops) via checkpoint.")
                continue
            }

            var attempt = 0
            var batchSucceeded = false
            var lastError: String? = null

            while (attempt <= plan.retryPolicy.maxRetries && !batchSucceeded) {
                if (attempt > 0) {
                    checkpoint.totalRetryAttempts++
                    val backoffMs = (plan.retryPolicy.initialBackoffMs * plan.retryPolicy.backoffMultiplier.pow(attempt - 1)).toLong()
                    logs.add("RETRY attempt #$attempt for batch '${batch.batchId}' (backoff=${backoffMs}ms)")
                    if (!skipDelayForTests) {
                        delay(backoffMs)
                    }
                }

                val shouldFailTransiently = transientFailureInjector?.invoke(batch, attempt) ?: false
                if (shouldFailTransiently) {
                    lastError = "Simulated transient network error on batch '${batch.batchId}' attempt $attempt"
                    logs.add("WARN: $lastError")
                    attempt++
                    continue
                }

                // Filter out any operations already existing remotely or already applied in checkpoint.
                // Never overwrite existing or immutable journal/audit documents.
                val (pendingOps, skipReasons) = partitionSafeOperations(
                    operations = batch.operations,
                    existingRemotePaths = existingDocumentPaths,
                    checkpoint = checkpoint
                )
                skipReasons.forEach { reason ->
                    if (reason.startsWith("SKIP_EXISTING_REMOTE:")) {
                        checkpoint.skippedExistingDocs++
                    }
                    checkpoint.skippedDuplicateOps++
                }

                if (pendingOps.isEmpty()) {
                    checkpoint.completedBatchIds.add(batch.batchId)
                    checkpoint.failedBatchIds.remove(batch.batchId)
                    skippedBatches++
                    batchSucceeded = true
                    logs.add("SKIPPED batch '${batch.batchId}': all ${batch.operationCount} docs already exist or are applied (0 overwrites).")
                    continue
                }

                // Dry run only: record checkpoint without touching Firestore
                pendingOps.forEach { op ->
                    checkpoint.appliedIdempotencyKeys.add(op.idempotencyKey)
                    checkpoint.appliedDocumentPaths.add(op.fullPath)
                    checkpoint.simulatedUploadedOps++
                }
                checkpoint.completedBatchIds.add(batch.batchId)
                checkpoint.failedBatchIds.remove(batch.batchId)
                executedBatches++
                batchSucceeded = true
                logs.add("DRY-RUN APPLIED batch '${batch.batchId}': ${pendingOps.size} new docs staged safely (${skipReasons.size} existing skipped, 0 overwrites, 0 live writes).")
            }

            if (!batchSucceeded) {
                checkpoint.failedBatchIds.add(batch.batchId)
                logs.add("ERROR: Batch '${batch.batchId}' exhausted retries ($lastError). Stopping safely at checkpoint.")
                return DryRunExecutionResult(
                    mode = ExecutionMode.DRY_RUN_ONLY,
                    success = false,
                    checkpoint = checkpoint,
                    executedBatches = executedBatches,
                    skippedBatches = skippedBatches,
                    totalOperationsPlanned = plan.totalOperations,
                    simulatedOperationsProcessed = checkpoint.simulatedUploadedOps,
                    skippedIdempotentDuplicates = checkpoint.skippedDuplicateOps,
                    skippedExistingDocuments = checkpoint.skippedExistingDocs,
                    retryAttemptsUsed = checkpoint.totalRetryAttempts,
                    liveWritesPerformed = 0,
                    logMessages = logs
                )
            }
        }

        return DryRunExecutionResult(
            mode = ExecutionMode.DRY_RUN_ONLY,
            success = true,
            checkpoint = checkpoint,
            executedBatches = executedBatches,
            skippedBatches = skippedBatches,
            totalOperationsPlanned = plan.totalOperations,
            simulatedOperationsProcessed = checkpoint.simulatedUploadedOps,
            skippedIdempotentDuplicates = checkpoint.skippedDuplicateOps,
            skippedExistingDocuments = checkpoint.skippedExistingDocs,
            retryAttemptsUsed = checkpoint.totalRetryAttempts,
            liveWritesPerformed = 0,
            logMessages = logs
        )
    }

    /**
     * Queries Firestore (read-only) to list all existing document paths in the target organization collections
     * so migration pre-checks and WriteBatch runs never overwrite existing or immutable records.
     */
    suspend fun fetchExistingRemoteDocumentPaths(
        firestore: FirebaseFirestore,
        orgId: String = CloudAuthManager.TARGET_ORG_ID,
        collections: Collection<String> = FirestoreCollections.ALL_COLLECTIONS
    ): Pair<Set<String>, Map<String, Int>> {
        val existingPaths = linkedSetOf<String>()
        val remoteCounts = linkedMapOf<String, Int>()
        val orgRef = firestore.collection(FirestoreCollections.ORGANIZATIONS).document(orgId)
        for (collectionName in collections) {
            val snap = orgRef.collection(collectionName).get().await()
            remoteCounts[collectionName] = snap.size()
            snap.documents.forEach { doc ->
                existingPaths.add("${FirestoreCollections.ORGANIZATIONS}/$orgId/$collectionName/${doc.id}")
            }
        }
        return existingPaths to remoteCounts
    }

    /**
     * Compares local Room v6 migration batch plan against existing remote Firestore documents (strictly read-only).
     */
    suspend fun compareLocalPlanAgainstFirestore(
        plan: MigrationBatchPlan,
        firestore: FirebaseFirestore,
        checkpoint: MigrationCheckpoint = MigrationCheckpoint(plan.orgId)
    ): PreMigrationDiffManifest {
        val allOps = plan.batches.flatMap { it.operations }
        val targetCollections = allOps.map { it.collection }.distinct().ifEmpty { FirestoreCollections.ALL_COLLECTIONS }
        val (existingPaths, remoteCounts) = fetchExistingRemoteDocumentPaths(
            firestore = firestore,
            orgId = plan.orgId,
            collections = targetCollections
        )

        val rows = FirestoreCollections.ALL_COLLECTIONS.map { collectionName ->
            val colOps = allOps.filter { it.collection == collectionName }
            val matched = colOps.count { it.fullPath in existingPaths || it.fullPath in checkpoint.appliedDocumentPaths }
            val pending = (colOps.size - matched).coerceAtLeast(0)
            CollectionDiffRow(
                collection = collectionName,
                localProjectedCount = colOps.size,
                remoteExistingCount = remoteCounts[collectionName] ?: 0,
                alreadyMatchedCount = matched,
                pendingUploadCount = pending
            )
        }

        return PreMigrationDiffManifest(
            orgId = plan.orgId,
            checkedAtMs = System.currentTimeMillis(),
            totalLocalProjected = allOps.size,
            totalRemoteExisting = remoteCounts.values.sum(),
            totalPendingUploads = rows.sumOf { it.pendingUploadCount },
            rows = rows
        )
    }

    /**
     * Executes crash-safe, ADMIN-authenticated WriteBatch historical migration to Firestore in tier order (1 -> 4).
     *
     * Safety invariants:
     * 1. Requires verified active ADMIN membership in `plan.orgId`.
     * 2. Blocked when `SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED == false` unless `allowEmulatorWrite == true`.
     * 3. Pre-checks remote paths before every run (`0` overwrites of existing or immutable documents).
     * 4. Persists `checkpointFile` atomically after each committed batch so interrupted runs resume cleanly.
     * 5. Never clears or modifies local Room tables or enqueues sync_queue items.
     */
    suspend fun executeLiveMigration(
        plan: MigrationBatchPlan,
        authManager: CloudAuthManager,
        firestore: FirebaseFirestore,
        checkpoint: MigrationCheckpoint = MigrationCheckpoint(plan.orgId),
        checkpointFile: File? = null,
        allowEmulatorWrite: Boolean = false,
        transientFailureInjector: ((batch: MigrationBatch, attempt: Int) -> Boolean)? = null,
        skipDelayForTests: Boolean = false
    ): LiveMigrationResult {
        val logs = mutableListOf<String>()

        val membership = authManager.verifyCurrentUserMembership()
        if (!membership.isAuthorized || membership.orgId != plan.orgId || membership.role != CloudAuthManager.UserRole.ADMIN) {
            val msg = "AUTH_GUARD: Live migration requires active ADMIN membership in '${plan.orgId}' (${membership.reason})."
            logs.add(msg)
            return LiveMigrationResult(
                mode = ExecutionMode.LIVE_MIGRATION,
                success = false,
                blockedByGuardOrAuth = true,
                actorUid = membership.uid,
                actorEmail = membership.email,
                checkpoint = checkpoint,
                executedBatches = 0,
                skippedBatches = 0,
                totalOperationsPlanned = plan.totalOperations,
                liveWritesPerformed = 0,
                skippedExistingDocuments = 0,
                skippedCheckpointDuplicates = 0,
                retryAttemptsUsed = 0,
                checkpointPath = checkpointFile?.absolutePath,
                logMessages = logs
            )
        }

        if (!SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED && !allowEmulatorWrite) {
            val msg = "WRITE_GUARD: Live migration blocked because SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED is false."
            logs.add(msg)
            return LiveMigrationResult(
                mode = ExecutionMode.LIVE_MIGRATION,
                success = false,
                blockedByGuardOrAuth = true,
                actorUid = membership.uid,
                actorEmail = membership.email,
                checkpoint = checkpoint,
                executedBatches = 0,
                skippedBatches = 0,
                totalOperationsPlanned = plan.totalOperations,
                liveWritesPerformed = 0,
                skippedExistingDocuments = 0,
                skippedCheckpointDuplicates = 0,
                retryAttemptsUsed = 0,
                checkpointPath = checkpointFile?.absolutePath,
                logMessages = logs
            )
        }

        val actorUid = membership.uid!!
        val actorEmail = membership.email ?: ""

        val targetCollections = plan.batches.map { it.collection }.distinct().ifEmpty { FirestoreCollections.ALL_COLLECTIONS }
        val (existingPathsSet, _) = fetchExistingRemoteDocumentPaths(
            firestore = firestore,
            orgId = plan.orgId,
            collections = targetCollections
        )
        val existingRemotePaths = existingPathsSet.toMutableSet()

        var executedBatches = 0
        var skippedBatches = 0
        var liveWritesThisRun = 0
        var skippedExistingThisRun = 0
        var skippedCheckpointThisRun = 0
        var retriesThisRun = 0

        logs.add("Starting LIVE WriteBatch migration [org=${plan.orgId}, batches=${plan.batches.size}, remoteExisting=${existingRemotePaths.size}]")

        for (batch in plan.batches) {
            if (batch.batchId in checkpoint.completedBatchIds) {
                skippedBatches++
                skippedCheckpointThisRun += batch.operationCount
                checkpoint.skippedDuplicateOps += batch.operationCount
                logs.add("SKIPPED completed batch '${batch.batchId}' via checkpoint.")
                continue
            }

            var attempt = 0
            var batchSucceeded = false
            var lastError: String? = null

            while (attempt <= plan.retryPolicy.maxRetries && !batchSucceeded) {
                if (attempt > 0) {
                    retriesThisRun++
                    checkpoint.totalRetryAttempts++
                    val backoffMs = (plan.retryPolicy.initialBackoffMs * plan.retryPolicy.backoffMultiplier.pow(attempt - 1)).toLong()
                    logs.add("RETRY #$attempt for batch '${batch.batchId}' (backoff=${backoffMs}ms)")
                    if (!skipDelayForTests) {
                        delay(backoffMs)
                    }
                }

                try {
                    if (transientFailureInjector?.invoke(batch, attempt) == true) {
                        throw IllegalStateException("Injected crash/network interruption on batch '${batch.batchId}' attempt $attempt")
                    }

                    val (pendingOps, skipReasons) = partitionSafeOperations(
                        operations = batch.operations,
                        existingRemotePaths = existingRemotePaths,
                        checkpoint = checkpoint
                    )

                    skipReasons.forEach { reason ->
                        if (reason.startsWith("SKIP_EXISTING_REMOTE:")) {
                            checkpoint.skippedExistingDocs++
                            skippedExistingThisRun++
                        } else {
                            skippedCheckpointThisRun++
                        }
                        checkpoint.skippedDuplicateOps++
                    }

                    if (pendingOps.isEmpty()) {
                        checkpoint.completedBatchIds.add(batch.batchId)
                        checkpoint.failedBatchIds.remove(batch.batchId)
                        checkpointFile?.let { saveCheckpointToFile(checkpoint, it) }
                        skippedBatches++
                        batchSucceeded = true
                        logs.add("SKIPPED batch '${batch.batchId}': all docs already present or applied (0 overwrites).")
                        continue
                    }

                    val writeBatch = firestore.batch()
                    for (op in pendingOps) {
                        val docRef = firestore.collection(FirestoreCollections.ORGANIZATIONS)
                            .document(plan.orgId)
                            .collection(op.collection)
                            .document(op.documentId)

                        val uploadPayload = LinkedHashMap<String, Any?>(op.payload).apply {
                            if (op.collection == FirestoreCollections.AUDIT_LOGS) {
                                put("isMigratedHistoricalLog", true)
                                put("migrationActorUid", actorUid)
                                put("migrationActorEmail", actorEmail)
                                remove("authorUid")
                                remove("authorEmail")
                                remove("historicalAuthor")
                            }
                            put("updatedAt", FieldValue.serverTimestamp())
                        }
                        writeBatch.set(docRef, uploadPayload)
                    }

                    writeBatch.commit().await()

                    pendingOps.forEach { op ->
                        checkpoint.appliedIdempotencyKeys.add(op.idempotencyKey)
                        checkpoint.appliedDocumentPaths.add(op.fullPath)
                        existingRemotePaths.add(op.fullPath)
                        liveWritesThisRun++
                    }
                    checkpoint.completedBatchIds.add(batch.batchId)
                    checkpoint.failedBatchIds.remove(batch.batchId)
                    checkpointFile?.let { saveCheckpointToFile(checkpoint, it) }
                    executedBatches++
                    batchSucceeded = true
                    logs.add("COMMITTED WriteBatch '${batch.batchId}': ${pendingOps.size} docs written cleanly.")
                } catch (e: Exception) {
                    lastError = e.message ?: e::class.java.simpleName
                    logs.add("WARN batch '${batch.batchId}' attempt $attempt failed: $lastError")
                    attempt++
                }
            }

            if (!batchSucceeded) {
                checkpoint.failedBatchIds.add(batch.batchId)
                checkpointFile?.let { saveCheckpointToFile(checkpoint, it) }
                logs.add("ERROR: Batch '${batch.batchId}' exhausted retries ($lastError). Checkpoint persisted for safe resume.")
                return LiveMigrationResult(
                    mode = ExecutionMode.LIVE_MIGRATION,
                    success = false,
                    blockedByGuardOrAuth = false,
                    actorUid = actorUid,
                    actorEmail = actorEmail,
                    checkpoint = checkpoint,
                    executedBatches = executedBatches,
                    skippedBatches = skippedBatches,
                    totalOperationsPlanned = plan.totalOperations,
                    liveWritesPerformed = liveWritesThisRun,
                    skippedExistingDocuments = skippedExistingThisRun,
                    skippedCheckpointDuplicates = skippedCheckpointThisRun,
                    retryAttemptsUsed = retriesThisRun,
                    checkpointPath = checkpointFile?.absolutePath,
                    logMessages = logs
                )
            }
        }

        return LiveMigrationResult(
            mode = ExecutionMode.LIVE_MIGRATION,
            success = true,
            blockedByGuardOrAuth = false,
            actorUid = actorUid,
            actorEmail = actorEmail,
            checkpoint = checkpoint,
            executedBatches = executedBatches,
            skippedBatches = skippedBatches,
            totalOperationsPlanned = plan.totalOperations,
            liveWritesPerformed = liveWritesThisRun,
            skippedExistingDocuments = skippedExistingThisRun,
            skippedCheckpointDuplicates = skippedCheckpointThisRun,
            retryAttemptsUsed = retriesThisRun,
            checkpointPath = checkpointFile?.absolutePath,
            logMessages = logs
        )
    }

    /**
     * Serializes a concise JSON migration preview showing schema mapping, counts,
     * accounting/inventory audit metrics, sample Firestore documents, and batch plan.
     */
    fun generateMigrationPreviewJson(report: CloudMigrationDryRunEngine.MigrationDryRunReport): String {
        val root = JSONObject()
        root.put("phase", "Phase 4: Cloud Migration Dry Run")
        root.put("executionMode", "DRY_RUN_ONLY")
        root.put("orgId", report.orgId)
        root.put("canSafelyProceedToLiveMigration", report.canSafelyProceedToLiveMigration)
        root.put("totalSourceRecords", report.totalSourceRecords)
        root.put("totalProjectedFirestoreDocs", report.totalProjectedFirestoreDocs)
        root.put("totalBatches", report.migrationPlan.batches.size)

        val backupMeta = JSONObject().apply {
            put("version", report.metadata.version)
            put("appName", report.metadata.appName)
            put("timestamp", report.metadata.timestamp)
            put("createdDate", report.metadata.createdDate)
            put("sourcePath", report.metadata.sourcePath)
            put("sizeBytes", report.metadata.sizeBytes)
        }
        root.put("backupMetadata", backupMeta)

        val accountingJson = JSONObject().apply {
            val av = report.accountingVerification
            put("openingDebitNormalTotal", av.openingDebitNormalTotal)
            put("openingCreditNormalTotal", av.openingCreditNormalTotal)
            put("openingNetOffset", av.openingNetOffset)
            put("journalTotalDebits", av.journalTotalDebits)
            put("journalTotalCredits", av.journalTotalCredits)
            put("journalDelta", av.journalDelta)
            put("isJournalBalanced", av.isJournalBalanced)
            put("trialBalanceRowCount", av.trialBalanceRows.size)
            put("trialBalanceTotalDebits", av.trialBalanceTotalDebits)
            put("trialBalanceTotalCredits", av.trialBalanceTotalCredits)
            put("isTrialBalanceBalanced", av.isTrialBalanceBalanced)
        }
        root.put("accountingVerification", accountingJson)

        val inventoryJson = JSONObject().apply {
            val iv = report.inventoryVerification
            put("rawBlockTotalCount", iv.rawBlockTotalCount)
            put("availableRawBlockCount", iv.availableRawBlockCount)
            put("availableRawWeightTons", iv.availableRawWeightTons)
            put("availableRawLandedCost", iv.availableRawLandedCost)
            put("pendingRateBlockCount", iv.pendingRateBlockCount)
            put("finishedSlabTotalCount", iv.finishedSlabTotalCount)
            put("slabTotalSqft", iv.slabTotalSqft)
            put("slabSoldSqft", iv.slabSoldSqft)
            put("slabAvailableSqft", iv.slabAvailableSqft)
            put("slabTotalPieces", iv.slabTotalPieces)
            put("slabAvailableValue", iv.slabAvailableValue)
        }
        root.put("inventoryVerification", inventoryJson)

        val collectionsArray = JSONArray()
        report.collectionPreviews.forEach { cp ->
            val cpObj = JSONObject().apply {
                put("sqliteTable", cp.sqliteTable)
                put("firestoreCollection", cp.firestoreCollection)
                put("pathTemplate", cp.pathTemplate)
                put("sourceRecordCount", cp.sourceRecordCount)
                put("projectedDocumentCount", cp.projectedDocumentCount)
                put("batchCountRequired", cp.batchCountRequired)
                val samples = JSONArray()
                cp.sampleDocuments.forEach { doc ->
                    samples.put(
                        JSONObject().apply {
                            put("documentId", doc.documentId)
                            put("fullPath", doc.fullPath)
                            put("idempotencyKey", doc.idempotencyKey)
                            put("version", doc.version)
                            put("payload", payloadToJsonObject(doc.payload))
                        }
                    )
                }
                put("sampleDocuments", samples)
            }
            collectionsArray.put(cpObj)
        }
        root.put("collectionPreviews", collectionsArray)

        val issuesArray = JSONArray()
        report.issues.forEach { issue ->
            issuesArray.put(
                JSONObject().apply {
                    put("severity", issue.severity.name)
                    put("category", issue.category)
                    put("table", issue.table)
                    put("recordId", issue.recordId)
                    put("message", issue.message)
                }
            )
        }
        root.put("validationIssues", issuesArray)

        return root.toString(2)
    }

    private fun payloadToJsonObject(payload: Map<String, Any?>): JSONObject {
        val obj = JSONObject()
        payload.forEach { (key, value) ->
            when (value) {
                is Timestamp -> {
                    val tsObj = JSONObject().apply {
                        put("seconds", value.seconds)
                        put("nanoseconds", value.nanoseconds)
                        put("epochMs", value.toDate().time)
                    }
                    obj.put(key, tsObj)
                }
                else -> obj.put(key, value ?: JSONObject.NULL)
            }
        }
        return obj
    }
}
