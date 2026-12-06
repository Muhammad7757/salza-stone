package com.example.data.cloud

import android.content.Context
import android.util.Log
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import java.util.concurrent.TimeUnit

/**
 * Schedules WorkManager-backed outbound cloud synchronization whenever Room v6 queues new changes
 * or when an authorized ADMIN user reconnects/authenticates.
 */
object SalzaSyncScheduler {
    private const val TAG = "SalzaSyncScheduler"
    const val UNIQUE_SYNC_WORK_NAME = "salza_cloud_outbound_sync"
    const val PERIODIC_SYNC_WORK_NAME = "salza_cloud_outbound_periodic_sync"
    const val TAG_OUTBOUND_SYNC = "salza_outbound_sync"

    fun buildConnectedConstraints(): Constraints = Constraints.Builder()
        .setRequiredNetworkType(NetworkType.CONNECTED)
        .build()

    fun enqueuePendingSync(
        context: Context?,
        replaceExisting: Boolean = false
    ): Boolean {
        val appContext = context?.applicationContext ?: return false
        return try {
            val request = OneTimeWorkRequestBuilder<SalzaSyncWorker>()
                .setConstraints(buildConnectedConstraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .addTag(TAG_OUTBOUND_SYNC)
                .build()

            val policy = if (replaceExisting) {
                ExistingWorkPolicy.REPLACE
            } else {
                ExistingWorkPolicy.KEEP
            }

            WorkManager.getInstance(appContext).enqueueUniqueWork(
                UNIQUE_SYNC_WORK_NAME,
                policy,
                request
            )
            true
        } catch (t: Throwable) {
            // In pure unit tests where WorkManager is not initialized, enqueue gracefully no-ops.
            Log.d(TAG, "WorkManager scheduling skipped (${t::class.java.simpleName}): ${t.message}")
            false
        }
    }

    fun schedulePeriodicCatchUpSync(context: Context?): Boolean {
        val appContext = context?.applicationContext ?: return false
        return try {
            val periodicRequest = PeriodicWorkRequestBuilder<SalzaSyncWorker>(
                15L,
                TimeUnit.MINUTES
            )
                .setConstraints(buildConnectedConstraints())
                .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
                .addTag(TAG_OUTBOUND_SYNC)
                .build()

            WorkManager.getInstance(appContext).enqueueUniquePeriodicWork(
                PERIODIC_SYNC_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                periodicRequest
            )
            true
        } catch (t: Throwable) {
            Log.d(TAG, "Periodic WorkManager scheduling skipped (${t::class.java.simpleName}): ${t.message}")
            false
        }
    }

    fun cancelScheduledSync(context: Context?) {
        val appContext = context?.applicationContext ?: return
        runCatching {
            val wm = WorkManager.getInstance(appContext)
            wm.cancelUniqueWork(UNIQUE_SYNC_WORK_NAME)
            wm.cancelUniqueWork(PERIODIC_SYNC_WORK_NAME)
        }
    }
}
