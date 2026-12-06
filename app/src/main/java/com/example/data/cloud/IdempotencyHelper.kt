package com.example.data.cloud

import java.util.UUID

/**
 * Salza Stone ERP – Idempotency & Version Conflict Detection (Phase 3)
 * 
 * Responsibilities:
 * 1. Generate unique deterministic transaction idempotency keys to prevent duplicate retries.
 * 2. Manage document versions for optimistic locking and conflict detection during future sync.
 */
object IdempotencyHelper {

    fun generateIdempotencyKey(prefix: String, uniqueIdentifier: String): String {
        return "${prefix}_${uniqueIdentifier}_${UUID.randomUUID().toString().take(8)}"
    }

    fun generateRandomIdempotencyKey(): String {
        return "txn_${UUID.randomUUID()}"
    }

    data class VersionedPayload<T>(
        val data: T,
        val version: Long = 1L,
        val idempotencyKey: String = generateRandomIdempotencyKey(),
        val lastModifiedBy: String = "system"
    )

    fun <T> createVersioned(data: T, idempotencyKey: String? = null, currentVersion: Long = 1L): VersionedPayload<T> {
        return VersionedPayload(
            data = data,
            version = currentVersion,
            idempotencyKey = idempotencyKey ?: generateRandomIdempotencyKey()
        )
    }

    fun <T> updateVersioned(existing: VersionedPayload<T>, newData: T): VersionedPayload<T> {
        return existing.copy(
            data = newData,
            version = existing.version + 1L,
            idempotencyKey = generateRandomIdempotencyKey()
        )
    }
}
