package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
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
class CuttingCostDuplicateFixTest {

    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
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
        db.close()
    }

    private suspend fun seedTestBlock(blockNumber: String) {
        val block = RawBlockEntity(
            blockNumber = blockNumber,
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-20",
            supplierName = "Sohail",
            stoneColor = "Paradiso",
            vehicleNumber = "ABC-123",
            weightTons = 20.0,
            ratePerTon = 10000.0,
            purchaseCost = 200000.0,
            freightCost = 0.0,
            totalLandedCost = 200000.0,
            purchaseStatus = "FINALIZED"
        )
        db.inventoryDao().insertRawBlock(block)
    }

    @Test
    fun normalCuttingDispatchSetsCuttingCostOnce() = runBlocking {
        seedTestBlock("TEST-01")
        val record = repository.sendBlockForCutting(
            blockNumber = "TEST-01",
            cutterName = "Top Stone",
            dispatchDateString = "2026-11-20",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 10000.0
        )
        assertEquals(200000.0, record.totalCuttingCost, 0.001)

        val updatedBlock = db.inventoryDao().getRawBlock("TEST-01")!!
        assertEquals(200000.0, updatedBlock.cuttingCost, 0.001)
        assertEquals("PROCESSING", updatedBlock.cuttingStatus)
    }

    @Test
    fun duplicateDispatchTransactionPreventionDoesNotDoubleCount() = runBlocking {
        seedTestBlock("TEST-02")
        // 1. Normal dispatch (sets cuttingCost = 200,000)
        repository.sendBlockForCutting(
            blockNumber = "TEST-02",
            cutterName = "Top Stone",
            dispatchDateString = "2026-11-20",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 10000.0
        )
        val blockAfterDispatch = db.inventoryDao().getRawBlock("TEST-02")!!
        assertEquals(200000.0, blockAfterDispatch.cuttingCost, 0.001)

        // 2. Post a manual duplicate CUTTING_CHARGES transaction without TXN-CUT- prefix and same amount (200,000)
        val duplicateTxn = TransactionEntity(
            id = "TXN-MANUAL-DUP-02",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = "Top Stone",
            description = "Duplicate manual cutting charges",
            amount = 200000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            blockNumber = "TEST-02"
        )
        repository.recordTransaction(duplicateTxn)

        val blockAfterDup = db.inventoryDao().getRawBlock("TEST-02")!!
        assertEquals("Cutting cost must remain 200,000 and not double count to 400,000", 200000.0, blockAfterDup.cuttingCost, 0.001)
    }

    @Test
    fun legitimateAdditionalCuttingChargesAreAddedCorrectly() = runBlocking {
        seedTestBlock("TEST-03")
        // 1. Normal dispatch (sets cuttingCost = 200,000)
        repository.sendBlockForCutting(
            blockNumber = "TEST-03",
            cutterName = "Top Stone",
            dispatchDateString = "2026-11-20",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 10000.0
        )

        // 2. Post a legitimate additional cutting charge transaction (e.g. extra blade / polish charges of 35,000)
        val additionalTxn = TransactionEntity(
            id = "TXN-MANUAL-ADD-03",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = "Top Stone",
            description = "Extra polishing charges",
            amount = 35000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            blockNumber = "TEST-03"
        )
        repository.recordTransaction(additionalTxn)

        val blockAfterAdd = db.inventoryDao().getRawBlock("TEST-03")!!
        assertEquals("Cutting cost should be base 200,000 + 35,000 = 235,000", 235000.0, blockAfterAdd.cuttingCost, 0.001)
    }

    @Test
    fun separateManualCuttingChargesWithoutDispatchInitializeCorrectly() = runBlocking {
        seedTestBlock("TEST-04")
        // No sendBlockForCutting called, cuttingCost is initially 0.0
        val manualTxn = TransactionEntity(
            id = "TXN-MANUAL-ONLY-04",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = "Top Stone",
            description = "Manual cutting bill",
            amount = 150000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            blockNumber = "TEST-04"
        )
        repository.recordTransaction(manualTxn)

        val blockAfterManual = db.inventoryDao().getRawBlock("TEST-04")!!
        assertEquals("Cutting cost should be initialized to 150,000", 150000.0, blockAfterManual.cuttingCost, 0.001)
    }

    @Test
    fun editingManualCuttingChargeUsesDeltaWithoutDoubleCounting() = runBlocking {
        seedTestBlock("TEST-05")
        val manualTxn = TransactionEntity(
            id = "TXN-MANUAL-EDIT-05",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = "Top Stone",
            description = "Manual cutting bill",
            amount = 150000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            blockNumber = "TEST-05"
        )
        repository.recordTransaction(manualTxn)
        assertEquals(150000.0, db.inventoryDao().getRawBlock("TEST-05")!!.cuttingCost, 0.001)

        // Edit amount from 150,000 to 165,000
        repository.modifyTransaction(manualTxn.copy(amount = 165000.0))
        val blockAfterEdit = db.inventoryDao().getRawBlock("TEST-05")!!
        assertEquals("Editing manual cutting charge must update via delta to 165,000", 165000.0, blockAfterEdit.cuttingCost, 0.001)
    }

    @Test
    fun manualCuttingChargeAfterReversedDispatchSetsCuttingCostCleanly() = runBlocking {
        seedTestBlock("TEST-06")
        val record = repository.sendBlockForCutting(
            blockNumber = "TEST-06",
            cutterName = "Top Stone",
            dispatchDateString = "2026-11-20",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 10000.0
        )
        assertTrue(repository.reverseTransaction("TXN-${record.id}", "Reversed dispatch"))
        assertEquals(0.0, db.inventoryDao().getRawBlock("TEST-06")!!.cuttingCost, 0.001)

        // Re-enter standalone manual cutting charge of the exact same amount (200,000)
        val freshManualTxn = TransactionEntity(
            id = "TXN-MANUAL-FRESH-06",
            date = System.currentTimeMillis(),
            dateString = "2026-11-21",
            type = TransactionType.CUTTING_CHARGES.name,
            partyName = "Top Stone",
            description = "Fresh manual cutting charges",
            amount = 200000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            blockNumber = "TEST-06"
        )
        repository.recordTransaction(freshManualTxn)
        val blockAfterFresh = db.inventoryDao().getRawBlock("TEST-06")!!
        assertEquals(200000.0, blockAfterFresh.cuttingCost, 0.001)
    }
}
