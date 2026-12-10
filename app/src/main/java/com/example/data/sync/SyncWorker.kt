package com.example.data.sync

import android.content.Context
import androidx.work.BackoffPolicy
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.Data
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import com.example.di.AppContainer
import kotlinx.coroutines.flow.first
import java.util.concurrent.TimeUnit

/**
 * WorkManager background worker that executes bidirectional offline-first sync
 * (pushing topologically ordered outbox changes and pulling remote owner updates
 * while preserving unpushed local edits and append-only ledger/audit integrity).
 */
class SyncWorker(
    appContext: Context,
    params: WorkerParameters
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val container = AppContainer.sharedInstance(applicationContext)
        val ownerId = inputData.getString(KEY_OWNER_ID).orEmpty().ifBlank {
            container.vaultPreferences.sessionFlow.first().ownerId
        }
        if (ownerId.isBlank()) {
            return Result.success()
        }
        return try {
            val outcome = container.cloudSyncCoordinator.syncBidirectional(
                db = container.database,
                localOwnerId = ownerId
            )
            if (outcome.backendStatus == SyncBackendStatus.ERROR_RETRYABLE) {
                Result.retry()
            } else {
                Result.success()
            }
        } catch (_: Exception) {
            Result.retry()
        }
    }

    companion object {
        const val KEY_OWNER_ID = "owner_id"
    }
}

object SyncScheduler {
    private const val UNIQUE_SYNC_WORK = "bizchefs_one_cloud_sync"
    const val UNIQUE_PERIODIC_SYNC_WORK = "bizchefs_one_cloud_sync_periodic"

    fun enqueueOneTime(context: Context, ownerId: String) {
        if (ownerId.isBlank()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val request = OneTimeWorkRequestBuilder<SyncWorker>()
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString(SyncWorker.KEY_OWNER_ID, ownerId).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 15L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniqueWork(UNIQUE_SYNC_WORK, ExistingWorkPolicy.REPLACE, request)
    }

    fun schedulePeriodic(context: Context, ownerId: String, repeatIntervalHours: Long = 6L) {
        if (ownerId.isBlank()) return
        val constraints = Constraints.Builder()
            .setRequiredNetworkType(NetworkType.CONNECTED)
            .build()
        val safeHours = repeatIntervalHours.coerceIn(1L, 24L)
        val request = PeriodicWorkRequestBuilder<SyncWorker>(safeHours, TimeUnit.HOURS)
            .setConstraints(constraints)
            .setInputData(Data.Builder().putString(SyncWorker.KEY_OWNER_ID, ownerId).build())
            .setBackoffCriteria(BackoffPolicy.EXPONENTIAL, 30L, TimeUnit.SECONDS)
            .build()
        WorkManager.getInstance(context.applicationContext)
            .enqueueUniquePeriodicWork(UNIQUE_PERIODIC_SYNC_WORK, ExistingPeriodicWorkPolicy.KEEP, request)
    }

    fun cancelPeriodic(context: Context) {
        WorkManager.getInstance(context.applicationContext)
            .cancelUniqueWork(UNIQUE_PERIODIC_SYNC_WORK)
    }
}
