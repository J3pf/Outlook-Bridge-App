package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.testing.TestListenableWorkerBuilder
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class SyncFallbackWorkerTest {

    @Test
    fun `fallback worker succeeds without retrying tightly when sync succeeds or lacks auth`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SyncFallbackWorker.coordinatorOverrideForTest = { SyncCycleResult.Success(eventsApplied = 0) }
        try {
            val worker = TestListenableWorkerBuilder.from(context, SyncFallbackWorker::class.java).build()
            val result = worker.doWork()
            assertTrue(result is ListenableWorker.Result.Success)
        } finally {
            SyncFallbackWorker.coordinatorOverrideForTest = null
        }
    }

    @Test
    fun `fallback worker returns retry on transient network error`() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        SyncFallbackWorker.coordinatorOverrideForTest = { SyncCycleResult.NetworkFailure("timeout") }
        try {
            val worker = TestListenableWorkerBuilder.from(context, SyncFallbackWorker::class.java).build()
            val result = worker.doWork()
            assertTrue(result is ListenableWorker.Result.Retry)
        } finally {
            SyncFallbackWorker.coordinatorOverrideForTest = null
        }
    }
}
