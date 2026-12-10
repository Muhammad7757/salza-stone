package com.example

import android.content.Context
import android.graphics.Canvas
import android.graphics.Paint
import androidx.test.core.app.ApplicationProvider
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.ui.invoice.InvoicePdfGenerator
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36], shadows = [ShadowTestPdfDocument::class, ShadowTestPdfDocumentPage::class])
class InvoicePdfGeneratorTest {

    private data class DrawnTextBox(
        val text: String,
        val left: Float,
        val right: Float,
        val y: Float
    )

    private class RecordingCanvas : Canvas() {
        val drawnTexts = mutableListOf<DrawnTextBox>()

        override fun drawText(text: String, x: Float, y: Float, paint: Paint) {
            val width = InvoicePdfGenerator.measureTextSafe(text, paint)
            drawnTexts.add(DrawnTextBox(text = text, left = x, right = x + width, y = y))
            super.drawText(text, x, y, paint)
        }
    }

    @Test
    fun printSaleInvoice_hasUpdatedHeaderAndNonOverlappingQtyWeightColumns() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val accounts = listOf(
            AccountEntity(
                id = "acc_cash_muhammad",
                code = "1010",
                name = "Muhammad Cash",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.CASH.name,
                partyType = "CASH_HOLDER",
                isSystem = true,
                isActive = true,
                openingBalance = 0.0
            )
        )
        val saleTxn = TransactionEntity(
            id = "TXN-INV-901",
            date = 1733700000000L,
            dateString = "2026-12-09",
            type = TransactionType.SALE.name,
            partyName = "Islamabad Marble Traders",
            description = "Aggregate slab sale",
            amount = 2313425.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            blockNumber = "BLK-2026-099",
            slabId = "BLK-2026-099-AGG-001-LONG",
            squareFeet = 1250.5,
            ratePerSqft = 1850.0,
            paidAmount = 1000000.0,
            notes = "Urgent delivery [SLAB_ALLOC:BLK-2026-099-AGG-001-LONG:1250.5000]",
            invoiceNumber = "INV-2026-901",
            saleCategory = "SLAB_SALE",
            paymentStatus = "PARTIALLY_PAID"
        )

        val pdfFile = InvoicePdfGenerator.generateInvoicePdf(context, saleTxn, emptyList(), accounts)
        assertTrue(pdfFile.exists() && pdfFile.length() > 500L)

        val recordingCanvas = RecordingCanvas()
        InvoicePdfGenerator.drawInvoiceCanvas(recordingCanvas, saleTxn, emptyList(), accounts)

        val texts = recordingCanvas.drawnTexts
        assertTrue(
            "Updated Taxila address & phone must appear in header",
            texts.any { it.text == "Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786" }
        )
        assertTrue(
            "Updated email & NTN/STRN label must appear in header",
            texts.any { it.text == "Email: muhammadzafarb55@gmail.com | NTN/STRN:" }
        )

        val qtyHeader = texts.first { it.text == "QTY / WEIGHT" }
        val rateHeader = texts.first { it.text == "RATE (RS.)" }
        val amtHeader = texts.first { it.text == "AMOUNT (RS.)" }
        val refHeader = texts.first { it.text == "REF / BLOCK" }
        assertTrue("REF/BLOCK header must end cleanly before QTY/WEIGHT header", refHeader.right < qtyHeader.left)
        assertTrue("QTY/WEIGHT header must end cleanly before RATE header", qtyHeader.right < rateHeader.left)
        assertTrue("RATE header must end cleanly before AMOUNT header", rateHeader.right < amtHeader.left)
        assertTrue("AMOUNT header must stay inside page margin 559", amtHeader.right <= 559f)

        val qtyValue = texts.first { it.text == "1,250.5 Sqft" }
        val rateValue = texts.first { it.text == "1,850" && it.y == qtyValue.y }
        val amtValue = texts.first { it.text == "2,313,425" && it.y == qtyValue.y }
        val refValueLines = texts.filter { it.left in 250f..340f && it.y >= qtyValue.y && it.y <= qtyValue.y + 30f }

        assertTrue("REF/BLOCK value lines must exist", refValueLines.isNotEmpty())
        refValueLines.forEach { refLine ->
            assertTrue(
                "REF line '${refLine.text}' right=${refLine.right} must not overlap QTY left=${qtyValue.left}",
                refLine.right < qtyValue.left
            )
        }
        assertTrue("QTY value must stay inside QTY column left>=340", qtyValue.left >= 340f)
        assertTrue("QTY value right=${qtyValue.right} must not overlap RATE left=${rateValue.left}", qtyValue.right < rateValue.left)
        assertTrue("RATE value right=${rateValue.right} must not overlap AMOUNT left=${amtValue.left}", rateValue.right < amtValue.left)
        assertEquals(false, texts.any { it.text.contains("[SLAB_ALLOC:") })
    }

    @Test
    fun printMultiLotAggregateSaleInvoice_formatsWrappedSlabRefsAndPreservesCleanRemarks() {
        val context: Context = ApplicationProvider.getApplicationContext()
        val multiLotTxn = TransactionEntity(
            id = "TXN-INV-902",
            date = 1733700000000L,
            dateString = "2026-12-09",
            type = TransactionType.SALE.name,
            partyName = "Lahore Stone Emporium",
            description = "Aggregate Multi-Lot Sale",
            amount = 112000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White, Golden Onyx",
            blockNumber = "BLK-101, BLK-102",
            slabId = "BLK-101-AGG-001,BLK-102-AGG-001",
            squareFeet = null, // verify fallback sum from comma-separated [SLAB_ALLOC:...]
            ratePerSqft = 560.0,
            paidAmount = 40000.0,
            notes = "Two lots dispatched [SLAB_ALLOC:BLK-101-AGG-001:120.0000,BLK-102-AGG-001:80.0000]",
            invoiceNumber = "INV-2026-902",
            saleCategory = "SLAB_SALE",
            paymentStatus = "PARTIALLY_PAID"
        )

        val recordingCanvas = RecordingCanvas()
        InvoicePdfGenerator.drawInvoiceCanvas(recordingCanvas, multiLotTxn, emptyList(), emptyList())

        val texts = recordingCanvas.drawnTexts
        assertTrue(
            texts.any { it.text == "Plot 54-B Industrial Estate • Bhter Mor Taxila Wah Cantt | Phone: +92 300 4002117 | +92 310 8497786" }
        )
        assertTrue(
            "Fallback resolveEffectiveSqft should sum multi-lot sqft to 200.0 Sqft",
            texts.any { it.text == "200.0 Sqft" }
        )
        val qtyValue = texts.first { it.text == "200.0 Sqft" }
        val refValueLines = texts.filter { it.left in 250f..340f && it.y >= qtyValue.y && it.y <= qtyValue.y + 36f }
        assertTrue("Multi-lot ref lines should be rendered", refValueLines.isNotEmpty())
        refValueLines.forEach { refLine ->
            assertTrue(
                "Multi-lot ref '${refLine.text}' right=${refLine.right} must stay left of QTY=${qtyValue.left}",
                refLine.right < qtyValue.left
            )
        }
        assertTrue("Clean user remark should remain visible", texts.any { it.text.contains("Two lots dispatched") })
        assertEquals(false, texts.any { it.text.contains("[SLAB_ALLOC:") })
    }
}
