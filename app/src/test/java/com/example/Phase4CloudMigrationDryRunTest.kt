package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.cloud.CloudMigrationDryRunEngine
import com.example.data.cloud.CloudMigrationScript
import com.example.data.cloud.CloudSyncManager
import com.example.data.cloud.FirestoreCollections
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AccountCategory
import com.example.data.model.AccountEntity
import com.example.data.model.AccountSubCategory
import com.example.data.model.ProducedSlabEntryInput
import com.example.data.model.RawBlockEntity
import com.example.data.model.SlabWidthEntity
import com.example.data.model.StoneColorEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.data.repository.TransactionStagingBundle
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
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
class Phase4CloudMigrationDryRunTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var backupManager: BackupManager
    private lateinit var cloudSyncManager: CloudSyncManager

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        backupManager = BackupManager(db)
        cloudSyncManager = CloudSyncManager(context, db)

        // Seed realistic ERP workflow records covering all 10 Room tables
        db.stoneColorDao().insertStoneColor(StoneColorEntity("Golden Onyx", "Premium Onyx", true, "#D4AF37"))
        db.stoneColorDao().insertStoneColor(StoneColorEntity("Ziarat White", "Marble", true, "#F5F5F5"))
        db.slabWidthDao().insertWidth(SlabWidthEntity(widthInches = 48.0, isCustom = false, isActive = true))
        db.slabWidthDao().insertWidth(SlabWidthEntity(widthInches = 60.0, isCustom = true, isActive = true))

        // Account with opening balance (and balancing capital opening balance)
        db.accountDao().insertAccount(
            AccountEntity(
                id = "acc_bank_meezan",
                code = "1030",
                name = "Meezan Bank Main",
                category = AccountCategory.ASSET.name,
                subCategory = AccountSubCategory.BANK.name,
                partyType = "CASH_HOLDER",
                openingBalance = 500000.0
            )
        )
        db.accountDao().insertAccount(
            AccountEntity(
                id = "acc_equity_opening",
                code = "3090",
                name = "Owner Opening Capital",
                category = AccountCategory.EQUITY.name,
                subCategory = AccountSubCategory.CAPITAL.name,
                isSystem = false,
                openingBalance = 500000.0
            )
        )

        val block1 = RawBlockEntity(
            blockNumber = "BLK-DRY-01",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-18",
            supplierName = "Chagai Quarry",
            stoneColor = "Golden Onyx",
            vehicleNumber = "QTA-101",
            weightTons = 20.0,
            ratePerTon = 12000.0,
            purchaseCost = 240000.0,
            freightCost = 25000.0,
            totalLandedCost = 265000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(
            txn = TransactionEntity(
                id = "TXN-PUR-DRY01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-18",
                type = TransactionType.PURCHASE.name,
                partyName = "Chagai Quarry",
                description = "Raw block purchase BLK-DRY-01",
                amount = 240000.0,
                paymentMethod = "Credit",
                stoneColor = "Golden Onyx",
                blockNumber = "BLK-DRY-01",
                weightTons = 20.0,
                ratePerTon = 12000.0,
                freightAmount = 25000.0,
                paidAmount = 0.0
            ),
            staging = TransactionStagingBundle(stagedBlocks = listOf(block1))
        )

        val block2 = RawBlockEntity(
            blockNumber = "BLK-DRY-02",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-19",
            supplierName = "Khuzdar Mines",
            stoneColor = "Ziarat White",
            vehicleNumber = "QTA-202",
            weightTons = 15.0,
            ratePerTon = 10000.0,
            purchaseCost = 150000.0,
            freightCost = 15000.0,
            totalLandedCost = 165000.0,
            cuttingStatus = "RAW",
            purchaseStatus = "FINALIZED"
        )
        repository.recordTransaction(
            txn = TransactionEntity(
                id = "TXN-PUR-DRY02",
                date = System.currentTimeMillis(),
                dateString = "2026-11-19",
                type = TransactionType.PURCHASE.name,
                partyName = "Khuzdar Mines",
                description = "Raw block purchase BLK-DRY-02",
                amount = 150000.0,
                paymentMethod = "Credit",
                stoneColor = "Ziarat White",
                blockNumber = "BLK-DRY-02",
                weightTons = 15.0,
                ratePerTon = 10000.0,
                freightAmount = 15000.0,
                paidAmount = 0.0
            ),
            staging = TransactionStagingBundle(stagedBlocks = listOf(block2))
        )

        // Dispatch BLK-DRY-01 for cutting and complete slab production
        repository.sendBlockForCutting(
            blockNumber = "BLK-DRY-01",
            cutterName = "Salza Gang Saw",
            dispatchDateString = "2026-11-19",
            dispatchWeightTons = 20.0,
            cuttingRatePerTon = 8000.0,
            paidNowAmount = 50000.0,
            cashAccountId = "acc_cash_muhammad"
        )
        repository.completeCutting(
            blockNumber = "BLK-DRY-01",
            completionDateString = "2026-11-20",
            producedSlabs = listOf(
                ProducedSlabEntryInput(
                    slabId = "SLB-DRY-01-A",
                    stoneColor = "Golden Onyx",
                    lengthInches = 96.0,
                    widthInches = 60.0,
                    quantityPieces = 10,
                    directSqft = 400.0,
                    estimatedSellingRate = 1200.0
                )
            ),
            wastageTons = 2.0,
            wastageSqft = 20.0
        )

        // Sell 150 sqft of finished slabs (partial sale -> 250 sqft remaining)
        repository.recordTransaction(
            txn = TransactionEntity(
                id = "TXN-SAL-DRY01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-20",
                type = TransactionType.SALE.name,
                partyName = "Al-Noor Builders",
                description = "Finished slab sale SLB-DRY-01-A",
                amount = 180000.0,
                paymentMethod = "Cash",
                cashAccountId = "acc_cash_muhammad",
                stoneColor = "Golden Onyx",
                blockNumber = "BLK-DRY-01",
                slabId = "SLB-DRY-01-A",
                squareFeet = 150.0,
                ratePerSqft = 1200.0,
                paidAmount = 180000.0,
                saleCategory = "SLAB_SALE"
            )
        )
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testPhase4CompleteDryRunValidationMappingAndPreview() = runBlocking {
        // Snapshot baseline Room counts BEFORE dry run to guarantee SQLite immutability
        val preAccountsCount = db.accountDao().getAllAccountsSync().size
        val preTxnsCount = db.transactionDao().getAllTransactionsSync().size
        val preJeCount = db.journalDao().getAllJournalEntriesSync().size
        val preJlCount = db.journalDao().getAllJournalLinesSync().size
        val preBlocksCount = db.inventoryDao().getAllRawBlocksSync().size
        val preSlabsCount = db.inventoryDao().getAllFinishedSlabsSync().size
        val preCuttingCount = db.inventoryDao().getAllCuttingRecordsSync().size

        // 1. Create & persist verified backup JSON, then locate & read from disk
        val backupJson = backupManager.createBackupJson()
        val savedBackupFile: File = cloudSyncManager.saveBackupToDownloads(backupJson, "SalzaStone_Phase4_Verified_Backup.json")
        assertTrue("Verified backup must exist on disk", savedBackupFile.exists())

        val locatedBackups = cloudSyncManager.locateExistingVerifiedBackups()
        assertTrue("Backup locator must find the verified JSON backup", locatedBackups.any { it.name == "SalzaStone_Phase4_Verified_Backup.json" })

        // 2. Run Dry Run directly from the backup file
        val dryRunReport = cloudSyncManager.runMigrationDryRunFromBackupFile(savedBackupFile, orgId = "salza_hq")

        assertTrue("Dry run flag must strictly remain true", dryRunReport.isDryRunOnly)
        assertTrue("Dry run should report zero errors and pass readiness: ${dryRunReport.errors}", dryRunReport.canSafelyProceedToLiveMigration)
        assertEquals("Errors count must be 0", 0, dryRunReport.errors.size)

        // 3. Verify all 13 Room-to-Firestore collections (including companion financials) are mapped
        assertEquals(13, dryRunReport.tableMappings.size)
        assertEquals(FirestoreCollections.ALL_COLLECTIONS.toSet(), dryRunReport.collectionPreviews.map { it.firestoreCollection }.toSet())
        assertEquals(
            dryRunReport.totalSourceRecords + preBlocksCount + preSlabsCount + preCuttingCount,
            dryRunReport.totalProjectedFirestoreDocs
        )

        // 4. Verify record counts match live Room DB 1:1
        assertEquals(preAccountsCount, dryRunReport.recordCounts["accounts"])
        assertEquals(preTxnsCount, dryRunReport.recordCounts["transactions"])
        assertEquals(preJeCount, dryRunReport.recordCounts["journal_entries"])
        assertEquals(preJlCount, dryRunReport.recordCounts["journal_lines"])
        assertEquals(preBlocksCount, dryRunReport.recordCounts["raw_blocks"])
        assertEquals(preSlabsCount, dryRunReport.recordCounts["finished_slabs"])

        // 5. Verify Opening Balances, Debit/Credit Totals, and Trial Balance match SalzaRepository
        val repoTrialBalance = repository.getTrialBalance()
        val repoTbDebits = repoTrialBalance.sumOf { it.debit }
        val repoTbCredits = repoTrialBalance.sumOf { it.credit }

        assertTrue("Journal debits/credits must be balanced", dryRunReport.accountingVerification.isJournalBalanced)
        assertTrue("Trial balance must be balanced", dryRunReport.accountingVerification.isTrialBalanceBalanced)
        assertEquals(500000.0, dryRunReport.accountingVerification.openingDebitNormalTotal, 0.01)
        assertEquals(500000.0, dryRunReport.accountingVerification.openingCreditNormalTotal, 0.01)
        assertEquals(0.0, dryRunReport.accountingVerification.openingNetOffset, 0.01)
        assertEquals(repoTbDebits, dryRunReport.accountingVerification.trialBalanceTotalDebits, 0.01)
        assertEquals(repoTbCredits, dryRunReport.accountingVerification.trialBalanceTotalCredits, 0.01)

        // 6. Verify Raw Block Inventory & Finished Slab Quantities
        assertEquals(2, dryRunReport.inventoryVerification.rawBlockTotalCount)
        assertEquals(1, dryRunReport.inventoryVerification.availableRawBlockCount) // BLK-DRY-02 is RAW, BLK-DRY-01 is SLICED
        assertEquals(15.0, dryRunReport.inventoryVerification.availableRawWeightTons, 0.01)
        assertEquals(1, dryRunReport.inventoryVerification.finishedSlabTotalCount)
        assertEquals(400.0, dryRunReport.inventoryVerification.slabTotalSqft, 0.01)
        assertEquals(150.0, dryRunReport.inventoryVerification.slabSoldSqft, 0.01)
        assertEquals(250.0, dryRunReport.inventoryVerification.slabAvailableSqft, 0.01)

        // 7. Verify all transaction IDs are preserved verbatim in Firestore document IDs
        val txnPreview = dryRunReport.collectionPreviews.first { it.firestoreCollection == FirestoreCollections.TRANSACTIONS }
        assertTrue(txnPreview.sampleDocuments.isNotEmpty())
        val txnDocIds = dryRunReport.migrationPlan.batches
            .filter { it.collection == FirestoreCollections.TRANSACTIONS }
            .flatMap { it.operations }
            .map { it.documentId }
            .toSet()
        assertTrue("Transaction ID TXN-PUR-DRY01 must be preserved", "TXN-PUR-DRY01" in txnDocIds)
        assertTrue("Transaction ID TXN-SAL-DRY01 must be preserved", "TXN-SAL-DRY01" in txnDocIds)

        // 8. Test JSON preview generation
        val previewJsonStr = CloudMigrationScript.generateMigrationPreviewJson(dryRunReport)
        val previewJson = JSONObject(previewJsonStr)
        assertEquals("DRY_RUN_ONLY", previewJson.getString("executionMode"))
        assertEquals(dryRunReport.totalProjectedFirestoreDocs, previewJson.getInt("totalProjectedFirestoreDocs"))

        // 9. Verify SQLite remained 100% untouched
        assertEquals(preAccountsCount, db.accountDao().getAllAccountsSync().size)
        assertEquals(preTxnsCount, db.transactionDao().getAllTransactionsSync().size)
        assertEquals(preJeCount, db.journalDao().getAllJournalEntriesSync().size)
        assertEquals(preJlCount, db.journalDao().getAllJournalLinesSync().size)
        assertEquals(preBlocksCount, db.inventoryDao().getAllRawBlocksSync().size)
        assertEquals(preSlabsCount, db.inventoryDao().getAllFinishedSlabsSync().size)

        println(dryRunReport.toFormattedSummary())
    }

    @Test
    fun testPhase4IdempotentMigrationScriptRetriesAndCheckpointResume() = runBlocking {
        val backupJson = backupManager.createBackupJson()
        val dryRunReport = cloudSyncManager.runMigrationDryRunFromJson(backupJson, "idempotency-test.json")

        // Deterministic idempotency check: second dry-run parse yields identical idempotency keys
        val dryRunReport2 = cloudSyncManager.runMigrationDryRunFromJson(backupJson, "idempotency-test.json")
        val keysRun1 = dryRunReport.migrationPlan.batches.flatMap { it.operations }.map { it.documentId to it.idempotencyKey }
        val keysRun2 = dryRunReport2.migrationPlan.batches.flatMap { it.operations }.map { it.documentId to it.idempotencyKey }
        assertEquals("Deterministic idempotency keys must match across runs", keysRun1, keysRun2)

        // Simulate transient failures during first 2 retry attempts on transactions batch, succeeding on attempt 2
        val checkpoint = CloudMigrationScript.MigrationCheckpoint(dryRunReport.orgId)
        val result1 = CloudMigrationScript.simulateDryRunExecution(
            plan = dryRunReport.migrationPlan,
            checkpoint = checkpoint,
            transientFailureInjector = { batch, attempt ->
                batch.collection == FirestoreCollections.TRANSACTIONS && attempt < 2
            }
        )

        assertTrue("Migration simulation should recover via retry policy", result1.success)
        assertEquals("Live writes must always be 0 in Phase 4", 0, result1.liveWritesPerformed)
        assertEquals(2, result1.retryAttemptsUsed)
        assertEquals(dryRunReport.totalProjectedFirestoreDocs, result1.simulatedOperationsProcessed)
        assertEquals(0, result1.skippedIdempotentDuplicates)

        // Now re-run the script with the SAME checkpoint (safe retry / re-run idempotency test)
        val result2 = CloudMigrationScript.simulateDryRunExecution(
            plan = dryRunReport.migrationPlan,
            checkpoint = checkpoint
        )

        assertTrue("Re-running with existing checkpoint must succeed", result2.success)
        assertEquals("All completed batches should be skipped on safe retry", dryRunReport.migrationPlan.batches.size, result2.skippedBatches)
        assertEquals("Zero new batches should execute on idempotent re-run", 0, result2.executedBatches)
        assertEquals("All duplicate ops must be skipped cleanly", dryRunReport.totalProjectedFirestoreDocs, result2.skippedIdempotentDuplicates)
        assertEquals("Total processed ops must not inflate on retry", dryRunReport.totalProjectedFirestoreDocs, result2.simulatedOperationsProcessed)
        assertEquals(0, result2.liveWritesPerformed)
    }

    @Test
    fun testPhase4DetectsDuplicatesMissingLinksAndInconsistencies() = runBlocking {
        val validJson = JSONObject(backupManager.createBackupJson())

        // Inject 1) duplicate transaction ID, 2) broken journal_line accountId, 3) slab sqft mismatch
        val txns = validJson.getJSONArray("transactions")
        if (txns.length() > 0) {
            txns.put(JSONObject(txns.getJSONObject(0).toString()))
        }
        val jLines = validJson.getJSONArray("journal_lines")
        if (jLines.length() > 0) {
            val badLine = JSONObject(jLines.getJSONObject(0).toString())
            badLine.put("accountId", "acc_non_existent_999")
            jLines.put(badLine)
        }
        val slabs = validJson.getJSONArray("finished_slabs")
        if (slabs.length() > 0) {
            val badSlab = slabs.getJSONObject(0)
            badSlab.put("availableSqft", 9999.0) // breaks available + sold == total
        }

        val corruptedReport = cloudSyncManager.runMigrationDryRunFromJson(validJson.toString(), "corrupted-test.json")

        assertFalse("Corrupted backup must NOT be cleared for live migration", corruptedReport.canSafelyProceedToLiveMigration)
        assertTrue("Must flag duplicate transaction ID", corruptedReport.errors.any { it.category == "DUPLICATE_ID" && it.table == "transactions" })
        assertTrue("Must flag missing accountId relationship", corruptedReport.errors.any { it.category == "MISSING_RELATIONSHIP" && it.table == "journal_lines" })
        assertTrue("Must flag slab sqft mismatch", corruptedReport.errors.any { it.category == "INVENTORY_MISMATCH" && it.table == "finished_slabs" })
    }

    @Test
    fun testApprovedHistoricalMigrationExecutionForFinalBackup() = runBlocking {
        val candidates = listOf(
            File("public/assets/aistudio/SalZaStone_Backup_20261126_150724.json"),
            File("../public/assets/aistudio/SalZaStone_Backup_20261126_150724.json")
        )
        val backupFile = candidates.firstOrNull { it.exists() }
            ?: error("Could not locate final backup SalZaStone_Backup_20261126_150724.json")
        val jsonStr = backupFile.readText(Charsets.UTF_8)

        val report = CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = jsonStr,
            sourcePath = backupFile.name,
            orgId = "salza_hq",
            migrationActorUid = "Zv0E1TRwjuY16x08CHCRXxpjI8F2",
            migrationActorEmail = "hayatmines2020@gmail.com"
        )

        assertTrue("Migration must be ready to proceed", report.canSafelyProceedToLiveMigration)
        assertEquals("Errors must be 0", 0, report.errors.size)
        assertTrue("Journal debits/credits must be balanced", report.accountingVerification.isJournalBalanced)
        assertTrue("Trial balance must be balanced", report.accountingVerification.isTrialBalanceBalanced)
        assertEquals(11224162.0, report.accountingVerification.trialBalanceTotalDebits, 0.01)
        assertEquals(11224162.0, report.accountingVerification.trialBalanceTotalCredits, 0.01)
        assertEquals(0.0, kotlin.math.abs(report.accountingVerification.trialBalanceTotalDebits - report.accountingVerification.trialBalanceTotalCredits), 0.001)

        val checkpoint = CloudMigrationScript.MigrationCheckpoint(report.orgId)
        val simResult = CloudMigrationScript.simulateDryRunExecution(
            plan = report.migrationPlan,
            checkpoint = checkpoint
        )
        assertTrue("Simulation execution must succeed", simResult.success)
        assertEquals(0, simResult.liveWritesPerformed)
        assertTrue("Live two-way production sync is enabled on SalzaSyncWorker", com.example.data.cloud.SalzaSyncWorker.LIVE_PRODUCTION_WRITES_ENABLED)
    }
}
