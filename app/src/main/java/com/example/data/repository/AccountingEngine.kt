package com.example.data.repository

import com.example.data.dao.AccountDao
import com.example.data.dao.InventoryDao
import com.example.data.dao.JournalDao
import com.example.data.dao.TransactionDao
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.BulkSlabItemInput
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.RawBlockEntity
import com.example.data.model.ReversalResult
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

class AccountingEngine(
    private val accountDao: AccountDao,
    private val transactionDao: TransactionDao,
    private val journalDao: JournalDao,
    private val inventoryDao: InventoryDao,
    private val stoneColorDao: com.example.data.dao.StoneColorDao
) {

    suspend fun getOrCreateAccountForParty(
        partyName: String,
        isCustomer: Boolean
    ): AccountEntity {
        val cleanName = partyName.trim()
        val accountName = if (isCustomer) "$cleanName – Customer Receivable" else "$cleanName – Supplier Payable"
        val existing = accountDao.getAccountByName(accountName)
        if (existing != null) return existing

        val safeId = "acc_" + (if (isCustomer) "cust_" else "supp_") + cleanName.lowercase().replace("[^a-z0-9]".toRegex(), "_")
        val code = if (isCustomer) "1200-" + (cleanName.take(3).uppercase()) else "2100-" + (cleanName.take(3).uppercase())
        val newAccount = AccountEntity(
            id = safeId,
            code = code,
            name = accountName,
            category = if (isCustomer) AccountCategory.ASSET.name else AccountCategory.LIABILITY.name,
            subCategory = if (isCustomer) AccountSubCategory.RECEIVABLE.name else AccountSubCategory.PAYABLE.name,
            partyType = if (isCustomer) "CUSTOMER" else "SUPPLIER",
            isSystem = false,
            isActive = true
        )
        accountDao.insertAccount(newAccount)
        return newAccount
    }

    suspend fun getOrCreateCutterAccount(cutterName: String): AccountEntity {
        val cleanName = cutterName.trim()
        val accountName = "$cleanName – Cutting Payable"
        val existing = accountDao.getAccountByName(accountName)
        if (existing != null) return existing

        val safeId = "acc_cutter_" + cleanName.lowercase().replace("[^a-z0-9]".toRegex(), "_")
        val code = "2200-" + cleanName.take(3).uppercase()
        val newAccount = AccountEntity(
            id = safeId,
            code = code,
            name = accountName,
            category = AccountCategory.LIABILITY.name,
            subCategory = AccountSubCategory.PAYABLE.name,
            partyType = "CUTTING_COMPANY",
            isSystem = false,
            isActive = true
        )
        accountDao.insertAccount(newAccount)
        return newAccount
    }

    suspend fun getOrCreateExpenseAccount(categoryName: String): AccountEntity {
        val cleanName = categoryName.trim()
        val accountName = if (cleanName.endsWith("Expense", ignoreCase = true)) cleanName else "$cleanName Expense"
        val existing = accountDao.getAccountByName(accountName)
        if (existing != null) return existing

        val safeId = "acc_exp_" + cleanName.lowercase().replace("[^a-z0-9]".toRegex(), "_")
        val code = "6" + (cleanName.take(3).uppercase())
        val newAccount = AccountEntity(
            id = safeId,
            code = code,
            name = accountName,
            category = AccountCategory.EXPENSE.name,
            subCategory = AccountSubCategory.OPERATING_EXPENSE.name,
            partyType = "EXPENSE_PARTY",
            isSystem = false,
            isActive = true
        )
        accountDao.insertAccount(newAccount)
        return newAccount
    }

    suspend fun postTransaction(txn: TransactionEntity) {
        val existingTxn = transactionDao.getTransactionById(txn.id)

        // Prevent duplicate purchases of the same block
        if (txn.type == TransactionType.PURCHASE.name && !txn.blockNumber.isNullOrBlank()) {
            val existingBlock = inventoryDao.getRawBlock(txn.blockNumber)
            if (existingBlock != null && existingBlock.cuttingStatus != "SOLD_RAW" && txn.id != ("TXN-" + txn.blockNumber)) {
                if (existingTxn == null) {
                    // Block already registered under another transaction
                }
            }
        }

        // 0. Validate stock & snapshot prior allocations BEFORE writing anything
        val plannedSale = if (txn.type == TransactionType.SALE.name) {
            prepareAndValidateSale(txn, existingTxn)
        } else null

        // 1. Calculate payment status and assign invoice number
        val calcPaymentStatus = when {
            (txn.paidAmount ?: 0.0) >= txn.amount - 0.01 -> "PAID"
            (txn.paidAmount ?: 0.0) <= 0.01 -> "UNPAID"
            else -> "PARTIALLY_PAID"
        }
        val toInsert = txn.copy(
            invoiceNumber = txn.invoiceNumber ?: txn.id,
            paymentStatus = txn.paymentStatus ?: calcPaymentStatus
        )
        transactionDao.insertTransaction(toInsert)

        // If this is a payment linked to a parent invoice, update parent invoice paidAmount & status
        // using delta vs existingTxn so editing an installment never double-adds.
        if (!txn.parentInvoiceId.isNullOrBlank() &&
            (txn.type == TransactionType.CUSTOMER_PAYMENT.name || txn.type == TransactionType.SUPPLIER_PAYMENT.name)
        ) {
            val parent = transactionDao.getTransactionById(txn.parentInvoiceId)
            if (parent != null) {
                val delta = txn.amount - (existingTxn?.amount ?: 0.0)
                val newPaid = ((parent.paidAmount ?: 0.0) + delta).coerceIn(0.0, parent.amount)
                val newStatus = when {
                    newPaid >= parent.amount - 0.01 -> "PAID"
                    newPaid > 0.01 -> "PARTIALLY_PAID"
                    else -> "UNPAID"
                }
                transactionDao.updateTransaction(
                    parent.copy(
                        paidAmount = newPaid,
                        paymentStatus = newStatus
                    )
                )
            }
        }

        // 2. Clear old journal lines if re-posting/editing
        val journalEntryId = "JE-" + txn.id
        journalDao.deleteLinesByEntryId(journalEntryId)
        journalDao.deleteJournalEntry(journalEntryId)

        val journalLines = mutableListOf<JournalLineEntity>()
        var saleAllocTagSuffix = ""
        val cashAccId = txn.cashAccountId ?: "acc_cash_muhammad"
        val cashAcc = accountDao.getAccountById(cashAccId)
        val cashAccName = cashAcc?.name ?: "Muhammad Cash Account"

        when (txn.type) {
            TransactionType.PURCHASE.name -> {
                val supplierName = txn.partyName?.takeIf { it.isNotBlank() } ?: "Supplier"
                val supplierAcc = getOrCreateAccountForParty(supplierName, isCustomer = false)
                val landedCost = txn.amount
                val freight = txn.freightAmount ?: 0.0
                val weight = txn.weightTons ?: 0.0
                val rate = txn.ratePerTon ?: 0.0
                val stonePurchaseAmount = if (txn.purchaseStatus == "PENDING_RATE") {
                    0.0
                } else if (weight > 0 && rate > 0) {
                    weight * rate
                } else if (freight > 0 && landedCost > freight) {
                    landedCost - freight
                } else {
                    landedCost
                }
                val actualLandedCost = stonePurchaseAmount + freight

                if (txn.purchaseStatus == "PENDING_RATE") {
                    // Freight on a pending-rate block purchase is ALWAYS paid immediately from the
                    // selected Cash/Bank account and recorded as Freight Expense via a single linked
                    // FREIGHT transaction (deterministic ID prevents duplicates on edit/finalize/revise).
                    val normalizedBlockNum = txn.blockNumber?.trim()?.uppercase(Locale.US) ?: ""
                    val immediateFreight = freight.coerceAtLeast(0.0)
                    val freightCashAccId = cashAccId
                    val freightCashAccName = cashAccName

                    // Enforce immediate paid state on the pending purchase record itself (no Unpaid option)
                    val normalizedPendingTxn = toInsert.copy(
                        amount = immediateFreight,
                        paymentMethod = "Cash",
                        cashAccountId = if (immediateFreight > 0.0) freightCashAccId else toInsert.cashAccountId,
                        freightAmount = immediateFreight,
                        paidAmount = immediateFreight,
                        paymentStatus = if (immediateFreight > 0.0) "PAID" else "UNPAID"
                    )
                    transactionDao.insertTransaction(normalizedPendingTxn)

                    if (normalizedBlockNum.isNotBlank()) {
                        val linkedFreightTxnId = "TXN-FRT-$normalizedBlockNum"
                        val linkedFreightJeId = "JE-$linkedFreightTxnId"
                        val existingLinkedFreight = transactionDao.getTransactionById(linkedFreightTxnId)
                            ?: transactionDao.getAllTransactionsSync().firstOrNull {
                                !it.isReversed && it.type == TransactionType.FREIGHT.name &&
                                    (it.parentInvoiceId == txn.id || it.blockNumber?.trim().equals(normalizedBlockNum, ignoreCase = true))
                            }

                        if (immediateFreight > 0.0) {
                            val freightTxnIdToUse = existingLinkedFreight?.id ?: linkedFreightTxnId
                            val freightJeIdToUse = "JE-$freightTxnIdToUse"

                            val freightTxn = TransactionEntity(
                                id = freightTxnIdToUse,
                                date = txn.date,
                                dateString = txn.dateString,
                                type = TransactionType.FREIGHT.name,
                                partyName = supplierName,
                                description = "Freight Paid for Pending Block #$normalizedBlockNum (${txn.vehicleNumber?.takeIf { it.isNotBlank() } ?: supplierName})",
                                amount = immediateFreight,
                                paymentMethod = "Cash",
                                cashAccountId = freightCashAccId,
                                stoneColor = txn.stoneColor,
                                blockNumber = normalizedBlockNum,
                                vehicleNumber = txn.vehicleNumber,
                                freightAmount = immediateFreight,
                                paidAmount = immediateFreight,
                                notes = txn.notes,
                                parentInvoiceId = txn.id,
                                paymentStatus = "PAID",
                                purchaseStatus = "FINALIZED"
                            )
                            transactionDao.insertTransaction(freightTxn)

                            // Replace any previous journal entry for this freight transaction to guarantee zero duplicates
                            journalDao.deleteLinesByEntryId(freightJeIdToUse)
                            journalDao.deleteJournalEntry(freightJeIdToUse)

                            val freightLines = listOf(
                                JournalLineEntity(
                                    journalEntryId = freightJeIdToUse,
                                    accountId = "acc_exp_freight",
                                    accountName = "Freight & Transportation Expense",
                                    debit = immediateFreight,
                                    credit = 0.0,
                                    description = "Freight Expense for pending block #$normalizedBlockNum"
                                ),
                                JournalLineEntity(
                                    journalEntryId = freightJeIdToUse,
                                    accountId = freightCashAccId,
                                    accountName = freightCashAccName,
                                    debit = 0.0,
                                    credit = immediateFreight,
                                    description = "Freight paid from $freightCashAccName for block #$normalizedBlockNum"
                                )
                            )
                            journalDao.insertJournalEntry(
                                JournalEntryEntity(
                                    id = freightJeIdToUse,
                                    transactionId = freightTxnIdToUse,
                                    date = txn.date,
                                    reference = freightTxnIdToUse,
                                    description = "Freight Expense for Pending Block #$normalizedBlockNum"
                                )
                            )
                            journalDao.insertJournalLines(freightLines)
                        } else if (existingLinkedFreight != null && !existingLinkedFreight.isReversed) {
                            // Freight edited down to 0: remove old freight expense journal & transaction cleanly
                            val oldJeId = "JE-${existingLinkedFreight.id}"
                            journalDao.deleteLinesByEntryId(oldJeId)
                            journalDao.deleteJournalEntry(oldJeId)
                            transactionDao.deleteTransaction(existingLinkedFreight.id)
                        }
                    } else if (immediateFreight > 0.0) {
                        // Fallback when no blockNumber is present: still record Freight Expense -> Cash immediately
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = "acc_exp_freight",
                                accountName = "Freight & Transportation Expense",
                                debit = immediateFreight,
                                credit = 0.0,
                                description = "Freight Expense for pending block purchase"
                            )
                        )
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = freightCashAccId,
                                accountName = freightCashAccName,
                                debit = 0.0,
                                credit = immediateFreight,
                                description = "Freight paid from $freightCashAccName"
                            )
                        )
                    }
                } else {
                    // Freight on every normal raw block purchase is ALWAYS paid immediately from the
                    // selected Cash/Bank account (Freight Payable must remain 0).
                    val freightCashAccId = txn.targetCashAccountId?.takeIf { it.isNotBlank() } ?: cashAccId
                    val freightCashAcc = accountDao.getAccountById(freightCashAccId)
                    val freightCashAccName = freightCashAcc?.name ?: cashAccName
                    val freightPaidByUs = freight.coerceAtLeast(0.0)

                    // Paid amount allocated to stone purchase (never treat immediate freight as stone payment)
                    val totalPaid = (txn.paidAmount ?: 0.0).coerceAtLeast(0.0)
                    val isCreditStone = txn.paymentMethod.equals("Credit", ignoreCase = true)
                    val paidForStone = when {
                        totalPaid >= actualLandedCost - 0.01 -> stonePurchaseAmount
                        isCreditStone && totalPaid <= freightPaidByUs + 0.01 -> 0.0
                        else -> (totalPaid - freightPaidByUs).coerceIn(0.0, stonePurchaseAmount)
                    }
                    val supplierPayable = (stonePurchaseAmount - paidForStone).coerceAtLeast(0.0)
                    val effectiveTotalPaid = (paidForStone + freightPaidByUs).coerceAtMost(actualLandedCost)
                    val effectivePaymentStatus = when {
                        actualLandedCost > 0.0 && supplierPayable <= 0.01 -> "PAID"
                        effectiveTotalPaid > 0.01 -> "PARTIALLY_PAID"
                        else -> "UNPAID"
                    }
                    val effectivePrimaryCashId = when {
                        paidForStone <= 0.01 && freightPaidByUs > 0.01 -> freightCashAccId
                        else -> toInsert.cashAccountId
                    }
                    val effectiveFreightTargetId = if (freightPaidByUs > 0.01) freightCashAccId else toInsert.targetCashAccountId

                    transactionDao.insertTransaction(
                        toInsert.copy(
                            amount = actualLandedCost,
                            paidAmount = effectiveTotalPaid,
                            paymentStatus = effectivePaymentStatus,
                            cashAccountId = effectivePrimaryCashId,
                            targetCashAccountId = effectiveFreightTargetId
                        )
                    )

                    // 1. Debit Raw Block Inventory with full landed cost (Stone Amount + Freight)
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = "acc_inv_raw_blocks",
                            accountName = "Raw Block Inventory",
                            debit = actualLandedCost,
                            credit = 0.0,
                            description = "Purchase of ${txn.stoneColor ?: "Stone"} Block ${txn.blockNumber ?: ""} from $supplierName"
                        )
                    )

                    // 2. Credit Supplier Payable for stone amount only (freight must NEVER increase supplier payable)
                    if (supplierPayable > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = supplierAcc.id,
                                accountName = supplierAcc.name,
                                debit = 0.0,
                                credit = supplierPayable,
                                description = "Stone Payable for block ${txn.blockNumber ?: ""} to $supplierName (Excl. Freight)"
                            )
                        )
                    }

                    // 3. Credit Cash/Bank for stone paid amount
                    if (paidForStone > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = cashAccId,
                                accountName = cashAccName,
                                debit = 0.0,
                                credit = paidForStone,
                                description = "Cash paid to $supplierName for block ${txn.blockNumber ?: ""}"
                            )
                        )
                    }

                    // 4. Credit selected Cash/Bank account immediately for full freight amount (no Freight Payable)
                    if (freightPaidByUs > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = freightCashAccId,
                                accountName = freightCashAccName,
                                debit = 0.0,
                                credit = freightPaidByUs,
                                description = "Freight paid immediately from $freightCashAccName for block ${txn.blockNumber ?: ""} (Vehicle: ${txn.vehicleNumber ?: "-"})"
                            )
                        )
                    }
                }

                // Update or Insert Raw Block Stock
                if (!txn.blockNumber.isNullOrBlank()) {
                    val normalizedBlockNum = txn.blockNumber.trim().uppercase(Locale.US)
                    val existing = inventoryDao.getRawBlock(normalizedBlockNum) ?: inventoryDao.getRawBlock(txn.blockNumber)
                    val isFinOrRevTxn = txn.id.startsWith("TXN-FIN-") || txn.id.startsWith("TXN-REV-")
                    val isAlreadyFinalizedPendingEdit = txn.purchaseStatus == "FINALIZED_LATER" && existing != null && existing.purchaseStatus != "PENDING_RATE"
                    if (!isAlreadyFinalizedPendingEdit) {
                        val existingIsReversed = existing != null && (
                            existing.cuttingStatus.trim().equals("REVERSED", ignoreCase = true) ||
                                existing.purchaseStatus.trim().equals("REVERSED", ignoreCase = true)
                            )
                        val activeExisting = if (existingIsReversed && !txn.isReversed && !isFinOrRevTxn) null else existing
                        val useTxnIdentity = !isFinOrRevTxn && !txn.isReversed
                        val preservedFreight = if (isFinOrRevTxn) (activeExisting?.freightCost ?: freight) else freight
                        val preservedLanded = stonePurchaseAmount + preservedFreight
                        val rawBlock = RawBlockEntity(
                            blockNumber = existing?.blockNumber ?: normalizedBlockNum,
                            purchaseDate = if (useTxnIdentity) txn.date else (activeExisting?.purchaseDate ?: txn.date),
                            purchaseDateString = if (useTxnIdentity) txn.dateString else (activeExisting?.purchaseDateString ?: txn.dateString),
                            supplierName = if (useTxnIdentity) supplierName else (activeExisting?.supplierName?.takeIf { it.isNotBlank() } ?: supplierName),
                            stoneColor = txn.stoneColor ?: activeExisting?.stoneColor ?: "Stone",
                            vehicleNumber = txn.vehicleNumber ?: activeExisting?.vehicleNumber ?: "",
                            weightTons = if (weight > 0) weight else activeExisting?.weightTons ?: 0.0,
                            ratePerTon = if (txn.purchaseStatus == "PENDING_RATE") 0.0 else if (rate > 0) rate else activeExisting?.ratePerTon ?: 0.0,
                            purchaseCost = stonePurchaseAmount,
                            freightCost = preservedFreight,
                            totalLandedCost = preservedLanded,
                            cuttingStatus = activeExisting?.cuttingStatus ?: "RAW",
                            notes = txn.notes ?: activeExisting?.notes ?: "",
                            cuttingCompany = activeExisting?.cuttingCompany,
                            cuttingCost = activeExisting?.cuttingCost ?: 0.0,
                            additionalCuttingCharges = activeExisting?.additionalCuttingCharges ?: 0.0,
                            totalProductionCost = activeExisting?.totalProductionCost ?: 0.0,
                            saleDateString = activeExisting?.saleDateString,
                            saleAmount = activeExisting?.saleAmount,
                            buyerName = activeExisting?.buyerName,
                            producedSqft = activeExisting?.producedSqft ?: 0.0,
                            costPerSqft = activeExisting?.costPerSqft ?: 0.0,
                            purchaseStatus = txn.purchaseStatus,
                            provisionalRate = activeExisting?.provisionalRate ?: 0.0,
                            auditHistoryJson = activeExisting?.auditHistoryJson ?: "[]"
                        )
                        inventoryDao.insertRawBlock(rawBlock)
                    }
                }
            }

            TransactionType.SALE.name -> {
                val customerName = txn.partyName?.takeIf { it.isNotBlank() } ?: "Customer"
                val customerAcc = getOrCreateAccountForParty(customerName, isCustomer = true)
                val saleAmount = txn.amount
                val paid = txn.paidAmount ?: 0.0
                val receivable = (saleAmount - paid).coerceAtLeast(0.0)

                // Debit Cash for received portion
                if (paid > 0.0) {
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = cashAccId,
                            accountName = cashAccName,
                            debit = paid,
                            credit = 0.0,
                            description = "Cash received on sale to $customerName"
                        )
                    )
                }

                // Debit Customer Receivable for remaining
                if (receivable > 0.0) {
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = customerAcc.id,
                            accountName = customerAcc.name,
                            debit = receivable,
                            credit = 0.0,
                            description = "Credit balance receivable from $customerName"
                        )
                    )
                }

                val plan = plannedSale ?: prepareAndValidateSale(txn, existingTxn)

                // Restore any prior raw block if switching away from that raw block
                val oldBlock = plan.oldRawBlock
                if (oldBlock != null &&
                    (!plan.isRawBlockSale || !oldBlock.blockNumber.trim().equals(plan.newRawBlock?.blockNumber?.trim(), ignoreCase = true)) &&
                    oldBlock.cuttingStatus == "SOLD_RAW" &&
                    oldBlock.purchaseStatus != "REVERSED"
                ) {
                    inventoryDao.updateRawBlock(
                        oldBlock.copy(
                            cuttingStatus = "RAW",
                            saleDateString = null,
                            saleAmount = null,
                            buyerName = null
                        )
                    )
                }

                // Restore any previously deducted slabs that are no longer part of the new sale
                val newAllocIds = plan.newSlabAllocations.map { it.slab.slabId }.toSet()
                for ((oldSlabId, _) in plan.oldSlabAllocations) {
                    if (plan.isRawBlockSale || oldSlabId !in newAllocIds) {
                        val oldSlab = plan.slabsById[oldSlabId] ?: continue
                        val baseSold = plan.baseSoldById[oldSlabId] ?: 0.0
                        val baseAvail = plan.baseAvailById[oldSlabId] ?: oldSlab.totalSqft
                        val basePieces = plan.basePiecesById[oldSlabId] ?: oldSlab.quantityPieces
                        val restoredStatus = when {
                            baseAvail <= 0.01 -> "SOLD_OUT"
                            baseSold > 0.01 -> "PARTIALLY_SOLD"
                            else -> "IN_STOCK"
                        }
                        inventoryDao.updateFinishedSlab(
                            oldSlab.copy(
                                soldSqft = baseSold,
                                availableSqft = baseAvail,
                                quantityPieces = basePieces,
                                status = restoredStatus
                            )
                        )
                    }
                }

                if (plan.isRawBlockSale) {
                    val block = plan.newRawBlock
                    // Credit Raw Block Sales Revenue
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = "acc_rev_raw_blocks",
                            accountName = "Raw Block Sales Revenue",
                            debit = 0.0,
                            credit = saleAmount,
                            description = "Raw Block Sale: ${block?.blockNumber ?: txn.blockNumber} (${block?.stoneColor ?: txn.stoneColor ?: ""}) to $customerName"
                        )
                    )

                    // COGS for Raw Block (exclude freight if already expensed via linked FREIGHT txn)
                    if (block != null) {
                        val hasExpensedFreight = hasLinkedFreightExpenseTxn(block.blockNumber)
                        val blockCost = if (hasExpensedFreight) block.purchaseCost else block.totalLandedCost
                        if (blockCost > 0.001) {
                            journalLines.add(
                                JournalLineEntity(
                                    journalEntryId = journalEntryId,
                                    accountId = "acc_cogs_raw_blocks",
                                    accountName = "Raw Block Cost of Goods Sold",
                                    debit = blockCost,
                                    credit = 0.0,
                                    description = "COGS for sold raw block ${block.blockNumber}"
                                )
                            )
                            journalLines.add(
                                JournalLineEntity(
                                    journalEntryId = journalEntryId,
                                    accountId = "acc_inv_raw_blocks",
                                    accountName = "Raw Block Inventory",
                                    debit = 0.0,
                                    credit = blockCost,
                                    description = "Inventory reduction for sold raw block ${block.blockNumber}"
                                )
                            )
                        }

                        // Update raw block status to SOLD_RAW and prevent future duplicate sales
                        inventoryDao.updateRawBlock(
                            block.copy(
                                cuttingStatus = "SOLD_RAW",
                                saleDateString = txn.dateString,
                                saleAmount = saleAmount,
                                buyerName = customerName
                            )
                        )
                    }
                } else {
                    // Standard FINISHED SLAB SALE
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = "acc_rev_sales",
                            accountName = "Finished Slab Sales Revenue",
                            debit = 0.0,
                            credit = saleAmount,
                            description = "Slab Sale to $customerName (${txn.stoneColor ?: "Slabs"}, ${txn.squareFeet ?: 0.0} sqft)"
                        )
                    )

                    var totalCogs = 0.0
                    for (alloc in plan.newSlabAllocations) {
                        val slab = alloc.slab
                        val baseSold = plan.baseSoldById[slab.slabId] ?: 0.0
                        val baseAvail = plan.baseAvailById[slab.slabId] ?: slab.availableSqft
                        val basePieces = plan.basePiecesById[slab.slabId] ?: slab.quantityPieces
                        val newSold = (baseSold + alloc.soldSqft).coerceIn(0.0, slab.totalSqft)
                        val newAvailable = (slab.totalSqft - newSold).coerceAtLeast(0.0)
                        val (newPieces, _) = computeRemainingPieces(slab, baseAvail, basePieces, newAvailable)
                        val newStatus = when {
                            newAvailable <= 0.01 -> "SOLD_OUT"
                            newSold > 0.01 -> "PARTIALLY_SOLD"
                            else -> "IN_STOCK"
                        }
                        if (kotlin.math.abs(newSold - slab.soldSqft) > 0.0001 ||
                            kotlin.math.abs(newAvailable - slab.availableSqft) > 0.0001 ||
                            newPieces != slab.quantityPieces ||
                            newStatus != slab.status
                        ) {
                            inventoryDao.updateFinishedSlab(
                                slab.copy(
                                    soldSqft = newSold,
                                    availableSqft = newAvailable,
                                    quantityPieces = newPieces,
                                    status = newStatus
                                )
                            )
                        }
                        totalCogs += alloc.soldSqft * slab.costPerSqft
                    }

                    if (plan.newSlabAllocations.isNotEmpty()) {
                        saleAllocTagSuffix = " " + encodeSlabAllocTag(plan.newSlabAllocations)
                    }

                    val slabIdSummary = plan.newSlabAllocations.joinToString(",") { it.slab.slabId }
                        .ifBlank { txn.slabId ?: "" }
                    if (totalCogs > 0.001) {
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = "acc_cogs_stone",
                                accountName = "Finished Slab Cost of Goods Sold",
                                debit = totalCogs,
                                credit = 0.0,
                                description = "COGS for sold slabs ($slabIdSummary)"
                            )
                        )
                        journalLines.add(
                            JournalLineEntity(
                                journalEntryId = journalEntryId,
                                accountId = "acc_inv_finished_slabs",
                                accountName = "Finished Slab Inventory",
                                debit = 0.0,
                                credit = totalCogs,
                                description = "Inventory reduction for sold slabs ($slabIdSummary)"
                            )
                        )
                    }
                }
            }

            TransactionType.CUSTOMER_PAYMENT.name -> {
                val customerName = txn.partyName?.takeIf { it.isNotBlank() } ?: "Customer"
                val customerAcc = getOrCreateAccountForParty(customerName, isCustomer = true)

                // Debit Cash
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Payment received from $customerName"
                    )
                )
                // Credit Customer Receivable
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = customerAcc.id,
                        accountName = customerAcc.name,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Payment received from $customerName"
                    )
                )
            }

            TransactionType.SUPPLIER_PAYMENT.name -> {
                val supplierName = txn.partyName?.takeIf { it.isNotBlank() } ?: "Supplier"
                val isCutter = txn.notes?.contains("Cutter", ignoreCase = true) == true
                val payableAcc = if (isCutter) getOrCreateCutterAccount(supplierName) else getOrCreateAccountForParty(supplierName, isCustomer = false)

                // Debit Supplier/Cutter Payable
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = payableAcc.id,
                        accountName = payableAcc.name,
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Payment made to $supplierName"
                    )
                )
                // Credit Cash
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Cash paid to $supplierName"
                    )
                )
            }

            TransactionType.CASH_RECEIVED.name -> {
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = txn.amount,
                        credit = 0.0,
                        description = txn.description.ifBlank { "Cash Received" }
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_rev_other",
                        accountName = "Other Income",
                        debit = 0.0,
                        credit = txn.amount,
                        description = txn.description.ifBlank { "Other Income" }
                    )
                )
            }

            TransactionType.CASH_EXPENSE.name -> {
                val categoryName = txn.description.ifBlank { txn.partyName ?: "General" }
                val expenseAcc = getOrCreateExpenseAccount(categoryName)

                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = expenseAcc.id,
                        accountName = expenseAcc.name,
                        debit = txn.amount,
                        credit = 0.0,
                        description = txn.description
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Paid from $cashAccName for ${txn.description}"
                    )
                )
            }

            TransactionType.FREIGHT.name -> {
                val normalizedPaid = txn.amount
                transactionDao.insertTransaction(
                    toInsert.copy(
                        paymentMethod = "Cash",
                        cashAccountId = cashAccId,
                        freightAmount = normalizedPaid,
                        paidAmount = normalizedPaid,
                        paymentStatus = if (normalizedPaid > 0.0) "PAID" else "UNPAID"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_exp_freight",
                        accountName = "Freight & Transportation Expense",
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Freight for ${txn.blockNumber ?: "Stone"}: ${txn.description}"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Paid freight from $cashAccName"
                    )
                )
                // If linked to a pending-rate block purchase, keep block landed cost & parent purchase synced
                if (!txn.blockNumber.isNullOrBlank() && (!txn.parentInvoiceId.isNullOrBlank() || txn.id.startsWith("TXN-FRT-"))) {
                    val blk = inventoryDao.getRawBlock(txn.blockNumber)
                        ?: inventoryDao.getRawBlock(txn.blockNumber.trim().uppercase(Locale.US))
                    if (blk != null && blk.purchaseStatus == "PENDING_RATE") {
                        inventoryDao.updateRawBlock(
                            blk.copy(
                                freightCost = txn.amount,
                                totalLandedCost = blk.purchaseCost + txn.amount
                            )
                        )
                    }
                    if (!txn.parentInvoiceId.isNullOrBlank()) {
                        val parentPurchase = transactionDao.getTransactionById(txn.parentInvoiceId)
                        if (parentPurchase != null && parentPurchase.type == TransactionType.PURCHASE.name && parentPurchase.purchaseStatus == "PENDING_RATE") {
                            transactionDao.updateTransaction(
                                parentPurchase.copy(
                                    amount = txn.amount,
                                    freightAmount = txn.amount,
                                    paidAmount = txn.amount,
                                    cashAccountId = cashAccId,
                                    paymentMethod = "Cash",
                                    paymentStatus = if (txn.amount > 0.0) "PAID" else "UNPAID"
                                )
                            )
                        }
                    }
                }
            }

            TransactionType.CUTTING_CHARGES.name -> {
                val cutterName = txn.partyName?.takeIf { it.isNotBlank() } ?: "Cutting Company"
                val cutterAcc = getOrCreateCutterAccount(cutterName)
                val totalCharges = txn.amount
                val paid = txn.paidAmount ?: 0.0

                // Debit Cutting Charges / WIP
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = totalCharges,
                        credit = 0.0,
                        description = "Cutting charges for block ${txn.blockNumber ?: ""} at $cutterName"
                    )
                )

                // Credit Cutter Payable for total billed
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cutterAcc.id,
                        accountName = cutterAcc.name,
                        debit = 0.0,
                        credit = totalCharges,
                        description = "Cutting bill for block ${txn.blockNumber ?: ""} at $cutterName"
                    )
                )

                // Credit Cash and Debit Cutter for immediate payment made
                if (paid > 0.0) {
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = cutterAcc.id,
                            accountName = cutterAcc.name,
                            debit = paid,
                            credit = 0.0,
                            description = "Payment made for cutting to $cutterName"
                        )
                    )
                    journalLines.add(
                        JournalLineEntity(
                            journalEntryId = journalEntryId,
                            accountId = cashAccId,
                            accountName = cashAccName,
                            debit = 0.0,
                            credit = paid,
                            description = "Cash payment for cutting block ${txn.blockNumber ?: ""} to $cutterName"
                        )
                    )
                }

                // Update block cutting status if standalone CUTTING_CHARGES txn (sendBlockForCutting already sets block.cuttingCost)
                if (!txn.blockNumber.isNullOrBlank() && !txn.id.startsWith("TXN-CUT-")) {
                    val rawBlock = findRawBlockNormalized(txn.blockNumber)
                    if (rawBlock != null) {
                        val existingCuttingRecord = inventoryDao.getCuttingRecordByBlock(rawBlock.blockNumber)
                        val hasActiveCuttingRecord = existingCuttingRecord != null &&
                            !existingCuttingRecord.status.trim().equals("REVERSED", ignoreCase = true)

                        val newCuttingCost = if (existingTxn != null) {
                            (rawBlock.cuttingCost + (totalCharges - existingTxn.amount)).coerceAtLeast(0.0)
                        } else {
                            val isDuplicateDispatch = hasActiveCuttingRecord &&
                                totalCharges > 0.0 &&
                                (kotlin.math.abs(existingCuttingRecord!!.totalCuttingCost - totalCharges) < 0.01 ||
                                 kotlin.math.abs(rawBlock.cuttingCost - totalCharges) < 0.01)

                            if (isDuplicateDispatch) {
                                rawBlock.cuttingCost
                            } else if (rawBlock.cuttingCost == 0.0) {
                                totalCharges
                            } else {
                                rawBlock.cuttingCost + totalCharges
                            }
                        }

                        inventoryDao.updateRawBlock(
                            rawBlock.copy(
                                cuttingStatus = "PROCESSING",
                                cuttingCompany = cutterName,
                                cuttingCost = newCuttingCost
                            )
                        )
                    }
                }
            }

            TransactionType.STOCK_ADJUSTMENT.name -> {
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_exp_stock_adjustment",
                        accountName = "Stock Adjustment Expense",
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Stock Adjustment: ${txn.description}"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = if (!txn.blockNumber.isNullOrBlank()) "acc_inv_raw_blocks" else "acc_inv_finished_slabs",
                        accountName = if (!txn.blockNumber.isNullOrBlank()) "Raw Block Inventory" else "Finished Slab Inventory",
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Adjustment for ${txn.blockNumber ?: txn.slabId ?: "inventory"}"
                    )
                )
            }

            TransactionType.OWNER_INVESTMENT.name -> {
                val ownerAccId = if (cashAccId.contains("salman")) "acc_equity_salman" else "acc_equity_muhammad"
                val ownerAcc = accountDao.getAccountById(ownerAccId)
                val ownerAccName = ownerAcc?.name ?: "Owner Capital"

                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Owner capital contribution"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = ownerAccId,
                        accountName = ownerAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Capital investment by owner"
                    )
                )
            }

            TransactionType.OWNER_WITHDRAWAL.name -> {
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_equity_drawings",
                        accountName = "Owner Drawings",
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Owner withdrawal"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Cash withdrawal from $cashAccName"
                    )
                )
            }

            TransactionType.OTHER_INCOME.name -> {
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = txn.amount,
                        credit = 0.0,
                        description = txn.description
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_rev_other",
                        accountName = "Other Income",
                        debit = 0.0,
                        credit = txn.amount,
                        description = txn.description
                    )
                )
            }

            TransactionType.OTHER_EXPENSE.name -> {
                val expAcc = getOrCreateExpenseAccount(txn.description.ifBlank { "Miscellaneous" })
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = expAcc.id,
                        accountName = expAcc.name,
                        debit = txn.amount,
                        credit = 0.0,
                        description = txn.description
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = txn.description
                    )
                )
            }

            TransactionType.CASH_TRANSFER.name -> {
                val targetAccId = txn.targetCashAccountId ?: "acc_cash_salman"
                val targetAcc = accountDao.getAccountById(targetAccId)
                val targetAccName = targetAcc?.name ?: "Salman Sb Account"

                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = targetAccId,
                        accountName = targetAccName,
                        debit = txn.amount,
                        credit = 0.0,
                        description = "Transfer received from $cashAccName"
                    )
                )
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = cashAccId,
                        accountName = cashAccName,
                        debit = 0.0,
                        credit = txn.amount,
                        description = "Transfer sent to $targetAccName"
                    )
                )
            }
        }

        if (journalLines.isNotEmpty()) {
            // Verify Double Entry Balance
            val totalDebit = journalLines.sumOf { it.debit }
            val totalCredit = journalLines.sumOf { it.credit }
            val diff = Math.abs(totalDebit - totalCredit)
            if (diff > 0.01) {
                journalLines.add(
                    JournalLineEntity(
                        journalEntryId = journalEntryId,
                        accountId = "acc_suspense",
                        accountName = "Suspense & Rounding",
                        debit = if (totalCredit > totalDebit) totalCredit - totalDebit else 0.0,
                        credit = if (totalDebit > totalCredit) totalDebit - totalCredit else 0.0,
                        description = "Automatic Double-entry balancing line"
                    )
                )
            }

            val baseDesc = txn.description.ifBlank { "${txn.type}: ${txn.partyName ?: ""}" }
            val journalEntry = JournalEntryEntity(
                id = journalEntryId,
                transactionId = txn.id,
                date = txn.date,
                reference = txn.id,
                description = baseDesc + saleAllocTagSuffix
            )
            journalDao.insertJournalEntry(journalEntry)
            journalDao.insertJournalLines(journalLines)
        }
    }

    suspend fun hasLinkedFreightExpenseTxn(blockNumber: String): Boolean {
        val norm = blockNumber.trim().uppercase(Locale.US)
        if (norm.isBlank()) return false
        return transactionDao.getAllTransactionsSync().any { t ->
            !t.isReversed &&
                t.type == TransactionType.FREIGHT.name &&
                (t.id == "TXN-FRT-$norm" ||
                    (!t.parentInvoiceId.isNullOrBlank() && t.blockNumber?.trim().equals(norm, ignoreCase = true)))
        }
    }

    // WORKFLOW 1: SEND BLOCK FOR CUTTING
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
        val existingBlock = findRawBlockNormalized(blockNumber)
        if (existingBlock != null) {
            if (existingBlock.cuttingStatus == "SOLD_RAW") {
                throw IllegalStateException("Block #${existingBlock.blockNumber} has already been sold as a raw block and cannot be dispatched for cutting.")
            }
            if (existingBlock.cuttingStatus == "REVERSED" || existingBlock.purchaseStatus == "REVERSED") {
                throw IllegalStateException("Block #${existingBlock.blockNumber} purchase was reversed and cannot be dispatched for cutting.")
            }
        }

        val normalCuttingCharges = dispatchWeightTons * cuttingRatePerTon
        val additionalCharges = bladeCharges + laborCharges + loadingUnloadingCharges + transportCharges
        val totalCuttingCost = normalCuttingCharges + additionalCharges

        val recordId = "CUT-${blockNumber}-${System.currentTimeMillis().toString().takeLast(4)}"
        val cuttingRecord = CuttingRecordEntity(
            id = recordId,
            blockNumber = blockNumber,
            cuttingDate = System.currentTimeMillis(),
            cuttingDateString = dispatchDateString,
            cutterCharges = normalCuttingCharges,
            cutterName = cutterName,
            status = "PROCESSING",
            notes = notes,
            cuttingRatePerTon = cuttingRatePerTon,
            dispatchWeightTons = dispatchWeightTons,
            bladeCharges = bladeCharges,
            laborCharges = laborCharges,
            loadingUnloadingCharges = loadingUnloadingCharges,
            transportCharges = transportCharges,
            totalCuttingCost = totalCuttingCost,
            paidAmount = paidNowAmount
        )
        inventoryDao.insertCuttingRecord(cuttingRecord)

        // Update raw block status to PROCESSING
        val block = existingBlock
        if (block != null) {
            inventoryDao.updateRawBlock(
                block.copy(
                    cuttingStatus = "PROCESSING",
                    cuttingCompany = cutterName,
                    cuttingCost = totalCuttingCost,
                    additionalCuttingCharges = additionalCharges
                )
            )
        }

        // Post accounting transaction for cutting ledger
        val cutterAccount = getOrCreateCutterAccount(cutterName)
        val txn = TransactionEntity(
            id = "TXN-${recordId}",
            date = System.currentTimeMillis(),
            dateString = dispatchDateString,
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = cutterName,
            description = "Cutting dispatched for block $blockNumber ($dispatchWeightTons tons @ Rs. $cuttingRatePerTon/ton + addtl Rs. $additionalCharges)",
            amount = totalCuttingCost,
            paymentMethod = "Cash",
            cashAccountId = cashAccountId,
            blockNumber = blockNumber,
            paidAmount = paidNowAmount,
            notes = notes
        )
        postTransaction(txn)

        return cuttingRecord
    }

    // WORKFLOW 2: COMPLETE CUTTING & ALLOCATE SLAB PRODUCTION COST
    suspend fun completeCutting(
        blockNumber: String,
        completionDateString: String,
        producedSlabs: List<ProducedSlabEntryInput>,
        wastageTons: Double,
        wastageSqft: Double,
        isPartial: Boolean = false,
        notes: String = ""
    ): List<FinishedSlabEntity> {
        val rawBlock = inventoryDao.getRawBlock(blockNumber) ?: return emptyList()
        val cuttingRecord = inventoryDao.getCuttingRecordByBlock(blockNumber)

        val existingSlabsBefore = inventoryDao.getSlabsByBlock(blockNumber)
        val totalProducedSqft = producedSlabs.sumOf { it.computedSqft }
        val cumulativeProducedSqft = existingSlabsBefore.sumOf { it.totalSqft } + totalProducedSqft

        // Total Block Production Cost = Block Purchase Cost + Freight + Total Cutting Cost
        // Capitalized Inventory Cost excludes freight when already expensed via linked FREIGHT txn
        val hasExpensedFreight = hasLinkedFreightExpenseTxn(blockNumber)
        val totalCuttingCost = rawBlock.cuttingCost
        val totalProductionCost = rawBlock.totalLandedCost + totalCuttingCost
        val capitalizedLandedCost = if (hasExpensedFreight) rawBlock.purchaseCost else rawBlock.totalLandedCost
        val capitalizedProdCost = capitalizedLandedCost + totalCuttingCost
        val previouslyCapitalized = if (existingSlabsBefore.isNotEmpty()) {
            existingSlabsBefore.sumOf { it.totalSqft * it.costPerSqft }
        } else 0.0

        // Cost per sqft allocated across all produced slabs of this block
        val calculatedCostPerSqft = if (cumulativeProducedSqft > 0) {
            capitalizedProdCost / cumulativeProducedSqft
        } else 0.0

        // Recompute existing slabs' cost/sqft if additional slabs were added to a partially cut block
        var cogsCostDelta = 0.0
        if (existingSlabsBefore.isNotEmpty()) {
            for (oldSlab in existingSlabsBefore) {
                if (oldSlab.soldSqft > 0.001) {
                    cogsCostDelta += oldSlab.soldSqft * (calculatedCostPerSqft - oldSlab.costPerSqft)
                }
                inventoryDao.updateFinishedSlab(oldSlab.copy(costPerSqft = calculatedCostPerSqft))
            }
        }

        val newSlabs = mutableListOf<FinishedSlabEntity>()

        producedSlabs.forEachIndexed { index, slabInput ->
            val slabId = if (slabInput.slabId.isNotBlank()) slabInput.slabId else "$blockNumber-${(existingSlabsBefore.size + index + 1)}"
            val slab = FinishedSlabEntity(
                slabId = slabId,
                blockNumber = blockNumber,
                stoneColor = rawBlock.stoneColor,
                dateProduced = System.currentTimeMillis(),
                totalSqft = slabInput.computedSqft,
                soldSqft = 0.0,
                availableSqft = slabInput.computedSqft,
                costPerSqft = calculatedCostPerSqft,
                sellingRatePerSqft = slabInput.estimatedSellingRate,
                status = "IN_STOCK",
                lengthInches = slabInput.lengthInches,
                widthInches = slabInput.widthInches,
                quantityPieces = slabInput.quantityPieces,
                notes = notes
            )
            inventoryDao.insertFinishedSlab(slab)
            newSlabs.add(slab)
        }

        // Update block status to SLICED (or PROCESSING if partial)
        val finalStatus = if (isPartial) "PROCESSING" else "SLICED"
        inventoryDao.updateRawBlock(
            rawBlock.copy(
                cuttingStatus = finalStatus,
                totalProductionCost = totalProductionCost,
                producedSqft = cumulativeProducedSqft,
                costPerSqft = calculatedCostPerSqft
            )
        )

        // Update cutting record
        if (cuttingRecord != null) {
            inventoryDao.updateCuttingRecord(
                cuttingRecord.copy(
                    status = if (isPartial) "PARTIAL" else "COMPLETED",
                    completionDateString = completionDateString,
                    producedSqft = cumulativeProducedSqft,
                    wasteTons = wastageTons,
                    wastageSqft = wastageSqft
                )
            )
        }

        // Capitalize only uncapitalized cost and rebalance sold slab COGS if diluting cost per sqft
        val jeId = "JE-COMPLETION-$blockNumber-${System.currentTimeMillis().toString().takeLast(4)}-${(100..999).random()}"
        val capitalLines = mutableListOf<JournalLineEntity>()
        if (existingSlabsBefore.isEmpty()) {
            if (capitalizedProdCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = capitalizedProdCost,
                        credit = 0.0,
                        description = "Production output: $totalProducedSqft sqft from Block $blockNumber @ Rs. ${String.format(Locale.US, "%.1f", calculatedCostPerSqft)}/sqft"
                    )
                )
            }
            if (capitalizedLandedCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_raw_blocks",
                        accountName = "Raw Block Inventory",
                        debit = 0.0,
                        credit = capitalizedLandedCost,
                        description = "Raw Block $blockNumber transferred to finished production"
                    )
                )
            }
            if (totalCuttingCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = totalCuttingCost,
                        description = "Cutting charges capitalized into Finished Slabs"
                    )
                )
            }
        } else {
            val deltaCost = (capitalizedProdCost - previouslyCapitalized).coerceAtLeast(0.0)
            if (deltaCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = deltaCost,
                        description = "Additional cutting charges capitalized into Finished Slabs ($blockNumber)"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = deltaCost,
                        credit = 0.0,
                        description = "Additional capitalized cost for Block $blockNumber"
                    )
                )
            }
            if (kotlin.math.abs(cogsCostDelta) > 0.001) {
                val absDelta = kotlin.math.abs(cogsCostDelta)
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_stone",
                        accountName = "Finished Slab Cost of Goods Sold",
                        debit = if (cogsCostDelta > 0) absDelta else 0.0,
                        credit = if (cogsCostDelta < 0) absDelta else 0.0,
                        description = "Reallocate COGS for previously sold slabs after additional batch from $blockNumber"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = if (cogsCostDelta < 0) absDelta else 0.0,
                        credit = if (cogsCostDelta > 0) absDelta else 0.0,
                        description = "Reallocate slab inventory valuation after additional batch from $blockNumber"
                    )
                )
            }
        }
        if (capitalLines.isNotEmpty()) {
            journalDao.insertJournalEntry(
                JournalEntryEntity(
                    id = jeId,
                    transactionId = "COMPLETION-$blockNumber",
                    date = System.currentTimeMillis(),
                    reference = blockNumber,
                    description = "Cutting Completion for $blockNumber: $totalProducedSqft sqft produced"
                )
            )
            journalDao.insertJournalLines(capitalLines)
        }

        return newSlabs
    }

    // AGGREGATE SQFT PRODUCTION MODE
    suspend fun aggregateProduceSlabs(
        blockNumber: String,
        completionDateString: String = java.text.SimpleDateFormat("yyyy-MM-dd", Locale.US).format(java.util.Date()),
        totalPieces: Int,
        producedSqft: Double,
        estimatedSellingRate: Double = 0.0,
        wasteTons: Double = 0.0,
        wasteSqft: Double = 0.0,
        isPartial: Boolean = false,
        notes: String = ""
    ): List<FinishedSlabEntity> {
        if (totalPieces <= 0 || producedSqft <= 0.001) return emptyList()
        val rawBlock = inventoryDao.getRawBlock(blockNumber) ?: return emptyList()
        if (rawBlock.cuttingStatus == "REVERSED" || rawBlock.purchaseStatus == "REVERSED" || rawBlock.cuttingStatus == "SOLD_RAW") {
            return emptyList()
        }
        val cuttingRecord = inventoryDao.getCuttingRecordByBlock(blockNumber)

        val hasExpensedFreight = hasLinkedFreightExpenseTxn(blockNumber)
        val existingSlabs = inventoryDao.getSlabsByBlock(blockNumber).filter { it.status != "REVERSED" }
        val cumulativeProducedSqft = existingSlabs.sumOf { it.totalSqft } + producedSqft
        val totalCuttingCost = rawBlock.cuttingCost
        val totalProductionCost = rawBlock.totalLandedCost + totalCuttingCost
        val capitalizedLandedCost = if (hasExpensedFreight) rawBlock.purchaseCost else rawBlock.totalLandedCost
        val capitalizedProdCost = capitalizedLandedCost + totalCuttingCost
        val previouslyCapitalized = if (existingSlabs.isNotEmpty()) {
            existingSlabs.sumOf { it.totalSqft * it.costPerSqft }
        } else 0.0

        val calculatedCostPerSqft = if (cumulativeProducedSqft > 0.0) {
            capitalizedProdCost / cumulativeProducedSqft
        } else 0.0

        var cogsCostDelta = 0.0
        if (existingSlabs.isNotEmpty()) {
            for (oldSlab in existingSlabs) {
                if (oldSlab.soldSqft > 0.001) {
                    cogsCostDelta += oldSlab.soldSqft * (calculatedCostPerSqft - oldSlab.costPerSqft)
                }
                inventoryDao.updateFinishedSlab(oldSlab.copy(costPerSqft = calculatedCostPerSqft))
            }
        }

        val aggIndex = existingSlabs.size + 1
        val aggSlabId = "$blockNumber-AGG-${String.format(Locale.US, "%03d", aggIndex)}-${java.util.UUID.randomUUID().toString().substring(0, 4).uppercase(Locale.US)}"
        val sellingRate = if (estimatedSellingRate > 0.0) estimatedSellingRate else calculatedCostPerSqft * 1.4
        val slab = FinishedSlabEntity(
            slabId = aggSlabId,
            blockNumber = blockNumber,
            stoneColor = rawBlock.stoneColor,
            dateProduced = System.currentTimeMillis(),
            totalSqft = producedSqft,
            soldSqft = 0.0,
            availableSqft = producedSqft,
            costPerSqft = calculatedCostPerSqft,
            sellingRatePerSqft = sellingRate,
            status = "IN_STOCK",
            lengthInches = 0.0,
            widthInches = 0.0,
            quantityPieces = maxOf(1, totalPieces),
            notes = notes.ifBlank { "Aggregate Sqft Lot: $totalPieces pcs, ${String.format(Locale.US, "%.1f", producedSqft)} sqft" }
        )

        inventoryDao.insertFinishedSlab(slab)

        val finalStatus = if (isPartial) "PROCESSING" else "SLICED"
        inventoryDao.updateRawBlock(
            rawBlock.copy(
                cuttingStatus = finalStatus,
                totalProductionCost = totalProductionCost,
                producedSqft = cumulativeProducedSqft,
                costPerSqft = calculatedCostPerSqft
            )
        )

        if (cuttingRecord != null) {
            inventoryDao.updateCuttingRecord(
                cuttingRecord.copy(
                    status = if (isPartial) "PARTIAL" else "COMPLETED",
                    completionDateString = completionDateString,
                    producedSqft = cumulativeProducedSqft,
                    wasteTons = wasteTons,
                    wastageSqft = wasteSqft
                )
            )
        }

        val jeId = "JE-COMPLETION-$blockNumber-${System.currentTimeMillis().toString().takeLast(4)}-${(100..999).random()}"
        val capitalLines = mutableListOf<JournalLineEntity>()
        if (existingSlabs.isEmpty()) {
            if (capitalizedProdCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = capitalizedProdCost,
                        credit = 0.0,
                        description = "Aggregate production: $producedSqft sqft ($totalPieces pcs) from Block $blockNumber @ Rs. ${String.format(Locale.US, "%.1f", calculatedCostPerSqft)}/sqft"
                    )
                )
            }
            if (capitalizedLandedCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_raw_blocks",
                        accountName = "Raw Block Inventory",
                        debit = 0.0,
                        credit = capitalizedLandedCost,
                        description = "Raw Block $blockNumber transferred to finished aggregate stock"
                    )
                )
            }
            if (totalCuttingCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = totalCuttingCost,
                        description = "Cutting charges capitalized into Finished Slabs ($blockNumber)"
                    )
                )
            }
        } else {
            val deltaCost = (capitalizedProdCost - previouslyCapitalized).coerceAtLeast(0.0)
            if (deltaCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = deltaCost,
                        description = "Additional cutting charges capitalized into Finished Slabs ($blockNumber)"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = deltaCost,
                        credit = 0.0,
                        description = "Additional capitalized cost for Block $blockNumber"
                    )
                )
            }
            if (kotlin.math.abs(cogsCostDelta) > 0.001) {
                val absDelta = kotlin.math.abs(cogsCostDelta)
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_stone",
                        accountName = "Finished Slab Cost of Goods Sold",
                        debit = if (cogsCostDelta > 0) absDelta else 0.0,
                        credit = if (cogsCostDelta < 0) absDelta else 0.0,
                        description = "Reallocate COGS for previously sold slabs after aggregate addition from $blockNumber"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = if (cogsCostDelta < 0) absDelta else 0.0,
                        credit = if (cogsCostDelta > 0) absDelta else 0.0,
                        description = "Reallocate slab inventory valuation after aggregate addition from $blockNumber"
                    )
                )
            }
        }

        if (capitalLines.isNotEmpty()) {
            journalDao.insertJournalEntry(
                JournalEntryEntity(
                    id = jeId,
                    transactionId = "COMPLETION-$blockNumber",
                    date = System.currentTimeMillis(),
                    reference = blockNumber,
                    description = "Aggregate Cutting Completion for $blockNumber: $producedSqft sqft ($totalPieces pcs) produced"
                )
            )
            journalDao.insertJournalLines(capitalLines)
        }

        return listOf(slab)
    }

    // WORKFLOW 2B: BULK LENGTH ENTRY SLAB PRODUCTION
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
        val rawBlock = inventoryDao.getRawBlock(blockNumber) ?: return emptyList()
        val cuttingRecord = inventoryDao.getCuttingRecordByBlock(blockNumber)

        val hasExpensedFreight = hasLinkedFreightExpenseTxn(blockNumber)
        val existingSlabs = inventoryDao.getSlabsByBlock(blockNumber)
        val totalProducedSqft = slabs.sumOf { it.computedSqft }
        val cumulativeProducedSqft = existingSlabs.sumOf { it.totalSqft } + totalProducedSqft
        val totalCuttingCost = rawBlock.cuttingCost
        val totalProductionCost = rawBlock.totalLandedCost + totalCuttingCost
        val capitalizedLandedCost = if (hasExpensedFreight) rawBlock.purchaseCost else rawBlock.totalLandedCost
        val capitalizedProdCost = capitalizedLandedCost + totalCuttingCost
        val previouslyCapitalized = if (existingSlabs.isNotEmpty()) {
            existingSlabs.sumOf { it.totalSqft * it.costPerSqft }
        } else 0.0

        val calculatedCostPerSqft = if (cumulativeProducedSqft > 0) {
            capitalizedProdCost / cumulativeProducedSqft
        } else 0.0

        var cogsCostDelta = 0.0
        if (existingSlabs.isNotEmpty()) {
            for (oldSlab in existingSlabs) {
                if (oldSlab.soldSqft > 0.001) {
                    cogsCostDelta += oldSlab.soldSqft * (calculatedCostPerSqft - oldSlab.costPerSqft)
                }
                inventoryDao.updateFinishedSlab(oldSlab.copy(costPerSqft = calculatedCostPerSqft))
            }
        }

        val newSlabs = mutableListOf<FinishedSlabEntity>()
        var counter = existingSlabs.size + 1

        for (item in slabs) {
            val wInt = item.widthInches.toInt()
            val lInt = item.lengthInches.toInt()
            val slabId = "$blockNumber-W${wInt}-L${lInt}-${String.format(Locale.US, "%03d", counter++)}"
            val slab = FinishedSlabEntity(
                slabId = slabId,
                blockNumber = blockNumber,
                stoneColor = rawBlock.stoneColor,
                dateProduced = System.currentTimeMillis(),
                totalSqft = item.computedSqft,
                soldSqft = 0.0,
                availableSqft = item.computedSqft,
                costPerSqft = calculatedCostPerSqft,
                sellingRatePerSqft = if (estimatedSellingRate > 0) estimatedSellingRate else (calculatedCostPerSqft * 1.4),
                status = "IN_STOCK",
                lengthInches = item.lengthInches,
                widthInches = item.widthInches,
                quantityPieces = 1,
                notes = notes
            )
            inventoryDao.insertFinishedSlab(slab)
            newSlabs.add(slab)
        }

        val finalStatus = if (isPartial) "PROCESSING" else "SLICED"
        inventoryDao.updateRawBlock(
            rawBlock.copy(
                cuttingStatus = finalStatus,
                totalProductionCost = totalProductionCost,
                producedSqft = cumulativeProducedSqft,
                costPerSqft = calculatedCostPerSqft
            )
        )

        if (cuttingRecord != null) {
            inventoryDao.updateCuttingRecord(
                cuttingRecord.copy(
                    status = if (isPartial) "PARTIAL" else "COMPLETED",
                    completionDateString = completionDateString,
                    producedSqft = cumulativeProducedSqft,
                    wasteTons = wasteTons,
                    wastageSqft = wasteSqft
                )
            )
        }

        // Capitalize only uncapitalized cost and adjust COGS if existing slabs were diluted
        val jeId = "JE-COMPLETION-$blockNumber-${System.currentTimeMillis().toString().takeLast(4)}-${(100..999).random()}"
        val capitalLines = mutableListOf<JournalLineEntity>()
        if (existingSlabs.isEmpty()) {
            if (capitalizedProdCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = capitalizedProdCost,
                        credit = 0.0,
                        description = "Production output: $totalProducedSqft sqft (${slabs.size} individual slabs) from Block $blockNumber @ Rs. ${String.format(Locale.US, "%.1f", calculatedCostPerSqft)}/sqft"
                    )
                )
            }
            if (capitalizedLandedCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_raw_blocks",
                        accountName = "Raw Block Inventory",
                        debit = 0.0,
                        credit = capitalizedLandedCost,
                        description = "Raw Block $blockNumber transferred to finished production"
                    )
                )
            }
            if (totalCuttingCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = totalCuttingCost,
                        description = "Cutting charges capitalized into Finished Slabs"
                    )
                )
            }
        } else {
            val deltaCost = (capitalizedProdCost - previouslyCapitalized).coerceAtLeast(0.0)
            if (deltaCost > 0.001) {
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_cutting",
                        accountName = "Cutting & Processing Cost",
                        debit = 0.0,
                        credit = deltaCost,
                        description = "Additional cutting charges capitalized into Finished Slabs ($blockNumber)"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = deltaCost,
                        credit = 0.0,
                        description = "Additional capitalized cost for Block $blockNumber"
                    )
                )
            }
            if (kotlin.math.abs(cogsCostDelta) > 0.001) {
                val absDelta = kotlin.math.abs(cogsCostDelta)
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_cogs_stone",
                        accountName = "Finished Slab Cost of Goods Sold",
                        debit = if (cogsCostDelta > 0) absDelta else 0.0,
                        credit = if (cogsCostDelta < 0) absDelta else 0.0,
                        description = "Reallocate COGS for previously sold slabs after bulk addition from $blockNumber"
                    )
                )
                capitalLines.add(
                    JournalLineEntity(
                        journalEntryId = jeId,
                        accountId = "acc_inv_finished_slabs",
                        accountName = "Finished Slab Inventory",
                        debit = if (cogsCostDelta < 0) absDelta else 0.0,
                        credit = if (cogsCostDelta > 0) absDelta else 0.0,
                        description = "Reallocate slab inventory valuation after bulk addition from $blockNumber"
                    )
                )
            }
        }
        if (capitalLines.isNotEmpty()) {
            journalDao.insertJournalEntry(
                JournalEntryEntity(
                    id = jeId,
                    transactionId = "COMPLETION-$blockNumber",
                    date = System.currentTimeMillis(),
                    reference = blockNumber,
                    description = "Cutting Completion for $blockNumber: $totalProducedSqft sqft (${slabs.size} slabs) produced"
                )
            )
            journalDao.insertJournalLines(capitalLines)
        }

        return newSlabs
    }

    // WORKFLOW 3: SLAB INVENTORY ADJUSTMENT
    suspend fun adjustSlabInventory(
        slabId: String,
        adjustmentSqft: Double, // positive to add, negative to remove
        reason: String
    ): Boolean {
        val slab = inventoryDao.getFinishedSlab(slabId) ?: return false
        val newAvailable = slab.availableSqft + adjustmentSqft
        if (newAvailable < 0) return false // Prevent negative stock!

        val newTotal = slab.totalSqft + adjustmentSqft
        val newStatus = if (newAvailable <= 0.01) "SOLD_OUT" else "IN_STOCK"
        inventoryDao.updateFinishedSlab(
            slab.copy(
                totalSqft = newTotal,
                availableSqft = newAvailable,
                status = newStatus
            )
        )

        val txnId = "TXN-ADJ-${System.currentTimeMillis().toString().takeLast(6)}"
        val txn = TransactionEntity(
            id = txnId,
            date = System.currentTimeMillis(),
            dateString = SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()),
            type = TransactionType.STOCK_ADJUSTMENT.name,
            partyName = "Stock Adjustment",
            description = "Slab $slabId adjustment: ${if (adjustmentSqft >= 0) "+$adjustmentSqft" else "$adjustmentSqft"} sqft. Reason: $reason",
            amount = Math.abs(adjustmentSqft * slab.costPerSqft),
            slabId = slabId,
            blockNumber = slab.blockNumber,
            notes = reason
        )
        postTransaction(txn)
        return true
    }

    suspend fun reverseTransaction(txnId: String, reason: String): Boolean {
        return reverseTransactionWithResult(txnId, reason).success
    }

    suspend fun reverseTransactionWithResult(txnId: String, reason: String): ReversalResult {
        val original = transactionDao.getTransactionById(txnId)
            ?: return ReversalResult(false, "Transaction $txnId was not found.")

        if (original.isReversed) {
            return ReversalResult(false, "Transaction $txnId has already been reversed.")
        }

        if (!original.reversalOfTxnId.isNullOrBlank() || original.id.startsWith("REV-")) {
            return ReversalResult(false, "Cannot reverse a reversal audit entry (${original.id}).")
        }

        val reversalTxnId = "REV-" + original.id
        if (transactionDao.getTransactionById(reversalTxnId) != null) {
            return ReversalResult(false, "Reversal entry for $txnId already exists.")
        }

        val allTxns = transactionDao.getAllTransactionsSync()
        if (allTxns.any { it.reversalOfTxnId == original.id }) {
            return ReversalResult(false, "Reversal entry for $txnId already exists.")
        }

        // 1. SAFETY & DEPENDENCY GUARDS
        when {
            // Case 1: Rate Finalization Transaction (TXN-FIN-*)
            original.id.startsWith("TXN-FIN-") -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val activeRevs = allTxns.filter {
                        !it.isReversed && !it.id.startsWith("REV-") && it.id.startsWith("TXN-REV-$blockNum")
                    }
                    if (activeRevs.isNotEmpty()) {
                        return ReversalResult(
                            false,
                            "Cannot reverse rate finalization while active rate revision exists for Block #$blockNum. Reverse rate revision (${activeRevs.first().id}) first.",
                            activeRevs.map { it.id }
                        )
                    }
                }
                val activePayments = allTxns.filter {
                    !it.isReversed && !it.id.startsWith("REV-") && it.parentInvoiceId == original.id
                }
                if (activePayments.isNotEmpty()) {
                    return ReversalResult(
                        false,
                        "Cannot reverse rate finalization because supplier payment was recorded against it. Reverse supplier payment (${activePayments.first().id}) first.",
                        activePayments.map { it.id }
                    )
                }
            }

            // Case 2: Initial Purchase / Pending-Rate Purchase
            original.type == TransactionType.PURCHASE.name -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val block = findRawBlockByBlockKey(blockNum)
                    if (block != null) {
                        val normBlockKey = normalizeBlockKey(block.blockNumber)

                        // Check if block was sold as raw
                        if (block.cuttingStatus == "SOLD_RAW") {
                            val rawSales = allTxns.filter {
                                !it.isReversed && !it.id.startsWith("REV-") && it.type == TransactionType.SALE.name &&
                                    normalizeBlockKey(it.blockNumber) == normBlockKey &&
                                    it.slabId.isNullOrBlank()
                            }
                            return ReversalResult(
                                false,
                                "Cannot reverse purchase of Block #${block.blockNumber} because it was sold as a raw block. Reverse raw block sale (${rawSales.firstOrNull()?.id ?: "Sale"}) first.",
                                rawSales.map { it.id }
                            )
                        }

                        // Check if block was dispatched or cut
                        val blockCutting = inventoryDao.getAllCuttingRecordsSync().filter {
                            normalizeBlockKey(it.blockNumber) == normBlockKey && it.status != "REVERSED"
                        }
                        if (blockCutting.isNotEmpty() || block.cuttingStatus == "PROCESSING" || block.cuttingStatus == "SLICED" || block.cuttingStatus == "IN_CUTTING") {
                            return ReversalResult(
                                false,
                                "Cannot reverse purchase of Block #${block.blockNumber} because it has already been sent for cutting. Reverse cutting record (${blockCutting.firstOrNull()?.id ?: "Cutting"}) and produced slabs first.",
                                blockCutting.map { it.id }
                            )
                        }

                        // Check if finished slabs exist
                        val blockSlabs = inventoryDao.getSlabsByBlock(block.blockNumber).filter { it.status != "REVERSED" }
                        if (blockSlabs.isNotEmpty()) {
                            val soldSlabs = blockSlabs.filter { it.soldSqft > 0.01 }
                            if (soldSlabs.isNotEmpty()) {
                                return ReversalResult(
                                    false,
                                    "Cannot reverse purchase of Block #${block.blockNumber} because slabs (${soldSlabs.map { it.slabId }.joinToString(", ")}) have already been sold. Reverse slab sales first.",
                                    soldSlabs.map { it.slabId }
                                )
                            }
                            return ReversalResult(
                                false,
                                "Cannot reverse purchase of Block #${block.blockNumber} because finished slabs still exist from this block. Reverse cutting completion first.",
                                blockSlabs.map { it.slabId }
                            )
                        }

                        // Check if active supplier payments exist against this purchase (linked FREIGHT txns are reversed atomically in Case C)
                        val activePayments = allTxns.filter {
                            !it.isReversed && !it.id.startsWith("REV-") &&
                                it.parentInvoiceId == original.id &&
                                it.type != TransactionType.FREIGHT.name
                        }
                        if (activePayments.isNotEmpty()) {
                            return ReversalResult(
                                false,
                                "Cannot reverse purchase because supplier payment was recorded against it. Reverse supplier payment (${activePayments.first().id}) first.",
                                activePayments.map { it.id }
                            )
                        }

                        // Check if active rate revisions exist
                        val activeRevisions = allTxns.filter {
                            !it.isReversed && !it.id.startsWith("REV-") &&
                                (it.id.startsWith("TXN-REV-${block.blockNumber}", ignoreCase = true) ||
                                    (it.id.startsWith("TXN-REV-", ignoreCase = true) && normalizeBlockKey(it.blockNumber) == normBlockKey))
                        }
                        if (activeRevisions.isNotEmpty()) {
                            return ReversalResult(
                                false,
                                "Cannot reverse purchase while rate revision (${activeRevisions.first().id}) is active on Block #${block.blockNumber}. Reverse rate revision first.",
                                activeRevisions.map { it.id }
                            )
                        }

                        // Check if active payments exist against rate finalization TXN-FIN-*
                        val activeFin = allTxns.firstOrNull {
                            !it.isReversed && !it.id.startsWith("REV-") &&
                                (it.id.equals("TXN-FIN-${block.blockNumber}", ignoreCase = true) ||
                                    (it.id.startsWith("TXN-FIN-", ignoreCase = true) && normalizeBlockKey(it.blockNumber) == normBlockKey))
                        }
                        if (activeFin != null) {
                            val finPayments = allTxns.filter {
                                !it.isReversed && !it.id.startsWith("REV-") &&
                                    it.parentInvoiceId == activeFin.id &&
                                    it.type != TransactionType.FREIGHT.name
                            }
                            if (finPayments.isNotEmpty()) {
                                return ReversalResult(
                                    false,
                                    "Cannot reverse purchase because supplier payment was recorded against rate finalization (${activeFin.id}). Reverse payment first.",
                                    finPayments.map { it.id }
                                )
                            }
                        }
                    }
                }
            }

            // Case 3: Rate Revision (TXN-REV-*)
            original.id.startsWith("TXN-REV-") -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val allRevs = allTxns.filter {
                        !it.isReversed && !it.id.startsWith("REV-") && it.id.startsWith("TXN-REV-$blockNum")
                    }
                    val newerRevs = allRevs.filter { it.createdAt > original.createdAt && it.id != original.id }
                    if (newerRevs.isNotEmpty()) {
                        return ReversalResult(
                            false,
                            "Please reverse the most recent rate revision (${newerRevs.last().id}) on Block #$blockNum first.",
                            newerRevs.map { it.id }
                        )
                    }
                }
            }

            // Case 4: Sale Invoice
            original.type == TransactionType.SALE.name -> {
                val activePayments = allTxns.filter {
                    !it.isReversed && !it.id.startsWith("REV-") && it.parentInvoiceId == original.id
                }
                if (activePayments.isNotEmpty()) {
                    return ReversalResult(
                        false,
                        "Cannot reverse sale invoice #${original.invoiceNumber ?: original.id} because customer payment (${activePayments.first().id}) was recorded against it. Reverse customer payment first.",
                        activePayments.map { it.id }
                    )
                }
            }

            // Case 5: Cutting Charges
            original.type == TransactionType.CUTTING_CHARGES.name -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val block = inventoryDao.getRawBlock(blockNum)
                    if (block?.cuttingStatus == "SOLD_RAW") {
                        return ReversalResult(
                            false,
                            "Cannot reverse cutting charges because Block #$blockNum is sold raw.",
                            listOf(blockNum)
                        )
                    }
                    val blockSlabs = inventoryDao.getSlabsByBlock(blockNum).filter { it.status != "REVERSED" }
                    val soldSlabs = blockSlabs.filter { it.soldSqft > 0.01 }
                    if (soldSlabs.isNotEmpty()) {
                        return ReversalResult(
                            false,
                            "Cannot reverse cutting charges for Block #$blockNum because slabs (${soldSlabs.map { it.slabId }.joinToString(", ")}) have already been sold. Reverse slab sales first.",
                            soldSlabs.map { it.slabId }
                        )
                    }
                }
                val activeCutterPayments = allTxns.filter {
                    !it.isReversed && !it.id.startsWith("REV-") && it.parentInvoiceId == original.id
                }
                if (activeCutterPayments.isNotEmpty()) {
                    return ReversalResult(
                        false,
                        "Cannot reverse cutting charges because cutter payment (${activeCutterPayments.first().id}) was recorded against it. Reverse cutter payment first.",
                        activeCutterPayments.map { it.id }
                    )
                }
            }

            // Case 6: Stock Adjustment
            original.type == TransactionType.STOCK_ADJUSTMENT.name && !original.slabId.isNullOrBlank() -> {
                val slab = inventoryDao.getFinishedSlab(original.slabId)
                if (slab != null) {
                    val isPositive = original.description.contains("+")
                    val parsedSqft = original.squareFeet ?: (if (slab.costPerSqft > 0) original.amount / slab.costPerSqft else 0.0)
                    if (isPositive && slab.availableSqft < parsedSqft - 0.01) {
                        return ReversalResult(
                            false,
                            "Cannot reverse stock adjustment for slab ${slab.slabId} because available stock (${slab.availableSqft} sqft) is less than adjustment (${parsedSqft} sqft).",
                            listOf(slab.slabId)
                        )
                    }
                }
            }
        }

        // Prepare & validate journal lines (including linked TXN-FIN-* and FREIGHT) BEFORE mutating any record
        val originalLines = loadPrimaryJournalLinesForTxn(original.id)

        val isPendingOrFinalizedLaterPurchase = original.type == TransactionType.PURCHASE.name && (
            original.purchaseStatus.equals("PENDING_RATE", ignoreCase = true) ||
                original.purchaseStatus.equals("FINALIZED_LATER", ignoreCase = true) ||
                original.id.startsWith("TXN-PENDING-", ignoreCase = true)
            )

        val linesToReverse: List<JournalLineEntity> = if (originalLines.isNotEmpty()) {
            val origDebits = originalLines.sumOf { it.debit }
            val origCredits = originalLines.sumOf { it.credit }
            if (kotlin.math.abs(origDebits - origCredits) >= 0.01) {
                return ReversalResult(
                    false,
                    "Cannot reverse ${original.id}: existing journal entry is unbalanced (Debits: $origDebits vs Credits: $origCredits)."
                )
            }
            originalLines
        } else if (isPendingOrFinalizedLaterPurchase) {
            // Pending-rate and finalized-later parent purchases have their freight posted on linked
            // TXN-FRT-* and final stone valuation posted on TXN-FIN-*. Never emit a one-sided fallback entry.
            emptyList()
        } else {
            val fallbackLines = mutableListOf<JournalLineEntity>()
            val cashAccId = original.cashAccountId ?: "acc_cash_muhammad"
            val cashAcc = accountDao.getAccountById(cashAccId)
            val cashAccName = cashAcc?.name ?: "Muhammad Cash Account"
            val party = original.partyName?.takeIf { it.isNotBlank() } ?: "Party"

            if (original.amount > 0.01) {
                when (original.type) {
                    TransactionType.SUPPLIER_PAYMENT.name -> {
                        val isCutter = original.notes?.contains("Cutter", ignoreCase = true) == true
                        val payableAcc = if (isCutter) getOrCreateCutterAccount(party) else getOrCreateAccountForParty(party, isCustomer = false)
                        fallbackLines.add(JournalLineEntity(journalEntryId = "JE-" + original.id, accountId = payableAcc.id, accountName = payableAcc.name, debit = original.amount, credit = 0.0, description = "Payment made to $party"))
                        fallbackLines.add(JournalLineEntity(journalEntryId = "JE-" + original.id, accountId = cashAccId, accountName = cashAccName, debit = 0.0, credit = original.amount, description = "Cash paid to $party"))
                    }
                    TransactionType.CUSTOMER_PAYMENT.name -> {
                        val custAcc = getOrCreateAccountForParty(party, isCustomer = true)
                        fallbackLines.add(JournalLineEntity(journalEntryId = "JE-" + original.id, accountId = cashAccId, accountName = cashAccName, debit = original.amount, credit = 0.0, description = "Payment received from $party"))
                        fallbackLines.add(JournalLineEntity(journalEntryId = "JE-" + original.id, accountId = custAcc.id, accountName = custAcc.name, debit = 0.0, credit = original.amount, description = "Payment received from $party"))
                    }
                }
            }
            fallbackLines
        }

        // Pre-validate linked TXN-FIN-*, JE-FIN-ALLOC-*, and FREIGHT journals BEFORE mutating original or block state
        if (original.id.startsWith("TXN-FIN-")) {
            val blockNum = original.blockNumber?.trim()
            val block = if (!blockNum.isNullOrBlank()) findRawBlockByBlockKey(blockNum) else null
            if (block != null) {
                val allocLines = journalDao.getLinesByEntryId("JE-FIN-ALLOC-${block.blockNumber}")
                if (allocLines.isNotEmpty()) {
                    val allocDebits = allocLines.sumOf { it.debit }
                    val allocCredits = allocLines.sumOf { it.credit }
                    if (kotlin.math.abs(allocDebits - allocCredits) >= 0.01) {
                        return ReversalResult(
                            false,
                            "Cannot reverse ${original.id}: allocation journal entry JE-FIN-ALLOC-${block.blockNumber} is unbalanced (Debits: $allocDebits vs Credits: $allocCredits)."
                        )
                    }
                }
            }
        } else if (original.type == TransactionType.PURCHASE.name) {
            val blockNum = original.blockNumber?.trim()
            val block = if (!blockNum.isNullOrBlank()) findRawBlockByBlockKey(blockNum) else null
            val normTargetKey = normalizeBlockKey(block?.blockNumber ?: blockNum)

            if (block != null) {
                val activeFinPre = allTxns.firstOrNull {
                    !it.isReversed && !it.id.startsWith("REV-") && it.reversalOfTxnId.isNullOrBlank() &&
                        (it.id.equals("TXN-FIN-${block.blockNumber}", ignoreCase = true) ||
                            (it.id.startsWith("TXN-FIN-", ignoreCase = true) && normalizeBlockKey(it.blockNumber) == normTargetKey))
                }
                if (activeFinPre != null) {
                    val finLines = loadPrimaryJournalLinesForTxn(activeFinPre.id)
                    if (finLines.isNotEmpty()) {
                        val finDr = finLines.sumOf { it.debit }
                        val finCr = finLines.sumOf { it.credit }
                        if (kotlin.math.abs(finDr - finCr) >= 0.01) {
                            return ReversalResult(
                                false,
                                "Cannot reverse ${original.id}: linked rate finalization ${activeFinPre.id} has an unbalanced journal entry (Debits: $finDr vs Credits: $finCr)."
                            )
                        }
                    }
                    val allocLines = journalDao.getLinesByEntryId("JE-FIN-ALLOC-${block.blockNumber}")
                    if (allocLines.isNotEmpty()) {
                        val allocDr = allocLines.sumOf { it.debit }
                        val allocCr = allocLines.sumOf { it.credit }
                        if (kotlin.math.abs(allocDr - allocCr) >= 0.01) {
                            return ReversalResult(
                                false,
                                "Cannot reverse ${original.id}: linked allocation journal JE-FIN-ALLOC-${block.blockNumber} is unbalanced (Debits: $allocDr vs Credits: $allocCr)."
                            )
                        }
                    }
                }
            }

            val linkedFreightPre = allTxns.filter { f ->
                !f.isReversed &&
                    !f.id.startsWith("REV-") &&
                    f.reversalOfTxnId.isNullOrBlank() &&
                    f.type == TransactionType.FREIGHT.name &&
                    (
                        f.parentInvoiceId == original.id ||
                            (normTargetKey.isNotBlank() && (
                                f.id.equals("TXN-FRT-$normTargetKey", ignoreCase = true) ||
                                    normalizeBlockKey(f.blockNumber) == normTargetKey
                                ))
                        )
            }
            for (f in linkedFreightPre) {
                val fLines = loadPrimaryJournalLinesForTxn(f.id)
                if (fLines.isNotEmpty()) {
                    val fDr = fLines.sumOf { it.debit }
                    val fCr = fLines.sumOf { it.credit }
                    if (kotlin.math.abs(fDr - fCr) >= 0.01) {
                        return ReversalResult(
                            false,
                            "Cannot reverse ${original.id}: linked freight transaction ${f.id} has an unbalanced journal entry (Debits: $fDr vs Credits: $fCr)."
                        )
                    }
                }
            }
        }

        // 2. MARK ORIGINAL AS REVERSED & INSERT REVERSAL AUDIT TRANSACTION
        transactionDao.updateTransaction(original.copy(isReversed = true))

        val reversalTxn = original.copy(
            id = reversalTxnId,
            description = "REVERSAL: ${original.description} ($reason)",
            reversalOfTxnId = original.id,
            isReversed = true,
            createdAt = System.currentTimeMillis()
        )
        transactionDao.insertTransaction(reversalTxn)

        // 3. OFFSET JOURNAL LINES (STRICTLY BALANCED & NON-EMPTY)
        if (linesToReverse.isNotEmpty()) {
            val reversalEntryId = "JE-" + reversalTxnId
            val reversedLines = linesToReverse.map { line ->
                JournalLineEntity(
                    journalEntryId = reversalEntryId,
                    accountId = line.accountId,
                    accountName = line.accountName,
                    debit = line.credit,
                    credit = line.debit,
                    description = "Reversal: ${line.description}"
                )
            }
            val revDebits = reversedLines.sumOf { it.debit }
            val revCredits = reversedLines.sumOf { it.credit }
            if (kotlin.math.abs(revDebits - revCredits) < 0.01 &&
                !hasPrimaryJournalEntryForTxn(reversalTxnId, reversalEntryId)
            ) {
                journalDao.insertJournalEntry(
                    JournalEntryEntity(
                        id = reversalEntryId,
                        transactionId = reversalTxnId,
                        date = System.currentTimeMillis(),
                        reference = reversalTxnId,
                        description = "Reversal of ${original.id}: $reason"
                    )
                )
                journalDao.insertJournalLines(reversedLines)
            }
        }

        // 4. SYNCHRONIZE LINKED INVENTORY, EXPENDITURES, INVOICES & COSTING
        when {
            // Case A: Rate Revision (TXN-REV-*)
            original.id.startsWith("TXN-REV-") -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val block = inventoryDao.getRawBlock(blockNum)
                    if (block != null) {
                        val revertedRate = try {
                            val historyArray = org.json.JSONArray(block.auditHistoryJson)
                            if (historyArray.length() > 0) {
                                val lastObj = historyArray.getJSONObject(historyArray.length() - 1)
                                lastObj.optDouble("oldRate", 0.0)
                            } else {
                                val finTxn = allTxns.find { !it.isReversed && it.id == "TXN-FIN-$blockNum" }
                                finTxn?.ratePerTon ?: 0.0
                            }
                        } catch (e: Exception) {
                            val finTxn = allTxns.find { !it.isReversed && it.id == "TXN-FIN-$blockNum" }
                            finTxn?.ratePerTon ?: 0.0
                        }

                        val newPurchaseAmount = block.weightTons * revertedRate
                        val newLandedCost = newPurchaseAmount + block.freightCost
                        val slabs = inventoryDao.getSlabsByBlock(block.blockNumber)
                        val totalCuttingCost = block.cuttingCost
                        val newTotalProductionCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) newLandedCost + totalCuttingCost else block.totalProductionCost
                        val hasExpensedFreight = hasLinkedFreightExpenseTxn(block.blockNumber)
                        val capitalizedProdCost = if (totalCuttingCost > 0.0 || slabs.isNotEmpty()) {
                            (if (hasExpensedFreight) newPurchaseAmount else newLandedCost) + totalCuttingCost
                        } else 0.0
                        val totalProducedSqft = slabs.sumOf { it.totalSqft }
                        val newCostPerSqft = if (totalProducedSqft > 0.0) capitalizedProdCost / totalProducedSqft else block.costPerSqft

                        val auditEntry = "{\"date\":\"${SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date())}\",\"oldRate\":${block.ratePerTon},\"newRate\":$revertedRate,\"reason\":\"Reversed revision: $reason\"}"
                        val existingHistory = block.auditHistoryJson.trim().removeSuffix("]").let { if (it == "[" || it.isBlank()) "[" else "$it," }
                        val newHistory = "$existingHistory$auditEntry]"

                        inventoryDao.updateRawBlock(
                            block.copy(
                                ratePerTon = revertedRate,
                                purchaseCost = newPurchaseAmount,
                                totalLandedCost = newLandedCost,
                                totalProductionCost = newTotalProductionCost,
                                costPerSqft = newCostPerSqft,
                                purchaseStatus = if (revertedRate > 0) "FINALIZED" else "PENDING_RATE",
                                auditHistoryJson = newHistory
                            )
                        )

                        for (slab in slabs) {
                            inventoryDao.updateFinishedSlab(slab.copy(costPerSqft = newCostPerSqft))
                        }
                    }
                }
            }

            // Case B: Rate Finalization (TXN-FIN-*)
            original.id.startsWith("TXN-FIN-") -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val block = inventoryDao.getRawBlock(blockNum)
                    if (block != null) {
                        val allocJeId = "JE-FIN-ALLOC-${block.blockNumber}"
                        val allocLines = journalDao.getLinesByEntryId(allocJeId)
                        val revAllocJeId = "JE-REV-ALLOC-${block.blockNumber}"
                        val allocBalanced = allocLines.isNotEmpty() &&
                            kotlin.math.abs(allocLines.sumOf { it.debit } - allocLines.sumOf { it.credit }) < 0.01
                        val revAllocTxnId = "REV-FIN-ALLOC-${block.blockNumber}"
                        if (allocBalanced &&
                            journalDao.getEntryById(revAllocJeId) == null &&
                            journalDao.getLinesByEntryId(revAllocJeId).isEmpty()
                        ) {
                            journalDao.insertJournalEntry(
                                JournalEntryEntity(
                                    id = revAllocJeId,
                                    transactionId = revAllocTxnId,
                                    date = System.currentTimeMillis(),
                                    reference = block.blockNumber,
                                    description = "Reverse slab/raw allocation on finalization reversal for ${block.blockNumber}"
                                )
                            )
                            journalDao.insertJournalLines(
                                allocLines.map { line ->
                                    JournalLineEntity(
                                        journalEntryId = revAllocJeId,
                                        accountId = line.accountId,
                                        accountName = line.accountName,
                                        debit = line.credit,
                                        credit = line.debit,
                                        description = "Reversal: ${line.description}"
                                    )
                                }
                            )
                        }

                        val slabs = inventoryDao.getSlabsByBlock(block.blockNumber)
                        val hasExpensedFreight = hasLinkedFreightExpenseTxn(block.blockNumber)
                        val revertedLandedCost = block.freightCost
                        val revertedProdCost = if (block.cuttingCost > 0.0 || slabs.isNotEmpty()) revertedLandedCost + block.cuttingCost else 0.0
                        val capitalizedRevertedProd = if (block.cuttingCost > 0.0 || slabs.isNotEmpty()) {
                            (if (hasExpensedFreight) 0.0 else revertedLandedCost) + block.cuttingCost
                        } else 0.0
                        val totalSqft = slabs.sumOf { it.totalSqft }
                        val revertedCostPerSqft = if (totalSqft > 0.0) capitalizedRevertedProd / totalSqft else 0.0

                        inventoryDao.updateRawBlock(
                            block.copy(
                                ratePerTon = 0.0,
                                purchaseCost = 0.0,
                                totalLandedCost = revertedLandedCost,
                                totalProductionCost = revertedProdCost,
                                costPerSqft = revertedCostPerSqft,
                                purchaseStatus = "PENDING_RATE"
                            )
                        )
                        for (slab in slabs) {
                            inventoryDao.updateFinishedSlab(slab.copy(costPerSqft = revertedCostPerSqft))
                        }

                        for (t in allTxns) {
                            if (!t.isReversed && t.type == TransactionType.PURCHASE.name &&
                                t.blockNumber?.trim().equals(block.blockNumber.trim(), ignoreCase = true) &&
                                t.purchaseStatus == "FINALIZED_LATER"
                            ) {
                                transactionDao.updateTransaction(t.copy(purchaseStatus = "PENDING_RATE"))
                            }
                        }
                    }
                }
            }

            // Case C: Standard / Pending-Rate / Finalized-Later Purchase
            original.type == TransactionType.PURCHASE.name -> {
                val blockNum = original.blockNumber?.trim()
                val block = if (!blockNum.isNullOrBlank()) {
                    findRawBlockByBlockKey(blockNum)
                } else {
                    null
                }
                val normTargetKey = normalizeBlockKey(block?.blockNumber ?: blockNum)

                if (block != null) {
                    inventoryDao.updateRawBlock(
                        block.copy(
                            cuttingStatus = "REVERSED",
                            purchaseStatus = "REVERSED",
                            notes = (block.notes + " [Purchase Reversed: $reason]").trim()
                        )
                    )

                    // If TXN-FIN-* is active, reverse it atomically
                    val activeFin = allTxns.firstOrNull {
                        !it.isReversed && !it.id.startsWith("REV-") && it.reversalOfTxnId.isNullOrBlank() &&
                            (it.id.equals("TXN-FIN-${block.blockNumber}", ignoreCase = true) ||
                                (it.id.startsWith("TXN-FIN-", ignoreCase = true) && normalizeBlockKey(it.blockNumber) == normTargetKey))
                    }
                    if (activeFin != null) {
                        val finRes = reverseSingleTxnRecord(activeFin, "Auto-reversed on parent purchase cancellation: $reason")
                        if (!finRes.success) return finRes
                        val allocJeId = "JE-FIN-ALLOC-${block.blockNumber}"
                        val allocLines = journalDao.getLinesByEntryId(allocJeId)
                        val revAllocJeId = "JE-REV-ALLOC-${block.blockNumber}"
                        val revAllocTxnId = "REV-FIN-ALLOC-${block.blockNumber}"
                        val allocBalanced = allocLines.isNotEmpty() &&
                            kotlin.math.abs(allocLines.sumOf { it.debit } - allocLines.sumOf { it.credit }) < 0.01
                        if (allocBalanced &&
                            journalDao.getEntryById(revAllocJeId) == null &&
                            journalDao.getLinesByEntryId(revAllocJeId).isEmpty()
                        ) {
                            journalDao.insertJournalEntry(
                                JournalEntryEntity(
                                    id = revAllocJeId,
                                    transactionId = revAllocTxnId,
                                    date = System.currentTimeMillis(),
                                    reference = block.blockNumber,
                                    description = "Reverse slab/raw allocation on purchase cancellation"
                                )
                            )
                            journalDao.insertJournalLines(
                                allocLines.map {
                                    JournalLineEntity(
                                        journalEntryId = revAllocJeId,
                                        accountId = it.accountId,
                                        accountName = it.accountName,
                                        debit = it.credit,
                                        credit = it.debit,
                                        description = "Reversal: ${it.description}"
                                    )
                                }
                            )
                        }
                    }
                }

                // Reverse all linked active freight transactions once (even if block record is missing)
                val reversedFreightIds = mutableSetOf<String>()
                val linkedFreight = allTxns.filter { f ->
                    !f.isReversed &&
                        !f.id.startsWith("REV-") &&
                        f.reversalOfTxnId.isNullOrBlank() &&
                        f.type == TransactionType.FREIGHT.name &&
                        (
                            f.parentInvoiceId == original.id ||
                                (normTargetKey.isNotBlank() && (
                                    f.id.equals("TXN-FRT-$normTargetKey", ignoreCase = true) ||
                                        normalizeBlockKey(f.blockNumber) == normTargetKey
                                    ))
                            )
                }
                for (f in linkedFreight) {
                    if (reversedFreightIds.add(f.id)) {
                        val frtRes = reverseSingleTxnRecord(f, "Linked pending purchase reversed: $reason")
                        if (!frtRes.success) return frtRes
                    }
                }
            }

            // Case D: Cutting Charges Reversal
            original.type == TransactionType.CUTTING_CHARGES.name -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val cr = inventoryDao.getCuttingRecordByBlock(blockNum)
                    if (cr != null) {
                        inventoryDao.updateCuttingRecord(cr.copy(status = "REVERSED"))
                    }
                    val slabs = inventoryDao.getSlabsByBlock(blockNum)
                    for (s in slabs) {
                        inventoryDao.updateFinishedSlab(s.copy(status = "REVERSED", availableSqft = 0.0))
                    }
                    val compEntries = journalDao.getAllJournalEntriesSync().filter {
                        it.transactionId.startsWith("COMPLETION-$blockNum") || it.id.startsWith("JE-COMPLETION-$blockNum")
                    }
                    for (ce in compEntries) {
                        val lines = journalDao.getLinesByEntryId(ce.id)
                        val revCeId = "JE-REV-" + ce.id.removePrefix("JE-")
                        if (lines.isNotEmpty() && journalDao.getLinesByEntryId(revCeId).isEmpty()) {
                            journalDao.insertJournalEntry(
                                JournalEntryEntity(
                                    id = revCeId,
                                    transactionId = ce.transactionId,
                                    date = System.currentTimeMillis(),
                                    reference = ce.reference,
                                    description = "Reversal of ${ce.description}"
                                )
                            )
                            journalDao.insertJournalLines(
                                lines.map {
                                    JournalLineEntity(
                                        journalEntryId = revCeId,
                                        accountId = it.accountId,
                                        accountName = it.accountName,
                                        debit = it.credit,
                                        credit = it.debit,
                                        description = "Reversal: ${it.description}"
                                    )
                                }
                            )
                        }
                    }
                    val block = inventoryDao.getRawBlock(blockNum)
                    if (block != null) {
                        inventoryDao.updateRawBlock(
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
                }
            }

            // Case E: Sale Reversal
            original.type == TransactionType.SALE.name -> {
                val isRawSale = original.saleCategory == "RAW_BLOCK_SALE" || (!original.blockNumber.isNullOrBlank() && original.slabId.isNullOrBlank())
                if (isRawSale && !original.blockNumber.isNullOrBlank()) {
                    val block = findRawBlockNormalized(original.blockNumber)
                    if (block != null && block.cuttingStatus == "SOLD_RAW" && block.purchaseStatus != "REVERSED") {
                        inventoryDao.updateRawBlock(
                            block.copy(
                                cuttingStatus = "RAW",
                                saleDateString = null,
                                saleAmount = null,
                                buyerName = null
                            )
                        )
                    }
                } else if (!original.slabId.isNullOrBlank()) {
                    val origEntry = journalDao.getEntryByTxnId(original.id)
                    val decodedAlloc = decodeSlabAllocTag(origEntry?.description)
                    if (decodedAlloc.isNotEmpty()) {
                        for ((allocId, sqftAndPieces) in decodedAlloc) {
                            val slab = findFinishedSlabNormalized(allocId) ?: continue
                            if (slab.status == "REVERSED") continue
                            val (returnedSqft, returnedPieces) = sqftAndPieces
                            val newSold = (slab.soldSqft - returnedSqft).coerceAtLeast(0.0)
                            val newAvailable = (slab.totalSqft - newSold).coerceIn(0.0, slab.totalSqft)
                            val newPieces = restoreSlabPieces(slab, newAvailable, returnedPieces)
                            val newStatus = when {
                                newAvailable <= 0.01 -> "SOLD_OUT"
                                newSold > 0.01 -> "PARTIALLY_SOLD"
                                else -> "IN_STOCK"
                            }
                            inventoryDao.updateFinishedSlab(
                                slab.copy(
                                    soldSqft = newSold,
                                    availableSqft = newAvailable,
                                    quantityPieces = newPieces,
                                    status = newStatus
                                )
                            )
                        }
                    } else {
                        val ids = original.slabId.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                        val reqSqft = original.squareFeet ?: 0.0
                        var remainingLegacySqft = reqSqft
                        for (singleId in ids) {
                            val slab = findFinishedSlabNormalized(singleId) ?: continue
                            if (slab.status == "REVERSED") continue
                            val returnedSqft = when {
                                ids.size == 1 -> reqSqft.coerceAtMost(slab.soldSqft)
                                reqSqft > 0.01 -> {
                                    val portion = remainingLegacySqft.coerceAtMost(slab.soldSqft)
                                    remainingLegacySqft = (remainingLegacySqft - portion).coerceAtLeast(0.0)
                                    portion
                                }
                                else -> slab.soldSqft
                            }
                            val newSold = (slab.soldSqft - returnedSqft).coerceAtLeast(0.0)
                            val newAvailable = (slab.totalSqft - newSold).coerceIn(0.0, slab.totalSqft)
                            val newPieces = restoreSlabPieces(slab, newAvailable, 0)
                            val newStatus = when {
                                newAvailable <= 0.01 -> "SOLD_OUT"
                                newSold > 0.01 -> "PARTIALLY_SOLD"
                                else -> "IN_STOCK"
                            }
                            inventoryDao.updateFinishedSlab(
                                slab.copy(
                                    soldSqft = newSold,
                                    availableSqft = newAvailable,
                                    quantityPieces = newPieces,
                                    status = newStatus
                                )
                            )
                        }
                    }
                }
            }

            // Case F: Direct Freight Reversal
            original.type == TransactionType.FREIGHT.name -> {
                val blockNum = original.blockNumber?.trim()
                if (!blockNum.isNullOrBlank()) {
                    val block = inventoryDao.getRawBlock(blockNum) ?: inventoryDao.getRawBlock(blockNum.uppercase(Locale.US))
                    if (block != null && block.purchaseStatus == "PENDING_RATE") {
                        inventoryDao.updateRawBlock(
                            block.copy(
                                freightCost = 0.0,
                                totalLandedCost = block.purchaseCost
                            )
                        )
                    }
                    if (!original.parentInvoiceId.isNullOrBlank()) {
                        val parent = transactionDao.getTransactionById(original.parentInvoiceId)
                        if (parent != null && parent.purchaseStatus == "PENDING_RATE") {
                            transactionDao.updateTransaction(
                                parent.copy(
                                    amount = 0.0,
                                    freightAmount = 0.0,
                                    paidAmount = 0.0,
                                    paymentStatus = "UNPAID"
                                )
                            )
                        }
                    }
                }
            }

            // Case G: Customer or Supplier Payment Reversal
            original.type == TransactionType.CUSTOMER_PAYMENT.name || original.type == TransactionType.SUPPLIER_PAYMENT.name -> {
                if (!original.parentInvoiceId.isNullOrBlank()) {
                    val cashBankIds = accountDao.getAllAccountsSync()
                        .filter {
                            it.category == AccountCategory.ASSET.name && (
                                it.subCategory == AccountSubCategory.CASH.name ||
                                    it.subCategory == AccountSubCategory.BANK.name ||
                                    it.partyType == "CASH_HOLDER"
                                )
                        }
                        .map { it.id }
                        .toSet()

                    val parent = transactionDao.getTransactionById(original.parentInvoiceId)
                    if (parent != null) {
                        val remainingChildPayments = allTxns.filter {
                            !it.isReversed && !it.id.startsWith("REV-") && it.id != original.id &&
                                it.parentInvoiceId == parent.id &&
                                (it.type == TransactionType.CUSTOMER_PAYMENT.name || it.type == TransactionType.SUPPLIER_PAYMENT.name)
                        }.sumOf { it.amount }
                        val initialCashPaid = journalDao.getLinesByEntryId("JE-${parent.id}")
                            .filter { it.accountId in cashBankIds }
                            .sumOf { line ->
                                if (parent.type == TransactionType.SALE.name) (line.debit - line.credit)
                                else (line.credit - line.debit)
                            }
                            .coerceAtLeast(0.0)
                        val remainingPaid = (initialCashPaid + remainingChildPayments).coerceIn(0.0, parent.amount)
                        val newStatus = when {
                            remainingPaid >= parent.amount - 0.01 -> "PAID"
                            remainingPaid > 0.01 -> "PARTIALLY_PAID"
                            else -> "UNPAID"
                        }
                        transactionDao.updateTransaction(
                            parent.copy(
                                paidAmount = remainingPaid,
                                paymentStatus = newStatus
                            )
                        )
                    }
                    val cuttingRecord = inventoryDao.getAllCuttingRecordsSync().firstOrNull { "TXN-${it.id}" == original.parentInvoiceId }
                    if (cuttingRecord != null) {
                        val remainingChildPayments = allTxns.filter {
                            !it.isReversed && !it.id.startsWith("REV-") && it.id != original.id &&
                                it.parentInvoiceId == original.parentInvoiceId &&
                                (it.type == TransactionType.CUSTOMER_PAYMENT.name || it.type == TransactionType.SUPPLIER_PAYMENT.name)
                        }.sumOf { it.amount }
                        val initialCuttingPaid = journalDao.getLinesByEntryId("JE-${original.parentInvoiceId}")
                            .filter { it.accountId in cashBankIds }
                            .sumOf { line -> (line.credit - line.debit) }
                            .coerceAtLeast(0.0)
                        val remainingCuttingPaid = (initialCuttingPaid + remainingChildPayments).coerceIn(0.0, cuttingRecord.totalCuttingCost)
                        inventoryDao.updateCuttingRecord(cuttingRecord.copy(paidAmount = remainingCuttingPaid))
                    }
                }
            }

            // Case H: Slab Stock Adjustment Reversal
            original.type == TransactionType.STOCK_ADJUSTMENT.name && !original.slabId.isNullOrBlank() -> {
                val slab = inventoryDao.getFinishedSlab(original.slabId)
                if (slab != null) {
                    val isPositive = original.description.contains("+")
                    val parsedSqft = original.squareFeet ?: (if (slab.costPerSqft > 0) original.amount / slab.costPerSqft else 0.0)
                    val delta = if (isPositive) -parsedSqft else parsedSqft
                    val newAvailable = (slab.availableSqft + delta).coerceIn(0.0, slab.totalSqft)
                    val newTotal = (slab.totalSqft + delta).coerceAtLeast(newAvailable)
                    val newStatus = if (newAvailable <= 0.01) "SOLD_OUT" else "IN_STOCK"
                    inventoryDao.updateFinishedSlab(
                        slab.copy(
                            totalSqft = newTotal,
                            availableSqft = newAvailable,
                            status = newStatus
                        )
                    )
                }
            }
        }

        return ReversalResult(true, "Transaction ${original.id} was reversed successfully.")
    }

    private suspend fun loadPrimaryJournalLinesForTxn(txnId: String): List<JournalLineEntity> {
        val primaryEntryId = "JE-$txnId"
        val directLines = journalDao.getLinesByEntryId(primaryEntryId)
        if (directLines.isNotEmpty() || journalDao.getEntryById(primaryEntryId) != null) {
            return directLines
        }
        val entry = journalDao.getEntriesByTxnId(txnId)
            .firstOrNull { !it.id.startsWith("JE-FIN-ALLOC-") && !it.id.startsWith("JE-REV-ALLOC-") }
        return if (entry != null) journalDao.getLinesByEntryId(entry.id) else emptyList()
    }

    private suspend fun hasPrimaryJournalEntryForTxn(reversalTxnId: String, reversalEntryId: String): Boolean {
        if (journalDao.getEntryById(reversalEntryId) != null) return true
        if (journalDao.getLinesByEntryId(reversalEntryId).isNotEmpty()) return true
        return journalDao.getEntriesByTxnId(reversalTxnId)
            .any { !it.id.startsWith("JE-FIN-ALLOC-") && !it.id.startsWith("JE-REV-ALLOC-") }
    }

    private suspend fun reverseSingleTxnRecord(txn: TransactionEntity, reason: String): ReversalResult {
        val freshTxn = transactionDao.getTransactionById(txn.id)
            ?: return ReversalResult(true, "Transaction ${txn.id} not found.")
        if (freshTxn.isReversed) return ReversalResult(true, "Transaction ${freshTxn.id} already reversed.")
        if (!freshTxn.reversalOfTxnId.isNullOrBlank() || freshTxn.id.startsWith("REV-")) {
            return ReversalResult(false, "Cannot reverse reversal audit entry ${freshTxn.id}.")
        }

        val revId = "REV-" + freshTxn.id
        val existingReversal = transactionDao.getTransactionById(revId)
            ?: transactionDao.getAllTransactionsSync().firstOrNull { it.reversalOfTxnId == freshTxn.id }

        if (existingReversal != null) {
            transactionDao.updateTransaction(freshTxn.copy(isReversed = true))
            return ReversalResult(true, "Marked existing reversed transaction ${freshTxn.id} without duplicate.")
        }

        // Validate original journal balance BEFORE setting isReversed = true or inserting reversal transaction
        val origLines = loadPrimaryJournalLinesForTxn(freshTxn.id)
        val origDebits = origLines.sumOf { it.debit }
        val origCredits = origLines.sumOf { it.credit }
        if (origLines.isNotEmpty() && kotlin.math.abs(origDebits - origCredits) >= 0.01) {
            return ReversalResult(
                false,
                "Cannot reverse ${freshTxn.id}: existing journal entry is unbalanced (Debits: $origDebits vs Credits: $origCredits)."
            )
        }

        transactionDao.updateTransaction(freshTxn.copy(isReversed = true))
        transactionDao.insertTransaction(
            freshTxn.copy(
                id = revId,
                description = "REVERSAL: ${freshTxn.description} ($reason)",
                reversalOfTxnId = freshTxn.id,
                isReversed = true,
                createdAt = System.currentTimeMillis()
            )
        )

        val revJeId = "JE-" + revId
        val origBalanced = origLines.isNotEmpty() && kotlin.math.abs(origDebits - origCredits) < 0.01
        if (origBalanced && !hasPrimaryJournalEntryForTxn(revId, revJeId)) {
            journalDao.insertJournalEntry(
                JournalEntryEntity(
                    id = revJeId,
                    transactionId = revId,
                    date = System.currentTimeMillis(),
                    reference = revId,
                    description = "Reversal of ${freshTxn.id}: $reason"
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
        }
        return ReversalResult(true, "Transaction ${freshTxn.id} reversed successfully.")
    }

    private fun normalizeBlockKey(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        return raw.trim()
            .replace(Regex("(?i)^block(?:\\s*(?:no\\.?|number|:|#)|\\s+)\\s*"), "")
            .replace(Regex("(?i)^blk\\s*(?:no\\.?|number|:)\\s*"), "")
            .trim()
            .removePrefix("#")
            .trim()
            .uppercase(Locale.US)
    }

    private suspend fun findRawBlockByBlockKey(blockNumber: String): RawBlockEntity? {
        val direct = findRawBlockNormalized(blockNumber)
        if (direct != null) return direct
        val targetKey = normalizeBlockKey(blockNumber)
        if (targetKey.isBlank()) return null
        return inventoryDao.getAllRawBlocksSync().firstOrNull {
            normalizeBlockKey(it.blockNumber) == targetKey
        }
    }

    suspend fun clearAllFinancialData() {
        // 1. Wipe all financial transactions
        transactionDao.clearAll()

        // 2. Wipe all double-entry journals
        journalDao.clearAllJournalLines()
        journalDao.clearAllJournalEntries()

        // 3. Clear all inventory records
        inventoryDao.clearAllCuttingRecords()
        inventoryDao.clearAllFinishedSlabs()
        inventoryDao.clearAllRawBlocks()

        // 4. Clear stone colors and slab widths (empty master data)
        stoneColorDao.clearAllStoneColors()

        // 5. Reset Chart of Accounts: clear all accounts and re-insert only core system accounts with 0.0 balance
        accountDao.clearAll()
        val coreAccounts = listOf(
            AccountEntity("acc_cash_muhammad", "1010", "Muhammad Account", AccountCategory.ASSET.name, AccountSubCategory.CASH.name, "CASH_HOLDER", isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cash_salman", "1020", "Salman Sb Account", AccountCategory.ASSET.name, AccountSubCategory.CASH.name, "CASH_HOLDER", isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_inv_raw_blocks", "1310", "Raw Block Inventory", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_RAW.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_inv_finished_slabs", "1320", "Finished Slab Inventory", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_FINISHED.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_muhammad", "3010", "Muhammad Capital", AccountCategory.EQUITY.name, AccountSubCategory.CAPITAL.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_salman", "3020", "Salman Ayub Capital", AccountCategory.EQUITY.name, AccountSubCategory.CAPITAL.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_equity_drawings", "3030", "Owner Drawings", AccountCategory.EQUITY.name, AccountSubCategory.DRAWINGS.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_sales", "4010", "Sales Revenue", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_other", "4090", "Other Income", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_stone", "5010", "Stone Cost of Goods Sold", AccountCategory.COGS.name, AccountSubCategory.PURCHASES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_cutting", "5020", "Cutting Charges", AccountCategory.COGS.name, AccountSubCategory.CUTTING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_freight", "6010", "Freight & Transportation Expense", AccountCategory.EXPENSE.name, AccountSubCategory.TRANSPORT_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_electricity", "6020", "Factory Electricity & Fuel Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_vehicle_maintenance", "6030", "Vehicle Maintenance Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_labor", "6040", "Factory Labor & Wages Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_food", "6050", "Office & Food Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_exp_stock_adjustment", "6090", "Stock Adjustment Expense", AccountCategory.EXPENSE.name, AccountSubCategory.OPERATING_EXPENSE.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_cogs_raw_blocks", "5015", "Raw Block Cost of Goods Sold", AccountCategory.COGS.name, AccountSubCategory.PURCHASES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_rev_raw_blocks", "4015", "Raw Block Sales Revenue", AccountCategory.REVENUE.name, AccountSubCategory.SALES.name, isSystem = true, openingBalance = 0.0),
            AccountEntity("acc_wip_cutting", "1330", "Cutting Work-in-Progress", AccountCategory.ASSET.name, AccountSubCategory.INVENTORY_RAW.name, isSystem = true, openingBalance = 0.0)
        )
        accountDao.insertAccounts(coreAccounts)
    }

    // =========================================================================
    // SALE STOCK VALIDATION, ALLOCATION & PIECE TRACKING HELPERS
    // =========================================================================

    private data class SlabSaleAllocation(
        val slab: FinishedSlabEntity,
        val soldSqft: Double,
        val piecesDeducted: Int
    )

    private data class PlannedSalePlan(
        val isRawBlockSale: Boolean,
        val oldRawBlock: RawBlockEntity? = null,
        val newRawBlock: RawBlockEntity? = null,
        val oldSlabAllocations: Map<String, Pair<Double, Int>> = emptyMap(),
        val newSlabAllocations: List<SlabSaleAllocation> = emptyList(),
        val slabsById: Map<String, FinishedSlabEntity> = emptyMap(),
        val baseSoldById: Map<String, Double> = emptyMap(),
        val baseAvailById: Map<String, Double> = emptyMap(),
        val basePiecesById: Map<String, Int> = emptyMap()
    )

    private val SLAB_ALLOC_REGEX = Regex("\\[SLAB_ALLOC:([^\\]]+)\\]")

    private fun encodeSlabAllocTag(allocations: List<SlabSaleAllocation>): String {
        val encoded = allocations.joinToString("|") { alloc ->
            val cleanId = alloc.slab.slabId.replace("|", "_").replace("=", "_")
            "$cleanId=${String.format(Locale.US, "%.4f", alloc.soldSqft)}:${alloc.piecesDeducted}"
        }
        return "[SLAB_ALLOC:$encoded]"
    }

    private fun decodeSlabAllocTag(description: String?): Map<String, Pair<Double, Int>> {
        if (description.isNullOrBlank()) return emptyMap()
        val match = SLAB_ALLOC_REGEX.find(description) ?: return emptyMap()
        val body = match.groupValues.getOrNull(1)?.trim().orEmpty()
        if (body.isBlank()) return emptyMap()
        val result = linkedMapOf<String, Pair<Double, Int>>()
        val tokens = if (body.contains('|') || body.contains('=')) {
            body.split("|")
        } else {
            body.split(",")
        }
        for (rawToken in tokens) {
            val token = rawToken.trim()
            if (token.isBlank()) continue
            val eqIdx = token.lastIndexOf('=')
            if (eqIdx > 0) {
                val slabKey = token.substring(0, eqIdx).trim()
                val metrics = token.substring(eqIdx + 1).trim()
                val parts = metrics.split(":")
                val sqft = parts.getOrNull(0)?.toDoubleOrNull() ?: continue
                val pieces = parts.getOrNull(1)?.toIntOrNull() ?: 0
                if (slabKey.isNotBlank() && sqft > 0.0) {
                    val prev = result[slabKey]
                    result[slabKey] = ((prev?.first ?: 0.0) + sqft) to ((prev?.second ?: 0) + pieces)
                }
            } else {
                val colonIdx = token.lastIndexOf(':')
                if (colonIdx <= 0) continue
                val slabKey = token.substring(0, colonIdx).trim()
                val sqft = token.substring(colonIdx + 1).trim().toDoubleOrNull() ?: continue
                if (slabKey.isNotBlank() && sqft > 0.0) {
                    val prev = result[slabKey]
                    result[slabKey] = ((prev?.first ?: 0.0) + sqft) to (prev?.second ?: 0)
                }
            }
        }
        return result
    }

    private suspend fun findRawBlockNormalized(blockNumber: String): RawBlockEntity? {
        val trimmed = blockNumber.trim()
        if (trimmed.isEmpty()) return null
        return inventoryDao.getRawBlock(trimmed)
            ?: inventoryDao.getRawBlock(trimmed.uppercase(Locale.US))
            ?: inventoryDao.getAllRawBlocksSync().firstOrNull {
                it.blockNumber.trim().equals(trimmed, ignoreCase = true)
            }
    }

    private suspend fun findFinishedSlabNormalized(slabId: String): FinishedSlabEntity? {
        val trimmed = slabId.trim()
        if (trimmed.isEmpty()) return null
        return inventoryDao.getFinishedSlab(trimmed)
            ?: inventoryDao.getAllFinishedSlabsSync().firstOrNull {
                it.slabId.trim().equals(trimmed, ignoreCase = true)
            }
    }

    private fun computeRemainingPieces(
        slab: FinishedSlabEntity,
        baseAvailable: Double,
        basePieces: Int,
        newAvailable: Double
    ): Pair<Int, Int> {
        if (newAvailable <= 0.01) {
            return 0 to basePieces.coerceAtLeast(0)
        }
        if (basePieces <= 1) {
            return 1 to 0
        }
        val dimPieceSqft = if (slab.lengthInches > 0.0 && slab.widthInches > 0.0) {
            (slab.lengthInches * slab.widthInches) / 144.0
        } else 0.0
        val remaining = if (dimPieceSqft > 0.01 &&
            kotlin.math.ceil(baseAvailable / dimPieceSqft - 1e-6).toInt() == basePieces
        ) {
            kotlin.math.ceil(newAvailable / dimPieceSqft - 1e-6).toInt().coerceIn(1, basePieces)
        } else {
            val ratio = if (baseAvailable > 0.01) (newAvailable / baseAvailable).coerceIn(0.0, 1.0) else 1.0
            kotlin.math.ceil(basePieces * ratio - 1e-6).toInt().coerceIn(1, basePieces)
        }
        val deducted = (basePieces - remaining).coerceAtLeast(0)
        return remaining to deducted
    }

    private fun restoreSlabPieces(
        slab: FinishedSlabEntity,
        newAvailable: Double,
        returnedPieces: Int
    ): Int {
        if (newAvailable <= 0.01) return 0
        if (returnedPieces > 0) return (slab.quantityPieces + returnedPieces).coerceAtLeast(1)
        if (slab.quantityPieces > 0) return slab.quantityPieces
        val dimPieceSqft = if (slab.lengthInches > 0.0 && slab.widthInches > 0.0) {
            (slab.lengthInches * slab.widthInches) / 144.0
        } else 0.0
        return if (dimPieceSqft > 0.01) {
            val wholePieces = kotlin.math.round(slab.totalSqft / dimPieceSqft).toInt().coerceAtLeast(1)
            if (wholePieces > 1 && kotlin.math.abs(wholePieces * dimPieceSqft - slab.totalSqft) < 1.0) {
                kotlin.math.ceil(newAvailable / dimPieceSqft - 1e-6).toInt().coerceIn(1, wholePieces)
            } else 1
        } else 1
    }

    private suspend fun prepareAndValidateSale(
        txn: TransactionEntity,
        existingTxn: TransactionEntity?
    ): PlannedSalePlan {
        val oldSlabAllocations = linkedMapOf<String, Pair<Double, Int>>()
        var oldRawBlock: RawBlockEntity? = null
        val slabsById = linkedMapOf<String, FinishedSlabEntity>()

        if (existingTxn != null && !existingTxn.isReversed && existingTxn.type == TransactionType.SALE.name) {
            val oldIsRaw = existingTxn.saleCategory == "RAW_BLOCK_SALE" ||
                (!existingTxn.blockNumber.isNullOrBlank() && existingTxn.slabId.isNullOrBlank())
            if (oldIsRaw && !existingTxn.blockNumber.isNullOrBlank()) {
                oldRawBlock = findRawBlockNormalized(existingTxn.blockNumber)
            } else if (!existingTxn.slabId.isNullOrBlank()) {
                val oldEntry = journalDao.getEntryByTxnId(existingTxn.id)
                val decoded = decodeSlabAllocTag(oldEntry?.description)
                if (decoded.isNotEmpty()) {
                    for ((k, v) in decoded) {
                        val s = findFinishedSlabNormalized(k) ?: continue
                        slabsById[s.slabId] = s
                        oldSlabAllocations[s.slabId] = v
                    }
                } else {
                    val oldIds = existingTxn.slabId.split(",").map { it.trim() }.filter { it.isNotBlank() }.distinct()
                    val oldResolved = oldIds.mapNotNull { findFinishedSlabNormalized(it) }
                    for (s in oldResolved) slabsById[s.slabId] = s
                    if (oldResolved.size == 1) {
                        val s = oldResolved.first()
                        oldSlabAllocations[s.slabId] = ((existingTxn.squareFeet ?: 0.0).coerceAtMost(s.soldSqft) to 0)
                    } else if (oldResolved.size > 1) {
                        val oldReq = existingTxn.squareFeet ?: 0.0
                        if (oldReq > 0.01) {
                            var rem = oldReq
                            for (s in oldResolved) {
                                val take = rem.coerceAtMost(s.soldSqft)
                                rem = (rem - take).coerceAtLeast(0.0)
                                oldSlabAllocations[s.slabId] = take to 0
                            }
                        } else {
                            for (s in oldResolved) {
                                oldSlabAllocations[s.slabId] = s.soldSqft to 0
                            }
                        }
                    }
                }
            }
        }

        val newIsRaw = txn.saleCategory == "RAW_BLOCK_SALE" ||
            (!txn.blockNumber.isNullOrBlank() && txn.slabId.isNullOrBlank())

        if (newIsRaw) {
            val blkInput = txn.blockNumber?.trim().orEmpty()
            if (blkInput.isBlank()) {
                throw IllegalStateException("Please select an available raw block for Raw Block Sale.")
            }
            val targetBlock = findRawBlockNormalized(blkInput)
                ?: throw IllegalStateException("Raw block #$blkInput was not found in Block Inventory.")

            val isSameBlockReEdit = oldRawBlock != null &&
                oldRawBlock.blockNumber.trim().equals(targetBlock.blockNumber.trim(), ignoreCase = true)

            if (!isSameBlockReEdit) {
                if (targetBlock.purchaseStatus.equals("REVERSED", ignoreCase = true) ||
                    targetBlock.cuttingStatus.equals("REVERSED", ignoreCase = true)
                ) {
                    throw IllegalStateException("Block #${targetBlock.blockNumber} was reversed and cannot be sold.")
                }
                val hasActiveCutting = inventoryDao.getAllCuttingRecordsSync().any {
                    it.blockNumber.trim().equals(targetBlock.blockNumber.trim(), ignoreCase = true) &&
                        !it.status.equals("REVERSED", ignoreCase = true)
                }
                val hasActiveSlabs = inventoryDao.getSlabsByBlock(targetBlock.blockNumber).any {
                    !it.status.equals("REVERSED", ignoreCase = true)
                }
                if (hasActiveCutting ||
                    hasActiveSlabs ||
                    targetBlock.cuttingStatus in listOf("PROCESSING", "IN_CUTTING", "SLICED")
                ) {
                    throw IllegalStateException(
                        "Block #${targetBlock.blockNumber} has already entered cutting/slab production (${targetBlock.cuttingStatus}) and cannot be sold as a raw block."
                    )
                }
                if (!targetBlock.cuttingStatus.equals("RAW", ignoreCase = true)) {
                    throw IllegalStateException(
                        "Block #${targetBlock.blockNumber} is not available for raw sale (Status: ${targetBlock.cuttingStatus})."
                    )
                }
            }

            // Compute base states for any previously deducted slabs (e.g. if editing SLAB_SALE -> RAW_BLOCK_SALE)
            val baseSoldById = mutableMapOf<String, Double>()
            val baseAvailById = mutableMapOf<String, Double>()
            val basePiecesById = mutableMapOf<String, Int>()
            for ((sid, slab) in slabsById) {
                val (oldSqft, oldPieces) = oldSlabAllocations[sid] ?: (0.0 to 0)
                val bSold = (slab.soldSqft - oldSqft).coerceAtLeast(0.0)
                val bAvail = (slab.totalSqft - bSold).coerceIn(0.0, slab.totalSqft)
                val bPieces = restoreSlabPieces(slab.copy(soldSqft = bSold, availableSqft = bAvail), bAvail, oldPieces)
                baseSoldById[sid] = bSold
                baseAvailById[sid] = bAvail
                basePiecesById[sid] = bPieces
            }

            return PlannedSalePlan(
                isRawBlockSale = true,
                oldRawBlock = oldRawBlock,
                newRawBlock = targetBlock,
                oldSlabAllocations = oldSlabAllocations,
                newSlabAllocations = emptyList(),
                slabsById = slabsById,
                baseSoldById = baseSoldById,
                baseAvailById = baseAvailById,
                basePiecesById = basePiecesById
            )
        }

        // FINISHED SLAB SALE validation & planning
        val rawRequestedIds = txn.slabId
            ?.split(",")
            ?.map { it.trim() }
            ?.filter { it.isNotBlank() }
            .orEmpty()
        val explicitNotesAllocations = decodeSlabAllocTag(txn.notes)
        if (explicitNotesAllocations.isNotEmpty() &&
            rawRequestedIds.size != rawRequestedIds.distinctBy { it.uppercase(Locale.US) }.size
        ) {
            throw IllegalStateException("Duplicate stock lot selected in sale voucher. Each line must select a distinct lot.")
        }
        val requestedIds = rawRequestedIds.distinct()

        if (txn.saleCategory == "SLAB_SALE" && requestedIds.isEmpty()) {
            throw IllegalStateException("Please select at least one finished slab from inventory.")
        }

        val resolvedNewSlabs = mutableListOf<FinishedSlabEntity>()
        val seenNormIds = mutableSetOf<String>()
        for (rawId in requestedIds) {
            val slab = findFinishedSlabNormalized(rawId)
                ?: throw IllegalStateException("Finished slab #$rawId was not found in inventory.")
            if (slab.status.equals("REVERSED", ignoreCase = true)) {
                throw IllegalStateException("Finished slab #${slab.slabId} has been reversed and cannot be sold.")
            }
            if (seenNormIds.add(slab.slabId)) {
                slabsById[slab.slabId] = slab
                resolvedNewSlabs.add(slab)
            }
        }

        val baseSoldById = mutableMapOf<String, Double>()
        val baseAvailById = mutableMapOf<String, Double>()
        val basePiecesById = mutableMapOf<String, Int>()
        for ((sid, slab) in slabsById) {
            val (oldSqft, oldPieces) = oldSlabAllocations[sid] ?: (0.0 to 0)
            val bSold = (slab.soldSqft - oldSqft).coerceAtLeast(0.0)
            val bAvail = (slab.totalSqft - bSold).coerceIn(0.0, slab.totalSqft)
            val bPieces = restoreSlabPieces(slab.copy(soldSqft = bSold, availableSqft = bAvail), bAvail, oldPieces)
            baseSoldById[sid] = bSold
            baseAvailById[sid] = bAvail
            basePiecesById[sid] = bPieces
        }

        if (resolvedNewSlabs.isEmpty()) {
            return PlannedSalePlan(
                isRawBlockSale = false,
                oldRawBlock = oldRawBlock,
                newRawBlock = null,
                oldSlabAllocations = oldSlabAllocations,
                newSlabAllocations = emptyList(),
                slabsById = slabsById,
                baseSoldById = baseSoldById,
                baseAvailById = baseAvailById,
                basePiecesById = basePiecesById
            )
        }

        val normalizedExplicitAllocById = linkedMapOf<String, Double>()
        if (explicitNotesAllocations.isNotEmpty()) {
            for ((allocKey, pair) in explicitNotesAllocations) {
                val matchedSlab = resolvedNewSlabs.firstOrNull {
                    it.slabId.trim().equals(allocKey.trim(), ignoreCase = true)
                }
                if (matchedSlab != null) {
                    normalizedExplicitAllocById[matchedSlab.slabId] =
                        (normalizedExplicitAllocById[matchedSlab.slabId] ?: 0.0) + pair.first
                }
            }
        }
        val useExplicitPerLotPlan = normalizedExplicitAllocById.isNotEmpty() &&
            normalizedExplicitAllocById.size == resolvedNewSlabs.size

        val totalBaseAvailable = resolvedNewSlabs.sumOf { baseAvailById[it.slabId] ?: 0.0 }
        val targetTotalSqft = when {
            useExplicitPerLotPlan -> normalizedExplicitAllocById.values.sum()
            txn.squareFeet == null -> totalBaseAvailable
            else -> {
                if (txn.squareFeet <= 0.001) {
                    throw IllegalStateException("Sold square feet must be greater than zero.")
                }
                txn.squareFeet
            }
        }

        if (useExplicitPerLotPlan) {
            for (s in resolvedNewSlabs) {
                val reqForLot = normalizedExplicitAllocById[s.slabId] ?: 0.0
                if (reqForLot <= 0.001) {
                    throw IllegalStateException("Sold square feet for slab #${s.slabId} must be greater than zero.")
                }
                val availForLot = baseAvailById[s.slabId] ?: 0.0
                if (reqForLot > availForLot + 0.01) {
                    throw IllegalStateException(
                        "Insufficient finished slab stock for ${s.slabId}: requested ${String.format(Locale.US, "%.2f", reqForLot)} sqft, but only ${String.format(Locale.US, "%.2f", availForLot)} sqft available."
                    )
                }
            }
        } else if (targetTotalSqft > totalBaseAvailable + 0.01) {
            throw IllegalStateException(
                "Insufficient finished slab stock: requested ${String.format(Locale.US, "%.2f", targetTotalSqft)} sqft, but only ${String.format(Locale.US, "%.2f", totalBaseAvailable)} sqft available."
            )
        }

        val oldTotalAllocated = oldSlabAllocations.values.sumOf { it.first }
        val perLotMatchesOld = if (useExplicitPerLotPlan) {
            resolvedNewSlabs.all { s ->
                val oldLot = oldSlabAllocations[s.slabId]?.first ?: -1.0
                val newLot = normalizedExplicitAllocById[s.slabId] ?: -2.0
                kotlin.math.abs(oldLot - newLot) < 0.001
            }
        } else true
        val sameSlabSetAndQty = existingTxn != null &&
            !existingTxn.isReversed &&
            oldSlabAllocations.isNotEmpty() &&
            resolvedNewSlabs.map { it.slabId } == oldSlabAllocations.keys.toList() &&
            kotlin.math.abs(targetTotalSqft - oldTotalAllocated) < 0.001 &&
            perLotMatchesOld

        val newAllocations = if (sameSlabSetAndQty) {
            resolvedNewSlabs.map { s ->
                val (oldSqft, oldPieces) = oldSlabAllocations[s.slabId]!!
                SlabSaleAllocation(s, oldSqft, oldPieces)
            }
        } else if (useExplicitPerLotPlan) {
            resolvedNewSlabs.mapNotNull { s ->
                val take = (normalizedExplicitAllocById[s.slabId] ?: 0.0).coerceAtLeast(0.0)
                if (take <= 0.0001) return@mapNotNull null
                val bAvail = baseAvailById[s.slabId] ?: 0.0
                val bPieces = basePiecesById[s.slabId] ?: s.quantityPieces
                val newAvail = (bAvail - take).coerceAtLeast(0.0)
                val (_, deductedPieces) = computeRemainingPieces(s, bAvail, bPieces, newAvail)
                SlabSaleAllocation(s, take, deductedPieces)
            }
        } else {
            var remaining = targetTotalSqft
            resolvedNewSlabs.mapNotNull { s ->
                if (remaining <= 0.0001) return@mapNotNull null
                val bAvail = baseAvailById[s.slabId] ?: 0.0
                val bPieces = basePiecesById[s.slabId] ?: s.quantityPieces
                val take = remaining.coerceAtMost(bAvail).coerceAtLeast(0.0)
                remaining = (remaining - take).coerceAtLeast(0.0)
                if (take <= 0.0001) return@mapNotNull null
                val newAvail = (bAvail - take).coerceAtLeast(0.0)
                val (_, deductedPieces) = computeRemainingPieces(s, bAvail, bPieces, newAvail)
                SlabSaleAllocation(s, take, deductedPieces)
            }
        }

        return PlannedSalePlan(
            isRawBlockSale = false,
            oldRawBlock = oldRawBlock,
            newRawBlock = null,
            oldSlabAllocations = oldSlabAllocations,
            newSlabAllocations = newAllocations,
            slabsById = slabsById,
            baseSoldById = baseSoldById,
            baseAvailById = baseAvailById,
            basePiecesById = basePiecesById
        )
    }
}
