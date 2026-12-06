package com.example.data.database

import android.content.Context
import androidx.room.Database
import androidx.room.Room
import androidx.room.RoomDatabase
import com.example.data.dao.AccountDao
import com.example.data.dao.AuditDao
import com.example.data.dao.InventoryDao
import com.example.data.dao.JournalDao
import com.example.data.dao.SlabWidthDao
import com.example.data.dao.StoneColorDao
import com.example.data.dao.SyncQueueDao
import com.example.data.dao.TransactionDao
import com.example.data.model.AccountEntity
import com.example.data.model.AuditLogEntity
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity

import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        AccountEntity::class,
        TransactionEntity::class,
        JournalEntryEntity::class,
        JournalLineEntity::class,
        RawBlockEntity::class,
        FinishedSlabEntity::class,
        CuttingRecordEntity::class,
        StoneColorEntity::class,
        AuditLogEntity::class,
        SlabWidthEntity::class,
        SyncQueueEntity::class
    ],
    version = 6,
    exportSchema = false
)
abstract class SalzaDatabase : RoomDatabase() {
    abstract fun accountDao(): AccountDao
    abstract fun transactionDao(): TransactionDao
    abstract fun journalDao(): JournalDao
    abstract fun inventoryDao(): InventoryDao
    abstract fun stoneColorDao(): StoneColorDao
    abstract fun auditDao(): AuditDao
    abstract fun slabWidthDao(): SlabWidthDao
    abstract fun syncQueueDao(): SyncQueueDao

    companion object {
        val MIGRATION_4_5 = object : Migration(4, 5) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("ALTER TABLE raw_blocks ADD COLUMN purchaseStatus TEXT NOT NULL DEFAULT 'FINALIZED'")
                database.execSQL("ALTER TABLE raw_blocks ADD COLUMN provisionalRate REAL NOT NULL DEFAULT 0.0")
                database.execSQL("ALTER TABLE raw_blocks ADD COLUMN auditHistoryJson TEXT NOT NULL DEFAULT '[]'")
                database.execSQL("ALTER TABLE transactions ADD COLUMN purchaseStatus TEXT NOT NULL DEFAULT 'FINALIZED'")
            }
        }

        val MIGRATION_5_6 = object : Migration(5, 6) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL("""
                    CREATE TABLE IF NOT EXISTS sync_queue (
                        id INTEGER PRIMARY KEY AUTOINCREMENT NOT NULL,
                        entityType TEXT NOT NULL,
                        entityId TEXT NOT NULL,
                        payloadJson TEXT NOT NULL,
                        operation TEXT NOT NULL,
                        status TEXT NOT NULL DEFAULT 'PENDING',
                        retryCount INTEGER NOT NULL DEFAULT 0,
                        createdAt INTEGER NOT NULL
                    )
                """)
            }
        }

        @Volatile
        private var INSTANCE: SalzaDatabase? = null

        fun getInstance(context: Context): SalzaDatabase {
            return INSTANCE ?: synchronized(this) {
                val instance = Room.databaseBuilder(
                    context.applicationContext,
                    SalzaDatabase::class.java,
                    "salza_stone.db"
                )
                .addMigrations(MIGRATION_4_5, MIGRATION_5_6)
                .build()
                INSTANCE = instance
                instance
            }
        }
    }
}
