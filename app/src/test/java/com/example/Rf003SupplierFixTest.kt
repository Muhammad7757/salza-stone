package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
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
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Rf003SupplierFixTest {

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

    private fun loadProductionBackupJson(): String {
        val backupFile = File("public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
            .takeIf { it.exists() }
            ?: File("/app/applet/public/assets/aistudio/SalZaStone_Backup_20261122_170320_76723845.json")
        assertTrue("Production backup JSON should exist", backupFile.exists())
        return backupFile.readText()
    }

    @Test
    fun rf003ProductionBackupCorrectionUpdatesOnlySupplierAndPurchaseDateWithRecoverableBackupAndAuditLog() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val restoreResult = backupManager.restoreBackupFromJson(loadProductionBackupJson())
        assertTrue("Backup restore should succeed: ${restoreResult.exceptionOrNull()}", restoreResult.isSuccess)

        // Run startup reconciler first (matches SalzaViewModel startup sequence)
        repository.reconcileHistoricalReversals()

        // Verify pre-fix production state for RF003
        val preRf003 = db.inventoryDao().getRawBlock("RF003")!!
        assertEquals("Sohail", preRf003.supplierName)
        assertEquals(1794682800000L, preRf003.purchaseDate)
        assertEquals("2026-11-15", preRf003.purchaseDateString)
        assertEquals(321850.0, preRf003.cuttingCost, 0.001)
        assertEquals("PROCESSING", preRf003.cuttingStatus)
        assertEquals(32.185, preRf003.weightTons, 0.0001)
        assertEquals(67126.0, preRf003.freightCost, 0.001)
        assertEquals(67126.0, preRf003.totalLandedCost, 0.001)

        val activeTxn = db.transactionDao().getTransactionById("TXN-PENDING-698499-706")!!
        assertFalse(activeTxn.isReversed)
        assertEquals("Aimal khan", activeTxn.partyName)
        assertEquals("2026-11-16", activeTxn.dateString)

        val originalTxn = db.transactionDao().getTransactionById("TXN-PENDING-238296-808")!!
        assertTrue(originalTxn.isReversed)
        assertEquals("Sohail", originalTxn.partyName)

        // Snapshots of all other records to verify zero collateral mutation
        val preOtherBlocks = db.inventoryDao().getAllRawBlocksSync().filter { it.blockNumber != "RF003" && it.blockNumber != "GR001" }
        val preTransactions = db.transactionDao().getAllTransactionsSync()
        val preJournalEntries = db.journalDao().getAllJournalEntriesSync()
        val preJournalLines = db.journalDao().getAllJournalLinesSync()
        val preCuttingRecords = db.inventoryDao().getAllCuttingRecordsSync()
        val preFinishedSlabs = db.inventoryDao().getAllFinishedSlabsSync()
        val preAccounts = db.accountDao().getAllAccountsSync()

        // Execute approved fix with recoverable backup
        val summary1 = repository.applyApprovedProductionDataFixes(context)
        assertTrue("RF003 fix should succeed: ${summary1.rf003VerificationMessage}", summary1.rf003SupplierCorrected)
        assertEquals("Sohail", summary1.rf003OldSupplierName)
        assertEquals("Aimal khan", summary1.rf003NewSupplierName)
        assertEquals(1794682800000L, summary1.rf003OldPurchaseDate)
        assertEquals(1794769200000L, summary1.rf003NewPurchaseDate)
        assertEquals("2026-11-15", summary1.rf003OldPurchaseDateString)
        assertEquals("2026-11-16", summary1.rf003NewPurchaseDateString)

        // Verify pre-fix recoverable backup contains pre-mutation RF003 state ("Sohail")
        assertNotNull(summary1.rf003BackupFilePath)
        val preFixBackupFile = File(summary1.rf003BackupFilePath!!)
        assertTrue(preFixBackupFile.exists())
        val backupJson = JSONObject(preFixBackupFile.readText())
        val backupBlocks = backupJson.getJSONArray("raw_blocks")
        var foundPreFixSohail = false
        for (i in 0 until backupBlocks.length()) {
            val obj = backupBlocks.getJSONObject(i)
            if (obj.getString("blockNumber") == "RF003") {
                assertEquals("Sohail", obj.getString("supplierName"))
                assertEquals("2026-11-15", obj.getString("purchaseDateString"))
                foundPreFixSohail = true
            }
        }
        assertTrue("Recoverable pre-fix backup must preserve pre-correction RF003", foundPreFixSohail)

        // Verify ONLY supplierName, purchaseDate, purchaseDateString changed on RF003
        val postRf003 = db.inventoryDao().getRawBlock("RF003")!!
        assertEquals(
            preRf003.copy(
                supplierName = "Aimal khan",
                purchaseDate = 1794769200000L,
                purchaseDateString = "2026-11-16"
            ),
            postRf003
        )
        assertEquals(321850.0, postRf003.cuttingCost, 0.001)
        assertEquals("PROCESSING", postRf003.cuttingStatus)
        assertEquals(32.185, postRf003.weightTons, 0.0001)
        assertEquals(67126.0, postRf003.freightCost, 0.001)
        assertEquals(67126.0, postRf003.totalLandedCost, 0.001)

        // Verify zero collateral mutations across unrelated production records
        assertEquals(preOtherBlocks, db.inventoryDao().getAllRawBlocksSync().filter { it.blockNumber != "RF003" && it.blockNumber != "GR001" })
        assertEquals(preTransactions, db.transactionDao().getAllTransactionsSync())
        assertEquals(preJournalEntries, db.journalDao().getAllJournalEntriesSync())
        assertEquals(preJournalLines, db.journalDao().getAllJournalLinesSync())
        assertEquals(preCuttingRecords, db.inventoryDao().getAllCuttingRecordsSync())
        assertEquals(preFinishedSlabs, db.inventoryDao().getAllFinishedSlabsSync())
        assertEquals(preAccounts, db.accountDao().getAllAccountsSync())

        // Verify global debit == credit and accounting integrity
        val audit = backupManager.performIntegrityAudit()
        assertTrue("Integrity audit must pass with zero issues: ${audit.issues}", audit.isBalanced)
        assertEquals(0.0, audit.delta, 0.001)

        // Verify audit log recorded with old & new values
        val rf003Logs = db.auditDao().getAllLogsUnboundedSync().filter { it.action == "RF003_SUPPLIER_DATE_CORRECTED" }
        assertEquals(1, rf003Logs.size)
        assertTrue(rf003Logs.first().details.contains("Sohail"))
        assertTrue(rf003Logs.first().details.contains("Aimal khan"))
        assertTrue(rf003Logs.first().details.contains("2026-11-15"))
        assertTrue(rf003Logs.first().details.contains("2026-11-16"))
        assertTrue(rf003Logs.first().details.contains("321,850.00"))

        // Verify idempotency on second run
        val summary2 = repository.applyApprovedProductionDataFixes(context)
        assertFalse(summary2.rf003SupplierCorrected)
        assertEquals(1, db.auditDao().getAllLogsUnboundedSync().count { it.action == "RF003_SUPPLIER_DATE_CORRECTED" })
    }

    @Test
    fun rf003CorrectionAbortsSafelyWhenAnyVerificationFails() = runBlocking {
        // Case A: Active purchase marked reversed -> MUST abort
        assertTrue(backupManager.restoreBackupFromJson(loadProductionBackupJson()).isSuccess)
        val active = db.transactionDao().getTransactionById("TXN-PENDING-698499-706")!!
        db.transactionDao().updateTransaction(active.copy(isReversed = true))

        val summaryA = repository.applyApprovedProductionDataFixes()
        assertFalse(summaryA.rf003SupplierCorrected)
        assertEquals("Sohail", db.inventoryDao().getRawBlock("RF003")!!.supplierName)
        assertEquals("2026-11-15", db.inventoryDao().getRawBlock("RF003")!!.purchaseDateString)
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "RF003_SUPPLIER_DATE_CORRECTED" })

        // Case B: Original Sohail purchase not reversed -> MUST abort
        assertTrue(backupManager.restoreBackupFromJson(loadProductionBackupJson()).isSuccess)
        val orig = db.transactionDao().getTransactionById("TXN-PENDING-238296-808")!!
        db.transactionDao().updateTransaction(orig.copy(isReversed = false))

        val summaryB = repository.applyApprovedProductionDataFixes()
        assertFalse(summaryB.rf003SupplierCorrected)
        assertEquals("Sohail", db.inventoryDao().getRawBlock("RF003")!!.supplierName)
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "RF003_SUPPLIER_DATE_CORRECTED" })

        // Case C: RF003 current supplier mismatch -> MUST abort
        assertTrue(backupManager.restoreBackupFromJson(loadProductionBackupJson()).isSuccess)
        val rf003 = db.inventoryDao().getRawBlock("RF003")!!
        db.inventoryDao().updateRawBlock(rf003.copy(supplierName = "Other Quarry"))

        val summaryC = repository.applyApprovedProductionDataFixes()
        assertFalse(summaryC.rf003SupplierCorrected)
        assertEquals("Other Quarry", db.inventoryDao().getRawBlock("RF003")!!.supplierName)
        assertEquals(0, db.auditDao().getAllLogsUnboundedSync().count { it.action == "RF003_SUPPLIER_DATE_CORRECTED" })
    }

    @Test
    fun reversedPurchaseFollowedByNewSupplierPurchaseUsesNewSupplierAndDateInAccountingEngine() = runBlocking {
        // 1. Record original purchase under Sohail on 2026-11-15
        val purchase1 = TransactionEntity(
            id = "TXN-PENDING-TEST-1",
            date = 1794682800000L,
            dateString = "2026-11-15",
            type = TransactionType.PURCHASE.name,
            partyName = "Sohail",
            description = "Pending Rate Purchase of Block #BLK-REP-01 from Sohail",
            amount = 50000.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_muhammad",
            stoneColor = "Red Fantasy",
            blockNumber = "BLK-REP-01",
            weightTons = 30.0,
            ratePerTon = 0.0,
            freightAmount = 50000.0,
            paidAmount = 50000.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID",
            createdAt = 1794700000000L
        )
        repository.recordTransaction(purchase1)
        assertEquals("Sohail", db.inventoryDao().getRawBlock("BLK-REP-01")!!.supplierName)

        // 2. Reverse original purchase -> RawBlockEntity remains in table marked REVERSED with Sohail's data
        val revRes = repository.reverseTransactionWithResult("TXN-PENDING-TEST-1", "Entered under wrong supplier")
        assertTrue(revRes.success)
        val reversedBlock = db.inventoryDao().getRawBlock("BLK-REP-01")!!
        assertEquals("REVERSED", reversedBlock.cuttingStatus)
        assertEquals("REVERSED", reversedBlock.purchaseStatus)
        assertEquals("Sohail", reversedBlock.supplierName)

        // 3. Post new active purchase for same block under Aimal khan on 2026-11-16
        val purchase2 = TransactionEntity(
            id = "TXN-PENDING-TEST-2",
            date = 1794769200000L,
            dateString = "2026-11-16",
            type = TransactionType.PURCHASE.name,
            partyName = "Aimal khan",
            description = "Pending Rate Purchase of Block #BLK-REP-01 from Aimal khan",
            amount = 67126.0,
            paymentMethod = "Cash",
            cashAccountId = "acc_cash_salman",
            stoneColor = "Red Fantasy",
            blockNumber = "BLK-REP-01",
            weightTons = 32.185,
            ratePerTon = 0.0,
            freightAmount = 67126.0,
            paidAmount = 67126.0,
            purchaseStatus = "PENDING_RATE",
            paymentStatus = "PAID",
            createdAt = 1794800000000L
        )
        repository.recordTransaction(purchase2)

        // Verify RawBlockEntity completely switched to Aimal khan, 2026-11-16, RAW, PENDING_RATE (no Sohail carryover)
        val newBlock = db.inventoryDao().getRawBlock("BLK-REP-01")!!
        assertEquals("Aimal khan", newBlock.supplierName)
        assertEquals(1794769200000L, newBlock.purchaseDate)
        assertEquals("2026-11-16", newBlock.purchaseDateString)
        assertEquals("RAW", newBlock.cuttingStatus)
        assertEquals("PENDING_RATE", newBlock.purchaseStatus)
        assertEquals(32.185, newBlock.weightTons, 0.0001)
        assertEquals(67126.0, newBlock.freightCost, 0.001)
        assertFalse(newBlock.notes.contains("Purchase Reversed"))

        // 4. Finalizing rate must credit Aimal khan Payable, NOT Sohail Payable
        assertTrue(repository.finalizeBlockPurchaseRate("BLK-REP-01", 10000.0, "2026-11-20"))
        val finBlock = db.inventoryDao().getRawBlock("BLK-REP-01")!!
        assertEquals("Aimal khan", finBlock.supplierName)
        assertEquals("2026-11-16", finBlock.purchaseDateString) // Finalization must preserve active purchase date
        assertEquals("FINALIZED", finBlock.purchaseStatus)

        val finTxn = db.transactionDao().getTransactionById("TXN-FIN-BLK-REP-01")!!
        assertEquals("Aimal khan", finTxn.partyName)

        val aimalAcc = db.accountDao().getAccountByName("Aimal khan – Supplier Payable")!!
        val lines = db.journalDao().getAllJournalLinesSync()
        val aimalPayable = lines.filter { it.accountId == aimalAcc.id }.sumOf { it.credit - it.debit }
        assertEquals(321850.0, aimalPayable, 0.01)

        val sohailAcc = db.accountDao().getAccountByName("Sohail – Supplier Payable")
        val sohailPayable = sohailAcc?.let { acc -> lines.filter { it.accountId == acc.id }.sumOf { it.credit - it.debit } } ?: 0.0
        assertEquals(0.0, sohailPayable, 0.01)

        val audit = backupManager.performIntegrityAudit()
        assertTrue("Audit issues: ${audit.issues}", audit.isBalanced)
    }

    @Test
    fun reversalReconcilerSynchronizesSupplierAndDateWhenRestoringReversedBlockToActivePurchase() = runBlocking {
        // Case A: Pending-rate active purchase superseding an older reversed purchase where RawBlock was stuck REVERSED with old supplier/date
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-OLD-REV",
                date = 1794682800000L,
                dateString = "2026-11-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Sohail",
                description = "Reversed pending purchase",
                amount = 40000.0,
                paymentMethod = "Credit",
                stoneColor = "Red Fantasy",
                blockNumber = "BLK-REC-01",
                weightTons = 28.0,
                freightAmount = 40000.0,
                isReversed = true,
                purchaseStatus = "REVERSED",
                createdAt = 1794700000000L
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-NEW-ACT",
                date = 1794769200000L,
                dateString = "2026-11-16",
                type = TransactionType.PURCHASE.name,
                partyName = "Aimal khan",
                description = "Active pending purchase",
                amount = 65000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_salman",
                stoneColor = "Red Fantasy",
                blockNumber = "BLK-REC-01",
                weightTons = 32.0,
                freightAmount = 65000.0,
                paidAmount = 65000.0,
                isReversed = false,
                purchaseStatus = "PENDING_RATE",
                createdAt = 1794800000000L
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-REC-01",
                purchaseDate = 1794682800000L,
                purchaseDateString = "2026-11-15",
                supplierName = "Sohail",
                stoneColor = "Red Fantasy",
                vehicleNumber = "OLD-1",
                weightTons = 28.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 40000.0,
                totalLandedCost = 40000.0,
                cuttingStatus = "REVERSED",
                purchaseStatus = "REVERSED",
                notes = "[Purchase Reversed: Wrong supplier]"
            )
        )

        // Case B: Finalized active purchase superseding an older reversed purchase where RawBlock was stuck REVERSED with old supplier/date
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PUR-OLD-REV-02",
                date = 1794682800000L,
                dateString = "2026-11-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Sohail",
                description = "Reversed finalized purchase",
                amount = 100000.0,
                paymentMethod = "Credit",
                stoneColor = "Paradiso",
                blockNumber = "BLK-REC-02",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                isReversed = true,
                purchaseStatus = "REVERSED",
                createdAt = 1794700000000L
            )
        )
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PUR-NEW-ACT-02",
                date = 1794769200000L,
                dateString = "2026-11-16",
                type = TransactionType.PURCHASE.name,
                partyName = "Aimal khan",
                description = "Active finalized purchase",
                amount = 280000.0,
                paymentMethod = "Credit",
                stoneColor = "Paradiso",
                blockNumber = "BLK-REC-02",
                weightTons = 20.0,
                ratePerTon = 14000.0,
                freightAmount = 0.0,
                isReversed = false,
                purchaseStatus = "FINALIZED",
                createdAt = 1794800000000L
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-REC-02",
                purchaseDate = 1794682800000L,
                purchaseDateString = "2026-11-15",
                supplierName = "Sohail",
                stoneColor = "Paradiso",
                vehicleNumber = "",
                weightTons = 10.0,
                ratePerTon = 10000.0,
                purchaseCost = 100000.0,
                freightCost = 0.0,
                totalLandedCost = 100000.0,
                cuttingStatus = "REVERSED",
                purchaseStatus = "REVERSED",
                notes = "[Purchase Reversed: Wrong supplier]"
            )
        )

        // Case C: Legitimately reversed block (newest purchase is reversed) -> MUST STAY REVERSED
        db.transactionDao().insertTransaction(
            TransactionEntity(
                id = "TXN-PENDING-REV-ONLY-03",
                date = 1794682800000L,
                dateString = "2026-11-15",
                type = TransactionType.PURCHASE.name,
                partyName = "Sohail",
                description = "Cancelled purchase",
                amount = 20000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Verona",
                blockNumber = "BLK-REC-03",
                weightTons = 15.0,
                freightAmount = 20000.0,
                isReversed = true,
                purchaseStatus = "REVERSED",
                createdAt = 1794850000000L
            )
        )
        db.inventoryDao().insertRawBlock(
            RawBlockEntity(
                blockNumber = "BLK-REC-03",
                purchaseDate = 1794682800000L,
                purchaseDateString = "2026-11-15",
                supplierName = "Sohail",
                stoneColor = "Verona",
                vehicleNumber = "",
                weightTons = 15.0,
                ratePerTon = 0.0,
                purchaseCost = 0.0,
                freightCost = 20000.0,
                totalLandedCost = 20000.0,
                cuttingStatus = "REVERSED",
                purchaseStatus = "REVERSED"
            )
        )

        // Execute Reconciler
        val summary1 = repository.reconcileHistoricalReversals()
        assertTrue(summary1.repairedBlocksCount >= 2)

        // Verify Case A restored with Aimal khan & 2026-11-16 & updated weight/freight
        val recA = db.inventoryDao().getRawBlock("BLK-REC-01")!!
        assertEquals("Aimal khan", recA.supplierName)
        assertEquals(1794769200000L, recA.purchaseDate)
        assertEquals("2026-11-16", recA.purchaseDateString)
        assertEquals("RAW", recA.cuttingStatus)
        assertEquals("PENDING_RATE", recA.purchaseStatus)
        assertEquals(32.0, recA.weightTons, 0.001)
        assertEquals(65000.0, recA.freightCost, 0.001)
        assertEquals("", recA.notes)

        // Verify Case B finalized purchase restored with Aimal khan & 2026-11-16
        val recB = db.inventoryDao().getRawBlock("BLK-REC-02")!!
        assertEquals("Aimal khan", recB.supplierName)
        assertEquals(1794769200000L, recB.purchaseDate)
        assertEquals("2026-11-16", recB.purchaseDateString)
        assertEquals("RAW", recB.cuttingStatus)
        assertEquals("FINALIZED", recB.purchaseStatus)
        assertEquals(20.0, recB.weightTons, 0.001)
        assertEquals(14000.0, recB.ratePerTon, 0.001)
        assertEquals(280000.0, recB.purchaseCost, 0.001)

        // Verify Case C stayed REVERSED
        val recC = db.inventoryDao().getRawBlock("BLK-REC-03")!!
        assertEquals("REVERSED", recC.cuttingStatus)
        assertEquals("REVERSED", recC.purchaseStatus)
        assertEquals("Sohail", recC.supplierName)

        // Verify idempotency on second run
        val summary2 = repository.reconcileHistoricalReversals()
        assertEquals(0, summary2.repairedBlocksCount)
        assertEquals(0, summary2.restoredPendingBlocksCount)
        assertNull(db.accountDao().getAccountByName("Sohail – Supplier Payable"))
    }
}
