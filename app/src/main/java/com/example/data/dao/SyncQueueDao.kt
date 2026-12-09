package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import com.example.data.model.SyncQueueEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface SyncQueueDao {
    @Query("SELECT * FROM sync_queue WHERE status = 'PENDING' ORDER BY createdAt ASC")
    suspend fun getPendingItems(): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE status IN ('PENDING', 'FAILED') AND retryCount < :maxRetries ORDER BY createdAt ASC, id ASC")
    suspend fun getRetryableItems(maxRetries: Int = 5): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('PENDING', 'FAILED') AND retryCount < :maxRetries")
    suspend fun getRetryableCount(maxRetries: Int = 5): Int

    @Query("SELECT * FROM sync_queue WHERE status = 'CONFLICT' ORDER BY createdAt ASC, id ASC")
    suspend fun getConflictItems(): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue WHERE status IN ('CONFLICT', 'FAILED_PERMANENT') OR (status = 'FAILED' AND retryCount >= :maxRetries) ORDER BY createdAt DESC, id DESC")
    suspend fun getAttentionRequiredItems(maxRetries: Int = 5): List<SyncQueueEntity>

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status = 'FAILED_PERMANENT' OR (status = 'FAILED' AND retryCount >= :maxRetries)")
    suspend fun getExhaustedFailedCount(maxRetries: Int = 5): Int

    @Query("SELECT COUNT(*) FROM sync_queue WHERE status IN ('PENDING', 'FAILED', 'CONFLICT', 'FAILED_PERMANENT')")
    suspend fun getUnsyncedCountAll(): Int

    @Query("SELECT * FROM sync_queue WHERE entityType IN (:entityTypes) AND entityId = :entityId AND status IN ('PENDING', 'FAILED', 'CONFLICT') ORDER BY createdAt ASC, id ASC")
    suspend fun getUnsyncedItemsForEntity(entityTypes: List<String>, entityId: String): List<SyncQueueEntity>

    @Query("SELECT * FROM sync_queue ORDER BY createdAt DESC")
    fun observeSyncQueue(): Flow<List<SyncQueueEntity>>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertQueueItem(item: SyncQueueEntity): Long

    @Query("UPDATE sync_queue SET status = :status, retryCount = retryCount + 1 WHERE id = :id")
    suspend fun updateStatus(id: Long, status: String)

    @Query("UPDATE sync_queue SET status = :status WHERE id = :id")
    suspend fun markStatusWithoutRetryIncrement(id: Long, status: String)

    @Query("UPDATE sync_queue SET status = 'PENDING', retryCount = 0 WHERE status = 'FAILED' AND retryCount >= :maxRetries")
    suspend fun resetExhaustedFailedToPending(maxRetries: Int = 5): Int

    @Query("UPDATE sync_queue SET status = 'PENDING', retryCount = 0, operation = 'UPDATE' WHERE status = 'CONFLICT' AND operation = 'INSERT'")
    suspend fun resetInsertConflictsToPendingUpdate(): Int

    @Query("UPDATE sync_queue SET status = 'PENDING', retryCount = 0 WHERE status IN ('CONFLICT', 'FAILED', 'FAILED_PERMANENT')")
    suspend fun resetAllAttentionItemsToPending(): Int

    @Query("UPDATE sync_queue SET status = 'PENDING', retryCount = 0, operation = :newOperation WHERE id = :id")
    suspend fun resetItemToPending(id: Long, newOperation: String): Int

    @Query("UPDATE sync_queue SET status = 'SYNCED' WHERE id = :id")
    suspend fun markSynced(id: Long)

    @Query("UPDATE sync_queue SET status = 'SYNCED' WHERE id IN (:ids)")
    suspend fun markManySynced(ids: List<Long>)

    @Query("DELETE FROM sync_queue WHERE id = :id")
    suspend fun deleteItem(id: Long)

    @Query("DELETE FROM sync_queue WHERE id IN (:ids)")
    suspend fun deleteItems(ids: List<Long>)

    @Query("DELETE FROM sync_queue WHERE entityType IN (:entityTypes) AND entityId = :entityId AND status IN ('PENDING', 'FAILED', 'CONFLICT', 'FAILED_PERMANENT')")
    suspend fun deleteUnsyncedItemsForEntity(entityTypes: List<String>, entityId: String): Int

    @Query("DELETE FROM sync_queue WHERE status = 'SYNCED'")
    suspend fun clearSyncedItems()
}
