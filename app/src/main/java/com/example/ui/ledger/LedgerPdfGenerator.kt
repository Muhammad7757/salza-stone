package com.example.ui.ledger

import android.content.ContentValues
import android.content.Context
import android.content.Intent
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.RectF
import android.graphics.Typeface
import android.graphics.pdf.PdfDocument
import android.os.Build
import android.os.Environment
import android.print.PrintAttributes
import android.print.PrintDocumentAdapter
import android.print.PrintDocumentInfo
import android.print.PrintManager
import android.provider.MediaStore
import android.widget.Toast
import androidx.core.content.FileProvider
import com.example.data.model.LedgerReport
import com.example.data.model.LedgerStatementItem
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Calendar
import java.util.Date
import java.util.Locale

enum class LedgerDatePreset(val label: String) {
    ALL("All Dates"),
    TODAY("Today"),
    THIS_MONTH("This Month"),
    THIS_YEAR("This Year"),
    CUSTOM("Custom")
}

data class FilteredLedgerStatement(
    val accountId: String,
    val accountName: String,
    val accountCategory: String,
    val dateRangeLabel: String,
    val startDate: String?,
    val endDate: String?,
    val openingBalance: Double,
    val items: List<LedgerStatementItem>,
    val totalDebit: Double,
    val totalCredit: Double,
    val closingBalance: Double
)

data class GeneratedLedgerPdf(
    val file: File,
    val pageCount: Int
)

private data class LedgerRowLayout(
    val item: LedgerStatementItem,
    val refLines: List<String>,
    val descLines: List<String>,
    val rowHeight: Float
)

object LedgerPdfGenerator {

    private const val PAGE_WIDTH = 595 // A4 points at 72 dpi
    private const val PAGE_HEIGHT = 842
    private const val MARGIN_LEFT = 36f
    private const val MARGIN_RIGHT = 559f
    private const val FOOTER_LIMIT_Y = 796f

    private val OBSIDIAN = Color.rgb(18, 22, 28)
    private val GOLD = Color.rgb(212, 175, 55)
    private val BG_PAGE = Color.rgb(250, 250, 252)
    private val ROW_ALT = Color.rgb(245, 247, 251)
    private val BORDER_LIGHT = Color.rgb(218, 222, 230)
    private val TEXT_DARK = Color.rgb(22, 26, 34)
    private val TEXT_MUTED = Color.rgb(100, 106, 118)
    private val GREEN_DEBIT = Color.rgb(16, 130, 82)
    private val BLUE_CREDIT = Color.rgb(29, 78, 168)

    fun resolveDateRangeBounds(
        preset: LedgerDatePreset,
        referenceDateMillis: Long = System.currentTimeMillis(),
        customStart: String = "",
        customEnd: String = ""
    ): Triple<String?, String?, String> {
        val dateFmt = SimpleDateFormat("yyyy-MM-dd", Locale.US)
        val cal = Calendar.getInstance().apply { timeInMillis = referenceDateMillis }
        return when (preset) {
            LedgerDatePreset.ALL -> Triple(null, null, "All Dates (Complete History)")
            LedgerDatePreset.TODAY -> {
                val today = dateFmt.format(Date(referenceDateMillis))
                Triple(today, today, "Today ($today)")
            }
            LedgerDatePreset.THIS_MONTH -> {
                val monthFmt = SimpleDateFormat("MMM yyyy", Locale.US)
                cal.set(Calendar.DAY_OF_MONTH, 1)
                val start = dateFmt.format(cal.time)
                cal.set(Calendar.DAY_OF_MONTH, cal.getActualMaximum(Calendar.DAY_OF_MONTH))
                val end = dateFmt.format(cal.time)
                val label = monthFmt.format(Date(referenceDateMillis))
                Triple(start, end, "This Month ($label: $start to $end)")
            }
            LedgerDatePreset.THIS_YEAR -> {
                val year = cal.get(Calendar.YEAR)
                val start = "$year-01-01"
                val end = "$year-12-31"
                Triple(start, end, "This Year ($start to $end)")
            }
            LedgerDatePreset.CUSTOM -> {
                val sRaw = customStart.trim().takeIf { Regex("""\d{4}-\d{2}-\d{2}""").matches(it) }
                val eRaw = customEnd.trim().takeIf { Regex("""\d{4}-\d{2}-\d{2}""").matches(it) }
                val (s, e) = if (sRaw != null && eRaw != null && sRaw > eRaw) {
                    eRaw to sRaw
                } else {
                    sRaw to eRaw
                }
                val label = when {
                    s != null && e != null -> "$s to $e"
                    s != null -> "From $s"
                    e != null -> "Up to $e"
                    else -> "Custom Range (All Dates)"
                }
                Triple(s, e, label)
            }
        }
    }

    fun filterLedgerReport(
        report: LedgerReport,
        preset: LedgerDatePreset = LedgerDatePreset.ALL,
        customStart: String = "",
        customEnd: String = "",
        referenceDateMillis: Long = System.currentTimeMillis()
    ): FilteredLedgerStatement {
        val (startDate, endDate, rangeLabel) = resolveDateRangeBounds(
            preset = preset,
            referenceDateMillis = referenceDateMillis,
            customStart = customStart,
            customEnd = customEnd
        )

        if (startDate == null && endDate == null) {
            return FilteredLedgerStatement(
                accountId = report.accountId,
                accountName = report.accountName,
                accountCategory = report.accountCategory,
                dateRangeLabel = rangeLabel,
                startDate = null,
                endDate = null,
                openingBalance = report.openingBalance,
                items = report.items,
                totalDebit = report.totalDebit,
                totalCredit = report.totalCredit,
                closingBalance = report.closingBalance
            )
        }

        // Preserve exact chronological order from SalzaRepository.getLedgerReport
        val priorItems = if (startDate != null) {
            report.items.filter { it.date != "-" && it.date < startDate }
        } else {
            emptyList()
        }
        val effectiveOpening = priorItems.lastOrNull()?.balance ?: report.openingBalance

        val filteredItems = report.items.filter { item ->
            val afterStart = startDate == null || (item.date != "-" && item.date >= startDate)
            val beforeEnd = endDate == null || (item.date != "-" && item.date <= endDate)
            afterStart && beforeEnd
        }

        val periodDebit = filteredItems.sumOf { it.debit }
        val periodCredit = filteredItems.sumOf { it.credit }
        val periodClosing = filteredItems.lastOrNull()?.balance ?: effectiveOpening

        return FilteredLedgerStatement(
            accountId = report.accountId,
            accountName = report.accountName,
            accountCategory = report.accountCategory,
            dateRangeLabel = rangeLabel,
            startDate = startDate,
            endDate = endDate,
            openingBalance = effectiveOpening,
            items = filteredItems,
            totalDebit = periodDebit,
            totalCredit = periodCredit,
            closingBalance = periodClosing
        )
    }

    fun generateLedgerPdf(
        context: Context,
        statement: FilteredLedgerStatement,
        outputDir: File? = null
    ): GeneratedLedgerPdf {
        val dir = outputDir ?: File(context.cacheDir, "ledgers").apply { mkdirs() }
        val safeName = statement.accountName
            .replace(Regex("[^A-Za-z0-9_-]"), "_")
            .replace(Regex("_+"), "_")
            .trim('_')
            .take(40)
            .ifBlank { "Account" }
        val timestampTag = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val pdfFile = File(dir, "SalZa_Ledger_${safeName}_$timestampTag.pdf")

        val refPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 7.2f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }
        val descPaint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
            textSize = 7.8f
            typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        }

        val rowLayouts = statement.items.map { item ->
            val refWrapped = wrapText(item.reference, refPaint, 88f, maxLines = 2)
            val descWrapped = wrapText(item.description, descPaint, 152f, maxLines = 3)
            val lineCount = maxOf(refWrapped.size, descWrapped.size, 1)
            val rowHeight = maxOf(22f, 10f + lineCount * 10.5f)
            LedgerRowLayout(item, refWrapped, descWrapped, rowHeight)
        }

        // Pre-paginate rows so totalPages ("Page X of Y") is exact
        val page1StartY = 232f // Header + Summary + Table Header + B/F row
        val contPageStartY = 98f // Compact Header + Table Header
        val totalsBlockHeight = 42f

        val pages = mutableListOf<List<LedgerRowLayout>>()
        var index = 0
        var isFirstPage = true
        while (index < rowLayouts.size || pages.isEmpty()) {
            val startY = if (isFirstPage) page1StartY else contPageStartY
            var curY = startY
            val currentPageRows = mutableListOf<LedgerRowLayout>()

            while (index < rowLayouts.size) {
                val nextRow = rowLayouts[index]
                val neededForLast = if (index == rowLayouts.lastIndex) nextRow.rowHeight + totalsBlockHeight else nextRow.rowHeight
                if (curY + neededForLast <= FOOTER_LIMIT_Y || currentPageRows.isEmpty()) {
                    currentPageRows.add(nextRow)
                    curY += nextRow.rowHeight
                    index++
                } else {
                    break
                }
            }

            pages.add(currentPageRows)
            isFirstPage = false
            if (index >= rowLayouts.size) break
        }

        // Verify whether the totals block fits cleanly below the last row on the last page; if not, append a dedicated totals page
        val lastPageIndex = pages.lastIndex
        val lastStartY = if (lastPageIndex == 0) page1StartY else contPageStartY
        val lastUsedY = lastStartY + pages.last().sumOf { it.rowHeight.toDouble() }.toFloat() +
            (if (lastPageIndex == 0 && pages.last().isEmpty()) 26f else 0f)
        val drawTotalsOnSeparatePage = (lastUsedY + totalsBlockHeight > FOOTER_LIMIT_Y)
        val totalPages = if (drawTotalsOnSeparatePage) pages.size + 1 else pages.size

        val generatedAt = SimpleDateFormat("yyyy-MM-dd HH:mm", Locale.US).format(Date())
        val pdfDocument = PdfDocument()

        pages.forEachIndexed { pageIdx, rows ->
            val pageNumber = pageIdx + 1
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, pageNumber).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas

            var cursorY = if (pageNumber == 1) {
                drawFirstPageHeader(canvas, statement, generatedAt)
            } else {
                drawContinuationHeader(canvas, statement)
            }

            cursorY = drawTableHeader(canvas, cursorY)

            if (pageNumber == 1) {
                cursorY = drawOpeningBalanceRow(canvas, cursorY, statement.openingBalance)
            }

            if (pageNumber == 1 && rows.isEmpty()) {
                cursorY = drawEmptyRangeRow(canvas, cursorY)
            } else {
                rows.forEachIndexed { rowIdx, row ->
                    cursorY = drawTransactionRow(canvas, cursorY, row, shaded = rowIdx % 2 == 1)
                }
            }

            if (pageIdx == lastPageIndex && !drawTotalsOnSeparatePage) {
                drawTotalsSummaryRow(canvas, cursorY + 4f, statement)
            }

            drawPageFooter(canvas, pageNumber, totalPages, generatedAt)
            pdfDocument.finishPage(page)
        }

        if (drawTotalsOnSeparatePage) {
            val finalPageNumber = totalPages
            val pageInfo = PdfDocument.PageInfo.Builder(PAGE_WIDTH, PAGE_HEIGHT, finalPageNumber).create()
            val page = pdfDocument.startPage(pageInfo)
            val canvas = page.canvas
            val headerBottom = drawContinuationHeader(canvas, statement)
            drawTotalsSummaryRow(canvas, headerBottom + 14f, statement)
            drawPageFooter(canvas, finalPageNumber, totalPages, generatedAt)
            pdfDocument.finishPage(page)
        }

        FileOutputStream(pdfFile).use { out ->
            pdfDocument.writeTo(out)
        }
        pdfDocument.close()

        return GeneratedLedgerPdf(file = pdfFile, pageCount = totalPages)
    }

    fun saveLedgerPdf(context: Context, statement: FilteredLedgerStatement): Result<String> {
        return try {
            val generated = generateLedgerPdf(context, statement)
            val fileName = generated.file.name

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, "application/pdf")
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/SalZa_Stone")
                    put(MediaStore.Downloads.IS_PENDING, 1)
                }
                val resolver = context.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values)
                if (uri != null) {
                    resolver.openOutputStream(uri)?.use { out ->
                        generated.file.inputStream().use { input -> input.copyTo(out) }
                    }
                    values.clear()
                    values.put(MediaStore.Downloads.IS_PENDING, 0)
                    resolver.update(uri, values, null, null)
                    return Result.success("Saved to Downloads/SalZa_Stone/$fileName")
                }
            }

            val docsDir = File(
                context.getExternalFilesDir(Environment.DIRECTORY_DOCUMENTS) ?: context.filesDir,
                "SalZa_Ledgers"
            ).apply { mkdirs() }
            val destFile = File(docsDir, fileName)
            generated.file.copyTo(destFile, overwrite = true)
            Result.success("Saved PDF: ${destFile.absolutePath}")
        } catch (e: Exception) {
            Result.failure(e)
        }
    }

    fun shareLedgerPdf(context: Context, statement: FilteredLedgerStatement) {
        try {
            val generated = generateLedgerPdf(context, statement)
            val uri = FileProvider.getUriForFile(
                context,
                "${context.packageName}.fileprovider",
                generated.file
            )
            val intent = Intent(Intent.ACTION_SEND).apply {
                type = "application/pdf"
                putExtra(Intent.EXTRA_STREAM, uri)
                putExtra(
                    Intent.EXTRA_SUBJECT,
                    "SalZa Stone Ledger — ${statement.accountName} (${statement.dateRangeLabel})"
                )
                putExtra(
                    Intent.EXTRA_TEXT,
                    "Attached is the SalZa Stone Account Ledger Statement for ${statement.accountName} covering ${statement.dateRangeLabel}."
                )
                addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            val chooser = Intent.createChooser(intent, "Share or Save Ledger PDF").apply {
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            }
            context.startActivity(chooser)
        } catch (e: Exception) {
            Toast.makeText(context, "Could not share ledger PDF: ${e.message}", Toast.LENGTH_LONG).show()
        }
    }

    fun printLedgerPdf(context: Context, statement: FilteredLedgerStatement) {
        val printManager = context.getSystemService(Context.PRINT_SERVICE) as? PrintManager
        if (printManager == null) {
            Toast.makeText(context, "Print service is unavailable on this device", Toast.LENGTH_SHORT).show()
            return
        }

        val generated = generateLedgerPdf(context, statement)
        val safeJob = "SalZa_Ledger_${statement.accountName.replace(Regex("[^A-Za-z0-9_-]"), "_")}"

        printManager.print(
            safeJob,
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
                    val info = PrintDocumentInfo.Builder(generated.file.name)
                        .setContentType(PrintDocumentInfo.CONTENT_TYPE_DOCUMENT)
                        .setPageCount(generated.pageCount)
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
                        callback?.onWriteFailed("Print destination unavailable")
                        return
                    }
                    try {
                        generated.file.inputStream().use { input ->
                            FileOutputStream(destination.fileDescriptor).use { output ->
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

    private fun drawFirstPageHeader(
        canvas: Canvas,
        statement: FilteredLedgerStatement,
        generatedAt: String
    ): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)

        // Page background
        paint.color = BG_PAGE
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), paint)

        // Top Obsidian & Gold branding banner
        paint.color = OBSIDIAN
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 94f, paint)
        paint.color = GOLD
        canvas.drawRect(0f, 90f, PAGE_WIDTH.toFloat(), 94f, paint)

        paint.color = GOLD
        paint.textSize = 22f
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        canvas.drawText("SALZA STONE", MARGIN_LEFT, 36f, paint)

        paint.color = Color.WHITE
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("PREMIUM MARBLE & GRANITE • QUARRY MINING & GANG SAW MILLS", MARGIN_LEFT, 52f, paint)

        paint.color = Color.rgb(195, 200, 210)
        paint.textSize = 6.9f
        canvas.drawText("Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786", MARGIN_LEFT, 68f, paint)
        canvas.drawText("Email: muhammadzafarb55@gmail.com | Generated: $generatedAt", MARGIN_LEFT, 81f, paint)

        // Banner right title
        paint.color = GOLD
        paint.textSize = 13f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val bannerRight = "ACCOUNT LEDGER STATEMENT"
        canvas.drawText(bannerRight, MARGIN_RIGHT - paint.measureText(bannerRight), 36f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val acctBadge = statement.accountName.take(36)
        canvas.drawText(acctBadge, MARGIN_RIGHT - paint.measureText(acctBadge), 54f, paint)

        paint.color = Color.rgb(210, 214, 224)
        paint.textSize = 8.2f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        val rangeText = "Period: ${statement.dateRangeLabel}"
        canvas.drawText(rangeText, MARGIN_RIGHT - paint.measureText(rangeText), 70f, paint)

        // Ledger Meta Strip (96f..136f)
        val metaTop = 104f
        val metaRect = RectF(MARGIN_LEFT, metaTop, MARGIN_RIGHT, metaTop + 34f)
        paint.color = Color.WHITE
        canvas.drawRoundRect(metaRect, 6f, 6f, paint)
        paint.style = Paint.Style.STROKE
        paint.strokeWidth = 0.8f
        paint.color = BORDER_LIGHT
        canvas.drawRoundRect(metaRect, 6f, 6f, paint)
        paint.style = Paint.Style.FILL

        paint.color = TEXT_MUTED
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("LEDGER ACCOUNT:", 46f, metaTop + 14f, paint)
        canvas.drawText("CATEGORY:", 330f, metaTop + 14f, paint)
        canvas.drawText("ENTRIES:", 476f, metaTop + 14f, paint)

        paint.color = TEXT_DARK
        paint.textSize = 9.2f
        canvas.drawText(statement.accountName.take(44), 46f, metaTop + 27f, paint)
        canvas.drawText(statement.accountCategory, 330f, metaTop + 27f, paint)
        canvas.drawText("${statement.items.size}", 476f, metaTop + 27f, paint)

        // 4-Metric Financial KPI Bar (146f..186f)
        val kpiTop = 144f
        val kpiW = (MARGIN_RIGHT - MARGIN_LEFT - 18f) / 4f
        val metrics = listOf(
            Triple("OPENING BALANCE", formatRs(statement.openingBalance), TEXT_DARK),
            Triple("TOTAL DEBIT", formatRs(statement.totalDebit), GREEN_DEBIT),
            Triple("TOTAL CREDIT", formatRs(statement.totalCredit), BLUE_CREDIT),
            Triple("CLOSING BALANCE", formatRs(statement.closingBalance), OBSIDIAN)
        )
        metrics.forEachIndexed { idx, (label, value, color) ->
            val left = MARGIN_LEFT + idx * (kpiW + 6f)
            val rect = RectF(left, kpiTop, left + kpiW, kpiTop + 38f)
            paint.color = if (idx == 3) Color.rgb(252, 246, 224) else Color.WHITE
            canvas.drawRoundRect(rect, 6f, 6f, paint)
            paint.style = Paint.Style.STROKE
            paint.strokeWidth = if (idx == 3) 1.2f else 0.8f
            paint.color = if (idx == 3) GOLD else BORDER_LIGHT
            canvas.drawRoundRect(rect, 6f, 6f, paint)
            paint.style = Paint.Style.FILL

            paint.color = TEXT_MUTED
            paint.textSize = 7.3f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText(label, left + 8f, kpiTop + 13f, paint)

            paint.color = color
            paint.textSize = 10f
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            canvas.drawText(value, left + 8f, kpiTop + 29f, paint)
        }

        return 190f
    }

    private fun drawContinuationHeader(canvas: Canvas, statement: FilteredLedgerStatement): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = BG_PAGE
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), PAGE_HEIGHT.toFloat(), paint)

        paint.color = OBSIDIAN
        canvas.drawRect(0f, 0f, PAGE_WIDTH.toFloat(), 58f, paint)
        paint.color = GOLD
        canvas.drawRect(0f, 55f, PAGE_WIDTH.toFloat(), 58f, paint)

        paint.color = GOLD
        paint.textSize = 12f
        paint.typeface = Typeface.create(Typeface.SERIF, Typeface.BOLD)
        canvas.drawText("SALZA STONE", MARGIN_LEFT, 24f, paint)

        paint.color = Color.WHITE
        paint.textSize = 9.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("${statement.accountName} — Statement (Continued)", MARGIN_LEFT, 42f, paint)

        paint.color = Color.rgb(210, 214, 224)
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText(statement.dateRangeLabel, MARGIN_RIGHT - paint.measureText(statement.dateRangeLabel), 42f, paint)

        return 72f
    }

    private fun drawTableHeader(canvas: Canvas, topY: Float): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = OBSIDIAN
        val rect = RectF(MARGIN_LEFT, topY, MARGIN_RIGHT, topY + 20f)
        canvas.drawRoundRect(rect, 4f, 4f, paint)

        paint.color = GOLD
        paint.textSize = 7.6f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)

        val textY = topY + 13f
        canvas.drawText("DATE", 41f, textY, paint)
        canvas.drawText("TXN ID", 98f, textY, paint)
        canvas.drawText("DESCRIPTION", 196f, textY, paint)
        drawRightAligned(canvas, "DEBIT", 418f, textY, paint)
        drawRightAligned(canvas, "CREDIT", 484f, textY, paint)
        drawRightAligned(canvas, "BALANCE", 554f, textY, paint)

        return topY + 22f
    }

    private fun drawOpeningBalanceRow(canvas: Canvas, topY: Float, openingBalance: Double): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rowH = 20f
        paint.color = Color.rgb(252, 248, 232)
        canvas.drawRect(MARGIN_LEFT, topY, MARGIN_RIGHT, topY + rowH, paint)

        paint.color = BORDER_LIGHT
        paint.strokeWidth = 0.6f
        canvas.drawLine(MARGIN_LEFT, topY + rowH, MARGIN_RIGHT, topY + rowH, paint)

        paint.color = TEXT_DARK
        paint.textSize = 8f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("—", 41f, topY + 13f, paint)
        canvas.drawText("OPENING", 98f, topY + 13f, paint)
        canvas.drawText("Opening Balance (Brought Forward)", 196f, topY + 13f, paint)
        drawRightAligned(canvas, "—", 418f, topY + 13f, paint)
        drawRightAligned(canvas, "—", 484f, topY + 13f, paint)
        drawRightAligned(canvas, formatNumber(openingBalance), 554f, topY + 13f, paint)

        return topY + rowH
    }

    private fun drawEmptyRangeRow(canvas: Canvas, topY: Float): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rowH = 26f
        paint.color = Color.WHITE
        canvas.drawRect(MARGIN_LEFT, topY, MARGIN_RIGHT, topY + rowH, paint)
        paint.color = BORDER_LIGHT
        paint.strokeWidth = 0.6f
        canvas.drawLine(MARGIN_LEFT, topY + rowH, MARGIN_RIGHT, topY + rowH, paint)

        paint.color = TEXT_MUTED
        paint.textSize = 8.5f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.ITALIC)
        val msg = "No ledger entries recorded inside this selected date range."
        canvas.drawText(msg, (PAGE_WIDTH - paint.measureText(msg)) / 2f, topY + 16f, paint)
        return topY + rowH
    }

    private fun drawTransactionRow(
        canvas: Canvas,
        topY: Float,
        row: LedgerRowLayout,
        shaded: Boolean
    ): Float {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        paint.color = if (shaded) ROW_ALT else Color.WHITE
        canvas.drawRect(MARGIN_LEFT, topY, MARGIN_RIGHT, topY + row.rowHeight, paint)

        paint.color = BORDER_LIGHT
        paint.strokeWidth = 0.5f
        canvas.drawLine(MARGIN_LEFT, topY + row.rowHeight, MARGIN_RIGHT, topY + row.rowHeight, paint)

        val firstBaseline = topY + 12.5f

        // Date
        paint.color = TEXT_MUTED
        paint.textSize = 7.6f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText(row.item.date, 41f, firstBaseline, paint)

        // Transaction ID
        paint.color = Color.rgb(120, 88, 12)
        paint.textSize = 7.2f
        row.refLines.forEachIndexed { idx, line ->
            canvas.drawText(line, 98f, firstBaseline + idx * 10.5f, paint)
        }

        // Description
        paint.color = TEXT_DARK
        paint.textSize = 7.8f
        row.descLines.forEachIndexed { idx, line ->
            canvas.drawText(line, 196f, firstBaseline + idx * 10.5f, paint)
        }

        // Debit
        if (row.item.debit > 0.005) {
            paint.color = GREEN_DEBIT
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            drawRightAligned(canvas, formatNumber(row.item.debit), 418f, firstBaseline, paint)
        } else {
            paint.color = TEXT_MUTED
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            drawRightAligned(canvas, "—", 418f, firstBaseline, paint)
        }

        // Credit
        if (row.item.credit > 0.005) {
            paint.color = BLUE_CREDIT
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
            drawRightAligned(canvas, formatNumber(row.item.credit), 484f, firstBaseline, paint)
        } else {
            paint.color = TEXT_MUTED
            paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
            drawRightAligned(canvas, "—", 484f, firstBaseline, paint)
        }

        // Running Balance
        paint.color = TEXT_DARK
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        drawRightAligned(canvas, formatNumber(row.item.balance), 554f, firstBaseline, paint)

        return topY + row.rowHeight
    }

    private fun drawTotalsSummaryRow(
        canvas: Canvas,
        topY: Float,
        statement: FilteredLedgerStatement
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val rect = RectF(MARGIN_LEFT, topY, MARGIN_RIGHT, topY + 26f)
        paint.color = OBSIDIAN
        canvas.drawRoundRect(rect, 5f, 5f, paint)

        paint.color = GOLD
        paint.textSize = 8.4f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        canvas.drawText("PERIOD TOTALS & CLOSING BALANCE", 44f, topY + 16f, paint)

        paint.color = Color.rgb(120, 235, 175)
        drawRightAligned(canvas, formatNumber(statement.totalDebit), 418f, topY + 16f, paint)

        paint.color = Color.rgb(147, 197, 253)
        drawRightAligned(canvas, formatNumber(statement.totalCredit), 484f, topY + 16f, paint)

        paint.color = GOLD
        drawRightAligned(canvas, formatRs(statement.closingBalance), 554f, topY + 16f, paint)
    }

    private fun drawPageFooter(
        canvas: Canvas,
        pageNumber: Int,
        totalPages: Int,
        generatedAt: String
    ) {
        val paint = Paint(Paint.ANTI_ALIAS_FLAG)
        val ruleY = PAGE_HEIGHT - 32f
        paint.color = BORDER_LIGHT
        paint.strokeWidth = 0.8f
        canvas.drawLine(MARGIN_LEFT, ruleY, MARGIN_RIGHT, ruleY, paint)

        paint.color = TEXT_MUTED
        paint.textSize = 7.6f
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.NORMAL)
        canvas.drawText("SalZa Stone ERP • Verified Double-Entry Account Ledger", MARGIN_LEFT, PAGE_HEIGHT - 18f, paint)

        val midText = "Generated: $generatedAt"
        canvas.drawText(midText, (PAGE_WIDTH - paint.measureText(midText)) / 2f + 35f, PAGE_HEIGHT - 18f, paint)

        paint.color = TEXT_DARK
        paint.typeface = Typeface.create(Typeface.SANS_SERIF, Typeface.BOLD)
        val pageLabel = "Page $pageNumber of $totalPages"
        drawRightAligned(canvas, pageLabel, MARGIN_RIGHT, PAGE_HEIGHT - 18f, paint)
    }

    private fun drawRightAligned(canvas: Canvas, text: String, rightX: Float, y: Float, paint: Paint) {
        canvas.drawText(text, rightX - paint.measureText(text), y, paint)
    }

    private fun formatNumber(amount: Double): String {
        return String.format(Locale.US, "%,.0f", amount)
    }

    private fun formatRs(amount: Double): String {
        return "Rs. " + String.format(Locale.US, "%,.0f", amount)
    }

    private fun wrapText(text: String, paint: Paint, maxWidth: Float, maxLines: Int): List<String> {
        val cleaned = text.trim().replace("\n", " ")
        if (cleaned.isEmpty()) return listOf("-")
        if (paint.measureText(cleaned) <= maxWidth) return listOf(cleaned)

        val words = cleaned.split(Regex("\\s+"))
        val result = mutableListOf<String>()
        var current = StringBuilder()

        for (word in words) {
            val candidate = if (current.isEmpty()) word else "$current $word"
            if (paint.measureText(candidate) <= maxWidth) {
                current = StringBuilder(candidate)
            } else {
                if (current.isNotEmpty()) {
                    result.add(current.toString())
                    if (result.size >= maxLines) break
                    current = StringBuilder()
                }
                if (paint.measureText(word) <= maxWidth) {
                    current.append(word)
                } else {
                    // Split single long token (e.g., long Transaction ID) across width
                    var remaining = word
                    while (remaining.isNotEmpty() && result.size < maxLines) {
                        var cut = remaining.length
                        while (cut > 1 && paint.measureText(remaining.substring(0, cut)) > maxWidth) {
                            cut--
                        }
                        val chunk = remaining.substring(0, cut)
                        remaining = remaining.substring(cut)
                        if (remaining.isEmpty()) {
                            current = StringBuilder(chunk)
                        } else {
                            result.add(chunk)
                        }
                    }
                    if (result.size >= maxLines) {
                        current = StringBuilder()
                        break
                    }
                }
            }
        }
        if (current.isNotEmpty() && result.size < maxLines) {
            result.add(current.toString())
        }
        if (result.size == maxLines && words.joinToString(" ").length > result.joinToString(" ").length) {
            val last = result.last()
            var trimmed = last
            while (trimmed.length > 2 && paint.measureText("$trimmed...") > maxWidth) {
                trimmed = trimmed.dropLast(1)
            }
            result[result.lastIndex] = "$trimmed..."
        }
        return result.ifEmpty { listOf(cleaned.take(18)) }
    }
}
