package com.example

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.example.data.cloud.CloudSyncManager
import com.example.data.database.InitialDataSeeder
import com.example.data.database.SalzaDatabase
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
class Phase2CloudSyncPreparationTest {

    private lateinit var context: Context
    private lateinit var db: SalzaDatabase
    private lateinit var repository: SalzaRepository
    private lateinit var cloudSyncManager: CloudSyncManager

    @Before
    fun setup() = runBlocking {
        context = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(context, SalzaDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        repository = SalzaRepository(db)
        InitialDataSeeder.seedIfEmpty(db, repository.accountingEngine)
        cloudSyncManager = CloudSyncManager(context, db)
    }

    @After
    fun teardown() {
        if (::db.isInitialized && db.isOpen) {
            db.close()
        }
    }

    @Test
    fun testPhase2CloudSyncPreparationAndDownloadsBackup() = runBlocking {
        // 1. Verify sync readiness via integrity audit
        val isReady = cloudSyncManager.verifySyncReadiness()
        assertTrue("Database must be balanced and ready for cloud sync preparation", isReady)

        // 2. Test saving backup JSON permanently (Downloads + Cache)
        val json = cloudSyncManager.createAndPersistBackupToDownloads()
        assertNotNull("Backup file must be created", json)
        assertTrue("Backup file must exist on disk", json.exists())
        assertTrue("Backup file must have content", json.length() > 0L)

        // 3. Confirm Room SQLite remains sole active source of truth
        val accounts = db.accountDao().getAllAccountsSync()
        assertTrue("Room SQLite must contain active chart of accounts", accounts.isNotEmpty())
        assertEquals(20, accounts.size)

        println("=== PHASE 2 CLOUD SYNC PREPARATION PASSED ===")
        println("Backup persisted at: ${json.absolutePath} (${json.length()} bytes)")
        println("Room SQLite verified as active source of truth.")
    }
}
