package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.CuttingRecordEntity
import com.example.data.model.FinishedSlabEntity
import com.example.data.model.JournalEntryEntity
import com.example.data.model.JournalLineEntity
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.data.repository.TransactionStagingBundle
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import kotlin.math.abs

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class P0AccountingSafetyFixTest {

    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        backupManager = BackupManager(db)
        runBlocking {
            InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        }
    }

    @After
    fun teardown() {
        db.close()
    }

    private suspend fun assertAllJournalEntriesBalancedAndNonEmpty() {
        val entries = db.journalDao().getAllJournalEntriesSync()
        val lines = db.journalDao().getAllJournalLinesSync()
        val linesByEntry = lines.groupBy { it.journalEntryId }

        for (entry in entries) {
            val entryLines = linesByEntry[entry.id].orEmpty()
            assertTrue(
                "Journal entry ${entry.id} (txn=${entry.transactionId}) must have >= 2 lines, had ${entryLines.size}",
                entryLines.isNotEmpty()
            )
            val dr = entryLines.sumOf { it.debit }
            val cr = entryLines.sumOf { it.credit }
            assertEquals(
                "Journal entry ${entry.id} (txn=${entry.transactionId}) must be balanced (dr=$dr, cr=$cr)",
                dr,
                cr,
                0.01
            )
        }

        val totalDr = lines.sumOf { it.debit }
        val totalCr = lines.sumOf { it.credit }
        assertEquals("Global trial balance debits must equal credits", totalDr, totalCr, 0.01)
    }

    @Test
    fun pendingRatePurchaseWithZeroFreightReversalProducesBalancedLedgerAndRejectsRepeat() = runBlocking {
        val pendingZeroFreight = TransactionEntity(
            id = "TXN-PENDING-ZERO-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "Pending Rate Purchase BLK-ZERO-01 (Zero Freight)",
            amount = 0.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-ZERO-01",
            weightTons = 20.0,
            ratePerTon = 0.0,
            freightAmount = 0.0,
            paidAmount = 0.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingZeroFreight)

        assertNull(db.transactionDao().getTransactionById("TXN-FRT-BLK-ZERO-01"))
        assertEquals(0, db.journalDao().getAllJournalEntriesSync().size)

        // Reverse pending-rate purchase with zero freight
        val res1 = repository.reverseTransactionWithResult("TXN-PENDING-ZERO-01", "Order cancelled")
        assertTrue("Reversal should succeed: ${res1.message}", res1.success)

        // No empty or one-sided JE-REV-TXN-PENDING-ZERO-01 created
        assertNull(db.journalDao().getEntryByTxnId("REV-TXN-PENDING-ZERO-01"))
        assertTrue(db.journalDao().getLinesByEntryId("JE-REV-TXN-PENDING-ZERO-01").isEmpty())

        val block = db.inventoryDao().getRawBlock("BLK-ZERO-01")!!
        assertEquals("REVERSED", block.cuttingStatus)
        assertEquals("REVERSED", block.purchaseStatus)

        // Repeated reversal attempts must fail cleanly
        val res2 = repository.reverseTransactionWithResult("TXN-PENDING-ZERO-01", "Duplicate click")
        assertFalse(res2.success)
        val res3 = repository.reverseTransactionWithResult("REV-TXN-PENDING-ZERO-01", "Reverse audit")
        assertFalse(res3.success)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun pendingRatePurchaseWithLinkedFreightReversesCleanlyWithoutOneSidedFallbackOrDuplicateFreight() = runBlocking {
        val pendingWithFreight = TransactionEntity(
            id = "TXN-PENDING-FRT-02",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.PURCHASE.name,
            partyName = "Khuzdar Quarry",
            description = "Pending Rate Purchase BLK-FRT-02",
            amount = 35000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Black & Gold",
            blockNumber = "BLK-FRT-02",
            weightTons = 22.0,
            ratePerTon = 0.0,
            freightAmount = 35000.0,
            paidAmount = 35000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingWithFreight)

        // Verify linked TXN-FRT exists before reversal
        val origFrt = db.transactionDao().getTransactionById("TXN-FRT-BLK-FRT-02")
        assertNotNull(origFrt)
        assertFalse(origFrt!!.isReversed)

        // Reverse TXN-PENDING-FRT-02
        val res1 = repository.reverseTransactionWithResult("TXN-PENDING-FRT-02", "Wrong dispatch")
        assertTrue("Reversal must succeed: ${res1.message}", res1.success)

        // Parent pending purchase must NOT generate a one-sided JE-REV-TXN-PENDING-FRT-02
        assertNull(db.journalDao().getEntryByTxnId("REV-TXN-PENDING-FRT-02"))
        assertTrue(db.journalDao().getLinesByEntryId("JE-REV-TXN-PENDING-FRT-02").isEmpty())

        // Linked freight must be reversed ONCE with balanced entry
        val reversedFrt = db.transactionDao().getTransactionById("TXN-FRT-BLK-FRT-02")!!
        assertTrue(reversedFrt.isReversed)
        val revFrtAudit = db.transactionDao().getTransactionById("REV-TXN-FRT-BLK-FRT-02")
        assertNotNull(revFrtAudit)
        assertTrue(revFrtAudit!!.isReversed)

        val frtReversalCount = db.transactionDao().getAllTransactionsSync().count {
            it.reversalOfTxnId == "TXN-FRT-BLK-FRT-02" || it.id == "REV-TXN-FRT-BLK-FRT-02"
        }
        assertEquals(1, frtReversalCount)

        // Cash and Freight Expense net back to 0.0
        val allLines = db.journalDao().getAllJournalLinesSync()
        val cashNet = allLines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.debit - it.credit }
        val freightNet = allLines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }
        assertEquals(0.0, cashNet, 0.01)
        assertEquals(0.0, freightNet, 0.01)

        // Repeated reversal attempts on purchase OR freight fail safely
        assertFalse(repository.reverseTransactionWithResult("TXN-PENDING-FRT-02", "Retry").success)
        assertFalse(repository.reverseTransactionWithResult("TXN-FRT-BLK-FRT-02", "Retry freight").success)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun reversingFreightDirectlyFirstThenReversingPendingPurchaseDoesNotDuplicateFreightReversal() = runBlocking {
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-FRTFIRST-03",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.PURCHASE.name,
            partyName = "Loralai Quarry",
            description = "Pending Rate Purchase BLK-FRTFIRST-03",
            amount = 18000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Verona",
            blockNumber = "BLK-FRTFIRST-03",
            weightTons = 16.0,
            ratePerTon = 0.0,
            freightAmount = 18000.0,
            paidAmount = 18000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        // 1. Reverse freight directly first
        val frtRevRes = repository.reverseTransactionWithResult("TXN-FRT-BLK-FRTFIRST-03", "Driver cancelled")
        assertTrue(frtRevRes.success)

        // 2. Then reverse the parent pending-rate purchase
        val purRevRes = repository.reverseTransactionWithResult("TXN-PENDING-FRTFIRST-03", "Quarry order cancelled")
        assertTrue(purRevRes.success)

        // Confirm freight was reversed ONLY ONCE
        val allTxns = db.transactionDao().getAllTransactionsSync()
        assertEquals(1, allTxns.count { it.reversalOfTxnId == "TXN-FRT-BLK-FRTFIRST-03" })
        assertEquals(1, db.journalDao().getAllJournalEntriesSync().count { it.transactionId == "REV-TXN-FRT-BLK-FRTFIRST-03" })

        val cashNet = db.journalDao().getAllJournalLinesSync()
            .filter { it.accountId == "acc_cash_muhammad" }
            .sumOf { it.debit - it.credit }
        assertEquals(0.0, cashNet, 0.01)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun finalizedLaterPurchaseReversesPurchaseFinalizationAndFreightAtomicallyAndBalanced() = runBlocking {
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-FINLATER-04",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.PURCHASE.name,
            partyName = "Ziarat Quarry",
            description = "Pending Rate Purchase BLK-FINLATER-04",
            amount = 25000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-FINLATER-04",
            weightTons = 15.0,
            ratePerTon = 0.0,
            freightAmount = 25000.0,
            paidAmount = 25000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        // Finalize rate later -> converts TXN-PENDING-FINLATER-04 to FINALIZED_LATER and creates TXN-FIN-BLK-FINLATER-04
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-FINLATER-04", 14000.0))
        val updatedParent = db.transactionDao().getTransactionById("TXN-PENDING-FINLATER-04")!!
        assertEquals("FINALIZED_LATER", updatedParent.purchaseStatus)
        assertNotNull(db.transactionDao().getTransactionById("TXN-FIN-BLK-FINLATER-04"))

        val suppReportBeforeRev = repository.getLedgerReport("acc_supp_ziarat_quarry")
        assertEquals(0.0, suppReportBeforeRev.totalDebit, 0.01)
        assertEquals(210000.0, suppReportBeforeRev.totalCredit, 0.01)
        assertEquals(210000.0, suppReportBeforeRev.closingBalance, 0.01)

        // Reverse the FINALIZED_LATER purchase
        val revRes = repository.reverseTransactionWithResult("TXN-PENDING-FINLATER-04", "Duplicate purchase entry")
        assertTrue("Reversing FINALIZED_LATER purchase must succeed: ${revRes.message}", revRes.success)

        // Both TXN-FIN and TXN-FRT must be reversed once; parent has no one-sided fallback
        assertTrue(db.transactionDao().getTransactionById("TXN-PENDING-FINLATER-04")!!.isReversed)
        assertTrue(db.transactionDao().getTransactionById("TXN-FIN-BLK-FINLATER-04")!!.isReversed)
        assertTrue(db.transactionDao().getTransactionById("TXN-FRT-BLK-FINLATER-04")!!.isReversed)
        assertNull(db.journalDao().getEntryByTxnId("REV-TXN-PENDING-FINLATER-04"))

        val block = db.inventoryDao().getRawBlock("BLK-FINLATER-04")!!
        assertEquals("REVERSED", block.cuttingStatus)
        assertEquals("REVERSED", block.purchaseStatus)

        // Supplier ledger debit, credit, and closing balance after reversal
        val suppReportAfterRev = repository.getLedgerReport("acc_supp_ziarat_quarry")
        assertEquals(210000.0, suppReportAfterRev.totalDebit, 0.01)
        assertEquals(210000.0, suppReportAfterRev.totalCredit, 0.01)
        assertEquals(0.0, suppReportAfterRev.closingBalance, 0.01)

        // Repeated reversal attempts fail
        assertFalse(repository.reverseTransactionWithResult("TXN-PENDING-FINLATER-04", "Repeat 1").success)
        assertFalse(repository.reverseTransactionWithResult("TXN-FIN-BLK-FINLATER-04", "Repeat 2").success)
        assertFalse(repository.reverseTransactionWithResult("TXN-FRT-BLK-FINLATER-04", "Repeat 3").success)

        // Net balances across Raw Inventory, Supplier Payable, Freight Expense, Cash = 0.0
        val lines = db.journalDao().getAllJournalLinesSync()
        assertEquals(0.0, lines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }, 0.01)
        assertEquals(0.0, lines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }, 0.01)
        assertEquals(0.0, lines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.debit - it.credit }, 0.01)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun performIntegrityAuditDetectsEmptyJournalHeaderWithoutDeletingOrModifyingRecords() = runBlocking {
        // Seed a normal finalized purchase & PR005-like slab batch to simulate production records
        val pr005Purchase = TransactionEntity(
            id = "TXN-PR005-SIM",
            date = 1760500000000L,
            dateString = "2026-10-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "PR005 Block",
            amount = 200000.0,
            paymentMethod = "Credit",
            stoneColor = "Black & Gold",
            blockNumber = "PR005",
            weightTons = 20.0,
            ratePerTon = 10000.0,
            freightAmount = 0.0,
            paidAmount = 0.0,
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(pr005Purchase)
        val slab1 = FinishedSlabEntity(
            slabId = "SLB-PR005-1",
            blockNumber = "PR005",
            stoneColor = "Black & Gold",
            dateProduced = 1760600000000L,
            totalSqft = 374.83,
            soldSqft = 0.0,
            availableSqft = 374.83,
            costPerSqft = 368.61,
            sellingRatePerSqft = 600.0,
            status = "IN_STOCK",
            lengthInches = 90.0,
            widthInches = 24.0,
            quantityPieces = 25
        )
        db.inventoryDao().insertFinishedSlab(slab1)

        // Insert a historical pending-rate transaction and an empty journal header (0 lines)
        val emptyHeaderTxn = TransactionEntity(
            id = "TXN-PENDING-923976-369",
            date = 1760550000000L,
            dateString = "2026-10-16",
            type = TransactionType.PURCHASE.name,
            partyName = "Sibi Quarry",
            description = "Pending Rate Block BLK-EMPTY-JE",
            amount = 0.0,
            paymentMethod = "Cash",
            stoneColor = "Verona",
            blockNumber = "BLK-EMPTY-JE",
            weightTons = 15.0,
            ratePerTon = 0.0,
            freightAmount = 0.0,
            paidAmount = 0.0,
            purchaseStatus = "PENDING_RATE"
        )
        db.transactionDao().insertTransaction(emptyHeaderTxn)
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-EMPTY-JE",
                purchaseDate = 1760550000000L,
                purchaseDateString = "2026-10-16",
                supplierName = "Sibi Quarry",
                stoneColor = "Verona",
                vehicleNumber = "",
                weightTons = 15.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 0.0,
                totalLandedCost = 0.0,
                cuttingStatus = "RAW",
                purchaseStatus = "PENDING_RATE"
            )
        )
        val emptyHeader = JournalEntryEntity(
            id = "JE-TXN-PENDING-923976-369",
            transactionId = "TXN-PENDING-923976-369",
            date = 1760550000000L,
            reference = "TXN-PENDING-923976-369",
            description = "Empty legacy journal header"
        )
        db.journalDao().insertJournalEntry(emptyHeader)

        // Run integrity audit -> must report the empty JE ID and transaction ID as an error
        val audit = backupManager.performIntegrityAudit()
        assertFalse("Integrity audit must NOT pass when zero-line JE header exists", audit.isBalanced)
        assertTrue(
            "Issues must contain JE ID and transactionId, got: ${audit.issues}",
            audit.issues.any {
                it.contains("JE-TXN-PENDING-923976-369") &&
                    it.contains("TXN-PENDING-923976-369") &&
                    it.contains("zero journal lines", ignoreCase = true)
            }
        )

        // Confirm audit did NOT delete or modify the empty header or PR005 slab
        assertNotNull(db.journalDao().getEntryByTxnId("TXN-PENDING-923976-369"))
        assertEquals(374.83, db.inventoryDao().getFinishedSlab("SLB-PR005-1")!!.totalSqft, 0.001)

        // Confirm ReversalReconciler does NOT delete empty journal header or alter PR005 slab
        repository.reconcileHistoricalReversals()
        assertNotNull(
            "Reconciler must never delete empty journal headers",
            db.journalDao().getEntryByTxnId("TXN-PENDING-923976-369")
        )
        assertEquals(
            "Reconciler must never alter PR005 slabs",
            374.83,
            db.inventoryDao().getFinishedSlab("SLB-PR005-1")!!.totalSqft,
            0.001
        )
    }

    @Test
    fun reconcilerPreventsDuplicateAndUnbalancedHistoricalReversalEntries() = runBlocking {
        // Case 1: Reversed purchase + unreversed freight that ALREADY has a REV-TXN-FRT-* record -> must NOT duplicate
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PUR-DUP-01",
                date = 1760500000000L,
                dateString = "2026-10-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Quarry A",
                description = "Reversed purchase DUP-01",
                amount = 10000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = "BLK-DUP-01",
                weightTons = 12.0,
                freightAmount = 10000.0,
                isReversed = true,
                purchaseStatus = "REVERSED"
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-DUP-01",
                purchaseDate = 1760500000000L,
                purchaseDateString = "2026-10-15",
                supplierName = "Quarry A",
                stoneColor = "Black",
                vehicleNumber = "",
                weightTons = 12.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 10000.0,
                totalLandedCost = 10000.0,
                cuttingStatus = "REVERSED",
                purchaseStatus = "REVERSED"
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-FRT-BLK-DUP-01",
                date = 1760500000000L,
                dateString = "2026-10-15",
                type = TransactionType.FREIGHT.name,
                partyName = "Quarry A",
                description = "Freight DUP-01",
                amount = 10000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = "BLK-DUP-01",
                parentInvoiceId = "TXN-PUR-DUP-01",
                isReversed = false // Stale flag even though custom reversal already exists
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-CUSTOM-REV-FRT",
                date = 1760510000000L,
                dateString = "2026-10-15",
                type = TransactionType.FREIGHT.name,
                partyName = "Quarry A",
                description = "Existing reversal of freight",
                amount = 10000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = "BLK-DUP-01",
                reversalOfTxnId = "TXN-FRT-BLK-DUP-01",
                isReversed = true
            )
        )

        // Case 2: Reversed purchase + unreversed freight whose JE lines are corrupted/unbalanced -> reconciler must NOT create unbalanced reversal JE
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PUR-UNBAL-02",
                date = 1760500000000L,
                dateString = "2026-10-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Quarry B",
                description = "Reversed purchase UNBAL-02",
                amount = 12000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = "BLK-UNBAL-02",
                weightTons = 14.0,
                freightAmount = 12000.0,
                isReversed = true,
                purchaseStatus = "REVERSED"
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-UNBAL-02",
                purchaseDate = 1760500000000L,
                purchaseDateString = "2026-10-15",
                supplierName = "Quarry B",
                stoneColor = "White",
                vehicleNumber = "",
                weightTons = 14.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 12000.0,
                totalLandedCost = 12000.0,
                cuttingStatus = "REVERSED",
                purchaseStatus = "REVERSED"
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-FRT-BLK-UNBAL-02",
                date = 1760500000000L,
                dateString = "2026-10-15",
                type = TransactionType.FREIGHT.name,
                partyName = "Quarry B",
                description = "Corrupt unbalanced freight",
                amount = 12000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                blockNumber = "BLK-UNBAL-02",
                parentInvoiceId = "TXN-PUR-UNBAL-02",
                isReversed = false
            )
        )
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = "JE-TXN-FRT-BLK-UNBAL-02",
                transactionId = "TXN-FRT-BLK-UNBAL-02",
                date = 1760500000000L,
                reference = "TXN-FRT-BLK-UNBAL-02",
                description = "Unbalanced legacy freight"
            )
        )
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = "JE-TXN-FRT-BLK-UNBAL-02",
                    accountId = "acc_exp_freight",
                    accountName = "Freight & Transportation Expense",
                    debit = 12000.0,
                    credit = 0.0,
                    description = "One-sided freight line"
                )
            )
        )

        val summary1 = repository.reconcileHistoricalReversals()
        val summary2 = repository.reconcileHistoricalReversals()

        // Confirm Case 1 fixed stale flag WITHOUT creating a second reversal transaction
        assertTrue(db.transactionDao().getTransactionById("TXN-FRT-BLK-DUP-01")!!.isReversed)
        assertNull(db.transactionDao().getTransactionById("REV-TXN-FRT-BLK-DUP-01"))
        assertEquals(1, db.transactionDao().getAllTransactionsSync().count { it.reversalOfTxnId == "TXN-FRT-BLK-DUP-01" })

        // Confirm Case 2 refused to create an unbalanced JE-REV-TXN-FRT-BLK-UNBAL-02
        assertNull(db.journalDao().getEntryByTxnId("REV-TXN-FRT-BLK-UNBAL-02"))
        assertTrue(db.journalDao().getLinesByEntryId("JE-REV-TXN-FRT-BLK-UNBAL-02").isEmpty())
        assertTrue(summary1.repairDetails.any { it.contains("TXN-FRT-BLK-UNBAL-02") && it.contains("unbalanced", ignoreCase = true) })

        // Confirm idempotent second run didn't duplicate anything
        assertEquals(0, summary2.repairedBlocksCount)
        assertEquals(0, summary2.repairedFreightTxnsCount)
        assertEquals(0, summary2.repairedRevFlagsCount)
    }

    @Test
    fun reverseTransactionWithResultRejectsCorruptUnbalancedJournalWithoutMutatingTransaction() = runBlocking {
        val corruptTxn = TransactionEntity(
            id = "TXN-CORRUPT-UNBAL",
            date = System.currentTimeMillis(),
            dateString = "2026-11-20",
            type = TransactionType.OTHER_EXPENSE.name,
            partyName = "Misc",
            description = "Unbalanced legacy txn",
            amount = 5000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad"
        )
        db.transactionDao().insertTransaction(corruptTxn)
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = "JE-TXN-CORRUPT-UNBAL",
                transactionId = "TXN-CORRUPT-UNBAL",
                date = System.currentTimeMillis(),
                reference = "TXN-CORRUPT-UNBAL",
                description = "Unbalanced"
            )
        )
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = "JE-TXN-CORRUPT-UNBAL",
                    accountId = "acc_cash_muhammad",
                    accountName = "Muhammad Account",
                    debit = 0.0,
                    credit = 5000.0,
                    description = "Missing debit side"
                )
            )
        )

        val preCorruptTxnCount = db.transactionDao().getAllTransactionsSync().size
        val preCorruptJeCount = db.journalDao().getAllJournalEntriesSync().size
        val preCorruptJlCount = db.journalDao().getAllJournalLinesSync().size

        val result = repository.reverseTransactionWithResult("TXN-CORRUPT-UNBAL", "Attempt reversal")
        assertFalse(result.success)
        assertFalse(db.transactionDao().getTransactionById("TXN-CORRUPT-UNBAL")!!.isReversed)
        assertNull(db.transactionDao().getTransactionById("REV-TXN-CORRUPT-UNBAL"))
        assertNull(db.journalDao().getEntryByTxnId("REV-TXN-CORRUPT-UNBAL"))
        assertEquals(preCorruptTxnCount, db.transactionDao().getAllTransactionsSync().size)
        assertEquals(preCorruptJeCount, db.journalDao().getAllJournalEntriesSync().size)
        assertEquals(preCorruptJlCount, db.journalDao().getAllJournalLinesSync().size)
    }

    @Test
    fun unbalancedLinkedFreightReversalRejectsWithoutMutatingFreightOrParentPurchase() = runBlocking {
        val pendingTxn = TransactionEntity(
            id = "TXN-PENDING-UNBAL-FRT",
            date = System.currentTimeMillis(),
            dateString = "2026-11-21",
            type = TransactionType.PURCHASE.name,
            partyName = "Quetta Quarry",
            description = "Pending Rate Purchase BLK-UNBAL-FRT",
            amount = 20000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Ziyarat White",
            blockNumber = "BLK-UNBAL-FRT",
            weightTons = 18.0,
            ratePerTon = 0.0,
            freightAmount = 20000.0,
            paidAmount = 20000.0,
            purchaseStatus = "PENDING_RATE"
        )
        repository.recordTransaction(pendingTxn)

        val linkedFreightId = "TXN-FRT-BLK-UNBAL-FRT"
        assertNotNull(db.transactionDao().getTransactionById(linkedFreightId))

        // Corrupt the linked freight journal so it has an unbalanced 1-sided line
        db.journalDao().deleteLinesByEntryId("JE-$linkedFreightId")
        db.journalDao().insertJournalLines(
            listOf(
                JournalLineEntity(
                    journalEntryId = "JE-$linkedFreightId",
                    accountId = "acc_exp_freight",
                    accountName = "Freight & Transportation Expense",
                    debit = 20000.0,
                    credit = 0.0,
                    description = "Corrupted one-sided freight line"
                )
            )
        )

        val preTxnCount = db.transactionDao().getAllTransactionsSync().size
        val preJeCount = db.journalDao().getAllJournalEntriesSync().size
        val preJlCount = db.journalDao().getAllJournalLinesSync().size

        // 1. Direct reversal of unbalanced freight must fail and leave freight & parent unchanged
        val directResult = repository.reverseTransactionWithResult(linkedFreightId, "Cancel corrupt freight")
        assertFalse("Direct unbalanced freight reversal must be rejected", directResult.success)
        val frtAfterDirect = db.transactionDao().getTransactionById(linkedFreightId)!!
        assertFalse(frtAfterDirect.isReversed)
        assertEquals(20000.0, frtAfterDirect.amount, 0.01)
        assertNull(db.transactionDao().getTransactionById("REV-$linkedFreightId"))
        assertNull(db.journalDao().getEntryByTxnId("REV-$linkedFreightId"))
        assertEquals(preTxnCount, db.transactionDao().getAllTransactionsSync().size)
        assertEquals(preJeCount, db.journalDao().getAllJournalEntriesSync().size)
        assertEquals(preJlCount, db.journalDao().getAllJournalLinesSync().size)

        // 2. Reversing parent pending-rate purchase must ALSO reject before mutating parent, freight, or block
        val parentResult = repository.reverseTransactionWithResult("TXN-PENDING-UNBAL-FRT", "Cancel purchase")
        assertFalse("Parent purchase reversal with unbalanced linked freight must be rejected", parentResult.success)

        val parentAfter = db.transactionDao().getTransactionById("TXN-PENDING-UNBAL-FRT")!!
        val frtAfterParent = db.transactionDao().getTransactionById(linkedFreightId)!!
        val blockAfter = db.inventoryDao().getRawBlock("BLK-UNBAL-FRT")!!
        assertFalse(parentAfter.isReversed)
        assertFalse(frtAfterParent.isReversed)
        assertEquals("RAW", blockAfter.cuttingStatus)
        assertEquals("PENDING_RATE", blockAfter.purchaseStatus)
        assertEquals(20000.0, blockAfter.freightCost, 0.01)
        assertNull(db.transactionDao().getTransactionById("REV-TXN-PENDING-UNBAL-FRT"))
        assertNull(db.transactionDao().getTransactionById("REV-$linkedFreightId"))
        assertEquals(preTxnCount, db.transactionDao().getAllTransactionsSync().size)
        assertEquals(preJeCount, db.journalDao().getAllJournalEntriesSync().size)
        assertEquals(preJlCount, db.journalDao().getAllJournalLinesSync().size)
    }

    @Test
    fun pendingRatePurchaseWithExistingEmptyJournalHeaderReversesSafelyAndPreservesHeader() = runBlocking {
        val txnId = "TXN-PENDING-EMPTY-HDR"
        val blockNum = "BLK-EMPTY-HDR"
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = txnId,
                date = 1760550000000L,
                dateString = "2026-10-16",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "Legacy pending rate purchase with empty JE header",
                amount = 0.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Verona",
                blockNumber = blockNum,
                weightTons = 14.0,
                ratePerTon = 0.0,
                freightAmount = 0.0,
                paidAmount = 0.0,
                purchaseStatus = "PENDING_RATE"
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = blockNum,
                purchaseDate = 1760550000000L,
                purchaseDateString = "2026-10-16",
                supplierName = "Sibi Quarry",
                stoneColor = "Verona",
                vehicleNumber = "",
                weightTons = 14.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 0.0,
                totalLandedCost = 0.0,
                cuttingStatus = "RAW",
                purchaseStatus = "PENDING_RATE"
            )
        )
        db.journalDao().insertJournalEntry(
            JournalEntryEntity(
                id = "JE-$txnId",
                transactionId = txnId,
                date = 1760550000000L,
                reference = txnId,
                description = "Legacy empty journal header"
            )
        )

        val result = repository.reverseTransactionWithResult(txnId, "Cancel legacy pending purchase")
        assertTrue("Reversal should succeed: ${result.message}", result.success)

        // Original empty header must NOT be deleted; no empty/one-sided reversal JE may be created
        assertNotNull(db.journalDao().getEntryById("JE-$txnId"))
        assertNull(db.journalDao().getEntryById("JE-REV-$txnId"))
        assertNull(db.journalDao().getEntryByTxnId("REV-$txnId"))

        // Transaction and block are cleanly reversed
        assertTrue(db.transactionDao().getTransactionById(txnId)!!.isReversed)
        assertNotNull(db.transactionDao().getTransactionById("REV-$txnId"))
        val block = db.inventoryDao().getRawBlock(blockNum)!!
        assertEquals("REVERSED", block.cuttingStatus)
        assertEquals("REVERSED", block.purchaseStatus)

        // Audit still flags the preserved legacy empty header without crashing or auto-deleting it
        val audit = backupManager.performIntegrityAudit()
        assertFalse(audit.isBalanced)
        assertTrue(
            audit.issues.any { it.contains("JE-$txnId") && it.contains(txnId) && it.contains("zero journal lines", ignoreCase = true) }
        )
        assertEquals(0.0, audit.delta, 0.01)
    }

    @Test
    fun standardFinalizedPurchaseReversalCreatesBalancedOffsettingJournalAndRevertsInventory() = runBlocking {
        val blk = RawBlockEntity(
            blockNumber = "BLK-STD-PUR-01",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-21",
            supplierName = "Chagai Mines",
            stoneColor = "Golden Onyx",
            vehicleNumber = "QTA-555",
            weightTons = 15.0,
            ratePerTon = 12000.0,
            purchaseCost = 180000.0,
            freightCost = 15000.0,
            totalLandedCost = 195000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "FINALIZED"
        )
        val purchaseTxn = TransactionEntity(
            id = "TXN-PUR-STD-01",
            date = System.currentTimeMillis(),
            dateString = "2026-11-21",
            type = TransactionType.PURCHASE.name,
            partyName = "Chagai Mines",
            description = "Standard finalized purchase BLK-STD-PUR-01",
            amount = 195000.0,
            paymentMethod = "Cash + Credit",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Golden Onyx",
            blockNumber = "BLK-STD-PUR-01",
            vehicleNumber = "QTA-555",
            weightTons = 15.0,
            ratePerTon = 12000.0,
            freightAmount = 15000.0,
            paidAmount = 50000.0,
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(
            txn = purchaseTxn,
            staging = TransactionStagingBundle(stagedBlocks = listOf(blk))
        )

        val supplierLedgerBefore = repository.getLedgerReport("acc_supp_chagai_mines")
        assertEquals(0.0, supplierLedgerBefore.totalDebit, 0.01)
        assertEquals(145000.0, supplierLedgerBefore.totalCredit, 0.01)
        assertEquals(145000.0, supplierLedgerBefore.closingBalance, 0.01)

        val revResult = repository.reverseTransactionWithResult("TXN-PUR-STD-01", "Wrong block delivered")
        assertTrue("Standard finalized purchase reversal must succeed: ${revResult.message}", revResult.success)

        val revEntry = db.journalDao().getEntryById("JE-REV-TXN-PUR-STD-01")
        assertNotNull("Standard reversal must create JE-REV-TXN-PUR-STD-01", revEntry)
        val revLines = db.journalDao().getLinesByEntryId("JE-REV-TXN-PUR-STD-01")
        assertTrue("Reversal journal must contain >= 2 lines", revLines.size >= 2)
        assertEquals(195000.0, revLines.sumOf { it.debit }, 0.01)
        assertEquals(195000.0, revLines.sumOf { it.credit }, 0.01)

        // Supplier ledger debit, credit, and closing balance after reversal
        val supplierLedgerAfter = repository.getLedgerReport("acc_supp_chagai_mines")
        assertEquals(145000.0, supplierLedgerAfter.totalDebit, 0.01)
        assertEquals(145000.0, supplierLedgerAfter.totalCredit, 0.01)
        assertEquals(0.0, supplierLedgerAfter.closingBalance, 0.01)

        // Raw Block Inventory and Cash net back to zero
        val allLines = db.journalDao().getAllJournalLinesSync()
        assertEquals(0.0, allLines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }, 0.01)
        assertEquals(0.0, allLines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.debit - it.credit }, 0.01)

        val blockAfter = db.inventoryDao().getRawBlock("BLK-STD-PUR-01")!!
        assertEquals("REVERSED", blockAfter.cuttingStatus)
        assertEquals("REVERSED", blockAfter.purchaseStatus)

        // Repeat reversal is blocked
        assertFalse(repository.reverseTransactionWithResult("TXN-PUR-STD-01", "Repeat").success)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun finalizationReversalFollowedByParentPurchaseReversalSeparatesAllocTxnIdAndKeepsBalancedLedger() = runBlocking {
        // Part 1: Direct sequential flow: Pending-Rate Purchase -> Finalize -> Reverse TXN-FIN -> Reverse Parent TXN-PENDING
        val blkNum = "BLK-FIN-SEQ-01"
        val pendingId = "TXN-PENDING-SEQ-01"
        repository.recordTransaction(
            TransactionEntity(
                id = pendingId,
                date = System.currentTimeMillis(),
                dateString = "2026-11-21",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "Pending Rate Purchase $blkNum",
                amount = 18000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black & Gold",
                blockNumber = blkNum,
                weightTons = 12.0,
                ratePerTon = 0.0,
                freightAmount = 18000.0,
                paidAmount = 18000.0,
                purchaseStatus = "PENDING_RATE"
            )
        )

        assertTrue(repository.finalizeBlockPurchaseRate(blkNum, 10000.0))
        val finTxnId = "TXN-FIN-$blkNum"
        assertEquals("JE-$finTxnId", db.journalDao().getEntryByTxnId(finTxnId)?.id)

        // Reverse TXN-FIN-* first (Case B) -> reverts block and parent purchase back to PENDING_RATE
        val finRevRes = repository.reverseTransactionWithResult(finTxnId, "Quoted wrong rate")
        assertTrue("Finalization reversal must succeed: ${finRevRes.message}", finRevRes.success)
        assertEquals("PENDING_RATE", db.transactionDao().getTransactionById(pendingId)!!.purchaseStatus)
        assertEquals("PENDING_RATE", db.inventoryDao().getRawBlock(blkNum)!!.purchaseStatus)

        // Now reverse parent purchase (Case C) -> reverses parent + freight once, does NOT duplicate TXN-FIN-* reversal
        val parentRevRes = repository.reverseTransactionWithResult(pendingId, "Cancel order after finalization reversal")
        assertTrue("Parent purchase reversal after finalization reversal must succeed: ${parentRevRes.message}", parentRevRes.success)

        assertTrue(db.transactionDao().getTransactionById(pendingId)!!.isReversed)
        assertTrue(db.transactionDao().getTransactionById("TXN-FRT-$blkNum")!!.isReversed)
        assertEquals(1, db.transactionDao().getAllTransactionsSync().count { it.reversalOfTxnId == finTxnId })
        assertEquals(1, db.transactionDao().getAllTransactionsSync().count { it.reversalOfTxnId == "TXN-FRT-$blkNum" })
        assertNull(db.journalDao().getEntryById("JE-REV-$pendingId"))

        val seqLines = db.journalDao().getAllJournalLinesSync()
        assertEquals(0.0, seqLines.filter { it.accountId == "acc_inv_raw_blocks" }.sumOf { it.debit - it.credit }, 0.01)
        assertEquals(0.0, seqLines.filter { it.accountId == "acc_cash_muhammad" }.sumOf { it.debit - it.credit }, 0.01)
        assertEquals(0.0, seqLines.filter { it.accountId == "acc_exp_freight" }.sumOf { it.debit - it.credit }, 0.01)

        // Part 2: Cut block + rate finalization (creates BOTH JE-TXN-FIN-* and JE-FIN-ALLOC-*) -> verify distinct transactionIds & deterministic lookup
        val allocBlk = "BLK-FIN-ALLOC-02"
        val allocPendingId = "TXN-PENDING-ALLOC-02"
        repository.recordTransaction(
            TransactionEntity(
                id = allocPendingId,
                date = System.currentTimeMillis(),
                dateString = "2026-11-21",
                type = TransactionType.PURCHASE.name,
                partyName = "Sibi Quarry",
                description = "Pending Rate Purchase $allocBlk",
                amount = 12000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Black & Gold",
                blockNumber = allocBlk,
                weightTons = 10.0,
                ratePerTon = 0.0,
                freightAmount = 12000.0,
                paidAmount = 12000.0,
                purchaseStatus = "PENDING_RATE"
            )
        )
        repository.sendBlockForCutting(
            blockNumber = allocBlk,
            cutterName = "Al-Madina Saw",
            dispatchDateString = "2026-11-21",
            dispatchWeightTons = 10.0,
            cuttingRatePerTon = 5000.0,
            paidNowAmount = 0.0
        )
        repository.completeCutting(
            blockNumber = allocBlk,
            completionDateString = "2026-11-21",
            producedSlabs = listOf(
                ProducedSlabEntryInput(
                    slabId = "SLB-ALLOC-02",
                    stoneColor = "Black & Gold",
                    lengthInches = 90.0,
                    widthInches = 24.0,
                    quantityPieces = 10,
                    directSqft = 150.0,
                    estimatedSellingRate = 700.0
                )
            ),
            wastageTons = 1.0,
            wastageSqft = 5.0
        )

        val preFinSlab = db.inventoryDao().getFinishedSlab("SLB-ALLOC-02")!!
        val preFinSlabCostPerSqft = preFinSlab.costPerSqft
        val preFinFinishedInv = repository.getLedgerReport("acc_inv_finished_slabs")
        assertEquals(50000.0 / 150.0, preFinSlabCostPerSqft, 0.01)
        assertEquals(50000.0, preFinFinishedInv.closingBalance, 0.01)

        assertTrue(repository.finalizeBlockPurchaseRate(allocBlk, 10000.0))
        val allocFinTxnId = "TXN-FIN-$allocBlk"
        assertNotNull(db.journalDao().getEntryById("JE-$allocFinTxnId"))
        assertNotNull(db.journalDao().getEntryById("JE-FIN-ALLOC-$allocBlk"))
        assertEquals("JE-$allocFinTxnId", db.journalDao().getEntryByTxnId(allocFinTxnId)?.id)

        val postFinSlab = db.inventoryDao().getFinishedSlab("SLB-ALLOC-02")!!
        val postFinFinishedInv = repository.getLedgerReport("acc_inv_finished_slabs")
        assertEquals(150000.0 / 150.0, postFinSlab.costPerSqft, 0.01)
        assertEquals(150000.0, postFinFinishedInv.closingBalance, 0.01)

        val allocFinRevRes = repository.reverseTransactionWithResult(allocFinTxnId, "Quoted wrong rate")
        assertTrue("Finalization reversal on cut block must succeed: ${allocFinRevRes.message}", allocFinRevRes.success)

        val revFinJe = db.journalDao().getEntryById("JE-REV-$allocFinTxnId")
        val revAllocJe = db.journalDao().getEntryById("JE-REV-ALLOC-$allocBlk")
        assertNotNull(revFinJe)
        assertNotNull(revAllocJe)
        assertEquals("REV-$allocFinTxnId", revFinJe!!.transactionId)
        assertEquals("REV-FIN-ALLOC-$allocBlk", revAllocJe!!.transactionId)
        assertFalse(
            "JE-REV-TXN-FIN-* and JE-REV-ALLOC-* must NOT share the same transactionId",
            revFinJe.transactionId == revAllocJe.transactionId
        )
        assertEquals("JE-REV-$allocFinTxnId", db.journalDao().getEntryByTxnId("REV-$allocFinTxnId")?.id)

        // Finished slab cost and finished inventory account revert cleanly after finalization reversal
        val postRevSlab = db.inventoryDao().getFinishedSlab("SLB-ALLOC-02")!!
        val postRevFinishedInv = repository.getLedgerReport("acc_inv_finished_slabs")
        assertEquals(preFinSlabCostPerSqft, postRevSlab.costPerSqft, 0.01)
        assertEquals(50000.0, postRevFinishedInv.closingBalance, 0.01)
        assertEquals(postFinFinishedInv.totalDebit, postRevFinishedInv.totalDebit, 0.01)
        assertEquals(preFinFinishedInv.totalCredit + 100000.0, postRevFinishedInv.totalCredit, 0.01)

        assertAllJournalEntriesBalancedAndNonEmpty()
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }
}
