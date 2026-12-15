package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingPeriodicWorkPolicy
import androidx.work.NetworkType
import androidx.work.PeriodicWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.j3pf.outlookbridge.OutlookBridgeApp
import java.util.concurrent.TimeUnit

class SyncFallbackWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val override = coordinatorOverrideForTest
        val outcome = if (override != null) {
            override()
        } else {
            val app = applicationContext as? OutlookBridgeApp ?: return Result.failure()
            app.container.syncCoordinator.refreshNow(triggerCalendarSnapshot = true)
        }
        return when (outcome) {
            is SyncCycleResult.Success,
            is SyncCycleResult.AuthFailure,
            is SyncCycleResult.MissingConfig -> Result.success()
            is SyncCycleResult.NetworkFailure -> Result.retry()
        }
    }

    companion object {
        private const val UNIQUE_WORK_NAME = "outlook_bridge_periodic_fallback"

        @Volatile
        internal var coordinatorOverrideForTest: (suspend () -> SyncCycleResult)? = null

        fun ensureScheduled(context: Context) {
            val constraints = Constraints.Builder()
                .setRequiredNetworkType(NetworkType.CONNECTED)
                .build()
            val request = PeriodicWorkRequestBuilder<SyncFallbackWorker>(15, TimeUnit.MINUTES)
                .setConstraints(constraints)
                .build()
            WorkManager.getInstance(context).enqueueUniquePeriodicWork(
                UNIQUE_WORK_NAME,
                ExistingPeriodicWorkPolicy.KEEP,
                request,
            )
        }

        fun cancel(context: Context) {
            WorkManager.getInstance(context).cancelUniqueWork(UNIQUE_WORK_NAME)
        }
    }
}
