package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.IdempotencyHelper
import com.example.data.cloud.SalzaSyncScheduler
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.AuditLogEntity
import com.example.data.model.BalanceSheetReport
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.CashFlowReport
import com.example.data.model.CategoryExpenseItem
import com.example.data.model.CuttingCompanySummary
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.DashboardSummary
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.LedgerReport
import com.example.data.model.LedgerStatementItem
import com.example.data.model.MonthlyTrendItem
import com.example.data.model.NamedAmountItem
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.ProfitAndLossReport
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorBreakdown
import com.example.data.model.StoneColorEntity
import com.example.data.model.SyncQueueEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.model.TrialBalanceRow
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.first
import org.json.JSONObject
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

data class TransactionStagingBundle(
    val stagedAccounts: List<AccountEntity> = emptyList(),
    val stagedColors: List<StoneColorEntity> = emptyList(),
    val stagedBlocks: List<RawBlockEntity> = emptyList()
)

class SalzaRepository(
    private val db: SalzaDatabase,
    private val appContext: Context? = null
) {

    val accountingEngine = AccountingEngine(
        accountDao = db.accountDao(),
        transactionDao = db.transactionDao(),
        journalDao = db.journalDao(),
        inventoryDao = db.inventoryDao(),
        stoneColorDao = db.stoneColorDao()
    )

    val reconciler = ReversalReconciler(db)
    private val productionDataFixer = ProductionDataFixer(db)

    val accounts: Flow<List<AccountEntity>> = db.accountDao().getAllAccounts()
    val transactions: Flow<List<TransactionEntity>> = db.transactionDao().getAllTransactions()
    val rawBlocks: Flow<List<RawBlockEntity>> = db.inventoryDao().getAllRawBlocks()
    val finishedSlabs: Flow<List<FinishedSlabEntity>> = db.inventoryDao().getAllFinishedSlabs()
    val cuttingRecords: Flow<List<CuttingRecordEntity>> = db.inventoryDao().getAllCuttingRecords()
    val stoneColors: Flow<List<StoneColorEntity>> = db.stoneColorDao().getAllStoneColors()
    val slabWidths: Flow<List<SlabWidthEntity>> = db.slabWidthDao().getAllWidths()
    val auditLogs: Flow<List<AuditLogEntity>> = db.auditDao().getAllLogs()
    val journalLines: Flow<List<JournalLineEntity>> = db.journalDao().getAllLines()

    private data class SyncDiffSnapshot(
        val accounts: Map<String, AccountEntity>,
        val colors: Map<String, StoneColorEntity>,
        val widths: Map<Double, SlabWidthEntity>,
        val blocks: Map<String, RawBlockEntity>,
        val slabs: Map<String, FinishedSlabEntity>,
        val cuttings: Map<String, CuttingRecordEntity>,
        val txns: Map<String, TransactionEntity>,
        val entries: Map<String, JournalEntryEntity>,
        val maxLogId: Long
    )

    private suspend fun captureSyncSnapshot(): SyncDiffSnapshot = SyncDiffSnapshot(
        accounts = db.accountDao().getAllAccountsSync().associateBy { it.id },
        colors = db.stoneColorDao().getAllStoneColorsSync().associateBy { it.name },
        widths = db.slabWidthDao().getAllWidthsSync().associateBy { it.widthInches },
        blocks = db.inventoryDao().getAllRawBlocksSync().associateBy { it.blockNumber },
        slabs = db.inventoryDao().getAllFinishedSlabsSync().associateBy { it.slabId },
        cuttings = db.inventoryDao().getAllCuttingRecordsSync().associateBy { it.id },
        txns = db.transactionDao().getAllTransactionsSync().associateBy { it.id },
        entries = db.journalDao().getAllJournalEntriesSync().associateBy { it.id },
        maxLogId = db.auditDao().getAllLogsUnboundedSync().maxOfOrNull { it.id } ?: 0L
    )

    private fun sha256Short(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }.take(12)
    }

    private suspend fun enqueueSyncDiffs(before: SyncDiffSnapshot) {
        val queueDao = db.syncQueueDao()

        val afterAccounts = db.accountDao().getAllAccountsSync()
        for (acc in afterAccounts) {
            val prev = before.accounts[acc.id]
            if (prev == null || prev != acc) {
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "ACCOUNT",
                        entityId = acc.id,
                        payloadJson = JSONObject().apply {
                            put("id", acc.id)
                            put("name", acc.name)
                            put("isActive", acc.isActive)
                        }.toString(),
                        operation = if (prev == null) "INSERT" else "UPDATE"
                    )
                )
            }
        }

        val afterColors = db.stoneColorDao().getAllStoneColorsSync()
        val afterColorNames = afterColors.map { it.name }.toSet()
        for (sc in afterColors) {
            val prev = before.colors[sc.name]
            if (prev == null || prev != sc) {
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "STONE_COLOR",
                        entityId = sc.name,
                        payloadJson = JSONObject().apply {
                            put("name", sc.name)
                            put("description", sc.description)
                            put("isActive", sc.isActive)
                            put("hexCode", sc.hexCode)
                        }.toString(),
                        operation = if (prev == null) "INSERT" else "UPDATE"
                    )
                )
            }
        }
        for (removedName in before.colors.keys - afterColorNames) {
            queueDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "STONE_COLOR",
                    entityId = removedName,
                    payloadJson = JSONObject().put("name", removedName).toString(),
                    operation = "DELETE"
                )
            )
        }

        val afterWidths = db.slabWidthDao().getAllWidthsSync()
        val afterWidthKeys = afterWidths.map { it.widthInches }.toSet()
        for (sw in afterWidths) {
            val prev = before.widths[sw.widthInches]
            if (prev == null || prev != sw) {
                val widthKey = String.format(Locale.US, "%.2f", sw.widthInches).replace(".", "_")
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "SLAB_WIDTH",
                        entityId = "width_$widthKey",
                        payloadJson = JSONObject().apply {
                            put("widthInches", sw.widthInches)
                            put("isCustom", sw.isCustom)
                            put("isActive", sw.isActive)
                        }.toString(),
                        operation = if (prev == null) "INSERT" else "UPDATE"
                    )
                )
            }
        }
        for (removedWidth in before.widths.keys - afterWidthKeys) {
            val widthKey = String.format(Locale.US, "%.2f", removedWidth).replace(".", "_")
            queueDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "SLAB_WIDTH",
                    entityId = "width_$widthKey",
                    payloadJson = JSONObject().put("widthInches", removedWidth).toString(),
                    operation = "DELETE"
                )
            )
        }

        val afterBlocks = db.inventoryDao().getAllRawBlocksSync()
        val afterBlockKeys = afterBlocks.map { it.blockNumber }.toSet()
        for (blk in afterBlocks) {
            val prev = before.blocks[blk.blockNumber]
            if (prev == null || prev != blk) {
                val op = if (prev == null) "INSERT" else "UPDATE"
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "RAW_BLOCK",
                        entityId = blk.blockNumber,
                        payloadJson = JSONObject().apply {
                            put("blockNumber", blk.blockNumber)
                            put("cuttingStatus", blk.cuttingStatus)
                            put("purchaseStatus", blk.purchaseStatus)
                        }.toString(),
                        operation = op
                    )
                )
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "RAW_BLOCK_FINANCIAL",
                        entityId = blk.blockNumber,
                        payloadJson = JSONObject().put("blockNumber", blk.blockNumber).toString(),
                        operation = op
                    )
                )
            }
        }
        for (removedBlk in before.blocks.keys - afterBlockKeys) {
            queueDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "RAW_BLOCK",
                    entityId = removedBlk,
                    payloadJson = JSONObject().put("blockNumber", removedBlk).toString(),
                    operation = "DELETE"
                )
            )
            queueDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "RAW_BLOCK_FINANCIAL",
                    entityId = removedBlk,
                    payloadJson = JSONObject().put("blockNumber", removedBlk).toString(),
                    operation = "DELETE"
                )
            )
        }

        val afterSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        for (slab in afterSlabs) {
            val prev = before.slabs[slab.slabId]
            if (prev == null || prev != slab) {
                val op = if (prev == null) "INSERT" else "UPDATE"
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "FINISHED_SLAB",
                        entityId = slab.slabId,
                        payloadJson = JSONObject().apply {
                            put("slabId", slab.slabId)
                            put("status", slab.status)
                        }.toString(),
                        operation = op
                    )
                )
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "FINISHED_SLAB_FINANCIAL",
                        entityId = slab.slabId,
                        payloadJson = JSONObject().put("slabId", slab.slabId).toString(),
                        operation = op
                    )
                )
            }
        }

        val afterCuttings = db.inventoryDao().getAllCuttingRecordsSync()
        for (cr in afterCuttings) {
            val prev = before.cuttings[cr.id]
            if (prev == null || prev != cr) {
                val op = if (prev == null) "INSERT" else "UPDATE"
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "CUTTING_RECORD",
                        entityId = cr.id,
                        payloadJson = JSONObject().apply {
                            put("id", cr.id)
                            put("status", cr.status)
                        }.toString(),
                        operation = op
                    )
                )
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "CUTTING_RECORD_FINANCIAL",
                        entityId = cr.id,
                        payloadJson = JSONObject().put("recordId", cr.id).toString(),
                        operation = op
                    )
                )
            }
        }

        val afterTxns = db.transactionDao().getAllTransactionsSync()
        for (txn in afterTxns) {
            val prev = before.txns[txn.id]
            if (prev == null || prev != txn) {
                val op = if (prev == null) "INSERT" else "UPDATE"
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "TRANSACTION",
                        entityId = txn.id,
                        payloadJson = JSONObject().apply {
                            put("id", txn.id)
                            put("date", txn.date)
                            put("type", txn.type)
                            put("amount", txn.amount)
                            put("purchaseStatus", txn.purchaseStatus)
                            put("isReversed", txn.isReversed)
                            put(
                                "idempotencyKey",
                                IdempotencyHelper.generateIdempotencyKey("android_txn_${txn.id}", "${op}_${System.nanoTime()}")
                            )
                        }.toString(),
                        operation = op
                    )
                )
            }
        }

        val afterEntries = db.journalDao().getAllJournalEntriesSync()
        for (je in afterEntries) {
            if (!before.entries.containsKey(je.id)) {
                queueDao.insertQueueItem(
                    SyncQueueEntity(
                        entityType = "JOURNAL_ENTRY",
                        entityId = je.id,
                        payloadJson = JSONObject().apply {
                            put("id", je.id)
                            put("transactionId", je.transactionId)
                            put("date", je.date)
                            put("reference", je.reference)
                            put("description", je.description)
                        }.toString(),
                        operation = "INSERT"
                    )
                )
                val entryLines = CloudMigrationDryRunEngine.sortJournalLinesCanonically(
                    db.journalDao().getLinesByEntryId(je.id)
                )
                entryLines.forEachIndexed { idx, jl ->
                    val lineDocId = CloudMigrationDryRunEngine.canonicalJournalLineDocId(
                        journalEntryId = jl.journalEntryId,
                        lineIndex = idx,
                        accountId = jl.accountId,
                        debit = jl.debit,
                        credit = jl.credit,
                        description = jl.description
                    )
                    queueDao.insertQueueItem(
                        SyncQueueEntity(
                            entityType = "JOURNAL_LINE",
                            entityId = lineDocId,
                            payloadJson = JSONObject().apply {
                                put("id", lineDocId)
                                put("journalEntryId", jl.journalEntryId)
                                put("accountId", jl.accountId)
                                put("accountName", jl.accountName)
                                put("debit", jl.debit)
                                put("credit", jl.credit)
                                put("description", jl.description)
                                put("lineIndex", idx)
                            }.toString(),
                            operation = "INSERT"
                        )
                    )
                }
            }
        }

        val newLogs = db.auditDao().getAllLogsUnboundedSync()
            .filter { it.id > before.maxLogId }
            .sortedBy { it.id }
        for (log in newLogs) {
            val contentSig = "${log.timestamp}|${log.action}|${log.details}"
            val logDocId = "log_${log.timestamp}_${sha256Short(contentSig)}"
            queueDao.insertQueueItem(
                SyncQueueEntity(
                    entityType = "AUDIT_LOG",
                    entityId = logDocId,
                    payloadJson = JSONObject().apply {
                        put("action", log.action)
                        put("details", log.details)
                        put("timestamp", log.timestamp)
                        put(
                            "idempotencyKey",
                            IdempotencyHelper.generateIdempotencyKey("android_log", logDocId)
                        )
                    }.toString(),
                    operation = "INSERT"
                )
            )
        }
    }

    private fun triggerOutboundSync() {
        SalzaSyncScheduler.enqueuePendingSync(appContext)
    }

    suspend fun recordTransaction(
        txn: TransactionEntity,
        staging: TransactionStagingBundle = TransactionStagingBundle()
    ) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            // 1. Commit any staged party/cash accounts atomically with the transaction
            for (acc in staging.stagedAccounts) {
                val existingById = db.accountDao().getAccountById(acc.id)
                val existingByName = db.accountDao().getAccountByName(acc.name)
                if (existingById == null && existingByName == null) {
                    db.accountDao().insertAccount(acc)
                }
            }

            // 2. Commit any staged stone colors with case-insensitive deduplication
            if (staging.stagedColors.isNotEmpty()) {
                val existingColors = db.stoneColorDao().getAllStoneColorsSync()
                for (color in staging.stagedColors) {
                    val cleaned = color.name.trim().replace("\\s+".toRegex(), " ")
                    if (cleaned.isNotBlank() && existingColors.none { it.name.trim().equals(cleaned, ignoreCase = true) }) {
                        db.stoneColorDao().insertStoneColor(color.copy(name = cleaned))
                        db.auditDao().insertLog(
                            AuditLogEntity(
                                action = "STONE_COLOR_SAVED",
                                details = "Saved stone variety: $cleaned (Active: ${color.isActive})"
                            )
                        )
                    }
                }
            }

            // 3. For any transaction referencing a staged block, ensure it is inserted into inventory
            if (!txn.blockNumber.isNullOrBlank()) {
                val matchedStagedBlock = staging.stagedBlocks.find {
                    it.blockNumber.trim().equals(txn.blockNumber.trim(), ignoreCase = true)
                }
                if (matchedStagedBlock != null) {
                    val existing = db.inventoryDao().getRawBlock(matchedStagedBlock.blockNumber)
                        ?: db.inventoryDao().getRawBlock(matchedStagedBlock.blockNumber.trim().uppercase(Locale.US))
                    if (existing == null) {
                        db.inventoryDao().insertRawBlock(matchedStagedBlock)
                    }
                }
            }

            // 4. Post transaction, double-entry journal lines, and purchase inventory update
            accountingEngine.postTransaction(txn)

            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "TRANSACTION_POSTED",
                    details = "Posted ${txn.type} (${txn.description}) for Rs. ${txn.amount}"
                )
            )
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun modifyTransaction(txn: TransactionEntity) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            val oldTxn = db.transactionDao().getTransactionById(txn.id)
            accountingEngine.postTransaction(txn)
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "TRANSACTION_MODIFIED",
                    details = "Modified transaction ${txn.id}. Old: [Amt: ${oldTxn?.amount}, Desc: ${oldTxn?.description}, Party: ${oldTxn?.partyName}]. New: [Amt: ${txn.amount}, Desc: ${txn.description}, Party: ${txn.partyName}]."
                )
            )
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun getPaymentsForInvoice(invoiceId: String): List<TransactionEntity> {
        return db.transactionDao().getPaymentsForInvoiceSync(invoiceId)
    }

    suspend fun recordInvoicePayment(
        invoice: TransactionEntity,
        paymentAmount: Double,
        dateString: String,
        cashAccountId: String,
        notes: String
    ): TransactionEntity {
        val isSale = invoice.type == com.example.data.model.TransactionType.SALE.name
        val txnType = if (isSale) com.example.data.model.TransactionType.CUSTOMER_PAYMENT.name else com.example.data.model.TransactionType.SUPPLIER_PAYMENT.name
        val randomSuffix = (100..999).random()
        val paymentId = "PAY-${invoice.invoiceNumber ?: invoice.id}-$randomSuffix"

        val paymentTxn = TransactionEntity(
            id = paymentId,
            date = System.currentTimeMillis(),
            dateString = dateString,
            type = txnType,
            partyName = invoice.partyName,
            description = (if (isSale) "Payment received against Invoice " else "Payment made for Invoice ") + (invoice.invoiceNumber ?: invoice.id),
            amount = paymentAmount,
            paymentMethod = "Cash",
            cashAccountId = cashAccountId,
            parentInvoiceId = invoice.id,
            notes = notes.ifBlank { "Invoice payment" }
        )

        recordTransaction(paymentTxn)
        return paymentTxn
    }

    suspend fun reverseTransactionWithResult(txnId: String, reason: String): com.example.data.model.ReversalResult {
        val result = db.withTransaction {
            val before = captureSyncSnapshot()
            val res = accountingEngine.reverseTransactionWithResult(txnId, reason)
            if (res.success) {
                db.auditDao().insertLog(
                    AuditLogEntity(
                        action = "TRANSACTION_REVERSED",
                        details = "Reversed transaction $txnId. Reason: $reason"
                    )
                )
                enqueueSyncDiffs(before)
            }
            res
        }
        if (result.success) triggerOutboundSync()
        return result
    }

    suspend fun reverseTransaction(txnId: String, reason: String): Boolean {
        return reverseTransactionWithResult(txnId, reason).success
    }

    suspend fun reconcileHistoricalReversals(): HistoricalReconciliationSummary {
        return db.withTransaction {
            reconciler.reconcileHistoricalReversals()
        }
    }

    suspend fun applyApprovedProductionDataFixes(backupContext: android.content.Context? = null): ProductionDataFixSummary {
        return productionDataFixer.applyApprovedFixes(backupContext)
    }

    suspend fun sendBlockForCutting(
        blockNumber: String,
        cutterName: String,
        dispatchDateString: String,
        dispatchWeightTons: Double,
        cuttingRatePerTon: Double = 10000.0,
        bladeCharges: Double = 0.0,
        laborCharges: Double = 0.0,
        loadingUnloadingCharges: Double = 0.0,
        transportCharges: Double = 0.0,
        paidNowAmount: Double = 0.0,
        cashAccountId: String = "acc_cash_muhammad",
        notes: String = ""
    ): CuttingRecordEntity {
        val record = db.withTransaction {
            val before = captureSyncSnapshot()
            val rec = accountingEngine.sendBlockForCutting(
                blockNumber = blockNumber,
                cutterName = cutterName,
                dispatchDateString = dispatchDateString,
                dispatchWeightTons = dispatchWeightTons,
                cuttingRatePerTon = cuttingRatePerTon,
                bladeCharges = bladeCharges,
                laborCharges = laborCharges,
                loadingUnloadingCharges = loadingUnloadingCharges,
                transportCharges = transportCharges,
                paidNowAmount = paidNowAmount,
                cashAccountId = cashAccountId,
                notes = notes
            )
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "BLOCK_DISPATCHED_TO_CUTTER",
                    details = "Dispatched block $blockNumber to $cutterName ($dispatchWeightTons tons @ Rs. $cuttingRatePerTon/ton)"
                )
            )
            enqueueSyncDiffs(before)
            rec
        }
        triggerOutboundSync()
        return record
    }

    suspend fun completeCutting(
        blockNumber: String,
        completionDateString: String,
        producedSlabs: List<ProducedSlabEntryInput>,
        wastageTons: Double,
        wastageSqft: Double,
        isPartial: Boolean = false,
        notes: String = ""
    ): List<FinishedSlabEntity> {
        val slabs = db.withTransaction {
            val before = captureSyncSnapshot()
            val produced = accountingEngine.completeCutting(
                blockNumber = blockNumber,
                completionDateString = completionDateString,
                producedSlabs = producedSlabs,
                wastageTons = wastageTons,
                wastageSqft = wastageSqft,
                isPartial = isPartial,
                notes = notes
            )
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "CUTTING_COMPLETED",
                    details = "Completed cutting for $blockNumber: produced ${produced.size} slab lots (${produced.sumOf { it.totalSqft }} sqft)"
                )
            )
            enqueueSyncDiffs(before)
            produced
        }
        triggerOutboundSync()
        return slabs
    }

    suspend fun aggregateProduceSlabs(
        blockNumber: String,
        completionDateString: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
        totalPieces: Int,
        producedSqft: Double,
        estimatedSellingRate: Double = 0.0,
        wasteTons: Double = 0.0,
        wasteSqft: Double = 0.0,
        isPartial: Boolean = false,
        notes: String = ""
    ): List<FinishedSlabEntity> {
        val newSlabs = db.withTransaction {
            val before = captureSyncSnapshot()
            val produced = accountingEngine.aggregateProduceSlabs(
                blockNumber = blockNumber,
                completionDateString = completionDateString,
                totalPieces = totalPieces,
                producedSqft = producedSqft,
                estimatedSellingRate = estimatedSellingRate,
                wasteTons = wasteTons,
                wasteSqft = wasteSqft,
                isPartial = isPartial,
                notes = notes
            )
            if (produced.isNotEmpty()) {
                db.auditDao().insertLog(
                    AuditLogEntity(
                        action = "AGGREGATE_SLABS_PRODUCED",
                        details = "Produced aggregate slabs ($totalPieces pcs, ${String.format(Locale.US, "%.1f", producedSqft)} sqft) from Block $blockNumber"
                    )
                )
                enqueueSyncDiffs(before)
            }
            produced
        }
        if (newSlabs.isNotEmpty()) {
            triggerOutboundSync()
        }
        return newSlabs
    }

    suspend fun bulkProduceSlabs(
        blockNumber: String,
        completionDateString: String,
        slabs: List<BulkSlabItemInput>,
        estimatedSellingRate: Double = 0.0,
        wasteTons: Double = 0.0,
        wasteSqft: Double = 0.0,
        isPartial: Boolean = false,
        notes: String = ""
    ): List<FinishedSlabEntity> {
        val newSlabs = db.withTransaction {
            val before = captureSyncSnapshot()
            val produced = accountingEngine.bulkProduceSlabs(
                blockNumber = blockNumber,
                completionDateString = completionDateString,
                slabs = slabs,
                estimatedSellingRate = estimatedSellingRate,
                wasteTons = wasteTons,
                wasteSqft = wasteSqft,
                isPartial = isPartial,
                notes = notes
            )
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "BULK_SLABS_PRODUCED",
                    details = "Produced ${produced.size} individual slabs (${String.format(Locale.US, "%.1f", produced.sumOf { it.totalSqft })} sqft) from Block $blockNumber"
                )
            )
            enqueueSyncDiffs(before)
            produced
        }
        triggerOutboundSync()
        return newSlabs
    }

    suspend fun addCustomWidth(widthInches: Double) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.slabWidthDao().insertWidth(
                SlabWidthEntity(
                    widthInches = widthInches,
                    isCustom = true,
                    isActive = true
                )
            )
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "SLAB_WIDTH_ADDED",
                    details = "Added custom slab width: ${widthInches}\""
                )
            )
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun toggleWidthActive(widthInches: Double, isActive: Boolean) {
        var changed = false
        db.withTransaction {
            val before = captureSyncSnapshot()
            val existing = db.slabWidthDao().getAllWidthsSync().find { it.widthInches == widthInches }
            if (existing != null) {
                db.slabWidthDao().updateWidth(existing.copy(isActive = isActive))
                enqueueSyncDiffs(before)
                changed = true
            }
        }
        if (changed) triggerOutboundSync()
    }

    suspend fun deleteCustomWidth(widthInches: Double) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.slabWidthDao().deleteWidth(widthInches)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun clearAllFinancialData() {
        accountingEngine.clearAllFinancialData()
        db.slabWidthDao().clearAll()
        db.auditDao().clearAll()
        db.auditDao().insertLog(
            AuditLogEntity(
                action = "SYSTEM_RESET_CLEAN",
                details = "Pristine database reset: All transactions, journals, inventory, and non-system accounts purged. Chart of accounts initialized with 0.0 balance. Master lists cleared."
            )
        )
    }

    suspend fun adjustSlabInventory(
        slabId: String,
        adjustmentSqft: Double,
        reason: String
    ): Boolean {
        val success = db.withTransaction {
            val before = captureSyncSnapshot()
            val ok = accountingEngine.adjustSlabInventory(slabId, adjustmentSqft, reason)
            if (ok) {
                db.auditDao().insertLog(
                    AuditLogEntity(
                        action = "SLAB_INVENTORY_ADJUSTED",
                        details = "Adjusted slab $slabId by $adjustmentSqft sqft. Reason: $reason"
                    )
                )
                enqueueSyncDiffs(before)
            }
            ok
        }
        if (success) triggerOutboundSync()
        return success
    }

    suspend fun saveStoneColor(color: StoneColorEntity) {
        val cleaned = color.name.trim().replace("\\s+".toRegex(), " ")
        if (cleaned.isBlank()) return
        var saved = false
        db.withTransaction {
            val before = captureSyncSnapshot()
            val existing = db.stoneColorDao().getAllStoneColorsSync()
            if (existing.none { it.name.trim().equals(cleaned, ignoreCase = true) }) {
                db.stoneColorDao().insertStoneColor(color.copy(name = cleaned))
                db.auditDao().insertLog(
                    AuditLogEntity(
                        action = "STONE_COLOR_SAVED",
                        details = "Saved stone variety: $cleaned (Active: ${color.isActive})"
                    )
                )
                enqueueSyncDiffs(before)
                saved = true
            }
        }
        if (saved) triggerOutboundSync()
    }

    suspend fun deleteStoneColor(name: String) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.stoneColorDao().deleteStoneColor(name)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun saveAccount(account: AccountEntity) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.accountDao().insertAccount(account)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun saveRawBlock(block: RawBlockEntity) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.inventoryDao().insertRawBlock(block)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun saveFinishedSlab(slab: FinishedSlabEntity) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.inventoryDao().insertFinishedSlab(slab)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    suspend fun saveCuttingRecord(record: CuttingRecordEntity) {
        db.withTransaction {
            val before = captureSyncSnapshot()
            db.inventoryDao().insertCuttingRecord(record)
            enqueueSyncDiffs(before)
        }
        triggerOutboundSync()
    }

    /**
     * Safely removes ONLY an orphaned, unpurchased raw block (added by a cancelled purchase draft)
     * after verifying inside an atomic Room transaction that ZERO non-reversed transactions,
     * cutting records, or finished slabs reference it.
     */
    suspend fun removeOrphanedUnpurchasedBlock(blockNumber: String): Result<RawBlockEntity> {
        val result = db.withTransaction {
            val before = captureSyncSnapshot()
            val block = db.inventoryDao().getRawBlock(blockNumber)
                ?: return@withTransaction Result.failure(
                    IllegalStateException("Block $blockNumber was not found in inventory.")
                )

            val allTxns = db.transactionDao().getAllTransactionsSync()
            val allCutting = db.inventoryDao().getAllCuttingRecordsSync()
            val blockSlabs = db.inventoryDao().getSlabsByBlock(block.blockNumber)

            val orphaned = findOrphanedUnpurchasedBlocks(
                rawBlocks = listOf(block),
                transactions = allTxns,
                cuttingRecords = allCutting,
                finishedSlabs = blockSlabs
            )

            if (orphaned.isEmpty()) {
                return@withTransaction Result.failure(
                    IllegalStateException(
                        "Safety Check Blocked Deletion: Block ${block.blockNumber} is linked to an existing transaction, cutting record, or slab."
                    )
                )
            }

            db.inventoryDao().deleteRawBlock(block.blockNumber)
            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "ORPHAN_UNPURCHASED_BLOCK_REMOVED",
                    details = "Removed unpurchased orphaned block ${block.blockNumber} (${block.stoneColor}, ${block.weightTons} tons, cost Rs. ${block.totalLandedCost}) after user confirmation."
                )
            )
            enqueueSyncDiffs(before)
            Result.success(block)
        }
        if (result.isSuccess) triggerOutboundSync()
        return result
    }

    companion object {
        /**
         * Identifies RawBlockEntity records that exist in inventory with status "RAW"
         * but have ZERO matching active (non-reversed) transactions (Purchase/Sale/Cutting),
         * ZERO cutting records, and ZERO produced slabs.
         */
        fun findOrphanedUnpurchasedBlocks(
            rawBlocks: List<RawBlockEntity>,
            transactions: List<TransactionEntity>,
            cuttingRecords: List<CuttingRecordEntity>,
            finishedSlabs: List<FinishedSlabEntity>
        ): List<RawBlockEntity> {
            fun normKey(raw: String?): String =
                raw?.trim()
                    ?.replace(Regex("(?i)^block(?:\\s*(?:no\\.?|number|:|#)|\\s+)\\s*"), "")
                    ?.replace(Regex("(?i)^blk\\s*(?:no\\.?|number|:)\\s*"), "")
                    ?.trim()
                    ?.removePrefix("#")
                    ?.trim()
                    .orEmpty()

            val activeTxns = transactions.filter { !it.isReversed && it.reversalOfTxnId.isNullOrBlank() && !it.id.startsWith("REV-") }
            val activeCutting = cuttingRecords.filter { it.status != "REVERSED" }
            val activeSlabs = finishedSlabs.filter { it.status != "REVERSED" }
            return rawBlocks.filter { block ->
                if (block.cuttingStatus != "RAW" || block.purchaseStatus == "REVERSED") return@filter false
                val blkKey = normKey(block.blockNumber)
                if (blkKey.isBlank()) return@filter false

                val referencedInTxn = activeTxns.any { txn ->
                    val txnBlocks = txn.blockNumber
                        ?.split(",")
                        ?.map { normKey(it) }
                        ?.filter { it.isNotBlank() }
                        ?: emptyList()
                    txnBlocks.any { it.equals(blkKey, ignoreCase = true) }
                }
                val referencedInCutting = activeCutting.any {
                    normKey(it.blockNumber).equals(blkKey, ignoreCase = true)
                }
                val referencedInSlabs = activeSlabs.any {
                    normKey(it.blockNumber).equals(blkKey, ignoreCase = true)
                }

                !referencedInTxn && !referencedInCutting && !referencedInSlabs
            }
        }
    }

    val dashboardSummary: Flow<DashboardSummary> = combine(
        accounts,
        transactions,
        journalLines,
        rawBlocks,
        finishedSlabs
    ) { allAccounts, txns, lines, blocks, slabs ->
        var totalSales = 0.0
        var rawBlockSales = 0.0
        var slabSales = 0.0
        var otherIncome = 0.0
        var rawBlockCOGS = 0.0
        var slabCOGS = 0.0
        var purchases = 0.0
        var expenses = 0.0
        var cutting = 0.0
        val allAccountsMap = allAccounts.associateBy { it.id }

        for (l in lines) {
            when {
                l.accountId == "acc_rev_sales" -> {
                    val amt = l.credit - l.debit
                    totalSales += amt
                    slabSales += amt
                }
                l.accountId == "acc_rev_raw_blocks" -> {
                    val amt = l.credit - l.debit
                    totalSales += amt
                    rawBlockSales += amt
                }
                l.accountId == "acc_rev_other" -> otherIncome += l.credit - l.debit
                l.accountId == "acc_cogs_stone" -> slabCOGS += l.debit - l.credit
                l.accountId == "acc_cogs_raw_blocks" -> rawBlockCOGS += l.debit - l.credit
                l.accountId == "acc_cogs_cutting" -> cutting += l.debit - l.credit
                l.accountId.startsWith("acc_exp_") || allAccountsMap[l.accountId]?.category == AccountCategory.EXPENSE.name -> {
                    expenses += l.debit - l.credit
                }
            }
        }

        val cashBankAccounts = allAccounts.filter {
            it.isActive &&
                it.category == AccountCategory.ASSET.name && (
                it.subCategory == AccountSubCategory.CASH.name ||
                    it.subCategory == AccountSubCategory.BANK.name ||
                    it.partyType == "CASH_HOLDER"
                )
        }.associateBy { it.id }

        var muhammadCash = cashBankAccounts["acc_cash_muhammad"]?.openingBalance ?: 0.0
        var salmanCash = cashBankAccounts["acc_cash_salman"]?.openingBalance ?: 0.0
        val cashAccountBalances = mutableMapOf<String, Double>()
        cashBankAccounts.forEach { (id, acc) ->
            cashAccountBalances[id] = acc.openingBalance
        }
        var receivables = 0.0
        var payables = 0.0

        for (l in lines) {
            when {
                l.accountId == "acc_cash_muhammad" -> {
                    muhammadCash += (l.debit - l.credit)
                    cashAccountBalances[l.accountId] = (cashAccountBalances[l.accountId] ?: 0.0) + (l.debit - l.credit)
                }
                l.accountId == "acc_cash_salman" -> {
                    salmanCash += (l.debit - l.credit)
                    cashAccountBalances[l.accountId] = (cashAccountBalances[l.accountId] ?: 0.0) + (l.debit - l.credit)
                }
                cashBankAccounts.containsKey(l.accountId) || (
                    (l.accountId.startsWith("acc_cash_") || l.accountId.startsWith("acc_bank_")) &&
                        (allAccountsMap[l.accountId] == null || allAccountsMap[l.accountId]?.category == AccountCategory.ASSET.name)
                    ) -> {
                    cashAccountBalances[l.accountId] = (cashAccountBalances[l.accountId] ?: 0.0) + (l.debit - l.credit)
                }
                l.accountId.startsWith("acc_cust_") -> receivables += (l.debit - l.credit)
                l.accountId.startsWith("acc_supp_") || l.accountId.startsWith("acc_cutter_") || l.accountId == "acc_freight_payable" -> payables += (l.credit - l.debit)
            }
        }

        val totalCash = cashAccountBalances.values.sum()
        val rawBlockProfit = rawBlockSales - rawBlockCOGS
        val slabProfit = slabSales - slabCOGS
        val grossProfit = rawBlockProfit + slabProfit
        val netProfit = grossProfit + otherIncome - expenses

        val availableBlocks = blocks.filter { it.cuttingStatus == "RAW" && it.purchaseStatus != "REVERSED" }
        val processingBlocks = blocks.filter { (it.cuttingStatus == "PROCESSING" || it.cuttingStatus == "IN_CUTTING") && it.purchaseStatus != "REVERSED" }

        val rawStockVal = availableBlocks.sumOf { it.totalLandedCost }
        val rawWeight = availableBlocks.sumOf { it.weightTons }
        val rawCount = availableBlocks.size

        val activeSlabs = slabs.filter { it.status != "REVERSED" }
        val slabStockVal = activeSlabs.sumOf { it.availableSqft * it.costPerSqft }
        val slabAvailableSqft = activeSlabs.sumOf { it.availableSqft }

        val activeTxns = txns.filter { !it.isReversed && it.reversalOfTxnId.isNullOrBlank() && !it.id.startsWith("REV-") }
        purchases = activeTxns
            .filter {
                it.type == TransactionType.PURCHASE.name &&
                    it.purchaseStatus != "PENDING_RATE" &&
                    it.purchaseStatus != "FINALIZED_LATER"
            }
            .sumOf { it.amount }

        val pendingBlocks = blocks.filter { it.purchaseStatus == "PENDING_RATE" && it.cuttingStatus != "REVERSED" }
        val pendingFreightTotal = pendingBlocks.sumOf { it.freightCost }
        val hasProvValuation = pendingBlocks.any { b ->
            b.cuttingStatus == "RAW" ||
                    b.cuttingStatus == "PROCESSING" ||
                    b.cuttingStatus == "IN_CUTTING" ||
                    slabs.any { it.blockNumber.equals(b.blockNumber, ignoreCase = true) && it.availableSqft > 0.01 }
        }
        val hasProvProfitLoss = pendingBlocks.any { b ->
            b.cuttingStatus == "SOLD_RAW" ||
                    slabs.any { it.blockNumber.equals(b.blockNumber, ignoreCase = true) && it.soldSqft > 0.01 }
        }

        DashboardSummary(
            totalSales = totalSales.coerceAtLeast(0.0),
            totalPurchases = purchases,
            totalExpenses = expenses.coerceAtLeast(0.0),
            grossProfit = grossProfit,
            netProfit = netProfit,
            cashInHand = totalCash,
            muhammadCash = muhammadCash,
            salmanCash = salmanCash,
            totalReceivables = receivables.coerceAtLeast(0.0),
            totalPayables = payables.coerceAtLeast(0.0),
            rawBlockStockValue = rawStockVal,
            rawBlockCount = rawCount,
            rawBlockWeightTons = rawWeight,
            rawBlocksInCuttingCount = processingBlocks.size,
            rawBlocksInCuttingWeight = processingBlocks.sumOf { it.weightTons },
            finishedSlabStockValue = slabStockVal,
            availableSlabsSqft = slabAvailableSqft,
            cuttingChargesTotal = cutting,
            rawBlockTradingProfit = rawBlockProfit,
            finishedSlabTradingProfit = slabProfit,
            pendingRateBlocksCount = pendingBlocks.size,
            pendingRateFreightTotal = pendingFreightTotal,
            hasProvisionalValuation = hasProvValuation,
            hasProvisionalProfitLoss = hasProvProfitLoss
        )
    }

    suspend fun getCutterLedgerSummaries(): List<CuttingCompanySummary> {
        val allAccounts = db.accountDao().getAllAccounts().first()
        val cutterAccounts = allAccounts.filter { it.partyType == "CUTTING_COMPANY" || it.id.startsWith("acc_cutter_") }
        val cuttingRecords = db.inventoryDao().getAllCuttingRecords().first().filter { it.status != "REVERSED" }
        val lines = db.journalDao().getAllLines().first()

        val uniqueCutterNames = (cutterAccounts.map { it.name.replace("– Cutting Payable", "").trim() } + cuttingRecords.map { it.cutterName }).distinct()

        return uniqueCutterNames.map { cutterName ->
            val acc = cutterAccounts.find { it.name.contains(cutterName, ignoreCase = true) }
            val accId = acc?.id ?: "acc_cutter_" + cutterName.lowercase().replace("[^a-z0-9]".toRegex(), "_")
            val cutterLines = lines.filter { it.accountId == accId }

            val totalBilled = cutterLines.sumOf { it.credit }
            val totalPaid = cutterLines.sumOf { it.debit }
            val outstanding = (totalBilled - totalPaid).coerceAtLeast(0.0)

            val recordsForCutter = cuttingRecords.filter { it.cutterName.equals(cutterName, ignoreCase = true) }
            val totalTons = recordsForCutter.sumOf { it.dispatchWeightTons.takeIf { t -> t > 0 } ?: 0.0 }
            val activeBlocks = recordsForCutter
                .filter { it.status == "PROCESSING" || it.status == "DISPATCHED" || it.status == "PARTIAL" }
                .map { it.blockNumber }

            CuttingCompanySummary(
                cutterName = cutterName,
                accountId = accId,
                defaultRatePerTon = recordsForCutter.lastOrNull()?.cuttingRatePerTon ?: 10000.0,
                totalBlocksDispatched = recordsForCutter.size,
                totalTonsDispatched = totalTons,
                totalCuttingCharges = totalBilled,
                totalPaid = totalPaid,
                outstandingBalance = outstanding,
                activeBlocks = activeBlocks
            )
        }
    }

    suspend fun getLedgerReport(accountId: String): LedgerReport {
        val account = db.accountDao().getAccountById(accountId)
        val allAccounts = db.accountDao().getAllAccounts().first()
        val entries = db.journalDao().getAllJournalEntries().first().associateBy { it.id }
        val lines = db.journalDao().getAllLines().first()
            .filter { it.accountId == accountId }
            .sortedWith(compareBy({ entries[it.journalEntryId]?.date ?: 0L }, { it.id }))

        val accName = account?.name ?: allAccounts.find { it.id == accountId }?.name ?: accountId
        val accCategory = account?.category ?: "ASSET"

        var runningBalance = account?.openingBalance ?: 0.0
        val statementItems = mutableListOf<LedgerStatementItem>()
        var totalDebit = 0.0
        var totalCredit = 0.0

        for (line in lines) {
            val entry = entries[line.journalEntryId]
            val dateStr = entry?.let { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date(it.date)) } ?: "-"
            val ref = entry?.reference ?: line.journalEntryId

            totalDebit += line.debit
            totalCredit += line.credit

            if (accCategory == AccountCategory.ASSET.name || accCategory == AccountCategory.EXPENSE.name || accCategory == AccountCategory.COGS.name) {
                runningBalance += (line.debit - line.credit)
            } else {
                runningBalance += (line.credit - line.debit)
            }

            statementItems.add(
                LedgerStatementItem(
                    date = dateStr,
                    reference = ref,
                    description = line.description,
                    debit = line.debit,
                    credit = line.credit,
                    balance = runningBalance
                )
            )
        }

        return LedgerReport(
            accountId = accountId,
            accountName = accName,
            accountCategory = accCategory,
            openingBalance = account?.openingBalance ?: 0.0,
            items = statementItems,
            totalDebit = totalDebit,
            totalCredit = totalCredit,
            closingBalance = runningBalance
        )
    }

    suspend fun getConsolidatedExpenseLedgerReport(): LedgerReport {
        val allAccounts = db.accountDao().getAllAccounts().first()
        val expenseAccounts = allAccounts.filter {
            it.category == AccountCategory.EXPENSE.name || it.id.startsWith("acc_exp_")
        }
        val expenseIds = expenseAccounts.map { it.id }.toSet()
        val accMap = allAccounts.associateBy { it.id }
        val entries = db.journalDao().getAllJournalEntries().first().associateBy { it.id }
        val lines = db.journalDao().getAllLines().first()
            .filter { it.accountId in expenseIds }
            .sortedWith(compareBy({ entries[it.journalEntryId]?.date ?: 0L }, { it.id }))

        val openingBal = expenseAccounts.sumOf { it.openingBalance }
        var runningBalance = openingBal
        var totalDebit = 0.0
        var totalCredit = 0.0
        val statementItems = mutableListOf<LedgerStatementItem>()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        for (line in lines) {
            val entry = entries[line.journalEntryId]
            val dateStr = entry?.let { dateFmt.format(Date(it.date)) } ?: "-"
            val ref = entry?.reference?.ifBlank { entry.transactionId } ?: line.journalEntryId
            val accLabel = accMap[line.accountId]?.name ?: line.accountName

            totalDebit += line.debit
            totalCredit += line.credit
            runningBalance += (line.debit - line.credit)

            statementItems.add(
                LedgerStatementItem(
                    date = dateStr,
                    reference = ref,
                    description = "[$accLabel] ${line.description}",
                    debit = line.debit,
                    credit = line.credit,
                    balance = runningBalance
                )
            )
        }

        return LedgerReport(
            accountId = "CONSOLIDATED_EXPENSES",
            accountName = "Expense Ledger (All Operating & Freight)",
            accountCategory = AccountCategory.EXPENSE.name,
            openingBalance = openingBal,
            items = statementItems,
            totalDebit = totalDebit,
            totalCredit = totalCredit,
            closingBalance = runningBalance
        )
    }

    suspend fun getGeneralLedgerReport(): LedgerReport {
        val allAccounts = db.accountDao().getAllAccounts().first()
        val accMap = allAccounts.associateBy { it.id }
        val entries = db.journalDao().getAllJournalEntries().first().associateBy { it.id }
        val lines = db.journalDao().getAllLines().first()
            .sortedWith(compareBy({ entries[it.journalEntryId]?.date ?: 0L }, { it.id }))

        val openingNet = allAccounts.sumOf { acc ->
            when (acc.category) {
                AccountCategory.ASSET.name,
                AccountCategory.EXPENSE.name,
                AccountCategory.COGS.name -> acc.openingBalance
                else -> -acc.openingBalance
            }
        }
        var runningBalance = openingNet
        var totalDebit = 0.0
        var totalCredit = 0.0
        val statementItems = mutableListOf<LedgerStatementItem>()
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)

        for (line in lines) {
            val entry = entries[line.journalEntryId]
            val dateStr = entry?.let { dateFmt.format(Date(it.date)) } ?: "-"
            val ref = entry?.reference?.ifBlank { entry.transactionId } ?: line.journalEntryId
            val accLabel = accMap[line.accountId]?.name ?: line.accountName

            totalDebit += line.debit
            totalCredit += line.credit
            runningBalance += (line.debit - line.credit)

            statementItems.add(
                LedgerStatementItem(
                    date = dateStr,
                    reference = ref,
                    description = "[$accLabel] ${line.description}",
                    debit = line.debit,
                    credit = line.credit,
                    balance = runningBalance
                )
            )
        }

        return LedgerReport(
            accountId = "GENERAL_LEDGER",
            accountName = "General Ledger (All Accounts)",
            accountCategory = "GENERAL",
            openingBalance = openingNet,
            items = statementItems,
            totalDebit = totalDebit,
            totalCredit = totalCredit,
            closingBalance = runningBalance
        )
    }

    suspend fun getProfitAndLoss(): ProfitAndLossReport {
        val lines = db.journalDao().getAllLines().first()
        val allAccounts = db.accountDao().getAllAccounts().first().associateBy { it.id }

        var rawBlockSales = 0.0
        var slabSales = 0.0
        var otherIncome = 0.0
        var rawBlockCOGS = 0.0
        var slabCOGS = 0.0
        var cutting = 0.0
        val expenseMap = mutableMapOf<String, Double>()

        for (l in lines) {
            when (l.accountId) {
                "acc_rev_sales" -> slabSales += (l.credit - l.debit)
                "acc_rev_raw_blocks" -> rawBlockSales += (l.credit - l.debit)
                "acc_rev_other" -> otherIncome += (l.credit - l.debit)
                "acc_cogs_stone" -> slabCOGS += (l.debit - l.credit)
                "acc_cogs_raw_blocks" -> rawBlockCOGS += (l.debit - l.credit)
                "acc_cogs_cutting" -> cutting += (l.debit - l.credit)
                else -> {
                    val acc = allAccounts[l.accountId]
                    if (acc != null && acc.category == AccountCategory.EXPENSE.name) {
                        val net = l.debit - l.credit
                        expenseMap[acc.name] = (expenseMap[acc.name] ?: 0.0) + net
                    }
                }
            }
        }

        val totalSales = rawBlockSales + slabSales
        val totalRev = totalSales + otherIncome
        val totalCOGS = rawBlockCOGS + slabCOGS
        val rawBlockProfit = rawBlockSales - rawBlockCOGS
        val slabProfit = slabSales - slabCOGS
        val grossProfit = rawBlockProfit + slabProfit + otherIncome
        val expenseItems = expenseMap.map { CategoryExpenseItem(it.key, it.value) }.sortedByDescending { it.amount }
        val totalExpenses = expenseItems.sumOf { it.amount }
        val netProfit = grossProfit - totalExpenses

        val blocks = db.inventoryDao().getAllRawBlocks().first()
        val slabs = db.inventoryDao().getAllFinishedSlabs().first()
        val pendingBlocks = blocks.filter { it.purchaseStatus == "PENDING_RATE" && it.cuttingStatus != "REVERSED" }
        val hasProvisionalCosts = pendingBlocks.any { b ->
            b.cuttingStatus == "SOLD_RAW" ||
                    slabs.any { it.blockNumber.equals(b.blockNumber, ignoreCase = true) && it.soldSqft > 0.01 }
        }

        return ProfitAndLossReport(
            salesRevenue = totalSales,
            rawBlockSalesRevenue = rawBlockSales,
            finishedSlabSalesRevenue = slabSales,
            otherIncome = otherIncome,
            totalRevenue = totalRev,
            costOfGoodsSold = totalCOGS,
            rawBlockTradingCOGS = rawBlockCOGS,
            finishedSlabCOGS = slabCOGS,
            cuttingCosts = cutting,
            rawBlockTradingProfit = rawBlockProfit,
            finishedSlabTradingProfit = slabProfit,
            grossProfit = grossProfit,
            operatingExpenses = expenseItems,
            totalOperatingExpenses = totalExpenses,
            netProfit = netProfit,
            pendingRateBlocksCount = pendingBlocks.size,
            pendingRateBlockNumbers = pendingBlocks.map { it.blockNumber },
            hasProvisionalCosts = hasProvisionalCosts
        )
    }

    suspend fun getBalanceSheet(): BalanceSheetReport {
        val lines = db.journalDao().getAllLines().first()
        val allAccounts = db.accountDao().getAllAccounts().first().associateBy { it.id }

        val assetItems = mutableListOf<NamedAmountItem>()
        val liabilityItems = mutableListOf<NamedAmountItem>()
        val equityItems = mutableListOf<NamedAmountItem>()

        val balances = mutableMapOf<String, Double>()
        for (l in lines) {
            val net = l.debit - l.credit
            balances[l.accountId] = (balances[l.accountId] ?: 0.0) + net
        }

        for (acc in allAccounts.values) {
            val net = balances[acc.id] ?: 0.0
            when (acc.category) {
                AccountCategory.ASSET.name -> {
                    val bal = net + acc.openingBalance
                    if (Math.abs(bal) > 0.01) {
                        assetItems.add(NamedAmountItem(acc.name, bal))
                    }
                }
                AccountCategory.LIABILITY.name -> {
                    val bal = -net + acc.openingBalance
                    if (Math.abs(bal) > 0.01) {
                        liabilityItems.add(NamedAmountItem(acc.name, bal))
                    }
                }
                AccountCategory.EQUITY.name -> {
                    val bal = -net + acc.openingBalance
                    if (Math.abs(bal) > 0.01) {
                        equityItems.add(NamedAmountItem(acc.name, bal))
                    }
                }
            }
        }

        // Unallocated cutting charges (acc_cogs_cutting) represent active WIP on blocks in cutting
        // until cutting completes and transfers cost into Finished Slab Inventory; not closed into P&L netProfit.
        val cuttingWipAcc = allAccounts["acc_cogs_cutting"]
        val cuttingWipBal = (balances["acc_cogs_cutting"] ?: 0.0) + (cuttingWipAcc?.openingBalance ?: 0.0)
        if (Math.abs(cuttingWipBal) > 0.01) {
            assetItems.add(NamedAmountItem("Cutting Work-in-Progress (Unallocated)", cuttingWipBal))
        }

        val pnl = getProfitAndLoss()
        val retainedEarnings = pnl.netProfit
        val totalAssets = assetItems.sumOf { it.amount }
        val totalLiabilities = liabilityItems.sumOf { it.amount }
        val totalEquity = equityItems.sumOf { it.amount } + retainedEarnings

        val blocks = db.inventoryDao().getAllRawBlocks().first()
        val slabs = db.inventoryDao().getAllFinishedSlabs().first()
        val pendingBlocks = blocks.filter { it.purchaseStatus == "PENDING_RATE" && it.cuttingStatus != "REVERSED" }
        val hasProvisionalValuation = pendingBlocks.any { b ->
            b.cuttingStatus == "RAW" ||
                    b.cuttingStatus == "PROCESSING" ||
                    b.cuttingStatus == "IN_CUTTING" ||
                    slabs.any { it.blockNumber.equals(b.blockNumber, ignoreCase = true) && it.availableSqft > 0.01 }
        }

        return BalanceSheetReport(
            currentAssets = assetItems,
            totalCurrentAssets = totalAssets,
            fixedAssets = emptyList(),
            totalAssets = totalAssets,
            currentLiabilities = liabilityItems,
            totalLiabilities = totalLiabilities,
            equityItems = equityItems,
            retainedEarnings = retainedEarnings,
            totalEquity = totalEquity,
            totalLiabilitiesAndEquity = totalLiabilities + totalEquity,
            pendingRateBlocksCount = pendingBlocks.size,
            pendingRateFreightTotal = pendingBlocks.sumOf { it.freightCost },
            pendingRateBlockNumbers = pendingBlocks.map { it.blockNumber },
            hasProvisionalValuation = hasProvisionalValuation
        )
    }

    suspend fun getTrialBalance(): List<TrialBalanceRow> {
        val lines = db.journalDao().getAllLines().first()
        val allAccounts = db.accountDao().getAllAccounts().first().associateBy { it.id }

        val debitMap = mutableMapOf<String, Double>()
        val creditMap = mutableMapOf<String, Double>()

        for (l in lines) {
            debitMap[l.accountId] = (debitMap[l.accountId] ?: 0.0) + l.debit
            creditMap[l.accountId] = (creditMap[l.accountId] ?: 0.0) + l.credit
        }

        val rows = mutableListOf<TrialBalanceRow>()
        val accountIds = (debitMap.keys + creditMap.keys + allAccounts.keys).distinct()
        var openingDebits = 0.0
        var openingCredits = 0.0

        for (accId in accountIds) {
            val acc = allAccounts[accId]
            var deb = debitMap[accId] ?: 0.0
            var cred = creditMap[accId] ?: 0.0
            val opening = acc?.openingBalance ?: 0.0
            if (kotlin.math.abs(opening) > 0.001 && acc != null) {
                val isDebitNormal = acc.category == AccountCategory.ASSET.name ||
                    acc.category == AccountCategory.EXPENSE.name ||
                    acc.category == AccountCategory.COGS.name
                if (isDebitNormal) {
                    if (opening >= 0) {
                        deb += opening
                        openingDebits += opening
                    } else {
                        cred += -opening
                        openingCredits += -opening
                    }
                } else {
                    if (opening >= 0) {
                        cred += opening
                        openingCredits += opening
                    } else {
                        deb += -opening
                        openingDebits += -opening
                    }
                }
            }
            if (deb > 0.001 || cred > 0.001) {
                rows.add(
                    TrialBalanceRow(
                        code = acc?.code ?: accId.take(8),
                        accountName = acc?.name ?: accId,
                        category = acc?.category ?: "OTHER",
                        debit = deb,
                        credit = cred
                    )
                )
            }
        }

        val openingDiff = openingDebits - openingCredits
        if (kotlin.math.abs(openingDiff) > 0.01) {
            rows.add(
                TrialBalanceRow(
                    code = "3999",
                    accountName = "Opening Balance Equity Offset",
                    category = AccountCategory.EQUITY.name,
                    debit = if (openingDiff < 0) -openingDiff else 0.0,
                    credit = if (openingDiff > 0) openingDiff else 0.0
                )
            )
        }

        return rows.sortedBy { it.code }
    }

    suspend fun getStoneBreakdown(): List<StoneColorBreakdown> {
        val blocks = db.inventoryDao().getAllRawBlocks().first().filter { it.cuttingStatus != "REVERSED" && it.purchaseStatus != "REVERSED" }
        val slabs = db.inventoryDao().getAllFinishedSlabs().first().filter { it.status != "REVERSED" }

        val canonicalNamesByNorm = mutableMapOf<String, String>()
        (blocks.map { it.stoneColor } + slabs.map { it.stoneColor }).forEach { raw ->
            val trimmed = raw.trim()
            if (trimmed.isNotEmpty()) {
                val norm = trimmed.lowercase(Locale.US)
                val existing = canonicalNamesByNorm[norm]
                if (existing == null || pickPreferredColorCasing(trimmed, existing)) {
                    canonicalNamesByNorm[norm] = trimmed
                }
            }
        }

        return canonicalNamesByNorm.entries.map { (normColor, displayColor) ->
            val colorBlocks = blocks.filter {
                it.stoneColor.trim().lowercase(Locale.US) == normColor && it.cuttingStatus == "RAW"
            }
            val colorSlabs = slabs.filter {
                it.stoneColor.trim().lowercase(Locale.US) == normColor
            }
            StoneColorBreakdown(
                color = displayColor,
                rawTons = colorBlocks.sumOf { it.weightTons },
                rawValue = colorBlocks.sumOf { it.totalLandedCost },
                slabSqft = colorSlabs.sumOf { it.availableSqft },
                slabValue = colorSlabs.sumOf { it.availableSqft * it.costPerSqft }
            )
        }
    }

    private fun pickPreferredColorCasing(candidate: String, current: String): Boolean {
        val candUpper = candidate.count { it.isUpperCase() }
        val currUpper = current.count { it.isUpperCase() }
        return if (candUpper != currUpper) candUpper > currUpper else candidate < current
    }

    suspend fun getMonthlyTrends(): List<MonthlyTrendItem> {
        val entries = db.journalDao().getAllJournalEntries().first().associateBy { it.id }
        val lines = db.journalDao().getAllLines().first()
        val txns = db.transactionDao().getAllTransactions().first()
        val allAccounts = db.accountDao().getAllAccounts().first().associateBy { it.id }

        val monthKeyFormat = SimpleDateFormat("yyyy-MM", Locale.US)
        val monthLabelFormat = SimpleDateFormat("MMM yyyy", Locale.US)

        data class Bucket(
            var sales: Double = 0.0,
            var purchases: Double = 0.0,
            var expenses: Double = 0.0,
            var otherIncome: Double = 0.0,
            var cogs: Double = 0.0
        )

        val buckets = sortedMapOf<String, Bucket>()

        for (line in lines) {
            val entryDate = entries[line.journalEntryId]?.date ?: continue
            val monthKey = monthKeyFormat.format(Date(entryDate))
            val bucket = buckets.getOrPut(monthKey) { Bucket() }
            when (line.accountId) {
                "acc_rev_sales", "acc_rev_raw_blocks" -> bucket.sales += (line.credit - line.debit)
                "acc_rev_other" -> bucket.otherIncome += (line.credit - line.debit)
                "acc_cogs_stone", "acc_cogs_raw_blocks" -> bucket.cogs += (line.debit - line.credit)
                else -> {
                    val acc = allAccounts[line.accountId]
                    if (line.accountId.startsWith("acc_exp_") || acc?.category == AccountCategory.EXPENSE.name) {
                        bucket.expenses += (line.debit - line.credit)
                    }
                }
            }
        }

        val activeFinalizedPurchases = txns.filter {
            !it.isReversed &&
                it.reversalOfTxnId.isNullOrBlank() &&
                !it.id.startsWith("REV-") &&
                it.type == TransactionType.PURCHASE.name &&
                it.purchaseStatus != "PENDING_RATE" &&
                it.purchaseStatus != "FINALIZED_LATER"
        }
        for (p in activeFinalizedPurchases) {
            val monthKey = if (p.dateString.length >= 7) p.dateString.take(7) else monthKeyFormat.format(Date(p.date))
            val bucket = buckets.getOrPut(monthKey) { Bucket() }
            bucket.purchases += p.amount
        }

        return buckets.entries.toList().takeLast(6).map { (monthKey, b) ->
            val label = try {
                val parsed = monthKeyFormat.parse(monthKey)
                if (parsed != null) monthLabelFormat.format(parsed) else monthKey
            } catch (_: Exception) {
                monthKey
            }
            val profit = b.sales + b.otherIncome - b.cogs - b.expenses
            MonthlyTrendItem(
                monthName = label,
                sales = b.sales.coerceAtLeast(0.0),
                purchases = b.purchases.coerceAtLeast(0.0),
                expenses = b.expenses.coerceAtLeast(0.0),
                netProfit = profit
            )
        }
    }

    suspend fun finalizeBlockPurchaseRate(
        blockNumber: String,
        perTonRate: Double,
        dateString: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
        notes: String = "Rate Finalized"
    ): Boolean {
        if (perTonRate <= 0.0) return false
        val finalized = db.withTransaction {
            val before = captureSyncSnapshot()
            val block = db.inventoryDao().getRawBlock(blockNumber)
                ?: db.inventoryDao().getRawBlock(blockNumber.trim().uppercase(Locale.US))
                ?: return@withTransaction false
            if (block.purchaseStatus != "PENDING_RATE" || block.cuttingStatus == "REVERSED") return@withTransaction false // Prevent duplicate finalization or finalization of reversed block
            if (block.weightTons <= 0.0) return@withTransaction false

            val deterministicTxnId = "TXN-FIN-${block.blockNumber}"
            if (db.transactionDao().getTransactionById(deterministicTxnId) != null) {
                return@withTransaction false // Prevent duplicate posting
            }

            val blockPurchaseAmount = block.weightTons * perTonRate
            val totalLandedCost = blockPurchaseAmount + block.freightCost

            val parsedDate = try {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateString)?.time ?: System.currentTimeMillis()
            } catch (e: Exception) {
                System.currentTimeMillis()
            }

            // Post purchase transaction & supplier payable ONLY for stone purchase amount (freight was already recorded)
            val txn = TransactionEntity(
                id = deterministicTxnId,
                date = parsedDate,
                dateString = dateString,
                type = TransactionType.PURCHASE.name,
                partyName = block.supplierName,
                description = "Finalized Purchase Rate for Block #${block.blockNumber} @ Rs. ${String.format(Locale.US, "%,.0f", perTonRate)}/Ton",
                amount = blockPurchaseAmount,
                paymentMethod = "Credit",
                stoneColor = block.stoneColor,
                blockNumber = block.blockNumber,
                weightTons = block.weightTons,
                ratePerTon = perTonRate,
                freightAmount = 0.0,
                notes = notes.takeIf { it.isNotBlank() },
                purchaseStatus = "FINALIZED",
                paymentStatus = "UNPAID"
            )

            accountingEngine.postTransaction(txn)

            val slabs = db.inventoryDao().getSlabsByBlock(block.blockNumber)
            val totalCuttingCost = block.cuttingCost
            val newTotalProductionCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) {
                totalLandedCost + totalCuttingCost
            } else {
                block.totalProductionCost
            }
            val hasExpensedFreight = accountingEngine.hasLinkedFreightExpenseTxn(block.blockNumber)
            val capitalizedProdCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) {
                (if (hasExpensedFreight) blockPurchaseAmount else totalLandedCost) + totalCuttingCost
            } else {
                0.0
            }
            val totalProducedSqft = slabs.sumOf { it.totalSqft }
            val newCostPerSqft = if (totalProducedSqft > 0.0) capitalizedProdCost / totalProducedSqft else block.costPerSqft

            val updatedBlock = block.copy(
                ratePerTon = perTonRate,
                purchaseCost = blockPurchaseAmount,
                freightCost = block.freightCost,
                totalLandedCost = totalLandedCost,
                totalProductionCost = newTotalProductionCost,
                costPerSqft = newCostPerSqft,
                purchaseStatus = "FINALIZED"
            )
            db.inventoryDao().insertRawBlock(updatedBlock)

            if (slabs.isNotEmpty()) {
                for (slab in slabs) {
                    db.inventoryDao().insertFinishedSlab(slab.copy(costPerSqft = newCostPerSqft))
                }

                // Since cutting completion already moved pre-finalization block landed cost out of Raw Block Inventory
                // into Finished Slab Inventory, reclassify the newly finalized blockPurchaseAmount out of Raw Block Inventory
                // proportionally between unsold slabs (Finished Slab Inventory) and already-sold slabs (COGS).
                val totalSoldSqft = slabs.sumOf { it.soldSqft }
                val soldPortion = if (totalProducedSqft > 0.0) {
                    (blockPurchaseAmount * (totalSoldSqft / totalProducedSqft)).coerceIn(0.0, blockPurchaseAmount)
                } else 0.0
                val unsoldPortion = (blockPurchaseAmount - soldPortion).coerceAtLeast(0.0)

                val allocJeId = "JE-FIN-ALLOC-${block.blockNumber}"
                val allocLines = mutableListOf<com.example.data.model.JournalLineEntity>()
                allocLines.add(
                    com.example.data.model.JournalLineEntity(
                        journalEntryId = allocJeId,
                        accountId = "acc_inv_raw_blocks",
                        accountName = "Raw Block Inventory",
                        debit = 0.0,
                        credit = blockPurchaseAmount,
                        description = "Allocate finalized rate cost of Block #${block.blockNumber} from raw stock to produced slabs"
                    )
                )
                if (unsoldPortion > 0.001) {
                    allocLines.add(
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = allocJeId,
                            accountId = "acc_inv_finished_slabs",
                            accountName = "Finished Slab Inventory",
                            debit = unsoldPortion,
                            credit = 0.0,
                            description = "Allocate finalized stone cost to remaining unsold slabs of Block #${block.blockNumber}"
                        )
                    )
                }
                if (soldPortion > 0.001) {
                    allocLines.add(
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = allocJeId,
                            accountId = "acc_cogs_stone",
                            accountName = "Finished Slab Cost of Goods Sold",
                            debit = soldPortion,
                            credit = 0.0,
                            description = "Cost adjustment for already sold slabs of Block #${block.blockNumber} on rate finalization"
                        )
                    )
                }
                db.journalDao().insertJournalEntry(
                    com.example.data.model.JournalEntryEntity(
                        id = allocJeId,
                        transactionId = deterministicTxnId,
                        date = parsedDate,
                        reference = block.blockNumber,
                        description = "Slab cost allocation upon finalizing rate for Block #${block.blockNumber}"
                    )
                )
                db.journalDao().insertJournalLines(allocLines)
            } else if (block.cuttingStatus == "SOLD_RAW") {
                val allocJeId = "JE-FIN-ALLOC-${block.blockNumber}"
                db.journalDao().insertJournalEntry(
                    com.example.data.model.JournalEntryEntity(
                        id = allocJeId,
                        transactionId = deterministicTxnId,
                        date = parsedDate,
                        reference = block.blockNumber,
                        description = "Raw block COGS allocation upon finalizing rate for Block #${block.blockNumber}"
                    )
                )
                db.journalDao().insertJournalLines(
                    listOf(
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = allocJeId,
                            accountId = "acc_cogs_raw_blocks",
                            accountName = "Raw Block Cost of Goods Sold",
                            debit = blockPurchaseAmount,
                            credit = 0.0,
                            description = "Finalized COGS for sold raw Block #${block.blockNumber}"
                        ),
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = allocJeId,
                            accountId = "acc_inv_raw_blocks",
                            accountName = "Raw Block Inventory",
                            debit = 0.0,
                            credit = blockPurchaseAmount,
                            description = "Clear raw inventory for sold raw Block #${block.blockNumber}"
                        )
                    )
                )
            }

            val allTxns = db.transactionDao().getAllTransactionsSync()
            for (t in allTxns) {
                if (!t.isReversed && t.type == TransactionType.PURCHASE.name &&
                    t.blockNumber?.trim().equals(block.blockNumber.trim(), ignoreCase = true) &&
                    t.purchaseStatus == "PENDING_RATE"
                ) {
                    db.transactionDao().updateTransaction(t.copy(purchaseStatus = "FINALIZED_LATER"))
                }
            }

            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "BLOCK_RATE_FINALIZED",
                    details = "Finalized rate for block #${block.blockNumber} at Rs. $perTonRate/Ton. Stone Purchase: Rs. $blockPurchaseAmount. Total Landed Cost: Rs. $totalLandedCost"
                )
            )
            enqueueSyncDiffs(before)
            true
        }
        if (finalized) triggerOutboundSync()
        return finalized
    }

    suspend fun reviseBlockPurchaseRate(
        blockNumber: String,
        newRate: Double,
        reason: String,
        dateString: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    ): Boolean {
        if (newRate <= 0.0) return false
        val revised = db.withTransaction {
            val before = captureSyncSnapshot()
            val block = db.inventoryDao().getRawBlock(blockNumber)
                ?: db.inventoryDao().getRawBlock(blockNumber.trim().uppercase(Locale.US))
                ?: return@withTransaction false
            if (block.purchaseStatus == "PENDING_RATE" || block.purchaseStatus == "REVERSED" || block.cuttingStatus == "REVERSED") return@withTransaction false
            val oldRate = block.ratePerTon
            if (kotlin.math.abs(oldRate - newRate) < 0.001) return@withTransaction true

            val rateDiff = newRate - oldRate
            val amountDiff = block.weightTons * rateDiff
            val absDiff = kotlin.math.abs(amountDiff)
            val newPurchaseAmount = block.weightTons * newRate
            val newLandedCost = newPurchaseAmount + block.freightCost

            val randomSuffix = (100..999).random()
            val parsedDate = try {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateString)?.time ?: System.currentTimeMillis()
            } catch (e: Exception) {
                System.currentTimeMillis()
            }

            val supplierAcc = accountingEngine.getOrCreateAccountForParty(
                block.supplierName.ifBlank { "Supplier" },
                isCustomer = false
            )
            val revTxnId = "TXN-REV-${block.blockNumber}-${System.currentTimeMillis().toString().takeLast(5)}-$randomSuffix"
            val revDesc = "Rate Revision for Block #${block.blockNumber}: Rs. $oldRate -> Rs. $newRate (${reason.ifBlank { "Correction" }})"

            val revTxn = TransactionEntity(
                id = revTxnId,
                date = parsedDate,
                dateString = dateString,
                type = TransactionType.STOCK_ADJUSTMENT.name,
                partyName = block.supplierName,
                description = revDesc,
                amount = absDiff,
                paymentMethod = "Credit",
                stoneColor = block.stoneColor,
                blockNumber = block.blockNumber,
                weightTons = block.weightTons,
                ratePerTon = newRate,
                freightAmount = 0.0,
                notes = reason.takeIf { it.isNotBlank() },
                purchaseStatus = "REVISED",
                paymentStatus = "UNPAID"
            )
            db.transactionDao().insertTransaction(revTxn)

            val jeId = "JE-$revTxnId"
            val slabs = db.inventoryDao().getSlabsByBlock(block.blockNumber)
            val totalCuttingCost = block.cuttingCost
            val newTotalProductionCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) {
                newLandedCost + totalCuttingCost
            } else {
                block.totalProductionCost
            }
            val hasExpensedFreight = accountingEngine.hasLinkedFreightExpenseTxn(block.blockNumber)
            val capitalizedProdCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) {
                (if (hasExpensedFreight) newPurchaseAmount else newLandedCost) + totalCuttingCost
            } else {
                0.0
            }
            val totalProducedSqft = slabs.sumOf { it.totalSqft }
            val newCostPerSqft = if (totalProducedSqft > 0.0) capitalizedProdCost / totalProducedSqft else block.costPerSqft

            val journalLines = mutableListOf<com.example.data.model.JournalLineEntity>()
            val isIncrease = amountDiff > 0.0

            // Supplier Payable leg
            journalLines.add(
                com.example.data.model.JournalLineEntity(
                    journalEntryId = jeId,
                    accountId = supplierAcc.id,
                    accountName = supplierAcc.name,
                    debit = if (isIncrease) 0.0 else absDiff,
                    credit = if (isIncrease) absDiff else 0.0,
                    description = revDesc
                )
            )

            if (slabs.isNotEmpty() && totalProducedSqft > 0.0) {
                for (slab in slabs) {
                    db.inventoryDao().insertFinishedSlab(slab.copy(costPerSqft = newCostPerSqft))
                }
                val totalSoldSqft = slabs.sumOf { it.soldSqft }
                val soldPortion = (absDiff * (totalSoldSqft / totalProducedSqft)).coerceIn(0.0, absDiff)
                val unsoldPortion = (absDiff - soldPortion).coerceAtLeast(0.0)
                if (unsoldPortion > 0.001) {
                    journalLines.add(
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_inv_finished_slabs",
                            accountName = "Finished Slab Inventory",
                            debit = if (isIncrease) unsoldPortion else 0.0,
                            credit = if (isIncrease) 0.0 else unsoldPortion,
                            description = "Slab inventory rate revision for Block #${block.blockNumber}"
                        )
                    )
                }
                if (soldPortion > 0.001) {
                    journalLines.add(
                        com.example.data.model.JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_cogs_stone",
                            accountName = "Finished Slab Cost of Goods Sold",
                            debit = if (isIncrease) soldPortion else 0.0,
                            credit = if (isIncrease) 0.0 else soldPortion,
                            description = "Sold slab COGS revision for Block #${block.blockNumber}"
                        )
                    )
                }
            } else {
                val targetAccId = if (block.cuttingStatus == "SOLD_RAW") "acc_cogs_raw_blocks" else "acc_inv_raw_blocks"
                val targetAccName = if (block.cuttingStatus == "SOLD_RAW") "Raw Block Cost of Goods Sold" else "Raw Block Inventory"
                journalLines.add(
                    com.example.data.model.JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = targetAccId,
                        accountName = targetAccName,
                        debit = if (isIncrease) absDiff else 0.0,
                        credit = if (isIncrease) 0.0 else absDiff,
                        description = revDesc
                    )
                )
            }

            db.journalDao().insertJournalEntry(
                com.example.data.model.JournalEntryEntity(
                    id = jeId,
                    transactionId = revTxnId,
                    date = parsedDate,
                    reference = block.blockNumber,
                    description = revDesc
                )
            )
            db.journalDao().insertJournalLines(journalLines)

            val escapedReason = reason.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ").replace("\r", "")
            val auditEntry = "{\"date\":\"$dateString\",\"oldRate\":$oldRate,\"newRate\":$newRate,\"reason\":\"$escapedReason\"}"
            val existingHistory = block.auditHistoryJson.trim().removeSuffix("]").let { if (it == "[" || it.isBlank()) "[" else "$it," }
            val newHistory = "$existingHistory$auditEntry]"

            val updatedBlock = block.copy(
                ratePerTon = newRate,
                purchaseCost = newPurchaseAmount,
                freightCost = block.freightCost,
                totalLandedCost = newLandedCost,
                totalProductionCost = newTotalProductionCost,
                costPerSqft = newCostPerSqft,
                purchaseStatus = "REVISED",
                auditHistoryJson = newHistory
            )
            db.inventoryDao().insertRawBlock(updatedBlock)

            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "BLOCK_RATE_REVISED",
                    details = "Revised rate for block #${block.blockNumber} from $oldRate to $newRate. Reason: $reason"
                )
            )
            enqueueSyncDiffs(before)
            true
        }
        if (revised) triggerOutboundSync()
        return revised
    }

    suspend fun editRawBlockWeightAndFreight(
        blockNumber: String,
        newWeightTons: Double,
        newFreightCost: Double,
        reason: String,
        dateString: String = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())
    ): Boolean {
        if (!newWeightTons.isFinite() || !newFreightCost.isFinite() || newWeightTons <= 0.0 || newFreightCost < 0.0) {
            return false
        }
        val edited = db.withTransaction {
            val before = captureSyncSnapshot()
            val trimmedNum = blockNumber.trim()
            val block = db.inventoryDao().getRawBlock(trimmedNum)
                ?: db.inventoryDao().getRawBlock(trimmedNum.uppercase(Locale.US))
                ?: db.inventoryDao().getAllRawBlocksSync().firstOrNull {
                    it.blockNumber.trim().equals(trimmedNum, ignoreCase = true)
                }
                ?: return@withTransaction false

            val normCs = block.cuttingStatus.trim().uppercase(Locale.US)
            val normPs = block.purchaseStatus.trim().uppercase(Locale.US)
            if (normCs == "SLICED" || normCs == "SOLD_RAW" || normCs == "REVERSED" || normPs == "REVERSED") {
                return@withTransaction false
            }

            val oldWeight = block.weightTons
            val oldFreight = block.freightCost
            val rate = block.ratePerTon
            val isPendingRate = normPs == "PENDING_RATE"
            val oldPurchaseAmount = if (isPendingRate) 0.0 else block.purchaseCost
            val oldLandedCost = block.totalLandedCost

            val actualNewPurchaseAmount = if (isPendingRate) 0.0 else newWeightTons * rate
            val newLandedCost = actualNewPurchaseAmount + newFreightCost

            val weightDiff = newWeightTons - oldWeight
            val stoneAmountDiff = actualNewPurchaseAmount - oldPurchaseAmount
            val freightDiff = newFreightCost - oldFreight
            val landedCostDiff = newLandedCost - oldLandedCost

            if (kotlin.math.abs(weightDiff) < 0.0001 && kotlin.math.abs(freightDiff) < 0.01) {
                return@withTransaction true
            }

            val randomSuffix = (100..999).random()
            val parsedDate = try {
                SimpleDateFormat("yyyy-MM-dd", Locale.US).parse(dateString)?.time ?: System.currentTimeMillis()
            } catch (_: Exception) {
                System.currentTimeMillis()
            }

            val normalizedBlockNum = block.blockNumber.trim().uppercase(Locale.US)
            val allTxns = db.transactionDao().getAllTransactionsSync()
            val blockTxns = allTxns.filter {
                !it.isReversed &&
                    it.reversalOfTxnId.isNullOrBlank() &&
                    !it.id.startsWith("REV-") &&
                    it.blockNumber?.trim()?.uppercase(Locale.US) == normalizedBlockNum
            }

            val linkedFreightTxnId = "TXN-FRT-$normalizedBlockNum"
            val existingFreightTxn = blockTxns.firstOrNull { it.id == linkedFreightTxnId }
                ?: blockTxns.firstOrNull { it.type == TransactionType.FREIGHT.name && !it.parentInvoiceId.isNullOrBlank() }
            val useExpensedFreightMode = isPendingRate ||
                existingFreightTxn != null ||
                accountingEngine.hasLinkedFreightExpenseTxn(block.blockNumber)

            val finTxn = blockTxns.firstOrNull {
                it.id == "TXN-FIN-$normalizedBlockNum" ||
                    (it.type == TransactionType.PURCHASE.name && it.id.startsWith("TXN-FIN-"))
            }
            val origPurchaseTxn = blockTxns.firstOrNull {
                it.type == TransactionType.PURCHASE.name && !it.id.startsWith("TXN-FIN-")
            }

            val supplierAcc = accountingEngine.getOrCreateAccountForParty(
                block.supplierName.ifBlank { "Supplier" },
                isCustomer = false
            )
            val editTxnId = "TXN-EDIT-${normalizedBlockNum}-${System.currentTimeMillis().toString().takeLast(5)}-$randomSuffix"
            val editDesc = "Weight & Freight Edit for Block #${block.blockNumber}: Wt ${String.format(Locale.US, "%.2f", oldWeight)} -> ${String.format(Locale.US, "%.2f", newWeightTons)}t, Frt Rs. ${String.format(Locale.US, "%,.0f", oldFreight)} -> Rs. ${String.format(Locale.US, "%,.0f", newFreightCost)} (${reason.ifBlank { "Adjustment" }})"
            val jeId = "JE-$editTxnId"

            val journalLines = mutableListOf<JournalLineEntity>()

            // 1. Stone Supplier Payable adjustment (freight must NEVER be added to stone supplier payable)
            if (kotlin.math.abs(stoneAmountDiff) > 0.001) {
                val isStoneIncrease = stoneAmountDiff > 0.0
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = supplierAcc.id,
                        accountName = supplierAcc.name,
                        debit = if (isStoneIncrease) 0.0 else kotlin.math.abs(stoneAmountDiff),
                        credit = if (isStoneIncrease) kotlin.math.abs(stoneAmountDiff) else 0.0,
                        description = "Stone Payable adjustment for Block #${block.blockNumber} weight edit (Excl. Freight)"
                    )
                )
            }

            // 2. Freight Ledger / Expense & Settlement adjustment
            var directCashFreightDelta = 0.0
            val defaultCashAccId = origPurchaseTxn?.targetCashAccountId?.takeIf { it.isNotBlank() }
                ?: existingFreightTxn?.cashAccountId?.takeIf { it.isNotBlank() }
                ?: origPurchaseTxn?.cashAccountId?.takeIf { it.isNotBlank() }
                ?: "acc_cash_muhammad"
            val defaultCashAccName = db.accountDao().getAccountById(defaultCashAccId)?.name ?: "Cash/Bank Account"

            if (kotlin.math.abs(freightDiff) > 0.001) {
                val absFreight = kotlin.math.abs(freightDiff)
                if (useExpensedFreightMode) {
                    val isFreightIncrease = freightDiff > 0.0
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_exp_freight",
                            accountName = "Freight & Transportation Expense",
                            debit = if (isFreightIncrease) absFreight else 0.0,
                            credit = if (isFreightIncrease) 0.0 else absFreight,
                            description = "Freight Expense adjustment for Block #${block.blockNumber}"
                        )
                    )
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = defaultCashAccId,
                            accountName = defaultCashAccName,
                            debit = if (isFreightIncrease) 0.0 else absFreight,
                            credit = if (isFreightIncrease) absFreight else 0.0,
                            description = "Freight cash adjustment for Block #${block.blockNumber}"
                        )
                    )
                } else {
                    val origLines = origPurchaseTxn?.let { db.journalDao().getLinesByEntryId("JE-${it.id}") }.orEmpty()
                    val origFreightPayable = origLines
                        .filter { it.accountId == "acc_freight_payable" }
                        .sumOf { it.credit - it.debit }
                    val hasOrigFreightPayable = origFreightPayable > 0.01

                    if (!hasOrigFreightPayable) {
                        // Immediate freight policy: adjust Cash/Bank directly, never create Freight Payable
                        if (freightDiff > 0.0) {
                            directCashFreightDelta = freightDiff
                            journalLines.add(
                                JournalLineEntity(
                                    journalEntryId = jeId,
                                    accountId = defaultCashAccId,
                                    accountName = defaultCashAccName,
                                    debit = 0.0,
                                    credit = freightDiff,
                                    description = "Additional freight paid from $defaultCashAccName for Block #${block.blockNumber}"
                                )
                            )
                        } else {
                            directCashFreightDelta = -absFreight
                            journalLines.add(
                                JournalLineEntity(
                                    journalEntryId = jeId,
                                    accountId = defaultCashAccId,
                                    accountName = defaultCashAccName,
                                    debit = absFreight,
                                    credit = 0.0,
                                    description = "Freight cash reduction refund/adjustment for Block #${block.blockNumber}"
                                )
                            )
                        }
                    } else {
                        // Legacy historical block that already had acc_freight_payable on file
                        val freightPayableAcc = db.accountDao().getAccountById("acc_freight_payable") ?: AccountEntity(
                            id = "acc_freight_payable",
                            code = "2150",
                            name = "Freight & Transport Payable",
                            category = AccountCategory.LIABILITY.name,
                            subCategory = AccountSubCategory.PAYABLE.name,
                            partyType = "FREIGHT_VENDOR",
                            isSystem = false,
                            isActive = true
                        ).also { db.accountDao().insertAccount(it) }

                        if (freightDiff > 0.0) {
                            journalLines.add(
                                JournalLineEntity(
                                    journalEntryId = jeId,
                                    accountId = freightPayableAcc.id,
                                    accountName = freightPayableAcc.name,
                                    debit = 0.0,
                                    credit = freightDiff,
                                    description = "Freight Payable increase for Block #${block.blockNumber} (Excl. Stone Supplier)"
                                )
                            )
                        } else {
                            val currentTotalFreightPayable = db.journalDao().getAllJournalLinesSync()
                                .filter { it.accountId == "acc_freight_payable" }
                                .sumOf { it.credit - it.debit }
                                .coerceAtLeast(0.0)

                            if (currentTotalFreightPayable >= absFreight - 0.01) {
                                journalLines.add(
                                    JournalLineEntity(
                                        journalEntryId = jeId,
                                        accountId = freightPayableAcc.id,
                                        accountName = freightPayableAcc.name,
                                        debit = absFreight,
                                        credit = 0.0,
                                        description = "Freight Payable reduction for Block #${block.blockNumber}"
                                    )
                                )
                            } else {
                                if (currentTotalFreightPayable > 0.01) {
                                    journalLines.add(
                                        JournalLineEntity(
                                            journalEntryId = jeId,
                                            accountId = freightPayableAcc.id,
                                            accountName = freightPayableAcc.name,
                                            debit = currentTotalFreightPayable,
                                            credit = 0.0,
                                            description = "Freight Payable reduction for Block #${block.blockNumber}"
                                        )
                                    )
                                }
                                val cashRefund = (absFreight - currentTotalFreightPayable).coerceAtLeast(0.0)
                                if (cashRefund > 0.001) {
                                    directCashFreightDelta = -cashRefund
                                    journalLines.add(
                                        JournalLineEntity(
                                            journalEntryId = jeId,
                                            accountId = defaultCashAccId,
                                            accountName = defaultCashAccName,
                                            debit = cashRefund,
                                            credit = 0.0,
                                            description = "Freight cash adjustment for Block #${block.blockNumber}"
                                        )
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // 3. Active Cutting Records & Cutting WIP / Cutter Payable adjustments
            val activeCuttingRecords = db.inventoryDao().getAllCuttingRecordsSync().filter {
                it.blockNumber.trim().equals(normalizedBlockNum, ignoreCase = true) &&
                    !it.status.equals("REVERSED", ignoreCase = true) &&
                    !it.status.equals("COMPLETED", ignoreCase = true)
            }
            var totalCuttingCostDiff = 0.0
            if (activeCuttingRecords.isNotEmpty() && kotlin.math.abs(weightDiff) > 0.0001) {
                for (cr in activeCuttingRecords) {
                    val newDispatchWeight = if ((oldWeight > 0.0 && kotlin.math.abs(cr.dispatchWeightTons - oldWeight) < 0.01) || cr.dispatchWeightTons <= 0.0) {
                        newWeightTons
                    } else {
                        (cr.dispatchWeightTons + weightDiff).coerceAtLeast(0.01)
                    }
                    val addtl = cr.bladeCharges + cr.laborCharges + cr.loadingUnloadingCharges + cr.transportCharges
                    val newCutterCharges = newDispatchWeight * cr.cuttingRatePerTon
                    val newCrTotalCost = newCutterCharges + addtl
                    val crDiff = newCrTotalCost - cr.totalCuttingCost
                    totalCuttingCostDiff += crDiff

                    val clampedPaid = cr.paidAmount.coerceAtMost(newCrTotalCost)
                    db.inventoryDao().updateCuttingRecord(
                        cr.copy(
                            dispatchWeightTons = newDispatchWeight,
                            cutterCharges = newCutterCharges,
                            totalCuttingCost = newCrTotalCost,
                            paidAmount = clampedPaid
                        )
                    )

                    val linkedCuttingTxn = db.transactionDao().getTransactionById("TXN-${cr.id}")
                    if (linkedCuttingTxn != null && !linkedCuttingTxn.isReversed) {
                        val txnPaid = (linkedCuttingTxn.paidAmount ?: 0.0).coerceAtMost(newCrTotalCost)
                        val cutPayStatus = when {
                            newCrTotalCost <= 0.0 -> "PAID"
                            txnPaid >= newCrTotalCost - 0.01 -> "PAID"
                            txnPaid > 0.01 -> "PARTIALLY_PAID"
                            else -> "UNPAID"
                        }
                        db.transactionDao().updateTransaction(
                            linkedCuttingTxn.copy(
                                amount = newCrTotalCost,
                                weightTons = newDispatchWeight,
                                paidAmount = txnPaid,
                                paymentStatus = cutPayStatus
                            )
                        )
                    }

                    if (kotlin.math.abs(crDiff) > 0.001) {
                        val cutterAcc = accountingEngine.getOrCreateCutterAccount(cr.cutterName.ifBlank { "Cutting Company" })
                        val isCutIncrease = crDiff > 0.0
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = jeId,
                                accountId = cutterAcc.id,
                                accountName = cutterAcc.name,
                                debit = if (isCutIncrease) 0.0 else kotlin.math.abs(crDiff),
                                credit = if (isCutIncrease) kotlin.math.abs(crDiff) else 0.0,
                                description = "Cutter Payable weight adjustment for Block #${block.blockNumber}"
                            )
                        )
                    }
                }
            }
            val newBlockCuttingCost = (block.cuttingCost + totalCuttingCostDiff).coerceAtLeast(0.0)

            // 4. Inventory / Cutting WIP / Finished Slab Cost Valuation & COGS adjustment
            val slabs = db.inventoryDao().getSlabsByBlock(block.blockNumber)
            val newTotalProductionCost = if (newBlockCuttingCost > 0.0 || slabs.isNotEmpty()) {
                newLandedCost + newBlockCuttingCost
            } else {
                block.totalProductionCost
            }
            val capitalizedProdCost = if (newBlockCuttingCost > 0.0 || slabs.isNotEmpty()) {
                (if (useExpensedFreightMode) actualNewPurchaseAmount else newLandedCost) + newBlockCuttingCost
            } else {
                0.0
            }
            val totalProducedSqft = slabs.sumOf { it.totalSqft }
            val newCostPerSqft = if (totalProducedSqft > 0.0) capitalizedProdCost / totalProducedSqft else block.costPerSqft

            val capitalizedLandedDelta = if (useExpensedFreightMode) stoneAmountDiff else landedCostDiff
            if (slabs.isNotEmpty() && totalProducedSqft > 0.0) {
                for (slab in slabs) {
                    db.inventoryDao().insertFinishedSlab(slab.copy(costPerSqft = newCostPerSqft))
                }
                val totalSlabDelta = capitalizedLandedDelta + totalCuttingCostDiff
                if (kotlin.math.abs(totalSlabDelta) > 0.001) {
                    val totalSoldSqft = slabs.sumOf { it.soldSqft }
                    val soldRatio = (totalSoldSqft / totalProducedSqft).coerceIn(0.0, 1.0)
                    val soldPortion = totalSlabDelta * soldRatio
                    val unsoldPortion = totalSlabDelta - soldPortion

                    if (kotlin.math.abs(unsoldPortion) > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = jeId,
                                accountId = "acc_inv_finished_slabs",
                                accountName = "Finished Slab Inventory",
                                debit = if (unsoldPortion > 0.0) unsoldPortion else 0.0,
                                credit = if (unsoldPortion < 0.0) kotlin.math.abs(unsoldPortion) else 0.0,
                                description = "Slab inventory valuation adjustment for Block #${block.blockNumber}"
                            )
                        )
                    }
                    if (kotlin.math.abs(soldPortion) > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = jeId,
                                accountId = "acc_cogs_stone",
                                accountName = "Finished Slab Cost of Goods Sold",
                                debit = if (soldPortion > 0.0) soldPortion else 0.0,
                                credit = if (soldPortion < 0.0) kotlin.math.abs(soldPortion) else 0.0,
                                description = "Sold slab COGS adjustment for Block #${block.blockNumber}"
                            )
                        )
                    }
                }
            } else {
                if (kotlin.math.abs(capitalizedLandedDelta) > 0.001) {
                    val isInvIncrease = capitalizedLandedDelta > 0.0
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_inv_raw_blocks",
                            accountName = "Raw Block Inventory",
                            debit = if (isInvIncrease) kotlin.math.abs(capitalizedLandedDelta) else 0.0,
                            credit = if (isInvIncrease) 0.0 else kotlin.math.abs(capitalizedLandedDelta),
                            description = "Raw Block Inventory weight/freight adjustment for Block #${block.blockNumber}"
                        )
                    )
                }
                if (kotlin.math.abs(totalCuttingCostDiff) > 0.001) {
                    val isWipIncrease = totalCuttingCostDiff > 0.0
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_cogs_cutting",
                            accountName = "Cutting & Processing Cost",
                            debit = if (isWipIncrease) kotlin.math.abs(totalCuttingCostDiff) else 0.0,
                            credit = if (isWipIncrease) 0.0 else kotlin.math.abs(totalCuttingCostDiff),
                            description = "Cutting WIP valuation adjustment for Block #${block.blockNumber}"
                        )
                    )
                }
            }

            // 5. Update original Purchase & linked Freight Transactions so they reflect updated weight & freight
            if (isPendingRate) {
                origPurchaseTxn?.let { orig ->
                    db.transactionDao().updateTransaction(
                        orig.copy(
                            weightTons = newWeightTons,
                            freightAmount = newFreightCost,
                            amount = newFreightCost,
                            paidAmount = newFreightCost,
                            paymentStatus = if (newFreightCost > 0.0) "PAID" else "UNPAID"
                        )
                    )
                }
            } else if (finTxn != null) {
                val origFinPaid = (finTxn.paidAmount ?: 0.0).coerceAtMost(actualNewPurchaseAmount)
                val finPayStatus = when {
                    actualNewPurchaseAmount <= 0.0 -> "PAID"
                    origFinPaid >= actualNewPurchaseAmount - 0.01 -> "PAID"
                    origFinPaid > 0.01 -> "PARTIALLY_PAID"
                    else -> "UNPAID"
                }
                db.transactionDao().updateTransaction(
                    finTxn.copy(
                        weightTons = newWeightTons,
                        amount = actualNewPurchaseAmount,
                        paidAmount = origFinPaid,
                        paymentStatus = finPayStatus,
                        purchaseStatus = "REVISED"
                    )
                )
                origPurchaseTxn?.let { origPending ->
                    db.transactionDao().updateTransaction(
                        origPending.copy(
                            weightTons = newWeightTons,
                            freightAmount = newFreightCost,
                            amount = newFreightCost,
                            paidAmount = newFreightCost,
                            paymentStatus = if (newFreightCost > 0.0) "PAID" else "UNPAID"
                        )
                    )
                }
            } else if (origPurchaseTxn != null) {
                val origPaid = origPurchaseTxn.paidAmount ?: 0.0
                val adjustedPaid = (origPaid + directCashFreightDelta).coerceIn(0.0, newLandedCost)
                val payStatus = when {
                    newLandedCost <= 0.0 -> "PAID"
                    adjustedPaid >= newLandedCost - 0.01 -> "PAID"
                    adjustedPaid > 0.01 -> "PARTIALLY_PAID"
                    else -> "UNPAID"
                }
                db.transactionDao().updateTransaction(
                    origPurchaseTxn.copy(
                        weightTons = newWeightTons,
                        freightAmount = newFreightCost,
                        amount = newLandedCost,
                        paidAmount = adjustedPaid,
                        paymentStatus = payStatus,
                        purchaseStatus = "REVISED"
                    )
                )
            }

            if (useExpensedFreightMode) {
                if (existingFreightTxn != null) {
                    db.transactionDao().updateTransaction(
                        existingFreightTxn.copy(
                            weightTons = newWeightTons,
                            amount = newFreightCost,
                            freightAmount = newFreightCost,
                            paidAmount = newFreightCost,
                            paymentStatus = if (newFreightCost > 0.0) "PAID" else "UNPAID"
                        )
                    )
                } else if (newFreightCost > 0.0) {
                    db.transactionDao().insertTransaction(
                        TransactionEntity(
                            id = linkedFreightTxnId,
                            date = origPurchaseTxn?.date ?: block.purchaseDate,
                            dateString = origPurchaseTxn?.dateString ?: block.purchaseDateString,
                            type = TransactionType.FREIGHT.name,
                            partyName = block.supplierName,
                            description = "Freight Paid for Pending Block #$normalizedBlockNum",
                            amount = newFreightCost,
                            paymentMethod = "Cash",
                            cashAccountId = defaultCashAccId,
                            stoneColor = block.stoneColor,
                            blockNumber = normalizedBlockNum,
                            vehicleNumber = block.vehicleNumber,
                            weightTons = newWeightTons,
                            freightAmount = newFreightCost,
                            paidAmount = newFreightCost,
                            parentInvoiceId = origPurchaseTxn?.id,
                            paymentStatus = "PAID",
                            purchaseStatus = "FINALIZED"
                        )
                    )
                }
            }

            // 6. Insert history-preserving STOCK_ADJUSTMENT transaction + balanced journal entry (only when journal lines exist)
            val editTxn = TransactionEntity(
                id = editTxnId,
                date = parsedDate,
                dateString = dateString,
                type = TransactionType.STOCK_ADJUSTMENT.name,
                partyName = block.supplierName,
                description = editDesc,
                amount = kotlin.math.abs(landedCostDiff),
                paymentMethod = "Credit",
                stoneColor = block.stoneColor,
                blockNumber = block.blockNumber,
                weightTons = newWeightTons,
                ratePerTon = rate,
                freightAmount = newFreightCost,
                paidAmount = 0.0,
                notes = reason.takeIf { it.isNotBlank() },
                purchaseStatus = "REVISED",
                paymentStatus = if (kotlin.math.abs(landedCostDiff) < 0.01) "PAID" else "UNPAID"
            )
            db.transactionDao().insertTransaction(editTxn)

            if (journalLines.isNotEmpty()) {
                val totalDebit = journalLines.sumOf { it.debit }
                val totalCredit = journalLines.sumOf { it.credit }
                val imbalance = totalDebit - totalCredit
                if (kotlin.math.abs(imbalance) >= 0.005) {
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = jeId,
                            accountId = "acc_suspense",
                            accountName = "Suspense & Rounding",
                            debit = if (imbalance < 0.0) kotlin.math.abs(imbalance) else 0.0,
                            credit = if (imbalance > 0.0) imbalance else 0.0,
                            description = "Rounding balance adjustment"
                        )
                    )
                }
                db.journalDao().insertJournalEntry(
                    JournalEntryEntity(
                        id = jeId,
                        transactionId = editTxnId,
                        date = parsedDate,
                        reference = block.blockNumber,
                        description = editDesc
                    )
                )
                db.journalDao().insertJournalLines(journalLines)
            }

            // 7. Update RawBlockEntity + Audit history & Audit log
            val escapedReason = reason.replace("\\", "\\\\").replace("\"", "'").replace("\n", " ").replace("\r", "")
            val auditEntry = "{\"date\":\"$dateString\",\"type\":\"WEIGHT_FREIGHT_EDIT\",\"oldWeight\":$oldWeight,\"newWeight\":$newWeightTons,\"oldFreight\":$oldFreight,\"newFreight\":$newFreightCost,\"oldCuttingCost\":${block.cuttingCost},\"newCuttingCost\":$newBlockCuttingCost,\"reason\":\"$escapedReason\"}"
            val existingHistory = block.auditHistoryJson.trim().removeSuffix("]").let { if (it == "[" || it.isBlank()) "[" else "$it," }
            val newHistory = "$existingHistory$auditEntry]"

            val updatedBlock = block.copy(
                weightTons = newWeightTons,
                freightCost = newFreightCost,
                purchaseCost = actualNewPurchaseAmount,
                totalLandedCost = newLandedCost,
                cuttingCost = newBlockCuttingCost,
                totalProductionCost = newTotalProductionCost,
                costPerSqft = newCostPerSqft,
                purchaseStatus = if (isPendingRate) "PENDING_RATE" else "REVISED",
                auditHistoryJson = newHistory
            )
            db.inventoryDao().insertRawBlock(updatedBlock)

            db.auditDao().insertLog(
                AuditLogEntity(
                    action = "BLOCK_WEIGHT_FREIGHT_EDITED",
                    details = "Edited block #${block.blockNumber}: Weight $oldWeight -> $newWeightTons tons, Freight Rs. $oldFreight -> Rs. $newFreightCost, Landed Rs. $oldLandedCost -> Rs. $newLandedCost, Cutting WIP Rs. ${block.cuttingCost} -> Rs. $newBlockCuttingCost. Reason: $reason"
                )
            )
            enqueueSyncDiffs(before)
            true
        }
        if (edited) triggerOutboundSync()
        return edited
    }
}
