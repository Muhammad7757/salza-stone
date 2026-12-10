package com.example.ui.invoice

import android.content.Context
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Download
import androidx.compose.material.icons.filled.Payment
import androidx.compose.material.icons.filled.Print
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.OutlinedButton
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
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.compose.ui.window.Dialog
import androidx.compose.ui.window.DialogProperties
import com.example.data.model.AccountEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.ui.components.CurrencyText
import com.example.ui.theme.AmberPending
import com.example.ui.theme.BorderSubtle
import com.example.ui.theme.GoldDark
import com.example.ui.theme.GoldLight
import com.example.ui.theme.GoldPrimary
import com.example.ui.theme.LossRed
import com.example.ui.theme.OnGoldAccent
import com.example.ui.theme.ProfitGreen
import com.example.ui.theme.SkyBlue
import com.example.ui.theme.SurfaceCard
import com.example.ui.theme.SurfaceDark
import com.example.ui.theme.SurfaceElevated
import com.example.ui.theme.TextMuted
import com.example.ui.theme.TextPrimary
import com.example.ui.theme.TextSecondary
import java.util.Locale

@Composable
fun InvoicePreviewDialog(
    transaction: TransactionEntity,
    followUpPayments: List<TransactionEntity> = emptyList(),
    allAccounts: List<AccountEntity> = emptyList(),
    onDismiss: () -> Unit,
    onRecordPayment: ((invoice: TransactionEntity) -> Unit)? = null
) {
    val context = LocalContext.current
    val scrollState = rememberScrollState()

    val isSale = transaction.type == TransactionType.SALE.name
    val isPurchase = transaction.type == TransactionType.PURCHASE.name

    val settlements = followUpPayments.filter {
        it.type == TransactionType.CUSTOMER_PAYMENT.name || it.type == TransactionType.SUPPLIER_PAYMENT.name
    }
    val totalFollowUpPaid = settlements.sumOf { it.amount }
    val cumulativePaid = (transaction.paidAmount ?: 0.0).coerceAtLeast(totalFollowUpPaid)
    val initialPaid = (cumulativePaid - totalFollowUpPaid).coerceAtLeast(0.0)
    val outstanding = (transaction.amount - cumulativePaid).coerceAtLeast(0.0)

    val paymentStatus = when {
        transaction.isReversed -> "REVERSED"
        isPurchase && transaction.purchaseStatus == "PENDING_RATE" -> "RATE PENDING"
        outstanding <= 0.01 -> "FULLY PAID"
        cumulativePaid <= 0.01 -> "UNPAID / CREDIT"
        else -> "PARTIALLY PAID"
    }

    val resolvedCashAccountName = transaction.cashAccountId?.let { id ->
        allAccounts.find { it.id == id }?.name
    } ?: when {
        transaction.cashAccountId?.contains("salman") == true -> "Salman Sb Acc"
        transaction.cashAccountId?.contains("muhammad") == true -> "Muhammad Acc"
        !transaction.cashAccountId.isNullOrBlank() -> transaction.cashAccountId.removePrefix("acc_bank_").removePrefix("acc_cash_").replace("_", " ")
        else -> "Credit / Unassigned"
    }

    Dialog(
        onDismissRequest = onDismiss,
        properties = DialogProperties(usePlatformDefaultWidth = false)
    ) {
        Surface(
            modifier = Modifier
                .fillMaxWidth(0.96f)
                .clip(RoundedCornerShape(20.dp))
                .background(SurfaceDark)
                .testTag("invoice_preview_dialog"),
            color = SurfaceDark
        ) {
            Column(
                modifier = Modifier
                    .padding(16.dp)
                    .verticalScroll(scrollState)
            ) {
                // Top Control Bar
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                        Text(
                            text = if (isSale) "Official Sales Invoice" else "Official Purchase Invoice",
                            color = GoldPrimary,
                            fontSize = 18.sp,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                        Text(
                            text = "Invoice #${transaction.invoiceNumber ?: transaction.id}",
                            color = TextSecondary,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }

                    Row(verticalAlignment = Alignment.CenterVertically) {
                        IconButton(
                            onClick = { InvoicePdfGenerator.shareInvoice(context, transaction, settlements, allAccounts) },
                            modifier = Modifier.size(48.dp).testTag("share_invoice_pdf_button")
                        ) {
                            Icon(Icons.Default.Share, contentDescription = "Share PDF", tint = GoldLight, modifier = Modifier.size(20.dp))
                        }

                        IconButton(
                            onClick = { InvoicePdfGenerator.printInvoice(context, transaction, settlements, allAccounts) },
                            modifier = Modifier.size(48.dp).testTag("print_invoice_button")
                        ) {
                            Icon(Icons.Default.Print, contentDescription = "Print Invoice", tint = SkyBlue, modifier = Modifier.size(20.dp))
                        }

                        IconButton(
                            onClick = onDismiss,
                            modifier = Modifier.size(48.dp)
                        ) {
                            Icon(Icons.Default.Close, contentDescription = "Close", tint = TextSecondary, modifier = Modifier.size(20.dp))
                        }
                    }
                }

                Spacer(modifier = Modifier.height(12.dp))

                // Printable Invoice Paper Sheet
                Card(
                    modifier = Modifier.fillMaxWidth(),
                    shape = RoundedCornerShape(14.dp),
                    colors = CardDefaults.cardColors(containerColor = SurfaceCard),
                    border = CardDefaults.outlinedCardBorder().copy(brush = androidx.compose.ui.graphics.SolidColor(GoldPrimary.copy(alpha = 0.5f)))
                ) {
                    Column(modifier = Modifier.padding(16.dp)) {
                        // Company Header
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween,
                            verticalAlignment = Alignment.Top
                        ) {
                            Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                Text(
                                    text = "SALZA STONE",
                                    color = GoldPrimary,
                                    fontSize = 20.sp,
                                    fontWeight = FontWeight.ExtraBold,
                                    letterSpacing = 1.sp
                                )
                                Text(
                                    text = "Premium Quarry Marble & Granite Processing",
                                    color = TextSecondary,
                                    fontSize = 10.sp
                                )
                                Text(
                                    text = "Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786",
                                    color = TextMuted,
                                    fontSize = 8.5.sp
                                )
                                Text(
                                    text = "Email: muhammadzafarb55@gmail.com | NTN/STRN:",
                                    color = TextMuted,
                                    fontSize = 9.sp
                                )
                            }

                            // Payment Status Badge
                            val badgeColor = when (paymentStatus) {
                                "FULLY PAID" -> ProfitGreen
                                "REVERSED", "UNPAID / CREDIT" -> LossRed
                                else -> AmberPending
                            }

                            Box(
                                modifier = Modifier
                                    .clip(RoundedCornerShape(8.dp))
                                    .background(badgeColor.copy(alpha = 0.16f))
                                    .border(1.dp, badgeColor, RoundedCornerShape(8.dp))
                                    .padding(horizontal = 10.dp, vertical = 6.dp)
                            ) {
                                Text(
                                    text = paymentStatus,
                                    color = badgeColor,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(12.dp))

                        // Invoice & Party Meta
                        Row(
                            modifier = Modifier.fillMaxWidth(),
                            horizontalArrangement = Arrangement.SpaceBetween
                        ) {
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = if (isSale) "BILLED TO (CUSTOMER):" else "SUPPLIER / VENDOR:",
                                    color = GoldLight,
                                    fontSize = 11.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = transaction.partyName ?: "Cash Walk-in Party",
                                    color = TextPrimary,
                                    fontSize = 14.sp,
                                    fontWeight = FontWeight.Bold
                                )
                                Text(
                                    text = "Ledger: ${if (isSale) "Customer Receivable" else "Supplier Payable"}",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                            }

                            Column(horizontalAlignment = Alignment.End) {
                                Text(
                                    text = "DATE: ${transaction.dateString}",
                                    color = TextPrimary,
                                    fontSize = 12.sp,
                                    fontWeight = FontWeight.SemiBold
                                )
                                Text(
                                    text = "Account: $resolvedCashAccountName",
                                    color = TextMuted,
                                    fontSize = 10.sp
                                )
                            }
                        }

                        Spacer(modifier = Modifier.height(14.dp))
                        HorizontalDivider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(12.dp))

                        // Item Table Header
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(6.dp))
                                .background(SurfaceDark)
                                .padding(horizontal = 8.dp, vertical = 8.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text("Description & Variety", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(2f))
                            Text("Qty", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.Center, modifier = Modifier.weight(0.9f))
                            Text("Rate", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1.1f))
                            Text("Amount", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold, textAlign = TextAlign.End, modifier = Modifier.weight(1.2f))
                        }

                        Spacer(modifier = Modifier.height(6.dp))

                        // Item Row 1
                        val itemDesc = if (transaction.saleCategory == "RAW_BLOCK_SALE" || (!transaction.blockNumber.isNullOrBlank() && transaction.slabId.isNullOrBlank() && isSale)) {
                            "Raw Quarry Block (${transaction.stoneColor ?: "Stone"})\nBlock #${transaction.blockNumber ?: ""}"
                        } else if (isPurchase) {
                            "Quarry Raw Block Purchase (${transaction.stoneColor ?: "Stone"})\nBlock #${transaction.blockNumber ?: ""}"
                        } else {
                            "Finished Slabs (${transaction.stoneColor ?: "Stone"})\nLot Ref: ${transaction.slabId ?: transaction.blockNumber ?: "-"}"
                        }

                        val qtyString = if (transaction.squareFeet != null && transaction.squareFeet > 0) {
                            "${String.format(Locale.US, "%.1f", transaction.squareFeet)} Sqft"
                        } else if (transaction.weightTons != null && transaction.weightTons > 0) {
                            "${String.format(Locale.US, "%.2f", transaction.weightTons)} Tons"
                        } else "1 Lot"

                        val rateString = if (transaction.ratePerSqft != null && transaction.ratePerSqft > 0) {
                            "Rs. ${String.format(Locale.US, "%,.0f", transaction.ratePerSqft)}/sqft"
                        } else if (transaction.ratePerTon != null && transaction.ratePerTon > 0) {
                            "Rs. ${String.format(Locale.US, "%,.0f", transaction.ratePerTon)}/ton"
                        } else "-"

                        val lineTotal = if (transaction.freightAmount != null && transaction.freightAmount > 0 && isPurchase) transaction.amount - transaction.freightAmount else transaction.amount

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(horizontal = 8.dp, vertical = 6.dp),
                            horizontalArrangement = Arrangement.spacedBy(4.dp),
                            verticalAlignment = Alignment.CenterVertically
                        ) {
                            Text(itemDesc, color = TextPrimary, fontSize = 12.sp, modifier = Modifier.weight(2f))
                            Text(qtyString, color = TextSecondary, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.9f))
                            Text(rateString, color = TextSecondary, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1.1f))
                            Box(modifier = Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
                                CurrencyText(amount = lineTotal, color = TextPrimary, fontSize = 12, fontWeight = FontWeight.Bold)
                            }
                        }

                        // Item Row 2: Freight
                        if (transaction.freightAmount != null && transaction.freightAmount > 0) {
                            Row(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .padding(horizontal = 8.dp, vertical = 4.dp),
                                horizontalArrangement = Arrangement.spacedBy(4.dp),
                                verticalAlignment = Alignment.CenterVertically
                            ) {
                                Text("Quarry Freight Charges\nVehicle: ${transaction.vehicleNumber ?: "-"}", color = TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(2f))
                                Text("1 Trip", color = TextMuted, fontSize = 11.sp, textAlign = TextAlign.Center, modifier = Modifier.weight(0.9f))
                                Text("-", color = TextMuted, fontSize = 11.sp, textAlign = TextAlign.End, modifier = Modifier.weight(1.1f))
                                Box(modifier = Modifier.weight(1.2f), contentAlignment = Alignment.CenterEnd) {
                                    CurrencyText(amount = transaction.freightAmount, color = TextSecondary, fontSize = 12)
                                }
                            }
                        }

                        Spacer(modifier = Modifier.height(12.dp))
                        HorizontalDivider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(10.dp))

                        // Totals & Outstanding Calculation
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Total Invoice Amount:", color = TextPrimary, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = transaction.amount, color = GoldPrimary, fontSize = 15, fontWeight = FontWeight.Bold)
                        }

                        Spacer(modifier = Modifier.height(4.dp))
                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("Initial Amount Paid:", color = TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(amount = initialPaid, color = ProfitGreen, fontSize = 12)
                        }

                        if (totalFollowUpPaid > 0) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                                Text("Subsequent Installments (${settlements.size} payments):", color = TextSecondary, fontSize = 11.sp, modifier = Modifier.weight(1f).padding(end = 8.dp))
                                CurrencyText(amount = totalFollowUpPaid, color = ProfitGreen, fontSize = 12)
                            }
                        }

                        Spacer(modifier = Modifier.height(8.dp))
                        HorizontalDivider(color = BorderSubtle)
                        Spacer(modifier = Modifier.height(8.dp))

                        Row(modifier = Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween, verticalAlignment = Alignment.CenterVertically) {
                            Text("NET OUTSTANDING BALANCE:", color = if (outstanding > 0) AmberPending else ProfitGreen, fontSize = 13.sp, fontWeight = FontWeight.Bold, modifier = Modifier.weight(1f).padding(end = 8.dp))
                            CurrencyText(
                                amount = outstanding,
                                color = if (outstanding > 0) AmberPending else ProfitGreen,
                                fontSize = 16,
                                fontWeight = FontWeight.Bold
                            )
                        }

                        // Follow-up payments breakdown
                        if (settlements.isNotEmpty()) {
                            Spacer(modifier = Modifier.height(14.dp))
                            Text("Payment Installments Log:", color = GoldLight, fontSize = 11.sp, fontWeight = FontWeight.Bold)
                            Spacer(modifier = Modifier.height(6.dp))

                            settlements.forEachIndexed { i, p ->
                                Row(
                                    modifier = Modifier
                                        .fillMaxWidth()
                                        .clip(RoundedCornerShape(6.dp))
                                        .background(SurfaceElevated)
                                        .padding(horizontal = 8.dp, vertical = 6.dp),
                                    horizontalArrangement = Arrangement.SpaceBetween,
                                    verticalAlignment = Alignment.CenterVertically
                                ) {
                                    Column(modifier = Modifier.weight(1f).padding(end = 8.dp)) {
                                        Text("${i + 1}. Date: ${p.dateString}", color = TextPrimary, fontSize = 11.sp, fontWeight = FontWeight.Medium)
                                        Text(p.notes ?: "Payment received", color = TextMuted, fontSize = 9.sp)
                                    }
                                    CurrencyText(amount = p.amount, color = ProfitGreen, fontSize = 12, fontWeight = FontWeight.Bold)
                                }
                                Spacer(modifier = Modifier.height(4.dp))
                            }
                        }
                    }
                }

                Spacer(modifier = Modifier.height(16.dp))

                // Bottom Action Buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    OutlinedButton(
                        onClick = { InvoicePdfGenerator.shareInvoice(context, transaction, settlements, allAccounts) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("download_invoice_button"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = GoldPrimary)
                    ) {
                        Icon(Icons.Default.Download, contentDescription = null, tint = GoldPrimary, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Download PDF", fontSize = 12.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
                    }

                    OutlinedButton(
                        onClick = { InvoicePdfGenerator.printInvoice(context, transaction, settlements, allAccounts) },
                        modifier = Modifier
                            .weight(1f)
                            .height(48.dp)
                            .testTag("print_invoice_action"),
                        contentPadding = PaddingValues(horizontal = 10.dp, vertical = 0.dp),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.outlinedButtonColors(contentColor = SkyBlue)
                    ) {
                        Icon(Icons.Default.Print, contentDescription = null, tint = SkyBlue, modifier = Modifier.size(16.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text("Print", fontSize = 12.sp, maxLines = 1)
                    }
                }

                if (outstanding > 0.01 && !transaction.isReversed && transaction.purchaseStatus != "PENDING_RATE" && onRecordPayment != null) {
                    Spacer(modifier = Modifier.height(8.dp))
                    Button(
                        onClick = { onRecordPayment(transaction) },
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(48.dp)
                            .testTag("record_payment_for_invoice_button"),
                        shape = RoundedCornerShape(10.dp),
                        colors = ButtonDefaults.buttonColors(containerColor = ProfitGreen)
                    ) {
                        Icon(Icons.Default.Payment, contentDescription = null, tint = OnGoldAccent, modifier = Modifier.size(18.dp))
                        Spacer(modifier = Modifier.width(6.dp))
                        Text(
                            text = "Record Payment (Outstanding: Rs. " + String.format(Locale.US, "%,.0f", outstanding) + ")",
                            color = OnGoldAccent,
                            fontWeight = FontWeight.Bold,
                            fontSize = 12.sp,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis
                        )
                    }
                }
            }
        }
    }
}
