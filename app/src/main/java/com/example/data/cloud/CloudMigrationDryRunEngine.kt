package com.example.data.cloud

import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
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
import com.example.data.model.TrialBalanceRow
import com.google.firebase.Timestamp
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.security.MessageDigest
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

/**
 * Salza Stone ERP – Phase 4: Cloud Migration Dry Run Engine
 *
 * Strictly READ-ONLY against local SQLite and DRY-RUN ONLY against Cloud Firestore.
 * Parses an existing verified JSON backup, validates record counts, IDs, duplicates,
 * relationships, opening balances, trial balance, debit/credit totals, raw block inventory,
 * and finished slab quantities, and builds a full deterministic Firestore migration preview.
 */
object CloudMigrationDryRunEngine {

    data class BackupMetadata(
        val version: Int,
        val appName: String,
        val timestamp: Long,
        val createdDate: String,
        val sourcePath: String,
        val sizeBytes: Long
    )

    data class ParsedBackupSnapshot(
        val metadata: BackupMetadata,
        val accounts: List<AccountEntity>,
        val transactions: List<TransactionEntity>,
        val journalEntries: List<JournalEntryEntity>,
        val journalLines: List<JournalLineEntity>,
        val rawBlocks: List<RawBlockEntity>,
        val finishedSlabs: List<FinishedSlabEntity>,
        val cuttingRecords: List<CuttingRecordEntity>,
        val stoneColors: List<StoneColorEntity>,
        val slabWidths: List<SlabWidthEntity>,
        val auditLogs: List<AuditLogEntity>
    ) {
        fun recordCountsByTable(): Map<String, Int> = linkedMapOf(
            "accounts" to accounts.size,
            "transactions" to transactions.size,
            "journal_entries" to journalEntries.size,
            "journal_lines" to journalLines.size,
            "raw_blocks" to rawBlocks.size,
            "finished_slabs" to finishedSlabs.size,
            "cutting_records" to cuttingRecords.size,
            "stone_colors" to stoneColors.size,
            "slab_widths" to slabWidths.size,
            "audit_logs" to auditLogs.size
        )

        val totalRecords: Int
            get() = recordCountsByTable().values.sum()
    }

    data class ValidationIssue(
        val severity: Severity,
        val category: String,
        val table: String,
        val recordId: String,
        val message: String
    ) {
        enum class Severity { ERROR, WARNING }
    }

    data class AccountingVerificationSummary(
        val openingDebitNormalTotal: Double,
        val openingCreditNormalTotal: Double,
        val openingNetOffset: Double,
        val nonZeroOpeningAccountCount: Int,
        val journalTotalDebits: Double,
        val journalTotalCredits: Double,
        val journalDelta: Double,
        val isJournalBalanced: Boolean,
        val trialBalanceRows: List<TrialBalanceRow>,
        val trialBalanceTotalDebits: Double,
        val trialBalanceTotalCredits: Double,
        val trialBalanceDelta: Double,
        val isTrialBalanceBalanced: Boolean
    )

    data class InventoryVerificationSummary(
        val rawBlockTotalCount: Int,
        val rawBlockStatusBreakdown: Map<String, Int>,
        val availableRawBlockCount: Int,
        val availableRawWeightTons: Double,
        val availableRawLandedCost: Double,
        val pendingRateBlockCount: Int,
        val finishedSlabTotalCount: Int,
        val finishedSlabStatusBreakdown: Map<String, Int>,
        val slabTotalSqft: Double,
        val slabSoldSqft: Double,
        val slabAvailableSqft: Double,
        val slabTotalPieces: Int,
        val slabAvailableValue: Double
    )

    data class FirestoreDocumentPreview(
        val collection: String,
        val documentId: String,
        val fullPath: String,
        val idempotencyKey: String,
        val version: Long,
        val syncOrderTier: Int,
        val payload: Map<String, Any?>
    )

    data class CollectionPreviewSummary(
        val sqliteTable: String,
        val firestoreCollection: String,
        val pathTemplate: String,
        val sourceRecordCount: Int,
        val projectedDocumentCount: Int,
        val batchCountRequired: Int,
        val sampleDocuments: List<FirestoreDocumentPreview>
    )

    data class MigrationDryRunReport(
        val orgId: String,
        val isDryRunOnly: Boolean,
        val canSafelyProceedToLiveMigration: Boolean,
        val metadata: BackupMetadata,
        val tableMappings: List<TableToFirestoreMapping>,
        val recordCounts: Map<String, Int>,
        val totalSourceRecords: Int,
        val totalProjectedFirestoreDocs: Int,
        val accountingVerification: AccountingVerificationSummary,
        val inventoryVerification: InventoryVerificationSummary,
        val issues: List<ValidationIssue>,
        val collectionPreviews: List<CollectionPreviewSummary>,
        val migrationPlan: CloudMigrationScript.MigrationBatchPlan,
        val duplicateStoneColorsMerged: Int = 0
    ) {
        val errors: List<ValidationIssue>
            get() = issues.filter { it.severity == ValidationIssue.Severity.ERROR }

        val warnings: List<ValidationIssue>
            get() = issues.filter { it.severity == ValidationIssue.Severity.WARNING }

        fun toFormattedSummary(): String {
            val sb = StringBuilder()
            sb.appendLine("======================================================================")
            sb.appendLine("SALZA STONE ERP – PHASE 4 CLOUD MIGRATION DRY RUN REPORT (DRY RUN ONLY)")
            sb.appendLine("======================================================================")
            sb.appendLine("Organization ID : $orgId")
            sb.appendLine("Backup Source   : ${metadata.sourcePath} (${metadata.sizeBytes} bytes)")
            sb.appendLine("Backup Metadata : v${metadata.version} | App=${metadata.appName} | Created=${metadata.createdDate}")
            sb.appendLine("Execution Mode  : DRY_RUN_ONLY (Zero writes executed to Firebase)")
            sb.appendLine("Ready For Live? : $canSafelyProceedToLiveMigration (Errors=${errors.size}, Warnings=${warnings.size})")
            sb.appendLine()
            sb.appendLine("--- 1. TABLE-TO-FIRESTORE RECORD COUNTS ---")
            collectionPreviews.forEach { cp ->
                sb.appendLine(
                    String.format(
                        Locale.US,
                        "  %-18s -> %-48s | Source: %4d | Docs: %4d | Batches: %d",
                        cp.sqliteTable,
                        cp.pathTemplate,
                        cp.sourceRecordCount,
                        cp.projectedDocumentCount,
                        cp.batchCountRequired
                    )
                )
            }
            sb.appendLine("  TOTAL SOURCE RECORDS: $totalSourceRecords | PROJECTED FIRESTORE DOCS: $totalProjectedFirestoreDocs")
            sb.appendLine("  TOTAL FIRESTORE WRITE BATCHES: ${migrationPlan.batches.size} (Max ${CloudMigrationScript.MAX_OPS_PER_BATCH} ops/batch)")
            sb.appendLine()
            sb.appendLine("--- 2. ACCOUNTING & TRIAL BALANCE VERIFICATION ---")
            sb.appendLine("  Opening Balances : Debits=${fmt(accountingVerification.openingDebitNormalTotal)}, Credits=${fmt(accountingVerification.openingCreditNormalTotal)}, NetOffset=${fmt(accountingVerification.openingNetOffset)} (${accountingVerification.nonZeroOpeningAccountCount} non-zero accounts)")
            sb.appendLine("  Journal Totals   : Debits=${fmt(accountingVerification.journalTotalDebits)}, Credits=${fmt(accountingVerification.journalTotalCredits)}, Delta=${fmt(accountingVerification.journalDelta)}, Balanced=${accountingVerification.isJournalBalanced}")
            sb.appendLine("  Trial Balance    : Rows=${accountingVerification.trialBalanceRows.size}, Debits=${fmt(accountingVerification.trialBalanceTotalDebits)}, Credits=${fmt(accountingVerification.trialBalanceTotalCredits)}, Delta=${fmt(accountingVerification.trialBalanceDelta)}, Balanced=${accountingVerification.isTrialBalanceBalanced}")
            sb.appendLine()
            sb.appendLine("--- 3. INVENTORY VERIFICATION ---")
            sb.appendLine("  Raw Blocks       : Total=${inventoryVerification.rawBlockTotalCount}, Available(RAW)=${inventoryVerification.availableRawBlockCount} (${fmt(inventoryVerification.availableRawWeightTons)} tons, Rs. ${fmt(inventoryVerification.availableRawLandedCost)}), PendingRate=${inventoryVerification.pendingRateBlockCount}")
            sb.appendLine("  Raw Statuses     : ${inventoryVerification.rawBlockStatusBreakdown}")
            sb.appendLine("  Finished Slabs   : Total=${inventoryVerification.finishedSlabTotalCount}, Pieces=${inventoryVerification.slabTotalPieces}, TotalSqft=${fmt(inventoryVerification.slabTotalSqft)}, SoldSqft=${fmt(inventoryVerification.slabSoldSqft)}, AvailSqft=${fmt(inventoryVerification.slabAvailableSqft)}, Value=Rs. ${fmt(inventoryVerification.slabAvailableValue)}")
            sb.appendLine("  Slab Statuses    : ${inventoryVerification.finishedSlabStatusBreakdown}")
            sb.appendLine()
            sb.appendLine("--- 4. VALIDATION ISSUES (${issues.size} total) ---")
            if (issues.isEmpty()) {
                sb.appendLine("  No missing, duplicate, or inconsistent records detected.")
            } else {
                issues.forEach { issue ->
                    sb.appendLine("  [${issue.severity}] [${issue.category}] ${issue.table}(${issue.recordId}): ${issue.message}")
                }
            }
            sb.appendLine("======================================================================")
            return sb.toString()
        }

        private fun fmt(value: Double): String = String.format(Locale.US, "%,.2f", value)
    }

    fun executeDryRunFromFile(
        backupFile: File,
        orgId: String = "salza_hq",
        migrationActorUid: String? = null,
        migrationActorEmail: String? = null
    ): MigrationDryRunReport {
        require(backupFile.exists() && backupFile.canRead()) {
            "Backup file does not exist or cannot be read: ${backupFile.absolutePath}"
        }
        val content = backupFile.readText(Charsets.UTF_8)
        return executeDryRunFromJson(
            backupJsonString = content,
            sourcePath = backupFile.absolutePath,
            sizeBytes = backupFile.length(),
            orgId = orgId,
            migrationActorUid = migrationActorUid,
            migrationActorEmail = migrationActorEmail
        )
    }

    suspend fun loadSnapshotFromDatabase(db: SalzaDatabase): ParsedBackupSnapshot {
        val now = System.currentTimeMillis()
        val created = SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date(now))
        val accounts = db.accountDao().getAllAccountsSync()
        val transactions = db.transactionDao().getAllTransactionsSync()
        val journalEntries = db.journalDao().getAllJournalEntriesSync()
        val journalLines = db.journalDao().getAllJournalLinesSync()
        val rawBlocks = db.inventoryDao().getAllRawBlocksSync()
        val finishedSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        val cuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()
        val stoneColors = db.stoneColorDao().getAllStoneColorsSync()
        val slabWidths = db.slabWidthDao().getAllWidthsSync()
        val auditLogs = db.auditDao().getAllLogsUnboundedSync()

        return ParsedBackupSnapshot(
            metadata = BackupMetadata(
                version = 6,
                appName = "SalZa Stone",
                timestamp = now,
                createdDate = created,
                sourcePath = "live-room-v6",
                sizeBytes = 0L
            ),
            accounts = accounts,
            transactions = transactions,
            journalEntries = journalEntries,
            journalLines = journalLines,
            rawBlocks = rawBlocks,
            finishedSlabs = finishedSlabs,
            cuttingRecords = cuttingRecords,
            stoneColors = stoneColors,
            slabWidths = slabWidths,
            auditLogs = auditLogs
        )
    }

    suspend fun executeDryRunFromDatabase(
        db: SalzaDatabase,
        orgId: String = "salza_hq",
        migrationActorUid: String? = null,
        migrationActorEmail: String? = null
    ): MigrationDryRunReport {
        val snapshot = loadSnapshotFromDatabase(db)
        return executeDryRunFromSnapshot(
            snapshot = snapshot,
            orgId = orgId,
            migrationActorUid = migrationActorUid,
            migrationActorEmail = migrationActorEmail
        )
    }

    fun executeDryRunFromJson(
        backupJsonString: String,
        sourcePath: String = "in-memory-json",
        sizeBytes: Long = backupJsonString.toByteArray(Charsets.UTF_8).size.toLong(),
        orgId: String = "salza_hq",
        migrationActorUid: String? = null,
        migrationActorEmail: String? = null
    ): MigrationDryRunReport {
        val snapshot = parseBackupJson(backupJsonString, sourcePath, sizeBytes)
        return executeDryRunFromSnapshot(
            snapshot = snapshot,
            orgId = orgId,
            migrationActorUid = migrationActorUid,
            migrationActorEmail = migrationActorEmail
        )
    }

    fun executeDryRunFromSnapshot(
        snapshot: ParsedBackupSnapshot,
        orgId: String = "salza_hq",
        migrationActorUid: String? = null,
        migrationActorEmail: String? = null
    ): MigrationDryRunReport {
        val issues = mutableListOf<ValidationIssue>()

        validateIdsAndDuplicates(snapshot, issues)
        validateRelationships(snapshot, issues)

        val accountingSummary = verifyAccountingAndTrialBalance(snapshot, issues)
        val inventorySummary = verifyInventory(snapshot, issues)

        val allDocuments = buildFirestoreDocumentPreviews(
            snapshot = snapshot,
            orgId = orgId,
            issues = issues,
            migrationActorUid = migrationActorUid,
            migrationActorEmail = migrationActorEmail
        )
        val migrationPlan = CloudMigrationScript.buildIdempotentBatchPlan(
            orgId = orgId,
            documents = allDocuments,
            backupMetadata = snapshot.metadata
        )

        val mappings = SalzaCloudSchemaMapping.getAllMappings(orgId)
        val countsByTable = snapshot.recordCountsByTable()
        val docsByCollection = allDocuments.groupBy { it.collection }

        val collectionPreviews = mappings.map { mapping ->
            val colDocs = docsByCollection[mapping.firestoreCollection].orEmpty()
            val batchesForCol = if (colDocs.isEmpty()) 0 else ((colDocs.size - 1) / CloudMigrationScript.MAX_OPS_PER_BATCH) + 1
            CollectionPreviewSummary(
                sqliteTable = mapping.sqliteTable,
                firestoreCollection = mapping.firestoreCollection,
                pathTemplate = mapping.fullPathTemplate,
                sourceRecordCount = countsByTable[mapping.sqliteTable] ?: 0,
                projectedDocumentCount = colDocs.size,
                batchCountRequired = batchesForCol,
                sampleDocuments = colDocs.take(2)
            )
        }

        val hasErrors = issues.any { it.severity == ValidationIssue.Severity.ERROR }
        val canProceed = !hasErrors &&
            accountingSummary.isJournalBalanced &&
            accountingSummary.isTrialBalanceBalanced

        return MigrationDryRunReport(
            orgId = orgId,
            isDryRunOnly = true,
            canSafelyProceedToLiveMigration = canProceed,
            metadata = snapshot.metadata,
            tableMappings = mappings,
            recordCounts = countsByTable,
            totalSourceRecords = snapshot.totalRecords,
            totalProjectedFirestoreDocs = allDocuments.size,
            accountingVerification = accountingSummary,
            inventoryVerification = inventorySummary,
            issues = issues,
            collectionPreviews = collectionPreviews,
            migrationPlan = migrationPlan
        )
    }

    fun parseBackupJson(
        backupJsonString: String,
        sourcePath: String = "in-memory-json",
        sizeBytes: Long = backupJsonString.toByteArray(Charsets.UTF_8).size.toLong()
    ): ParsedBackupSnapshot {
        val root = JSONObject(backupJsonString)
        val metadata = BackupMetadata(
            version = root.optInt("version", 0),
            appName = root.optString("app", "Unknown"),
            timestamp = root.optLong("timestamp", 0L),
            createdDate = root.optString("createdDate", ""),
            sourcePath = sourcePath,
            sizeBytes = sizeBytes
        )

        val accounts = mutableListOf<AccountEntity>()
        val accArray = root.optJSONArray("accounts") ?: JSONArray()
        for (i in 0 until accArray.length()) {
            val obj = accArray.getJSONObject(i)
            accounts.add(
                AccountEntity(
                    id = obj.optString("id"),
                    code = obj.optString("code"),
                    name = obj.optString("name"),
                    category = obj.optString("category"),
                    subCategory = obj.optString("subCategory"),
                    partyType = obj.optString("partyType").ifEmpty { null },
                    isSystem = obj.optBoolean("isSystem", false),
                    isActive = obj.optBoolean("isActive", true),
                    openingBalance = obj.optDouble("openingBalance", 0.0)
                )
            )
        }

        val transactions = mutableListOf<TransactionEntity>()
        val txnArray = root.optJSONArray("transactions") ?: JSONArray()
        for (i in 0 until txnArray.length()) {
            val obj = txnArray.getJSONObject(i)
            transactions.add(
                TransactionEntity(
                    id = obj.optString("id"),
                    date = obj.optLong("date", 0L),
                    dateString = obj.optString("dateString"),
                    type = obj.optString("type"),
                    partyName = obj.optString("partyName").ifEmpty { null },
                    description = obj.optString("description"),
                    amount = obj.optDouble("amount", 0.0),
                    paymentMethod = obj.optString("paymentMethod", "Cash"),
                    cashAccountId = obj.optString("cashAccountId").ifEmpty { null },
                    targetCashAccountId = obj.optString("targetCashAccountId").ifEmpty { null },
                    stoneColor = obj.optString("stoneColor").ifEmpty { null },
                    blockNumber = obj.optString("blockNumber").ifEmpty { null },
                    slabId = obj.optString("slabId").ifEmpty { null },
                    vehicleNumber = obj.optString("vehicleNumber").ifEmpty { null },
                    weightTons = obj.optDoubleOrNull("weightTons"),
                    ratePerTon = obj.optDoubleOrNull("ratePerTon"),
                    squareFeet = obj.optDoubleOrNull("squareFeet"),
                    ratePerSqft = obj.optDoubleOrNull("ratePerSqft"),
                    freightAmount = obj.optDoubleOrNull("freightAmount"),
                    paidAmount = obj.optDoubleOrNull("paidAmount"),
                    notes = obj.optString("notes").ifEmpty { null },
                    createdAt = obj.optLong("createdAt", System.currentTimeMillis()),
                    isReversed = obj.optBoolean("isReversed", false),
                    reversalOfTxnId = obj.optString("reversalOfTxnId").ifEmpty { null },
                    invoiceNumber = obj.optString("invoiceNumber").ifEmpty { null },
                    saleCategory = obj.optString("saleCategory").ifEmpty { null },
                    parentInvoiceId = obj.optString("parentInvoiceId").ifEmpty { null },
                    paymentStatus = obj.optString("paymentStatus").ifEmpty { null },
                    purchaseStatus = obj.optString("purchaseStatus", "FINALIZED")
                )
            )
        }

        val journalEntries = mutableListOf<JournalEntryEntity>()
        val jeArray = root.optJSONArray("journal_entries") ?: JSONArray()
        for (i in 0 until jeArray.length()) {
            val obj = jeArray.getJSONObject(i)
            journalEntries.add(
                JournalEntryEntity(
                    id = obj.optString("id"),
                    transactionId = obj.optString("transactionId"),
                    date = obj.optLong("date", 0L),
                    reference = obj.optString("reference"),
                    description = obj.optString("description")
                )
            )
        }

        val journalLines = mutableListOf<JournalLineEntity>()
        val jlArray = root.optJSONArray("journal_lines") ?: JSONArray()
        for (i in 0 until jlArray.length()) {
            val obj = jlArray.getJSONObject(i)
            journalLines.add(
                JournalLineEntity(
                    id = if (obj.has("id") && !obj.isNull("id")) obj.optLong("id", 0L) else 0L,
                    journalEntryId = obj.optString("journalEntryId"),
                    accountId = obj.optString("accountId"),
                    accountName = obj.optString("accountName"),
                    debit = obj.optDouble("debit", 0.0),
                    credit = obj.optDouble("credit", 0.0),
                    description = obj.optString("description")
                )
            )
        }

        val rawBlocks = mutableListOf<RawBlockEntity>()
        val rbArray = root.optJSONArray("raw_blocks") ?: JSONArray()
        for (i in 0 until rbArray.length()) {
            val obj = rbArray.getJSONObject(i)
            rawBlocks.add(
                RawBlockEntity(
                    blockNumber = obj.optString("blockNumber"),
                    purchaseDate = obj.optLong("purchaseDate", 0L),
                    purchaseDateString = obj.optString("purchaseDateString"),
                    supplierName = obj.optString("supplierName"),
                    stoneColor = obj.optString("stoneColor"),
                    vehicleNumber = obj.optString("vehicleNumber"),
                    weightTons = obj.optDouble("weightTons", 0.0),
                    ratePerTon = obj.optDouble("ratePerTon", 0.0),
                    purchaseCost = obj.optDouble("purchaseCost", 0.0),
                    freightCost = obj.optDouble("freightCost", 0.0),
                    totalLandedCost = obj.optDouble("totalLandedCost", 0.0),
                    cuttingStatus = obj.optString("cuttingStatus", "RAW"),
                    notes = obj.optString("notes", ""),
                    cuttingCompany = obj.optString("cuttingCompany").ifEmpty { null },
                    cuttingCost = obj.optDouble("cuttingCost", 0.0),
                    additionalCuttingCharges = obj.optDouble("additionalCuttingCharges", 0.0),
                    totalProductionCost = obj.optDouble("totalProductionCost", 0.0),
                    saleDateString = obj.optString("saleDateString").ifEmpty { null },
                    saleAmount = obj.optDoubleOrNull("saleAmount"),
                    buyerName = obj.optString("buyerName").ifEmpty { null },
                    producedSqft = obj.optDouble("producedSqft", 0.0),
                    costPerSqft = obj.optDouble("costPerSqft", 0.0),
                    purchaseStatus = obj.optString("purchaseStatus", "FINALIZED"),
                    provisionalRate = obj.optDouble("provisionalRate", 0.0),
                    auditHistoryJson = obj.optString("auditHistoryJson", "[]")
                )
            )
        }

        val finishedSlabs = mutableListOf<FinishedSlabEntity>()
        val slabArray = root.optJSONArray("finished_slabs") ?: JSONArray()
        for (i in 0 until slabArray.length()) {
            val obj = slabArray.getJSONObject(i)
            finishedSlabs.add(
                FinishedSlabEntity(
                    slabId = obj.optString("slabId"),
                    blockNumber = obj.optString("blockNumber"),
                    stoneColor = obj.optString("stoneColor"),
                    dateProduced = obj.optLong("dateProduced", 0L),
                    totalSqft = obj.optDouble("totalSqft", 0.0),
                    soldSqft = obj.optDouble("soldSqft", 0.0),
                    availableSqft = obj.optDouble("availableSqft", 0.0),
                    costPerSqft = obj.optDouble("costPerSqft", 0.0),
                    sellingRatePerSqft = obj.optDouble("sellingRatePerSqft", 0.0),
                    status = obj.optString("status", "IN_STOCK"),
                    lengthInches = obj.optDouble("lengthInches", 0.0),
                    widthInches = obj.optDouble("widthInches", 0.0),
                    quantityPieces = obj.optInt("quantityPieces", 1),
                    notes = obj.optString("notes", "")
                )
            )
        }

        val cuttingRecords = mutableListOf<CuttingRecordEntity>()
        val crArray = root.optJSONArray("cutting_records") ?: JSONArray()
        for (i in 0 until crArray.length()) {
            val obj = crArray.getJSONObject(i)
            cuttingRecords.add(
                CuttingRecordEntity(
                    id = obj.optString("id"),
                    blockNumber = obj.optString("blockNumber"),
                    cuttingDate = obj.optLong("cuttingDate", 0L),
                    cuttingDateString = obj.optString("cuttingDateString"),
                    cutterCharges = obj.optDouble("cutterCharges", 0.0),
                    cutterName = obj.optString("cutterName"),
                    producedSqft = obj.optDouble("producedSqft", 0.0),
                    wasteTons = obj.optDouble("wasteTons", 0.0),
                    status = obj.optString("status", "COMPLETED"),
                    notes = obj.optString("notes", ""),
                    cuttingRatePerTon = obj.optDouble("cuttingRatePerTon", 10000.0),
                    dispatchWeightTons = obj.optDouble("dispatchWeightTons", 0.0),
                    bladeCharges = obj.optDouble("bladeCharges", 0.0),
                    laborCharges = obj.optDouble("laborCharges", 0.0),
                    loadingUnloadingCharges = obj.optDouble("loadingUnloadingCharges", 0.0),
                    transportCharges = obj.optDouble("transportCharges", 0.0),
                    totalCuttingCost = obj.optDouble("totalCuttingCost", 0.0),
                    paidAmount = obj.optDouble("paidAmount", 0.0),
                    completionDateString = obj.optString("completionDateString").ifEmpty { null },
                    wastageSqft = obj.optDouble("wastageSqft", 0.0)
                )
            )
        }

        val stoneColors = mutableListOf<StoneColorEntity>()
        val scArray = root.optJSONArray("stone_colors") ?: JSONArray()
        for (i in 0 until scArray.length()) {
            val obj = scArray.getJSONObject(i)
            stoneColors.add(
                StoneColorEntity(
                    name = obj.optString("name"),
                    description = obj.optString("description", ""),
                    isActive = obj.optBoolean("isActive", true),
                    hexCode = obj.optString("hexCode", "#D4AF37")
                )
            )
        }

        val slabWidths = mutableListOf<SlabWidthEntity>()
        val swArray = root.optJSONArray("slab_widths") ?: JSONArray()
        for (i in 0 until swArray.length()) {
            val obj = swArray.getJSONObject(i)
            slabWidths.add(
                SlabWidthEntity(
                    widthInches = obj.optDouble("widthInches", 0.0),
                    isCustom = obj.optBoolean("isCustom", false),
                    isActive = obj.optBoolean("isActive", true)
                )
            )
        }

        val auditLogs = mutableListOf<AuditLogEntity>()
        val alArray = root.optJSONArray("audit_logs") ?: JSONArray()
        for (i in 0 until alArray.length()) {
            val obj = alArray.getJSONObject(i)
            auditLogs.add(
                AuditLogEntity(
                    id = obj.optLong("id", (i + 1).toLong()),
                    timestamp = obj.optLong("timestamp", 0L),
                    action = obj.optString("action"),
                    details = obj.optString("details")
                )
            )
        }

        return ParsedBackupSnapshot(
            metadata = metadata,
            accounts = accounts,
            transactions = transactions,
            journalEntries = journalEntries,
            journalLines = journalLines,
            rawBlocks = rawBlocks,
            finishedSlabs = finishedSlabs,
            cuttingRecords = cuttingRecords,
            stoneColors = stoneColors,
            slabWidths = slabWidths,
            auditLogs = auditLogs
        )
    }

    private fun JSONObject.optDoubleOrNull(key: String): Double? {
        if (!has(key) || isNull(key)) return null
        val value = optDouble(key, Double.NaN)
        return if (value.isNaN()) null else value
    }

    private fun validateIdsAndDuplicates(snapshot: ParsedBackupSnapshot, issues: MutableList<ValidationIssue>) {
        // 1. Accounts: id & unique name
        val seenAccountIds = mutableSetOf<String>()
        val seenAccountNames = mutableSetOf<String>()
        snapshot.accounts.forEach { acc ->
            if (acc.id.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "accounts", "<blank>", "Account '${acc.name}' has blank ID"))
            } else if (!seenAccountIds.add(acc.id)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "accounts", acc.id, "Duplicate account ID '${acc.id}'"))
            }
            val normName = acc.name.trim().lowercase(Locale.US)
            if (normName.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_FIELD", "accounts", acc.id, "Account '${acc.id}' has blank name"))
            } else if (!seenAccountNames.add(normName)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_NAME", "accounts", acc.id, "Duplicate account name '${acc.name}'"))
            }
        }

        // 2. Transactions: id
        val seenTxnIds = mutableSetOf<String>()
        snapshot.transactions.forEach { txn ->
            if (txn.id.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "transactions", "<blank>", "Transaction has blank ID"))
            } else if (!seenTxnIds.add(txn.id)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "transactions", txn.id, "Duplicate transaction ID '${txn.id}'"))
            }
            if (txn.amount < 0.0) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "INCONSISTENT_DATA", "transactions", txn.id, "Negative transaction amount: ${txn.amount}"))
            }
        }

        // 3. Journal Entries: id
        val seenJeIds = mutableSetOf<String>()
        snapshot.journalEntries.forEach { je ->
            if (je.id.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "journal_entries", "<blank>", "Journal entry has blank ID"))
            } else if (!seenJeIds.add(je.id)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "journal_entries", je.id, "Duplicate journal entry ID '${je.id}'"))
            }
        }

        // 4. Raw Blocks: normalized blockNumber
        val seenBlockKeys = mutableSetOf<String>()
        snapshot.rawBlocks.forEach { blk ->
            val key = normalizeKey(blk.blockNumber)
            if (key.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "raw_blocks", "<blank>", "Raw block has blank blockNumber"))
            } else if (!seenBlockKeys.add(key)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "raw_blocks", blk.blockNumber, "Duplicate raw block '${blk.blockNumber}'"))
            }
        }

        // 5. Finished Slabs: normalized slabId
        val seenSlabKeys = mutableSetOf<String>()
        snapshot.finishedSlabs.forEach { slab ->
            val key = normalizeKey(slab.slabId)
            if (key.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "finished_slabs", "<blank>", "Finished slab has blank slabId"))
            } else if (!seenSlabKeys.add(key)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "finished_slabs", slab.slabId, "Duplicate finished slab '${slab.slabId}'"))
            }
        }

        // 6. Cutting Records: id
        val seenCrIds = mutableSetOf<String>()
        snapshot.cuttingRecords.forEach { cr ->
            if (cr.id.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "cutting_records", "<blank>", "Cutting record has blank ID"))
            } else if (!seenCrIds.add(cr.id)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "cutting_records", cr.id, "Duplicate cutting record ID '${cr.id}'"))
            }
        }

        // 7. Stone Colors: unique case-insensitive name
        val seenColors = mutableSetOf<String>()
        snapshot.stoneColors.forEach { sc ->
            val key = sc.name.trim().lowercase(Locale.US)
            if (key.isBlank()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_ID", "stone_colors", "<blank>", "Stone color has blank name"))
            } else if (!seenColors.add(key)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.WARNING, "DUPLICATE_KEY", "stone_colors", sc.name, "Duplicate stone color '${sc.name}' (case-insensitive)"))
            }
        }

        // 8. Slab Widths: unique widthInches
        val seenWidths = mutableSetOf<Double>()
        snapshot.slabWidths.forEach { sw ->
            if (sw.widthInches <= 0.0) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "INCONSISTENT_DATA", "slab_widths", "${sw.widthInches}", "Non-positive slab width: ${sw.widthInches}"))
            } else if (!seenWidths.add(sw.widthInches)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "DUPLICATE_ID", "slab_widths", "${sw.widthInches}", "Duplicate slab width ${sw.widthInches}"))
            }
        }
    }

    private fun validateRelationships(snapshot: ParsedBackupSnapshot, issues: MutableList<ValidationIssue>) {
        val accountIds = snapshot.accounts.map { it.id }.toSet()
        val txnIds = snapshot.transactions.map { it.id }.toSet()
        val jeIds = snapshot.journalEntries.map { it.id }.toSet()
        val blockKeys = snapshot.rawBlocks.map { normalizeKey(it.blockNumber) }.toSet()
        val slabKeys = snapshot.finishedSlabs.map { normalizeKey(it.slabId) }.toSet()

        // 1. Journal lines -> JournalEntry + Account
        val linesByEntry = snapshot.journalLines.groupBy { it.journalEntryId }
        snapshot.journalLines.forEachIndexed { idx, line ->
            if (line.journalEntryId !in jeIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "journal_lines", "row_$idx", "Journal line references missing journalEntryId '${line.journalEntryId}'"))
            }
            if (line.accountId !in accountIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "journal_lines", "row_$idx", "Journal line references missing accountId '${line.accountId}' (${line.accountName})"))
            }
        }

        // 2. Journal entries -> Transaction & per-entry balance
        snapshot.journalEntries.forEach { je ->
            val isSystemGeneratedProcessEntry = je.transactionId.startsWith("COMPLETION-") ||
                je.transactionId.startsWith("CUT-") ||
                je.transactionId.startsWith("REV-") ||
                je.transactionId.startsWith("OPENING-") ||
                je.transactionId.startsWith("FIN-ALLOC-")
            if (je.transactionId.isNotBlank() && je.transactionId !in txnIds && !isSystemGeneratedProcessEntry) {
                issues.add(ValidationIssue(ValidationIssue.Severity.WARNING, "MISSING_RELATIONSHIP", "journal_entries", je.id, "Journal entry '${je.id}' references transactionId '${je.transactionId}' not present in transactions table"))
            }
            val entryLines = linesByEntry[je.id].orEmpty()
            if (entryLines.isEmpty()) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "ORPHAN_RECORD", "journal_entries", je.id, "Journal entry '${je.id}' has zero journal lines"))
            } else {
                val debits = entryLines.sumOf { it.debit }
                val credits = entryLines.sumOf { it.credit }
                if (abs(debits - credits) >= 0.01) {
                    issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "IMBALANCE", "journal_entries", je.id, "Journal entry '${je.id}' is unbalanced: debits=$debits vs credits=$credits"))
                }
            }
        }

        // 3. Transactions -> Cash accounts, parentInvoiceId, reversalOfTxnId, blockNumber, slabId
        snapshot.transactions.forEach { txn ->
            if (!txn.cashAccountId.isNullOrBlank() && txn.cashAccountId !in accountIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "transactions", txn.id, "cashAccountId '${txn.cashAccountId}' not found in accounts"))
            }
            if (!txn.targetCashAccountId.isNullOrBlank() && txn.targetCashAccountId !in accountIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "transactions", txn.id, "targetCashAccountId '${txn.targetCashAccountId}' not found in accounts"))
            }
            if (!txn.parentInvoiceId.isNullOrBlank() && txn.parentInvoiceId !in txnIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "transactions", txn.id, "parentInvoiceId '${txn.parentInvoiceId}' not found in transactions"))
            }
            if (!txn.reversalOfTxnId.isNullOrBlank() && txn.reversalOfTxnId !in txnIds) {
                issues.add(ValidationIssue(ValidationIssue.Severity.WARNING, "MISSING_RELATIONSHIP", "transactions", txn.id, "reversalOfTxnId '${txn.reversalOfTxnId}' not found in transactions"))
            }
            if (!txn.blockNumber.isNullOrBlank()) {
                val blkKey = normalizeKey(txn.blockNumber)
                if (blkKey !in blockKeys && !txn.isReversed) {
                    issues.add(ValidationIssue(ValidationIssue.Severity.WARNING, "MISSING_RELATIONSHIP", "transactions", txn.id, "blockNumber '${txn.blockNumber}' not found in raw_blocks"))
                }
            }
            if (!txn.slabId.isNullOrBlank() && txn.slabId != "SLAB_MULTI") {
                val ids = txn.slabId.split(",").map { normalizeKey(it) }.filter { it.isNotBlank() }
                ids.forEach { sKey ->
                    if (sKey !in slabKeys && !txn.isReversed) {
                        issues.add(ValidationIssue(ValidationIssue.Severity.WARNING, "MISSING_RELATIONSHIP", "transactions", txn.id, "slabId '$sKey' not found in finished_slabs"))
                    }
                }
            }
        }

        // 4. Finished Slabs -> Raw Block
        snapshot.finishedSlabs.forEach { slab ->
            val blkKey = normalizeKey(slab.blockNumber)
            if (blkKey !in blockKeys && !slab.status.equals("REVERSED", true)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "finished_slabs", slab.slabId, "Slab '${slab.slabId}' references missing blockNumber '${slab.blockNumber}'"))
            }
        }

        // 5. Cutting Records -> Raw Block
        snapshot.cuttingRecords.forEach { cr ->
            val blkKey = normalizeKey(cr.blockNumber)
            if (blkKey !in blockKeys && !cr.status.equals("REVERSED", true)) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "MISSING_RELATIONSHIP", "cutting_records", cr.id, "Cutting record '${cr.id}' references missing blockNumber '${cr.blockNumber}'"))
            }
        }
    }

    private fun verifyAccountingAndTrialBalance(
        snapshot: ParsedBackupSnapshot,
        issues: MutableList<ValidationIssue>
    ): AccountingVerificationSummary {
        val accMap = snapshot.accounts.associateBy { it.id }

        val totalJournalDebits = snapshot.journalLines.sumOf { it.debit }
        val totalJournalCredits = snapshot.journalLines.sumOf { it.credit }
        val journalDelta = abs(totalJournalDebits - totalJournalCredits)
        val isJournalBalanced = journalDelta < 0.01
        if (!isJournalBalanced) {
            issues.add(
                ValidationIssue(
                    ValidationIssue.Severity.ERROR,
                    "DOUBLE_ENTRY_IMBALANCE",
                    "journal_lines",
                    "ALL",
                    "Journal lines imbalance: debits=$totalJournalDebits vs credits=$totalJournalCredits (delta=$journalDelta)"
                )
            )
        }

        // Trial Balance calculation matching SalzaRepository.getTrialBalance()
        val debitMap = mutableMapOf<String, Double>()
        val creditMap = mutableMapOf<String, Double>()
        for (l in snapshot.journalLines) {
            debitMap[l.accountId] = (debitMap[l.accountId] ?: 0.0) + l.debit
            creditMap[l.accountId] = (creditMap[l.accountId] ?: 0.0) + l.credit
        }

        var openingDebits = 0.0
        var openingCredits = 0.0
        var nonZeroOpeningCount = 0
        val rows = mutableListOf<TrialBalanceRow>()
        val accountIds = (debitMap.keys + creditMap.keys + accMap.keys).distinct()

        for (accId in accountIds) {
            val acc = accMap[accId]
            var deb = debitMap[accId] ?: 0.0
            var cred = creditMap[accId] ?: 0.0
            val opening = acc?.openingBalance ?: 0.0
            if (abs(opening) > 0.001 && acc != null) {
                nonZeroOpeningCount++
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
        if (abs(openingDiff) > 0.01) {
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

        val sortedRows = rows.sortedBy { it.code }
        val tbDebits = sortedRows.sumOf { it.debit }
        val tbCredits = sortedRows.sumOf { it.credit }
        val tbDelta = abs(tbDebits - tbCredits)
        val isTbBalanced = tbDelta < 0.01

        if (!isTbBalanced) {
            issues.add(
                ValidationIssue(
                    ValidationIssue.Severity.ERROR,
                    "TRIAL_BALANCE_IMBALANCE",
                    "accounts+journal_lines",
                    "ALL",
                    "Trial balance mismatch: debits=$tbDebits vs credits=$tbCredits (delta=$tbDelta)"
                )
            )
        }

        return AccountingVerificationSummary(
            openingDebitNormalTotal = openingDebits,
            openingCreditNormalTotal = openingCredits,
            openingNetOffset = openingDiff,
            nonZeroOpeningAccountCount = nonZeroOpeningCount,
            journalTotalDebits = totalJournalDebits,
            journalTotalCredits = totalJournalCredits,
            journalDelta = journalDelta,
            isJournalBalanced = isJournalBalanced,
            trialBalanceRows = sortedRows,
            trialBalanceTotalDebits = tbDebits,
            trialBalanceTotalCredits = tbCredits,
            trialBalanceDelta = tbDelta,
            isTrialBalanceBalanced = isTbBalanced
        )
    }

    private fun verifyInventory(
        snapshot: ParsedBackupSnapshot,
        issues: MutableList<ValidationIssue>
    ): InventoryVerificationSummary {
        snapshot.rawBlocks.forEach { b ->
            if (b.weightTons <= 0.0 && b.cuttingStatus != "REVERSED") {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "INVENTORY_ANOMALY", "raw_blocks", b.blockNumber, "Non-positive weightTons: ${b.weightTons}"))
            }
            if (b.totalLandedCost < 0.0) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "INVENTORY_ANOMALY", "raw_blocks", b.blockNumber, "Negative totalLandedCost: ${b.totalLandedCost}"))
            }
        }

        snapshot.finishedSlabs.forEach { s ->
            if (s.availableSqft < 0.0 || s.soldSqft < 0.0 || s.totalSqft < 0.0 || s.quantityPieces < 0) {
                issues.add(ValidationIssue(ValidationIssue.Severity.ERROR, "INVENTORY_ANOMALY", "finished_slabs", s.slabId, "Negative slab quantity/sqft detected"))
            }
            if (abs((s.availableSqft + s.soldSqft) - s.totalSqft) > 0.1) {
                issues.add(
                    ValidationIssue(
                        ValidationIssue.Severity.ERROR,
                        "INVENTORY_MISMATCH",
                        "finished_slabs",
                        s.slabId,
                        "available (${s.availableSqft}) + sold (${s.soldSqft}) != total (${s.totalSqft})"
                    )
                )
            }
        }

        val rawStatusBreakdown = snapshot.rawBlocks.groupingBy { it.cuttingStatus }.eachCount()
        val availableBlocks = snapshot.rawBlocks.filter { it.cuttingStatus == "RAW" && it.purchaseStatus != "REVERSED" }
        val pendingBlocks = snapshot.rawBlocks.filter { it.purchaseStatus == "PENDING_RATE" && it.cuttingStatus != "REVERSED" }

        val activeSlabs = snapshot.finishedSlabs.filter { it.status != "REVERSED" }
        val slabStatusBreakdown = snapshot.finishedSlabs.groupingBy { it.status }.eachCount()

        return InventoryVerificationSummary(
            rawBlockTotalCount = snapshot.rawBlocks.size,
            rawBlockStatusBreakdown = rawStatusBreakdown,
            availableRawBlockCount = availableBlocks.size,
            availableRawWeightTons = availableBlocks.sumOf { it.weightTons },
            availableRawLandedCost = availableBlocks.sumOf { it.totalLandedCost },
            pendingRateBlockCount = pendingBlocks.size,
            finishedSlabTotalCount = snapshot.finishedSlabs.size,
            finishedSlabStatusBreakdown = slabStatusBreakdown,
            slabTotalSqft = activeSlabs.sumOf { it.totalSqft },
            slabSoldSqft = activeSlabs.sumOf { it.soldSqft },
            slabAvailableSqft = activeSlabs.sumOf { it.availableSqft },
            slabTotalPieces = activeSlabs.sumOf { it.quantityPieces },
            slabAvailableValue = activeSlabs.sumOf { it.availableSqft * it.costPerSqft }
        )
    }

    private fun buildFirestoreDocumentPreviews(
        snapshot: ParsedBackupSnapshot,
        orgId: String,
        issues: MutableList<ValidationIssue>,
        migrationActorUid: String? = null,
        migrationActorEmail: String? = null
    ): List<FirestoreDocumentPreview> {
        val docs = mutableListOf<FirestoreDocumentPreview>()
        val usedDocPaths = mutableSetOf<String>()

        fun addDoc(
            collection: String,
            docId: String,
            tier: Int,
            payloadWithoutMeta: Map<String, Any?>
        ) {
            val safeDocId = sanitizeFirestoreDocId(docId)
            val fullPath = "organizations/$orgId/$collection/$safeDocId"
            if (!usedDocPaths.add(fullPath)) {
                issues.add(
                    ValidationIssue(
                        ValidationIssue.Severity.ERROR,
                        "DOC_ID_COLLISION",
                        collection,
                        safeDocId,
                        "Firestore document path collision at $fullPath"
                    )
                )
            }
            val idempotencyKey = deterministicIdempotencyKey(orgId, collection, safeDocId, payloadWithoutMeta)
            val finalPayload = LinkedHashMap<String, Any?>().apply {
                putAll(payloadWithoutMeta.filterValues { it != null })
                put("version", 1L)
                put("idempotencyKey", idempotencyKey)
            }
            docs.add(
                FirestoreDocumentPreview(
                    collection = collection,
                    documentId = safeDocId,
                    fullPath = fullPath,
                    idempotencyKey = idempotencyKey,
                    version = 1L,
                    syncOrderTier = tier,
                    payload = finalPayload
                )
            )
        }

        // Tier 1: Master Tables
        snapshot.accounts.forEach { a ->
            val safeId = sanitizeFirestoreDocId(a.id)
            addDoc(
                collection = FirestoreCollections.ACCOUNTS,
                docId = safeId,
                tier = 1,
                payloadWithoutMeta = mapOf(
                    "id" to safeId,
                    "code" to a.code,
                    "name" to a.name,
                    "category" to a.category,
                    "subCategory" to a.subCategory,
                    "partyType" to a.partyType,
                    "isSystem" to a.isSystem,
                    "isActive" to a.isActive,
                    "openingBalance" to a.openingBalance
                )
            )
        }

        val (canonicalColors, canonicalColorByKey) = reconcileCanonicalStoneColors(snapshot, issues)

        canonicalColors.forEach { sc ->
            addDoc(
                collection = FirestoreCollections.STONE_COLORS,
                docId = "color_${sc.name}",
                tier = 1,
                payloadWithoutMeta = mapOf(
                    "name" to sc.name,
                    "description" to sc.description,
                    "isActive" to sc.isActive,
                    "hexCode" to sc.hexCode
                )
            )
        }

        snapshot.slabWidths.forEach { sw ->
            val widthKey = String.format(Locale.US, "%.2f", sw.widthInches).replace(".", "_")
            addDoc(
                collection = FirestoreCollections.SLAB_WIDTHS,
                docId = "width_$widthKey",
                tier = 1,
                payloadWithoutMeta = mapOf(
                    "widthInches" to sw.widthInches,
                    "isCustom" to sw.isCustom,
                    "isActive" to sw.isActive
                )
            )
        }

        // Tier 2: Inventory & Cutting (strict operational / financial companion separation)
        snapshot.rawBlocks.forEach { b ->
            val resolvedColor = canonicalColorByKey[normalizeColorKey(b.stoneColor)] ?: b.stoneColor.trim()
            addDoc(
                collection = FirestoreCollections.RAW_BLOCKS,
                docId = b.blockNumber,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "blockNumber" to b.blockNumber,
                    "purchaseDate" to b.purchaseDate,
                    "purchaseDateString" to b.purchaseDateString,
                    "stoneColor" to resolvedColor,
                    "vehicleNumber" to b.vehicleNumber,
                    "weightTons" to b.weightTons,
                    "cuttingStatus" to b.cuttingStatus,
                    "notes" to b.notes,
                    "cuttingCompany" to b.cuttingCompany,
                    "saleDateString" to b.saleDateString,
                    "producedSqft" to b.producedSqft,
                    "purchaseStatus" to b.purchaseStatus,
                    "auditHistoryJson" to b.auditHistoryJson
                )
            )

            addDoc(
                collection = FirestoreCollections.RAW_BLOCK_FINANCIALS,
                docId = b.blockNumber,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "blockNumber" to b.blockNumber,
                    "supplierName" to b.supplierName,
                    "ratePerTon" to b.ratePerTon,
                    "purchaseCost" to b.purchaseCost,
                    "freightCost" to b.freightCost,
                    "totalLandedCost" to b.totalLandedCost,
                    "cuttingCost" to b.cuttingCost,
                    "additionalCuttingCharges" to b.additionalCuttingCharges,
                    "totalProductionCost" to b.totalProductionCost,
                    "costPerSqft" to b.costPerSqft,
                    "saleAmount" to b.saleAmount,
                    "buyerName" to b.buyerName,
                    "provisionalRate" to b.provisionalRate
                )
            )
        }

        snapshot.finishedSlabs.forEach { s ->
            val resolvedColor = canonicalColorByKey[normalizeColorKey(s.stoneColor)] ?: s.stoneColor.trim()
            addDoc(
                collection = FirestoreCollections.FINISHED_SLABS,
                docId = s.slabId,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "slabId" to s.slabId,
                    "blockNumber" to s.blockNumber,
                    "stoneColor" to resolvedColor,
                    "dateProduced" to s.dateProduced,
                    "totalSqft" to s.totalSqft,
                    "soldSqft" to s.soldSqft,
                    "availableSqft" to s.availableSqft,
                    "status" to s.status,
                    "lengthInches" to s.lengthInches,
                    "widthInches" to s.widthInches,
                    "quantityPieces" to s.quantityPieces,
                    "notes" to s.notes
                )
            )

            addDoc(
                collection = FirestoreCollections.FINISHED_SLAB_FINANCIALS,
                docId = s.slabId,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "slabId" to s.slabId,
                    "blockNumber" to s.blockNumber,
                    "costPerSqft" to s.costPerSqft,
                    "sellingRatePerSqft" to s.sellingRatePerSqft,
                    "totalValuation" to (s.availableSqft * s.costPerSqft)
                )
            )
        }

        snapshot.cuttingRecords.forEach { cr ->
            val safeCrId = sanitizeFirestoreDocId(cr.id)
            addDoc(
                collection = FirestoreCollections.CUTTING_RECORDS,
                docId = safeCrId,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "id" to safeCrId,
                    "recordId" to safeCrId,
                    "blockNumber" to cr.blockNumber,
                    "cuttingDate" to cr.cuttingDate,
                    "cuttingDateString" to cr.cuttingDateString,
                    "cutterName" to cr.cutterName,
                    "producedSqft" to cr.producedSqft,
                    "wasteTons" to cr.wasteTons,
                    "status" to cr.status,
                    "notes" to cr.notes,
                    "dispatchWeightTons" to cr.dispatchWeightTons,
                    "completionDateString" to cr.completionDateString,
                    "wastageSqft" to cr.wastageSqft
                )
            )

            addDoc(
                collection = FirestoreCollections.CUTTING_RECORD_FINANCIALS,
                docId = safeCrId,
                tier = 2,
                payloadWithoutMeta = mapOf(
                    "id" to safeCrId,
                    "recordId" to safeCrId,
                    "blockNumber" to cr.blockNumber,
                    "cutterCharges" to cr.cutterCharges,
                    "cuttingRatePerTon" to cr.cuttingRatePerTon,
                    "bladeCharges" to cr.bladeCharges,
                    "laborCharges" to cr.laborCharges,
                    "loadingUnloadingCharges" to cr.loadingUnloadingCharges,
                    "transportCharges" to cr.transportCharges,
                    "totalCuttingCost" to cr.totalCuttingCost,
                    "paidAmount" to cr.paidAmount
                )
            )
        }

        // Tier 3: Transactions & Double-Entry Ledger
        snapshot.transactions.forEach { t ->
            val safeTxnId = sanitizeFirestoreDocId(t.id)
            val resolvedTxnColor = t.stoneColor?.let { raw ->
                canonicalColorByKey[normalizeColorKey(raw)] ?: raw.trim().takeIf { it.isNotBlank() }
            }
            addDoc(
                collection = FirestoreCollections.TRANSACTIONS,
                docId = safeTxnId,
                tier = 3,
                payloadWithoutMeta = mapOf(
                    "id" to safeTxnId,
                    "date" to t.date,
                    "dateString" to t.dateString,
                    "type" to t.type,
                    "partyName" to t.partyName,
                    "description" to t.description,
                    "amount" to t.amount,
                    "paymentMethod" to t.paymentMethod,
                    "cashAccountId" to t.cashAccountId,
                    "targetCashAccountId" to t.targetCashAccountId,
                    "stoneColor" to resolvedTxnColor,
                    "blockNumber" to t.blockNumber,
                    "slabId" to t.slabId,
                    "vehicleNumber" to t.vehicleNumber,
                    "weightTons" to t.weightTons,
                    "ratePerTon" to t.ratePerTon,
                    "squareFeet" to t.squareFeet,
                    "ratePerSqft" to t.ratePerSqft,
                    "freightAmount" to t.freightAmount,
                    "paidAmount" to t.paidAmount,
                    "notes" to t.notes,
                    "createdAt" to t.createdAt,
                    "isReversed" to t.isReversed,
                    "reversalOfTxnId" to t.reversalOfTxnId,
                    "invoiceNumber" to t.invoiceNumber,
                    "saleCategory" to t.saleCategory,
                    "parentInvoiceId" to t.parentInvoiceId,
                    "paymentStatus" to t.paymentStatus,
                    "purchaseStatus" to t.purchaseStatus
                )
            )
        }

        snapshot.journalEntries.forEach { je ->
            val safeJeId = sanitizeFirestoreDocId(je.id)
            addDoc(
                collection = FirestoreCollections.JOURNAL_ENTRIES,
                docId = safeJeId,
                tier = 3,
                payloadWithoutMeta = mapOf(
                    "id" to safeJeId,
                    "transactionId" to je.transactionId,
                    "date" to je.date,
                    "reference" to je.reference,
                    "description" to je.description
                )
            )
        }

        // Sort canonically so reordered exports or Room restores generate identical IDs & lineIndex
        val canonicalJournalLines = sortJournalLinesCanonically(snapshot.journalLines)
        val perEntryLineIdx = mutableMapOf<String, Int>()
        canonicalJournalLines.forEach { jl ->
            val idx = perEntryLineIdx.getOrDefault(jl.journalEntryId, 0)
            perEntryLineIdx[jl.journalEntryId] = idx + 1
            val lineDocId = canonicalJournalLineDocId(
                journalEntryId = jl.journalEntryId,
                lineIndex = idx,
                accountId = jl.accountId,
                debit = jl.debit,
                credit = jl.credit,
                description = jl.description
            )
            addDoc(
                collection = FirestoreCollections.JOURNAL_LINES,
                docId = lineDocId,
                tier = 3,
                payloadWithoutMeta = mapOf(
                    "id" to lineDocId,
                    "journalEntryId" to jl.journalEntryId,
                    "accountId" to jl.accountId,
                    "accountName" to jl.accountName,
                    "debit" to jl.debit,
                    "credit" to jl.credit,
                    "description" to jl.description,
                    "lineIndex" to idx
                )
            )
        }

        // Tier 4: Audit Logs (content-based deterministic ID; never depends on global array position; never invents authors)
        val auditSigCounts = mutableMapOf<String, Int>()
        val sortedLogs = snapshot.auditLogs.sortedWith(
            compareBy<AuditLogEntity>(
                { it.timestamp },
                { it.action },
                { it.details }
            )
        )
        sortedLogs.forEach { log ->
            val contentSig = "${log.timestamp}|${log.action}|${log.details}"
            val contentHash = sha256Hex(contentSig).take(12)
            val occurrence = auditSigCounts.getOrDefault(contentSig, 0)
            auditSigCounts[contentSig] = occurrence + 1
            val logDocId = if (occurrence == 0) {
                "log_${log.timestamp}_$contentHash"
            } else {
                "log_${log.timestamp}_${contentHash}_$occurrence"
            }

            if (log.timestamp <= 0L) {
                issues.add(
                    ValidationIssue(
                        ValidationIssue.Severity.ERROR,
                        "INVALID_TIMESTAMP",
                        "audit_logs",
                        logDocId,
                        "Audit log '${logDocId}' has non-positive historical timestamp (${log.timestamp})"
                    )
                )
            }
            val safeTimestampMs = log.timestamp.coerceAtLeast(1L)
            val firestoreTimestamp = Timestamp(Date(safeTimestampMs))

            val payload = LinkedHashMap<String, Any?>().apply {
                put("id", logDocId)
                put("timestamp", firestoreTimestamp)
                put("historicalTimestampMs", safeTimestampMs)
                put("action", log.action)
                put("details", log.details)
                put("isMigratedHistoricalLog", true)
                // Historical SQLite logs have no author identity; never invent one.
                if (!migrationActorUid.isNullOrBlank() && !migrationActorEmail.isNullOrBlank()) {
                    put("migrationActorUid", migrationActorUid)
                    put("migrationActorEmail", migrationActorEmail)
                }
            }
            addDoc(
                collection = FirestoreCollections.AUDIT_LOGS,
                docId = logDocId,
                tier = 4,
                payloadWithoutMeta = payload
            )
        }

        return docs
    }

    private fun normalizeColorKey(raw: String?): String =
        raw?.trim()?.replace("\\s+".toRegex(), " ")?.lowercase(Locale.US).orEmpty()

    private fun reconcileCanonicalStoneColors(
        snapshot: ParsedBackupSnapshot,
        issues: MutableList<ValidationIssue>
    ): Pair<List<StoneColorEntity>, Map<String, String>> {
        val grouped = linkedMapOf<String, MutableList<StoneColorEntity>>()
        snapshot.stoneColors.forEach { sc ->
            val key = normalizeColorKey(sc.name)
            if (key.isNotBlank()) {
                grouped.getOrPut(key) { mutableListOf() }.add(sc)
            }
        }

        val canonicalList = mutableListOf<StoneColorEntity>()
        val canonicalByKey = linkedMapOf<String, String>()

        for ((key, variants) in grouped) {
            val preferred = variants.maxWithOrNull(
                compareBy<StoneColorEntity>(
                    { it.name.trim().count { ch -> ch.isUpperCase() } },
                    { it.isActive },
                    { !it.description.contains("Custom stone variety", ignoreCase = true) },
                    { it.name.trim().length }
                )
            )!!
            val mergedName = preferred.name.trim().replace("\\s+".toRegex(), " ")
            val merged = preferred.copy(
                name = mergedName,
                isActive = variants.any { it.isActive }
            )
            canonicalList.add(merged)
            canonicalByKey[key] = mergedName

            if (variants.size > 1) {
                issues.add(
                    ValidationIssue(
                        severity = ValidationIssue.Severity.WARNING,
                        category = "DUPLICATE_COLOR_MERGED",
                        table = "stone_colors",
                        recordId = mergedName,
                        message = "Collapsed case-insensitive stone_colors variants ${variants.map { it.name }} into single canonical doc 'color_${sanitizeFirestoreDocId(mergedName)}'"
                    )
                )
            }
        }

        val referencedColors = buildList {
            snapshot.rawBlocks.filter { it.cuttingStatus != "REVERSED" }.forEach { add(it.stoneColor) }
            snapshot.finishedSlabs.filter { it.status != "REVERSED" }.forEach { add(it.stoneColor) }
        }
        referencedColors.forEach { rawColor ->
            val cleaned = rawColor.trim().replace("\\s+".toRegex(), " ")
            val key = cleaned.lowercase(Locale.US)
            if (cleaned.isNotBlank() && !canonicalByKey.containsKey(key)) {
                val reconciled = StoneColorEntity(
                    name = cleaned,
                    description = "Reconciled from inventory reference",
                    isActive = true,
                    hexCode = "#D4AF37"
                )
                canonicalList.add(reconciled)
                canonicalByKey[key] = cleaned
                issues.add(
                    ValidationIssue(
                        severity = ValidationIssue.Severity.WARNING,
                        category = "MISSING_COLOR_RECONCILED",
                        table = "stone_colors",
                        recordId = cleaned,
                        message = "Reconciled missing stone_colors entry '$cleaned' referenced by active inventory."
                    )
                )
            }
        }

        return canonicalList to canonicalByKey
    }

    fun normalizeKey(raw: String?): String =
        raw?.trim()?.uppercase(Locale.US).orEmpty()

    fun sanitizeFirestoreDocId(raw: String): String {
        val cleaned = raw.trim()
            .replace("/", "_")
            .replace("..", "_")
            .replace("\\s+".toRegex(), "_")
        return when {
            cleaned.isBlank() -> "empty_doc_id"
            cleaned.startsWith("__") && cleaned.endsWith("__") -> "doc_$cleaned"
            else -> cleaned
        }
    }

    private fun sha256Hex(input: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(input.toByteArray(Charsets.UTF_8))
        return digest.joinToString("") { "%02x".format(it) }
    }

    fun deterministicIdempotencyKey(
        orgId: String,
        collection: String,
        docId: String,
        payload: Map<String, Any?>
    ): String {
        val canonical = buildString {
            append(orgId).append('|').append(collection).append('|').append(docId)
            payload.toSortedMap().forEach { (k, v) ->
                val serialized = when (v) {
                    is Timestamp -> "ts:${v.seconds}:${v.nanoseconds}"
                    else -> v?.toString().orEmpty()
                }
                append('|').append(k).append('=').append(serialized)
            }
        }
        return "mig_${collection}_${sha256Hex(canonical).take(16)}"
    }

    fun sortJournalLinesCanonically(lines: List<JournalLineEntity>): List<JournalLineEntity> =
        lines.sortedWith(
            compareBy<JournalLineEntity>(
                { it.journalEntryId },
                { it.accountId },
                { it.debit },
                { it.credit },
                { it.description },
                { it.id }
            )
        )

    fun canonicalJournalLineDocId(
        journalEntryId: String,
        lineIndex: Int,
        accountId: String,
        debit: Double,
        credit: Double,
        description: String
    ): String {
        val safeJeId = sanitizeFirestoreDocId(journalEntryId)
        val sig = "$safeJeId|$lineIndex|${accountId.trim()}|${"%.2f".format(Locale.US, debit)}|${"%.2f".format(Locale.US, credit)}|${description.trim()}"
        return "jl_${safeJeId}_${lineIndex}_${sha256Hex(sig).take(12)}"
    }
}
