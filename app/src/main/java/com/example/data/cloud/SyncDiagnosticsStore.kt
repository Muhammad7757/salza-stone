package com.example.data.cloud

import android.content.Context
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import org.json.JSONArray
import org.json.JSONObject

/**
 * Lightweight, SharedPreferences-backed diagnostic store for sync_queue items.
 * Preserves Room v6 schema untouched on existing user devices while exposing
 * exact field-level conflict & failure reasons in the UI.
 */
class SyncDiagnosticsStore private constructor(context: Context) {

    data class SyncDiagnosticRecord(
        val queueId: Long,
        val entityType: String,
        val entityId: String,
        val operation: String,
        val status: String,
        val reason: String,
        val localSummary: String = "",
        val remoteSummary: String = "",
        val canRetryAsUpdate: Boolean = false,
        val updatedAtMs: Long = System.currentTimeMillis()
    )

    private val prefs = context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val lock = Any()
    private val _recordsFlow = MutableStateFlow(loadAllInternal())

    fun observeAll(): StateFlow<Map<Long, SyncDiagnosticRecord>> = _recordsFlow.asStateFlow()

    fun getAll(): Map<Long, SyncDiagnosticRecord> = _recordsFlow.value

    fun record(entry: SyncDiagnosticRecord) {
        synchronized(lock) {
            val next = loadAllInternal().toMutableMap()
            next[entry.queueId] = entry
            // Cap stored diagnostics to newest 500 entries to stay tiny
            val trimmed = if (next.size > 500) {
                next.entries
                    .sortedByDescending { it.value.updatedAtMs }
                    .take(500)
                    .associate { it.key to it.value }
            } else {
                next
            }
            saveAllInternal(trimmed)
            _recordsFlow.value = trimmed
        }
    }

    fun remove(queueId: Long) {
        removeByIds(listOf(queueId))
    }

    fun removeByIds(queueIds: Collection<Long>) {
        if (queueIds.isEmpty()) return
        synchronized(lock) {
            val current = loadAllInternal()
            val idSet = queueIds.toSet()
            if (current.keys.none { it in idSet }) return
            val next = current.filterKeys { it !in idSet }
            saveAllInternal(next)
            _recordsFlow.value = next
        }
    }

    fun pruneMissingIds(activeQueueIds: Set<Long>) {
        synchronized(lock) {
            val current = loadAllInternal()
            if (current.keys.all { it in activeQueueIds }) return
            val next = current.filterKeys { it in activeQueueIds }
            saveAllInternal(next)
            _recordsFlow.value = next
        }
    }

    fun clearAll() {
        synchronized(lock) {
            prefs.edit().remove(KEY_RECORDS_JSON).apply()
            _recordsFlow.value = emptyMap()
        }
    }

    private fun loadAllInternal(): Map<Long, SyncDiagnosticRecord> {
        val raw = prefs.getString(KEY_RECORDS_JSON, null) ?: return emptyMap()
        return runCatching {
            val arr = JSONArray(raw)
            val result = linkedMapOf<Long, SyncDiagnosticRecord>()
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val queueId = obj.optLong("queueId", -1L)
                if (queueId <= 0L) continue
                result[queueId] = SyncDiagnosticRecord(
                    queueId = queueId,
                    entityType = obj.optString("entityType", ""),
                    entityId = obj.optString("entityId", ""),
                    operation = obj.optString("operation", ""),
                    status = obj.optString("status", ""),
                    reason = obj.optString("reason", ""),
                    localSummary = obj.optString("localSummary", ""),
                    remoteSummary = obj.optString("remoteSummary", ""),
                    canRetryAsUpdate = obj.optBoolean("canRetryAsUpdate", false),
                    updatedAtMs = obj.optLong("updatedAtMs", 0L)
                )
            }
            result
        }.getOrDefault(emptyMap())
    }

    private fun saveAllInternal(records: Map<Long, SyncDiagnosticRecord>) {
        val arr = JSONArray()
        records.values.forEach { rec ->
            arr.put(
                JSONObject().apply {
                    put("queueId", rec.queueId)
                    put("entityType", rec.entityType)
                    put("entityId", rec.entityId)
                    put("operation", rec.operation)
                    put("status", rec.status)
                    put("reason", rec.reason)
                    put("localSummary", rec.localSummary)
                    put("remoteSummary", rec.remoteSummary)
                    put("canRetryAsUpdate", rec.canRetryAsUpdate)
                    put("updatedAtMs", rec.updatedAtMs)
                }
            )
        }
        prefs.edit().putString(KEY_RECORDS_JSON, arr.toString()).apply()
    }

    companion object {
        private const val PREFS_NAME = "salza_sync_diagnostics"
        private const val KEY_RECORDS_JSON = "records_v1"

        @Volatile
        private var instance: SyncDiagnosticsStore? = null

        fun getInstance(context: Context): SyncDiagnosticsStore {
            return instance ?: synchronized(this) {
                instance ?: SyncDiagnosticsStore(context.applicationContext).also { instance = it }
            }
        }
    }
}
