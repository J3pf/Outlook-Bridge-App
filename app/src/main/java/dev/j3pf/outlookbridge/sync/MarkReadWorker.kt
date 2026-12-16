package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.work.Constraints
import androidx.work.CoroutineWorker
import androidx.work.ExistingWorkPolicy
import androidx.work.NetworkType
import androidx.work.OneTimeWorkRequest
import androidx.work.OneTimeWorkRequestBuilder
import androidx.work.WorkManager
import androidx.work.WorkerParameters
import dev.j3pf.outlookbridge.OutlookBridgeApp
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import java.util.concurrent.TimeUnit

class MarkReadWorker(
    appContext: Context,
    params: WorkerParameters,
) : CoroutineWorker(appContext, params) {

    override suspend fun doWork(): Result {
        val dependencies = dependenciesOverrideForTest ?: run {
            val app = applicationContext as? OutlookBridgeApp ?: return Result.failure()
            Dependencies(
                apiClient = app.container.apiClient,
                localEventStore = app.container.localEventStore,
                settingsStore = app.container.settingsStore,
                tokenStore = app.container.tokenStore,
            )
        }
        val settings = dependencies.settingsStore.getSettings()
        val token = dependencies.tokenStore.getToken()
        if (settings.relayBaseUrl.isBlank() || token.isNullOrBlank()) return Result.retry()

        var shouldRetry = false
        for (action in dependencies.localEventStore.getPendingMarkReadActions()) {
            when (
                val result = dependencies.apiClient.markMailRead(
                    baseUrl = settings.relayBaseUrl,
                    token = token,
                    mailKey = action.mailKey,
                    read = action.read,
                )
            ) {
                is RelayCallResult.Success -> {
                    dependencies.localEventStore.reconcileMarkReadSuccess(action.mailKey, result.value.updatedSeq)
                }
                is RelayCallResult.Failure -> {
                    if (result.error is RelayError.NotFound) {
                        dependencies.localEventStore.reconcileMarkReadSuccess(action.mailKey, updatedSeq = null)
                    } else {
                        dependencies.localEventStore.incrementPendingMarkReadAttempt(action.mailKey, result.error.message)
                        shouldRetry = true
                    }
                }
            }
        }
        return if (shouldRetry) Result.retry() else Result.success()
    }

    internal data class Dependencies(
        val apiClient: RelayApiClient,
        val localEventStore: LocalEventStore,
        val settingsStore: SettingsStore,
        val tokenStore: TokenStore,
    )

    companion object {
        private const val UNIQUE_WORK_NAME = "outlook_bridge_mark_read_retry"
        private const val INITIAL_BACKOFF_SECONDS = 30L

        @Volatile
        internal var dependenciesOverrideForTest: Dependencies? = null

        internal fun createWorkRequest(): OneTimeWorkRequest = OneTimeWorkRequestBuilder<MarkReadWorker>()
            .setConstraints(
                Constraints.Builder()
                    .setRequiredNetworkType(NetworkType.CONNECTED)
                    .build(),
            )
            .setBackoffCriteria(
                androidx.work.BackoffPolicy.EXPONENTIAL,
                INITIAL_BACKOFF_SECONDS,
                TimeUnit.SECONDS,
            )
            .build()

        fun enqueue(context: Context) {
            WorkManager.getInstance(context.applicationContext).enqueueUniqueWork(
                UNIQUE_WORK_NAME,
                ExistingWorkPolicy.APPEND_OR_REPLACE,
                createWorkRequest(),
            )
        }
    }
}
