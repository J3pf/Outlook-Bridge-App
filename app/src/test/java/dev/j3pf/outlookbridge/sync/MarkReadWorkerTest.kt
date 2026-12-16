package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import androidx.work.ListenableWorker
import androidx.work.NetworkType
import androidx.work.testing.TestListenableWorkerBuilder
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class MarkReadWorkerTest {
    private lateinit var database: OutlookBridgeDatabase
    private lateinit var store: RoomLocalEventStore
    private lateinit var api: FakeRelayApiClient

    @Before
    fun setUp() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, OutlookBridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        store = RoomLocalEventStore(database)
        api = FakeRelayApiClient()
    }

    @After
    fun tearDown() {
        MarkReadWorker.dependenciesOverrideForTest = null
        database.close()
    }

    @Test
    fun `worker retries offline without reverting optimistic read and reconciles on retry`() = runTest {
        store.upsertMailSnapshot(listOf(mailItem()))
        store.markMailReadOptimistic(MAIL_KEY)
        MarkReadWorker.dependenciesOverrideForTest = MarkReadWorker.Dependencies(
            apiClient = api,
            localEventStore = store,
            settingsStore = FakeSettingsStore(),
            tokenStore = FakeTokenStore(),
        )
        val context = ApplicationProvider.getApplicationContext<Context>()

        val firstAttempt = TestListenableWorkerBuilder.from(context, MarkReadWorker::class.java).build().doWork()

        assertTrue(firstAttempt is ListenableWorker.Result.Retry)
        assertFalse(store.observeMailByKey(MAIL_KEY).first()!!.unread)
        assertFalse(store.observeMailByKey(MAIL_KEY).first()!!.isNew)
        assertEquals(1, store.getPendingMarkReadActions().single().attempts)

        api.readResult = RelayCallResult.Success(
            MarkReadResult(true, MAIL_KEY, unread = false, isNew = false, commandId = "command-1", updatedSeq = 9L),
        )
        val retry = TestListenableWorkerBuilder.from(context, MarkReadWorker::class.java).build().doWork()

        assertTrue(retry is ListenableWorker.Result.Success)
        assertTrue(store.getPendingMarkReadActions().isEmpty())
        assertFalse(store.observeMailByKey(MAIL_KEY).first()!!.unread)
        assertEquals(9L, store.observeMailByKey(MAIL_KEY).first()!!.updatedSeq)
        assertEquals(listOf(MAIL_KEY, MAIL_KEY), api.markedMailKeys)
    }

    @Test
    fun `worker drops a pending action when Relay permanently reports missing mail`() = runTest {
        store.upsertMailSnapshot(listOf(mailItem()))
        store.markMailReadOptimistic(MAIL_KEY)
        api.readResult = RelayCallResult.Failure(RelayError.NotFound("not found"))
        MarkReadWorker.dependenciesOverrideForTest = MarkReadWorker.Dependencies(
            apiClient = api,
            localEventStore = store,
            settingsStore = FakeSettingsStore(),
            tokenStore = FakeTokenStore(),
        )
        val context = ApplicationProvider.getApplicationContext<Context>()

        val result = TestListenableWorkerBuilder.from(context, MarkReadWorker::class.java).build().doWork()

        assertTrue(result is ListenableWorker.Result.Success)
        assertTrue(store.getPendingMarkReadActions().isEmpty())
        assertFalse(store.observeMailByKey(MAIL_KEY).first()!!.unread)
    }

    @Test
    fun `worker uses connected network constraint`() {
        val request = MarkReadWorker.createWorkRequest()

        assertEquals(NetworkType.CONNECTED, request.workSpec.constraints.requiredNetworkType)
    }

    private fun mailItem() = dev.j3pf.outlookbridge.domain.model.MailItem(
        mailKey = MAIL_KEY,
        entryId = "entry-1",
        conversationId = null,
        folderName = "Inbox",
        subject = "Test",
        senderName = "Sender",
        senderEmailAddress = null,
        receivedTime = "2026-12-15T12:00:00Z",
        unread = true,
        isNew = true,
        importance = 1,
        attachmentsCount = 0,
        attachments = emptyList(),
        body = null,
        bodyPreview = null,
        deleted = false,
        contentHash = "hash",
        updatedSeq = 8L,
        updatedAt = "2026-12-15T12:00:01Z",
    )

    private class FakeRelayApiClient : RelayApiClient {
        val markedMailKeys = mutableListOf<String>()
        var readResult: RelayCallResult<MarkReadResult> =
            RelayCallResult.Failure(RelayError.NetworkFailure("offline"))

        override suspend fun checkHealth(baseUrl: String) =
            RelayCallResult.Success(HealthStatus(true, "relay", "1", 0L, 0L, 0))
        override suspend fun fetchEvents(baseUrl: String, token: String, sinceSeq: Long, limit: Int) =
            RelayCallResult.Success(EventsPage(emptyList(), false, sinceSeq))
        override suspend fun fetchCalendarSnapshot(baseUrl: String, token: String, includeDeleted: Boolean) =
            RelayCallResult.Success(CalendarSnapshot(emptyList(), 0L))
        override suspend fun postAck(baseUrl: String, token: String, deviceId: String, lastAckSeq: Long) =
            RelayCallResult.Success(AckReceipt(true, lastAckSeq))
        override suspend fun markMailRead(baseUrl: String, token: String, mailKey: String, read: Boolean): RelayCallResult<MarkReadResult> {
            markedMailKeys += mailKey
            return readResult
        }
    }

    private class FakeSettingsStore : SettingsStore {
        private val state = MutableStateFlow(
            AppSettings("https://relay.example", "device", false, null, null, null, false, false, false),
        )
        override val settings: Flow<AppSettings> = state
        override suspend fun getSettings() = state.value
        override suspend fun updateRelayBaseUrl(url: String) { state.value = state.value.copy(relayBaseUrl = url) }
        override suspend fun updateBackgroundServiceEnabled(enabled: Boolean) { state.value = state.value.copy(backgroundServiceEnabled = enabled) }
        override suspend fun updateSelectedCalendar(calendarId: Long?, accountName: String?, accountType: String?) = Unit
        override suspend fun updateNotificationPrefs(mailEnabled: Boolean, calendarSyncEnabled: Boolean, hideLockScreenPreview: Boolean) = Unit
    }

    private class FakeTokenStore : TokenStore {
        override suspend fun getToken() = "token"
        override suspend fun saveToken(token: String) = Unit
        override suspend fun clearToken() = Unit
    }

    private companion object {
        const val MAIL_KEY = "entry:mail-1"
    }
}
