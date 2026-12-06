package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class SalesInventoryDeductionTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    @Before
    fun setup() {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        runBlocking {
            InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        }
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun test1_rawBlockSaleDeductsInventoryAndEnforcesWorkflowGuards() = runBlocking {
        // Seed raw block
        val rawBlock = RawBlockEntity(
            blockNumber = "BLK-RAW-99",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-18",
            supplierName = "Chagai Quarry",
            stoneColor = "Golden Onyx",
            vehicleNumber = "QTA-101",
            weightTons = 15.0,
            ratePerTon = 10000.0,
            purchaseCost = 150000.0,
            freightCost = 10000.0,
            totalLandedCost = 160000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "FINALIZED"
        )
        db.inventoryDao().insertRawBlock(rawBlock)

        // Post raw block sale
        val rawSale = TransactionEntity(
            id = "TXN-SALE-RAW-99",
            date = System.currentTimeMillis(),
            dateString = "2026-11-18",
            type = TransactionType.SALE.name,
            partyName = "Global Marble Traders",
            description = "Raw Block Sale BLK-RAW-99",
            amount = 220000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Golden Onyx",
            blockNumber = "BLK-RAW-99",
            weightTons = 15.0,
            ratePerTon = 14666.67,
            paidAmount = 220000.0,
            saleCategory = "RAW_BLOCK_SALE",
            invoiceNumber = "INV-RAW-99",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(rawSale)

        // Verify block status is SOLD_RAW
        val updatedBlock = db.inventoryDao().getRawBlock("BLK-RAW-99")!!
        assertEquals("SOLD_RAW", updatedBlock.cuttingStatus)
        assertEquals("Global Marble Traders", updatedBlock.buyerName)
        assertEquals(220000.0, updatedBlock.saleAmount ?: 0.0, 0.01)

        // Verify trying to send sold raw block for cutting throws IllegalStateException
        var caught = false
        try {
            repository.sendBlockForCutting(
                blockNumber = "BLK-RAW-99",
                cutterName = "Apex Saw",
                dispatchDateString = "2026-11-19",
                dispatchWeightTons = 15.0
            )
        } catch (e: IllegalStateException) {
            caught = true
        }
        assertTrue("Must prevent cutting a sold raw block", caught)

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced && audit.issues.isEmpty())
    }

    @Test
    fun test2_finishedSlabSaleAndPartialSalesDeductStockAndPiecesCorrectly() = runBlocking {
        // Seed finished slab lot (e.g. 10 pieces @ 100 sqft each = 1,000 sqft total)
        val slab = FinishedSlabEntity(
            slabId = "SLB-PART-01",
            blockNumber = "BLK-SLB-01",
            stoneColor = "Ziarat White",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 1000.0,
            soldSqft = 0.0,
            availableSqft = 1000.0,
            costPerSqft = 250.0,
            sellingRatePerSqft = 500.0,
            widthInches = 60.0,
            lengthInches = 240.0, // 100 sqft per piece
            quantityPieces = 10,
            status = "IN_STOCK"
        )
        db.inventoryDao().insertFinishedSlab(slab)

        // Sell 300 sqft (partial sale)
        val sale1 = TransactionEntity(
            id = "TXN-SALE-PART-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-18",
            type = TransactionType.SALE.name,
            partyName = "Interior Studio",
            description = "Partial Sale 300 sqft",
            amount = 150000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            slabId = "SLB-PART-01",
            squareFeet = 300.0,
            ratePerSqft = 500.0,
            paidAmount = 150000.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-PART-01",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(sale1)

        val slabAfter1 = db.inventoryDao().getFinishedSlab("SLB-PART-01")!!
        assertEquals(300.0, slabAfter1.soldSqft, 0.01)
        assertEquals(700.0, slabAfter1.availableSqft, 0.01)
        assertEquals("PARTIALLY_SOLD", slabAfter1.status)
        assertEquals(7, slabAfter1.quantityPieces) // 10 - 3 pieces deducted

        // Sell another 200 sqft (second partial sale)
        val sale2 = TransactionEntity(
            id = "TXN-SALE-PART-02",
            date = System.currentTimeMillis(),
            dateString = "2026-11-18",
            type = TransactionType.SALE.name,
            partyName = "Modern Homes",
            description = "Second Partial Sale 200 sqft",
            amount = 100000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            slabId = "SLB-PART-01",
            squareFeet = 200.0,
            ratePerSqft = 500.0,
            paidAmount = 100000.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-PART-02",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(sale2)

        val slabAfter2 = db.inventoryDao().getFinishedSlab("SLB-PART-01")!!
        assertEquals(500.0, slabAfter2.soldSqft, 0.01)
        assertEquals(500.0, slabAfter2.availableSqft, 0.01)
        assertEquals("PARTIALLY_SOLD", slabAfter2.status)
        assertEquals(5, slabAfter2.quantityPieces)

        // Try to oversell: attempt to sell 600 sqft when only 500 sqft available
        val oversell = TransactionEntity(
            id = "TXN-SALE-OVER",
            date = System.currentTimeMillis(),
            dateString = "2026-11-18",
            type = TransactionType.SALE.name,
            partyName = "Greedy Buyer",
            description = "Oversell attempt",
            amount = 300000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziarat White",
            slabId = "SLB-PART-01",
            squareFeet = 600.0,
            ratePerSqft = 500.0,
            paidAmount = 300000.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-OVER",
            paymentStatus = "PAID"
        )
        var oversellCaught = false
        try {
            repository.recordTransaction(oversell)
        } catch (e: IllegalStateException) {
            oversellCaught = true
        }
        assertTrue("Must prevent selling more stock than available", oversellCaught)

        // Reverse sale2 -> should restore 200 sqft and 2 pieces
        val revResult = repository.reverseTransactionWithResult("TXN-SALE-PART-02", "Customer canceled")
        assertTrue(revResult.success)

        val slabAfterRev = db.inventoryDao().getFinishedSlab("SLB-PART-01")!!
        assertEquals(300.0, slabAfterRev.soldSqft, 0.01)
        assertEquals(700.0, slabAfterRev.availableSqft, 0.01)
        assertEquals(7, slabAfterRev.quantityPieces)
        assertEquals("PARTIALLY_SOLD", slabAfterRev.status)

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced && audit.issues.isEmpty())
    }

    @Test
    fun test3_multiSlabSaleAndEditDiffReconciliation() = runBlocking {
        val s1 = FinishedSlabEntity(
            slabId = "SLB-M-1",
            blockNumber = "BLK-M",
            stoneColor = "Boticena",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 400.0,
            soldSqft = 0.0,
            availableSqft = 400.0,
            costPerSqft = 300.0,
            sellingRatePerSqft = 600.0,
            widthInches = 60.0,
            lengthInches = 96.0,
            quantityPieces = 4
        )
        val s2 = FinishedSlabEntity(
            slabId = "SLB-M-2",
            blockNumber = "BLK-M",
            stoneColor = "Boticena",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 600.0,
            soldSqft = 0.0,
            availableSqft = 600.0,
            costPerSqft = 300.0,
            sellingRatePerSqft = 600.0,
            widthInches = 60.0,
            lengthInches = 144.0,
            quantityPieces = 6
        )
        db.inventoryDao().insertFinishedSlabs(listOf(s1, s2))

        // Multi-slab sale spanning 500 sqft across SLB-M-1 and SLB-M-2
        val multiSale = TransactionEntity(
            id = "TXN-SALE-MULTI",
            date = System.currentTimeMillis(),
            dateString = "2026-11-18",
            type = TransactionType.SALE.name,
            partyName = "Grand Hotel Project",
            description = "Multi-slab sale",
            amount = 300000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Boticena",
            slabId = "SLB-M-1,SLB-M-2",
            squareFeet = 500.0,
            ratePerSqft = 600.0,
            paidAmount = 300000.0,
            saleCategory = "SLAB_SALE",
            invoiceNumber = "INV-MULTI",
            paymentStatus = "PAID"
        )
        repository.recordTransaction(multiSale)

        val updatedS1 = db.inventoryDao().getFinishedSlab("SLB-M-1")!!
        val updatedS2 = db.inventoryDao().getFinishedSlab("SLB-M-2")!!
        assertEquals(400.0, updatedS1.soldSqft, 0.01) // SLB-M-1 fully sold (400 sqft)
        assertEquals(100.0, updatedS2.soldSqft, 0.01) // SLB-M-2 partially sold (100 sqft)
        assertEquals(500.0, updatedS2.availableSqft, 0.01)

        // Edit multi-slab sale: increase total squareFeet from 500 to 700 (+200 sqft on SLB-M-2)
        val editedSale = multiSale.copy(
            amount = 420000.0,
            squareFeet = 700.0
        )
        repository.modifyTransaction(editedSale)

        val finalS1 = db.inventoryDao().getFinishedSlab("SLB-M-1")!!
        val finalS2 = db.inventoryDao().getFinishedSlab("SLB-M-2")!!
        assertEquals(400.0, finalS1.soldSqft, 0.01)
        assertEquals(300.0, finalS2.soldSqft, 0.01)
        assertEquals(300.0, finalS2.availableSqft, 0.01)

        val audit = BackupManager(db).performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced && audit.issues.isEmpty())
    }
}
