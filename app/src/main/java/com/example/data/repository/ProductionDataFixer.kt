package com.example.data.repository

import android.content.Context
import androidx.room.withTransaction
import com.example.data.backup.BackupManager
import com.example.data.database.SalzaDatabase
import com.example.data.model.AuditLogEntity
import com.example.data.model.TransactionType
import java.util.Locale
import kotlin.math.abs

data class ProductionDataFixSummary(
    val pr005DescriptionUpdated: Boolean = false,
    val pr005JournalEntryId: String? = null,
    val pr005UpdatedDescription: String? = null,
    val emptyPendingJournalRemoved: Boolean = false,
    val removedJournalEntryId: String? = null,
    val gr001CuttingCostCorrected: Boolean = false,
    val gr001OldCuttingCost: Double? = null,
    val gr001NewCuttingCost: Double? = null,
    val gr001BackupFilePath: String? = null,
    val gr001VerificationMessage: String? = null,
    val rf003SupplierCorrected: Boolean = false,
    val rf003OldSupplierName: String? = null,
    val rf003NewSupplierName: String? = null,
    val rf003OldPurchaseDate: Long? = null,
    val rf003NewPurchaseDate: Long? = null,
    val rf003OldPurchaseDateString: String? = null,
    val rf003NewPurchaseDateString: String? = null,
    val rf003BackupFilePath: String? = null,
    val rf003VerificationMessage: String? = null
)

class ProductionDataFixer(private val db: SalzaDatabase) {

    companion object {
        const val PR005_BLOCK_NUMBER = "PR005"
        const val TARGET_EMPTY_JOURNAL_ID = "JE-TXN-PENDING-923976-369"
        const val TARGET_EMPTY_TXN_ID = "TXN-PENDING-923976-369"

        const val GR001_BLOCK_NUMBER = "GR001"
        const val GR001_CUTTING_RECORD_ID = "CUT-GR001-3907"
        const val GR001_CUTTING_TXN_ID = "TXN-CUT-GR001-3907"
        const val GR001_CUTTING_JE_ID = "JE-TXN-CUT-GR001-3907"
        const val GR001_EXPECTED_CORRUPT_COST = 479200.0
        const val GR001_CONFIRMED_CUTTING_COST = 239600.0

        const val RF003_BLOCK_NUMBER = "RF003"
        const val RF003_ACTIVE_PURCHASE_TXN_ID = "TXN-PENDING-698499-706"
        const val RF003_REVERSED_PURCHASE_TXN_ID = "TXN-PENDING-238296-808"
        const val RF003_EXPECTED_OLD_SUPPLIER = "Sohail"
        const val RF003_EXPECTED_OLD_DATE_STRING = "2026-11-15"
        const val RF003_CORRECTED_SUPPLIER = "Aimal khan"
        const val RF003_CORRECTED_PURCHASE_DATE = 1794769200000L
        const val RF003_CORRECTED_PURCHASE_DATE_STRING = "2026-11-16"
    }

    private suspend fun verifyGr001Preconditions(): Pair<Boolean, String> {
        val invDao = db.inventoryDao()
        val txnDao = db.transactionDao()
        val journalDao = db.journalDao()

        val gr001Block = invDao.getRawBlock(GR001_BLOCK_NUMBER)
            ?: return false to "RawBlock GR001 not found."

        if (abs(gr001Block.cuttingCost - GR001_CONFIRMED_CUTTING_COST) < 0.01) {
            return false to "GR001 cuttingCost is already Rs. 239,600.00 (no change needed)."
        }
        if (abs(gr001Block.cuttingCost - GR001_EXPECTED_CORRUPT_COST) >= 0.01) {
            return false to "GR001 current cuttingCost is Rs. ${gr001Block.cuttingCost}, expected Rs. $GR001_EXPECTED_CORRUPT_COST."
        }

        val activeSlabsForGr001 = invDao.getSlabsByBlock(GR001_BLOCK_NUMBER)
            .filter { !it.status.trim().equals("REVERSED", ignoreCase = true) }
        if (activeSlabsForGr001.isNotEmpty() || gr001Block.totalProductionCost > 0.01) {
            return false to "GR001 already has finished slabs or capitalized production cost."
        }

        val cuttingRecord = invDao.getCuttingRecordById(GR001_CUTTING_RECORD_ID)
            ?: return false to "CuttingRecord $GR001_CUTTING_RECORD_ID not found."
        if (!cuttingRecord.blockNumber.trim().equals(GR001_BLOCK_NUMBER, ignoreCase = true) ||
            cuttingRecord.status.trim().equals("REVERSED", ignoreCase = true) ||
            abs(cuttingRecord.totalCuttingCost - GR001_CONFIRMED_CUTTING_COST) >= 0.01
        ) {
            return false to "CuttingRecord $GR001_CUTTING_RECORD_ID verification failed (totalCuttingCost=${cuttingRecord.totalCuttingCost}, status=${cuttingRecord.status})."
        }

        val allActiveCuttingRecordsForGr001 = invDao.getAllCuttingRecordsSync().filter {
            it.blockNumber.trim().equals(GR001_BLOCK_NUMBER, ignoreCase = true) &&
                !it.status.trim().equals("REVERSED", ignoreCase = true)
        }
        if (allActiveCuttingRecordsForGr001.size != 1 || allActiveCuttingRecordsForGr001.first().id != GR001_CUTTING_RECORD_ID) {
            return false to "Unexpected cutting records count (${allActiveCuttingRecordsForGr001.size}) for GR001."
        }

        val cuttingTxn = txnDao.getTransactionById(GR001_CUTTING_TXN_ID)
            ?: return false to "Transaction $GR001_CUTTING_TXN_ID not found."
        if (cuttingTxn.isReversed ||
            cuttingTxn.type != TransactionType.CUTTING_CHARGES.name ||
            !cuttingTxn.blockNumber.orEmpty().trim().equals(GR001_BLOCK_NUMBER, ignoreCase = true) ||
            abs(cuttingTxn.amount - GR001_CONFIRMED_CUTTING_COST) >= 0.01
        ) {
            return false to "Transaction $GR001_CUTTING_TXN_ID verification failed (amount=${cuttingTxn.amount}, isReversed=${cuttingTxn.isReversed})."
        }

        val allActiveCuttingTxnsForGr001 = txnDao.getAllTransactionsSync().filter {
            !it.isReversed &&
                !it.id.startsWith("REV-", ignoreCase = true) &&
                it.type == TransactionType.CUTTING_CHARGES.name &&
                it.blockNumber.orEmpty().trim().equals(GR001_BLOCK_NUMBER, ignoreCase = true)
        }
        if (allActiveCuttingTxnsForGr001.size != 1 || allActiveCuttingTxnsForGr001.first().id != GR001_CUTTING_TXN_ID) {
            return false to "Unexpected CUTTING_CHARGES transactions count (${allActiveCuttingTxnsForGr001.size}) for GR001."
        }

        val cuttingJe = journalDao.getEntryById(GR001_CUTTING_JE_ID)
            ?: return false to "Journal entry $GR001_CUTTING_JE_ID not found."
        if (cuttingJe.transactionId != GR001_CUTTING_TXN_ID) {
            return false to "Journal entry $GR001_CUTTING_JE_ID transactionId mismatch (${cuttingJe.transactionId})."
        }
        val jeLines = journalDao.getLinesByEntryId(cuttingJe.id)
        val jeDebits = jeLines.sumOf { it.debit }
        val jeCredits = jeLines.sumOf { it.credit }
        if (jeLines.isEmpty() ||
            abs(jeDebits - GR001_CONFIRMED_CUTTING_COST) >= 0.01 ||
            abs(jeCredits - GR001_CONFIRMED_CUTTING_COST) >= 0.01
        ) {
            return false to "Journal lines for $GR001_CUTTING_JE_ID failed balance check (debits=$jeDebits, credits=$jeCredits)."
        }

        val allLines = journalDao.getAllJournalLinesSync()
        val globalDelta = abs(allLines.sumOf { it.debit } - allLines.sumOf { it.credit })
        if (globalDelta >= 0.01) {
            return false to "Global journal debits != credits (delta=$globalDelta)."
        }

        return true to "All GR001 pre-checks passed."
    }

    private suspend fun verifyRf003Preconditions(): Pair<Boolean, String> {
        val invDao = db.inventoryDao()
        val txnDao = db.transactionDao()
        val journalDao = db.journalDao()

        val rf003Block = invDao.getRawBlock(RF003_BLOCK_NUMBER)
            ?: return false to "RawBlock RF003 not found."

        if (rf003Block.supplierName == RF003_CORRECTED_SUPPLIER &&
            rf003Block.purchaseDate == RF003_CORRECTED_PURCHASE_DATE &&
            rf003Block.purchaseDateString == RF003_CORRECTED_PURCHASE_DATE_STRING
        ) {
            return false to "RF003 supplier and purchase date are already corrected to $RF003_CORRECTED_SUPPLIER ($RF003_CORRECTED_PURCHASE_DATE_STRING)."
        }

        if (!rf003Block.supplierName.trim().equals(RF003_EXPECTED_OLD_SUPPLIER, ignoreCase = true) ||
            rf003Block.purchaseDateString.trim() != RF003_EXPECTED_OLD_DATE_STRING
        ) {
            return false to "RF003 current supplier (${rf003Block.supplierName}) or date (${rf003Block.purchaseDateString}) did not match expected $RF003_EXPECTED_OLD_SUPPLIER / $RF003_EXPECTED_OLD_DATE_STRING."
        }

        val allTxns = txnDao.getAllTransactionsSync()
        val activePurchase = txnDao.getTransactionById(RF003_ACTIVE_PURCHASE_TXN_ID)
            ?: return false to "Active purchase $RF003_ACTIVE_PURCHASE_TXN_ID not found."
        if (activePurchase.isReversed ||
            activePurchase.purchaseStatus.trim().equals("REVERSED", ignoreCase = true) ||
            activePurchase.type != TransactionType.PURCHASE.name ||
            !activePurchase.blockNumber.orEmpty().trim().equals(RF003_BLOCK_NUMBER, ignoreCase = true) ||
            !activePurchase.partyName.orEmpty().trim().equals("Aimal khan", ignoreCase = true) ||
            activePurchase.dateString.trim() != RF003_CORRECTED_PURCHASE_DATE_STRING ||
            allTxns.any { it.reversalOfTxnId == RF003_ACTIVE_PURCHASE_TXN_ID || it.id == "REV-$RF003_ACTIVE_PURCHASE_TXN_ID" }
        ) {
            return false to "Active purchase $RF003_ACTIVE_PURCHASE_TXN_ID verification failed (party=${activePurchase.partyName}, date=${activePurchase.dateString}, isReversed=${activePurchase.isReversed})."
        }

        val activeRf003Purchases = allTxns.filter {
            !it.isReversed &&
                !it.id.startsWith("REV-", ignoreCase = true) &&
                it.type == TransactionType.PURCHASE.name &&
                it.blockNumber.orEmpty().trim().equals(RF003_BLOCK_NUMBER, ignoreCase = true)
        }
        if (activeRf003Purchases.size != 1 || activeRf003Purchases.first().id != RF003_ACTIVE_PURCHASE_TXN_ID) {
            return false to "Unexpected active PURCHASE transactions count (${activeRf003Purchases.size}) for RF003."
        }

        val originalPurchase = txnDao.getTransactionById(RF003_REVERSED_PURCHASE_TXN_ID)
            ?: return false to "Original purchase $RF003_REVERSED_PURCHASE_TXN_ID not found."
        if (!originalPurchase.isReversed ||
            originalPurchase.type != TransactionType.PURCHASE.name ||
            !originalPurchase.blockNumber.orEmpty().trim().equals(RF003_BLOCK_NUMBER, ignoreCase = true) ||
            !originalPurchase.partyName.orEmpty().trim().equals(RF003_EXPECTED_OLD_SUPPLIER, ignoreCase = true)
        ) {
            return false to "Original purchase $RF003_REVERSED_PURCHASE_TXN_ID verification failed (party=${originalPurchase.partyName}, isReversed=${originalPurchase.isReversed})."
        }

        val allLines = journalDao.getAllJournalLinesSync()
        val globalDelta = abs(allLines.sumOf { it.debit } - allLines.sumOf { it.credit })
        if (globalDelta >= 0.01) {
            return false to "Global journal debits != credits (delta=$globalDelta)."
        }

        return true to "All RF003 pre-checks passed."
    }

    suspend fun applyApprovedFixes(backupContext: Context? = null): ProductionDataFixSummary {
        // Create a recoverable on-device JSON backup BEFORE mutating GR001 or RF003 if Context is provided and a fix applies
        var createdBackupPath: String? = null
        if (backupContext != null) {
            val (readyForGr001Fix, _) = verifyGr001Preconditions()
            val (readyForRf003Fix, _) = verifyRf003Preconditions()
            if (readyForGr001Fix || readyForRf003Fix) {
                val backupManager = BackupManager(db)
                val backupFile = backupManager.saveBackupToFile(backupContext, backupManager.createBackupJson())
                createdBackupPath = backupFile.absolutePath
            }
        }

        return db.withTransaction {
            val journalDao = db.journalDao()
            val txnDao = db.transactionDao()
            val invDao = db.inventoryDao()
            val auditDao = db.auditDao()

            var pr005Updated = false
            var pr005JeId: String? = null
            var pr005NewDesc: String? = null

            // 1. Approved Fix: Update existing PR005 completion journal description ONLY
            val pr005Slabs = invDao.getAllFinishedSlabsSync().filter {
                it.blockNumber.trim().equals(PR005_BLOCK_NUMBER, ignoreCase = true) &&
                    !it.status.trim().equals("REVERSED", ignoreCase = true)
            }
            val totalPieces = pr005Slabs.sumOf { it.quantityPieces }
            val totalSqft = pr005Slabs.sumOf { it.totalSqft }

            val pr005CompletionEntries = journalDao.getAllJournalEntriesSync().filter {
                !it.id.startsWith("JE-REV-", ignoreCase = true) &&
                    (it.transactionId.trim().equals("COMPLETION-$PR005_BLOCK_NUMBER", ignoreCase = true) ||
                        it.id.trim().startsWith("JE-COMPLETION-$PR005_BLOCK_NUMBER", ignoreCase = true))
            }

            if (pr005CompletionEntries.size == 1 &&
                totalPieces == 40 &&
                abs(totalSqft - 601.17) <= 1.0
            ) {
                val targetJe = pr005CompletionEntries.first()
                val formattedSqft = String.format(Locale.US, "%.2f", totalSqft)
                val updatedDesc = "Cutting Completion for $PR005_BLOCK_NUMBER: $formattedSqft sqft ($totalPieces slabs) produced"
                if (targetJe.description != updatedDesc) {
                    val oldDesc = targetJe.description
                    journalDao.insertJournalEntry(targetJe.copy(description = updatedDesc))
                    auditDao.insertLog(
                        AuditLogEntity(
                            action = "PR005_JOURNAL_DESCRIPTION_CORRECTED",
                            details = "Updated completion journal ${targetJe.id} description from '$oldDesc' to '$updatedDesc'. Debit/credit lines, Rs. 221,600 cost, slab costs, inventory, and transactions preserved unchanged."
                        )
                    )
                    pr005Updated = true
                    pr005JeId = targetJe.id
                    pr005NewDesc = updatedDesc
                }
            }

            // 2. Approved Fix: Safely remove JE-TXN-PENDING-923976-369 ONLY if both runtime checks pass
            var emptyJeRemoved = false
            var removedJeId: String? = null
            val emptyJeHeader = journalDao.getEntryById(TARGET_EMPTY_JOURNAL_ID)
            if (emptyJeHeader != null) {
                val lines = journalDao.getLinesByEntryId(TARGET_EMPTY_JOURNAL_ID)
                val linkedTxn = txnDao.getTransactionById(emptyJeHeader.transactionId)
                val hasZeroLines = lines.isEmpty()
                val isHistoricalPendingRatePurchase = linkedTxn != null &&
                    linkedTxn.id == TARGET_EMPTY_TXN_ID &&
                    emptyJeHeader.transactionId == TARGET_EMPTY_TXN_ID &&
                    linkedTxn.type == TransactionType.PURCHASE.name &&
                    linkedTxn.purchaseStatus.trim().equals("PENDING_RATE", ignoreCase = true)

                if (hasZeroLines && isHistoricalPendingRatePurchase) {
                    journalDao.deleteJournalEntry(TARGET_EMPTY_JOURNAL_ID)
                    auditDao.insertLog(
                        AuditLogEntity(
                            action = "EMPTY_LEGACY_JOURNAL_CLEANED",
                            details = "Verified 0 journal lines on $TARGET_EMPTY_JOURNAL_ID linked to PENDING_RATE purchase ${linkedTxn.id} and removed empty journal header. Preserved purchase transaction and all linked freight records."
                        )
                    )
                    emptyJeRemoved = true
                    removedJeId = TARGET_EMPTY_JOURNAL_ID
                }
            }

            // 3. Approved Fix: Safely correct GR001 RawBlockEntity.cuttingCost ONLY if ALL checks pass
            var gr001Corrected = false
            var gr001OldCost: Double? = null
            var gr001NewCost: Double? = null
            val (gr001Verified, gr001Message) = verifyGr001Preconditions()
            if (gr001Verified) {
                val gr001Block = invDao.getRawBlock(GR001_BLOCK_NUMBER)!!
                val oldCost = gr001Block.cuttingCost
                invDao.updateRawBlock(gr001Block.copy(cuttingCost = GR001_CONFIRMED_CUTTING_COST))
                auditDao.insertLog(
                    AuditLogEntity(
                        action = "GR001_CUTTING_COST_CORRECTED",
                        details = "Corrected GR001 RawBlockEntity.cuttingCost from Rs. 479,200.00 to Rs. 239,600.00 (old=$oldCost, new=$GR001_CONFIRMED_CUTTING_COST). Verified CUT-GR001-3907, TXN-CUT-GR001-3907, and JE-TXN-CUT-GR001-3907 debits/credits each equal Rs. 239,600.00. Reason: Duplicate cutting dispatch cost accumulation removed while preserving all transactions, journal lines, cutter payable, and other blocks."
                    )
                )
                gr001Corrected = true
                gr001OldCost = oldCost
                gr001NewCost = GR001_CONFIRMED_CUTTING_COST
            }

            // 4. Approved Fix: Safely correct RF003 RawBlockEntity supplierName & purchaseDate ONLY if ALL checks pass
            var rf003Corrected = false
            var rf003OldSupplier: String? = null
            var rf003NewSupplier: String? = null
            var rf003OldDate: Long? = null
            var rf003NewDate: Long? = null
            var rf003OldDateStr: String? = null
            var rf003NewDateStr: String? = null
            val (rf003Verified, rf003Message) = verifyRf003Preconditions()
            if (rf003Verified) {
                val rf003Block = invDao.getRawBlock(RF003_BLOCK_NUMBER)!!
                val oldSupplier = rf003Block.supplierName
                val oldDate = rf003Block.purchaseDate
                val oldDateStr = rf003Block.purchaseDateString
                invDao.updateRawBlock(
                    rf003Block.copy(
                        supplierName = RF003_CORRECTED_SUPPLIER,
                        purchaseDate = RF003_CORRECTED_PURCHASE_DATE,
                        purchaseDateString = RF003_CORRECTED_PURCHASE_DATE_STRING
                    )
                )
                auditDao.insertLog(
                    AuditLogEntity(
                        action = "RF003_SUPPLIER_DATE_CORRECTED",
                        details = "Corrected RF003 RawBlockEntity supplier and purchase date: " +
                            "supplierName='$oldSupplier' -> '$RF003_CORRECTED_SUPPLIER', " +
                            "purchaseDate=$oldDate -> $RF003_CORRECTED_PURCHASE_DATE, " +
                            "purchaseDateString='$oldDateStr' -> '$RF003_CORRECTED_PURCHASE_DATE_STRING'. " +
                            "Verified active purchase $RF003_ACTIVE_PURCHASE_TXN_ID (Aimal khan, 2026-11-16, not reversed) " +
                            "and reversed original purchase $RF003_REVERSED_PURCHASE_TXN_ID (Sohail, reversed). " +
                            "Preserved cuttingCost=Rs. ${String.format(Locale.US, "%,.2f", rf003Block.cuttingCost)}, " +
                            "cuttingStatus=${rf003Block.cuttingStatus}, weightTons=${rf003Block.weightTons}, " +
                            "freightCost=${rf003Block.freightCost}, totalLandedCost=${rf003Block.totalLandedCost}, and all other records."
                    )
                )
                rf003Corrected = true
                rf003OldSupplier = oldSupplier
                rf003NewSupplier = RF003_CORRECTED_SUPPLIER
                rf003OldDate = oldDate
                rf003NewDate = RF003_CORRECTED_PURCHASE_DATE
                rf003OldDateStr = oldDateStr
                rf003NewDateStr = RF003_CORRECTED_PURCHASE_DATE_STRING
            }

            ProductionDataFixSummary(
                pr005DescriptionUpdated = pr005Updated,
                pr005JournalEntryId = pr005JeId,
                pr005UpdatedDescription = pr005NewDesc,
                emptyPendingJournalRemoved = emptyJeRemoved,
                removedJournalEntryId = removedJeId,
                gr001CuttingCostCorrected = gr001Corrected,
                gr001OldCuttingCost = gr001OldCost,
                gr001NewCuttingCost = gr001NewCost,
                gr001BackupFilePath = if (gr001Corrected) createdBackupPath else null,
                gr001VerificationMessage = gr001Message,
                rf003SupplierCorrected = rf003Corrected,
                rf003OldSupplierName = rf003OldSupplier,
                rf003NewSupplierName = rf003NewSupplier,
                rf003OldPurchaseDate = rf003OldDate,
                rf003NewPurchaseDate = rf003NewDate,
                rf003OldPurchaseDateString = rf003OldDateStr,
                rf003NewPurchaseDateString = rf003NewDateStr,
                rf003BackupFilePath = if (rf003Corrected) createdBackupPath else null,
                rf003VerificationMessage = rf003Message
            )
        }
    }
}
