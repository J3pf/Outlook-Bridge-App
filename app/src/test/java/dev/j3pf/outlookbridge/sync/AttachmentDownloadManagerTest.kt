package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.data.local.AttachmentCacheStore
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.DownloadedBlob
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import kotlinx.coroutines.async
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import java.io.File

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class AttachmentDownloadManagerTest {
    private lateinit var database: OutlookBridgeDatabase
    private lateinit var localStore: RoomLocalEventStore
    private lateinit var cacheStore: AttachmentCacheStore
    private lateinit var api: FakeRelayApiClient
    private lateinit var manager: AttachmentDownloadManager

    @Before
    fun setUp() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        database = Room.inMemoryDatabaseBuilder(context, OutlookBridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        localStore = RoomLocalEventStore(database)
        cacheStore = AttachmentCacheStore(context)
        cacheStore.clearAll()
        api = FakeRelayApiClient()
        localStore.upsertMailSnapshot(listOf(mailItem(attachment())))
        manager = newManager()
    }

    @After
    fun tearDown() {
        database.close()
    }

    @Test
    fun `cached attachment downloads blob directly and updates Room metadata`() = runTest {
        val cachedAttachment = attachment().copy(cached = true, blobId = "blob-cached")
        api.downloadBytes = "cached bytes"

        val result = manager.requestAndDownload(MAIL_KEY, cachedAttachment)

        assertTrue(result is AttachmentDownloadState.Ready)
        assertEquals(listOf("blob-cached"), api.downloadedBlobIds)
        assertTrue(api.requestedAttachments.isEmpty())
        assertEquals("cached bytes", (result as AttachmentDownloadState.Ready).file.readText())
        val stored = localStore.observeMailByKey(MAIL_KEY).first()!!.attachments.single()
        assertTrue(stored.cached)
        assertEquals("blob-cached", stored.blobId)
        assertEquals(12L, stored.sizeBytes)
    }

    @Test
    fun `request ready response downloads blob and stores returned metadata`() = runTest {
        api.requestResults += RelayCallResult.Success(
            AttachmentRequestResult.Ready(
                blobId = "blob-ready",
                downloadUrl = "/v1/mobile/blobs/blob-ready",
                fileName = "ready.pdf",
                contentType = "application/pdf",
                sizeBytes = 42L,
            ),
        )

        val result = manager.requestAndDownload(MAIL_KEY, attachment())

        assertTrue(result is AttachmentDownloadState.Ready)
        assertEquals(listOf("blob-ready"), api.downloadedBlobIds)
        assertEquals(listOf(MAIL_KEY to ATTACHMENT_ID), api.requestedAttachments)
        val stored = localStore.observeMailByKey(MAIL_KEY).first()!!.attachments.single()
        assertTrue(stored.cached)
        assertEquals("blob-ready", stored.blobId)
        assertEquals(12L, stored.sizeBytes)
    }

    @Test
    fun `pending request completes from matching attachment ready frame`() = runTest {
        api.requestResults += RelayCallResult.Success(AttachmentRequestResult.Pending("command-1", MAIL_KEY, ATTACHMENT_ID))
        manager = newManager(listOf(60_000L))
        manager.setWebSocketConnected(true)

        val download = async { manager.requestAndDownload(MAIL_KEY, attachment()) }
        runCurrent()
        assertTrue(manager.stateFor(MAIL_KEY, ATTACHMENT_ID).value is AttachmentDownloadState.Pending)
        manager.onAttachmentFrame(
            WsServerFrame.AttachmentReady(
                mailKey = MAIL_KEY,
                attachmentId = ATTACHMENT_ID,
                blobId = "blob-from-ws",
                fileName = "wire.pdf",
                contentType = "application/pdf",
                sizeBytes = 99L,
                downloadUrl = "/v1/mobile/blobs/blob-from-ws",
            ),
        )

        val result = download.await()
        assertTrue(result is AttachmentDownloadState.Ready)
        assertEquals(listOf("blob-from-ws"), api.downloadedBlobIds)
    }

    @Test
    fun `pending failure clears progress and a later request is retryable`() = runTest {
        api.requestResults += RelayCallResult.Success(AttachmentRequestResult.Pending("command-1", MAIL_KEY, ATTACHMENT_ID))
        api.requestResults += RelayCallResult.Success(
            AttachmentRequestResult.Ready("blob-retry", "/blob", "retry.pdf", "application/pdf", 5L),
        )
        manager = newManager(listOf(60_000L))
        manager.setWebSocketConnected(true)

        val first = async { manager.requestAndDownload(MAIL_KEY, attachment()) }
        runCurrent()
        manager.onAttachmentFrame(
            WsServerFrame.AttachmentFailed(MAIL_KEY, ATTACHMENT_ID, "command-1", "attachment_fetch_failed"),
        )
        val failed = first.await()
        assertTrue(failed is AttachmentDownloadState.Failed)
        assertFalse(manager.stateFor(MAIL_KEY, ATTACHMENT_ID).value is AttachmentDownloadState.Pending)

        val retry = manager.requestAndDownload(MAIL_KEY, attachment())
        assertTrue(retry is AttachmentDownloadState.Ready)
        assertEquals(2, api.requestedAttachments.size)
    }

    @Test
    fun `disconnected websocket falls back to attachment status polling`() = runTest {
        api.requestResults += RelayCallResult.Success(AttachmentRequestResult.Pending("command-1", MAIL_KEY, ATTACHMENT_ID))
        api.statusResults += RelayCallResult.Success(
            AttachmentStatusResult.Ready("blob-polled", "/blob", "polled.pdf", "application/pdf", 70L),
        )
        manager.setWebSocketConnected(false)

        val result = manager.requestAndDownload(MAIL_KEY, attachment())

        assertTrue(result is AttachmentDownloadState.Ready)
        assertEquals(1, api.statusCalls)
        assertEquals(listOf("blob-polled"), api.downloadedBlobIds)
    }

    private fun newManager(pollDelaysMillis: List<Long> = listOf(0L, 0L)) = AttachmentDownloadManager(
        apiClient = api,
        tokenStore = object : TokenStore {
            override suspend fun getToken() = "token"
            override suspend fun saveToken(token: String) = Unit
            override suspend fun clearToken() = Unit
        },
        settingsStore = object : SettingsStore {
            private val state = MutableStateFlow(AppSettings("https://relay.example", "device", false, null, null, null, false, false, false))
            override val settings: Flow<AppSettings> = state
            override suspend fun getSettings() = state.value
            override suspend fun updateRelayBaseUrl(url: String) = Unit
            override suspend fun updateBackgroundServiceEnabled(enabled: Boolean) = Unit
            override suspend fun updateSelectedCalendar(calendarId: Long?, accountName: String?, accountType: String?) = Unit
            override suspend fun updateNotificationPrefs(mailEnabled: Boolean, calendarSyncEnabled: Boolean, hideLockScreenPreview: Boolean) = Unit
        },
        localEventStore = localStore,
        attachmentCacheStore = cacheStore,
        temporaryDirectory = ApplicationProvider.getApplicationContext<Context>().cacheDir,
        pollDelaysMillis = pollDelaysMillis,
        delayBeforePoll = {},
    )

    private fun attachment() = MailAttachment(
        attachmentId = ATTACHMENT_ID,
        fileName = "report.pdf",
        contentType = "application/pdf",
        sizeBytes = 12L,
        downloadable = true,
    )

    private fun mailItem(attachment: MailAttachment) = dev.j3pf.outlookbridge.domain.model.MailItem(
        mailKey = MAIL_KEY,
        entryId = "entry-1",
        conversationId = null,
        folderName = "Inbox",
        subject = "Test",
        senderName = "Sender",
        senderEmailAddress = null,
        receivedTime = "2026-12-15T12:00:00Z",
        unread = true,
        isNew = false,
        importance = 1,
        attachmentsCount = 1,
        attachments = listOf(attachment),
        body = null,
        bodyPreview = null,
        deleted = false,
        contentHash = "hash",
        updatedSeq = 1L,
        updatedAt = "2026-12-15T12:00:01Z",
    )

    private class FakeRelayApiClient : RelayApiClient {
        val requestedAttachments = mutableListOf<Pair<String, String>>()
        val requestResults = ArrayDeque<RelayCallResult<AttachmentRequestResult>>()
        val statusResults = ArrayDeque<RelayCallResult<AttachmentStatusResult>>()
        val downloadedBlobIds = mutableListOf<String>()
        var statusCalls = 0
        var downloadBytes = "attachment bytes"

        override suspend fun checkHealth(baseUrl: String) = RelayCallResult.Success(HealthStatus(true, "relay", "1", 0L, 0L, 0))
        override suspend fun fetchEvents(baseUrl: String, token: String, sinceSeq: Long, limit: Int) = RelayCallResult.Success(EventsPage(emptyList(), false, sinceSeq))
        override suspend fun fetchCalendarSnapshot(baseUrl: String, token: String, includeDeleted: Boolean) = RelayCallResult.Success(CalendarSnapshot(emptyList(), 0L))
        override suspend fun postAck(baseUrl: String, token: String, deviceId: String, lastAckSeq: Long) = RelayCallResult.Success(AckReceipt(true, lastAckSeq))
        override suspend fun fetchMails(baseUrl: String, token: String, includeDeleted: Boolean, limit: Int, before: String?, beforeSeq: Long?) =
            RelayCallResult.Success(MailSnapshotPage(emptyList(), 0L))
        override suspend fun requestAttachment(baseUrl: String, token: String, mailKey: String, attachmentId: String): RelayCallResult<AttachmentRequestResult> {
            requestedAttachments += mailKey to attachmentId
            return requestResults.removeFirst()
        }
        override suspend fun fetchAttachmentStatus(baseUrl: String, token: String, mailKey: String, attachmentId: String): RelayCallResult<AttachmentStatusResult> {
            statusCalls++
            return statusResults.removeFirstOrNull() ?: RelayCallResult.Success(AttachmentStatusResult.Idle)
        }
        override suspend fun downloadBlob(baseUrl: String, token: String, blobId: String, destinationFile: File): RelayCallResult<DownloadedBlob> {
            downloadedBlobIds += blobId
            destinationFile.parentFile?.mkdirs()
            destinationFile.writeText(downloadBytes)
            return RelayCallResult.Success(DownloadedBlob(destinationFile, "application/pdf", 12L, null))
        }
    }

    private companion object {
        const val MAIL_KEY = "entry:mail-1"
        const val ATTACHMENT_ID = "attachment-1"
    }
}
