package com.example.ui.invoice

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DateRange
import androidx.compose.material.icons.filled.Payments
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.Divider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.ui.components.CurrencyText
import com.example.ui.components.DropdownItem
import com.example.ui.components.SmartSearchableDropdown
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.ObsidianBackground
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

@Composable
fun RecordPaymentDialog(
    invoice: TransactionEntity,
    cumulativePaid: Double,
    allAccounts: List<AccountEntity>,
    onDismiss: () -> Unit,
    onSavePayment: (paymentAmount: Double, dateString: String, cashAccountId: String, notes: String) -> Unit
) {
    val remainingBalance = (invoice.amount - cumulativePaid).coerceAtLeast(0.0)
    var paymentAmountText by remember {
        mutableStateOf(if (remainingBalance > 0) String.format(Locale.US, "%.0f", remainingBalance) else "")
    }

    val currentDate = remember { SimpleDateFormat("yyyy-MM-dd", Locale.US).format(Date()) }
    var paymentDate by remember { mutableStateOf(currentDate) }

    val cashAccounts = allAccounts.filter {
        it.isActive &&
            it.category == AccountCategory.ASSET.name && (
            it.subCategory == AccountSubCategory.CASH.name ||
                it.subCategory == AccountSubCategory.BANK.name ||
                it.partyType == "CASH_HOLDER"
            )
    }

    var selectedCashAccountId by remember {
        mutableStateOf(cashAccounts.firstOrNull()?.id ?: "acc_cash_muhammad")
    }
    var notes by remember {
        mutableStateOf("Payment against Invoice ${invoice.invoiceNumber ?: invoice.id}")
    }

    val isSale = invoice.type == TransactionType.SALE.name
    val isPurchase = invoice.type == TransactionType.PURCHASE.name
    val partyLabel = if (isSale) "Customer" else "Supplier"

    val enteredAmount = paymentAmountText.toDoubleOrNull() ?: 0.0
    val newRemaining = (remainingBalance - enteredAmount).coerceAtLeast(0.0)

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.94f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark),
            color = SurfaceDark
        ) {
            Column(modifier = Modifier.padding(18.dp).verticalScroll(rememberScrollState())) {
                // Header
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (isSale) "Receive Customer Payment" else "Make Supplier Payment",
                            color = TextPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold
                        )
                        Text(
                            text = "Linked to Invoice: ${invoice.invoiceNumber ?: invoice.id}",
                            color = GoldPrimary,
                            fontSize = 11.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    IconButton(onClick = onDismiss, modifier = Modifier.size(36.dp)) {
                        Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary)
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Invoice Overview Card
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(BorderSubtle))
                ) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "$partyLabel:", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.padding(end = 8.dp))
                            Text(
                                text = invoice.partyName ?: "Walk-in Party",
                                color = TextPrimary,
                                fontSize = 12.sp,
                                fontWeight = FontWeight.Bold,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis
                            )
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Total Invoice Amount:", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = invoice.amount, color = TextPrimary, fontSize = 13, fontWeight = FontWeight.SemiBold)
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Previously Paid:", color = TextSecondary, fontSize = 12.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = cumulativePaid, color = ProfitGreen, fontSize = 13, fontWeight = FontWeight.SemiBold)
                        }

                        Spacer(modifier = Modifier.height(6.dp))
                        Divider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(6.dp))

                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(text = "Current Outstanding:", color = TextSecondary, fontSize = 12.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(
                                amount = remainingBalance,
                                color = if (remainingBalance > 0) AmberPending else ProfitGreen,
                                fontSize = 15,
                                fontWeight = FontWeight.Bold
                            )
                        }
                    }
                }

                Spacer(modifier = Modifier.height(14.dp))

                // Payment Amount Field
                OutlinedTextField(
                    value = paymentAmountText,
                    onValueChange = { paymentAmountText = it },
                    label = { Text("Payment Amount to Settle (Rs.)") },
                    keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                if (enteredAmount > remainingBalance) {
                    Spacer(modifier = Modifier.height(4.dp))
                    Text(
                        text = "Note: Payment exceeds current outstanding balance (creates credit balance on ledger).",
                        color = AmberPending,
                        fontSize = 11.sp
                    )
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Cash Account Selector
                val cashDropdownItems = cashAccounts.map { acc ->
                    DropdownItem(
                        id = acc.id,
                        title = acc.name,
                        subtitle = "Code: ${acc.code} • ${acc.subCategory}",
                        badge = if (acc.id.contains("muhammad")) "Muhammad" else if (acc.id.contains("salman")) "Salman Sb" else "Bank",
                        icon = Icons.Default.Payments
                    )
                }

                SmartSearchableDropdown(
                    label = if (isSale) "Deposit into Cash / Bank Account" else "Pay from Cash / Bank Account",
                    selectedValue = selectedCashAccountId,
                    items = cashDropdownItems,
                    onItemSelected = { item -> selectedCashAccountId = item.id },
                    placeholder = "Select cash/bank account...",
                    leadIcon = Icons.Default.Payments,
                    allowQuickCreate = false,
                    modifier = Modifier.fillMaxWidth()
                )

                Spacer(modifier = Modifier.height(12.dp))

                // Date field
                OutlinedTextField(
                    value = paymentDate,
                    onValueChange = { paymentDate = it },
                    label = { Text("Payment Date (YYYY-MM-DD)") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp),
                    leadingIcon = { Icon(Icons.Default.DateRange, contentDescription = null, tint = GoldPrimary) }
                )

                Spacer(modifier = Modifier.height(10.dp))

                // Notes / Cheque reference
                OutlinedTextField(
                    value = notes,
                    onValueChange = { notes = it },
                    label = { Text("Payment Reference / Cheque #") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                    colors = OutlinedTextFieldDefaults.colors(
                        focusedBorderColor = GoldPrimary,
                        unfocusedBorderColor = BorderSubtle,
                        focusedTextColor = TextPrimary,
                        unfocusedTextColor = TextPrimary
                    ),
                    shape = RoundedCornerShape(12.dp)
                )

                Spacer(modifier = Modifier.height(18.dp))

                // Action Button
                Button(
                    onClick = {
                        if (enteredAmount <= 0.0) return@Button
                        onSavePayment(enteredAmount, paymentDate, selectedCashAccountId, notes.trim())
                    },
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(48.dp)
                        .testTag("save_invoice_payment_button"),
                    shape = RoundedCornerShape(12.dp),
                    colors = ButtonDefaults.buttonColors(containerColor = GoldPrimary)
                ) {
                    Text(
                        text = "Confirm & Post Payment (Rs. " + String.format(Locale.US, "%,.0f", enteredAmount) + ")",
                        color = OnGoldAccent,
                        fontWeight = FontWeight.Bold,
                        fontSize = 14.sp
                    )
                }
            }
        }
    }
}
