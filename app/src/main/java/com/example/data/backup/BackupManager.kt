package com.example.data.backup

import android.content.ContentValues
import android.content.Context
import android.net.Uri
import android.os.Build
import android.os.Environment
import android.provider.MediaStore
import android.provider.OpenableColumns
import androidx.room.withTransaction
import com.example.data.database.SalzaDatabase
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
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale
import kotlin.math.abs

data class IntegrityReport(
    val isBalanced: Boolean,
    val totalDebits: Double,
    val totalCredits: Double,
    val delta: Double,
    val accountCount: Int,
    val transactionCount: Int,
    val rawBlockCount: Int,
    val finishedSlabCount: Int,
    val issues: List<String>,
    val timestamp: Long = System.currentTimeMillis()
)

data class BackupFileInfo(
    val fileName: String,
    val filePath: String,
    val sizeBytes: Long,
    val lastModified: Long,
    val formattedDate: String
)

data class CompleteBackupExportPayload(
    val jsonString: String,
    val expectedCounts: Map<String, Int>,
    val suggestedFileName: String
)

data class DownloadsExportResult(
    val fileName: String,
    val locationDescription: String,
    val sizeBytes: Long,
    val tableRecordCounts: Map<String, Int>,
    val totalRecords: Int,
    val usedMediaStore: Boolean
)

class BackupManager(private val db: SalzaDatabase) {

    suspend fun createBackupJson(): String = createBackupJsonInternal(unboundedAuditLogs = false).first
    private suspend fun createBackupJsonInternal(
        unboundedAuditLogs: Boolean
    ): Pair<String, Map<String, Int>> {
        val root = JSONObject()
        root.put("version", 3)
        root.put("app", "SalZa Stone")
        root.put("timestamp", System.currentTimeMillis())
        root.put("createdDate", SimpleDateFormat("yyyy-MM-dd HH:mm:ss", Locale.US).format(Date()))

        // 1. Accounts
        val accounts = db.accountDao().getAllAccountsSync()
        val accArray = JSONArray()
        for (a in accounts) {
            val obj = JSONObject()
            obj.put("id", a.id)
            obj.put("code", a.code)
            obj.put("name", a.name)
            obj.put("category", a.category)
            obj.put("subCategory", a.subCategory)
            obj.put("partyType", a.partyType ?: "")
            obj.put("isSystem", a.isSystem)
            obj.put("isActive", a.isActive)
            obj.put("openingBalance", a.openingBalance)
            accArray.put(obj)
        }
        root.put("accounts", accArray)

        // 2. Transactions
        val transactions = db.transactionDao().getAllTransactionsSync()
        val txnArray = JSONArray()
        for (t in transactions) {
            val obj = JSONObject()
            obj.put("id", t.id)
            obj.put("date", t.date)
            obj.put("dateString", t.dateString)
            obj.put("type", t.type)
            obj.put("partyName", t.partyName ?: "")
            obj.put("description", t.description)
            obj.put("amount", t.amount)
            obj.put("paymentMethod", t.paymentMethod)
            obj.put("cashAccountId", t.cashAccountId ?: "")
            obj.put("targetCashAccountId", t.targetCashAccountId ?: "")
            obj.put("stoneColor", t.stoneColor ?: "")
            obj.put("blockNumber", t.blockNumber ?: "")
            obj.put("slabId", t.slabId ?: "")
            obj.put("vehicleNumber", t.vehicleNumber ?: "")
            obj.put("weightTons", t.weightTons ?: 0.0)
            obj.put("ratePerTon", t.ratePerTon ?: 0.0)
            obj.put("squareFeet", t.squareFeet ?: 0.0)
            obj.put("ratePerSqft", t.ratePerSqft ?: 0.0)
            obj.put("freightAmount", t.freightAmount ?: 0.0)
            obj.put("paidAmount", t.paidAmount ?: 0.0)
            obj.put("notes", t.notes ?: "")
            obj.put("createdAt", t.createdAt)
            obj.put("isReversed", t.isReversed)
            obj.put("reversalOfTxnId", t.reversalOfTxnId ?: "")
            obj.put("invoiceNumber", t.invoiceNumber ?: "")
            obj.put("saleCategory", t.saleCategory ?: "")
            obj.put("parentInvoiceId", t.parentInvoiceId ?: "")
            obj.put("paymentStatus", t.paymentStatus ?: "")
            obj.put("purchaseStatus", t.purchaseStatus)
            txnArray.put(obj)
        }
        root.put("transactions", txnArray)

        // 3. Journal Entries & Lines
        val journalEntries = db.journalDao().getAllJournalEntriesSync()
        val jeArray = JSONArray()
        for (je in journalEntries) {
            val obj = JSONObject()
            obj.put("id", je.id)
            obj.put("transactionId", je.transactionId)
            obj.put("date", je.date)
            obj.put("reference", je.reference)
            obj.put("description", je.description)
            jeArray.put(obj)
        }
        root.put("journal_entries", jeArray)

        val journalLines = db.journalDao().getAllJournalLinesSync()
        val jlArray = JSONArray()
        for (jl in journalLines) {
            val obj = JSONObject()
            obj.put("journalEntryId", jl.journalEntryId)
            obj.put("accountId", jl.accountId)
            obj.put("accountName", jl.accountName)
            obj.put("debit", jl.debit)
            obj.put("credit", jl.credit)
            obj.put("description", jl.description)
            jlArray.put(obj)
        }
        root.put("journal_lines", jlArray)

        // 4. Raw Blocks
        val blocks = db.inventoryDao().getAllRawBlocksSync()
        val rbArray = JSONArray()
        for (b in blocks) {
            val obj = JSONObject()
            obj.put("blockNumber", b.blockNumber)
            obj.put("purchaseDate", b.purchaseDate)
            obj.put("purchaseDateString", b.purchaseDateString)
            obj.put("supplierName", b.supplierName)
            obj.put("stoneColor", b.stoneColor)
            obj.put("vehicleNumber", b.vehicleNumber)
            obj.put("weightTons", b.weightTons)
            obj.put("ratePerTon", b.ratePerTon)
            obj.put("purchaseCost", b.purchaseCost)
            obj.put("freightCost", b.freightCost)
            obj.put("totalLandedCost", b.totalLandedCost)
            obj.put("cuttingStatus", b.cuttingStatus)
            obj.put("notes", b.notes)
            obj.put("cuttingCompany", b.cuttingCompany ?: "")
            obj.put("cuttingCost", b.cuttingCost)
            obj.put("additionalCuttingCharges", b.additionalCuttingCharges)
            obj.put("totalProductionCost", b.totalProductionCost)
            obj.put("saleDateString", b.saleDateString ?: "")
            obj.put("saleAmount", b.saleAmount ?: 0.0)
            obj.put("buyerName", b.buyerName ?: "")
            obj.put("producedSqft", b.producedSqft)
            obj.put("costPerSqft", b.costPerSqft)
            obj.put("purchaseStatus", b.purchaseStatus)
            obj.put("provisionalRate", b.provisionalRate)
            obj.put("auditHistoryJson", b.auditHistoryJson)
            rbArray.put(obj)
        }
        root.put("raw_blocks", rbArray)

        // 5. Finished Slabs
        val slabs = db.inventoryDao().getAllFinishedSlabsSync()
        val slabArray = JSONArray()
        for (s in slabs) {
            val obj = JSONObject()
            obj.put("slabId", s.slabId)
            obj.put("blockNumber", s.blockNumber)
            obj.put("stoneColor", s.stoneColor)
            obj.put("dateProduced", s.dateProduced)
            obj.put("totalSqft", s.totalSqft)
            obj.put("soldSqft", s.soldSqft)
            obj.put("availableSqft", s.availableSqft)
            obj.put("costPerSqft", s.costPerSqft)
            obj.put("sellingRatePerSqft", s.sellingRatePerSqft)
            obj.put("status", s.status)
            obj.put("lengthInches", s.lengthInches)
            obj.put("widthInches", s.widthInches)
            obj.put("quantityPieces", s.quantityPieces)
            obj.put("notes", s.notes)
            slabArray.put(obj)
        }
        root.put("finished_slabs", slabArray)

        // 6. Cutting Records
        val cuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()
        val crArray = JSONArray()
        for (cr in cuttingRecords) {
            val obj = JSONObject()
            obj.put("id", cr.id)
            obj.put("blockNumber", cr.blockNumber)
            obj.put("cuttingDate", cr.cuttingDate)
            obj.put("cuttingDateString", cr.cuttingDateString)
            obj.put("cutterCharges", cr.cutterCharges)
            obj.put("cutterName", cr.cutterName)
            obj.put("producedSqft", cr.producedSqft)
            obj.put("wasteTons", cr.wasteTons)
            obj.put("status", cr.status)
            obj.put("notes", cr.notes)
            obj.put("cuttingRatePerTon", cr.cuttingRatePerTon)
            obj.put("dispatchWeightTons", cr.dispatchWeightTons)
            obj.put("bladeCharges", cr.bladeCharges)
            obj.put("laborCharges", cr.laborCharges)
            obj.put("loadingUnloadingCharges", cr.loadingUnloadingCharges)
            obj.put("transportCharges", cr.transportCharges)
            obj.put("totalCuttingCost", cr.totalCuttingCost)
            obj.put("paidAmount", cr.paidAmount)
            obj.put("completionDateString", cr.completionDateString ?: "")
            obj.put("wastageSqft", cr.wastageSqft)
            crArray.put(obj)
        }
        root.put("cutting_records", crArray)

        // 7. Stone Colors
        val stoneColors = db.stoneColorDao().getAllStoneColorsSync()
        val scArray = JSONArray()
        for (sc in stoneColors) {
            val obj = JSONObject()
            obj.put("name", sc.name)
            obj.put("description", sc.description)
            obj.put("isActive", sc.isActive)
            obj.put("hexCode", sc.hexCode)
            scArray.put(obj)
        }
        root.put("stone_colors", scArray)

        // 8. Slab Widths
        val widths = db.slabWidthDao().getAllWidthsSync()
        val swArray = JSONArray()
        for (w in widths) {
            val obj = JSONObject()
            obj.put("widthInches", w.widthInches)
            obj.put("isCustom", w.isCustom)
            obj.put("isActive", w.isActive)
            swArray.put(obj)
        }
        root.put("slab_widths", swArray)

        // 9. Audit Logs
        val auditLogs = if (unboundedAuditLogs) {
            db.auditDao().getAllLogsUnboundedSync()
        } else {
            db.auditDao().getAllLogsSync()
        }
        val alArray = JSONArray()
        for (al in auditLogs) {
            val obj = JSONObject()
            obj.put("timestamp", al.timestamp)
            obj.put("action", al.action)
            obj.put("details", al.details)
            alArray.put(obj)
        }
        root.put("audit_logs", alArray)

        val counts = linkedMapOf(
            "accounts" to accArray.length(),
            "transactions" to txnArray.length(),
            "journal_entries" to jeArray.length(),
            "journal_lines" to jlArray.length(),
            "raw_blocks" to rbArray.length(),
            "finished_slabs" to slabArray.length(),
            "cutting_records" to crArray.length(),
            "stone_colors" to scArray.length(),
            "slab_widths" to swArray.length(),
            "audit_logs" to alArray.length()
        )
        return root.toString(2) to counts
    }

    /**
     * Generates a complete, un-truncated JSON backup covering 100% of records across all 10 tables
     * with zero database mutations.
     */
    suspend fun createCompleteBackupPayload(): CompleteBackupExportPayload = withContext(Dispatchers.IO) {
        val (jsonString, counts) = createBackupJsonInternal(unboundedAuditLogs = true)
        val ts = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        CompleteBackupExportPayload(
            jsonString = jsonString,
            expectedCounts = counts,
            suggestedFileName = "SalZaStone_Backup_$ts.json"
        )
    }

    /**
     * Strictly parses the backup JSON string from start to end and verifies all 10 table arrays
     * exist and match the expected live Room record counts before reporting success.
     */
    fun verifyBackupJsonCompleteness(
        jsonString: String,
        expectedCounts: Map<String, Int>? = null
    ): Result<Map<String, Int>> {
        return try {
            if (jsonString.isBlank()) {
                return Result.failure(IllegalStateException("Exported JSON backup is empty."))
            }
            val parsed = JSONObject(jsonString)
            val requiredTables = listOf(
                "accounts",
                "transactions",
                "journal_entries",
                "journal_lines",
                "raw_blocks",
                "finished_slabs",
                "cutting_records",
                "stone_colors",
                "slab_widths",
                "audit_logs"
            )
            val parsedCounts = linkedMapOf<String, Int>()
            for (table in requiredTables) {
                if (!parsed.has(table)) {
                    return Result.failure(IllegalStateException("Exported JSON missing required table: $table"))
                }
                val arr = parsed.getJSONArray(table)
                val count = arr.length()
                parsedCounts[table] = count
                if (expectedCounts != null) {
                    val expected = expectedCounts[table] ?: 0
                    if (count != expected) {
                        return Result.failure(
                            IllegalStateException("Record count mismatch in table '$table': expected $expected, parsed $count")
                        )
                    }
                }
            }
            Result.success(parsedCounts)
        } catch (e: Exception) {
            Result.failure(IllegalStateException("Exported JSON failed complete parse verification: ${e.message}", e))
        }
    }

    /**
     * Writes and verifies the complete backup JSON to an arbitrary content Uri (MediaStore or SAF).
     * Reads back the entire written stream and verifies JSON parsing & record counts before success.
     */
    suspend fun writeAndVerifyBackupToUri(
        context: Context,
        uri: Uri,
        payload: CompleteBackupExportPayload,
        usedMediaStore: Boolean = false,
        locationDescriptionOverride: String? = null
    ): Result<DownloadsExportResult> = withContext(Dispatchers.IO) {
        try {
            val preCheck = verifyBackupJsonCompleteness(payload.jsonString, payload.expectedCounts)
            if (preCheck.isFailure) {
                return@withContext Result.failure(preCheck.exceptionOrNull()!!)
            }

            val bytes = payload.jsonString.toByteArray(Charsets.UTF_8)
            val resolver = context.contentResolver
            val outputStream = resolver.openOutputStream(uri, "wt")
                ?: resolver.openOutputStream(uri)
                ?: return@withContext Result.failure(IllegalStateException("Unable to open output stream for destination file."))

            outputStream.use { out ->
                out.write(bytes)
                out.flush()
            }

            // Read back the exact persisted bytes from destination Uri and parse completely
            val readBackText = resolver.openInputStream(uri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: return@withContext Result.failure(IllegalStateException("Unable to read back exported JSON file for verification."))

            val verifiedCounts = verifyBackupJsonCompleteness(readBackText, payload.expectedCounts)
                .getOrElse { return@withContext Result.failure(it) }

            val resolvedName = resolveDisplayName(context, uri) ?: payload.suggestedFileName
            val locDesc = locationDescriptionOverride ?: "Downloads/$resolvedName"

            Result.success(
                DownloadsExportResult(
                    fileName = resolvedName,
                    locationDescription = locDesc,
                    sizeBytes = readBackText.toByteArray(Charsets.UTF_8).size.toLong(),
                    tableRecordCounts = verifiedCounts,
                    totalRecords = verifiedCounts.values.sum(),
                    usedMediaStore = usedMediaStore
                )
            )
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    /**
     * Exports the complete actual Room database backup directly to Android's Downloads folder via MediaStore (API 29+),
     * verifying the written file parses cleanly before returning success.
     */
    suspend fun exportBackupJsonToDownloadsMediaStore(
        context: Context,
        payload: CompleteBackupExportPayload
    ): Result<DownloadsExportResult> = withContext(Dispatchers.IO) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.Q) {
            return@withContext Result.failure(UnsupportedOperationException("MediaStore.Downloads requires Android 10+; use Storage Access Framework."))
        }
        val resolver = context.contentResolver
        var insertedUri: Uri? = null
        try {
            val values = ContentValues().apply {
                put(MediaStore.Downloads.DISPLAY_NAME, payload.suggestedFileName)
                put(MediaStore.Downloads.MIME_TYPE, "application/json")
                put(MediaStore.Downloads.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS)
                put(MediaStore.Downloads.IS_PENDING, 1)
            }
            insertedUri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                ?: return@withContext Result.failure(IllegalStateException("MediaStore.Downloads insert returned null"))

            val bytes = payload.jsonString.toByteArray(Charsets.UTF_8)
            val out = resolver.openOutputStream(insertedUri)
                ?: throw IllegalStateException("Failed to open MediaStore Downloads output stream")
            out.use {
                it.write(bytes)
                it.flush()
            }

            // Finalize pending state
            val finalizeValues = ContentValues().apply {
                put(MediaStore.Downloads.IS_PENDING, 0)
            }
            resolver.update(insertedUri, finalizeValues, null, null)

            // Read back completely from Downloads MediaStore URI and verify JSON parses intact
            val readBackJson = resolver.openInputStream(insertedUri)?.use { input ->
                input.readBytes().toString(Charsets.UTF_8)
            } ?: throw IllegalStateException("Could not read back exported Downloads file for JSON verification")

            val verifiedCounts = verifyBackupJsonCompleteness(readBackJson, payload.expectedCounts)
                .getOrThrow()

            val actualName = resolveDisplayName(context, insertedUri) ?: payload.suggestedFileName
            Result.success(
                DownloadsExportResult(
                    fileName = actualName,
                    locationDescription = "Downloads/$actualName",
                    sizeBytes = readBackJson.toByteArray(Charsets.UTF_8).size.toLong(),
                    tableRecordCounts = verifiedCounts,
                    totalRecords = verifiedCounts.values.sum(),
                    usedMediaStore = true
                )
            )
        } catch (e: Exception) {
            insertedUri?.let { uri ->
                runCatching { resolver.delete(uri, null, null) }
            }
            Result.failure(e)
        }
    }

    private fun resolveDisplayName(context: Context, uri: Uri): String? {
        return runCatching {
            context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { cursor ->
                if (cursor.moveToFirst()) {
                    val idx = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                    if (idx >= 0) cursor.getString(idx) else null
                } else null
            }
        }.getOrNull()
    }

    suspend fun saveBackupToFile(context: Context, backupJson: String): File {
        val backupDir = File(context.filesDir, "backups")
        if (!backupDir.exists()) {
            backupDir.mkdirs()
        }
        val timestamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val backupFile = File(backupDir, "salza_backup_$timestamp.json")
        backupFile.writeText(backupJson)

        db.auditDao().insertLog(
            AuditLogEntity(
                action = "BACKUP_CREATED",
                details = "Created system backup ${backupFile.name} (${backupJson.length / 1024} KB)"
            )
        )
        return backupFile
    }

    fun listBackups(context: Context): List<BackupFileInfo> {
        val backupDir = File(context.filesDir, "backups")
        if (!backupDir.exists()) return emptyList()
        val files = backupDir.listFiles { _, name -> name.endsWith(".json") } ?: return emptyList()

        return files.sortedByDescending { it.lastModified() }.map { file ->
            BackupFileInfo(
                fileName = file.name,
                filePath = file.absolutePath,
                sizeBytes = file.length(),
                lastModified = file.lastModified(),
                formattedDate = SimpleDateFormat("MMM dd, yyyy HH:mm", Locale.US).format(Date(file.lastModified()))
            )
        }
    }

    suspend fun restoreBackupFromJson(backupJsonString: String): Result<String> {
        return try {
            val root = JSONObject(backupJsonString)
            if (!root.has("accounts") || !root.has("transactions")) {
                return Result.failure(IllegalArgumentException("Invalid SalZa backup format: Missing required tables"))
            }

            db.withTransaction {
                // Parse Accounts
                val accArray = root.getJSONArray("accounts")
                val accounts = mutableListOf<AccountEntity>()
                for (i in 0 until accArray.length()) {
                    val obj = accArray.getJSONObject(i)
                    accounts.add(
                        AccountEntity(
                            id = obj.getString("id"),
                            code = obj.getString("code"),
                            name = obj.getString("name"),
                            category = obj.getString("category"),
                            subCategory = obj.getString("subCategory"),
                            partyType = obj.optString("partyType").ifEmpty { null },
                            isSystem = obj.optBoolean("isSystem", false),
                            isActive = obj.optBoolean("isActive", true),
                            openingBalance = obj.optDouble("openingBalance", 0.0)
                        )
                    )
                }

                // Parse Transactions
                val txnArray = root.getJSONArray("transactions")
                val transactions = mutableListOf<TransactionEntity>()
                for (i in 0 until txnArray.length()) {
                    val obj = txnArray.getJSONObject(i)
                    transactions.add(
                        TransactionEntity(
                            id = obj.getString("id"),
                            date = obj.getLong("date"),
                            dateString = obj.getString("dateString"),
                            type = obj.getString("type"),
                            partyName = obj.optString("partyName").ifEmpty { null },
                            description = obj.getString("description"),
                            amount = obj.getDouble("amount"),
                            paymentMethod = obj.optString("paymentMethod", "Cash"),
                            cashAccountId = obj.optString("cashAccountId").ifEmpty { null },
                            targetCashAccountId = obj.optString("targetCashAccountId").ifEmpty { null },
                            stoneColor = obj.optString("stoneColor").ifEmpty { null },
                            blockNumber = obj.optString("blockNumber").ifEmpty { null },
                            slabId = obj.optString("slabId").ifEmpty { null },
                            vehicleNumber = obj.optString("vehicleNumber").ifEmpty { null },
                            weightTons = if (obj.has("weightTons")) obj.getDouble("weightTons") else null,
                            ratePerTon = if (obj.has("ratePerTon")) obj.getDouble("ratePerTon") else null,
                            squareFeet = if (obj.has("squareFeet")) obj.getDouble("squareFeet") else null,
                            ratePerSqft = if (obj.has("ratePerSqft")) obj.getDouble("ratePerSqft") else null,
                            freightAmount = if (obj.has("freightAmount")) obj.getDouble("freightAmount") else null,
                            paidAmount = if (obj.has("paidAmount")) obj.getDouble("paidAmount") else null,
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

                // Parse Journal Entries & Lines
                val jeArray = root.optJSONArray("journal_entries") ?: JSONArray()
                val journalEntries = mutableListOf<JournalEntryEntity>()
                for (i in 0 until jeArray.length()) {
                    val obj = jeArray.getJSONObject(i)
                    journalEntries.add(
                        JournalEntryEntity(
                            id = obj.getString("id"),
                            transactionId = obj.getString("transactionId"),
                            date = obj.getLong("date"),
                            reference = obj.getString("reference"),
                            description = obj.getString("description")
                        )
                    )
                }

                val jlArray = root.optJSONArray("journal_lines") ?: JSONArray()
                val journalLines = mutableListOf<JournalLineEntity>()
                for (i in 0 until jlArray.length()) {
                    val obj = jlArray.getJSONObject(i)
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = obj.getString("journalEntryId"),
                            accountId = obj.getString("accountId"),
                            accountName = obj.getString("accountName"),
                            debit = obj.getDouble("debit"),
                            credit = obj.getDouble("credit"),
                            description = obj.getString("description")
                        )
                    )
                }

                // Parse Raw Blocks
                val rbArray = root.optJSONArray("raw_blocks") ?: JSONArray()
                val rawBlocks = mutableListOf<RawBlockEntity>()
                for (i in 0 until rbArray.length()) {
                    val obj = rbArray.getJSONObject(i)
                    rawBlocks.add(
                        RawBlockEntity(
                            blockNumber = obj.getString("blockNumber"),
                            purchaseDate = obj.getLong("purchaseDate"),
                            purchaseDateString = obj.getString("purchaseDateString"),
                            supplierName = obj.getString("supplierName"),
                            stoneColor = obj.getString("stoneColor"),
                            vehicleNumber = obj.getString("vehicleNumber"),
                            weightTons = obj.getDouble("weightTons"),
                            ratePerTon = obj.getDouble("ratePerTon"),
                            purchaseCost = obj.getDouble("purchaseCost"),
                            freightCost = obj.getDouble("freightCost"),
                            totalLandedCost = obj.getDouble("totalLandedCost"),
                            cuttingStatus = obj.optString("cuttingStatus", "RAW"),
                            notes = obj.optString("notes", ""),
                            cuttingCompany = obj.optString("cuttingCompany").ifEmpty { null },
                            cuttingCost = obj.optDouble("cuttingCost", 0.0),
                            additionalCuttingCharges = obj.optDouble("additionalCuttingCharges", 0.0),
                            totalProductionCost = obj.optDouble("totalProductionCost", 0.0),
                            saleDateString = obj.optString("saleDateString").ifEmpty { null },
                            saleAmount = if (obj.has("saleAmount")) obj.getDouble("saleAmount") else null,
                            buyerName = obj.optString("buyerName").ifEmpty { null },
                            producedSqft = obj.optDouble("producedSqft", 0.0),
                            costPerSqft = obj.optDouble("costPerSqft", 0.0),
                            purchaseStatus = obj.optString("purchaseStatus", "FINALIZED"),
                            provisionalRate = obj.optDouble("provisionalRate", 0.0),
                            auditHistoryJson = obj.optString("auditHistoryJson", "[]")
                        )
                    )
                }

                // Parse Finished Slabs
                val slabArray = root.optJSONArray("finished_slabs") ?: JSONArray()
                val finishedSlabs = mutableListOf<FinishedSlabEntity>()
                for (i in 0 until slabArray.length()) {
                    val obj = slabArray.getJSONObject(i)
                    finishedSlabs.add(
                        FinishedSlabEntity(
                            slabId = obj.getString("slabId"),
                            blockNumber = obj.getString("blockNumber"),
                            stoneColor = obj.getString("stoneColor"),
                            dateProduced = obj.getLong("dateProduced"),
                            totalSqft = obj.getDouble("totalSqft"),
                            soldSqft = obj.getDouble("soldSqft"),
                            availableSqft = obj.getDouble("availableSqft"),
                            costPerSqft = obj.getDouble("costPerSqft"),
                            sellingRatePerSqft = obj.getDouble("sellingRatePerSqft"),
                            status = obj.optString("status", "IN_STOCK"),
                            lengthInches = obj.optDouble("lengthInches", 0.0),
                            widthInches = obj.optDouble("widthInches", 0.0),
                            quantityPieces = obj.optInt("quantityPieces", 1),
                            notes = obj.optString("notes", "")
                        )
                    )
                }

                // Parse Cutting Records
                val crArray = root.optJSONArray("cutting_records") ?: JSONArray()
                val cuttingRecords = mutableListOf<CuttingRecordEntity>()
                for (i in 0 until crArray.length()) {
                    val obj = crArray.getJSONObject(i)
                    cuttingRecords.add(
                        CuttingRecordEntity(
                            id = obj.getString("id"),
                            blockNumber = obj.getString("blockNumber"),
                            cuttingDate = obj.getLong("cuttingDate"),
                            cuttingDateString = obj.getString("cuttingDateString"),
                            cutterCharges = obj.getDouble("cutterCharges"),
                            cutterName = obj.getString("cutterName"),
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

                // Parse Stone Colors
                val scArray = root.optJSONArray("stone_colors") ?: JSONArray()
                val stoneColors = mutableListOf<StoneColorEntity>()
                for (i in 0 until scArray.length()) {
                    val obj = scArray.getJSONObject(i)
                    stoneColors.add(
                        StoneColorEntity(
                            name = obj.getString("name"),
                            description = obj.optString("description", ""),
                            isActive = obj.optBoolean("isActive", true),
                            hexCode = obj.optString("hexCode", "#D4AF37")
                        )
                    )
                }

                // Parse Slab Widths
                val swArray = root.optJSONArray("slab_widths") ?: JSONArray()
                val slabWidths = mutableListOf<SlabWidthEntity>()
                for (i in 0 until swArray.length()) {
                    val obj = swArray.getJSONObject(i)
                    slabWidths.add(
                        SlabWidthEntity(
                            widthInches = obj.getDouble("widthInches"),
                            isCustom = obj.optBoolean("isCustom", false),
                            isActive = obj.optBoolean("isActive", true)
                        )
                    )
                }

                // Parse Audit Logs
                val alArray = root.optJSONArray("audit_logs") ?: JSONArray()
                val auditLogs = mutableListOf<AuditLogEntity>()
                for (i in 0 until alArray.length()) {
                    val obj = alArray.getJSONObject(i)
                    auditLogs.add(
                        AuditLogEntity(
                            id = if (obj.has("id")) obj.getLong("id") else 0L,
                            timestamp = obj.optLong("timestamp", System.currentTimeMillis()),
                            action = obj.getString("action"),
                            details = obj.getString("details")
                        )
                    )
                }

                // Clear & Replace within transaction
                db.accountDao().clearAll()
                db.accountDao().insertAccounts(accounts)

                db.transactionDao().clearAll()
                db.transactionDao().insertTransactions(transactions)

                db.journalDao().clearAllJournalLines()
                db.journalDao().clearAllJournalEntries()
                db.journalDao().insertJournalEntries(journalEntries)
                db.journalDao().insertJournalLines(journalLines)

                db.inventoryDao().clearAllRawBlocks()
                db.inventoryDao().insertRawBlocks(rawBlocks)

                db.inventoryDao().clearAllFinishedSlabs()
                db.inventoryDao().insertFinishedSlabs(finishedSlabs)

                db.inventoryDao().clearAllCuttingRecords()
                db.inventoryDao().insertCuttingRecords(cuttingRecords)

                if (stoneColors.isNotEmpty()) {
                    db.stoneColorDao().clearAllStoneColors()
                    db.stoneColorDao().insertStoneColors(stoneColors)
                }

                if (slabWidths.isNotEmpty()) {
                    db.slabWidthDao().clearAll()
                    db.slabWidthDao().insertWidths(slabWidths)
                }

                if (auditLogs.isNotEmpty()) {
                    db.auditDao().clearAll()
                    db.auditDao().insertLogs(auditLogs)
                }

                // Reconcile historical reversals in restored database
                com.example.data.repository.ReversalReconciler(db).reconcileHistoricalReversals()

                db.auditDao().insertLog(
                    AuditLogEntity(
                        action = "DATABASE_RESTORED",
                        details = "Database restored successfully: ${accounts.size} accounts, ${transactions.size} transactions, ${rawBlocks.size} raw blocks, ${finishedSlabs.size} finished slabs, ${cuttingRecords.size} cutting records."
                    )
                )
            }

            Result.success("Database restored successfully")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    suspend fun performIntegrityAudit(): IntegrityReport {
        val issues = mutableListOf<String>()

        // 1. Audit Journal Lines Debit/Credit balance and detect empty/unbalanced journal headers
        val journalEntries = db.journalDao().getAllJournalEntriesSync()
        val lines = db.journalDao().getAllJournalLinesSync()
        val totalDebits = lines.sumOf { it.debit }
        val totalCredits = lines.sumOf { it.credit }
        val delta = abs(totalDebits - totalCredits)

        val isBalanced = delta < 0.01
        if (!isBalanced) {
            issues.add("Double-Entry Imbalance detected! Debits: Rs. $totalDebits vs Credits: Rs. $totalCredits (Variance: Rs. $delta)")
        }

        val linesByEntryId = lines.groupBy { it.journalEntryId }
        for (je in journalEntries) {
            val entryLines = linesByEntryId[je.id].orEmpty()
            if (entryLines.isEmpty()) {
                issues.add(
                    "Journal integrity error: Journal entry '${je.id}' (transactionId: '${je.transactionId}') has zero journal lines."
                )
            } else {
                val entryDebits = entryLines.sumOf { it.debit }
                val entryCredits = entryLines.sumOf { it.credit }
                val entryDelta = abs(entryDebits - entryCredits)
                if (entryDelta >= 0.01) {
                    issues.add(
                        "Journal integrity error: Journal entry '${je.id}' (transactionId: '${je.transactionId}') is unbalanced (Debits: Rs. $entryDebits vs Credits: Rs. $entryCredits, Variance: Rs. $entryDelta)."
                    )
                }
            }
        }

        // 2. Audit Raw Blocks
        val blocks = db.inventoryDao().getAllRawBlocksSync()
        for (b in blocks) {
            if (b.weightTons <= 0.0) {
                issues.add("Block ${b.blockNumber} has non-positive weight: ${b.weightTons} tons")
            }
            if (b.totalLandedCost < 0.0) {
                issues.add("Block ${b.blockNumber} has negative landed cost: Rs. ${b.totalLandedCost}")
            }
        }

        // 3. Audit Finished Slabs
        val slabs = db.inventoryDao().getAllFinishedSlabsSync()
        for (s in slabs) {
            if (s.availableSqft < 0.0) {
                issues.add("Slab ${s.slabId} has negative available sqft: ${s.availableSqft}")
            }
            if (s.soldSqft < 0.0) {
                issues.add("Slab ${s.slabId} has negative sold sqft: ${s.soldSqft}")
            }
            if (s.quantityPieces < 0) {
                issues.add("Slab ${s.slabId} has negative piece count: ${s.quantityPieces}")
            }
            if (abs((s.availableSqft + s.soldSqft) - s.totalSqft) > 0.1) {
                issues.add("Slab ${s.slabId} quantity mismatch: available (${s.availableSqft}) + sold (${s.soldSqft}) != total (${s.totalSqft})")
            }
        }

        // 4. Audit Invoices & Payments
        val transactions = db.transactionDao().getAllTransactionsSync()
        for (t in transactions) {
            if (t.amount < 0.0) {
                issues.add("Transaction ${t.id} has negative amount: Rs. ${t.amount}")
            }
            if (t.paidAmount != null && t.paidAmount > t.amount + 0.01) {
                issues.add("Transaction ${t.id} overpayment anomaly: paid Rs. ${t.paidAmount} exceeds invoice Rs. ${t.amount}")
            }
        }

        // 5. Audit Orphaned / Unpurchased Inventory Blocks
        val cuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()
        val orphanedBlocks = com.example.data.repository.SalzaRepository.findOrphanedUnpurchasedBlocks(
            rawBlocks = blocks,
            transactions = transactions,
            cuttingRecords = cuttingRecords,
            finishedSlabs = slabs
        )
        for (b in orphanedBlocks) {
            issues.add(
                "Unpurchased orphaned stock detected: Block ${b.blockNumber} (${b.stoneColor}, ${String.format(Locale.US, "%.2f", b.weightTons)} tons) has no matching Purchase transaction."
            )
        }

        // 6. Audit Reversal Consistency
        val activePurchaseBlocks = transactions
            .filter { !it.isReversed && it.type == "PURCHASE" && !it.id.startsWith("REV-") }
            .mapNotNull { it.blockNumber?.trim()?.uppercase(Locale.US) }
            .toSet()

        val reversedInitialPurchaseBlocks = transactions
            .filter { it.isReversed && it.type == "PURCHASE" && !it.id.startsWith("REV-") && !it.id.startsWith("TXN-FIN-") }
            .mapNotNull { it.blockNumber?.trim()?.uppercase(Locale.US) }
            .toSet()

        for (b in blocks) {
            val normNum = b.blockNumber.trim().uppercase(Locale.US)
            if (normNum in reversedInitialPurchaseBlocks && normNum !in activePurchaseBlocks && b.cuttingStatus != "REVERSED") {
                issues.add("Reversal anomaly: Block ${b.blockNumber} is active in inventory (${b.cuttingStatus}) but its purchase transaction was reversed.")
            }
            if (b.cuttingStatus == "REVERSED" && b.purchaseStatus == "PENDING_RATE") {
                issues.add("Reversal anomaly: Block ${b.blockNumber} is REVERSED but purchaseStatus is still PENDING_RATE.")
            }
        }
        for (t in transactions) {
            if ((t.id.startsWith("REV-") || !t.reversalOfTxnId.isNullOrBlank()) && !t.isReversed) {
                issues.add("Reversal anomaly: Reversal transaction ${t.id} has isReversed=false.")
            }
        }

        // 7. Audit Pending-Rate Purchase -> Raw Block Inventory Sync
        fun normBlkKey(raw: String?): String =
            raw?.trim()
                ?.replace(Regex("(?i)^block(?:\\s*(?:no\\.?|number|:|#)|\\s+)\\s*"), "")
                ?.replace(Regex("(?i)^blk\\s*(?:no\\.?|number|:)\\s*"), "")
                ?.trim()
                ?.removePrefix("#")
                ?.trim()
                ?.uppercase(Locale.US)
                .orEmpty()

        val blocksByNormKey = blocks.associateBy { normBlkKey(it.blockNumber) }
        val activePendingTxns = transactions.filter { t ->
            !t.isReversed &&
                t.reversalOfTxnId.isNullOrBlank() &&
                !t.id.startsWith("REV-") &&
                !t.id.startsWith("TXN-FIN-") &&
                t.type == "PURCHASE" &&
                t.purchaseStatus.trim().uppercase(Locale.US) in setOf("PENDING_RATE", "RATE_PENDING", "PENDING")
        }
        for (pt in activePendingTxns) {
            val blkKey = normBlkKey(pt.blockNumber)
            if (blkKey.isBlank()) {
                issues.add("Pending-Rate sync anomaly: Purchase ${pt.id} has no blockNumber linked.")
            } else {
                val blk = blocksByNormKey[blkKey]
                if (blk == null) {
                    issues.add("Pending-Rate sync anomaly: Purchase ${pt.id} (Block #${pt.blockNumber}) is missing from Block Inventory.")
                } else if (blk.cuttingStatus.trim().equals("REVERSED", true) || blk.purchaseStatus.trim().equals("REVERSED", true)) {
                    issues.add("Pending-Rate sync anomaly: Block #${blk.blockNumber} is marked REVERSED while pending purchase ${pt.id} is active.")
                } else if (blk.purchaseStatus.trim().uppercase(Locale.US) != "PENDING_RATE" && blk.ratePerTon <= 0.0) {
                    issues.add("Pending-Rate sync anomaly: Block #${blk.blockNumber} purchaseStatus (${blk.purchaseStatus}) does not match pending transaction ${pt.id}.")
                }
            }
        }

        // 8. Audit Sales -> Inventory Deduction Consistency
        val activeRawBlockSales = transactions.filter { t ->
            !t.isReversed &&
                t.reversalOfTxnId.isNullOrBlank() &&
                !t.id.startsWith("REV-") &&
                t.type == "SALE" &&
                (t.saleCategory == "RAW_BLOCK_SALE" || (!t.blockNumber.isNullOrBlank() && t.slabId.isNullOrBlank()))
        }
        for (rs in activeRawBlockSales) {
            val blkKey = normBlkKey(rs.blockNumber)
            val blk = blocksByNormKey[blkKey]
            if (blk != null && blk.cuttingStatus.equals("RAW", ignoreCase = true)) {
                issues.add("Sale inventory sync anomaly: Raw Block Sale ${rs.id} (Block #${blk.blockNumber}) left block status as RAW.")
            }
        }
        val activeCuttingKeys = cuttingRecords.filter { !it.status.equals("REVERSED", true) }
            .map { normBlkKey(it.blockNumber) }
            .toSet()
        val activeSlabBlockKeys = slabs.filter { !it.status.equals("REVERSED", true) }
            .map { normBlkKey(it.blockNumber) }
            .toSet()
        for (blk in blocks) {
            if (blk.cuttingStatus.equals("SOLD_RAW", ignoreCase = true)) {
                val key = normBlkKey(blk.blockNumber)
                if (key in activeCuttingKeys || key in activeSlabBlockKeys) {
                    issues.add("Workflow conflict: Block #${blk.blockNumber} is SOLD_RAW but also has active cutting/slab records.")
                }
            }
        }

        val accounts = db.accountDao().getAllAccountsSync()

        return IntegrityReport(
            isBalanced = isBalanced && issues.isEmpty(),
            totalDebits = totalDebits,
            totalCredits = totalCredits,
            delta = delta,
            accountCount = accounts.size,
            transactionCount = transactions.size,
            rawBlockCount = blocks.size,
            finishedSlabCount = slabs.size,
            issues = issues
        )
    }
}
