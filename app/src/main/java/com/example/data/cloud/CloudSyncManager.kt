package com.example.data.cloud

import android.content.Context
import android.os.Environment
import com.example.data.backup.BackupManager
import com.example.data.database.SalzaDatabase
import java.io.File
import java.io.FileOutputStream
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

/**
 * Salza Stone ERP – Cloud Sync Manager & Repository Abstraction Layer (Phase 2)
 * 
 * Responsibilities:
 * 1. Permanently save verified JSON backups to public Downloads directory alongside cache copy.
 * 2. Maintain repository abstraction structure for Cloud Firestore (`organizations/{orgId}/...`).
 * 3. Enforce that Room SQLite remains the sole active source of truth during Phase 2.
 * 4. Provide infrastructure for future conflict prevention and atomic double-entry cloud sync.
 */
class CloudSyncManager(private val context: Context, private val db: SalzaDatabase) {

    private val backupManager = BackupManager(db)

    /**
     * Requirement 1: Save verified Phase 1/2 JSON backup permanently in Downloads,
     * without deleting the cache copy.
     */
    suspend fun saveBackupToDownloads(jsonContent: String, customFileName: String? = null): File {
        val timeStamp = SimpleDateFormat("yyyyMMdd_HHmmss", Locale.US).format(Date())
        val fileName = customFileName ?: "SalzaStone_ERP_Backup_$timeStamp.json"

        // 1. Save to cache copy (existing behavior)
        val cacheFile = File(context.cacheDir, fileName)
        cacheFile.writeText(jsonContent)

        // 2. Save permanently to public Downloads directory
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (!downloadsDir.exists()) {
            downloadsDir.mkdirs()
        }

        val downloadsFile = File(downloadsDir, fileName)
        FileOutputStream(downloadsFile).use { fos ->
            fos.write(jsonContent.toByteArray(Charsets.UTF_8))
        }

        return downloadsFile
    }

    /**
     * Generates a fresh backup JSON and persists it to Downloads.
     */
    suspend fun createAndPersistBackupToDownloads(): File {
        val json = backupManager.createBackupJson()
        return saveBackupToDownloads(json)
    }

    /**
     * Validates database integrity prior to any future cloud synchronization.
     */
    suspend fun verifySyncReadiness(): Boolean {
        val audit = backupManager.performIntegrityAudit()
        return audit.isBalanced && audit.issues.isEmpty()
    }

    /**
     * Phase 4: Locates existing verified JSON backups across Downloads, internal backups/,
     * and cacheDir (sorted newest first) without modifying any SQLite records.
     */
    fun locateExistingVerifiedBackups(): List<File> {
        val candidates = mutableListOf<File>()
        val internalBackups = File(context.filesDir, "backups")
        if (internalBackups.exists()) {
            candidates.addAll(
                internalBackups.listFiles { _, name -> name.endsWith(".json", ignoreCase = true) }.orEmpty()
            )
        }
        val downloadsDir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS)
        if (downloadsDir != null && downloadsDir.exists()) {
            candidates.addAll(
                downloadsDir.listFiles { _, name ->
                    name.contains("SalzaStone", ignoreCase = true) && name.endsWith(".json", ignoreCase = true)
                }.orEmpty()
            )
        }
        candidates.addAll(
            context.cacheDir.listFiles { _, name ->
                (name.contains("salza", ignoreCase = true) || name.contains("backup", ignoreCase = true)) &&
                    name.endsWith(".json", ignoreCase = true)
            }.orEmpty()
        )
        return candidates
            .filter { it.exists() && it.isFile && it.length() > 0L }
            .distinctBy { it.absolutePath }
            .sortedByDescending { it.lastModified() }
    }

    /**
     * Phase 4: Executes a strictly read-only DRY RUN migration analysis from a JSON backup file.
     * Never modifies SQLite and never writes to Firebase.
     */
    fun runMigrationDryRunFromBackupFile(
        backupFile: File,
        orgId: String = "salza_hq"
    ): CloudMigrationDryRunEngine.MigrationDryRunReport {
        return CloudMigrationDryRunEngine.executeDryRunFromFile(backupFile, orgId)
    }

    /**
     * Phase 4: Executes a strictly read-only DRY RUN migration analysis from raw backup JSON.
     */
    fun runMigrationDryRunFromJson(
        backupJson: String,
        sourceLabel: String = "verified-backup-json",
        orgId: String = "salza_hq"
    ): CloudMigrationDryRunEngine.MigrationDryRunReport {
        return CloudMigrationDryRunEngine.executeDryRunFromJson(
            backupJsonString = backupJson,
            sourcePath = sourceLabel,
            orgId = orgId
        )
    }

    /**
     * Phase 4: Simulates running the idempotent migration script in DRY_RUN_ONLY mode.
     */
    suspend fun simulateMigrationDryRun(
        report: CloudMigrationDryRunEngine.MigrationDryRunReport,
        checkpoint: CloudMigrationScript.MigrationCheckpoint = CloudMigrationScript.MigrationCheckpoint(report.orgId)
    ): CloudMigrationScript.DryRunExecutionResult {
        return CloudMigrationScript.simulateDryRunExecution(
            plan = report.migrationPlan,
            checkpoint = checkpoint
        )
    }

    /**
     * Runs a read-only migration dry-run directly from live Android Room v6 tables (no manual JSON export needed).
     */
    suspend fun runLiveDatabaseMigrationDryRun(
        orgId: String = CloudAuthManager.TARGET_ORG_ID,
        actorUid: String? = null,
        actorEmail: String? = null
    ): CloudMigrationDryRunEngine.MigrationDryRunReport {
        return CloudMigrationDryRunEngine.executeDryRunFromDatabase(
            db = db,
            orgId = orgId,
            migrationActorUid = actorUid,
            migrationActorEmail = actorEmail
        )
    }

    suspend fun compareRoomWithRemoteFirestore(
        report: CloudMigrationDryRunEngine.MigrationDryRunReport,
        firestore: com.google.firebase.firestore.FirebaseFirestore = defaultNamedFirestore()
    ): CloudMigrationScript.PreMigrationDiffManifest {
        val checkpoint = loadMigrationCheckpoint(report.orgId)
        return CloudMigrationScript.compareLocalPlanAgainstFirestore(
            plan = report.migrationPlan,
            firestore = firestore,
            checkpoint = checkpoint
        )
    }

    fun getMigrationCheckpointFile(orgId: String = CloudAuthManager.TARGET_ORG_ID): File {
        return CloudMigrationScript.checkpointFile(context, orgId)
    }

    fun loadMigrationCheckpoint(orgId: String = CloudAuthManager.TARGET_ORG_ID): CloudMigrationScript.MigrationCheckpoint {
        return CloudMigrationScript.loadCheckpointFromFile(getMigrationCheckpointFile(orgId), orgId)
    }

    fun clearMigrationCheckpoint(orgId: String = CloudAuthManager.TARGET_ORG_ID): Boolean {
        val file = getMigrationCheckpointFile(orgId)
        return !file.exists() || file.delete()
    }

    suspend fun executeGuardedLiveMigrationFromRoom(
        authManager: CloudAuthManager = CloudAuthManager.fromContext(context),
        firestoreOverride: com.google.firebase.firestore.FirebaseFirestore? = null,
        orgId: String = CloudAuthManager.TARGET_ORG_ID,
        allowEmulatorWrite: Boolean = false
    ): CloudMigrationScript.LiveMigrationResult {
        val identity = authManager.getCurrentIdentity()
        val report = runLiveDatabaseMigrationDryRun(
            orgId = orgId,
            actorUid = identity?.uid,
            actorEmail = identity?.email
        )
        val cpFile = getMigrationCheckpointFile(orgId)
        val checkpoint = CloudMigrationScript.loadCheckpointFromFile(cpFile, orgId)
        val firestore = firestoreOverride ?: defaultNamedFirestore()
        return CloudMigrationScript.executeLiveMigration(
            plan = report.migrationPlan,
            authManager = authManager,
            firestore = firestore,
            checkpoint = checkpoint,
            checkpointFile = cpFile,
            allowEmulatorWrite = allowEmulatorWrite
        )
    }

    private fun defaultNamedFirestore(): com.google.firebase.firestore.FirebaseFirestore {
        val dbId = context.getString(com.example.R.string.firestore_database_id).trim()
        require(dbId.isNotEmpty() && dbId != "(default)") {
            "Refusing '(default)' Firestore database; named database is required."
        }
        return com.google.firebase.firestore.FirebaseFirestore.getInstance(dbId)
    }
}
