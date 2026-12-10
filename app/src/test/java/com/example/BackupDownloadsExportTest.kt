package com.example

import android.content.Context
import android.net.Uri
import androidx.compose.ui.test.assertIsDisplayed
import androidx.compose.ui.test.hasTestTag
import androidx.compose.ui.test.junit4.createComposeRule
import androidx.compose.ui.test.onNodeWithTag
import androidx.compose.ui.test.onNodeWithText
import androidx.compose.ui.test.performClick
import androidx.compose.ui.test.performScrollToNode
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.backup.BackupManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
import com.example.data.model.AuditLogEntity
import com.example.data.model.RawBlockEntity
import com.example.data.model.TransactionEntity
import com.example.data.model.TransactionType
import com.example.data.repository.SalzaRepository
import com.example.data.repository.TransactionStagingBundle
import com.example.ui.screens.IndustrialQaAndBackupsTab
import com.example.ui.theme.SalzaTheme
import kotlinx.coroutines.runBlocking
import org.json.JSONObject
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class BackupDownloadsExportTest {

    @get:Rule
    val composeRule = createComposeRule()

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
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testCompleteBackupExportsAllRecordsWithoutTruncationAndModifiesNothing() = runBlocking {
        // Insert 525 audit logs (> 500 legacy limit) + sample transaction/block to ensure zero truncation
        val extraLogs = (1..525).map { idx ->
            AuditLogEntity(
                timestamp = 1700000000000L + idx,
                action = "AUDIT_EVENT_$idx",
                details = "Verification log entry #$idx"
            )
        }
        db.auditDao().insertLogs(extraLogs)

        val block = RawBlockEntity(
            blockNumber = "BLK-EXP-01",
            purchaseDate = System.currentTimeMillis(),
            purchaseDateString = "2026-11-21",
            supplierName = "Chagai Supplier",
            stoneColor = "Golden Onyx",
            vehicleNumber = "QTA-909",
            weightTons = 12.0,
            ratePerTon = 10000.0,
            purchaseCost = 120000.0,
            freightCost = 10000.0,
            totalLandedCost = 130000.0
        )
        repository.recordTransaction(
            txn = TransactionEntity(
                id = "TXN-EXP-01",
                date = System.currentTimeMillis(),
                dateString = "2026-11-21",
                type = TransactionType.PURCHASE.name,
                partyName = "Chagai Supplier",
                description = "Block purchase",
                amount = 120000.0,
                paymentMethod = "Credit",
                stoneColor = "Golden Onyx",
                blockNumber = "BLK-EXP-01",
                weightTons = 12.0,
                ratePerTon = 10000.0,
                freightAmount = 10000.0
            ),
            staging = TransactionStagingBundle(stagedBlocks = listOf(block))
        )

        val preAuditCount = db.auditDao().getAllLogsUnboundedSync().size
        val preTxnCount = db.transactionDao().getAllTransactionsSync().size
        val preBlockCount = db.inventoryDao().getAllRawBlocksSync().size

        // Generate complete lossless payload & write to destination URI
        val payload = backupManager.createCompleteBackupPayload()
        assertTrue("Audit logs count must exceed 500 without truncation", (payload.expectedCounts["audit_logs"] ?: 0) >= 526)
        assertEquals(preAuditCount, payload.expectedCounts["audit_logs"])
        assertEquals(preTxnCount, payload.expectedCounts["transactions"])
        assertEquals(preBlockCount, payload.expectedCounts["raw_blocks"])

        val destFile = File(context.cacheDir, payload.suggestedFileName)
        if (destFile.exists()) destFile.delete()
        val destUri = Uri.fromFile(destFile)

        val exportResult = backupManager.writeAndVerifyBackupToUri(
            context = context,
            uri = destUri,
            payload = payload,
            usedMediaStore = false,
            locationDescriptionOverride = "Downloads/${payload.suggestedFileName}"
        )

        assertTrue("Export and complete JSON parse verification must succeed", exportResult.isSuccess)
        val resultInfo = exportResult.getOrThrow()
        assertEquals(payload.suggestedFileName, resultInfo.fileName)
        assertEquals(payload.expectedCounts.values.sum(), resultInfo.totalRecords)

        // Confirm written file parses cleanly on disk and contains every single record
        val parsedRoot = JSONObject(destFile.readText(Charsets.UTF_8))
        assertEquals(preAuditCount, parsedRoot.getJSONArray("audit_logs").length())
        assertEquals(preTxnCount, parsedRoot.getJSONArray("transactions").length())
        assertEquals(preBlockCount, parsedRoot.getJSONArray("raw_blocks").length())

        // Confirm ZERO database records were added, modified, or deleted during export
        assertEquals(preAuditCount, db.auditDao().getAllLogsUnboundedSync().size)
        assertEquals(preTxnCount, db.transactionDao().getAllTransactionsSync().size)
        assertEquals(preBlockCount, db.inventoryDao().getAllRawBlocksSync().size)
    }

    @Test
    fun testVerifyBackupJsonCompletenessRejectsTruncatedOrMismatchedJson() = runBlocking {
        val payload = backupManager.createCompleteBackupPayload()
        val truncated = payload.jsonString.dropLast(120)
        val truncatedCheck = backupManager.verifyBackupJsonCompleteness(truncated, payload.expectedCounts)
        assertTrue("Truncated JSON must fail verification", truncatedCheck.isFailure)

        val alteredExpected = payload.expectedCounts.toMutableMap().apply {
            this["accounts"] = (this["accounts"] ?: 0) + 1
        }
        val mismatchCheck = backupManager.verifyBackupJsonCompleteness(payload.jsonString, alteredExpected)
        assertTrue("Record count mismatch must fail verification", mismatchCheck.isFailure)
    }

    @Test
    fun testExportBackupJsonToDownloadsButtonPreservesExistingButtonsAndShowsFilenameOnSuccess() {
        var exportedPayloadSize = 0
        composeRule.setContent {
            SalzaTheme {
                IndustrialQaAndBackupsTab(
                    currentRole = com.example.data.model.UserRole.OWNER,
                    onRoleSelected = {},
                    onRunIntegrityAudit = { null },
                    onCreateBackup = { null },
                    onGetBackups = { emptyList() },
                    onExportBackupJson = { "{}" },
                    onPrepareCompleteBackupPayload = { backupManager.createCompleteBackupPayload() },
                    onExportBackupToDownloadsMediaStore = { payload ->
                        exportedPayloadSize = payload.expectedCounts.values.sum()
                        Result.success(
                            com.example.data.backup.DownloadsExportResult(
                                fileName = payload.suggestedFileName,
                                locationDescription = "Downloads/${payload.suggestedFileName}",
                                sizeBytes = payload.jsonString.length.toLong(),
                                tableRecordCounts = payload.expectedCounts,
                                totalRecords = exportedPayloadSize,
                                usedMediaStore = true
                            )
                        )
                    },
                    onRestoreBackupJson = { Result.success("") },
                    auditLogs = emptyList()
                )
            }
        }

        val lazyList = composeRule.onNodeWithTag("qa_backups_lazy_column")
        lazyList.performScrollToNode(hasTestTag("settings_category_header_migration"))
        composeRule.onNodeWithTag("settings_category_header_migration").performClick()
        composeRule.waitForIdle()
        lazyList.performScrollToNode(hasTestTag("export_backup_json_downloads_button"))

        // Verify existing Create Backup & Copy JSON buttons remain intact alongside the new button
        composeRule.onNodeWithText("Create Backup").assertIsDisplayed()
        composeRule.onNodeWithText("Copy JSON").assertIsDisplayed()

        val exportBtn = composeRule.onNodeWithTag("export_backup_json_downloads_button")
        exportBtn.assertIsDisplayed()
        composeRule.onNodeWithText("Export Backup JSON to Downloads").assertIsDisplayed()

        exportBtn.performClick()
        composeRule.waitForIdle()

        // Wait briefly for coroutine to resolve and update status text
        composeRule.waitUntil(timeoutMillis = 5000) {
            exportedPayloadSize > 0
        }
        lazyList.performScrollToNode(hasTestTag("backup_export_status_message"))
        composeRule.onNodeWithTag("backup_export_status_message").assertIsDisplayed()
    }
}
