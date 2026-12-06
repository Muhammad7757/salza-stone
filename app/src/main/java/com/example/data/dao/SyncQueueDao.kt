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

    @Query("UPDATE sync_queue SET status = 'SYNCED' WHERE id = :id")
    suspend fun markSynced(id: Long)

    @Query("UPDATE sync_queue SET status = 'SYNCED' WHERE id IN (:ids)")
    suspend fun markManySynced(ids: List<Long>)

    @Query("DELETE FROM sync_queue WHERE id = :id")
    suspend fun deleteItem(id: Long)

    @Query("DELETE FROM sync_queue WHERE status = 'SYNCED'")
    suspend fun clearSyncedItems()
}
