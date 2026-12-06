package com.example.ui.invoice

import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintManager
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.model.AccountEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

object InvoicePdfGenerator {

    private const val PAGE_WIDTH = 595 // A4 standard width in points (72 dpi)
    private const val PAGE_HEIGHT = 842 // A4 standard height in points

    private fun resolveAccountName(cashAccountId: String?, allAccounts: List<AccountEntity>): String {
        if (cashAccountId.isNullOrBlank()) return "Credit / Unassigned"
        allAccounts.find { it.id == cashAccountId }?.let { return it.name }
        return when {
            cashAccountId.contains("salman", ignoreCase = true) -> "Salman Sb Account"
            cashAccountId.contains("muhammad", ignoreCase = true) -> "Muhammad Account"
            else -> cashAccountId.removePrefix("acc_bank_").removePrefix("acc_cash_").replace("_", " ")
        }
    }

    fun generateInvoicePdf(
        context: Context,
        transaction: TransactionEntity,
        followUpPayments: List<TransactionEntity> = emptyList(),
        allAccounts: List<AccountEntity> = emptyList()
    ): File {
        val invoicesDir = File(context.cacheDir, "invoices").apply { mkdirs() }
        val invoiceFile = File(invoicesDir, "SalZa_Invoice_${transaction.id}.pdf")

        val pdfDocument = PdfDocument()
        val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, 1).create()
        val page = pdfDocument.startPage(pageInfo)
        val canvas = page.canvas

        drawInvoiceCanvas(canvas, transaction, followUpPayments, allAccounts)

        pdfDocument.finishPage(page)

        FileOutputStream(invoiceFile).use { out ->
            pdfDocument.writeTo(out)
        }
        pdfDocument.close()

        return invoiceFile
    }

    private fun drawInvoiceCanvas(
        canvas: Canvas,
        txn: TransactionEntity,
        payments: List<TransactionEntity>,
        allAccounts: List<AccountEntity>
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Background
        paint.color = Color.rgb(250, 250, 252)
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), paint)

        // Top Gold & Obsidian Header Banner
        paint.color = Color.rgb(18, 22, 28) // Obsidian
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 110f, paint)

        paint.color = Color.rgb(212, 175, 55) // Gold
        canvas.drawRect(0f, 106f, PAGE_WIDTH.toFloat(), 110f, paint)

        // Company Logo & Title
        paint.color = Color.rgb(212, 175, 55)
        paint.textSize = 24f
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        canvas.drawText("SALZA STONE", 36f, 42f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("PREMIUM MARBLE & GRANITE • QUARRY MINING & GANG SAW MILLS", 36f, 60f, paint)

        paint.color = Color.rgb(200, 200, 205)
        paint.textSize = 8.5f
        canvas.drawText("Plot 12-B Industrial Estate • Quarry Highway Zone | Phone: +92 300 1234567", 36f, 76f, paint)
        canvas.drawText("Email: salzastone.sales@gmail.com | NTN/STRN: 8941203-7", 36f, 90f, paint)

        // Right side Banner Title
        val isSale = txn.type == TransactionType.SALE.name
        val isPurchase = txn.type == TransactionType.PURCHASE.name
        val bannerTitle = if (isSale) "TAX INVOICE / SALE BILL" else if (isPurchase) "PURCHASE VOUCHER" else "COMMERCIAL VOUCHER"

        paint.color = Color.rgb(212, 175, 55)
        paint.textSize = 14f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val titleWidth = paint.measureText(bannerTitle)
        canvas.drawText(bannerTitle, PAGE_WIDTH - 36f - titleWidth, 44f, paint)

        val invNumber = txn.invoiceNumber ?: txn.id
        paint.color = Color.WHITE
        paint.textSize = 10f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val invText = "Invoice No: $invNumber"
        canvas.drawText(invText, PAGE_WIDTH - 36f - paint.measureText(invText), 64f, paint)

        val dateText = "Date: ${txn.dateString}"
        canvas.drawText(dateText, PAGE_WIDTH - 36f - paint.measureText(dateText), 80f, paint)

        // Meta Cards Section
        var y = 126f

        // Customer / Supplier Box
        paint.color = Color.WHITE
        val cardRect = RectF(36f, y, 320f, y + 74f)
        canvas.drawRoundRect(cardRect, 6f, 6f, paint)

        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 1f
        paint.color = Color.rgb(220, 222, 228)
        canvas.drawRoundRect(cardRect, 6f, 6f, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.rgb(120, 125, 135)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText(if (isSale) "BILLED TO (CUSTOMER)" else "SUPPLIER / VENDOR", 46f, y + 16f, paint)

        paint.color = Color.rgb(20, 24, 32)
        paint.textSize = 12f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText(txn.partyName?.ifBlank { "Cash Walk-in Party" } ?: "Cash Walk-in Party", 46f, y + 34f, paint)

        paint.color = Color.rgb(90, 95, 105)
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("Terms: " + (if ((txn.paidAmount ?: 0.0) >= txn.amount - 0.01) "Cash / Fully Paid" else if ((txn.paidAmount ?: 0.0) <= 0.01) "Credit / 100% Unpaid" else "Partial Advance Payment"), 46f, y + 50f, paint)
        canvas.drawText("Payment Account: " + resolveAccountName(txn.cashAccountId, allAccounts), 46f, y + 64f, paint)

        // Status & Summary Box on Right
        val statusRect = RectF(334f, y, PAGE_WIDTH - 36f, y + 74f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(statusRect, 6f, 6f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(220, 222, 228)
        canvas.drawRoundRect(statusRect, 6f, 6f, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.rgb(120, 125, 135)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("PAYMENT STATUS", 346f, y + 16f, paint)

        // Payment status badge (paidAmount on txn already includes settlements)
        val settlements = payments.filter {
            it.type == TransactionType.CUSTOMER_PAYMENT.name || it.type == TransactionType.SUPPLIER_PAYMENT.name
        }
        val totalAdditionalPaid = settlements.sumOf { it.amount }
        val cumulativePaid = (txn.paidAmount ?: 0.0).coerceAtLeast(totalAdditionalPaid)
        val initialPaid = (cumulativePaid - totalAdditionalPaid).coerceAtLeast(0.0)
        val outstanding = (txn.amount - cumulativePaid).coerceAtLeast(0.0)

        val statusText = when {
            txn.isReversed -> "REVERSED"
            isPurchase && txn.purchaseStatus == "PENDING_RATE" -> "RATE PENDING"
            outstanding <= 0.01 -> "FULLY PAID"
            cumulativePaid <= 0.01 -> "UNPAID / CREDIT"
            else -> "PARTIALLY PAID"
        }

        val badgeBg = when (statusText) {
            "FULLY PAID" -> Color.rgb(220, 245, 230)
            "REVERSED", "UNPAID / CREDIT" -> Color.rgb(255, 232, 232)
            else -> Color.rgb(255, 243, 205)
        }
        val badgeFg = when (statusText) {
            "FULLY PAID" -> Color.rgb(25, 135, 84)
            "REVERSED", "UNPAID / CREDIT" -> Color.rgb(220, 53, 69)
            else -> Color.rgb(180, 110, 0)
        }

        paint.color = badgeBg
        val badgeRect = RectF(346f, y + 24f, 450f, y + 42f)
        canvas.drawRoundRect(badgeRect, 4f, 4f, paint)

        paint.color = badgeFg
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText(statusText, 356f, y + 36.5f, paint)

        paint.color = Color.rgb(90, 95, 105)
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("Balance Due: Rs. " + String.format(Locale.US, "%,.0f", outstanding), 346f, y + 56f, paint)
        canvas.drawText("Total Invoiced: Rs. " + String.format(Locale.US, "%,.0f", txn.amount), 346f, y + 68f, paint)

        // Itemized Table
        y += 92f

        // Table Header
        paint.color = Color.rgb(35, 40, 50)
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 24f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("SR#", 46f, y + 16f, paint)
        canvas.drawText("ITEM DESCRIPTION", 74f, y + 16f, paint)
        canvas.drawText("STONE VARIETY", 220f, y + 16f, paint)
        canvas.drawText("REF / BLOCK", 310f, y + 16f, paint)
        canvas.drawText("QTY / WEIGHT", 380f, y + 16f, paint)
        canvas.drawText("RATE (RS.)", 450f, y + 16f, paint)
        canvas.drawText("AMOUNT (RS.)", 505f, y + 16f, paint)

        y += 24f

        // Table Row 1: Primary Item
        paint.color = Color.WHITE
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 32f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(230, 232, 238)
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 32f, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.rgb(40, 45, 55)
        paint.textSize = 9f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("1", 46f, y + 19f, paint)

        val itemTitle = if (txn.saleCategory == "RAW_BLOCK_SALE" || (!txn.blockNumber.isNullOrBlank() && txn.slabId.isNullOrBlank() && isSale)) {
            "Raw Quarry Block (Direct Sale)"
        } else if (isPurchase) {
            "Raw Block Inward Purchase"
        } else {
            "Finished Slabs (Dressed & Polished)"
        }
        canvas.drawText(itemTitle, 74f, y + 19f, paint)

        canvas.drawText(txn.stoneColor ?: "Stone", 220f, y + 19f, paint)

        val refId = txn.slabId?.takeIf { it.isNotBlank() } ?: txn.blockNumber?.takeIf { it.isNotBlank() } ?: "-"
        canvas.drawText(refId, 310f, y + 19f, paint)

        val qtyText = if (txn.squareFeet != null && txn.squareFeet > 0) {
            String.format(Locale.US, "%.1f Sqft", txn.squareFeet)
        } else if (txn.weightTons != null && txn.weightTons > 0) {
            String.format(Locale.US, "%.2f Tons", txn.weightTons)
        } else "-"
        canvas.drawText(qtyText, 380f, y + 19f, paint)

        val rateVal = txn.ratePerSqft ?: txn.ratePerTon ?: (if ((txn.squareFeet ?: 0.0) > 0) txn.amount / txn.squareFeet!! else if ((txn.weightTons ?: 0.0) > 0) txn.amount / txn.weightTons!! else 0.0)
        canvas.drawText(if (rateVal > 0) String.format(Locale.US, "%,.0f", rateVal) else "-", 450f, y + 19f, paint)

        val lineTotal = if (txn.freightAmount != null && txn.freightAmount > 0 && isPurchase) txn.amount - txn.freightAmount else txn.amount
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText(String.format(Locale.US, "%,.0f", lineTotal), 505f, y + 19f, paint)

        y += 32f

        // Row 2: Freight if applicable
        if (txn.freightAmount != null && txn.freightAmount > 0) {
            paint.color = Color.rgb(248, 249, 252)
            canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 26f, paint)
            paint.style = Paint.Style.STROKE
            paint.color = Color.rgb(230, 232, 238)
            canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 26f, paint)
            paint.style = Paint.Style.FILL

            paint.color = Color.rgb(70, 75, 85)
            paint.textSize = 9f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            canvas.drawText("2", 46f, y + 17f, paint)
            canvas.drawText("Transportation & Quarry Freight Charges", 74f, y + 17f, paint)
            canvas.drawText("-", 220f, y + 17f, paint)
            canvas.drawText(txn.vehicleNumber?.ifBlank { "-" } ?: "-", 310f, y + 17f, paint)
            canvas.drawText("1 Trip", 380f, y + 17f, paint)
            canvas.drawText(String.format(Locale.US, "%,.0f", txn.freightAmount), 450f, y + 17f, paint)

            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText(String.format(Locale.US, "%,.0f", txn.freightAmount), 505f, y + 17f, paint)

            y += 26f
        }

        // Financial Summary Box below table
        y += 16f
        val sumBoxLeft = 320f
        val sumBoxRight = PAGE_WIDTH - 36f

        paint.color = Color.WHITE
        val sumRect = RectF(sumBoxLeft, y, sumBoxRight, y + 104f)
        canvas.drawRoundRect(sumRect, 6f, 6f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(212, 175, 55).apply { }
        paint.strokeWidth = 1.2f
        canvas.drawRoundRect(sumRect, 6f, 6f, paint)
        paint.style = Paint.Style.FILL

        var sumY = y + 20f
        fun drawSummaryLine(label: String, amount: Double, isBold: Boolean = false, color: Int = Color.rgb(30, 35, 45)) {
            paint.color = Color.rgb(100, 105, 115)
            paint.textSize = 9f
            paint.typeface = if (isBold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            canvas.drawText(label, sumBoxLeft + 14f, sumY, paint)

            paint.color = color
            paint.textSize = if (isBold) 11f else 9.5f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val amtStr = "Rs. " + String.format(Locale.US, "%,.0f", amount)
            canvas.drawText(amtStr, sumBoxRight - 14f - paint.measureText(amtStr), sumY, paint)
            sumY += 18f
        }

        drawSummaryLine("Subtotal / Goods Value:", lineTotal)
        if (txn.freightAmount != null && txn.freightAmount > 0) {
            drawSummaryLine("Freight / Transport:", txn.freightAmount)
        }
        drawSummaryLine("Total Bill Amount:", txn.amount, isBold = true, color = Color.rgb(20, 24, 30))
        drawSummaryLine("Amount Paid (Initial):", initialPaid, color = Color.rgb(25, 135, 84))
        if (totalAdditionalPaid > 0) {
            drawSummaryLine("Subsequent Payments:", totalAdditionalPaid, color = Color.rgb(25, 135, 84))
        }

        paint.color = Color.rgb(230, 232, 238)
        canvas.drawLine(sumBoxLeft + 10f, sumY - 4f, sumBoxRight - 10f, sumY - 4f, paint)

        drawSummaryLine("NET BALANCE OUTSTANDING:", outstanding, isBold = true, color = if (outstanding > 0) Color.rgb(220, 53, 69) else Color.rgb(25, 135, 84))

        // Multiple Payments Log Table (if follow-up installments exist)
        if (settlements.isNotEmpty()) {
            val payY = y + 120f
            paint.color = Color.rgb(240, 242, 246)
            canvas.drawRoundRect(RectF(36f, payY, PAGE_WIDTH - 36f, payY + 20f + (settlements.size * 18f)), 4f, 4f, paint)

            paint.color = Color.rgb(50, 55, 65)
            paint.textSize = 8.5f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText("PAYMENT INSTALLMENTS HISTORY", 46f, payY + 14f, paint)

            var rowY = payY + 28f
            settlements.forEachIndexed { idx, p ->
                paint.color = Color.rgb(80, 85, 95)
                paint.textSize = 8f
                paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
                canvas.drawText("${idx + 1}. Date: ${p.dateString}", 46f, rowY, paint)
                canvas.drawText("Amount: Rs. " + String.format(Locale.US, "%,.0f", p.amount), 160f, rowY, paint)
                canvas.drawText("Account: " + resolveAccountName(p.cashAccountId, allAccounts), 280f, rowY, paint)
                canvas.drawText("Ref: " + (p.notes ?: p.id), 420f, rowY, paint)
                rowY += 16f
            }
        }

        // Terms & Conditions / Notes Box (Left bottom)
        val noteY = y + 2f
        paint.color = Color.rgb(110, 115, 125)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("REMARKS & BUSINESS NOTES:", 36f, noteY + 10f, paint)

        paint.color = Color.rgb(70, 75, 85)
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val noteContent = txn.notes?.ifBlank { "Goods sold/purchased in sound condition. Subject to SalZa Stone standard trade terms." } ?: "Goods sold/purchased in sound condition. Subject to SalZa Stone standard trade terms."
        canvas.drawText(noteContent.take(65), 36f, noteY + 24f, paint)
        canvas.drawText("Double-entry journal posted & verified against General Ledger.", 36f, noteY + 38f, paint)

        // Footer & Signatures
        val footY = PAGE_HEIGHT - 65f
        paint.color = Color.rgb(180, 185, 195)
        canvas.drawLine(50f, footY, 200f, footY, paint)
        canvas.drawLine(PAGE_WIDTH - 200f, footY, PAGE_WIDTH - 50f, footY, paint)

        paint.color = Color.rgb(100, 105, 115)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText(if (isSale) "Customer's Signature" else "Supplier's Signature", 75f, footY + 14f, paint)
        canvas.drawText("For SalZa Stone (Authorized Signatory)", PAGE_WIDTH - 210f, footY + 14f, paint)

        paint.color = Color.rgb(160, 165, 175)
        paint.textSize = 7.5f
        val genText = "Automated Accounting Engine • SalZa Stone • Generated on: " + SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        canvas.drawText(genText, (PAGE_WIDTH - paint.measureText(genText)) / 2f, PAGE_HEIGHT - 20f, paint)
    }

    fun printInvoice(
        context: Context,
        transaction: TransactionEntity,
        followUpPayments: List<TransactionEntity> = emptyList(),
        allAccounts: List<AccountEntity> = emptyList()
    ) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            Toast.makeText(context, "Print service is not available on this device", Toast.LENGTH_SHORT).show()
            return
        }

        val pdfFile = generateInvoicePdf(context, transaction, followUpPayments, allAccounts)
        val jobName = "SalZa_Invoice_${transaction.invoiceNumber ?: transaction.id}"

        printManager.print(
            jobName,
            object : PrintDocumentAdapter() {
                override fun onLayout(
                    oldAttributes: PrintAttributes?,
                    newAttributes: PrintAttributes?,
                    cancellationSignal: android.os.CancellationSignal?,
                    callback: LayoutResultCallback?,
                    extras: android.os.Bundle?
                ) {
                    if (cancellationSignal?.isCanceled == true) {
                        callback?.onLayoutCancelled()
                        return
                    }
                    val info = android.print.PrintDocumentInfo.Builder(pdfFile.name)
                        .setContentType(android.print.PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(1)
                        .build()
                    callback?.onLayoutFinished(info, true)
                }

                override fun onWrite(
                    pages: Array<out android.print.PageRange>?,
                    destination: android.os.ParcelFileDescriptor?,
                    cancellationSignal: android.os.CancellationSignal?,
                    callback: WriteResultCallback?
                ) {
                    if (destination == null) {
                        callback?.onWriteFailed("Destination is null")
                        return
                    }
                    try {
                        pdfFile.inputStream().use { input ->
                            java.io.FileOutputStream(destination.fileDescriptor).use { output ->
                                input.copyTo(output)
                            }
                        }
                        callback?.onWriteFinished(arrayOf(android.print.PageRange.ALL_PAGES))
                    } catch (e: Exception) {
                        callback?.onWriteFailed(e.message)
                    }
                }
            },
            PrintAttributes.Builder()
                .setMediaSize(PrintAttributes.MediaSize.ISO_A4)
                .setColorMode(PrintAttributes.COLOR_MODE_COLOR)
                .build()
        )
    }

    fun shareInvoice(
        context: Context,
        transaction: TransactionEntity,
        followUpPayments: List<TransactionEntity> = emptyList(),
        allAccounts: List<AccountEntity> = emptyList()
    ) {
        try {
            val pdfFile = generateInvoicePdf(context, transaction, followUpPayments, allAccounts)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                pdfFile
            )

            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(Intent.EXTRA_SUBJECT, "SalZa Stone Invoice - ${transaction.invoiceNumber ?: transaction.id}")
                putExtra(Intent.EXTRA_TEXT, "Please find attached the official invoice from SalZa Stone for ${transaction.partyName ?: "your account"}.")
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }

            val chooser = Intent.createChooser(intent, "Share or Save Invoice PDF")
            chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Could not open share sheet: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }
}
