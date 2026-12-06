package com.example.data.model

import androidx.room.Entity
import androidx.room.PrimaryKey

@Entity(tableName = "sync_queue")
data class SyncQueueEntity(
    @PrimaryKey(autoGenerate = true) val id: Long = 0L,
    val entityType: String, // "TRANSACTION", "RAW_BLOCK", "FINISHED_SLAB", "CUTTING_RECORD"
    val entityId: String,
    val payloadJson: String,
    val operation: String, // "INSERT", "UPDATE", "DELETE"
    val status: String = "PENDING", // "PENDING", "SYNCED", "FAILED"
    val retryCount: Int = 0,
    val createdAt: Long = System.currentTimeMillis()
)
