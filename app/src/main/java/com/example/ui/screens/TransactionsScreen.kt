package com.example.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Add
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Edit
import androidx.compose.material.icons.filled.FilterList
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material.icons.filled.ReceiptLong
import androidx.compose.material.icons.filled.Search
import androidx.compose.material.icons.filled.Undo
import androidx.compose.foundation.verticalScroll
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.ReversalResult
import androidx.compose.material3.AlertDialog
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FloatingActionButton
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.JournalLineEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.ui.components.CurrencyText
import com.example.ui.components.DropdownItem
import com.example.ui.components.SmartSearchableDropdown
import com.example.ui.components.StatusBadge
import com.example.ui.components.StoneChip
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary

@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun TransactionsScreen(
    transactions: List<TransactionEntity>,
    journalLines: List<JournalLineEntity>,
    accounts: List<AccountEntity> = emptyList(),
    onAddTransactionClick: () -> Unit,
    onReverseTransaction: (String, String, (ReversalResult) -> Unit) -> Unit,
    onModifyTransaction: (TransactionEntity) -> Unit,
    onViewInvoice: ((TransactionEntity) -> Unit)? = null,
    onRecordPayment: ((TransactionEntity) -> Unit)? = null
) {
    var searchQuery by remember { mutableStateOf("") }
    var selectedFilter by remember { mutableStateOf("ALL") }
    var selectedTransactionForAction by remember { mutableStateOf<TransactionEntity?>(null) }
    var selectedTransactionForDetail by remember { mutableStateOf<TransactionEntity?>(null) }
    var transactionToEdit by remember { mutableStateOf<TransactionEntity?>(null) }
    var showReversedWarning by remember { mutableStateOf(false) }
    var transactionToReverse by remember { mutableStateOf<TransactionEntity?>(null) }
    var reversalReason by remember { mutableStateOf("") }
    var blockedReversalResult by remember { mutableStateOf<ReversalResult?>(null) }

    val filterOptions = listOf(
        "ALL" to "All",
        "SALE" to "Sales",
        "PURCHASE" to "Purchases",
        "FREIGHT" to "Freight",
        "CUSTOMER_PAYMENT" to "Cust Payments",
        "SUPPLIER_PAYMENT" to "Supp Payments",
        "CASH_EXPENSE" to "Expenses",
        "CUTTING_CHARGES" to "Cutting",
        "CASH_TRANSFER" to "Transfers"
    )

    val filteredTransactions = transactions.filter { txn ->
        val matchesFilter = when (selectedFilter) {
            "ALL" -> true
            else -> txn.type == selectedFilter
        }
        val q = searchQuery.trim().lowercase()
        val matchesSearch = q.isEmpty() ||
                txn.description.lowercase().contains(q) ||
                (txn.partyName?.lowercase()?.contains(q) == true) ||
                (txn.blockNumber?.lowercase()?.contains(q) == true) ||
                (txn.stoneColor?.lowercase()?.contains(q) == true) ||
                txn.id.lowercase().contains(q)

        matchesFilter && matchesSearch
    }

    Box(modifier = Modifier.fillMaxSize()) {
        Column(
            modifier = Modifier
                .fillMaxSize()
                .background(ObsidianBackground)
                .padding(horizontal = 16.dp)
                .testTag("transactions_screen")
        ) {
            Spacer(modifier = Modifier.height(12.dp))

            // Header with search
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Transactions & Ledgers",
                        color = TextPrimary,
                        fontSize = 20.sp,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                    Text(
                        text = "${filteredTransactions.size} entries recorded",
                        color = TextSecondary,
                        fontSize = 12.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }

                Spacer(modifier = Modifier.width(12.dp))

                Button(
                    onClick = onAddTransactionClick,
                    shape = RoundedCornerShape(10.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                    contentPadding = PaddingValues(horizontal = 14.dp, vertical = 0.dp),
                    modifier = Modifier
                        .height(40.dp)
                        .testTag("btn_new_transaction")
                ) {
                    Icon(Icons.Default.Add, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Add", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp, maxLines = 1)
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Search Bar
            OutlinedTextField(
                value = searchQuery,
                onValueChange = { searchQuery = it },
                placeholder = { Text("Search party, block #, description...", color = TextMuted) },
                leadingIcon = { Icon(Icons.Default.Search, contentDescription = null, tint = GoldPrimary) },
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("search_transaction_input"),
                colors = OutlinedTextFieldDefaults.colors(
                    focusedBorderColor = GoldPrimary,
                    unfocusedBorderColor = BorderSubtle,
                    focusedTextColor = TextPrimary,
                    unfocusedTextColor = TextPrimary,
                    focusedContainerColor = SurfaceCard,
                    unfocusedContainerColor = SurfaceCard
                ),
                shape = RoundedCornerShape(12.dp),
                singleLine = true
            )

            Spacer(modifier = Modifier.height(10.dp))

            // Horizontal Filter Chips
            LazyRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                modifier = Modifier.fillMaxWidth()
            ) {
                items(filterOptions) { (key, label) ->
                    val isSelected = selectedFilter == key
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(8.dp))
                            .background(if (isSelected) GoldPrimary else SurfaceCard)
                            .clickable { selectedFilter = key }
                            .padding(horizontal = 12.dp, vertical = 6.dp)
                    ) {
                        Text(
                            text = label,
                            color = if (isSelected) OnGoldAccent else TextSecondary,
                            fontSize = 12.sp,
                            fontWeight = if (isSelected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                }
            }

            Spacer(modifier = Modifier.height(12.dp))

            // Transaction List
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(10.dp)
            ) {
                if (filteredTransactions.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(40.dp),
                            contentAlignment = Alignment.Center
                        ) {
                            Column(horizontalAlignment = Alignment.CenterHorizontally) {
                                Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = TextMuted, modifier = Modifier.size(40.dp))
                                Spacer(modifier = Modifier.height(8.dp))
                                Text(
                                    text = if (searchQuery.isBlank() && selectedFilter == "ALL") "No transactions recorded yet." else "No matching transactions found.",
                                    color = TextMuted,
                                    fontSize = 13.sp
                                )
                            }
                        }
                    }
                } else {
                    items(filteredTransactions, key = { it.id }) { txn ->
                        val resolvedCashLabel = txn.cashAccountId?.let { id ->
                            accounts.find { it.id == id }?.name
                        } ?: when {
                            txn.cashAccountId?.contains("salman") == true -> "Salman Sb Acc"
                            txn.cashAccountId?.contains("muhammad") == true -> "Muhammad Acc"
                            !txn.cashAccountId.isNullOrBlank() -> txn.cashAccountId.removePrefix("acc_bank_").removePrefix("acc_cash_").replace("_", " ")
                            else -> "Credit / Unsettled"
                        }
                        TransactionCardItem(
                            txn = txn,
                            cashAccountLabel = resolvedCashLabel,
                            onClick = { selectedTransactionForAction = txn },
                            onReverseClick = { transactionToReverse = txn },
                            onInvoiceClick = { onViewInvoice?.invoke(txn) }
                        )
                    }
                }

                item {
                    Spacer(modifier = Modifier.height(90.dp))
                }
            }
        }

        // Transaction Action Options Dialog (View Details vs Edit)
        selectedTransactionForAction?.let { txn ->
            Dialog(
                onDismissRequest = { selectedTransactionForAction = null },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.92f)
                        .clip(RoundedCornerShape(18.dp)),
                    color = SurfaceDark
                ) {
                    Column(modifier = Modifier.padding(18.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Transaction Options",
                                color = TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                modifier = Modifier.weight(1f)
                            )
                            IconButton(
                                onClick = { selectedTransactionForAction = null },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                            }
                        }
                        Text(text = "${txn.id} • ${txn.dateString}", color = GoldPrimary, fontSize = 13.sp)
                        Spacer(modifier = Modifier.height(14.dp))

                        Button(
                            onClick = {
                                val t = selectedTransactionForAction
                                selectedTransactionForAction = null
                                selectedTransactionForDetail = t
                            },
                            modifier = Modifier
                                .fillMaxWidth()
                                .height(46.dp),
                            shape = RoundedCornerShape(10.dp),
                            colors = ButtonDefaults.buttonColors(containerColor = SurfaceElevated)
                        ) {
                            Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("View Details & Journal Lines", color = TextPrimary, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        val isReversedOrReversal = txn.isReversed || !txn.reversalOfTxnId.isNullOrBlank() || txn.id.startsWith("REV-")
                        if (!isReversedOrReversal) {
                            Button(
                                onClick = {
                                    val t = selectedTransactionForAction
                                    selectedTransactionForAction = null
                                    transactionToEdit = t
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .testTag("btn_edit_txn_action"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Edit / Modify Transaction", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            OutlinedButton(
                                onClick = {
                                    val t = selectedTransactionForAction
                                    selectedTransactionForAction = null
                                    transactionToReverse = t
                                },
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .height(46.dp)
                                    .testTag("btn_reverse_txn_action"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = LossRed)
                            ) {
                                Icon(Icons.Default.Undo, contentDescription = null, tint = LossRed, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(8.dp))
                                Text("Reverse / Cancel Transaction", color = LossRed, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }
                        }
                    }
                }
            }
        }

        // Transaction Detail Modal with Double-Entry Journal Lines
        selectedTransactionForDetail?.let { txn ->
            val matchingLines = journalLines.filter { it.journalEntryId == "JE-${txn.id}" }
            val hasInvoice = txn.invoiceNumber != null || txn.type == "SALE" || txn.type == "PURCHASE"

            Dialog(
                onDismissRequest = { selectedTransactionForDetail = null },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.95f)
                        .clip(RoundedCornerShape(18.dp)),
                    color = SurfaceDark
                ) {
                    Column(
                        modifier = Modifier
                            .padding(18.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(text = txn.id, color = GoldPrimary, fontSize = 14.sp, fontWeight = FontWeight.Bold)
                                Text(text = txn.dateString, color = TextMuted, fontSize = 12.sp)
                            }
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(
                                onClick = { selectedTransactionForDetail = null },
                                modifier = Modifier.size(36.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        Row(verticalAlignment = Alignment.CenterVertically) {
                            StatusBadge(status = txn.type)
                            if (txn.isReversed) {
                                Spacer(modifier = Modifier.width(8.dp))
                                Box(
                                    modifier = Modifier
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(LossRed.copy(alpha = 0.2f))
                                        .padding(horizontal = 6.dp, vertical = 2.dp)
                                ) {
                                    Text("REVERSED", color = LossRed, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(10.dp))
                        Text(text = txn.description, color = TextPrimary, fontSize = 15.sp, fontWeight = FontWeight.SemiBold)

                        if (!txn.partyName.isNullOrBlank()) {
                            Text(text = "Party: ${txn.partyName}", color = TextSecondary, fontSize = 13.sp)
                        }

                        if (!txn.stoneColor.isNullOrBlank()) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                StoneChip(stoneColor = txn.stoneColor)
                                if (!txn.blockNumber.isNullOrBlank()) {
                                    Spacer(modifier = Modifier.width(8.dp))
                                    Text(text = "Block: ${txn.blockNumber}", color = SkyBlue, fontSize = 12.sp)
                                }
                            }
                        }

                        // Invoice & Payment Summary Card if Sale or Purchase
                        if (hasInvoice) {
                            val paidAmt = txn.paidAmount ?: 0.0
                            val outstanding = (txn.amount - paidAmt).coerceAtLeast(0.0)
                            Spacer(modifier = Modifier.height(10.dp))
                            Card(
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = CardDefaults.cardColors(containerColor = SurfaceElevated)
                            ) {
                                Column(modifier = Modifier.padding(10.dp)) {
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.SpaceBetween,
                                        verticalAlignment = Alignment.CenterVertically
                                    ) {
                                        Text(
                                            text = "Invoice #${txn.invoiceNumber ?: txn.id}",
                                            color = GoldPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Bold
                                        )
                                        val isPendingRateTxn = txn.purchaseStatus == "PENDING_RATE"
                                        val isRevisedRateTxn = txn.purchaseStatus == "REVISED" || txn.id.startsWith("TXN-REV-")
                                        val badgeColor = when {
                                            isPendingRateTxn -> AmberPending
                                            isRevisedRateTxn -> SkyBlue
                                            outstanding <= 0.01 -> ProfitGreen
                                            paidAmt > 0.0 -> GoldLight
                                            else -> AmberPending
                                        }
                                        val badgeLabel = when {
                                            isPendingRateTxn -> "RATE PENDING"
                                            isRevisedRateTxn -> "RATE REVISED"
                                            outstanding <= 0.01 -> "PAID"
                                            paidAmt > 0.0 -> "PARTIAL"
                                            else -> "UNPAID"
                                        }
                                        Box(
                                            modifier = Modifier
                                                .clip(RoundedCornerShape(6.dp))
                                                .background(badgeColor.copy(alpha = 0.2f))
                                                .padding(horizontal = 6.dp, vertical = 2.dp)
                                        ) {
                                            Text(
                                                text = badgeLabel,
                                                color = badgeColor,
                                                fontSize = 10.sp,
                                                fontWeight = FontWeight.Bold
                                            )
                                        }
                                    }
                                    Spacer(modifier = Modifier.height(6.dp))
                                    Row(
                                        modifier = Modifier.fillMaxWidth(),
                                        horizontalArrangement = Arrangement.spacedBy(8.dp)
                                    ) {
                                        Text(
                                            text = "Total: Rs. ${String.format(java.util.Locale.US, "%,.0f", txn.amount)}",
                                            color = TextSecondary,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "Paid: Rs. ${String.format(java.util.Locale.US, "%,.0f", paidAmt)}",
                                            color = ProfitGreen,
                                            fontSize = 11.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                        Text(
                                            text = "Bal: Rs. ${String.format(java.util.Locale.US, "%,.0f", outstanding)}",
                                            color = if (outstanding > 0) GoldLight else TextMuted,
                                            fontSize = 11.sp,
                                            fontWeight = FontWeight.Bold,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis,
                                            modifier = Modifier.weight(1f)
                                        )
                                    }
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        Divider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(12.dp))

                        // Double Entry Breakdown Header
                        Text(
                            text = "Automatic Double-Entry Journal Lines",
                            color = GoldLight,
                            fontSize = 13.sp,
                            fontWeight = FontWeight.SemiBold
                        )
                        Spacer(modifier = Modifier.height(6.dp))

                        if (matchingLines.isEmpty()) {
                            Text("Posted under General Ledger", color = TextMuted, fontSize = 12.sp)
                        } else {
                            matchingLines.forEach { line ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .padding(vertical = 4.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(
                                        modifier = Modifier
                                            .weight(1f)
                                            .padding(end = 8.dp)
                                    ) {
                                        Text(
                                            text = line.accountName,
                                            color = TextPrimary,
                                            fontSize = 12.sp,
                                            fontWeight = FontWeight.Medium,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                        Text(
                                            text = line.description,
                                            color = TextMuted,
                                            fontSize = 10.sp,
                                            maxLines = 1,
                                            overflow = TextOverflow.Ellipsis
                                        )
                                    }
                                    Row {
                                        if (line.debit > 0) {
                                            Text(
                                                text = "Dr Rs. " + String.format(java.util.Locale.US, "%,.0f", line.debit),
                                                color = ProfitGreen,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                        if (line.credit > 0) {
                                            if (line.debit > 0) Spacer(modifier = Modifier.width(8.dp))
                                            Text(
                                                text = "Cr Rs. " + String.format(java.util.Locale.US, "%,.0f", line.credit),
                                                color = SkyBlue,
                                                fontSize = 12.sp,
                                                fontWeight = FontWeight.Bold,
                                                maxLines = 1
                                            )
                                        }
                                    }
                                }
                            }
                        }

                        // Invoice Actions: View PDF & Record Payment
                        if (hasInvoice) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Button(
                                onClick = {
                                    selectedTransactionForDetail = null
                                    onViewInvoice?.invoke(txn)
                                },
                                modifier = Modifier.fillMaxWidth(),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                            ) {
                                Icon(Icons.Default.ReceiptLong, contentDescription = null, tint = OnGoldAccent)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("View, Share & Print PDF Invoice", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                            }

                            val paidAmt = txn.paidAmount ?: 0.0
                            val outstanding = (txn.amount - paidAmt).coerceAtLeast(0.0)
                            if (outstanding > 0.0 && !txn.isReversed && txn.purchaseStatus != "PENDING_RATE") {
                                Spacer(modifier = Modifier.height(8.dp))
                                Button(
                                    onClick = {
                                        selectedTransactionForDetail = null
                                        onRecordPayment?.invoke(txn)
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(10.dp),
                                    colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen)
                                ) {
                                    Icon(Icons.Default.Payments, contentDescription = null, tint = OnGoldAccent)
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text("Record Payment Against Balance", color = OnGoldAccent, fontWeight = FontWeight.Bold, fontSize = 13.sp)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))

                        val isDetailReversedOrReversal = txn.isReversed || !txn.reversalOfTxnId.isNullOrBlank() || txn.id.startsWith("REV-")
                        if (!isDetailReversedOrReversal) {
                            // Edit Action
                            OutlinedButton(
                                onClick = {
                                    val t = txn
                                    selectedTransactionForDetail = null
                                    transactionToEdit = t
                                },
                                modifier = Modifier.fillMaxWidth().testTag("btn_edit_txn_detail"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary)
                            ) {
                                Icon(Icons.Default.Edit, contentDescription = null, tint = GoldPrimary)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Edit / Modify Transaction")
                            }

                            Spacer(modifier = Modifier.height(10.dp))

                            // Reversal Action
                            OutlinedButton(
                                onClick = {
                                    transactionToReverse = txn
                                    selectedTransactionForDetail = null
                                },
                                modifier = Modifier.fillMaxWidth().testTag("btn_reverse_txn_detail"),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.outlinedButtonColors(contentColor = LossRed)
                            ) {
                                Icon(Icons.Default.Undo, contentDescription = null, tint = LossRed)
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Reverse / Cancel Transaction")
                            }
                        }
                    }
                }
            }
        }

        // Reversal Confirmation Dialog
        transactionToReverse?.let { txn ->
            AlertDialog(
                onDismissRequest = { transactionToReverse = null },
                title = { Text("Confirm Reversal", color = TextPrimary) },
                text = {
                    Column {
                        Text(
                            text = "Are you sure you want to reverse transaction ${txn.id} (${txn.description})? This will automatically reverse all linked accounting, ledger, and inventory effects safely.",
                            color = TextSecondary,
                            fontSize = 13.sp
                        )
                        Spacer(modifier = Modifier.height(10.dp))
                        OutlinedTextField(
                            value = reversalReason,
                            onValueChange = { reversalReason = it },
                            label = { Text("Reason for Reversal") },
                            placeholder = { Text("e.g. Incorrect weight or cancelled delivery") },
                            modifier = Modifier.fillMaxWidth().testTag("input_reversal_reason")
                        )
                    }
                },
                confirmButton = {
                    Button(
                        onClick = {
                            val reasonToUse = reversalReason.ifBlank { "User requested reversal" }
                            val targetId = txn.id
                            transactionToReverse = null
                            reversalReason = ""
                            onReverseTransaction(targetId, reasonToUse) { result ->
                                if (!result.success) {
                                    blockedReversalResult = result
                                }
                            }
                        },
                        colors = ButtonDefaults.buttonColors(containerColor = LossRed),
                        modifier = Modifier.testTag("btn_confirm_reversal")
                    ) {
                        Text("Confirm Reversal", color = Color.White)
                    }
                },
                dismissButton = {
                    TextButton(onClick = { transactionToReverse = null }) {
                        Text("Cancel", color = TextSecondary)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // Blocked Reversal Information Dialog (Explains downstream blockers clearly)
        blockedReversalResult?.let { result ->
            AlertDialog(
                onDismissRequest = { blockedReversalResult = null },
                title = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        Icon(Icons.Default.Close, contentDescription = null, tint = LossRed, modifier = Modifier.size(20.dp))
                        Spacer(modifier = Modifier.width(8.dp))
                        Text("Cannot Reverse Transaction", color = LossRed, fontWeight = FontWeight.Bold, fontSize = 16.sp)
                    }
                },
                text = {
                    Column {
                        Text(
                            text = result.message,
                            color = TextPrimary,
                            fontSize = 13.sp
                        )
                        if (result.blockingItems.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(10.dp))
                            Text(
                                text = "Action Required (Must be resolved or reversed first):",
                                color = GoldLight,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.SemiBold
                            )
                            Spacer(modifier = Modifier.height(6.dp))
                            result.blockingItems.forEach { item ->
                                Text(
                                    text = "• $item",
                                    color = TextSecondary,
                                    fontSize = 12.sp,
                                    modifier = Modifier.padding(vertical = 2.dp)
                                )
                            }
                        }
                    }
                },
                confirmButton = {
                    Button(
                        onClick = { blockedReversalResult = null },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary),
                        modifier = Modifier.testTag("btn_dismiss_reversal_block")
                    ) {
                        Text("Understood", color = OnGoldAccent, fontWeight = FontWeight.Bold)
                    }
                },
                containerColor = SurfaceDark
            )
        }

        // Edit Transaction Dialog
        transactionToEdit?.let { txn ->
            var editDate by remember(txn) { mutableStateOf(txn.dateString) }
            var editParty by remember(txn) { mutableStateOf(txn.partyName ?: "") }
            var editAmount by remember(txn) { mutableStateOf(txn.amount.toString()) }
            var editDescription by remember(txn) { mutableStateOf(txn.description) }

            val isPendingOrLinkedFreight =
                (txn.type == TransactionType.PURCHASE.name && txn.purchaseStatus == "PENDING_RATE") ||
                    (txn.type == TransactionType.FREIGHT.name && !txn.parentInvoiceId.isNullOrBlank())
            val isStructurallyLocked =
                txn.type == TransactionType.SALE.name ||
                    (txn.type == TransactionType.PURCHASE.name && txn.purchaseStatus != "PENDING_RATE") ||
                    txn.type == TransactionType.CUTTING_CHARGES.name ||
                    txn.type == TransactionType.STOCK_ADJUSTMENT.name ||
                    txn.id.startsWith("TXN-FIN-") ||
                    txn.id.startsWith("TXN-REV-")

            val cashAccounts = accounts.filter {
                it.isActive &&
                    it.category == AccountCategory.ASSET.name && (
                    it.subCategory == AccountSubCategory.CASH.name ||
                        it.subCategory == AccountSubCategory.BANK.name ||
                        it.partyType == "CASH_HOLDER"
                    )
            }
            var editCashAccId by remember(txn) { mutableStateOf(txn.cashAccountId ?: cashAccounts.firstOrNull()?.id ?: "acc_cash_muhammad") }

            Dialog(
                onDismissRequest = { transactionToEdit = null },
                properties = DialogProperties(usePlatformDefaultWidth = false)
            ) {
                Surface(
                    modifier = Modifier
                        .fillMaxWidth(0.94f)
                        .clip(RoundedCornerShape(18.dp)),
                    color = SurfaceDark
                ) {
                    Column(
                        modifier = Modifier
                            .padding(18.dp)
                            .verticalScroll(androidx.compose.foundation.rememberScrollState())
                    ) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(
                                text = "Edit Transaction (${txn.id})",
                                color = TextPrimary,
                                fontSize = 16.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f)
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                            IconButton(
                                onClick = { transactionToEdit = null },
                                modifier = Modifier.size(48.dp)
                            ) {
                                Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                            }
                        }

                        if (isStructurallyLocked) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Box(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clip(RoundedCornerShape(10.dp))
                                    .background(AmberPending.copy(alpha = 0.14f))
                                    .padding(10.dp)
                            ) {
                                Text(
                                    text = "Amount & Party are locked on stock/finalized entries to preserve inventory & ledger integrity. Use Reverse or Revise Rate for financial changes.",
                                    color = AmberPending,
                                    fontSize = 11.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))

                        OutlinedTextField(
                            value = editDate,
                            onValueChange = { editDate = it },
                            label = { Text("Date (YYYY-MM-DD)") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = editParty,
                            onValueChange = { if (!isStructurallyLocked) editParty = it },
                            enabled = !isStructurallyLocked,
                            label = { Text("Party / Customer / Supplier Name") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = editAmount,
                            onValueChange = { if (!isStructurallyLocked) editAmount = it },
                            enabled = !isStructurallyLocked,
                            label = { Text(if (isPendingOrLinkedFreight) "Freight Amount (Rs.)" else "Amount (Rs.)") },
                            singleLine = true,
                            keyboardOptions = androidx.compose.foundation.text.KeyboardOptions(keyboardType = androidx.compose.ui.text.input.KeyboardType.Number),
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(modifier = Modifier.height(10.dp))

                        // Cash Account Dropdown (Cash in Hand & Bank Accounts)
                        val cashDropdownItems = cashAccounts.map { acc ->
                            val isBank = acc.subCategory == AccountSubCategory.BANK.name || acc.id.contains("bank", ignoreCase = true)
                            com.example.ui.components.DropdownItem(
                                id = acc.id,
                                title = acc.name,
                                subtitle = "Code: ${acc.code} • ${if (isBank) "Bank Account" else "Cash in Hand"}",
                                badge = if (isBank) "Bank Account" else "Cash in Hand",
                                icon = Icons.Default.Payments
                            )
                        }

                        SmartSearchableDropdown(
                            label = if (txn.purchaseStatus == "PENDING_RATE" || txn.type == TransactionType.FREIGHT.name) "Paid From (Cash / Bank)" else "Cash / Bank Account",
                            selectedValue = editCashAccId,
                            items = cashDropdownItems,
                            onItemSelected = { item -> editCashAccId = item.id },
                            placeholder = "Select cash/bank account...",
                            leadIcon = Icons.Default.Payments,
                            allowQuickCreate = false,
                            modifier = Modifier.fillMaxWidth()
                        )

                        if (isPendingOrLinkedFreight) {
                            Spacer(modifier = Modifier.height(6.dp))
                            Text(
                                text = "Freight is paid immediately & updates the existing Freight Expense record without duplicates.",
                                color = GoldLight,
                                fontSize = 11.sp
                            )
                        }

                        Spacer(modifier = Modifier.height(10.dp))

                        OutlinedTextField(
                            value = editDescription,
                            onValueChange = { editDescription = it },
                            label = { Text("Description / Remarks") },
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(12.dp)
                        )

                        Spacer(modifier = Modifier.height(16.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.spacedBy(10.dp)
                        ) {
                            OutlinedButton(
                                onClick = { transactionToEdit = null },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(10.dp)
                            ) {
                                Text("Cancel", color = TextSecondary, maxLines = 1)
                            }

                            Button(
                                onClick = {
                                    val newAmt = if (isStructurallyLocked) txn.amount else (editAmount.toDoubleOrNull() ?: txn.amount).coerceAtLeast(0.0)
                                    val newParty = if (isStructurallyLocked) txn.partyName else editParty.trim().ifBlank { null }
                                    val updated = if (isPendingOrLinkedFreight) {
                                        txn.copy(
                                            dateString = editDate.trim(),
                                            partyName = newParty,
                                            cashAccountId = editCashAccId,
                                            amount = newAmt,
                                            freightAmount = newAmt,
                                            paidAmount = newAmt,
                                            paymentMethod = "Cash",
                                            paymentStatus = if (newAmt > 0.0) "PAID" else "UNPAID",
                                            description = editDescription.trim().ifBlank { txn.description }
                                        )
                                    } else {
                                        txn.copy(
                                            dateString = editDate.trim(),
                                            partyName = newParty,
                                            cashAccountId = editCashAccId,
                                            amount = newAmt,
                                            description = editDescription.trim().ifBlank { txn.description }
                                        )
                                    }
                                    onModifyTransaction(updated)
                                    transactionToEdit = null
                                },
                                modifier = Modifier
                                    .weight(1f)
                                    .height(48.dp),
                                shape = RoundedCornerShape(10.dp),
                                colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                            ) {
                                Text("Save Changes", color = OnGoldAccent, fontWeight = FontWeight.Bold, maxLines = 1)
                            }
                        }
                    }
                }
            }
        }

        // Reversed Transaction Warning Dialog
        if (showReversedWarning) {
            AlertDialog(
                onDismissRequest = { showReversedWarning = false },
                title = { Text("Cannot Modify", color = LossRed) },
                text = { Text("This transaction has already been reversed and cannot be modified directly.", color = TextSecondary) },
                confirmButton = {
                    Button(
                        onClick = { showReversedWarning = false },
                        colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                    ) {
                        Text("OK", color = OnGoldAccent)
                    }
                },
                containerColor = SurfaceDark
            )
        }
    }
}

@Composable
fun TransactionCardItem(
    txn: TransactionEntity,
    cashAccountLabel: String = "Cash / Bank",
    onClick: () -> Unit,
    onReverseClick: () -> Unit,
    onInvoiceClick: () -> Unit = {}
) {
    Card(
        modifier = Modifier
            .fillMaxWidth()
            .clickable { onClick() },
        shape = RoundedCornerShape(14.dp),
        colors = CardDefaults.cardColors(containerColor = SurfaceCard),
        border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
    ) {
        Column(modifier = Modifier.padding(14.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier.weight(1f),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    StatusBadge(status = txn.type)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text(
                        text = txn.dateString,
                        color = TextMuted,
                        fontSize = 11.sp,
                        maxLines = 1
                    )
                }

                Spacer(modifier = Modifier.width(8.dp))

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (txn.isReversed) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(LossRed.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = "REVERSED", color = LossRed, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (!txn.reversalOfTxnId.isNullOrBlank() || txn.id.startsWith("REV-")) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(LossRed.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = "REVERSAL ENTRY", color = LossRed, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (txn.purchaseStatus == "PENDING_RATE") {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(AmberPending.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = "RATE PENDING", color = AmberPending, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (txn.id.startsWith("TXN-EDIT-")) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SkyBlue.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = "WT/FRT EDITED", color = SkyBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (txn.purchaseStatus == "REVISED" || txn.id.startsWith("TXN-REV-")) {
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(SkyBlue.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = "RATE REVISED", color = SkyBlue, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else if (txn.type == "SALE" || txn.type == "PURCHASE" || txn.invoiceNumber != null) {
                        val paidAmt = txn.paidAmount ?: 0.0
                        val outstanding = (txn.amount - paidAmt).coerceAtLeast(0.0)
                        val statusColor = when {
                            outstanding <= 0.01 -> ProfitGreen
                            paidAmt > 0.0 -> GoldLight
                            else -> AmberPending
                        }
                        val statusLabel = when {
                            outstanding <= 0.01 -> "PAID"
                            paidAmt > 0.0 -> "PARTIAL"
                            else -> "UNPAID"
                        }
                        Box(
                            modifier = Modifier
                                .clip(RoundedCornerShape(6.dp))
                                .background(statusColor.copy(alpha = 0.15f))
                                .padding(horizontal = 6.dp, vertical = 2.dp)
                        ) {
                            Text(text = statusLabel, color = statusColor, fontSize = 10.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                    } else {
                        Text(text = txn.id, color = TextMuted, fontSize = 11.sp, maxLines = 1)
                    }
                }
            }

            Spacer(modifier = Modifier.height(8.dp))

            Text(
                text = txn.description,
                color = TextPrimary,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis
            )

            if (!txn.partyName.isNullOrBlank()) {
                Spacer(modifier = Modifier.height(2.dp))
                Text(
                    text = "Party: ${txn.partyName}",
                    color = TextSecondary,
                    fontSize = 12.sp,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis
                )
            }

            if (txn.weightTons != null || txn.freightAmount != null) {
                val wtPart = txn.weightTons?.let { "Wt: ${String.format(java.util.Locale.US, "%.2f", it)}t" }
                val frtPart = txn.freightAmount?.let { "Freight: Rs. ${String.format(java.util.Locale.US, "%,.0f", it)}" }
                val summary = listOfNotNull(wtPart, frtPart).joinToString("  •  ")
                if (summary.isNotBlank()) {
                    Spacer(modifier = Modifier.height(2.dp))
                    Text(
                        text = summary,
                        color = SkyBlue,
                        fontSize = 11.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis
                    )
                }
            }

            Spacer(modifier = Modifier.height(10.dp))

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically
            ) {
                Row(
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(6.dp))
                            .background(SurfaceElevated)
                            .padding(horizontal = 6.dp, vertical = 3.dp)
                    ) {
                        Text(
                            text = cashAccountLabel,
                            color = GoldLight,
                            fontSize = 10.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    if (!txn.stoneColor.isNullOrBlank()) {
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = txn.stoneColor,
                            color = TextMuted,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }

                Row(verticalAlignment = Alignment.CenterVertically) {
                    if (txn.type == "SALE" || txn.type == "PURCHASE" || txn.invoiceNumber != null) {
                        OutlinedButton(
                            onClick = onInvoiceClick,
                            shape = RoundedCornerShape(8.dp),
                            contentPadding = PaddingValues(horizontal = 10.dp, vertical = 4.dp),
                            colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary),
                            modifier = Modifier.heightIn(min = 32.dp)
                        ) {
                            Icon(Icons.Default.ReceiptLong, contentDescription = "PDF Invoice", modifier = Modifier.size(13.dp))
                            Spacer(modifier = Modifier.width(4.dp))
                            Text("PDF", fontSize = 11.sp, fontWeight = FontWeight.Bold, maxLines = 1)
                        }
                        Spacer(modifier = Modifier.width(8.dp))
                    }

                    CurrencyText(
                        amount = txn.amount,
                        color = if (txn.type == "SALE" || txn.type == "CUSTOMER_PAYMENT") ProfitGreen else GoldPrimary,
                        fontSize = 16,
                        fontWeight = FontWeight.Bold
                    )
                }
            }
        }
    }
}
