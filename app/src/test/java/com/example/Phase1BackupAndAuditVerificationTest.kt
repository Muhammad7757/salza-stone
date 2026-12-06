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
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class Phase1BackupAndAuditVerificationTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupManager: BackupManager

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        backupManager = BackupManager(db)

        // Seed some sample blocks, slabs and transactions to verify rich audit reporting
        val sampleBlock = RawBlockEntity(
            blockNumber = "BLK-PHASE1-01",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-19",
            supplierName = "Chagai Quarry",
            stoneColor = "Golden Onyx",
            vehicleNumber = "QTA-888",
            weightTons = 20.0,
            ratePerTon = 12000.0,
            purchaseCost = 240000.0,
            freightCost = 20000.0,
            totalLandedCost = 260000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "FINALIZED"
        )
        db.inventoryDao().insertRawBlock(sampleBlock)

        val sampleSlab = FinishedSlabEntity(
            slabId = "SLB-PHASE1-01",
            blockNumber = "BLK-PHASE1-01",
            stoneColor = "Golden Onyx",
            dateProduced = System.currentTimeMillis(),
            totalSqft = 500.0,
            soldSqft = 100.0,
            availableSqft = 400.0,
            costPerSqft = 300.0,
            sellingRatePerSqft = 600.0,
            status = "PARTIALLY_SOLD",
            lengthInches = 100.0,
            widthInches = 60.0,
            quantityPieces = 5
        )
        db.inventoryDao().insertFinishedSlab(sampleSlab)
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testPhase1BackupAndIntegrityAuditVerification() = runBlocking {
        // 1. Generate JSON backup using BackupManager
        val jsonBackup = backupManager.createBackupJson()
        assertNotNull("JSON backup must not be null", jsonBackup)
        assertTrue("JSON backup must contain version/tables", jsonBackup.contains("salza") || jsonBackup.contains("accounts"))

        // 2. Save backup file to cache directory and verify file info
        val backupFile = File(context.cacheDir, "salza_stone_phase1_backup.json")
        if (backupFile.exists()) backupFile.delete()
        backupFile.writeText(jsonBackup)
        assertTrue("Backup file must be successfully written", backupFile.exists())
        assertTrue("Backup file size must be > 0 bytes", backupFile.length() > 0L)

        // 3. Read back backup json via restoreBackupFromJson (test read-back success)
        val readBackResult = backupManager.restoreBackupFromJson(jsonBackup)
        assertTrue("Backup read-back and restoration must succeed: ${readBackResult.exceptionOrNull()}", readBackResult.isSuccess)

        // 4. Run performIntegrityAudit()
        val auditReport = backupManager.performIntegrityAudit()

        // 5. Verify records and audit balance
        println("=== PHASE 1 INTEGRITY AUDIT REPORT ===")
        println("Is Balanced: ${auditReport.isBalanced}")
        println("Total Debits: Rs. ${auditReport.totalDebits}")
        println("Total Credits: Rs. ${auditReport.totalCredits}")
        println("Delta Variance: Rs. ${auditReport.delta}")
        println("Account Count: ${auditReport.accountCount}")
        println("Transaction Count: ${auditReport.transactionCount}")
        println("Raw Block Count: ${auditReport.rawBlockCount}")
        println("Finished Slab Count: ${auditReport.finishedSlabCount}")
        println("Audit Issues Found: ${auditReport.issues.size}")
        auditReport.issues.forEach { println(" - Issue: $it") }
        println("Backup File Path: ${backupFile.absolutePath} (${backupFile.length()} bytes)")
        println("========================================")

        assertTrue("Double-entry accounting must be balanced (delta < 0.01), got delta Rs. ${auditReport.delta}", auditReport.isBalanced)
        assertTrue("Integrity audit must report zero issues, got: ${auditReport.issues}", auditReport.issues.isEmpty())
        assertTrue("Raw block count must be >= 1", auditReport.rawBlockCount >= 1)
        assertTrue("Finished slab count must be >= 1", auditReport.finishedSlabCount >= 1)
        assertTrue("Account count must be >= core accounts", auditReport.accountCount >= 10)
    }
}
