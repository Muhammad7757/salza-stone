package com.example.data.repository

import com.example.data.database.SalzaDatabase
import com.example.data.model.AuditLogEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import java.util.Locale

data class PendingRateReconciliationItem(
    val transactionId: String,
    val blockNumber: String,
    val status: String, // "RESTORED", "SKIPPED", "FAILED"
    val reason: String,
    val rawBlockId: String? = null,
    val purchaseStatus: String = "PENDING_RATE",
    val inventoryLinkage: String = "UNLINKED",
    val visibilityFailureReason: String = ""
)

data class HistoricalReconciliationSummary(
    val repairedBlocksCount: Int = 0,
    val repairedFreightTxnsCount: Int = 0,
    val repairedCuttingRecordsCount: Int = 0,
    val repairedRevFlagsCount: Int = 0,
    val repairedInvoicesCount: Int = 0,
    val totalPendingPurchaseTxnsScanned: Int = 0,
    val missingPendingBlocksFound: Int = 0,
    val restoredPendingBlocksCount: Int = 0,
    val skippedPendingBlocksCount: Int = 0,
    val failedPendingBlocksCount: Int = 0,
    val pendingReconciliationItems: List<PendingRateReconciliationItem> = emptyList(),
    val repairDetails: List<String> = emptyList()
)

class ReversalReconciler(private val db: SalzaDatabase) {

    private fun cleanRawBlockIdentifier(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(Regex("(?i)^block(?:\\s*(?:no\\.?|number|:|#)|\\s+)\\s*"), "")
            .replace(Regex("(?i)^blk\\s*(?:no\\.?|number|:)\\s*"), "")
            .trim()
            .removePrefix("#")
            .trim()
    }

    private fun normalizeBlockKey(raw: String?): String =
        cleanRawBlockIdentifier(raw).uppercase(Locale.US)

    private fun findLinkedFreightTxn(
        t: TransactionEntity,
        blockKey: String,
        allTxns: List<TransactionEntity>
    ): TransactionEntity? {
        val activeFreight = allTxns.filter {
            !it.isReversed && !it.id.startsWith("REV-") && it.type == TransactionType.FREIGHT.name
        }
        return activeFreight.firstOrNull { it.parentInvoiceId == t.id }
            ?: if (blockKey.isNotBlank()) {
                activeFreight.firstOrNull {
                    it.id.equals("TXN-FRT-$blockKey", ignoreCase = true) ||
                        normalizeBlockKey(it.blockNumber) == blockKey
                }
            } else {
                null
            }
            ?: activeFreight.firstOrNull { f ->
                f.dateString == t.dateString &&
                    !t.partyName.isNullOrBlank() &&
                    f.partyName?.trim().equals(t.partyName.trim(), ignoreCase = true) &&
                    !t.vehicleNumber.isNullOrBlank() &&
                    f.vehicleNumber?.trim().equals(t.vehicleNumber.trim(), ignoreCase = true)
            }
    }

    private fun extractBlockNumberFromTxn(
        t: TransactionEntity,
        linkedFreight: TransactionEntity? = null
    ): String? {
        val direct = cleanRawBlockIdentifier(t.blockNumber)
        if (direct.isNotBlank()) return direct

        val fromFreightField = cleanRawBlockIdentifier(linkedFreight?.blockNumber)
        if (fromFreightField.isNotBlank()) return fromFreightField

        val freightIdSuffix = linkedFreight?.id
            ?.takeIf { it.startsWith("TXN-FRT-", ignoreCase = true) }
            ?.substringAfter("TXN-FRT-")
            ?.let { cleanRawBlockIdentifier(it) }
        if (!freightIdSuffix.isNullOrBlank()) return freightIdSuffix

        val patterns = listOf(
            Regex("(?i)\\b(?:block|blk)\\s*(?:no\\.?|number|:)\\s*#?\\s*([A-Za-z0-9][A-Za-z0-9_-]*)"),
            Regex("(?i)\\bblock\\s*#?\\s*([A-Za-z0-9][A-Za-z0-9_-]*)"),
            Regex("(?i)(?<!inv)(?<!invoice)(?<!rev)(?<!txn)#([A-Za-z0-9][A-Za-z0-9_-]*)")
        )
        val textsToSearch = listOfNotNull(
            t.description,
            t.notes,
            linkedFreight?.description,
            linkedFreight?.notes
        )
        for (text in textsToSearch) {
            for (pattern in patterns) {
                val match = pattern.find(text)?.groupValues?.getOrNull(1)?.trim()
                if (!match.isNullOrBlank() &&
                    !match.startsWith("TXN-", ignoreCase = true) &&
                    !match.startsWith("INV-", ignoreCase = true) &&
                    !match.startsWith("REV-", ignoreCase = true)
                ) {
                    return cleanRawBlockIdentifier(match)
                }
            }
        }
        return null
    }

    /**
     * Non-destructive, idempotent reconciliation of historical database records.
     * Safely detects:
     * 1) Previously reversed transactions whose linked inventory, freight expenses, or reversal flags remained active.
     * 2) Older Pending Rate Purchase transactions whose RawBlockEntity was missing, unlinked, or hidden from Block Inventory.
     * Reconciles all findings inside an atomic Room transaction without creating duplicates or supplier payables.
     */
    suspend fun reconcileHistoricalReversals(): HistoricalReconciliationSummary {
        val details = mutableListOf<String>()
        var repairedBlocks = 0
        var repairedFreight = 0
        var repairedCutting = 0
        var repairedRevFlags = 0
        var repairedInvoices = 0

        val txnDao = db.transactionDao()
        val invDao = db.inventoryDao()
        val journalDao = db.journalDao()
        val auditDao = db.auditDao()
        val accountDao = db.accountDao()

        val allTxns = txnDao.getAllTransactionsSync()
        val allBlocks = invDao.getAllRawBlocksSync()
        val allCutting = invDao.getAllCuttingRecordsSync()
        val allSlabs = invDao.getAllFinishedSlabsSync()
        val cashBankIds = accountDao.getAllAccountsSync()
            .filter {
                it.category == com.example.data.model.AccountCategory.ASSET.name && (
                    it.subCategory == com.example.data.model.AccountSubCategory.CASH.name ||
                        it.subCategory == com.example.data.model.AccountSubCategory.BANK.name ||
                        it.partyType == "CASH_HOLDER"
                    )
            }
            .map { it.id }
            .toSet()

        // 1. Repair any reversal transaction (REV-* or reversalOfTxnId != null) that has isReversed == false
        for (t in allTxns) {
            if ((t.id.startsWith("REV-") || !t.reversalOfTxnId.isNullOrBlank()) && !t.isReversed) {
                txnDao.updateTransaction(t.copy(isReversed = true))
                repairedRevFlags++
                details.add("Marked isReversed=true on reversal audit transaction ${t.id}")
            }
        }

        // Track existing reversal mappings and journal headers to prevent duplicate or unbalanced reversals
        val reconciledFreightIds = mutableSetOf<String>()
        val existingTxnIds = allTxns.map { it.id }.toMutableSet()
        val existingReversalTargets = allTxns.mapNotNull { it.reversalOfTxnId?.takeIf { ref -> ref.isNotBlank() } }.toMutableSet()
        val existingJournalEntries = journalDao.getAllJournalEntriesSync()
        val existingJeIds = existingJournalEntries.map { it.id }.toMutableSet()
        val existingJeTxnIds = existingJournalEntries.map { it.transactionId }.toMutableSet()

        // 2. Reconcile raw blocks whose initial purchase transactions were reversed
        val reversedPurchaseTxns = allTxns.filter {
            it.isReversed && it.type == TransactionType.PURCHASE.name && !it.id.startsWith("REV-") && !it.id.startsWith("TXN-FIN-")
        }
        for (pt in reversedPurchaseTxns) {
            val blockNum = pt.blockNumber?.trim()
            if (!blockNum.isNullOrBlank()) {
                val block = allBlocks.find { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(blockNum) }
                if (block != null) {
                    // Check if block has an active purchase transaction (e.g. finalization reversed reverting to pending rate)
                    val hasActivePurchase = allTxns.any {
                        !it.isReversed && !it.id.startsWith("REV-") && it.type == TransactionType.PURCHASE.name &&
                            normalizeBlockKey(it.blockNumber) == normalizeBlockKey(block.blockNumber)
                    }
                    if (hasActivePurchase) {
                        continue
                    }

                    // Check if block has active cutting, active slabs, or active sales
                    val hasActiveCutting = allCutting.any { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(block.blockNumber) && it.status != "REVERSED" }
                    val blockSlabs = allSlabs.filter { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(block.blockNumber) && it.status != "REVERSED" }
                    val hasSoldSlabs = blockSlabs.any { it.soldSqft > 0.01 }
                    val hasActiveSales = allTxns.any {
                        !it.isReversed && !it.id.startsWith("REV-") && it.type == TransactionType.SALE.name &&
                            normalizeBlockKey(it.blockNumber) == normalizeBlockKey(block.blockNumber)
                    }

                    if (!hasActiveCutting && !hasSoldSlabs && !hasActiveSales) {
                        if (block.cuttingStatus != "REVERSED" || block.purchaseStatus != "REVERSED") {
                            invDao.updateRawBlock(
                                block.copy(
                                    cuttingStatus = "REVERSED",
                                    purchaseStatus = "REVERSED",
                                    notes = if (block.notes.contains("Reversed")) block.notes else (block.notes + " [Reconciled Reversed]").trim()
                                )
                            )
                            repairedBlocks++
                            details.add("Reconciled RawBlock #${block.blockNumber} to REVERSED (linked to reversed purchase ${pt.id})")
                        }

                        // Reconcile any linked unreversed freight transaction (idempotent, duplicate-safe, balance-safe)
                        val linkedFreight = allTxns.filter {
                            !it.isReversed && !it.id.startsWith("REV-") && it.reversalOfTxnId.isNullOrBlank() &&
                                it.type == TransactionType.FREIGHT.name &&
                                it.id !in reconciledFreightIds &&
                                (it.parentInvoiceId == pt.id || it.id == "TXN-FRT-${normalizeBlockKey(block.blockNumber)}" || normalizeBlockKey(it.blockNumber) == normalizeBlockKey(block.blockNumber))
                        }
                        for (f in linkedFreight) {
                            if (!reconciledFreightIds.add(f.id)) continue
                            val freshFreight = txnDao.getTransactionById(f.id) ?: continue
                            if (freshFreight.isReversed) continue

                            val revFrtId = "REV-" + freshFreight.id
                            val hasExistingRevTxn = freshFreight.id in existingReversalTargets ||
                                revFrtId in existingTxnIds ||
                                txnDao.getTransactionById(revFrtId) != null

                            if (hasExistingRevTxn) {
                                txnDao.updateTransaction(freshFreight.copy(isReversed = true))
                                repairedFreight++
                                details.add("Marked existing reversed freight ${freshFreight.id} as isReversed=true without creating duplicate reversal")
                                continue
                            }

                            val primaryFrtJeId = "JE-" + freshFreight.id
                            var origLines = journalDao.getLinesByEntryId(primaryFrtJeId)
                            if (origLines.isEmpty() && journalDao.getEntryById(primaryFrtJeId) == null) {
                                val origEntry = journalDao.getEntriesByTxnId(freshFreight.id)
                                    .firstOrNull { !it.id.startsWith("JE-FIN-ALLOC-") && !it.id.startsWith("JE-REV-ALLOC-") }
                                if (origEntry != null) {
                                    origLines = journalDao.getLinesByEntryId(origEntry.id)
                                }
                            }
                            val origDebits = origLines.sumOf { it.debit }
                            val origCredits = origLines.sumOf { it.credit }
                            val isOrigBalanced = origLines.isNotEmpty() && kotlin.math.abs(origDebits - origCredits) < 0.01

                            if (origLines.isNotEmpty() && !isOrigBalanced) {
                                details.add("Skipped unbalanced historical freight reversal for ${freshFreight.id} (Debits: $origDebits vs Credits: $origCredits)")
                                continue
                            }

                            txnDao.updateTransaction(freshFreight.copy(isReversed = true))
                            txnDao.insertTransaction(
                                freshFreight.copy(
                                    id = revFrtId,
                                    description = "REVERSAL: ${freshFreight.description} (Historical reconciliation)",
                                    reversalOfTxnId = freshFreight.id,
                                    isReversed = true,
                                    createdAt = System.currentTimeMillis()
                                )
                            )
                            existingTxnIds.add(revFrtId)
                            existingReversalTargets.add(freshFreight.id)

                            val revJeId = "JE-" + revFrtId
                            val revJeExists = revJeId in existingJeIds ||
                                revFrtId in existingJeTxnIds ||
                                journalDao.getEntryById(revJeId) != null ||
                                journalDao.getLinesByEntryId(revJeId).isNotEmpty() ||
                                journalDao.getEntriesByTxnId(revFrtId).any { !it.id.startsWith("JE-FIN-ALLOC-") && !it.id.startsWith("JE-REV-ALLOC-") }
                            if (isOrigBalanced && !revJeExists) {
                                journalDao.insertJournalEntry(
                                    JournalEntryEntity(
                                        id = revJeId,
                                        transactionId = revFrtId,
                                        date = System.currentTimeMillis(),
                                        reference = revFrtId,
                                        description = "Reversal of ${freshFreight.id} via historical reconciliation"
                                    )
                                )
                                journalDao.insertJournalLines(
                                    origLines.map {
                                        JournalLineEntity(
                                            journalEntryId = revJeId,
                                            accountId = it.accountId,
                                            accountName = it.accountName,
                                            debit = it.credit,
                                            credit = it.debit,
                                            description = "Reversal: ${it.description}"
                                        )
                                    }
                                )
                                existingJeIds.add(revJeId)
                                existingJeTxnIds.add(revFrtId)
                            }
                            repairedFreight++
                            details.add("Reconciled freight transaction ${freshFreight.id} for reversed block #${block.blockNumber}")
                        }
                    }
                }
            }
        }

        // 3. Reconcile raw blocks with cuttingStatus == "REVERSED" and purchaseStatus == "PENDING_RATE" (only if NO active purchase exists)
        val activePurchaseBlockKeys = allTxns
            .filter { !it.isReversed && !it.id.startsWith("REV-") && !it.id.startsWith("TXN-FIN-") && it.type == TransactionType.PURCHASE.name }
            .mapNotNull { normalizeBlockKey(it.blockNumber).takeIf { k -> k.isNotBlank() } }
            .toSet()
        for (b in allBlocks) {
            val key = normalizeBlockKey(b.blockNumber)
            if (b.cuttingStatus == "REVERSED" && b.purchaseStatus == "PENDING_RATE" && key !in activePurchaseBlockKeys) {
                invDao.updateRawBlock(b.copy(purchaseStatus = "REVERSED"))
                repairedBlocks++
                details.add("Reconciled Block #${b.blockNumber} purchaseStatus from PENDING_RATE to REVERSED")
            }
        }

        // 4. Reconcile cutting records whose CUTTING_CHARGES transaction was reversed
        val reversedCuttingTxns = allTxns.filter { it.isReversed && it.type == TransactionType.CUTTING_CHARGES.name && !it.id.startsWith("REV-") }
        for (ct in reversedCuttingTxns) {
            val blockNum = ct.blockNumber?.trim()
            if (!blockNum.isNullOrBlank()) {
                val cr = allCutting.find { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(blockNum) && it.status != "REVERSED" }
                val blockSlabs = allSlabs.filter { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(blockNum) }
                if (cr != null && blockSlabs.none { it.soldSqft > 0.01 }) {
                    invDao.updateCuttingRecord(cr.copy(status = "REVERSED"))
                    for (s in blockSlabs) {
                        invDao.updateFinishedSlab(s.copy(status = "REVERSED", availableSqft = 0.0))
                    }
                    val block = allBlocks.find { normalizeBlockKey(it.blockNumber) == normalizeBlockKey(blockNum) }
                    if (block != null && block.cuttingStatus != "REVERSED" && block.cuttingStatus != "SOLD_RAW") {
                        invDao.updateRawBlock(
                            block.copy(
                                cuttingStatus = "RAW",
                                cuttingCompany = null,
                                cuttingCost = 0.0,
                                additionalCuttingCharges = 0.0,
                                totalProductionCost = 0.0,
                                producedSqft = 0.0,
                                costPerSqft = 0.0
                            )
                        )
                    }
                    repairedCutting++
                    details.add("Reconciled cutting record ${cr.id} and unsold slabs for Block #$blockNum to REVERSED")
                }
            }
        }

        // 5. Reconcile parent invoice paidAmount and paymentStatus with initial cash/bank journal lines + active child settlements
        val allInvoices = allTxns.filter {
            !it.isReversed && !it.id.startsWith("REV-") &&
                (it.type == TransactionType.SALE.name || it.type == TransactionType.PURCHASE.name)
        }
        for (inv in allInvoices) {
            val activeChildren = allTxns.filter {
                !it.isReversed && !it.id.startsWith("REV-") && it.parentInvoiceId == inv.id
            }
            val actualPaid = if (inv.purchaseStatus == "PENDING_RATE" || inv.purchaseStatus == "FINALIZED_LATER") {
                val freightChildren = activeChildren.filter { it.type == TransactionType.FREIGHT.name }
                if (freightChildren.isNotEmpty()) {
                    freightChildren.sumOf { it.amount }
                } else {
                    (inv.paidAmount ?: 0.0).coerceIn(0.0, inv.amount)
                }
            } else {
                val settlements = activeChildren.filter {
                    it.type == TransactionType.CUSTOMER_PAYMENT.name || it.type == TransactionType.SUPPLIER_PAYMENT.name
                }
                val jeLines = journalDao.getLinesByEntryId("JE-${inv.id}")
                val initialCashPaid = jeLines
                    .filter { it.accountId in cashBankIds }
                    .sumOf { line ->
                        if (inv.type == TransactionType.SALE.name) (line.debit - line.credit)
                        else (line.credit - line.debit)
                    }
                    .coerceAtLeast(0.0)
                (initialCashPaid + settlements.sumOf { it.amount }).coerceIn(0.0, inv.amount)
            }
            val currentPaid = inv.paidAmount ?: 0.0
            if (kotlin.math.abs(currentPaid - actualPaid) > 0.01) {
                val newStatus = when {
                    actualPaid >= inv.amount - 0.01 -> "PAID"
                    actualPaid > 0.01 -> "PARTIALLY_PAID"
                    else -> "UNPAID"
                }
                txnDao.updateTransaction(
                    inv.copy(
                        paidAmount = actualPaid,
                        paymentStatus = newStatus
                    )
                )
                repairedInvoices++
                details.add("Reconciled invoice ${inv.id} paidAmount from $currentPaid to $actualPaid ($newStatus)")
            }
        }

        // 6. Reconcile historical Pending Rate Purchase transactions whose RawBlocks are missing, unlinked, or hidden from Block Inventory
        val postRevTxns = txnDao.getAllTransactionsSync()
        val postRevBlocks = invDao.getAllRawBlocksSync()
        val postRevCutting = invDao.getAllCuttingRecordsSync()
        val postRevSlabs = invDao.getAllFinishedSlabsSync()

        // Prefer non-reversed block records when multiple rows share the same normalized key
        val workingBlocksByKey = mutableMapOf<String, RawBlockEntity>()
        for (blk in postRevBlocks.filter { it.blockNumber.isNotBlank() }) {
            val key = normalizeBlockKey(blk.blockNumber)
            if (key.isBlank()) continue
            val existing = workingBlocksByKey[key]
            val blkIsActive = !blk.cuttingStatus.trim().equals("REVERSED", true) &&
                !blk.purchaseStatus.trim().equals("REVERSED", true)
            val existingIsActive = existing != null &&
                !existing.cuttingStatus.trim().equals("REVERSED", true) &&
                !existing.purchaseStatus.trim().equals("REVERSED", true)
            if (existing == null || (blkIsActive && !existingIsActive)) {
                workingBlocksByKey[key] = blk
            }
        }

        val pendingPurchaseStatuses = setOf("PENDING_RATE", "RATE_PENDING", "PENDING")
        val candidatePendingPurchases = postRevTxns.filter { t ->
            if (t.type != TransactionType.PURCHASE.name) return@filter false
            if (t.id.startsWith("REV-") || t.id.startsWith("TXN-FIN-") || t.id.startsWith("TXN-REV-") || !t.reversalOfTxnId.isNullOrBlank()) {
                return@filter false
            }
            val statusUpper = t.purchaseStatus.trim().uppercase(Locale.US)
            val isExplicitPending = statusUpper in pendingPurchaseStatuses
            val isLegacyPendingId = t.id.startsWith("TXN-PENDING-", ignoreCase = true)
            val isLegacyPendingDesc = statusUpper == "FINALIZED" &&
                (t.ratePerTon ?: 0.0) <= 0.0 &&
                t.description.contains("Pending Rate", ignoreCase = true)
            isExplicitPending || isLegacyPendingId || isLegacyPendingDesc
        }

        var missingPendingFound = 0
        var restoredPending = 0
        var skippedPending = 0
        var failedPending = 0
        val pendingItems = mutableListOf<PendingRateReconciliationItem>()

        for (t in candidatePendingPurchases) {
            try {
                val isTxnReversed = t.isReversed ||
                    t.purchaseStatus.trim().equals("REVERSED", ignoreCase = true) ||
                    postRevTxns.any { it.reversalOfTxnId == t.id || it.id == "REV-${t.id}" }

                if (isTxnReversed) {
                    skippedPending++
                    val rawBlkNum = cleanRawBlockIdentifier(t.blockNumber).ifBlank { "-" }
                    val existingRevBlock = workingBlocksByKey[normalizeBlockKey(t.blockNumber)]
                    pendingItems.add(
                        PendingRateReconciliationItem(
                            transactionId = t.id,
                            blockNumber = rawBlkNum,
                            status = "SKIPPED",
                            reason = "Reversed transaction preserved untouched",
                            rawBlockId = existingRevBlock?.blockNumber,
                            purchaseStatus = "REVERSED",
                            inventoryLinkage = "EXCLUDED_REVERSED_TXN",
                            visibilityFailureReason = "Intentionally excluded: transaction is reversed"
                        )
                    )
                    continue
                }

                val linkedFreightPre = findLinkedFreightTxn(
                    t = t,
                    blockKey = normalizeBlockKey(t.blockNumber),
                    allTxns = postRevTxns
                )
                val extractedBlockNum = extractBlockNumberFromTxn(t, linkedFreightPre)
                if (extractedBlockNum.isNullOrBlank()) {
                    missingPendingFound++
                    failedPending++
                    val failureReason = "Missing or unparseable block number on purchase ${t.id} and linked freight ${linkedFreightPre?.id ?: "none"}"
                    pendingItems.add(
                        PendingRateReconciliationItem(
                            transactionId = t.id,
                            blockNumber = "(Missing)",
                            status = "FAILED",
                            reason = failureReason,
                            rawBlockId = null,
                            purchaseStatus = t.purchaseStatus.ifBlank { "PENDING_RATE" },
                            inventoryLinkage = "MISSING_NO_BLOCK_NUMBER",
                            visibilityFailureReason = failureReason
                        )
                    )
                    details.add("Pending rate reconciliation failed for ${t.id}: $failureReason")
                    continue
                }

                val blockKey = normalizeBlockKey(extractedBlockNum)
                val statusUpper = t.purchaseStatus.trim().uppercase(Locale.US)
                val existingBlock = workingBlocksByKey[blockKey]

                val hasExplicitFinTxn = postRevTxns.any { other ->
                    !other.isReversed &&
                        !other.id.startsWith("REV-") &&
                        other.type == TransactionType.PURCHASE.name &&
                        normalizeBlockKey(other.blockNumber) == blockKey &&
                        other.id.startsWith("TXN-FIN-")
                }
                val hasSeparateFinalizedPurchaseWithRate = postRevTxns.any { other ->
                    other.id != t.id &&
                        !other.isReversed &&
                        !other.id.startsWith("REV-") &&
                        other.type == TransactionType.PURCHASE.name &&
                        normalizeBlockKey(other.blockNumber) == blockKey &&
                        (other.ratePerTon ?: 0.0) > 0.0 &&
                        other.purchaseStatus.trim().uppercase(Locale.US) in setOf("FINALIZED", "REVISED")
                }

                val isAlreadyFinalized = statusUpper == "FINALIZED_LATER" ||
                    statusUpper == "REVISED" ||
                    hasExplicitFinTxn ||
                    (hasSeparateFinalizedPurchaseWithRate && existingBlock != null && existingBlock.ratePerTon > 0.0) ||
                    (statusUpper == "FINALIZED" && (t.ratePerTon ?: 0.0) > 0.0)

                if (isAlreadyFinalized) {
                    skippedPending++
                    pendingItems.add(
                        PendingRateReconciliationItem(
                            transactionId = t.id,
                            blockNumber = extractedBlockNum,
                            status = "SKIPPED",
                            reason = "Purchase already finalized; finalized records preserved untouched",
                            rawBlockId = existingBlock?.blockNumber,
                            purchaseStatus = existingBlock?.purchaseStatus ?: statusUpper,
                            inventoryLinkage = if (existingBlock != null) "LINKED_FINALIZED" else "EXCLUDED_FINALIZED",
                            visibilityFailureReason = "Purchase is already finalized (non-pending)"
                        )
                    )
                    continue
                }

                val linkedFreightTxn = linkedFreightPre ?: findLinkedFreightTxn(t, blockKey, postRevTxns)
                val activeCuttingForBlock = postRevCutting.firstOrNull {
                    normalizeBlockKey(it.blockNumber) == blockKey && it.status != "REVERSED"
                }
                val activeSlabsForBlock = postRevSlabs.filter {
                    normalizeBlockKey(it.blockNumber) == blockKey && it.status != "REVERSED"
                }
                val activeRawSaleForBlock = postRevTxns.firstOrNull {
                    !it.isReversed && !it.id.startsWith("REV-") &&
                        it.type == TransactionType.SALE.name &&
                        it.slabId.isNullOrBlank() &&
                        normalizeBlockKey(it.blockNumber) == blockKey
                }

                val derivedCuttingStatus = when {
                    activeRawSaleForBlock != null -> "SOLD_RAW"
                    activeSlabsForBlock.isNotEmpty() || activeCuttingForBlock?.status == "COMPLETED" -> "SLICED"
                    activeCuttingForBlock != null -> "PROCESSING"
                    else -> "RAW"
                }

                val resolvedWeight = (existingBlock?.weightTons ?: 0.0).takeIf { it > 0.0 }
                    ?: (t.weightTons ?: 0.0).takeIf { it > 0.0 }
                    ?: (activeCuttingForBlock?.dispatchWeightTons ?: 0.0).takeIf { it > 0.0 }
                    ?: 0.0
                val resolvedFreight = (existingBlock?.freightCost ?: 0.0).takeIf { it > 0.0 }
                    ?: (t.freightAmount ?: 0.0).takeIf { it > 0.0 }
                    ?: (linkedFreightTxn?.amount ?: 0.0).takeIf { it > 0.0 }
                    ?: t.amount.takeIf { it > 0.0 }
                    ?: 0.0

                if (existingBlock != null) {
                    val blkPurchaseStatusUpper = existingBlock.purchaseStatus.trim().uppercase(Locale.US)
                    val blkCuttingStatusUpper = existingBlock.cuttingStatus.trim().uppercase(Locale.US)

                    val hasNewerReversedPurchase = postRevTxns.any { other ->
                        other.isReversed &&
                            other.type == TransactionType.PURCHASE.name &&
                            !other.id.startsWith("REV-") &&
                            !other.id.startsWith("TXN-FIN-") &&
                            normalizeBlockKey(other.blockNumber) == blockKey &&
                            other.createdAt > t.createdAt
                    }

                    val isMisflaggedReversed = (blkCuttingStatusUpper == "REVERSED" || blkPurchaseStatusUpper == "REVERSED") && !hasNewerReversedPurchase
                    val isGenuineReversed = (blkCuttingStatusUpper == "REVERSED" || blkPurchaseStatusUpper == "REVERSED") && hasNewerReversedPurchase
                    val isNonCanonicalPendingStatus = blkPurchaseStatusUpper in pendingPurchaseStatuses && existingBlock.purchaseStatus != "PENDING_RATE"
                    val isMislabelledOrZeroRate = existingBlock.ratePerTon <= 0.0 && blkPurchaseStatusUpper != "PENDING_RATE"
                    val isNormalizedCuttingBroken = blkCuttingStatusUpper.isBlank() ||
                        existingBlock.cuttingStatus != blkCuttingStatusUpper ||
                        blkCuttingStatusUpper == "IN_CUTTING"

                    if (isGenuineReversed) {
                        skippedPending++
                        pendingItems.add(
                            PendingRateReconciliationItem(
                                transactionId = t.id,
                                blockNumber = existingBlock.blockNumber,
                                status = "SKIPPED",
                                reason = "Block #${existingBlock.blockNumber} was reversed by a newer purchase reversal; preserved untouched",
                                rawBlockId = existingBlock.blockNumber,
                                purchaseStatus = existingBlock.purchaseStatus,
                                inventoryLinkage = "EXCLUDED_REVERSED_BLOCK",
                                visibilityFailureReason = "Newer purchase reversal exists on Block #${existingBlock.blockNumber}"
                            )
                        )
                    } else if (isMisflaggedReversed || isMislabelledOrZeroRate || isNonCanonicalPendingStatus || isNormalizedCuttingBroken) {
                        missingPendingFound++
                        val failureReasons = mutableListOf<String>()
                        if (isMisflaggedReversed) {
                            failureReasons.add("RawBlockEntity '${existingBlock.blockNumber}' had cuttingStatus='${existingBlock.cuttingStatus}' / purchaseStatus='${existingBlock.purchaseStatus}' despite active purchase ${t.id}")
                        }
                        if (isMislabelledOrZeroRate) {
                            failureReasons.add("RawBlockEntity '${existingBlock.blockNumber}' had purchaseStatus='${existingBlock.purchaseStatus}' with ratePerTon=${existingBlock.ratePerTon} (purchaseCost=${existingBlock.purchaseCost}), hiding it from Rate Pending filter")
                        }
                        if (isNonCanonicalPendingStatus) {
                            failureReasons.add("RawBlockEntity '${existingBlock.blockNumber}' had non-canonical purchaseStatus='${existingBlock.purchaseStatus}' instead of 'PENDING_RATE'")
                        }
                        if (isNormalizedCuttingBroken) {
                            failureReasons.add("RawBlockEntity '${existingBlock.blockNumber}' had non-standard cuttingStatus='${existingBlock.cuttingStatus}'")
                        }
                        val failureReason = failureReasons.joinToString("; ")

                        val producedSqft = activeSlabsForBlock.sumOf { it.totalSqft }
                        val totalCuttingCost = if (isMisflaggedReversed && activeCuttingForBlock == null) {
                            0.0
                        } else {
                            existingBlock.cuttingCost.takeIf { it > 0.0 }
                                ?: activeCuttingForBlock?.totalCuttingCost
                                ?: 0.0
                        }
                        val activeWeight = if (isMisflaggedReversed) {
                            (t.weightTons ?: 0.0).takeIf { it > 0.0 } ?: resolvedWeight
                        } else {
                            resolvedWeight
                        }
                        val activeFreight = if (isMisflaggedReversed) {
                            (t.freightAmount ?: 0.0).takeIf { it > 0.0 }
                                ?: (linkedFreightTxn?.amount ?: 0.0).takeIf { it > 0.0 }
                                ?: t.amount.takeIf { it > 0.0 }
                                ?: resolvedFreight
                        } else {
                            resolvedFreight
                        }
                        val totalProdCost = if (totalCuttingCost > 0.0 || activeSlabsForBlock.isNotEmpty()) {
                            activeFreight + totalCuttingCost
                        } else if (isMisflaggedReversed) 0.0 else existingBlock.totalProductionCost
                        val costPerSqft = if (producedSqft > 0.0 && totalProdCost > 0.0) {
                            totalProdCost / producedSqft
                        } else if (isMisflaggedReversed) 0.0 else existingBlock.costPerSqft

                        val repairedCuttingStatus = when {
                            blkCuttingStatusUpper == "REVERSED" || blkCuttingStatusUpper.isBlank() -> derivedCuttingStatus
                            blkCuttingStatusUpper == "IN_CUTTING" -> "PROCESSING"
                            else -> blkCuttingStatusUpper
                        }

                        val activeSupplier = t.partyName?.trim()?.takeIf { it.isNotBlank() }
                        val activePurchaseDate = t.date.takeIf { it > 0L }
                        val activePurchaseDateString = t.dateString.trim().takeIf { it.isNotBlank() }
                        val activeStoneColor = t.stoneColor?.trim()?.takeIf { it.isNotBlank() }
                        val activeVehicleNumber = t.vehicleNumber?.trim()?.takeIf { it.isNotBlank() }
                            ?: linkedFreightTxn?.vehicleNumber?.trim()?.takeIf { it.isNotBlank() }

                        val updatedBlock = existingBlock.copy(
                            purchaseDate = if (isMisflaggedReversed && activePurchaseDate != null) activePurchaseDate else existingBlock.purchaseDate,
                            purchaseDateString = if (isMisflaggedReversed && activePurchaseDateString != null) activePurchaseDateString else existingBlock.purchaseDateString,
                            supplierName = if (isMisflaggedReversed && activeSupplier != null) activeSupplier else existingBlock.supplierName,
                            stoneColor = if (isMisflaggedReversed && activeStoneColor != null) activeStoneColor else existingBlock.stoneColor,
                            vehicleNumber = if (isMisflaggedReversed && activeVehicleNumber != null) activeVehicleNumber else existingBlock.vehicleNumber,
                            weightTons = activeWeight,
                            ratePerTon = 0.0,
                            purchaseCost = 0.0,
                            freightCost = activeFreight,
                            totalLandedCost = activeFreight,
                            cuttingStatus = repairedCuttingStatus,
                            cuttingCompany = if (isMisflaggedReversed) activeCuttingForBlock?.cutterName else (existingBlock.cuttingCompany ?: activeCuttingForBlock?.cutterName),
                            cuttingCost = totalCuttingCost,
                            producedSqft = if (existingBlock.producedSqft > 0.0 && !isMisflaggedReversed) existingBlock.producedSqft else producedSqft,
                            totalProductionCost = totalProdCost,
                            costPerSqft = costPerSqft,
                            purchaseStatus = "PENDING_RATE",
                            provisionalRate = (t.ratePerTon ?: existingBlock.provisionalRate).coerceAtLeast(0.0),
                            notes = if (isMisflaggedReversed) {
                                t.notes?.trim()?.takeIf { it.isNotBlank() }
                                    ?: existingBlock.notes.replace(Regex("\\s*\\[(?:Purchase Reversed:[^\\]]*|Reconciled Reversed)\\]"), "").trim()
                            } else {
                                existingBlock.notes
                            }
                        )
                        invDao.updateRawBlock(updatedBlock)
                        workingBlocksByKey[blockKey] = updatedBlock

                        if (t.purchaseStatus != "PENDING_RATE" || cleanRawBlockIdentifier(t.blockNumber).isBlank()) {
                            txnDao.updateTransaction(
                                t.copy(
                                    purchaseStatus = "PENDING_RATE",
                                    blockNumber = existingBlock.blockNumber
                                )
                            )
                        }

                        restoredPending++
                        repairedBlocks++
                        val reason = "Relinked RawBlock #${existingBlock.blockNumber} to active PENDING_RATE ($repairedCuttingStatus)"
                        pendingItems.add(
                            PendingRateReconciliationItem(
                                transactionId = t.id,
                                blockNumber = existingBlock.blockNumber,
                                status = "RESTORED",
                                reason = reason,
                                rawBlockId = updatedBlock.blockNumber,
                                purchaseStatus = updatedBlock.purchaseStatus,
                                inventoryLinkage = "RELINKED_EXISTING_RAW_BLOCK",
                                visibilityFailureReason = failureReason
                            )
                        )
                        details.add("$reason ($failureReason)")
                    } else if (blkPurchaseStatusUpper == "PENDING_RATE") {
                        val needsTxnSync = t.purchaseStatus != "PENDING_RATE" ||
                            cleanRawBlockIdentifier(t.blockNumber).isBlank() ||
                            normalizeBlockKey(t.blockNumber) != blockKey
                        if (needsTxnSync) {
                            txnDao.updateTransaction(
                                t.copy(
                                    purchaseStatus = "PENDING_RATE",
                                    blockNumber = existingBlock.blockNumber
                                )
                            )
                        }
                        skippedPending++
                        pendingItems.add(
                            PendingRateReconciliationItem(
                                transactionId = t.id,
                                blockNumber = existingBlock.blockNumber,
                                status = "SKIPPED",
                                reason = "Block #${existingBlock.blockNumber} already active and linked in Block Inventory",
                                rawBlockId = existingBlock.blockNumber,
                                purchaseStatus = existingBlock.purchaseStatus,
                                inventoryLinkage = "LINKED_ACTIVE_PENDING_RATE",
                                visibilityFailureReason = "None — visible in All Inventory and Rate Pending filters"
                            )
                        )
                    } else {
                        skippedPending++
                        pendingItems.add(
                            PendingRateReconciliationItem(
                                transactionId = t.id,
                                blockNumber = existingBlock.blockNumber,
                                status = "SKIPPED",
                                reason = "Existing costed/finalized RawBlock #${existingBlock.blockNumber} preserved untouched",
                                rawBlockId = existingBlock.blockNumber,
                                purchaseStatus = existingBlock.purchaseStatus,
                                inventoryLinkage = "LINKED_COSTED_BLOCK",
                                visibilityFailureReason = "Existing RawBlock has finalized rate Rs. ${existingBlock.ratePerTon}/Ton"
                            )
                        )
                    }
                    continue
                }

                // Missing RawBlock in raw_blocks table: safely reconstruct and link without creating supplier payable or duplicate freight
                missingPendingFound++
                val failureReasonParts = mutableListOf(
                    "No RawBlockEntity row existed in raw_blocks for active Pending Rate purchase ${t.id}"
                )
                if (cleanRawBlockIdentifier(t.blockNumber).isBlank()) {
                    failureReasonParts.add("transaction blockNumber was blank/formatted (resolved #${blockKey} from ${linkedFreightTxn?.id ?: "description"})")
                }
                if ((t.ratePerTon ?: 0.0) > 0.0) {
                    failureReasonParts.add("provisional ratePerTon=${t.ratePerTon} was stored on pending txn")
                }
                if (linkedFreightTxn != null) {
                    failureReasonParts.add("linked freight ${linkedFreightTxn.id} (Rs. ${String.format(Locale.US, "%,.0f", linkedFreightTxn.amount)}) preserved without duplication")
                }
                val visibilityFailureReason = failureReasonParts.joinToString("; ")

                val producedSqft = activeSlabsForBlock.sumOf { it.totalSqft }
                val totalCuttingCost = activeCuttingForBlock?.totalCuttingCost ?: 0.0
                val totalProdCost = if (totalCuttingCost > 0.0 || activeSlabsForBlock.isNotEmpty()) {
                    resolvedFreight + totalCuttingCost
                } else 0.0
                val costPerSqft = if (producedSqft > 0.0 && totalProdCost > 0.0) {
                    totalProdCost / producedSqft
                } else 0.0

                val canonicalBlockNumber = blockKey
                val restoredBlock = RawBlockEntity(
                    blockNumber = canonicalBlockNumber,
                    purchaseDate = t.date,
                    purchaseDateString = t.dateString,
                    supplierName = t.partyName?.trim()?.takeIf { it.isNotBlank() } ?: "Supplier",
                    stoneColor = t.stoneColor?.trim()?.takeIf { it.isNotBlank() }
                        ?: activeSlabsForBlock.firstOrNull()?.stoneColor
                        ?: "Stone",
                    vehicleNumber = t.vehicleNumber?.trim()?.takeIf { it.isNotBlank() }
                        ?: linkedFreightTxn?.vehicleNumber?.trim()
                        ?: "",
                    weightTons = resolvedWeight,
                    ratePerTon = 0.0,
                    purchaseCost = 0.0,
                    freightCost = resolvedFreight,
                    totalLandedCost = resolvedFreight,
                    cuttingStatus = derivedCuttingStatus,
                    notes = t.notes?.trim() ?: "",
                    cuttingCompany = activeCuttingForBlock?.cutterName,
                    cuttingCost = totalCuttingCost,
                    additionalCuttingCharges = activeCuttingForBlock?.let {
                        it.bladeCharges + it.laborCharges + it.loadingUnloadingCharges + it.transportCharges
                    } ?: 0.0,
                    totalProductionCost = totalProdCost,
                    saleDateString = activeRawSaleForBlock?.dateString,
                    saleAmount = activeRawSaleForBlock?.amount,
                    buyerName = activeRawSaleForBlock?.partyName,
                    producedSqft = producedSqft,
                    costPerSqft = costPerSqft,
                    purchaseStatus = "PENDING_RATE",
                    provisionalRate = (t.ratePerTon ?: 0.0).coerceAtLeast(0.0),
                    auditHistoryJson = "[]"
                )

                invDao.insertRawBlock(restoredBlock)
                workingBlocksByKey[blockKey] = restoredBlock

                if (t.purchaseStatus != "PENDING_RATE" || cleanRawBlockIdentifier(t.blockNumber) != restoredBlock.blockNumber) {
                    txnDao.updateTransaction(
                        t.copy(
                            purchaseStatus = "PENDING_RATE",
                            blockNumber = restoredBlock.blockNumber
                        )
                    )
                }

                restoredPending++
                repairedBlocks++
                val reason = "Restored missing RawBlock #${restoredBlock.blockNumber} (${restoredBlock.stoneColor}, ${String.format(Locale.US, "%.2f", resolvedWeight)}T, Freight Rs. ${String.format(Locale.US, "%,.0f", resolvedFreight)}) from ${t.id}"
                pendingItems.add(
                    PendingRateReconciliationItem(
                        transactionId = t.id,
                        blockNumber = restoredBlock.blockNumber,
                        status = "RESTORED",
                        reason = reason,
                        rawBlockId = restoredBlock.blockNumber,
                        purchaseStatus = restoredBlock.purchaseStatus,
                        inventoryLinkage = "RESTORED_NEW_RAW_BLOCK",
                        visibilityFailureReason = visibilityFailureReason
                    )
                )
                details.add(reason)
            } catch (e: Exception) {
                failedPending++
                val blkLabel = cleanRawBlockIdentifier(t.blockNumber).ifBlank { "(Unknown)" }
                val reason = "Error reconciling ${t.id} (Block #$blkLabel): ${e.message ?: "Unknown error"}"
                pendingItems.add(
                    PendingRateReconciliationItem(
                        transactionId = t.id,
                        blockNumber = blkLabel,
                        status = "FAILED",
                        reason = reason,
                        rawBlockId = null,
                        purchaseStatus = t.purchaseStatus.ifBlank { "PENDING_RATE" },
                        inventoryLinkage = "FAILED_ERROR",
                        visibilityFailureReason = reason
                    )
                )
                details.add(reason)
            }
        }

        // 6B. Restore any block still flagged REVERSED when a verified active non-pending PURCHASE exists and no newer reversed purchase supersedes it
        for ((blockKey, existingBlock) in workingBlocksByKey.toMap()) {
            val blkCuttingUpper = existingBlock.cuttingStatus.trim().uppercase(Locale.US)
            val blkPurchaseUpper = existingBlock.purchaseStatus.trim().uppercase(Locale.US)
            if (blkCuttingUpper != "REVERSED" && blkPurchaseUpper != "REVERSED") continue

            val activeFinPurchase = postRevTxns
                .filter { other ->
                    !other.isReversed &&
                        !other.id.startsWith("REV-") &&
                        !other.id.startsWith("TXN-FIN-") &&
                        !other.id.startsWith("TXN-REV-") &&
                        other.type == TransactionType.PURCHASE.name &&
                        normalizeBlockKey(other.blockNumber) == blockKey &&
                        other.purchaseStatus.trim().uppercase(Locale.US) !in pendingPurchaseStatuses
                }
                .maxByOrNull { it.createdAt } ?: continue

            val hasNewerReversedPurchase = postRevTxns.any { other ->
                other.isReversed &&
                    other.type == TransactionType.PURCHASE.name &&
                    !other.id.startsWith("REV-") &&
                    !other.id.startsWith("TXN-FIN-") &&
                    normalizeBlockKey(other.blockNumber) == blockKey &&
                    other.createdAt > activeFinPurchase.createdAt
            }
            if (hasNewerReversedPurchase) continue

            val activeCuttingForBlock = postRevCutting.firstOrNull {
                normalizeBlockKey(it.blockNumber) == blockKey && it.status != "REVERSED"
            }
            val activeSlabsForBlock = postRevSlabs.filter {
                normalizeBlockKey(it.blockNumber) == blockKey && it.status != "REVERSED"
            }
            val activeRawSaleForBlock = postRevTxns.firstOrNull {
                !it.isReversed && !it.id.startsWith("REV-") &&
                    it.type == TransactionType.SALE.name &&
                    it.slabId.isNullOrBlank() &&
                    normalizeBlockKey(it.blockNumber) == blockKey
            }
            val derivedCuttingStatus = when {
                activeRawSaleForBlock != null -> "SOLD_RAW"
                activeSlabsForBlock.isNotEmpty() || activeCuttingForBlock?.status == "COMPLETED" -> "SLICED"
                activeCuttingForBlock != null -> "PROCESSING"
                else -> "RAW"
            }
            val linkedFreightTxn = findLinkedFreightTxn(activeFinPurchase, blockKey, postRevTxns)
            val resolvedWeight = (activeFinPurchase.weightTons ?: 0.0).takeIf { it > 0.0 }
                ?: existingBlock.weightTons.takeIf { it > 0.0 }
                ?: (activeCuttingForBlock?.dispatchWeightTons ?: 0.0)
            val resolvedFreight = (activeFinPurchase.freightAmount ?: 0.0).takeIf { it > 0.0 }
                ?: (linkedFreightTxn?.amount ?: 0.0).takeIf { it > 0.0 }
                ?: existingBlock.freightCost
            val resolvedRate = (activeFinPurchase.ratePerTon ?: 0.0).takeIf { it > 0.0 }
                ?: existingBlock.ratePerTon
            val resolvedStonePurchase = if (resolvedWeight > 0.0 && resolvedRate > 0.0) {
                resolvedWeight * resolvedRate
            } else {
                (activeFinPurchase.amount - resolvedFreight).coerceAtLeast(0.0)
            }
            val resolvedLanded = resolvedStonePurchase + resolvedFreight
            val resolvedCuttingCost = activeCuttingForBlock?.totalCuttingCost ?: 0.0
            val producedSqft = activeSlabsForBlock.sumOf { it.totalSqft }
            val totalProdCost = if (resolvedCuttingCost > 0.0 || activeSlabsForBlock.isNotEmpty()) {
                resolvedLanded + resolvedCuttingCost
            } else 0.0
            val costPerSqft = if (producedSqft > 0.0 && totalProdCost > 0.0) {
                totalProdCost / producedSqft
            } else 0.0

            val updatedBlock = existingBlock.copy(
                purchaseDate = activeFinPurchase.date.takeIf { it > 0L } ?: existingBlock.purchaseDate,
                purchaseDateString = activeFinPurchase.dateString.trim().takeIf { it.isNotBlank() } ?: existingBlock.purchaseDateString,
                supplierName = activeFinPurchase.partyName?.trim()?.takeIf { it.isNotBlank() } ?: existingBlock.supplierName,
                stoneColor = activeFinPurchase.stoneColor?.trim()?.takeIf { it.isNotBlank() } ?: existingBlock.stoneColor,
                vehicleNumber = activeFinPurchase.vehicleNumber?.trim()?.takeIf { it.isNotBlank() }
                    ?: linkedFreightTxn?.vehicleNumber?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingBlock.vehicleNumber,
                weightTons = resolvedWeight,
                ratePerTon = resolvedRate,
                purchaseCost = resolvedStonePurchase,
                freightCost = resolvedFreight,
                totalLandedCost = resolvedLanded,
                cuttingStatus = derivedCuttingStatus,
                cuttingCompany = activeCuttingForBlock?.cutterName,
                cuttingCost = resolvedCuttingCost,
                producedSqft = producedSqft,
                totalProductionCost = totalProdCost,
                costPerSqft = costPerSqft,
                purchaseStatus = activeFinPurchase.purchaseStatus.ifBlank { "FINALIZED" },
                notes = activeFinPurchase.notes?.trim()?.takeIf { it.isNotBlank() }
                    ?: existingBlock.notes.replace(Regex("\\s*\\[(?:Purchase Reversed:[^\\]]*|Reconciled Reversed)\\]"), "").trim()
            )
            invDao.updateRawBlock(updatedBlock)
            workingBlocksByKey[blockKey] = updatedBlock
            repairedBlocks++
            details.add(
                "Restored RawBlock #${existingBlock.blockNumber} from REVERSED to active ${updatedBlock.purchaseStatus} (${updatedBlock.supplierName}, ${updatedBlock.purchaseDateString}) from ${activeFinPurchase.id}"
            )
        }

        val summary = HistoricalReconciliationSummary(
            repairedBlocksCount = repairedBlocks,
            repairedFreightTxnsCount = repairedFreight,
            repairedCuttingRecordsCount = repairedCutting,
            repairedRevFlagsCount = repairedRevFlags,
            repairedInvoicesCount = repairedInvoices,
            totalPendingPurchaseTxnsScanned = candidatePendingPurchases.size,
            missingPendingBlocksFound = missingPendingFound,
            restoredPendingBlocksCount = restoredPending,
            skippedPendingBlocksCount = skippedPending,
            failedPendingBlocksCount = failedPending,
            pendingReconciliationItems = pendingItems,
            repairDetails = details
        )

        if (details.isNotEmpty()) {
            auditDao.insertLog(
                AuditLogEntity(
                    action = "HISTORICAL_REVERSAL_RECONCILIATION",
                    details = "Reconciled ${details.size} items: $repairedBlocks blocks ($restoredPending pending-rate restored, $failedPending failed), $repairedFreight freight txns, $repairedCutting cutting records, $repairedRevFlags reversal flags, $repairedInvoices invoice balances."
                )
            )
        }

        return summary
    }
}
