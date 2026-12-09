package com.example.data.cloud

import android.content.Context
import android.util.Log
import androidx.work.CoroutineWorker
import androidx.work.WorkerParameters
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountEntity
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.google.firebase.firestore.DocumentReference
import com.google.firebase.firestore.DocumentSnapshot
import com.google.firebase.firestore.FieldValue
import com.google.firebase.firestore.FirebaseFirestore
import com.google.firebase.firestore.Source
import kotlinx.coroutines.delay
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.tasks.await
import org.json.JSONObject
import java.util.Locale
import kotlin.math.abs

class SalzaSyncWorker(
    appContext: Context,
    workerParams: WorkerParameters
) : CoroutineWorker(appContext, workerParams) {

    data class OutboundSyncResult(
        val attempted: Int = 0,
        val synced: Int = 0,
        val skippedDuplicate: Int = 0,
        val failedRetryable: Int = 0,
        val failedPermanent: Int = 0,
        val conflicts: Int = 0,
        val coalescedDuplicates: Int = 0,
        val deferredByAuthOrGuard: Boolean = false,
        val remainingRetryable: Int = 0,
        val batchesCompleted: Int = 0,
        val verifiedReadBacks: Int = 0,
        val haltedOnFailure: Boolean = false
    )

    companion object {
        private const val TAG = "SalzaSyncWorker"
        const val LIVE_PRODUCTION_WRITES_ENABLED = true
        const val MAX_RETRY_COUNT = 5
        const val CONTROLLED_BATCH_SIZE = 20
        private const val MAX_RECHECK_PASSES = 5
        private const val MAX_CONSECUTIVE_NETWORK_FAILURES = 3

        val syncMutex = Mutex()

        private val VALID_TRANSACTION_TYPES = TransactionType.entries.map { it.name }.toSet() + setOf("EXPENSE")
        private val VALID_PURCHASE_STATUSES = setOf(
            "FINALIZED",
            "PENDING_RATE",
            "FINALIZED_LATER",
            "REVISED",
            "REVERSED"
        )
        private val VALID_CUTTING_STATUSES = setOf(
            "RAW",
            "PROCESSING",
            "IN_CUTTING",
            "SLICED",
            "SOLD_RAW",
            "REVERSED"
        )
        private val VALID_SLAB_STATUSES = setOf(
            "IN_STOCK",
            "PARTIALLY_SOLD",
            "SOLD_OUT",
            "REVERSED"
        )
        private val VALID_CUTTING_RECORD_STATUSES = setOf(
            "DISPATCHED",
            "PROCESSING",
            "PARTIAL",
            "COMPLETED",
            "REVERSED"
        )
        val TRANSACTION_UPDATE_WHITELIST = setOf(
            "paidAmount",
            "paymentStatus",
            "notes",
            "isReversed",
            "reversalOfTxnId",
            "version",
            "idempotencyKey",
            "updatedAt"
        )

        fun resolveCollectionName(entityType: String): String? {
            return when (entityType.trim().uppercase(Locale.US)) {
                "TRANSACTION", "TRANSACTIONS" -> FirestoreCollections.TRANSACTIONS
                "ACCOUNT", "ACCOUNTS" -> FirestoreCollections.ACCOUNTS
                "JOURNAL_ENTRY", "JOURNAL_ENTRIES" -> FirestoreCollections.JOURNAL_ENTRIES
                "JOURNAL_LINE", "JOURNAL_LINES" -> FirestoreCollections.JOURNAL_LINES
                "RAW_BLOCK", "RAW_BLOCKS" -> FirestoreCollections.RAW_BLOCKS
                "RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS" -> FirestoreCollections.RAW_BLOCK_FINANCIALS
                "FINISHED_SLAB", "FINISHED_SLABS" -> FirestoreCollections.FINISHED_SLABS
                "FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS" -> FirestoreCollections.FINISHED_SLAB_FINANCIALS
                "CUTTING_RECORD", "CUTTING_RECORDS" -> FirestoreCollections.CUTTING_RECORDS
                "CUTTING_RECORD_FINANCIAL", "CUTTING_RECORD_FINANCIALS" -> FirestoreCollections.CUTTING_RECORD_FINANCIALS
                "STONE_COLOR", "STONE_COLORS" -> FirestoreCollections.STONE_COLORS
                "SLAB_WIDTH", "SLAB_WIDTHS" -> FirestoreCollections.SLAB_WIDTHS
                "AUDIT_LOG", "AUDIT_LOGS" -> FirestoreCollections.AUDIT_LOGS
                else -> null
            }
        }

        fun collectionTier(collectionName: String?): Int = when (collectionName) {
            FirestoreCollections.ACCOUNTS,
            FirestoreCollections.STONE_COLORS,
            FirestoreCollections.SLAB_WIDTHS -> 1
            FirestoreCollections.RAW_BLOCKS,
            FirestoreCollections.RAW_BLOCK_FINANCIALS,
            FirestoreCollections.FINISHED_SLABS,
            FirestoreCollections.FINISHED_SLAB_FINANCIALS,
            FirestoreCollections.CUTTING_RECORDS,
            FirestoreCollections.CUTTING_RECORD_FINANCIALS -> 2
            FirestoreCollections.TRANSACTIONS,
            FirestoreCollections.JOURNAL_ENTRIES,
            FirestoreCollections.JOURNAL_LINES -> 3
            FirestoreCollections.AUDIT_LOGS -> 4
            else -> 99
        }

        internal data class CoalescedQueueGroup(
            val collectionName: String?,
            val canonicalDocId: String,
            val primaryItem: SyncQueueEntity,
            val supersededIds: List<Long>
        )

        fun resolveCanonicalDocId(collectionName: String?, item: SyncQueueEntity): String {
            return when (collectionName) {
                FirestoreCollections.STONE_COLORS -> {
                    val rawName = item.entityId.removePrefix("color_").trim()
                    CloudMigrationDryRunEngine.sanitizeFirestoreDocId("color_$rawName")
                }
                FirestoreCollections.SLAB_WIDTHS -> {
                    val json = parseJsonOrNull(item.payloadJson)
                    val widthInches = json?.optDouble("widthInches", Double.NaN)?.takeIf { it.isFinite() }
                        ?: item.entityId.removePrefix("width_").replace("_", ".").toDoubleOrNull()
                    if (widthInches != null) {
                        val widthKey = String.format(Locale.US, "%.2f", widthInches).replace(".", "_")
                        "width_$widthKey"
                    } else {
                        CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
                    }
                }
                else -> CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
            }
        }

        fun resolveFirestoreTarget(item: SyncQueueEntity): Pair<String, String>? {
            val collectionName = resolveCollectionName(item.entityType) ?: return null
            val docId = resolveCanonicalDocId(collectionName, item)
            return collectionName to docId
        }

        private fun isReversalQueueItem(item: SyncQueueEntity): Boolean {
            if (item.entityId.startsWith("REV-")) return true
            val json = parseJsonOrNull(item.payloadJson) ?: return false
            return json.optBoolean("isReversed", false) ||
                !optNullableString(json, "reversalOfTxnId").isNullOrBlank()
        }

        private fun transactionCausalPriority(item: SyncQueueEntity): Int {
            if (isReversalQueueItem(item)) return 3
            val type = parseJsonOrNull(item.payloadJson)?.optString("type").orEmpty().trim().uppercase(Locale.US)
            return when (type) {
                TransactionType.PURCHASE.name -> 0
                TransactionType.FREIGHT.name, TransactionType.CUTTING_CHARGES.name -> 1
                else -> 2
            }
        }

        /**
         * Coalesces duplicate queue entries targeting the same Firestore `(collection, docId)` in memory
         * without deleting or dropping any Room rows until the canonical item succeeds.
         */
        internal fun coalesceQueueItems(items: List<SyncQueueEntity>): List<CoalescedQueueGroup> {
            if (items.isEmpty()) return emptyList()
            val ordered = items.sortedWith(compareBy<SyncQueueEntity>({ it.createdAt }, { it.id }))
            val grouped = linkedMapOf<String, MutableList<SyncQueueEntity>>()
            for (item in ordered) {
                val col = resolveCollectionName(item.entityType)
                val key = if (col == null) {
                    "UNKNOWN:${item.id}"
                } else {
                    val docId = resolveCanonicalDocId(col, item)
                    "$col::$docId"
                }
                grouped.getOrPut(key) { mutableListOf() }.add(item)
            }

            return grouped.values.map { group ->
                val col = resolveCollectionName(group.first().entityType)
                val docId = resolveCanonicalDocId(col, group.first())
                val isAppendOnly = col in FirestoreCollections.IMMUTABLE_COLLECTIONS
                val primary = if (isAppendOnly) {
                    group.first()
                } else {
                    val latest = group.last()
                    // Preserve UPDATE semantics if any row in the coalesced batch is an UPDATE and latest isn't DELETE
                    val hasUpdate = group.any { it.operation.equals("UPDATE", ignoreCase = true) }
                    if (latest.operation.equals("INSERT", ignoreCase = true) && hasUpdate) {
                        latest.copy(operation = "UPDATE")
                    } else {
                        latest
                    }
                }
                val superseded = group.filter { it.id != primary.id }.map { it.id }
                CoalescedQueueGroup(
                    collectionName = col,
                    canonicalDocId = docId,
                    primaryItem = primary,
                    supersededIds = superseded
                )
            }.sortedWith(
                compareBy<CoalescedQueueGroup>(
                    { collectionTier(it.collectionName) },
                    {
                        if (it.collectionName == FirestoreCollections.TRANSACTIONS) {
                            transactionCausalPriority(it.primaryItem)
                        } else 0
                    },
                    { it.primaryItem.createdAt },
                    { it.primaryItem.id }
                )
            )
        }

        internal fun buildValidatedTransactionCreatePayload(
            entityId: String,
            roomTxn: TransactionEntity?,
            payloadJson: String
        ): Map<String, Any?>? {
            val json = parseJsonOrNull(payloadJson)
            if (roomTxn == null && json == null) return null

            val resolvedId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(
                roomTxn?.id ?: json?.optString("id")?.takeIf { it.isNotBlank() } ?: entityId
            )
            val safeEntityId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(entityId)
            if (resolvedId != safeEntityId || resolvedId.isBlank()) return null

            val dateMs = when {
                roomTxn != null && roomTxn.date > 0L -> roomTxn.date
                json != null && json.has("date") -> json.optLong("date", 0L)
                else -> 0L
            }
            if (dateMs <= 0L) return null

            val type = (roomTxn?.type ?: json?.optString("type"))?.trim().orEmpty()
            if (type.isBlank() || type !in VALID_TRANSACTION_TYPES) return null

            val amount = when {
                roomTxn != null -> roomTxn.amount
                json != null && json.has("amount") -> json.optDouble("amount", Double.NaN)
                else -> Double.NaN
            }
            if (!amount.isFinite()) return null

            val purchaseStatus = (roomTxn?.purchaseStatus
                ?: json?.optString("purchaseStatus")?.takeIf { it.isNotBlank() }
                ?: "FINALIZED").trim()
            if (purchaseStatus !in VALID_PURCHASE_STATUSES) return null

            val isReversed = roomTxn?.isReversed ?: (json?.optBoolean("isReversed", false) ?: false)
            val version = (json?.optLong("version", 1L) ?: 1L).coerceAtLeast(1L)
            val idempotencyKey = json?.optString("idempotencyKey")?.takeIf { it.isNotBlank() }
                ?: IdempotencyHelper.generateIdempotencyKey("android_txn", resolvedId)

            val dateString = (roomTxn?.dateString ?: json?.optString("dateString"))?.takeIf { it.isNotBlank() } ?: ""
            val description = roomTxn?.description ?: json?.optString("description") ?: ""
            val paymentMethod = (roomTxn?.paymentMethod ?: json?.optString("paymentMethod"))?.takeIf { it.isNotBlank() } ?: "Cash"
            val createdAt = when {
                roomTxn != null && roomTxn.createdAt > 0L -> roomTxn.createdAt
                json != null && json.optLong("createdAt", 0L) > 0L -> json.optLong("createdAt")
                else -> dateMs
            }

            return mapOf(
                "id" to resolvedId,
                "date" to dateMs,
                "dateString" to dateString,
                "type" to type,
                "partyName" to (roomTxn?.partyName ?: optNullableString(json, "partyName")),
                "description" to description,
                "amount" to amount,
                "paymentMethod" to paymentMethod,
                "cashAccountId" to (roomTxn?.cashAccountId ?: optNullableString(json, "cashAccountId")),
                "targetCashAccountId" to (roomTxn?.targetCashAccountId ?: optNullableString(json, "targetCashAccountId")),
                "stoneColor" to (roomTxn?.stoneColor ?: optNullableString(json, "stoneColor")),
                "blockNumber" to (roomTxn?.blockNumber ?: optNullableString(json, "blockNumber")),
                "slabId" to (roomTxn?.slabId ?: optNullableString(json, "slabId")),
                "vehicleNumber" to (roomTxn?.vehicleNumber ?: optNullableString(json, "vehicleNumber")),
                "weightTons" to (roomTxn?.weightTons ?: optNullableDouble(json, "weightTons")),
                "ratePerTon" to (roomTxn?.ratePerTon ?: optNullableDouble(json, "ratePerTon")),
                "squareFeet" to (roomTxn?.squareFeet ?: optNullableDouble(json, "squareFeet")),
                "ratePerSqft" to (roomTxn?.ratePerSqft ?: optNullableDouble(json, "ratePerSqft")),
                "freightAmount" to (roomTxn?.freightAmount ?: optNullableDouble(json, "freightAmount")),
                "paidAmount" to (roomTxn?.paidAmount ?: optNullableDouble(json, "paidAmount")),
                "notes" to (roomTxn?.notes ?: optNullableString(json, "notes")),
                "createdAt" to createdAt,
                "isReversed" to isReversed,
                "reversalOfTxnId" to (roomTxn?.reversalOfTxnId ?: optNullableString(json, "reversalOfTxnId")),
                "invoiceNumber" to (roomTxn?.invoiceNumber ?: optNullableString(json, "invoiceNumber")),
                "saleCategory" to (roomTxn?.saleCategory ?: optNullableString(json, "saleCategory")),
                "parentInvoiceId" to (roomTxn?.parentInvoiceId ?: optNullableString(json, "parentInvoiceId")),
                "paymentStatus" to (roomTxn?.paymentStatus ?: optNullableString(json, "paymentStatus")),
                "purchaseStatus" to purchaseStatus,
                "version" to version,
                "idempotencyKey" to idempotencyKey,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }

        internal fun buildWhitelistedTransactionUpdatePayload(
            entityId: String,
            remoteSnapshot: DocumentSnapshot?,
            remoteVersion: Long,
            roomTxn: TransactionEntity?,
            payloadJson: String
        ): Map<String, Any?>? {
            val json = parseJsonOrNull(payloadJson)
            if (roomTxn == null && json == null) return null

            val remoteReversed = remoteSnapshot?.safeBoolean("isReversed") ?: false
            val targetReversed = roomTxn?.isReversed ?: (json?.optBoolean("isReversed", remoteReversed) ?: remoteReversed)
            if (remoteReversed && !targetReversed) {
                return null
            }

            val nextVersion = remoteVersion.coerceAtLeast(1L) + 1L
            val idempotencyKey = json?.optString("idempotencyKey")?.takeIf { it.isNotBlank() }
                ?: IdempotencyHelper.generateIdempotencyKey("android_upd_$entityId", "v$nextVersion")

            val paidAmount = roomTxn?.paidAmount ?: optNullableDouble(json, "paidAmount")
            val paymentStatus = roomTxn?.paymentStatus ?: optNullableString(json, "paymentStatus")
            val notes = roomTxn?.notes ?: optNullableString(json, "notes")
            val reversalOfTxnId = roomTxn?.reversalOfTxnId ?: optNullableString(json, "reversalOfTxnId")

            return mapOf(
                "paidAmount" to paidAmount,
                "paymentStatus" to paymentStatus,
                "notes" to notes,
                "isReversed" to targetReversed,
                "reversalOfTxnId" to reversalOfTxnId,
                "version" to nextVersion,
                "idempotencyKey" to idempotencyKey,
                "updatedAt" to FieldValue.serverTimestamp()
            )
        }

        private fun parseJsonOrNull(raw: String): JSONObject? {
            val trimmed = raw.trim()
            if (trimmed.isEmpty() || trimmed == "{}") return null
            return runCatching { JSONObject(trimmed) }.getOrNull()
        }

        private fun optNullableString(json: JSONObject?, key: String): String? {
            if (json == null || !json.has(key) || json.isNull(key)) return null
            return json.optString(key).takeIf { it.isNotEmpty() }
        }

        private fun optNullableDouble(json: JSONObject?, key: String): Double? {
            if (json == null || !json.has(key) || json.isNull(key)) return null
            val v = json.optDouble(key, Double.NaN)
            return if (v.isFinite()) v else null
        }

        private fun DocumentSnapshot.safeDouble(field: String): Double? =
            (get(field) as? Number)?.toDouble()

        private fun DocumentSnapshot.safeLong(field: String): Long? =
            (get(field) as? Number)?.toLong()

        private fun DocumentSnapshot.safeBoolean(field: String): Boolean? =
            get(field) as? Boolean

        private fun DocumentSnapshot.safeString(field: String): String? =
            get(field) as? String

        private fun DocumentSnapshot.safeDateMs(field: String): Long? {
            return when (val raw = get(field)) {
                is Number -> raw.toLong().takeIf { it > 0L }
                is com.google.firebase.Timestamp -> ((raw.seconds * 1000L) + (raw.nanoseconds / 1_000_000L)).takeIf { it > 0L }
                is java.util.Date -> raw.time.takeIf { it > 0L }
                is Map<*, *> -> {
                    val sec = (raw["_seconds"] as? Number ?: raw["seconds"] as? Number)?.toLong()
                    val nanos = (raw["_nanoseconds"] as? Number ?: raw["nanoseconds"] as? Number)?.toLong() ?: 0L
                    if (sec != null && sec > 0L) (sec * 1000L) + (nanos / 1_000_000L) else null
                }
                else -> null
            }
        }

        private fun sameDouble(a: Double?, b: Double?): Boolean {
            if (a == null && b == null) return true
            return abs((a ?: 0.0) - (b ?: 0.0)) < 0.001
        }

        private fun sameText(a: String?, b: String?): Boolean = (a.orEmpty()) == (b.orEmpty())

        private fun isNetworkOrConnectivityException(e: Exception): Boolean {
            val ffe = e as? com.google.firebase.firestore.FirebaseFirestoreException ?: return false
            return ffe.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE ||
                ffe.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED ||
                ffe.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.CANCELLED ||
                ffe.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNKNOWN
        }

        private fun isRetryableFirestoreException(e: Exception): Boolean {
            val ffe = e as? com.google.firebase.firestore.FirebaseFirestoreException ?: return true
            return when (ffe.code) {
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAVAILABLE,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.DEADLINE_EXCEEDED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.ABORTED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.RESOURCE_EXHAUSTED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.CANCELLED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.INTERNAL,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNKNOWN,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED -> true
                com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.INVALID_ARGUMENT,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.FAILED_PRECONDITION,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.NOT_FOUND,
                com.google.firebase.firestore.FirebaseFirestoreException.Code.ALREADY_EXISTS -> false
                else -> true
            }
        }

        suspend fun processPendingQueue(
            context: Context,
            db: SalzaDatabase,
            authManager: CloudAuthManager = CloudAuthManager.fromContext(context),
            firestoreOverride: FirebaseFirestore? = null,
            orgId: String = CloudAuthManager.TARGET_ORG_ID,
            allowEmulatorWrite: Boolean = false
        ): OutboundSyncResult = syncMutex.withLock {
            val membership = authManager.verifyCurrentUserMembership()
            if (!authManager.isVerifiedAdmin(membership)) {
                Log.w(TAG, "Outbound sync blocked (ADMIN + named DB required): ${membership.reason}")
                return@withLock OutboundSyncResult(deferredByAuthOrGuard = true)
            }

            if (!LIVE_PRODUCTION_WRITES_ENABLED && !allowEmulatorWrite) {
                Log.w(TAG, "WRITE_GUARD: Outbound worker skipped because production writes are disabled.")
                return@withLock OutboundSyncResult(deferredByAuthOrGuard = true)
            }

            val firestore = firestoreOverride ?: run {
                val dbId = context.getString(com.example.R.string.firestore_database_id).trim()
                if (dbId.isEmpty() || dbId == "(default)" || dbId != CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID) {
                    Log.w(TAG, "Refusing invalid/default Firestore database '$dbId'; named database is required.")
                    return@withLock OutboundSyncResult(deferredByAuthOrGuard = true)
                }
                FirebaseFirestore.getInstance(dbId)
            }

            val syncQueueDao = db.syncQueueDao()
            val diagnosticsStore = SyncDiagnosticsStore.getInstance(context)

            var attempted = 0
            var synced = 0
            var skippedDuplicate = 0
            var failedRetryable = 0
            var failedPermanent = 0
            var conflicts = 0
            var coalescedDuplicates = 0
            var batchesCompleted = 0
            var verifiedReadBacks = 0
            var haltedOnFailure = false

            val failedKeysInRun = mutableSetOf<String>()
            val failedTxnIdsInRun = mutableSetOf<String>()
            var consecutiveNetworkFailures = 0

            for (pass in 0 until MAX_RECHECK_PASSES) {
                val retryableItems = syncQueueDao.getRetryableItems(MAX_RETRY_COUNT)
                if (retryableItems.isEmpty()) break

                val groups = coalesceQueueItems(retryableItems).filter { group ->
                    val col = group.collectionName ?: return@filter true
                    val groupKey = "$col::${group.canonicalDocId}"
                    if (groupKey in failedKeysInRun) return@filter false
                    if (col == FirestoreCollections.TRANSACTIONS && isReversalQueueItem(group.primaryItem)) {
                        val targetId = optNullableString(parseJsonOrNull(group.primaryItem.payloadJson), "reversalOfTxnId")
                            ?: group.canonicalDocId.removePrefix("REV-")
                        if (targetId in failedTxnIdsInRun) return@filter false
                    }
                    true
                }
                if (groups.isEmpty()) break

                val batches = groups.chunked(CONTROLLED_BATCH_SIZE)
                Log.d(
                    TAG,
                    "Pass ${pass + 1}: Processing ${groups.size} coalesced sync groups in ${batches.size} controlled batch(es) (size=$CONTROLLED_BATCH_SIZE) from ${retryableItems.size} Room queue entries..."
                )

                var passFailedRetryable = 0

                for ((batchIdx, batchGroups) in batches.withIndex()) {
                    var batchHadFatalHalt = false
                    var batchCompletedCleanly = true
                    for (group in batchGroups) {
                        val item = group.primaryItem
                        attempted++
                        val collectionName = group.collectionName
                        if (collectionName == null) {
                            Log.w(TAG, "Unsupported sync entityType=${item.entityType} for ${item.entityId}; marking FAILED_PERMANENT")
                            syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                            diagnosticsStore.record(
                                SyncDiagnosticsStore.SyncDiagnosticRecord(
                                    queueId = item.id,
                                    entityType = item.entityType,
                                    entityId = item.entityId,
                                    operation = item.operation,
                                    status = "FAILED_PERMANENT",
                                    reason = "Unsupported sync entityType '${item.entityType}'."
                                )
                            )
                            failedPermanent++
                            batchCompletedCleanly = false
                            continue
                        }

                        val groupKey = "$collectionName::${group.canonicalDocId}"
                        try {
                            val execution = when (collectionName) {
                                FirestoreCollections.ACCOUNTS -> syncAccountItem(db, firestore, orgId, item)
                                FirestoreCollections.STONE_COLORS -> syncStoneColorItem(db, firestore, orgId, item)
                                FirestoreCollections.SLAB_WIDTHS -> syncSlabWidthItem(db, firestore, orgId, item)
                                FirestoreCollections.RAW_BLOCKS -> syncRawBlockItem(db, firestore, orgId, item, membership)
                                FirestoreCollections.RAW_BLOCK_FINANCIALS -> syncRawBlockFinancialItem(db, firestore, orgId, item)
                                FirestoreCollections.FINISHED_SLABS -> syncFinishedSlabItem(db, firestore, orgId, item, membership)
                                FirestoreCollections.FINISHED_SLAB_FINANCIALS -> syncFinishedSlabFinancialItem(db, firestore, orgId, item)
                                FirestoreCollections.CUTTING_RECORDS -> syncCuttingRecordItem(db, firestore, orgId, item, membership)
                                FirestoreCollections.CUTTING_RECORD_FINANCIALS -> syncCuttingRecordFinancialItem(db, firestore, orgId, item)
                                FirestoreCollections.TRANSACTIONS -> syncTransactionQueueItem(db, firestore, orgId, item, membership)
                                FirestoreCollections.JOURNAL_ENTRIES -> syncJournalEntryItem(db, firestore, orgId, item)
                                FirestoreCollections.JOURNAL_LINES -> syncJournalLineItem(firestore, orgId, item)
                                FirestoreCollections.AUDIT_LOGS -> syncAuditLogItem(firestore, orgId, item, membership)
                                else -> ItemSyncExecution(
                                    ItemSyncOutcome.INVALID_PERMANENT,
                                    reason = "No sync handler for collection $collectionName."
                                )
                            }

                            when (execution.outcome) {
                                ItemSyncOutcome.SYNCED -> {
                                    consecutiveNetworkFailures = 0
                                    val confirmed = if (execution.verifyAfterCommit && execution.docRef != null) {
                                        verifyRemoteDocumentWritten(execution.docRef, execution.expectedVersion)
                                    } else {
                                        true
                                    }
                                    if (!confirmed) {
                                        Log.e(
                                            TAG,
                                            "Remote read-back confirmation failed for ${item.entityType}:${item.entityId} in batch ${batchIdx + 1}; keeping retryable without halting unrelated items."
                                        )
                                        syncQueueDao.updateStatus(item.id, "FAILED")
                                        diagnosticsStore.record(
                                            SyncDiagnosticsStore.SyncDiagnosticRecord(
                                                queueId = item.id,
                                                entityType = item.entityType,
                                                entityId = item.entityId,
                                                operation = item.operation,
                                                status = "FAILED",
                                                reason = "Cloud read-back confirmation timed out or version mismatch on ${execution.docRef?.path ?: group.canonicalDocId}; queued for retry."
                                            )
                                        )
                                        failedKeysInRun += groupKey
                                        if (collectionName == FirestoreCollections.TRANSACTIONS) {
                                            failedTxnIdsInRun += group.canonicalDocId
                                        }
                                        failedRetryable++
                                        passFailedRetryable++
                                        batchCompletedCleanly = false
                                        consecutiveNetworkFailures++
                                        if (consecutiveNetworkFailures >= MAX_CONSECUTIVE_NETWORK_FAILURES) {
                                            haltedOnFailure = true
                                            batchHadFatalHalt = true
                                            break
                                        }
                                        continue
                                    }
                                    if (execution.verifyAfterCommit && execution.docRef != null) {
                                        verifiedReadBacks++
                                    }
                                    syncQueueDao.markSynced(item.id)
                                    diagnosticsStore.remove(item.id)
                                    if (group.supersededIds.isNotEmpty()) {
                                        group.supersededIds.chunked(200).forEach { chunk ->
                                            syncQueueDao.markManySynced(chunk)
                                            diagnosticsStore.removeByIds(chunk)
                                        }
                                        coalescedDuplicates += group.supersededIds.size
                                    }
                                    synced++
                                }
                                ItemSyncOutcome.SKIPPED_DUPLICATE -> {
                                    consecutiveNetworkFailures = 0
                                    syncQueueDao.markSynced(item.id)
                                    diagnosticsStore.remove(item.id)
                                    if (group.supersededIds.isNotEmpty()) {
                                        group.supersededIds.chunked(200).forEach { chunk ->
                                            syncQueueDao.markManySynced(chunk)
                                            diagnosticsStore.removeByIds(chunk)
                                        }
                                        coalescedDuplicates += group.supersededIds.size
                                    }
                                    skippedDuplicate++
                                }
                                ItemSyncOutcome.CONFLICT -> {
                                    consecutiveNetworkFailures = 0
                                    val reasonText = execution.reason
                                        ?: "Remote Cloud document differs from local change on ${item.entityType}:${item.entityId}."
                                    Log.w(TAG, "Conflict detected for ${item.entityType}:${item.entityId}: $reasonText")
                                    syncQueueDao.markStatusWithoutRetryIncrement(item.id, "CONFLICT")
                                    diagnosticsStore.record(
                                        SyncDiagnosticsStore.SyncDiagnosticRecord(
                                            queueId = item.id,
                                            entityType = item.entityType,
                                            entityId = item.entityId,
                                            operation = item.operation,
                                            status = "CONFLICT",
                                            reason = reasonText,
                                            localSummary = execution.localSummary,
                                            remoteSummary = execution.remoteSummary,
                                            canRetryAsUpdate = execution.canRetryAsUpdate
                                        )
                                    )
                                    failedKeysInRun += groupKey
                                    if (collectionName == FirestoreCollections.TRANSACTIONS) {
                                        failedTxnIdsInRun += group.canonicalDocId
                                    }
                                    conflicts++
                                }
                                ItemSyncOutcome.INVALID_PERMANENT -> {
                                    consecutiveNetworkFailures = 0
                                    val reasonText = execution.reason
                                        ?: "Record data incomplete or forbidden for ${item.entityType}:${item.entityId}."
                                    syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                                    diagnosticsStore.record(
                                        SyncDiagnosticsStore.SyncDiagnosticRecord(
                                            queueId = item.id,
                                            entityType = item.entityType,
                                            entityId = item.entityId,
                                            operation = item.operation,
                                            status = "FAILED_PERMANENT",
                                            reason = reasonText,
                                            localSummary = execution.localSummary,
                                            remoteSummary = execution.remoteSummary,
                                            canRetryAsUpdate = false
                                        )
                                    )
                                    failedKeysInRun += groupKey
                                    failedPermanent++
                                }
                            }
                        } catch (e: Exception) {
                            val ffe = e as? com.google.firebase.firestore.FirebaseFirestoreException
                            if (ffe?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                consecutiveNetworkFailures = 0
                                val msg = "Firestore rule denied write on ${item.entityType}:${item.entityId} (${ffe.message ?: "PERMISSION_DENIED"})."
                                Log.w(TAG, msg, e)
                                syncQueueDao.markStatusWithoutRetryIncrement(item.id, "CONFLICT")
                                diagnosticsStore.record(
                                    SyncDiagnosticsStore.SyncDiagnosticRecord(
                                        queueId = item.id,
                                        entityType = item.entityType,
                                        entityId = item.entityId,
                                        operation = item.operation,
                                        status = "CONFLICT",
                                        reason = msg,
                                        canRetryAsUpdate = item.operation.equals("INSERT", ignoreCase = true)
                                    )
                                )
                                failedKeysInRun += groupKey
                                if (collectionName == FirestoreCollections.TRANSACTIONS) {
                                    failedTxnIdsInRun += group.canonicalDocId
                                }
                                conflicts++
                            } else if (!isRetryableFirestoreException(e)) {
                                consecutiveNetworkFailures = 0
                                val msg = "Non-retryable Firestore error (${ffe?.code?.name ?: e::class.java.simpleName}): ${e.message ?: "Unknown"}."
                                Log.e(TAG, "Non-retryable sync failure on ${item.entityType}:${item.entityId}", e)
                                syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                                diagnosticsStore.record(
                                    SyncDiagnosticsStore.SyncDiagnosticRecord(
                                        queueId = item.id,
                                        entityType = item.entityType,
                                        entityId = item.entityId,
                                        operation = item.operation,
                                        status = "FAILED_PERMANENT",
                                        reason = msg
                                    )
                                )
                                failedKeysInRun += groupKey
                                failedPermanent++
                            } else {
                                val errDetail = "${ffe?.code?.name ?: e::class.java.simpleName}: ${e.message ?: "Transient error"}"
                                Log.e(TAG, "Transient sync failure on ${item.entityType}:${item.entityId} (retryCount=${item.retryCount}): $errDetail", e)
                                syncQueueDao.updateStatus(item.id, "FAILED")
                                diagnosticsStore.record(
                                    SyncDiagnosticsStore.SyncDiagnosticRecord(
                                        queueId = item.id,
                                        entityType = item.entityType,
                                        entityId = item.entityId,
                                        operation = item.operation,
                                        status = "FAILED",
                                        reason = errDetail
                                    )
                                )
                                failedKeysInRun += groupKey
                                if (collectionName == FirestoreCollections.TRANSACTIONS) {
                                    failedTxnIdsInRun += group.canonicalDocId
                                }
                                failedRetryable++
                                passFailedRetryable++
                                batchCompletedCleanly = false

                                if (ffe?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.UNAUTHENTICATED) {
                                    haltedOnFailure = true
                                    batchHadFatalHalt = true
                                    break
                                }
                                if (isNetworkOrConnectivityException(e)) {
                                    consecutiveNetworkFailures++
                                    if (consecutiveNetworkFailures >= MAX_CONSECUTIVE_NETWORK_FAILURES) {
                                        Log.w(TAG, "Halting remaining batches after $consecutiveNetworkFailures consecutive connectivity failures.")
                                        haltedOnFailure = true
                                        batchHadFatalHalt = true
                                        break
                                    }
                                }
                            }
                        }
                    }

                    syncQueueDao.clearSyncedItems()
                    if (batchCompletedCleanly) {
                        batchesCompleted++
                    }
                    if (batchHadFatalHalt) {
                        break
                    }
                }

                if (passFailedRetryable > 0 || haltedOnFailure) break
                if (syncQueueDao.getRetryableCount(MAX_RETRY_COUNT) == 0) break
            }

            val remaining = syncQueueDao.getRetryableCount(MAX_RETRY_COUNT)
            return@withLock OutboundSyncResult(
                attempted = attempted,
                synced = synced,
                skippedDuplicate = skippedDuplicate,
                failedRetryable = failedRetryable,
                failedPermanent = failedPermanent,
                conflicts = conflicts,
                coalescedDuplicates = coalescedDuplicates,
                deferredByAuthOrGuard = false,
                remainingRetryable = remaining,
                batchesCompleted = batchesCompleted,
                verifiedReadBacks = verifiedReadBacks,
                haltedOnFailure = haltedOnFailure
            )
        }

        private enum class ItemSyncOutcome {
            SYNCED,
            SKIPPED_DUPLICATE,
            CONFLICT,
            INVALID_PERMANENT
        }

        private data class ItemSyncExecution(
            val outcome: ItemSyncOutcome,
            val docRef: DocumentReference? = null,
            val expectedVersion: Long? = null,
            val verifyAfterCommit: Boolean = false,
            val reason: String? = null,
            val localSummary: String = "",
            val remoteSummary: String = "",
            val canRetryAsUpdate: Boolean = false
        )

        private suspend fun verifyRemoteDocumentWritten(
            docRef: DocumentReference,
            expectedVersion: Long?
        ): Boolean {
            return try {
                val snap = try {
                    docRef.get(Source.SERVER).await()
                } catch (firstErr: Exception) {
                    if (isRetryableFirestoreException(firstErr)) {
                        delay(150L)
                        try {
                            docRef.get(Source.SERVER).await()
                        } catch (secondErr: Exception) {
                            if (isRetryableFirestoreException(secondErr)) {
                                docRef.get().await()
                            } else {
                                throw secondErr
                            }
                        }
                    } else {
                        throw firstErr
                    }
                }
                if (!snap.exists()) return false
                if (expectedVersion != null) {
                    val remoteVersion = snap.safeLong("version") ?: 1L
                    remoteVersion >= expectedVersion
                } else {
                    true
                }
            } catch (e: Exception) {
                Log.w(TAG, "Remote read-back confirmation failed for ${docRef.path}: ${e.message}")
                false
            }
        }

        private fun orgCollectionDoc(
            firestore: FirebaseFirestore,
            orgId: String,
            collection: String,
            docId: String
        ): DocumentReference = firestore.collection(FirestoreCollections.ORGANIZATIONS)
            .document(orgId)
            .collection(collection)
            .document(docId)

        private suspend fun syncAccountItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val roomAcc = db.accountDao().getAccountById(item.entityId)
            val json = parseJsonOrNull(item.payloadJson)
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(roomAcc?.id ?: item.entityId)
            val acc: AccountEntity = roomAcc ?: run {
                val j = json ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                val name = j.optString("name").takeIf { it.isNotBlank() } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                AccountEntity(
                    id = docId,
                    code = j.optString("code", docId.take(8)),
                    name = name,
                    category = j.optString("category", "ASSET"),
                    subCategory = j.optString("subCategory", "CASH"),
                    partyType = optNullableString(j, "partyType"),
                    isSystem = j.optBoolean("isSystem", false),
                    isActive = j.optBoolean("isActive", true),
                    openingBalance = j.optDouble("openingBalance", 0.0)
                )
            }

            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.ACCOUNTS, docId)
            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "id" to docId,
                            "code" to acc.code,
                            "name" to acc.name,
                            "category" to acc.category,
                            "subCategory" to acc.subCategory,
                            "partyType" to acc.partyType,
                            "isSystem" to acc.isSystem,
                            "isActive" to acc.isActive,
                            "openingBalance" to acc.openingBalance,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_acc", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                // Immutable fields must match remote document
                val remoteCode = snap.safeString("code") ?: acc.code
                val remoteCat = snap.safeString("category") ?: acc.category
                val remoteSub = snap.safeString("subCategory") ?: acc.subCategory
                val remoteSys = snap.safeBoolean("isSystem") ?: acc.isSystem
                val remoteOpen = snap.safeDouble("openingBalance") ?: acc.openingBalance
                val immutableMismatch =
                    remoteCode != acc.code ||
                        remoteCat != acc.category ||
                        remoteSub != acc.subCategory ||
                        remoteSys != acc.isSystem ||
                        !sameDouble(remoteOpen, acc.openingBalance)

                val remoteName = snap.safeString("name")
                val remoteActive = snap.safeBoolean("isActive")
                val remotePartyType = snap.safeString("partyType")
                val mutableMatches = remoteName == acc.name &&
                    remoteActive == acc.isActive &&
                    sameText(remotePartyType, acc.partyType)

                if (!immutableMismatch && mutableMatches) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                if (immutableMismatch) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Immutable account field mismatch (code/category/subCategory/openingBalance cannot change on Cloud).",
                        localSummary = "${acc.code} • ${acc.category}/${acc.subCategory} • Open=${acc.openingBalance}",
                        remoteSummary = "$remoteCode • $remoteCat/$remoteSub • Open=$remoteOpen",
                        canRetryAsUpdate = false
                    )
                }
                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local INSERT differs from already-updated Cloud account (v$remoteVersion).",
                        localSummary = "Name=${acc.name}, Active=${acc.isActive}",
                        remoteSummary = "Name=$remoteName, Active=$remoteActive (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }
                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "name" to acc.name,
                        "isActive" to acc.isActive,
                        "partyType" to acc.partyType,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_acc_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncStoneColorItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            val rawName = item.entityId.removePrefix("color_").trim()
            val roomColors = db.stoneColorDao().getAllStoneColorsSync()
            val roomColor = roomColors.firstOrNull { it.name.trim().equals(rawName, ignoreCase = true) }
            val json = parseJsonOrNull(item.payloadJson)

            if (item.operation.equals("DELETE", ignoreCase = true)) {
                val delDocId = resolveCanonicalDocId(FirestoreCollections.STONE_COLORS, item)
                val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.STONE_COLORS, delDocId)
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val color: StoneColorEntity = roomColor ?: run {
                val j = json ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                val name = j.optString("name").ifBlank { rawName }.trim()
                if (name.isBlank()) return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                StoneColorEntity(
                    name = name,
                    description = j.optString("description", ""),
                    isActive = j.optBoolean("isActive", true),
                    hexCode = j.optString("hexCode", "#D4AF37")
                )
            }
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId("color_${color.name.trim()}")
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.STONE_COLORS, docId)
            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "name" to color.name.trim(),
                            "description" to color.description,
                            "isActive" to color.isActive,
                            "hexCode" to color.hexCode,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_color", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                if (snap.safeString("description") == color.description &&
                    snap.safeBoolean("isActive") == color.isActive &&
                    snap.safeString("hexCode") == color.hexCode
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local stone color INSERT differs from Cloud doc (v$remoteVersion).",
                        localSummary = "Hex=${color.hexCode}, Active=${color.isActive}",
                        remoteSummary = "Hex=${snap.safeString("hexCode")}, Active=${snap.safeBoolean("isActive")} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }
                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "description" to color.description,
                        "isActive" to color.isActive,
                        "hexCode" to color.hexCode,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_color_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncSlabWidthItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            val json = parseJsonOrNull(item.payloadJson)
            val widthInches = json?.optDouble("widthInches", Double.NaN)?.takeIf { it.isFinite() }
                ?: item.entityId.removePrefix("width_").replace("_", ".").toDoubleOrNull()
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)

            val widthKey = String.format(Locale.US, "%.2f", widthInches).replace(".", "_")
            val docId = "width_$widthKey"
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.SLAB_WIDTHS, docId)

            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val roomWidth: SlabWidthEntity = db.slabWidthDao().getAllWidthsSync()
                .firstOrNull { abs(it.widthInches - widthInches) < 0.001 }
                ?: SlabWidthEntity(
                    widthInches = widthInches,
                    isCustom = json?.optBoolean("isCustom", true) ?: true,
                    isActive = json?.optBoolean("isActive", true) ?: true
                )

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "widthInches" to roomWidth.widthInches,
                            "isCustom" to roomWidth.isCustom,
                            "isActive" to roomWidth.isActive,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_width", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                if (snap.safeBoolean("isActive") == roomWidth.isActive &&
                    snap.safeBoolean("isCustom") == roomWidth.isCustom
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local slab width INSERT differs from Cloud doc (v$remoteVersion).",
                        localSummary = "Width=${roomWidth.widthInches}\", Active=${roomWidth.isActive}",
                        remoteSummary = "Active=${snap.safeBoolean("isActive")} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }
                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "isCustom" to roomWidth.isCustom,
                        "isActive" to roomWidth.isActive,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_width_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncRawBlockItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity,
            membership: CloudAuthManager.CloudMembershipResult
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
                val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.RAW_BLOCKS, docId)
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val block = findRoomRawBlock(db, item.entityId)
            val json = parseJsonOrNull(item.payloadJson)
            val resolved: RawBlockEntity = block ?: run {
                val j = json ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                val bn = j.optString("blockNumber").ifBlank { item.entityId }.trim()
                if (bn.isBlank()) return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                RawBlockEntity(
                    blockNumber = bn,
                    purchaseDate = j.optLong("purchaseDate", System.currentTimeMillis()),
                    purchaseDateString = j.optString("purchaseDateString", ""),
                    supplierName = j.optString("supplierName", ""),
                    stoneColor = j.optString("stoneColor", ""),
                    vehicleNumber = j.optString("vehicleNumber", ""),
                    weightTons = j.optDouble("weightTons", 0.0),
                    ratePerTon = 0.0,
                    purchaseCost = 0.0,
                    freightCost = 0.0,
                    totalLandedCost = 0.0,
                    cuttingStatus = j.optString("cuttingStatus", "RAW"),
                    notes = j.optString("notes", ""),
                    cuttingCompany = optNullableString(j, "cuttingCompany"),
                    saleDateString = optNullableString(j, "saleDateString"),
                    producedSqft = j.optDouble("producedSqft", 0.0),
                    purchaseStatus = j.optString("purchaseStatus", "FINALIZED"),
                    auditHistoryJson = j.optString("auditHistoryJson", "[]")
                )
            }

            if (resolved.cuttingStatus !in VALID_CUTTING_STATUSES || resolved.purchaseStatus !in VALID_PURCHASE_STATUSES) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            if (resolved.weightTons <= 0.0 && resolved.cuttingStatus != "REVERSED") {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(resolved.blockNumber)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.RAW_BLOCKS, docId)
            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    val requiresRootOwnerCreate = resolved.cuttingStatus == "REVERSED" ||
                        resolved.purchaseStatus in setOf("REVISED", "REVERSED")
                    if (requiresRootOwnerCreate && !membership.isRootOwner) {
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                    }
                    tx.set(
                        docRef,
                        mapOf(
                            "blockNumber" to resolved.blockNumber,
                            "purchaseDate" to resolved.purchaseDate,
                            "purchaseDateString" to resolved.purchaseDateString,
                            "stoneColor" to resolved.stoneColor,
                            "vehicleNumber" to resolved.vehicleNumber,
                            "weightTons" to resolved.weightTons,
                            "cuttingStatus" to resolved.cuttingStatus,
                            "notes" to resolved.notes,
                            "cuttingCompany" to resolved.cuttingCompany,
                            "saleDateString" to resolved.saleDateString,
                            "producedSqft" to resolved.producedSqft,
                            "purchaseStatus" to resolved.purchaseStatus,
                            "auditHistoryJson" to resolved.auditHistoryJson,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_blk", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val remoteCuttingStatus = snap.safeString("cuttingStatus") ?: "RAW"
                val remotePurchaseStatus = snap.safeString("purchaseStatus") ?: "FINALIZED"
                val remoteWeightTons = snap.safeDouble("weightTons") ?: 0.0
                val safePurchaseStatus = if (remotePurchaseStatus == "FINALIZED" &&
                    resolved.purchaseStatus !in setOf("FINALIZED", "REVISED", "REVERSED")
                ) {
                    remotePurchaseStatus
                } else {
                    resolved.purchaseStatus
                }

                val isEquivalent = remoteCuttingStatus == resolved.cuttingStatus &&
                    sameText(snap.safeString("cuttingCompany"), resolved.cuttingCompany) &&
                    sameText(snap.safeString("notes"), resolved.notes) &&
                    sameDouble(snap.safeDouble("producedSqft") ?: 0.0, resolved.producedSqft) &&
                    sameText(snap.safeString("vehicleNumber"), resolved.vehicleNumber) &&
                    sameDouble(remoteWeightTons, resolved.weightTons) &&
                    sameText(snap.safeString("auditHistoryJson"), resolved.auditHistoryJson) &&
                    remotePurchaseStatus == safePurchaseStatus

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                // Conflict guards matching firestore.rules progression & weight invariants
                if (remoteCuttingStatus == "REVERSED" && resolved.cuttingStatus != "REVERSED") {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Cloud block is already REVERSED while local block has status '${resolved.cuttingStatus}'.",
                        localSummary = "Cutting=${resolved.cuttingStatus}, Weight=${resolved.weightTons}t",
                        remoteSummary = "Cutting=$remoteCuttingStatus, Weight=${remoteWeightTons}t",
                        canRetryAsUpdate = false
                    )
                }
                if ((remoteCuttingStatus == "SLICED" || remoteCuttingStatus == "SOLD_RAW") &&
                    resolved.cuttingStatus !in setOf(remoteCuttingStatus, "REVERSED")
                ) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Cloud block status '$remoteCuttingStatus' cannot revert to local '${resolved.cuttingStatus}'.",
                        localSummary = "Cutting=${resolved.cuttingStatus}, Weight=${resolved.weightTons}t",
                        remoteSummary = "Cutting=$remoteCuttingStatus, Weight=${remoteWeightTons}t",
                        canRetryAsUpdate = false
                    )
                }
                if (!sameDouble(remoteWeightTons, resolved.weightTons) &&
                    remoteCuttingStatus !in setOf("RAW", "PROCESSING", "IN_CUTTING")
                ) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Weight differs (${resolved.weightTons}t local vs ${remoteWeightTons}t Cloud) after block reached '$remoteCuttingStatus'.",
                        localSummary = "Weight=${resolved.weightTons}t, Cutting=${resolved.cuttingStatus}",
                        remoteSummary = "Weight=${remoteWeightTons}t, Cutting=$remoteCuttingStatus",
                        canRetryAsUpdate = false
                    )
                }
                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local raw block INSERT differs from Cloud doc (v$remoteVersion).",
                        localSummary = "Cutting=${resolved.cuttingStatus}, Weight=${resolved.weightTons}t, Produced=${resolved.producedSqft}",
                        remoteSummary = "Cutting=$remoteCuttingStatus, Weight=${remoteWeightTons}t, Produced=${snap.safeDouble("producedSqft") ?: 0.0} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                // Preserve exact remote weightTons when within tolerance or immutable to prevent float-precision rule denials
                val safeWeightTons = if (sameDouble(remoteWeightTons, resolved.weightTons) ||
                    remoteCuttingStatus !in setOf("RAW", "PROCESSING", "IN_CUTTING")
                ) {
                    remoteWeightTons
                } else {
                    resolved.weightTons
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "cuttingStatus" to resolved.cuttingStatus,
                        "cuttingCompany" to resolved.cuttingCompany,
                        "notes" to resolved.notes,
                        "producedSqft" to resolved.producedSqft,
                        "vehicleNumber" to resolved.vehicleNumber,
                        "weightTons" to safeWeightTons,
                        "auditHistoryJson" to resolved.auditHistoryJson,
                        "purchaseStatus" to safePurchaseStatus,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_blk_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncRawBlockFinancialItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
                val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.RAW_BLOCK_FINANCIALS, docId)
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val block = findRoomRawBlock(db, item.entityId)
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT, reason = "Raw block '${item.entityId}' no longer exists in Room.")
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(block.blockNumber)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.RAW_BLOCK_FINANCIALS, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "blockNumber" to block.blockNumber,
                            "supplierName" to block.supplierName,
                            "ratePerTon" to block.ratePerTon,
                            "purchaseCost" to block.purchaseCost,
                            "freightCost" to block.freightCost,
                            "totalLandedCost" to block.totalLandedCost,
                            "cuttingCost" to block.cuttingCost,
                            "additionalCuttingCharges" to block.additionalCuttingCharges,
                            "totalProductionCost" to block.totalProductionCost,
                            "costPerSqft" to block.costPerSqft,
                            "saleAmount" to block.saleAmount,
                            "buyerName" to block.buyerName,
                            "provisionalRate" to block.provisionalRate,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_blk_fin", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val isEquivalent = sameText(snap.safeString("supplierName"), block.supplierName) &&
                    sameDouble(snap.safeDouble("ratePerTon") ?: 0.0, block.ratePerTon) &&
                    sameDouble(snap.safeDouble("purchaseCost") ?: 0.0, block.purchaseCost) &&
                    sameDouble(snap.safeDouble("freightCost") ?: 0.0, block.freightCost) &&
                    sameDouble(snap.safeDouble("totalLandedCost") ?: 0.0, block.totalLandedCost) &&
                    sameDouble(snap.safeDouble("cuttingCost") ?: 0.0, block.cuttingCost) &&
                    sameDouble(snap.safeDouble("additionalCuttingCharges") ?: 0.0, block.additionalCuttingCharges) &&
                    sameDouble(snap.safeDouble("totalProductionCost") ?: 0.0, block.totalProductionCost) &&
                    sameDouble(snap.safeDouble("costPerSqft") ?: 0.0, block.costPerSqft) &&
                    sameDouble(snap.safeDouble("saleAmount"), block.saleAmount) &&
                    sameText(snap.safeString("buyerName"), block.buyerName) &&
                    sameDouble(snap.safeDouble("provisionalRate") ?: 0.0, block.provisionalRate)

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local raw block financial INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "Rate=${block.ratePerTon}, TotalProd=${block.totalProductionCost}, Cost/sqft=${block.costPerSqft}",
                        remoteSummary = "Rate=${snap.safeDouble("ratePerTon") ?: 0.0}, TotalProd=${snap.safeDouble("totalProductionCost") ?: 0.0}, Cost/sqft=${snap.safeDouble("costPerSqft") ?: 0.0} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "supplierName" to block.supplierName,
                        "ratePerTon" to block.ratePerTon,
                        "purchaseCost" to block.purchaseCost,
                        "freightCost" to block.freightCost,
                        "totalLandedCost" to block.totalLandedCost,
                        "cuttingCost" to block.cuttingCost,
                        "additionalCuttingCharges" to block.additionalCuttingCharges,
                        "totalProductionCost" to block.totalProductionCost,
                        "costPerSqft" to block.costPerSqft,
                        "saleAmount" to block.saleAmount,
                        "buyerName" to block.buyerName,
                        "provisionalRate" to block.provisionalRate,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_blk_fin_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncFinishedSlabItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity,
            membership: CloudAuthManager.CloudMembershipResult
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
                val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.FINISHED_SLABS, docId)
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val slab: FinishedSlabEntity = db.inventoryDao().getFinishedSlab(item.entityId)
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)

            if (slab.status !in VALID_SLAB_STATUSES || slab.quantityPieces < 0) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            if (abs(slab.availableSqft + slab.soldSqft - slab.totalSqft) > 0.01) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(slab.slabId)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.FINISHED_SLABS, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    if (slab.totalSqft <= 0.0 && slab.status != "REVERSED") {
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                    }
                    val needsRootOwner = slab.status != "IN_STOCK" || slab.soldSqft > 0.0
                    if (needsRootOwner && !membership.isRootOwner) {
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                    }
                    tx.set(
                        docRef,
                        mapOf(
                            "slabId" to slab.slabId,
                            "blockNumber" to slab.blockNumber,
                            "stoneColor" to slab.stoneColor,
                            "dateProduced" to slab.dateProduced,
                            "totalSqft" to slab.totalSqft,
                            "soldSqft" to slab.soldSqft,
                            "availableSqft" to slab.availableSqft,
                            "status" to slab.status,
                            "lengthInches" to slab.lengthInches,
                            "widthInches" to slab.widthInches,
                            "quantityPieces" to slab.quantityPieces,
                            "notes" to slab.notes,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_slab", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val remoteTotal = snap.safeDouble("totalSqft") ?: slab.totalSqft
                if (abs(remoteTotal - slab.totalSqft) > 0.01) {
                    Log.w(TAG, "Slab ${slab.slabId} totalSqft conflict ($remoteTotal -> ${slab.totalSqft}); skipping immutable field update.")
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Immutable slab totalSqft differs between local Room (${slab.totalSqft} sqft) and Cloud ($remoteTotal sqft).",
                        localSummary = "Total=${slab.totalSqft}, Avail=${slab.availableSqft}, Sold=${slab.soldSqft}",
                        remoteSummary = "Total=$remoteTotal, Avail=${snap.safeDouble("availableSqft") ?: 0.0}, Sold=${snap.safeDouble("soldSqft") ?: 0.0}",
                        canRetryAsUpdate = false
                    )
                }

                val remoteSold = snap.safeDouble("soldSqft") ?: 0.0
                val remoteAvail = snap.safeDouble("availableSqft") ?: 0.0
                val remotePieces = snap.safeLong("quantityPieces")?.toInt() ?: slab.quantityPieces
                val remoteStatus = snap.safeString("status") ?: "IN_STOCK"
                val remoteNotes = snap.safeString("notes") ?: ""
                if (sameDouble(remoteSold, slab.soldSqft) &&
                    sameDouble(remoteAvail, slab.availableSqft) &&
                    remotePieces == slab.quantityPieces &&
                    remoteStatus == slab.status &&
                    sameText(remoteNotes, slab.notes)
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                if (remoteStatus == "REVERSED" && slab.status != "REVERSED") {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Cloud slab is already REVERSED while local slab is '${slab.status}'.",
                        localSummary = "Status=${slab.status}, Avail=${slab.availableSqft}",
                        remoteSummary = "Status=$remoteStatus, Avail=$remoteAvail",
                        canRetryAsUpdate = false
                    )
                }
                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local slab INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "Avail=${slab.availableSqft}, Sold=${slab.soldSqft}, Pcs=${slab.quantityPieces}",
                        remoteSummary = "Avail=$remoteAvail, Sold=$remoteSold, Pcs=$remotePieces (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                // Reconcile sold/available sqft cleanly against Cloud totalSqft so firestore.rules 0.01 check never fails
                val safeSoldSqft = slab.soldSqft.coerceIn(0.0, remoteTotal)
                val safeAvailableSqft = if (abs((slab.availableSqft + safeSoldSqft) - remoteTotal) > 0.001) {
                    (remoteTotal - safeSoldSqft).coerceAtLeast(0.0)
                } else {
                    slab.availableSqft.coerceAtLeast(0.0)
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "quantityPieces" to slab.quantityPieces,
                        "soldSqft" to safeSoldSqft,
                        "availableSqft" to safeAvailableSqft,
                        "status" to slab.status,
                        "notes" to slab.notes,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_slab_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncFinishedSlabFinancialItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
                val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.FINISHED_SLAB_FINANCIALS, docId)
                return firestore.runTransaction { tx ->
                    val snap = tx.get(docRef)
                    if (!snap.exists()) return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    tx.delete(docRef)
                    ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, null, false)
                }.await()
            }

            val slab = db.inventoryDao().getFinishedSlab(item.entityId)
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT, reason = "Finished slab '${item.entityId}' no longer exists in Room.")
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(slab.slabId)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.FINISHED_SLAB_FINANCIALS, docId)
            val valuation = slab.availableSqft * slab.costPerSqft

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "slabId" to slab.slabId,
                            "blockNumber" to slab.blockNumber,
                            "costPerSqft" to slab.costPerSqft,
                            "sellingRatePerSqft" to slab.sellingRatePerSqft,
                            "totalValuation" to valuation,
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_slab_fin", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val remoteCost = snap.safeDouble("costPerSqft") ?: 0.0
                val remoteSell = snap.safeDouble("sellingRatePerSqft") ?: 0.0
                val remoteVal = snap.safeDouble("totalValuation") ?: 0.0
                val isEquivalent = sameDouble(remoteCost, slab.costPerSqft) &&
                    sameDouble(remoteSell, slab.sellingRatePerSqft) &&
                    sameDouble(remoteVal, valuation)

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local slab financials INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "Cost=${slab.costPerSqft}/sqft, Sell=${slab.sellingRatePerSqft}/sqft, Val=$valuation",
                        remoteSummary = "Cost=$remoteCost/sqft, Sell=$remoteSell/sqft, Val=$remoteVal (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "costPerSqft" to slab.costPerSqft,
                        "sellingRatePerSqft" to slab.sellingRatePerSqft,
                        "totalValuation" to valuation,
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_slab_fin_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncCuttingRecordItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity,
            membership: CloudAuthManager.CloudMembershipResult
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val cr: CuttingRecordEntity = db.inventoryDao().getCuttingRecordById(item.entityId)
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            if (cr.status !in VALID_CUTTING_RECORD_STATUSES) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(cr.id)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.CUTTING_RECORDS, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    if (cr.status == "REVERSED" && !membership.isRootOwner) {
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                    }
                    tx.set(
                        docRef,
                        mapOf(
                            "id" to docId,
                            "recordId" to docId,
                            "blockNumber" to cr.blockNumber,
                            "cuttingDate" to cr.cuttingDate,
                            "cuttingDateString" to cr.cuttingDateString,
                            "cutterName" to cr.cutterName,
                            "producedSqft" to cr.producedSqft.coerceAtLeast(0.0),
                            "wasteTons" to cr.wasteTons.coerceAtLeast(0.0),
                            "status" to cr.status,
                            "notes" to cr.notes,
                            "dispatchWeightTons" to cr.dispatchWeightTons.coerceAtLeast(0.0),
                            "completionDateString" to cr.completionDateString,
                            "wastageSqft" to cr.wastageSqft.coerceAtLeast(0.0),
                            "cutterCharges" to cr.cutterCharges.coerceAtLeast(0.0),
                            "cuttingRatePerTon" to cr.cuttingRatePerTon.coerceAtLeast(0.0),
                            "bladeCharges" to cr.bladeCharges.coerceAtLeast(0.0),
                            "laborCharges" to cr.laborCharges.coerceAtLeast(0.0),
                            "loadingUnloadingCharges" to cr.loadingUnloadingCharges.coerceAtLeast(0.0),
                            "transportCharges" to cr.transportCharges.coerceAtLeast(0.0),
                            "totalCuttingCost" to cr.totalCuttingCost.coerceAtLeast(0.0),
                            "paidAmount" to cr.paidAmount.coerceAtLeast(0.0),
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_cut", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val isEquivalent = sameDouble(snap.safeDouble("producedSqft") ?: 0.0, cr.producedSqft.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("wasteTons") ?: 0.0, cr.wasteTons.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("wastageSqft") ?: 0.0, cr.wastageSqft.coerceAtLeast(0.0)) &&
                    sameText(snap.safeString("completionDateString"), cr.completionDateString) &&
                    sameText(snap.safeString("status"), cr.status) &&
                    sameText(snap.safeString("notes"), cr.notes) &&
                    sameDouble(snap.safeDouble("dispatchWeightTons") ?: 0.0, cr.dispatchWeightTons.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("cutterCharges") ?: 0.0, cr.cutterCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("cuttingRatePerTon") ?: 0.0, cr.cuttingRatePerTon.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("bladeCharges") ?: 0.0, cr.bladeCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("laborCharges") ?: 0.0, cr.laborCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("loadingUnloadingCharges") ?: 0.0, cr.loadingUnloadingCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("transportCharges") ?: 0.0, cr.transportCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("totalCuttingCost") ?: 0.0, cr.totalCuttingCost.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("paidAmount") ?: 0.0, cr.paidAmount.coerceAtLeast(0.0))

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local cutting record INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "Status=${cr.status}, Produced=${cr.producedSqft} sqft, Cost=${cr.totalCuttingCost}",
                        remoteSummary = "Status=${snap.safeString("status")}, Produced=${snap.safeDouble("producedSqft") ?: 0.0} sqft, Cost=${snap.safeDouble("totalCuttingCost") ?: 0.0} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                val remoteDispatchWeight = snap.safeDouble("dispatchWeightTons") ?: 0.0
                val safeDispatchWeight = when {
                    cr.dispatchWeightTons > 0.0 -> cr.dispatchWeightTons
                    remoteDispatchWeight > 0.0 -> remoteDispatchWeight
                    else -> 0.01
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "producedSqft" to cr.producedSqft.coerceAtLeast(0.0),
                        "wasteTons" to cr.wasteTons.coerceAtLeast(0.0),
                        "wastageSqft" to cr.wastageSqft.coerceAtLeast(0.0),
                        "completionDateString" to cr.completionDateString,
                        "status" to cr.status,
                        "notes" to cr.notes,
                        "dispatchWeightTons" to safeDispatchWeight,
                        "cutterCharges" to cr.cutterCharges.coerceAtLeast(0.0),
                        "cuttingRatePerTon" to cr.cuttingRatePerTon.coerceAtLeast(0.0),
                        "bladeCharges" to cr.bladeCharges.coerceAtLeast(0.0),
                        "laborCharges" to cr.laborCharges.coerceAtLeast(0.0),
                        "loadingUnloadingCharges" to cr.loadingUnloadingCharges.coerceAtLeast(0.0),
                        "transportCharges" to cr.transportCharges.coerceAtLeast(0.0),
                        "totalCuttingCost" to cr.totalCuttingCost.coerceAtLeast(0.0),
                        "paidAmount" to cr.paidAmount.coerceAtLeast(0.0),
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_cut_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncCuttingRecordFinancialItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val cr: CuttingRecordEntity = db.inventoryDao().getCuttingRecordById(item.entityId)
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT, reason = "Cutting record '${item.entityId}' no longer exists in Room.")

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(cr.id)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.CUTTING_RECORD_FINANCIALS, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (!snap.exists()) {
                    tx.set(
                        docRef,
                        mapOf(
                            "id" to docId,
                            "recordId" to docId,
                            "blockNumber" to cr.blockNumber,
                            "cutterCharges" to cr.cutterCharges.coerceAtLeast(0.0),
                            "cuttingRatePerTon" to cr.cuttingRatePerTon.coerceAtLeast(0.0),
                            "bladeCharges" to cr.bladeCharges.coerceAtLeast(0.0),
                            "laborCharges" to cr.laborCharges.coerceAtLeast(0.0),
                            "loadingUnloadingCharges" to cr.loadingUnloadingCharges.coerceAtLeast(0.0),
                            "transportCharges" to cr.transportCharges.coerceAtLeast(0.0),
                            "totalCuttingCost" to cr.totalCuttingCost.coerceAtLeast(0.0),
                            "paidAmount" to cr.paidAmount.coerceAtLeast(0.0),
                            "version" to 1L,
                            "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_cut_fin", docId),
                            "updatedAt" to FieldValue.serverTimestamp()
                        )
                    )
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
                }

                val isEquivalent = sameDouble(snap.safeDouble("cutterCharges") ?: 0.0, cr.cutterCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("cuttingRatePerTon") ?: 0.0, cr.cuttingRatePerTon.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("bladeCharges") ?: 0.0, cr.bladeCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("laborCharges") ?: 0.0, cr.laborCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("loadingUnloadingCharges") ?: 0.0, cr.loadingUnloadingCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("transportCharges") ?: 0.0, cr.transportCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("totalCuttingCost") ?: 0.0, cr.totalCuttingCost.coerceAtLeast(0.0)) &&
                    sameDouble(snap.safeDouble("paidAmount") ?: 0.0, cr.paidAmount.coerceAtLeast(0.0))

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local cutting financials INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "TotalCost=${cr.totalCuttingCost}, Paid=${cr.paidAmount}",
                        remoteSummary = "TotalCost=${snap.safeDouble("totalCuttingCost") ?: 0.0}, Paid=${snap.safeDouble("paidAmount") ?: 0.0} (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "cutterCharges" to cr.cutterCharges.coerceAtLeast(0.0),
                        "cuttingRatePerTon" to cr.cuttingRatePerTon.coerceAtLeast(0.0),
                        "bladeCharges" to cr.bladeCharges.coerceAtLeast(0.0),
                        "laborCharges" to cr.laborCharges.coerceAtLeast(0.0),
                        "loadingUnloadingCharges" to cr.loadingUnloadingCharges.coerceAtLeast(0.0),
                        "transportCharges" to cr.transportCharges.coerceAtLeast(0.0),
                        "totalCuttingCost" to cr.totalCuttingCost.coerceAtLeast(0.0),
                        "paidAmount" to cr.paidAmount.coerceAtLeast(0.0),
                        "version" to nextVersion,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_cut_fin_upd_$docId", "v$nextVersion"),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncTransactionQueueItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity,
            membership: CloudAuthManager.CloudMembershipResult
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                Log.w(TAG, "Refusing hard DELETE for transaction ${item.entityId}; rules forbid deletes.")
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }

            val roomTxn = db.transactionDao().getTransactionById(item.entityId)
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.TRANSACTIONS, docId)
            val json = parseJsonOrNull(item.payloadJson)
            val queuedIdempotency = json?.optString("idempotencyKey")?.takeIf { it.isNotBlank() }

            return firestore.runTransaction { tx ->
                val remoteSnap = tx.get(docRef)
                if (!remoteSnap.exists()) {
                    val createPayload = buildValidatedTransactionCreatePayload(
                        entityId = docId,
                        roomTxn = roomTxn,
                        payloadJson = item.payloadJson
                    ) ?: run {
                        Log.w(TAG, "Incomplete or invalid transaction payload for ${item.entityId}; refusing upload.")
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                    }
                    val isRevCreate = createPayload["isReversed"] as? Boolean ?: false
                    if (isRevCreate && !membership.isRootOwner) {
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                    }
                    val expectedVersion = (createPayload["version"] as? Number)?.toLong() ?: 1L
                    tx.set(docRef, createPayload)
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, expectedVersion, true)
                }

                val remoteIdempotency = remoteSnap.safeString("idempotencyKey")
                if (queuedIdempotency != null && queuedIdempotency == remoteIdempotency) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                // Check immutable core financial terms against firestore.rules
                if (roomTxn != null) {
                    val remoteAmount = remoteSnap.safeDouble("amount") ?: roomTxn.amount
                    val remoteType = remoteSnap.safeString("type") ?: roomTxn.type
                    val remoteDate = remoteSnap.safeDateMs("date") ?: roomTxn.date
                    val partyMismatch = remoteSnap.contains("partyName") &&
                        !sameText(remoteSnap.safeString("partyName"), roomTxn.partyName)
                    val cashMismatch = remoteSnap.contains("cashAccountId") &&
                        !sameText(remoteSnap.safeString("cashAccountId"), roomTxn.cashAccountId)

                    if (!sameDouble(remoteAmount, roomTxn.amount) ||
                        remoteType != roomTxn.type ||
                        remoteDate != roomTxn.date ||
                        partyMismatch ||
                        cashMismatch
                    ) {
                        val diffs = buildList {
                            if (!sameDouble(remoteAmount, roomTxn.amount)) add("amount (${roomTxn.amount} vs $remoteAmount)")
                            if (remoteType != roomTxn.type) add("type (${roomTxn.type} vs $remoteType)")
                            if (remoteDate != roomTxn.date) add("date (${roomTxn.date} vs $remoteDate)")
                            if (partyMismatch) add("party (${roomTxn.partyName} vs ${remoteSnap.safeString("partyName")})")
                            if (cashMismatch) add("cashAccount (${roomTxn.cashAccountId} vs ${remoteSnap.safeString("cashAccountId")})")
                        }.joinToString(", ")
                        Log.w(TAG, "Immutable financial field mismatch for txn $docId ($diffs); flagging CONFLICT instead of overwriting.")
                        return@runTransaction ItemSyncExecution(
                            outcome = ItemSyncOutcome.CONFLICT,
                            reason = "Immutable transaction field(s) differ: $diffs. Cloud rules block changing core amount/date/party.",
                            localSummary = "${roomTxn.type} PKR ${roomTxn.amount} (${roomTxn.partyName ?: "—"})",
                            remoteSummary = "$remoteType PKR $remoteAmount (${remoteSnap.safeString("partyName") ?: "—"})",
                            canRetryAsUpdate = false
                        )
                    }
                }

                val remotePaid = remoteSnap.safeDouble("paidAmount")
                val remoteReversed = remoteSnap.safeBoolean("isReversed") ?: false
                val remoteStatus = remoteSnap.safeString("paymentStatus")
                val remoteNotes = remoteSnap.safeString("notes")
                val remoteReversalOf = remoteSnap.safeString("reversalOfTxnId")

                val localPaid = roomTxn?.paidAmount ?: optNullableDouble(json, "paidAmount")
                val localReversed = roomTxn?.isReversed ?: (json?.optBoolean("isReversed", false) ?: false)
                val localStatus = roomTxn?.paymentStatus ?: optNullableString(json, "paymentStatus")
                val localNotes = roomTxn?.notes ?: optNullableString(json, "notes")
                val localReversalOf = roomTxn?.reversalOfTxnId ?: optNullableString(json, "reversalOfTxnId")

                if (remoteReversed && !localReversed) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Cloud transaction is already REVERSED while local transaction is active.",
                        localSummary = "Reversed=$localReversed, Paid=${localPaid ?: 0.0}",
                        remoteSummary = "Reversed=true, Paid=${remotePaid ?: 0.0}",
                        canRetryAsUpdate = false
                    )
                }

                val isMutableEquivalent = sameDouble(remotePaid, localPaid) &&
                    remoteReversed == localReversed &&
                    sameText(remoteStatus, localStatus) &&
                    sameText(remoteNotes, localNotes) &&
                    sameText(remoteReversalOf, localReversalOf)

                if (isMutableEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (remoteSnap.safeLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(
                        outcome = ItemSyncOutcome.CONFLICT,
                        reason = "Local transaction INSERT differs from updated Cloud doc (v$remoteVersion).",
                        localSummary = "Paid=${localPaid ?: 0.0}, Status=$localStatus, Rev=$localReversed",
                        remoteSummary = "Paid=${remotePaid ?: 0.0}, Status=$remoteStatus, Rev=$remoteReversed (v$remoteVersion)",
                        canRetryAsUpdate = true
                    )
                }

                val updatePayload = buildWhitelistedTransactionUpdatePayload(
                    entityId = docId,
                    remoteSnapshot = remoteSnap,
                    remoteVersion = remoteVersion,
                    roomTxn = roomTxn,
                    payloadJson = item.payloadJson
                ) ?: return@runTransaction ItemSyncExecution(
                    outcome = ItemSyncOutcome.CONFLICT,
                    reason = "Unable to build safe whitelisted update payload for transaction $docId.",
                    canRetryAsUpdate = false
                )

                val nextVersion = (updatePayload["version"] as? Number)?.toLong() ?: (remoteVersion + 1L)
                tx.update(docRef, updatePayload)
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, nextVersion, true)
            }.await()
        }

        private suspend fun syncJournalEntryItem(
            db: SalzaDatabase,
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val je: JournalEntryEntity = db.journalDao().getEntryById(item.entityId) ?: run {
                val j = parseJsonOrNull(item.payloadJson) ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                JournalEntryEntity(
                    id = item.entityId,
                    transactionId = j.optString("transactionId").ifBlank { return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT) },
                    date = j.optLong("date", 0L).takeIf { it > 0L } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT),
                    reference = j.optString("reference", item.entityId),
                    description = j.optString("description", "")
                )
            }
            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(je.id)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.JOURNAL_ENTRIES, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (snap.exists()) {
                    return@runTransaction if (snap.safeString("transactionId") == je.transactionId) {
                        ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    } else {
                        ItemSyncExecution(
                            outcome = ItemSyncOutcome.CONFLICT,
                            reason = "Immutable journal entry $docId maps to different transaction in Cloud (${snap.safeString("transactionId")} vs ${je.transactionId})."
                        )
                    }
                }
                tx.set(
                    docRef,
                    mapOf(
                        "id" to docId,
                        "transactionId" to je.transactionId,
                        "date" to je.date,
                        "reference" to je.reference,
                        "description" to je.description,
                        "version" to 1L,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_je", docId),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
            }.await()
        }

        private suspend fun syncJournalLineItem(
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val j = parseJsonOrNull(item.payloadJson) ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val journalEntryId = j.optString("journalEntryId").takeIf { it.isNotBlank() } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val accountId = j.optString("accountId").takeIf { it.isNotBlank() } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val accountName = j.optString("accountName", accountId)
            val debit = j.optDouble("debit", Double.NaN).takeIf { it.isFinite() && it >= 0.0 } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val credit = j.optDouble("credit", Double.NaN).takeIf { it.isFinite() && it >= 0.0 } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val description = j.optString("description", "")
            val lineIndex = j.optInt("lineIndex", 0)

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(
                j.optString("id").takeIf { it.isNotBlank() } ?: item.entityId
            )
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.JOURNAL_LINES, docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (snap.exists()) {
                    val matches = snap.safeString("journalEntryId") == journalEntryId &&
                        snap.safeString("accountId") == accountId &&
                        sameDouble(snap.safeDouble("debit") ?: 0.0, debit) &&
                        sameDouble(snap.safeDouble("credit") ?: 0.0, credit)
                    return@runTransaction if (matches) {
                        ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    } else {
                        ItemSyncExecution(
                            outcome = ItemSyncOutcome.CONFLICT,
                            reason = "Immutable journal line $docId differs in Cloud (acc=${snap.safeString("accountId")}, dr=${snap.safeDouble("debit")}, cr=${snap.safeDouble("credit")})."
                        )
                    }
                }
                tx.set(
                    docRef,
                    mapOf(
                        "id" to docId,
                        "journalEntryId" to journalEntryId,
                        "accountId" to accountId,
                        "accountName" to accountName,
                        "debit" to debit,
                        "credit" to credit,
                        "description" to description,
                        "lineIndex" to lineIndex,
                        "version" to 1L,
                        "idempotencyKey" to IdempotencyHelper.generateIdempotencyKey("android_jl", docId),
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
            }.await()
        }

        private suspend fun syncAuditLogItem(
            firestore: FirebaseFirestore,
            orgId: String,
            item: SyncQueueEntity,
            membership: CloudAuthManager.CloudMembershipResult
        ): ItemSyncExecution {
            if (item.operation.equals("DELETE", ignoreCase = true)) {
                return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            }
            val j = parseJsonOrNull(item.payloadJson) ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val action = j.optString("action").takeIf { it.isNotBlank() } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val details = j.optString("details", "")
            val uid = membership.uid ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
            val email = membership.email?.takeIf { it.isNotBlank() } ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)

            val docId = CloudMigrationDryRunEngine.sanitizeFirestoreDocId(item.entityId)
            val docRef = orgCollectionDoc(firestore, orgId, FirestoreCollections.AUDIT_LOGS, docId)
            val idempotencyKey = j.optString("idempotencyKey").takeIf { it.isNotBlank() }
                ?: IdempotencyHelper.generateIdempotencyKey("android_log", docId)

            return firestore.runTransaction { tx ->
                val snap = tx.get(docRef)
                if (snap.exists()) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                tx.set(
                    docRef,
                    mapOf(
                        "id" to docId,
                        "action" to action,
                        "details" to details,
                        "authorUid" to uid,
                        "authorEmail" to email,
                        "timestamp" to FieldValue.serverTimestamp(),
                        "version" to 1L,
                        "idempotencyKey" to idempotencyKey,
                        "updatedAt" to FieldValue.serverTimestamp()
                    )
                )
                ItemSyncExecution(ItemSyncOutcome.SYNCED, docRef, 1L, true)
            }.await()
        }

        private suspend fun findRoomRawBlock(db: SalzaDatabase, key: String): RawBlockEntity? {
            return db.inventoryDao().getRawBlock(key)
                ?: db.inventoryDao().getRawBlock(key.trim().uppercase(Locale.US))
                ?: db.inventoryDao().getAllRawBlocksSync().firstOrNull {
                    CloudMigrationDryRunEngine.sanitizeFirestoreDocId(it.blockNumber) == key ||
                        it.blockNumber.trim().equals(key.trim(), ignoreCase = true)
                }
        }

        fun resolveEntityTypesForCleanup(entityType: String): List<String> {
            return when (entityType.trim().uppercase(Locale.US)) {
                "TRANSACTION", "TRANSACTIONS" -> listOf("TRANSACTION", "TRANSACTIONS")
                "ACCOUNT", "ACCOUNTS" -> listOf("ACCOUNT", "ACCOUNTS")
                "STONE_COLOR", "STONE_COLORS" -> listOf("STONE_COLOR", "STONE_COLORS")
                "SLAB_WIDTH", "SLAB_WIDTHS" -> listOf("SLAB_WIDTH", "SLAB_WIDTHS")
                "RAW_BLOCK", "RAW_BLOCKS" -> listOf("RAW_BLOCK", "RAW_BLOCKS")
                "RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS" -> listOf("RAW_BLOCK_FINANCIAL", "RAW_BLOCK_FINANCIALS")
                "FINISHED_SLAB", "FINISHED_SLABS" -> listOf("FINISHED_SLAB", "FINISHED_SLABS")
                "FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS" -> listOf("FINISHED_SLAB_FINANCIAL", "FINISHED_SLAB_FINANCIALS")
                "CUTTING_RECORD", "CUTTING_RECORDS" -> listOf("CUTTING_RECORD", "CUTTING_RECORDS")
                "CUTTING_RECORD_FINANCIAL", "CUTTING_RECORD_FINANCIALS" -> listOf("CUTTING_RECORD_FINANCIAL", "CUTTING_RECORD_FINANCIALS")
                "JOURNAL_ENTRY", "JOURNAL_ENTRIES" -> listOf("JOURNAL_ENTRY", "JOURNAL_ENTRIES")
                "JOURNAL_LINE", "JOURNAL_LINES" -> listOf("JOURNAL_LINE", "JOURNAL_LINES")
                "AUDIT_LOG", "AUDIT_LOGS" -> listOf("AUDIT_LOG", "AUDIT_LOGS")
                else -> listOf(entityType)
            }
        }
    }

    private val db = SalzaDatabase.getInstance(appContext)

    override suspend fun doWork(): Result {
        return try {
            val result = processPendingQueue(
                context = applicationContext,
                db = db,
                allowEmulatorWrite = false
            )
            when {
                result.deferredByAuthOrGuard -> Result.success()
                result.failedRetryable > 0 || result.remainingRetryable > 0 -> Result.retry()
                else -> Result.success()
            }
        } catch (e: Exception) {
            Log.e(TAG, "Sync worker execution failed", e)
            Result.retry()
        }
    }
}
