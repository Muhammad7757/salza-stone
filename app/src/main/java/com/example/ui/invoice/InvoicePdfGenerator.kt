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

    internal fun measureTextSafe(text: String, paint: Paint): Float {
        if (text.isEmpty()) return 0f
        val measured = paint.measureText(text)
        val glyphSample = paint.measureText("W")
        if (measured > 0f && glyphSample >= paint.textSize * 0.35f) {
            return measured
        }
        return text.length * paint.textSize * 0.54f
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int = 3): List<String> {
        val cleaned = text.trim().ifBlank { "-" }
        val paragraphs = cleaned.split("\n")
        val lines = mutableListOf<String>()
        for (para in paragraphs) {
            val words = para.trim().split(Regex("\\s+")).filter { it.isNotEmpty() }
            if (words.isEmpty()) continue
            var current = ""
            for (word in words) {
                val candidate = if (current.isEmpty()) word else "$current $word"
                if (measureTextSafe(candidate, paint) <= maxWidth) {
                    current = candidate
                } else {
                    if (current.isNotEmpty()) {
                        lines.add(current)
                        current = ""
                        if (lines.size >= maxLines) break
                    }
                    if (measureTextSafe(word, paint) <= maxWidth) {
                        current = word
                    } else {
                        // Break long token (e.g. long Slab ID / Block ID) cleanly by character
                        var remaining = word
                        while (remaining.isNotEmpty() && lines.size < maxLines) {
                            var cut = remaining.length
                            while (cut > 1 && measureTextSafe(remaining.substring(0, cut), paint) > maxWidth) {
                                cut--
                            }
                            val chunk = remaining.substring(0, cut)
                            remaining = remaining.substring(cut)
                            if (remaining.isEmpty()) {
                                current = chunk
                            } else {
                                lines.add(chunk)
                            }
                        }
                    }
                }
                if (lines.size >= maxLines) break
            }
            if (current.isNotEmpty() && lines.size < maxLines) {
                lines.add(current)
            }
            if (lines.size >= maxLines) break
        }
        return if (lines.isEmpty()) listOf("-") else lines.take(maxLines)
    }

    private fun drawRightAlignedFit(canvas: Canvas, text: String, rightX: Float, y: Float, paint: Paint, maxWidth: Float) {
        val originalSize = paint.textSize
        while (paint.textSize > 6.0f && measureTextSafe(text, paint) > maxWidth) {
            paint.textSize -= 0.4f
        }
        canvas.drawText(text, rightX - measureTextSafe(text, paint), y, paint)
        paint.textSize = originalSize
    }

    private fun cleanRemarksText(notes: String?): String {
        val stripped = notes
            ?.replace(Regex("""\[SLAB_ALLOC:[^\]]*]"""), "")
            ?.trim()
            .orEmpty()
        return stripped.ifBlank {
            "Goods sold/purchased in sound condition. Subject to SalZa Stone standard trade terms."
        }
    }

    private fun resolveEffectiveSqft(txn: TransactionEntity): Double? {
        if (txn.squareFeet != null && txn.squareFeet > 0.0) return txn.squareFeet
        val notes = txn.notes ?: return null
        val match = Regex("""\[SLAB_ALLOC:([^\]]+)]""").find(notes) ?: return null
        val body = match.groupValues[1].trim()
        if (body.isBlank()) return null
        val tokens = if (body.contains('|') || body.contains('=')) body.split("|") else body.split(",")
        val sum = tokens.mapNotNull { part ->
            val trimmed = part.trim()
            if (trimmed.contains('=')) {
                trimmed.substringAfter("=").substringBefore(":").trim().toDoubleOrNull()
            } else {
                trimmed.substringAfterLast(":", "").trim().toDoubleOrNull()
            }
        }.filter { it > 0.0 }.sum()
        return if (sum > 0.0) sum else null
    }

    internal fun drawInvoiceCanvas(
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
        canvas.drawText("SALZA STONE", 36f, 40f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.0f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("PREMIUM MARBLE & GRANITE • QUARRY MINING & GANG SAW MILLS", 36f, 58f, paint)

        paint.color = Color.rgb(205, 208, 214)
        paint.textSize = 7.0f
        canvas.drawText("Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786", 36f, 75f, paint)
        canvas.drawText("Email: muhammadzafarb55@gmail.com | NTN/STRN:", 36f, 90f, paint)

        // Right side Banner Title
        val isSale = txn.type == TransactionType.SALE.name
        val isPurchase = txn.type == TransactionType.PURCHASE.name
        val bannerTitle = if (isSale) "TAX INVOICE / SALE BILL" else if (isPurchase) "PURCHASE VOUCHER" else "COMMERCIAL VOUCHER"

        paint.color = Color.rgb(212, 175, 55)
        paint.textSize = 13.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val titleWidth = paint.measureText(bannerTitle)
        canvas.drawText(bannerTitle, PAGE_WIDTH - 36f - titleWidth, 42f, paint)

        val invNumber = txn.invoiceNumber ?: txn.id
        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val invText = "Invoice No: $invNumber"
        canvas.drawText(invText, PAGE_WIDTH - 36f - paint.measureText(invText), 62f, paint)

        val dateText = "Date: ${txn.dateString}"
        canvas.drawText(dateText, PAGE_WIDTH - 36f - paint.measureText(dateText), 78f, paint)

        // Meta Cards Section
        var y = 124f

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
        val partyTitle = txn.partyName?.ifBlank { "Cash Walk-in Party" } ?: "Cash Walk-in Party"
        canvas.drawText(wrapText(partyTitle, paint, 262f, maxLines = 1).first(), 46f, y + 34f, paint)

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
        val badgeRect = RectF(346f, y + 24f, 456f, y + 42f)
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

        // Itemized Table (x = 36f .. 559f -> 523pt total width)
        // Strict non-overlapping column bands:
        // SR#        : 36..60
        // DESCRIPTION: 60..182  (text width <= 114)
        // VARIETY    : 182..252 (text width <= 62)
        // REF/BLOCK  : 252..340 (text width <= 80)
        // QTY/WEIGHT : 340..424 (right-aligned at 419, max 74)
        // RATE (RS.) : 424..486 (right-aligned at 481, max 53)
        // AMOUNT     : 486..559 (right-aligned at 553, max 62)
        y += 90f

        val colSrLeft = 42f
        val colDescLeft = 64f
        val colVarietyLeft = 186f
        val colRefLeft = 256f
        val colQtyRight = 419f
        val colRateRight = 481f
        val colAmtRight = 553f

        // Table Header
        paint.color = Color.rgb(35, 40, 50)
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + 24f, paint)

        paint.color = Color.WHITE
        paint.textSize = 8.0f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("SR#", colSrLeft, y + 15.5f, paint)
        canvas.drawText("ITEM DESCRIPTION", colDescLeft, y + 15.5f, paint)
        canvas.drawText("VARIETY", colVarietyLeft, y + 15.5f, paint)
        canvas.drawText("REF / BLOCK", colRefLeft, y + 15.5f, paint)
        drawRightAlignedFit(canvas, "QTY / WEIGHT", colQtyRight, y + 15.5f, paint, 74f)
        drawRightAlignedFit(canvas, "RATE (RS.)", colRateRight, y + 15.5f, paint, 53f)
        drawRightAlignedFit(canvas, "AMOUNT (RS.)", colAmtRight, y + 15.5f, paint, 64f)

        y += 24f

        // Table Row 1: Primary Item (wrapped & right-aligned so QTY/WEIGHT never overlaps)
        val itemTitle = if (txn.saleCategory == "RAW_BLOCK_SALE" || (!txn.blockNumber.isNullOrBlank() && txn.slabId.isNullOrBlank() && isSale)) {
            "Raw Quarry Block (Direct Sale)"
        } else if (isPurchase) {
            "Raw Block Inward Purchase"
        } else {
            "Finished Slabs (Dressed & Polished)"
        }
        val rawRefId = txn.slabId?.takeIf { it.isNotBlank() } ?: txn.blockNumber?.takeIf { it.isNotBlank() } ?: "-"
        val refId = if (rawRefId.contains(",")) rawRefId.split(",").joinToString(", ") { it.trim() } else rawRefId
        val effectiveSqft = resolveEffectiveSqft(txn)
        val qtyText = if (effectiveSqft != null && effectiveSqft > 0) {
            String.format(Locale.US, "%,.1f Sqft", effectiveSqft)
        } else if (txn.weightTons != null && txn.weightTons > 0) {
            String.format(Locale.US, "%,.2f Tons", txn.weightTons)
        } else "-"

        val rateVal = txn.ratePerSqft ?: txn.ratePerTon ?: (if ((effectiveSqft ?: 0.0) > 0) txn.amount / effectiveSqft!! else if ((txn.weightTons ?: 0.0) > 0) txn.amount / txn.weightTons!! else 0.0)
        val rateText = if (rateVal > 0) String.format(Locale.US, "%,.0f", rateVal) else "-"
        val lineTotal = if (txn.freightAmount != null && txn.freightAmount > 0 && isPurchase) txn.amount - txn.freightAmount else txn.amount
        val lineTotalText = String.format(Locale.US, "%,.0f", lineTotal)

        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val descLines = wrapText(itemTitle, paint, 114f, maxLines = 3)
        val varietyLines = wrapText(txn.stoneColor?.ifBlank { "Stone" } ?: "Stone", paint, 62f, maxLines = 3)
        val refLines = wrapText(refId, paint, 78f, maxLines = 3)
        val row1LineCount = maxOf(descLines.size, varietyLines.size, refLines.size, 1)
        val row1Height = maxOf(30f, 12f + row1LineCount * 11.5f)

        paint.color = Color.WHITE
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + row1Height, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        paint.color = Color.rgb(230, 232, 238)
        canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + row1Height, paint)
        paint.style = Paint.Style.FILL

        paint.color = Color.rgb(40, 45, 55)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("1", colSrLeft, y + 16f, paint)
        descLines.forEachIndexed { idx, line ->
            canvas.drawText(line, colDescLeft, y + 16f + idx * 11.5f, paint)
        }
        varietyLines.forEachIndexed { idx, line ->
            canvas.drawText(line, colVarietyLeft, y + 16f + idx * 11.5f, paint)
        }
        refLines.forEachIndexed { idx, line ->
            canvas.drawText(line, colRefLeft, y + 16f + idx * 11.5f, paint)
        }

        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        drawRightAlignedFit(canvas, qtyText, colQtyRight, y + 16f, paint, 74f)
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        drawRightAlignedFit(canvas, rateText, colRateRight, y + 16f, paint, 53f)
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        drawRightAlignedFit(canvas, lineTotalText, colAmtRight, y + 16f, paint, 64f)

        y += row1Height

        // Row 2: Freight if applicable
        if (txn.freightAmount != null && txn.freightAmount > 0) {
            paint.textSize = 8.3f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            val frDescLines = wrapText("Transportation & Quarry Freight", paint, 114f, maxLines = 2)
            val frRefLines = wrapText(txn.vehicleNumber?.ifBlank { "-" } ?: "-", paint, 78f, maxLines = 2)
            val frRowHeight = maxOf(26f, 10f + maxOf(frDescLines.size, frRefLines.size) * 11f)

            paint.color = Color.rgb(248, 249, 252)
            canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + frRowHeight, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = 0.8f
            paint.color = Color.rgb(230, 232, 238)
            canvas.drawRect(36f, y, PAGE_WIDTH - 36f, y + frRowHeight, paint)
            paint.style = Paint.Style.FILL

            paint.color = Color.rgb(70, 75, 85)
            canvas.drawText("2", colSrLeft, y + 15f, paint)
            frDescLines.forEachIndexed { idx, line ->
                canvas.drawText(line, colDescLeft, y + 15f + idx * 11f, paint)
            }
            canvas.drawText("-", colVarietyLeft, y + 15f, paint)
            frRefLines.forEachIndexed { idx, line ->
                canvas.drawText(line, colRefLeft, y + 15f + idx * 11f, paint)
            }
            drawRightAlignedFit(canvas, "1 Trip", colQtyRight, y + 15f, paint, 74f)
            drawRightAlignedFit(canvas, String.format(Locale.US, "%,.0f", txn.freightAmount), colRateRight, y + 15f, paint, 53f)
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            drawRightAlignedFit(canvas, String.format(Locale.US, "%,.0f", txn.freightAmount), colAmtRight, y + 15f, paint, 64f)

            y += frRowHeight
        }

        // Financial Summary Box below table
        y += 16f
        val sumBoxLeft = 316f
        val sumBoxRight = PAGE_WIDTH - 36f

        val summaryLineCount = 4 +
            (if (txn.freightAmount != null && txn.freightAmount > 0) 1 else 0) +
            (if (totalAdditionalPaid > 0) 1 else 0)
        val sumBoxHeight = maxOf(104f, 22f + summaryLineCount * 18f)

        paint.color = Color.WHITE
        val sumRect = RectF(sumBoxLeft, y, sumBoxRight, y + sumBoxHeight)
        canvas.drawRoundRect(sumRect, 6f, 6f, paint)
        paint.style = Paint.Style.STROKE
        paint.color = Color.rgb(212, 175, 55)
        paint.strokeWidth = 1.2f
        canvas.drawRoundRect(sumRect, 6f, 6f, paint)
        paint.style = Paint.Style.FILL

        var sumY = y + 20f
        fun drawSummaryLine(label: String, amount: Double, isBold: Boolean = false, color: Int = Color.rgb(30, 35, 45)) {
            paint.color = Color.rgb(100, 105, 115)
            paint.textSize = 8.8f
            paint.typeface = if (isBold) Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD) else Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            canvas.drawText(label, sumBoxLeft + 12f, sumY, paint)

            paint.color = color
            paint.textSize = if (isBold) 10.5f else 9.2f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            val amtStr = "Rs. " + String.format(Locale.US, "%,.0f", amount)
            canvas.drawText(amtStr, sumBoxRight - 12f - paint.measureText(amtStr), sumY, paint)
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
        canvas.drawLine(sumBoxLeft + 10f, sumY - 6f, sumBoxRight - 10f, sumY - 6f, paint)
        sumY += 2f

        drawSummaryLine("NET BALANCE OUTSTANDING:", outstanding, isBold = true, color = if (outstanding > 0) Color.rgb(220, 53, 69) else Color.rgb(25, 135, 84))

        // Terms & Conditions / Notes Box (Left bottom)
        val noteY = y + 2f
        paint.color = Color.rgb(110, 115, 125)
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("REMARKS & BUSINESS NOTES:", 36f, noteY + 12f, paint)

        paint.color = Color.rgb(70, 75, 85)
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val noteLines = wrapText(cleanRemarksText(txn.notes), paint, 268f, maxLines = 3)
        noteLines.forEachIndexed { idx, line ->
            canvas.drawText(line, 36f, noteY + 26f + idx * 11.5f, paint)
        }
        canvas.drawText(
            "Double-entry journal posted & verified against General Ledger.",
            36f,
            noteY + 28f + noteLines.size * 11.5f,
            paint
        )

        // Multiple Payments Log Table (if follow-up installments exist)
        if (settlements.isNotEmpty()) {
            val payY = y + sumBoxHeight + 14f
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
                canvas.drawText("Amount: Rs. " + String.format(Locale.US, "%,.0f", p.amount), 156f, rowY, paint)
                canvas.drawText("Account: " + resolveAccountName(p.cashAccountId, allAccounts), 274f, rowY, paint)
                val refNote = wrapText(p.notes ?: p.id, paint, 115f, maxLines = 1).first()
                canvas.drawText("Ref: $refNote", 426f, rowY, paint)
                rowY += 16f
            }
        }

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
