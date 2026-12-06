package com.example.data.dao

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import com.example.data.model.AccountEntity
import com.example.data.model.AuditLogEntity
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import kotlinx.coroutines.flow.Flow

@Dao
interface AccountDao {
    @Query("SELECT * FROM accounts ORDER BY code ASC, name ASC")
    fun getAllAccounts(): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE category = :category ORDER BY name ASC")
    fun getAccountsByCategory(category: String): Flow<List<AccountEntity>>

    @Query("SELECT * FROM accounts WHERE id = :id LIMIT 1")
    suspend fun getAccountById(id: String): AccountEntity?

    @Query("SELECT * FROM accounts WHERE LOWER(name) = LOWER(:name) LIMIT 1")
    suspend fun getAccountByName(name: String): AccountEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccount(account: AccountEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertAccounts(accounts: List<AccountEntity>)

    @Update
    suspend fun updateAccount(account: AccountEntity)

    @Query("SELECT * FROM accounts ORDER BY code ASC, name ASC")
    suspend fun getAllAccountsSync(): List<AccountEntity>

    @Query("DELETE FROM accounts")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM accounts")
    suspend fun countAccounts(): Int
}

@Dao
interface TransactionDao {
    @Query("SELECT * FROM transactions ORDER BY date DESC, createdAt DESC")
    fun getAllTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE isReversed = 0 AND (reversalOfTxnId IS NULL OR reversalOfTxnId = '') AND id NOT LIKE 'REV-%' ORDER BY date DESC, createdAt DESC")
    fun getActiveTransactions(): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE id = :id LIMIT 1")
    suspend fun getTransactionById(id: String): TransactionEntity?

    @Query("SELECT * FROM transactions WHERE isReversed = 0 AND (reversalOfTxnId IS NULL OR reversalOfTxnId = '') AND id NOT LIKE 'REV-%' ORDER BY date DESC, createdAt DESC LIMIT :limit")
    fun getRecentTransactions(limit: Int): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE parentInvoiceId = :invoiceId AND isReversed = 0 AND (reversalOfTxnId IS NULL OR reversalOfTxnId = '') AND id NOT LIKE 'REV-%' ORDER BY date ASC")
    fun getPaymentsForInvoice(invoiceId: String): Flow<List<TransactionEntity>>

    @Query("SELECT * FROM transactions WHERE parentInvoiceId = :invoiceId AND isReversed = 0 AND (reversalOfTxnId IS NULL OR reversalOfTxnId = '') AND id NOT LIKE 'REV-%' ORDER BY date ASC")
    suspend fun getPaymentsForInvoiceSync(invoiceId: String): List<TransactionEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransaction(transaction: TransactionEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertTransactions(transactions: List<TransactionEntity>)

    @Update
    suspend fun updateTransaction(transaction: TransactionEntity)

    @Query("DELETE FROM transactions WHERE id = :id")
    suspend fun deleteTransaction(id: String)

    @Query("SELECT * FROM transactions ORDER BY date DESC, createdAt DESC")
    suspend fun getAllTransactionsSync(): List<TransactionEntity>

    @Query("DELETE FROM transactions")
    suspend fun clearAll()

    @Query("SELECT COUNT(*) FROM transactions")
    suspend fun countTransactions(): Int
}

@Dao
interface JournalDao {
    @Query("SELECT * FROM journal_entries ORDER BY date DESC")
    fun getAllJournalEntries(): Flow<List<JournalEntryEntity>>

    @Query("SELECT * FROM journal_entries ORDER BY date DESC")
    suspend fun getAllJournalEntriesSync(): List<JournalEntryEntity>

    @Query("SELECT * FROM journal_lines WHERE accountId = :accountId")
    fun getLinesForAccount(accountId: String): Flow<List<JournalLineEntity>>

    @Query("SELECT * FROM journal_lines")
    fun getAllLines(): Flow<List<JournalLineEntity>>

    @Query("SELECT * FROM journal_lines")
    suspend fun getAllJournalLinesSync(): List<JournalLineEntity>

    @Query("SELECT * FROM journal_lines WHERE journalEntryId = :entryId")
    suspend fun getLinesByEntryId(entryId: String): List<JournalLineEntity>

    @Query("SELECT * FROM journal_entries WHERE id = :entryId LIMIT 1")
    suspend fun getEntryById(entryId: String): JournalEntryEntity?

    @Query("SELECT * FROM journal_entries WHERE transactionId = :txnId ORDER BY CASE WHEN id = 'JE-' || :txnId THEN 0 ELSE 1 END, date ASC, id ASC")
    suspend fun getEntriesByTxnId(txnId: String): List<JournalEntryEntity>

    @Query("SELECT * FROM journal_entries WHERE transactionId = :txnId ORDER BY CASE WHEN id = 'JE-' || :txnId THEN 0 ELSE 1 END, date ASC, id ASC LIMIT 1")
    suspend fun getEntryByTxnId(txnId: String): JournalEntryEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJournalEntry(entry: JournalEntryEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJournalEntries(entries: List<JournalEntryEntity>)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertJournalLines(lines: List<JournalLineEntity>)

    @Query("DELETE FROM journal_lines WHERE journalEntryId = :entryId")
    suspend fun deleteLinesByEntryId(entryId: String)

    @Query("DELETE FROM journal_entries WHERE id = :id")
    suspend fun deleteJournalEntry(id: String)

    @Query("DELETE FROM journal_entries WHERE transactionId = :transactionId")
    suspend fun deleteJournalEntryByTxnId(transactionId: String)

    @Query("DELETE FROM journal_entries")
    suspend fun clearAllJournalEntries()

    @Query("DELETE FROM journal_lines")
    suspend fun clearAllJournalLines()
}

@Dao
interface InventoryDao {
    // Raw Blocks
    @Query("SELECT * FROM raw_blocks ORDER BY purchaseDate DESC")
    fun getAllRawBlocks(): Flow<List<RawBlockEntity>>

    @Query("SELECT * FROM raw_blocks ORDER BY purchaseDate DESC")
    suspend fun getAllRawBlocksSync(): List<RawBlockEntity>

    @Query("SELECT * FROM raw_blocks WHERE blockNumber = :blockNumber LIMIT 1")
    suspend fun getRawBlock(blockNumber: String): RawBlockEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawBlock(block: RawBlockEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertRawBlocks(blocks: List<RawBlockEntity>)

    @Update
    suspend fun updateRawBlock(block: RawBlockEntity)

    @Query("DELETE FROM raw_blocks WHERE blockNumber = :blockNumber")
    suspend fun deleteRawBlock(blockNumber: String)

    @Query("DELETE FROM raw_blocks")
    suspend fun clearAllRawBlocks()

    // Finished Slabs
    @Query("SELECT * FROM finished_slabs ORDER BY dateProduced DESC")
    fun getAllFinishedSlabs(): Flow<List<FinishedSlabEntity>>

    @Query("SELECT * FROM finished_slabs ORDER BY dateProduced DESC")
    suspend fun getAllFinishedSlabsSync(): List<FinishedSlabEntity>

    @Query("SELECT * FROM finished_slabs WHERE slabId = :slabId LIMIT 1")
    suspend fun getFinishedSlab(slabId: String): FinishedSlabEntity?

    @Query("SELECT * FROM finished_slabs WHERE blockNumber = :blockNumber")
    suspend fun getSlabsByBlock(blockNumber: String): List<FinishedSlabEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFinishedSlab(slab: FinishedSlabEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertFinishedSlabs(slabs: List<FinishedSlabEntity>)

    @Update
    suspend fun updateFinishedSlab(slab: FinishedSlabEntity)

    @Query("DELETE FROM finished_slabs WHERE slabId = :slabId")
    suspend fun deleteFinishedSlab(slabId: String)

    @Query("DELETE FROM finished_slabs")
    suspend fun clearAllFinishedSlabs()

    // Cutting Records
    @Query("SELECT * FROM cutting_records ORDER BY cuttingDate DESC")
    fun getAllCuttingRecords(): Flow<List<CuttingRecordEntity>>

    @Query("SELECT * FROM cutting_records ORDER BY cuttingDate DESC")
    suspend fun getAllCuttingRecordsSync(): List<CuttingRecordEntity>

    @Query("SELECT * FROM cutting_records WHERE blockNumber = :blockNumber ORDER BY cuttingDate DESC LIMIT 1")
    suspend fun getCuttingRecordByBlock(blockNumber: String): CuttingRecordEntity?

    @Query("SELECT * FROM cutting_records WHERE id = :id LIMIT 1")
    suspend fun getCuttingRecordById(id: String): CuttingRecordEntity?

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCuttingRecord(record: CuttingRecordEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertCuttingRecords(records: List<CuttingRecordEntity>)

    @Update
    suspend fun updateCuttingRecord(record: CuttingRecordEntity)

    @Query("DELETE FROM cutting_records")
    suspend fun clearAllCuttingRecords()
}

@Dao
interface StoneColorDao {
    @Query("SELECT * FROM stone_colors ORDER BY name ASC")
    fun getAllStoneColors(): Flow<List<StoneColorEntity>>

    @Query("SELECT * FROM stone_colors ORDER BY name ASC")
    suspend fun getAllStoneColorsSync(): List<StoneColorEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStoneColor(color: StoneColorEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertStoneColors(colors: List<StoneColorEntity>)

    @Update
    suspend fun updateStoneColor(color: StoneColorEntity)

    @Query("DELETE FROM stone_colors WHERE name = :name")
    suspend fun deleteStoneColor(name: String)

    @Query("DELETE FROM stone_colors")
    suspend fun clearAllStoneColors()
}

@Dao
interface AuditDao {
    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 200")
    fun getAllLogs(): Flow<List<AuditLogEntity>>

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC LIMIT 500")
    suspend fun getAllLogsSync(): List<AuditLogEntity>

    @Query("SELECT * FROM audit_logs ORDER BY timestamp DESC")
    suspend fun getAllLogsUnboundedSync(): List<AuditLogEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLog(log: AuditLogEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertLogs(logs: List<AuditLogEntity>)

    @Query("DELETE FROM audit_logs")
    suspend fun clearAll()
}

@Dao
interface SlabWidthDao {
    @Query("SELECT * FROM slab_widths WHERE isActive = 1 ORDER BY widthInches ASC")
    fun getActiveWidths(): Flow<List<SlabWidthEntity>>

    @Query("SELECT * FROM slab_widths ORDER BY widthInches ASC")
    fun getAllWidths(): Flow<List<SlabWidthEntity>>

    @Query("SELECT * FROM slab_widths ORDER BY widthInches ASC")
    suspend fun getAllWidthsSync(): List<SlabWidthEntity>

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWidth(width: SlabWidthEntity)

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun insertWidths(widths: List<SlabWidthEntity>)

    @Update
    suspend fun updateWidth(width: SlabWidthEntity)

    @Query("DELETE FROM slab_widths WHERE widthInches = :widthInches")
    suspend fun deleteWidth(widthInches: Double)

    @Query("DELETE FROM slab_widths")
    suspend fun clearAll()
}

