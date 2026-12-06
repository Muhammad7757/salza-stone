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
        const val LIVE_PRODUCTION_WRITES_ENABLED = false
        const val MAX_RETRY_COUNT = 5
        const val CONTROLLED_BATCH_SIZE = 20
        private const val MAX_RECHECK_PASSES = 5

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

        internal fun resolveCanonicalDocId(collectionName: String?, item: SyncQueueEntity): String {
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

            val remoteReversed = remoteSnapshot?.getBoolean("isReversed") ?: false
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

        private fun sameDouble(a: Double?, b: Double?): Boolean {
            if (a == null && b == null) return true
            return abs((a ?: 0.0) - (b ?: 0.0)) < 0.001
        }

        private fun sameText(a: String?, b: String?): Boolean = (a.orEmpty()) == (b.orEmpty())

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
        ): OutboundSyncResult {
            val membership = authManager.verifyCurrentUserMembership()
            if (!authManager.isVerifiedAdmin(membership)) {
                Log.w(TAG, "Outbound sync blocked (ADMIN + named DB required): ${membership.reason}")
                return OutboundSyncResult(deferredByAuthOrGuard = true)
            }

            if (!LIVE_PRODUCTION_WRITES_ENABLED && !allowEmulatorWrite) {
                Log.w(TAG, "WRITE_GUARD: Outbound worker skipped because production writes are disabled.")
                return OutboundSyncResult(deferredByAuthOrGuard = true)
            }

            val firestore = firestoreOverride ?: run {
                val dbId = context.getString(com.example.R.string.firestore_database_id).trim()
                if (dbId.isEmpty() || dbId == "(default)" || dbId != CloudAuthManager.DEFAULT_FIRESTORE_DATABASE_ID) {
                    Log.w(TAG, "Refusing invalid/default Firestore database '$dbId'; named database is required.")
                    return OutboundSyncResult(deferredByAuthOrGuard = true)
                }
                FirebaseFirestore.getInstance(dbId)
            }

            val syncQueueDao = db.syncQueueDao()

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

            for (pass in 0 until MAX_RECHECK_PASSES) {
                val retryableItems = syncQueueDao.getRetryableItems(MAX_RETRY_COUNT)
                if (retryableItems.isEmpty()) break

                val groups = coalesceQueueItems(retryableItems)
                val batches = groups.chunked(CONTROLLED_BATCH_SIZE)
                Log.d(
                    TAG,
                    "Pass ${pass + 1}: Processing ${groups.size} coalesced sync groups in ${batches.size} controlled batch(es) (size=$CONTROLLED_BATCH_SIZE) from ${retryableItems.size} Room queue entries..."
                )

                var passFailedRetryable = 0

                for ((batchIdx, batchGroups) in batches.withIndex()) {
                    var batchHadFailure = false
                    for (group in batchGroups) {
                        val item = group.primaryItem
                        attempted++
                        val collectionName = group.collectionName
                        if (collectionName == null) {
                            Log.w(TAG, "Unsupported sync entityType=${item.entityType} for ${item.entityId}; marking FAILED_PERMANENT")
                            syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                            failedPermanent++
                            continue
                        }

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
                                else -> ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
                            }

                            when (execution.outcome) {
                                ItemSyncOutcome.SYNCED -> {
                                    val confirmed = if (execution.verifyAfterCommit && execution.docRef != null) {
                                        verifyRemoteDocumentWritten(execution.docRef, execution.expectedVersion)
                                    } else {
                                        true
                                    }
                                    if (!confirmed) {
                                        Log.e(
                                            TAG,
                                            "Remote read-back confirmation failed for ${item.entityType}:${item.entityId}; halting batch ${batchIdx + 1} without marking SYNCED."
                                        )
                                        syncQueueDao.updateStatus(item.id, "FAILED")
                                        failedRetryable++
                                        passFailedRetryable++
                                        batchHadFailure = true
                                        haltedOnFailure = true
                                        break
                                    }
                                    if (execution.verifyAfterCommit && execution.docRef != null) {
                                        verifiedReadBacks++
                                    }
                                    syncQueueDao.markSynced(item.id)
                                    if (group.supersededIds.isNotEmpty()) {
                                        group.supersededIds.chunked(200).forEach { chunk ->
                                            syncQueueDao.markManySynced(chunk)
                                        }
                                        coalescedDuplicates += group.supersededIds.size
                                    }
                                    synced++
                                }
                                ItemSyncOutcome.SKIPPED_DUPLICATE -> {
                                    syncQueueDao.markSynced(item.id)
                                    if (group.supersededIds.isNotEmpty()) {
                                        group.supersededIds.chunked(200).forEach { chunk ->
                                            syncQueueDao.markManySynced(chunk)
                                        }
                                        coalescedDuplicates += group.supersededIds.size
                                    }
                                    skippedDuplicate++
                                }
                                ItemSyncOutcome.CONFLICT -> {
                                    Log.w(TAG, "Conflict detected for ${item.entityType}:${item.entityId}; preserving remote Firestore & flagging CONFLICT")
                                    syncQueueDao.markStatusWithoutRetryIncrement(item.id, "CONFLICT")
                                    conflicts++
                                }
                                ItemSyncOutcome.INVALID_PERMANENT -> {
                                    syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                                    failedPermanent++
                                }
                            }
                        } catch (e: Exception) {
                            val ffe = e as? com.google.firebase.firestore.FirebaseFirestoreException
                            if (ffe?.code == com.google.firebase.firestore.FirebaseFirestoreException.Code.PERMISSION_DENIED) {
                                Log.w(TAG, "Firestore PERMISSION_DENIED on ${item.entityType}:${item.entityId}; marking CONFLICT to protect data", e)
                                syncQueueDao.markStatusWithoutRetryIncrement(item.id, "CONFLICT")
                                conflicts++
                            } else if (!isRetryableFirestoreException(e)) {
                                Log.e(TAG, "Non-retryable sync failure on ${item.entityType}:${item.entityId}", e)
                                syncQueueDao.markStatusWithoutRetryIncrement(item.id, "FAILED_PERMANENT")
                                failedPermanent++
                            } else {
                                Log.e(TAG, "Transient sync failure on ${item.entityType}:${item.entityId} (retryCount=${item.retryCount}); halting batch ${batchIdx + 1}", e)
                                syncQueueDao.updateStatus(item.id, "FAILED")
                                failedRetryable++
                                passFailedRetryable++
                                batchHadFailure = true
                                haltedOnFailure = true
                                break
                            }
                        }
                    }

                    syncQueueDao.clearSyncedItems()
                    if (batchHadFailure) {
                        break
                    } else {
                        batchesCompleted++
                    }
                }

                if (passFailedRetryable > 0 || haltedOnFailure) break
                if (syncQueueDao.getRetryableCount(MAX_RETRY_COUNT) == 0) break
            }

            val remaining = syncQueueDao.getRetryableCount(MAX_RETRY_COUNT)
            return OutboundSyncResult(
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
            val verifyAfterCommit: Boolean = false
        )

        private suspend fun verifyRemoteDocumentWritten(
            docRef: DocumentReference,
            expectedVersion: Long?
        ): Boolean {
            return try {
                val snap = try {
                    docRef.get(Source.SERVER).await()
                } catch (serverErr: Exception) {
                    if (isRetryableFirestoreException(serverErr)) {
                        docRef.get().await()
                    } else {
                        throw serverErr
                    }
                }
                if (!snap.exists()) return false
                if (expectedVersion != null) {
                    val remoteVersion = snap.getLong("version") ?: 1L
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
                val immutableMismatch =
                    (snap.getString("code") ?: acc.code) != acc.code ||
                        (snap.getString("category") ?: acc.category) != acc.category ||
                        (snap.getString("subCategory") ?: acc.subCategory) != acc.subCategory ||
                        (snap.getBoolean("isSystem") ?: acc.isSystem) != acc.isSystem ||
                        !sameDouble(snap.getDouble("openingBalance") ?: acc.openingBalance, acc.openingBalance)

                val remoteName = snap.getString("name")
                val remoteActive = snap.getBoolean("isActive")
                val remotePartyType = snap.getString("partyType")
                val mutableMatches = remoteName == acc.name &&
                    remoteActive == acc.isActive &&
                    sameText(remotePartyType, acc.partyType)

                if (!immutableMismatch && mutableMatches) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                if (immutableMismatch) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }
                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                if (snap.getString("description") == color.description &&
                    snap.getBoolean("isActive") == color.isActive &&
                    snap.getString("hexCode") == color.hexCode
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                if (snap.getBoolean("isActive") == roomWidth.isActive &&
                    snap.getBoolean("isCustom") == roomWidth.isCustom
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }
                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                val remoteCuttingStatus = snap.getString("cuttingStatus") ?: "RAW"
                val remotePurchaseStatus = snap.getString("purchaseStatus") ?: "FINALIZED"
                val remoteWeightTons = snap.getDouble("weightTons") ?: 0.0
                val safePurchaseStatus = if (remotePurchaseStatus == "FINALIZED" &&
                    resolved.purchaseStatus !in setOf("FINALIZED", "REVISED", "REVERSED")
                ) {
                    remotePurchaseStatus
                } else {
                    resolved.purchaseStatus
                }

                val isEquivalent = remoteCuttingStatus == resolved.cuttingStatus &&
                    sameText(snap.getString("cuttingCompany"), resolved.cuttingCompany) &&
                    sameText(snap.getString("notes"), resolved.notes) &&
                    sameDouble(snap.getDouble("producedSqft") ?: 0.0, resolved.producedSqft) &&
                    sameText(snap.getString("vehicleNumber"), resolved.vehicleNumber) &&
                    sameDouble(remoteWeightTons, resolved.weightTons) &&
                    sameText(snap.getString("auditHistoryJson"), resolved.auditHistoryJson) &&
                    remotePurchaseStatus == safePurchaseStatus

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                // Conflict guards matching firestore.rules progression & weight invariants
                if (remoteCuttingStatus == "REVERSED" && resolved.cuttingStatus != "REVERSED") {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }
                if ((remoteCuttingStatus == "SLICED" || remoteCuttingStatus == "SOLD_RAW") &&
                    resolved.cuttingStatus !in setOf(remoteCuttingStatus, "REVERSED")
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }
                if (!sameDouble(remoteWeightTons, resolved.weightTons) &&
                    remoteCuttingStatus !in setOf("RAW", "PROCESSING", "IN_CUTTING")
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }
                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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
                        "weightTons" to resolved.weightTons,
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

            val block = findRoomRawBlock(db, item.entityId) ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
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

                val isEquivalent = sameText(snap.getString("supplierName"), block.supplierName) &&
                    sameDouble(snap.getDouble("ratePerTon") ?: 0.0, block.ratePerTon) &&
                    sameDouble(snap.getDouble("purchaseCost") ?: 0.0, block.purchaseCost) &&
                    sameDouble(snap.getDouble("freightCost") ?: 0.0, block.freightCost) &&
                    sameDouble(snap.getDouble("totalLandedCost") ?: 0.0, block.totalLandedCost) &&
                    sameDouble(snap.getDouble("cuttingCost") ?: 0.0, block.cuttingCost) &&
                    sameDouble(snap.getDouble("additionalCuttingCharges") ?: 0.0, block.additionalCuttingCharges) &&
                    sameDouble(snap.getDouble("totalProductionCost") ?: 0.0, block.totalProductionCost) &&
                    sameDouble(snap.getDouble("costPerSqft") ?: 0.0, block.costPerSqft) &&
                    sameDouble(snap.getDouble("saleAmount"), block.saleAmount) &&
                    sameText(snap.getString("buyerName"), block.buyerName) &&
                    sameDouble(snap.getDouble("provisionalRate") ?: 0.0, block.provisionalRate)

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                val remoteTotal = snap.getDouble("totalSqft") ?: slab.totalSqft
                if (abs(remoteTotal - slab.totalSqft) > 0.01) {
                    Log.w(TAG, "Slab ${slab.slabId} totalSqft conflict ($remoteTotal -> ${slab.totalSqft}); skipping immutable field update.")
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }

                val remoteSold = snap.getDouble("soldSqft") ?: 0.0
                val remoteAvail = snap.getDouble("availableSqft") ?: 0.0
                val remotePieces = snap.getLong("quantityPieces")?.toInt() ?: slab.quantityPieces
                val remoteStatus = snap.getString("status") ?: "IN_STOCK"
                val remoteNotes = snap.getString("notes") ?: ""
                if (sameDouble(remoteSold, slab.soldSqft) &&
                    sameDouble(remoteAvail, slab.availableSqft) &&
                    remotePieces == slab.quantityPieces &&
                    remoteStatus == slab.status &&
                    sameText(remoteNotes, slab.notes)
                ) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                if (remoteStatus == "REVERSED" && slab.status != "REVERSED") {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }
                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }

                val nextVersion = remoteVersion + 1L
                tx.update(
                    docRef,
                    mapOf(
                        "quantityPieces" to slab.quantityPieces,
                        "soldSqft" to slab.soldSqft,
                        "availableSqft" to slab.availableSqft,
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
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)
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

                val isEquivalent = sameDouble(snap.getDouble("costPerSqft") ?: 0.0, slab.costPerSqft) &&
                    sameDouble(snap.getDouble("sellingRatePerSqft") ?: 0.0, slab.sellingRatePerSqft) &&
                    sameDouble(snap.getDouble("totalValuation") ?: 0.0, valuation)

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                val isEquivalent = sameDouble(snap.getDouble("producedSqft") ?: 0.0, cr.producedSqft.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("wasteTons") ?: 0.0, cr.wasteTons.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("wastageSqft") ?: 0.0, cr.wastageSqft.coerceAtLeast(0.0)) &&
                    sameText(snap.getString("completionDateString"), cr.completionDateString) &&
                    sameText(snap.getString("status"), cr.status) &&
                    sameText(snap.getString("notes"), cr.notes) &&
                    sameDouble(snap.getDouble("dispatchWeightTons") ?: 0.0, cr.dispatchWeightTons.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("cutterCharges") ?: 0.0, cr.cutterCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("cuttingRatePerTon") ?: 0.0, cr.cuttingRatePerTon.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("bladeCharges") ?: 0.0, cr.bladeCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("laborCharges") ?: 0.0, cr.laborCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("loadingUnloadingCharges") ?: 0.0, cr.loadingUnloadingCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("transportCharges") ?: 0.0, cr.transportCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("totalCuttingCost") ?: 0.0, cr.totalCuttingCost.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("paidAmount") ?: 0.0, cr.paidAmount.coerceAtLeast(0.0))

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }

                val remoteDispatchWeight = snap.getDouble("dispatchWeightTons") ?: 0.0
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
                ?: return ItemSyncExecution(ItemSyncOutcome.INVALID_PERMANENT)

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

                val isEquivalent = sameDouble(snap.getDouble("cutterCharges") ?: 0.0, cr.cutterCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("cuttingRatePerTon") ?: 0.0, cr.cuttingRatePerTon.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("bladeCharges") ?: 0.0, cr.bladeCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("laborCharges") ?: 0.0, cr.laborCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("loadingUnloadingCharges") ?: 0.0, cr.loadingUnloadingCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("transportCharges") ?: 0.0, cr.transportCharges.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("totalCuttingCost") ?: 0.0, cr.totalCuttingCost.coerceAtLeast(0.0)) &&
                    sameDouble(snap.getDouble("paidAmount") ?: 0.0, cr.paidAmount.coerceAtLeast(0.0))

                if (isEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (snap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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

                val remoteIdempotency = remoteSnap.getString("idempotencyKey")
                if (queuedIdempotency != null && queuedIdempotency == remoteIdempotency) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                // Check immutable core financial terms against firestore.rules
                if (roomTxn != null) {
                    val remoteAmount = remoteSnap.getDouble("amount") ?: roomTxn.amount
                    val remoteType = remoteSnap.getString("type") ?: roomTxn.type
                    val remoteDate = remoteSnap.getLong("date") ?: roomTxn.date
                    val partyMismatch = remoteSnap.contains("partyName") &&
                        !sameText(remoteSnap.getString("partyName"), roomTxn.partyName)
                    val cashMismatch = remoteSnap.contains("cashAccountId") &&
                        !sameText(remoteSnap.getString("cashAccountId"), roomTxn.cashAccountId)

                    if (!sameDouble(remoteAmount, roomTxn.amount) ||
                        remoteType != roomTxn.type ||
                        remoteDate != roomTxn.date ||
                        partyMismatch ||
                        cashMismatch
                    ) {
                        Log.w(TAG, "Immutable financial field mismatch for txn $docId; flagging CONFLICT instead of overwriting.")
                        return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                    }
                }

                val remotePaid = remoteSnap.getDouble("paidAmount")
                val remoteReversed = remoteSnap.getBoolean("isReversed") ?: false
                val remoteStatus = remoteSnap.getString("paymentStatus")
                val remoteNotes = remoteSnap.getString("notes")
                val remoteReversalOf = remoteSnap.getString("reversalOfTxnId")

                val localPaid = roomTxn?.paidAmount ?: optNullableDouble(json, "paidAmount")
                val localReversed = roomTxn?.isReversed ?: (json?.optBoolean("isReversed", false) ?: false)
                val localStatus = roomTxn?.paymentStatus ?: optNullableString(json, "paymentStatus")
                val localNotes = roomTxn?.notes ?: optNullableString(json, "notes")
                val localReversalOf = roomTxn?.reversalOfTxnId ?: optNullableString(json, "reversalOfTxnId")

                if (remoteReversed && !localReversed) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }

                val isMutableEquivalent = sameDouble(remotePaid, localPaid) &&
                    remoteReversed == localReversed &&
                    sameText(remoteStatus, localStatus) &&
                    sameText(remoteNotes, localNotes) &&
                    sameText(remoteReversalOf, localReversalOf)

                if (isMutableEquivalent) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                }

                val remoteVersion = (remoteSnap.getLong("version") ?: 1L).coerceAtLeast(1L)
                if (item.operation.equals("INSERT", ignoreCase = true) && remoteVersion > 1L) {
                    return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)
                }

                val updatePayload = buildWhitelistedTransactionUpdatePayload(
                    entityId = docId,
                    remoteSnapshot = remoteSnap,
                    remoteVersion = remoteVersion,
                    roomTxn = roomTxn,
                    payloadJson = item.payloadJson
                ) ?: return@runTransaction ItemSyncExecution(ItemSyncOutcome.CONFLICT)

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
                    return@runTransaction if (snap.getString("transactionId") == je.transactionId) {
                        ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    } else {
                        ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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
                    val matches = snap.getString("journalEntryId") == journalEntryId &&
                        snap.getString("accountId") == accountId &&
                        sameDouble(snap.getDouble("debit") ?: 0.0, debit) &&
                        sameDouble(snap.getDouble("credit") ?: 0.0, credit)
                    return@runTransaction if (matches) {
                        ItemSyncExecution(ItemSyncOutcome.SKIPPED_DUPLICATE)
                    } else {
                        ItemSyncExecution(ItemSyncOutcome.CONFLICT)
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
