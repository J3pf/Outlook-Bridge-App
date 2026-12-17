package dev.j3pf.outlookbridge.sync

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.calendar.CalendarMappingStore
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.ports.CalendarApplyOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarReconcileOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.RelayWebSocketClient
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import dev.j3pf.outlookbridge.domain.ports.WsClientEvent
import dev.j3pf.outlookbridge.notifications.NotificationOutboxProcessor
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.Job
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.flow
import kotlinx.coroutines.withTimeout
import org.robolectric.Shadows.shadowOf
import java.util.concurrent.atomic.AtomicInteger
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.runTest
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class SyncCoordinatorTest {

    private lateinit var db: OutlookBridgeDatabase
    private lateinit var localEventStore: RoomLocalEventStore
    private lateinit var mappingStore: CalendarMappingStore
    private lateinit var apiClient: FakeRelayApiClient
    private lateinit var wsClient: FakeRelayWebSocketClient
    private lateinit var calendarAdapter: FakeCalendarSyncAdapter
    private lateinit var notificationDispatcher: FakeNotificationDispatcher
    private lateinit var tokenStore: FakeTokenStore
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var coordinatorScope: CoroutineScope
    private lateinit var coordinator: SyncCoordinator

    @Before
    fun setup() {
        val context = ApplicationProvider.getApplicationContext<Context>()
        db = Room.inMemoryDatabaseBuilder(context, OutlookBridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        localEventStore = RoomLocalEventStore(db)
        mappingStore = RoomCalendarMappingStore(RoomCalendarMappingRepository(db.calendarMappingDao()))
        apiClient = FakeRelayApiClient()
        wsClient = FakeRelayWebSocketClient()
        calendarAdapter = FakeCalendarSyncAdapter()
        notificationDispatcher = FakeNotificationDispatcher()
        tokenStore = FakeTokenStore("valid-token")
        settingsStore = FakeSettingsStore(
            AppSettings(
                relayBaseUrl = "https://relay.example.com",
                deviceId = "android-test-device",
                backgroundServiceEnabled = true,
                selectedCalendarId = 1L,
                selectedCalendarAccountName = "OutlookBridgeLocal",
                selectedCalendarAccountType = "LOCAL",
                mailNotificationsEnabled = true,
                calendarSyncEnabled = true,
                hidePreviewOnLockScreen = false,
            ),
        )
        coordinatorScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        coordinator = SyncCoordinator(
            apiClient = apiClient,
            webSocketClient = wsClient,
            localEventStore = localEventStore,
            calendarSyncAdapter = calendarAdapter,
            notificationDispatcher = notificationDispatcher,
            outboxProcessor = NotificationOutboxProcessor(localEventStore, notificationDispatcher),
            tokenStore = tokenStore,
            settingsStore = settingsStore,
            nowIsoProvider = { "2026-12-15T12:30:00.000Z" },
            scope = coordinatorScope,
            markReadRetryScheduler = { markReadRetrySchedules++ },
        )
    }

    private var markReadRetrySchedules = 0

    @After
    fun tearDown() {
        runBlocking {
            coordinator.shutdownAndJoin()
            coordinatorScope.cancel()
            coordinatorScope.coroutineContext[Job]?.join()
        }
        db.close()
    }

    @Test
    fun `refresh paginates full mail snapshot and never downloads attachment blobs`() = runTest {
        localEventStore.upsertMailSnapshot(listOf(mailItem("deleted-key", updatedSeq = 1L)))
        val received = mailEvent(1, "received", "received-key").copy(
            payload = (mailEvent(1, "received", "received-key").payload as RelayEventPayload.MailReceived)
                .copy(mailKey = "received-key", updatedSeq = 1L),
        )
        val silentUpsert = RelayEvent(
            seq = 2,
            eventId = "upsert",
            dedupeKey = "upsert-key",
            type = RelayEventType.MailUpsert,
            occurredAt = "2026-12-15T12:00:00Z",
            receivedAt = "2026-12-15T12:00:01Z",
            payload = RelayEventPayload.MailUpsert(
                mailKey = "silent-key",
                subject = "Backfilled silently",
                receivedTime = "2026-12-15T11:00:00Z",
                unread = true,
                isNew = false,
                notify = false,
                updatedSeq = 2L,
            ),
        )
        val deleted = RelayEvent(
            seq = 3,
            eventId = "delete",
            dedupeKey = "delete-key",
            type = RelayEventType.MailDelete,
            occurredAt = "2026-12-15T12:01:00Z",
            receivedAt = "2026-12-15T12:01:01Z",
            payload = RelayEventPayload.MailDelete(mailKey = "deleted-key"),
        )
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(
            EventsPage(listOf(received, silentUpsert, deleted), false, 3L),
        )
        val firstPage = (0 until 500).map { index ->
            mailItem("snapshot-$index", updatedSeq = index + 1L).copy(
                receivedTime = "2026-12-15T12:${(index % 60).toString().padStart(2, '0')}:00Z",
                attachments = listOf(
                    dev.j3pf.outlookbridge.domain.model.MailAttachment(
                        "attachment-$index", "file.pdf", "application/pdf", cached = true, blobId = "blob-$index",
                    ),
                ),
            )
        }
        apiClient.mailSnapshotPages[null to null] = RelayCallResult.Success(MailSnapshotPage(firstPage, 500L))
        apiClient.mailSnapshotPages[firstPage.last().receivedTime to firstPage.last().updatedSeq] =
            RelayCallResult.Success(MailSnapshotPage(listOf(mailItem("snapshot-last", 501L)), 501L))

        val result = coordinator.refreshNow(triggerCalendarSnapshot = false)

        assertTrue(result is SyncCycleResult.Success)
        assertEquals(2, apiClient.requestedMailCursors.size)
        assertEquals(listOf(500, 500), apiClient.requestedMailLimits)
        assertEquals(listOf(false, false), apiClient.requestedMailIncludeDeleted)
        assertEquals(null to null, apiClient.requestedMailCursors[0])
        assertEquals(firstPage.last().receivedTime to firstPage.last().updatedSeq, apiClient.requestedMailCursors[1])
        assertEquals(0, apiClient.blobDownloads)
        assertEquals(3L, localEventStore.getLastSeq())
        assertEquals(1, notificationDispatcher.postedMailNotifications.size)
        assertEquals("received", notificationDispatcher.postedMailNotifications.single().eventId)
        assertFalse(localEventStore.observeMailByKey("silent-key").first()!!.isNew)
        assertEquals("Backfilled silently", localEventStore.observeMailByKey("silent-key").first()!!.subject)
        assertTrue(localEventStore.observeMailByKey("deleted-key").first()!!.deleted)
        assertTrue(localEventStore.observeRecentMail(600).first().none { it.mailKey == "deleted-key" })
        assertEquals(503, localEventStore.observeRecentMail(600).first().size)
    }

    @Test
    fun `mark read updates Room cancels notification and posts immediately`() = runTest {
        val initial = mailEvent(1, "read-event", "read-dedupe").copy(
            payload = (mailEvent(1, "read-event", "read-dedupe").payload as RelayEventPayload.MailReceived)
                .copy(mailKey = "read-mail", updatedSeq = 1L),
        )
        localEventStore.applyEventsAtomically(listOf(initial), advanceCursor = true)
        apiClient.markReadResult = RelayCallResult.Success(
            MarkReadResult(true, "read-mail", unread = false, isNew = false, commandId = "cmd", updatedSeq = 4L),
        )

        val result = coordinator.markMailAsRead("read-mail")

        assertTrue(result is RelayCallResult.Success<*>)
        assertFalse(localEventStore.observeMailByKey("read-mail").first()!!.unread)
        assertFalse(localEventStore.observeMailByKey("read-mail").first()!!.isNew)
        assertEquals(listOf("read-mail"), notificationDispatcher.cancelledMailKeys)
        assertEquals(listOf("read-mail" to true), apiClient.markReadRequests)
        assertTrue(localEventStore.getPendingMarkReadActions().isEmpty())
        assertEquals(4L, localEventStore.observeMailByKey("read-mail").first()!!.updatedSeq)
    }

    @Test
    fun `offline mark read keeps optimistic state and schedules WorkManager retry`() = runTest {
        val initial = mailEvent(1, "offline-read", "offline-read-dedupe").copy(
            payload = (mailEvent(1, "offline-read", "offline-read-dedupe").payload as RelayEventPayload.MailReceived)
                .copy(mailKey = "offline-mail", updatedSeq = 1L),
        )
        localEventStore.applyEventsAtomically(listOf(initial), advanceCursor = true)
        apiClient.markReadResult = RelayCallResult.Failure(RelayError.NetworkFailure("offline"))

        val result = coordinator.markMailAsRead("offline-mail")

        assertTrue(result is RelayCallResult.Failure)
        assertFalse(localEventStore.observeMailByKey("offline-mail").first()!!.unread)
        assertTrue(localEventStore.getPendingMarkReadActions().any { it.mailKey == "offline-mail" })
        assertEquals(1, markReadRetrySchedules)
    }

    @Test
    fun `refresh flushes pending mark read actions and reconciles success`() = runTest {
        val initial = mailEvent(1, "pending-read", "pending-read-key").copy(
            payload = (mailEvent(1, "pending-read", "pending-read-key").payload as RelayEventPayload.MailReceived)
                .copy(mailKey = "pending-read-mail", updatedSeq = 1L),
        )
        localEventStore.applyEventsAtomically(listOf(initial), advanceCursor = true)
        localEventStore.markMailReadOptimistic("pending-read-mail")
        apiClient.markReadResult = RelayCallResult.Success(
            MarkReadResult(true, "pending-read-mail", false, false, "command", 7L),
        )

        val result = coordinator.refreshNow(triggerCalendarSnapshot = false)

        assertTrue(result is SyncCycleResult.Success)
        assertEquals(listOf("pending-read-mail" to true), apiClient.markReadRequests)
        assertTrue(localEventStore.getPendingMarkReadActions().isEmpty())
        assertEquals(7L, localEventStore.observeMailByKey("pending-read-mail").first()!!.updatedSeq)
    }

    @Test
    fun `catch-up paginates using last returned event seq and ignores higher page or calendar lastSeq`() = runTest {
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(
            EventsPage(
                events = listOf(mailEvent(seq = 1, eventId = "e1", dedupeKey = "entry:1")),
                hasMore = true,
                lastSeq = 999L,
            ),
        )
        apiClient.pagesBySinceSeq[1L] = RelayCallResult.Success(
            EventsPage(
                events = listOf(mailEvent(seq = 4, eventId = "e4", dedupeKey = "entry:4")),
                hasMore = false,
                lastSeq = 999L,
            ),
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(
            CalendarSnapshot(items = emptyList(), lastSeq = 5000L),
        )

        val result = coordinator.refreshNow(triggerCalendarSnapshot = true)

        assertTrue(result is SyncCycleResult.Success)
        assertEquals(listOf(0L, 1L), apiClient.requestedSinceSeqs)
        assertEquals(4L, localEventStore.getLastSeq())
        assertEquals(4L, localEventStore.getLastAckSeq())
        assertEquals(listOf(4L), apiClient.postedAcks)
        assertEquals(2, notificationDispatcher.postedMailNotifications.size)
        assertEquals(2, localEventStore.observeRecentMail(10).first().size)
    }

    @Test
    fun `ws and rest overlap and out-of-order ws arrival deduplicate without skipping catch-up`() = runTest {
        localEventStore.applyEventsAtomically(
            listOf(mailEvent(seq = 10, eventId = "e10", dedupeKey = "entry:10")),
            advanceCursor = true,
        )
        localEventStore.markNotificationPosted("e10")

        // Pre-populate REST catch-up for seq 11..13 (where 13 overlaps with live WS frame 13 and same dedupeKey)
        apiClient.pagesBySinceSeq[10L] = RelayCallResult.Success(
            EventsPage(
                events = listOf(
                    mailEvent(seq = 11, eventId = "e11", dedupeKey = "entry:11"),
                    mailEvent(seq = 12, eventId = "e12", dedupeKey = "entry:12"),
                    mailEvent(seq = 13, eventId = "e13", dedupeKey = "entry:13"),
                    mailEvent(seq = 14, eventId = "e14-alt", dedupeKey = "entry:13"),
                ),
                hasMore = false,
                lastSeq = 14L,
            ),
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(CalendarSnapshot(emptyList(), 200L))

        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val job = backgroundScope.launch(dispatcher) {
            coordinator.runRealtimeSessionOnceForTest()
        }
        wsClient.emit(WsClientEvent.Connected)
        wsClient.emit(WsClientEvent.Frame(WsServerFrame.Hello(lastSeq = 500L, serverTime = "2026-12-15T12:00:00Z")))
        // Out-of-order WS event arrives while initial catch-up hasn't reached 13 yet
        wsClient.emit(WsClientEvent.Frame(WsServerFrame.Event(mailEvent(seq = 13, eventId = "e13", dedupeKey = "entry:13"))))
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(2_000) {
                while (localEventStore.getLastSeq() < 14L) {
                    delay(10)
                }
            }
        }
        advanceUntilIdle()

        // Cursor must be 14 (not 500 from hello), and e13 + e14-alt (same dedupeKey) produce only 1 notification for entry:13
        assertEquals(14L, localEventStore.getLastSeq())
        val mails = localEventStore.observeRecentMail(20).first()
        assertEquals(4, mails.size) // e10, e11, e12, e13
        assertEquals(3, notificationDispatcher.postedMailNotifications.size) // e11, e12, e13
        assertEquals(500L, coordinator.diagnostics.value.helloLastSeq)
        job.cancel()
    }

    @Test
    fun `sequence gap and daemon heartbeat update diagnostics without mail notifications`() = runTest {
        localEventStore.applyEventsAtomically(
            listOf(mailEvent(seq = 5, eventId = "e5", dedupeKey = "entry:5")),
            advanceCursor = true,
        )
        localEventStore.markNotificationPosted("e5")
        apiClient.pagesBySinceSeq[5L] = RelayCallResult.Success(
            EventsPage(
                events = listOf(
                    RelayEvent(
                        seq = 20,
                        eventId = "hb-20",
                        dedupeKey = "hb:20",
                        type = RelayEventType.DaemonHeartbeat,
                        occurredAt = "2026-12-15T12:15:00.000Z",
                        receivedAt = "2026-12-15T12:15:01.000Z",
                        payload = RelayEventPayload.DaemonHeartbeat(),
                    ),
                ),
                hasMore = false,
                lastSeq = 20L,
            ),
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(CalendarSnapshot(emptyList(), 20L))

        val result = coordinator.refreshNow(triggerCalendarSnapshot = true)
        assertTrue(result is SyncCycleResult.Success)
        val diag = localEventStore.getDiagnosticsState()
        assertTrue(diag.historyGapDetected)
        assertNotNull(diag.historyGapDetail)
        assertEquals("2026-12-15T12:15:00.000Z", diag.lastHeartbeatAt)
        assertEquals(0, notificationDispatcher.postedMailNotifications.size)
    }

    @Test
    fun `http 401 and ws 401 surface auth error, preserve cursor, and recover on token replacement`() = runTest {
        localEventStore.applyEventsAtomically(
            listOf(mailEvent(seq = 7, eventId = "e7", dedupeKey = "entry:7")),
            advanceCursor = true,
        )
        apiClient.pagesBySinceSeq[7L] = RelayCallResult.Failure(RelayError.Unauthorized("unauthorized"))

        val failed = coordinator.refreshNow(triggerCalendarSnapshot = false)
        assertTrue(failed is SyncCycleResult.AuthFailure)
        assertEquals(ConnectionState.AUTH_ERROR, coordinator.diagnostics.value.connectionState)
        assertEquals(7L, localEventStore.getLastSeq())
        assertTrue(apiClient.postedAcks.isEmpty())

        // Token replaced
        apiClient.pagesBySinceSeq[7L] = RelayCallResult.Success(
            EventsPage(listOf(mailEvent(seq = 8, eventId = "e8", dedupeKey = "entry:8")), false, 8L),
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(CalendarSnapshot(emptyList(), 8L))
        coordinator.onTokenReplaced("new-valid-token")

        assertEquals("new-valid-token", tokenStore.getToken())
        assertEquals(8L, localEventStore.getLastSeq())
        assertEquals(ConnectionState.CONNECTED, coordinator.diagnostics.value.connectionState)
    }

    @Test
    fun `ws upgrade 401 transitions to AUTH_ERROR without throwing`() = runTest {
        val dispatcher = UnconfinedTestDispatcher(testScheduler)
        val job = backgroundScope.launch(dispatcher) {
            coordinator.runRealtimeSessionOnceForTest()
        }
        wsClient.emit(WsClientEvent.AuthRejected(401, "unauthorized"))
        advanceUntilIdle()

        assertEquals(ConnectionState.AUTH_ERROR, coordinator.diagnostics.value.connectionState)
        assertFalse(localEventStore.getDiagnosticsState().lastError.isNullOrBlank())
        job.cancel()
    }

    @Test
    fun `calendar provider errors and denied permissions surface diagnostics without losing mail cursor`() = runTest {
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(
            EventsPage(
                events = listOf(
                    mailEvent(seq = 1, eventId = "e1", dedupeKey = "entry:1"),
                    RelayEvent(
                        seq = 2,
                        eventId = "cal-2",
                        dedupeKey = "cal:2",
                        type = RelayEventType.CalendarUpsert,
                        occurredAt = "2026-12-15T12:00:00.000Z",
                        receivedAt = "2026-12-15T12:00:01.000Z",
                        payload = RelayEventPayload.CalendarUpsert(
                            calendarKey = "k1",
                            globalAppointmentId = "g1",
                            entryId = null,
                            subject = "Standup",
                            startUtc = "2026-12-15T14:00:00.000Z",
                            endUtc = "2026-12-15T14:30:00.000Z",
                            allDay = false,
                            location = null,
                            organizer = null,
                            bodyPreview = null,
                            isRecurring = false,
                            meetingStatus = 1,
                            responseStatus = 3,
                            busyStatus = 2,
                            reminderMinutes = 15,
                        ),
                    ),
                ),
                hasMore = false,
                lastSeq = 2L,
            ),
        )
        calendarAdapter.targetResult = CalendarTargetResult.PermissionDenied

        val result = coordinator.refreshNow(triggerCalendarSnapshot = true)
        assertTrue(result is SyncCycleResult.Success)
        assertEquals(2L, localEventStore.getLastSeq())
        assertEquals(1, notificationDispatcher.postedMailNotifications.size)
        assertTrue(localEventStore.getDiagnosticsState().lastError?.contains("calendar", ignoreCase = true) == true)
    }

    @Test
    fun `onNetworkAvailable triggers catch-up sync when background service is enabled`() = runTest {
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(
            EventsPage(listOf(mailEvent(seq = 1, eventId = "net-1", dedupeKey = "entry:net-1")), false, 1L),
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(CalendarSnapshot(emptyList(), 1L))

        val context = ApplicationProvider.getApplicationContext<Context>()
        val monitor = ConnectivityMonitor(context) {
            coordinator.onNetworkAvailable()
        }
        monitor.register()
        coordinator.startRealtimeSync()
        wsClient.emit(WsClientEvent.Connected)
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(2_000) {
                while (localEventStore.getLastSeq() < 1L) {
                    delay(10)
                }
            }
        }
        assertEquals(1L, localEventStore.getLastSeq())

        apiClient.pagesBySinceSeq[1L] = RelayCallResult.Success(
            EventsPage(listOf(mailEvent(seq = 2, eventId = "net-2", dedupeKey = "entry:net-2")), false, 2L),
        )
        coordinator.onNetworkAvailable()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(2_000) {
                while (localEventStore.getLastSeq() < 2L) {
                    delay(10)
                }
            }
        }
        monitor.unregister()
        coordinator.stopRealtimeSync()

        assertEquals(2L, localEventStore.getLastSeq())
        assertEquals(2, notificationDispatcher.postedMailNotifications.size)
    }

    @Test
    fun `ws reconnect backoff does not reset on hello alone when socket drops immediately`() = runTest {
        val attempts = AtomicInteger(0)
        val recordedDelays = mutableListOf<Long>()
        val flappingWs = object : RelayWebSocketClient {
            override fun connect(baseUrl: String, token: String): Flow<WsClientEvent> = flow {
                attempts.incrementAndGet()
                emit(WsClientEvent.Connected)
                emit(WsClientEvent.Frame(WsServerFrame.Hello(lastSeq = 5L, serverTime = "2026-12-15T12:00:00Z")))
                emit(WsClientEvent.Disconnected("dropped immediately", isError = true))
            }
            override suspend fun sendAck(deviceId: String, lastAckSeq: Long) = true
            override suspend fun sendPing() = true
            override fun close() = Unit
        }
        // Fail REST catch-up so initialCatchUpDone never becomes true, simulating unstable flap
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Failure(RelayError.NetworkFailure("offline"))
        val flapScope = CoroutineScope(SupervisorJob() + kotlinx.coroutines.Dispatchers.IO)
        lateinit var flapCoordinator: SyncCoordinator
        flapCoordinator = SyncCoordinator(
            apiClient = apiClient,
            webSocketClient = flappingWs,
            localEventStore = localEventStore,
            calendarSyncAdapter = calendarAdapter,
            notificationDispatcher = notificationDispatcher,
            outboxProcessor = NotificationOutboxProcessor(localEventStore, notificationDispatcher),
            tokenStore = tokenStore,
            settingsStore = settingsStore,
            scope = flapScope,
            backoffSleeper = { delayMs, _ ->
                recordedDelays += delayMs
                if (recordedDelays.size >= 4) {
                    flapCoordinator.stopRealtimeSync()
                }
            },
        )
        try {
            flapCoordinator.startRealtimeSync()
            kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
                withTimeout(2_000) {
                    while (recordedDelays.size < 4) {
                        delay(10)
                    }
                }
            }
            assertEquals(4, attempts.get())
            assertTrue("Expected exponential growth despite Hello, got $recordedDelays", recordedDelays[1] > recordedDelays[0])
            assertTrue("Expected exponential growth at attempt 2, got $recordedDelays", recordedDelays[2] > recordedDelays[1])
            assertTrue("Expected delays capped at 60s, got $recordedDelays", recordedDelays.all { it <= 60_000L })
        } finally {
            flapCoordinator.shutdown()
            flapScope.cancel()
        }
    }

    @Test
    fun `concurrent ws calendar upsert and snapshot reconcile serialize calendar adapter mutations`() = runTest {
        val concurrentCounter = AtomicInteger(0)
        val maxConcurrent = AtomicInteger(0)
        val trackingAdapter = object : CalendarSyncAdapter {
            override suspend fun listWritableCalendars() = CalendarListResult.Success(emptyList())
            override suspend fun ensureOrCreateTargetCalendar(preferredCalendarId: Long?) =
                CalendarTargetResult.Ready(CalendarTarget(1L, "Outlook Bridge", "OutlookBridgeLocal", "LOCAL", true, true))

            override suspend fun applyCalendarEvent(target: CalendarTarget, input: CalendarUpsertSyncInput): CalendarApplyOutcome {
                val now = concurrentCounter.incrementAndGet()
                maxConcurrent.accumulateAndGet(now, ::maxOf)
                delay(25)
                concurrentCounter.decrementAndGet()
                return CalendarApplyOutcome.Inserted(10L)
            }

            override suspend fun deleteCalendarEvent(target: CalendarTarget, input: CalendarDeleteSyncInput) =
                CalendarDeleteOutcome.Deleted

            override suspend fun reconcileSnapshot(target: CalendarTarget, snapshot: CalendarSnapshot): CalendarReconcileOutcome {
                val now = concurrentCounter.incrementAndGet()
                maxConcurrent.accumulateAndGet(now, ::maxOf)
                delay(25)
                concurrentCounter.decrementAndGet()
                return CalendarReconcileOutcome(1, 0, emptyList())
            }
        }
        val calCoordinator = SyncCoordinator(
            apiClient = apiClient,
            webSocketClient = wsClient,
            localEventStore = localEventStore,
            calendarSyncAdapter = trackingAdapter,
            notificationDispatcher = notificationDispatcher,
            outboxProcessor = NotificationOutboxProcessor(localEventStore, notificationDispatcher),
            tokenStore = tokenStore,
            settingsStore = settingsStore,
            scope = coordinatorScope,
        )
        apiClient.calendarSnapshotResult = RelayCallResult.Success(
            CalendarSnapshot(
                listOf(
                    CalendarSnapshotItem(
                        calendarKey = "k|1",
                        globalAppointmentId = "k",
                        entryId = null,
                        subject = "Sync",
                        startUtc = "2026-12-15T14:00:00Z",
                        endUtc = "2026-12-15T15:00:00Z",
                        allDay = false,
                        location = null,
                        organizer = null,
                        bodyPreview = null,
                        isRecurring = false,
                        meetingStatus = 1,
                        responseStatus = 3,
                        busyStatus = 2,
                        reminderMinutes = 15,
                        deleted = false,
                        contentHash = "h1",
                        updatedSeq = 1L,
                        updatedAt = "2026-12-15T14:00:00Z",
                    ),
                ),
                1L,
            ),
        )
        val calEvent = RelayEvent(
            seq = 1L,
            eventId = "cal-evt-1",
            dedupeKey = "cal:k|1",
            type = RelayEventType.CalendarUpsert,
            occurredAt = "2026-12-15T12:00:00Z",
            receivedAt = "2026-12-15T12:00:01Z",
            payload = RelayEventPayload.CalendarUpsert(
                calendarKey = "k|1",
                globalAppointmentId = "k",
                entryId = null,
                subject = "Sync",
                startUtc = "2026-12-15T14:00:00Z",
                endUtc = "2026-12-15T15:00:00Z",
                allDay = false,
                location = null,
                organizer = null,
                bodyPreview = null,
                isRecurring = false,
                meetingStatus = 1,
                responseStatus = 3,
                busyStatus = 2,
                reminderMinutes = 15,
            ),
        )

        val job = backgroundScope.launch(UnconfinedTestDispatcher(testScheduler)) {
            calCoordinator.runRealtimeSessionOnceForTest()
        }
        val jobs = listOf(
            async(kotlinx.coroutines.Dispatchers.Default) {
                wsClient.emit(WsClientEvent.Frame(WsServerFrame.Event(calEvent)))
            },
            async(kotlinx.coroutines.Dispatchers.Default) {
                calCoordinator.refreshNow(triggerCalendarSnapshot = true)
            },
        )
        jobs.awaitAll()
        advanceUntilIdle()
        assertEquals(1, maxConcurrent.get())
        job.cancel()
        calCoordinator.shutdown()
    }

    @Test
    fun `app foreground starts live sync and background stops it when service is disabled`() = runTest {
        settingsStore.updateBackgroundServiceEnabled(false)

        coordinator.onAppForeground()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(2_000) {
                while (wsClient.connectAttempts.get() == 0) delay(10)
            }
        }
        assertEquals(1, wsClient.connectAttempts.get())
        assertEquals(0, notificationDispatcher.relayStatusUpdates.size)

        coordinator.onAppBackground()
        kotlinx.coroutines.withContext(kotlinx.coroutines.Dispatchers.Default) {
            withTimeout(2_000) {
                while (wsClient.closeCalls.get() == 0) delay(10)
            }
        }
        assertEquals(1, wsClient.closeCalls.get())
        assertEquals(0, notificationDispatcher.relayStatusUpdates.size)
    }

    @Test
    fun `periodic mode avoids ongoing relay notification and alerts once after three consecutive failures`() = runTest {
        settingsStore.updateBackgroundServiceEnabled(false)
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Failure(RelayError.NetworkFailure("timeout"))

        coordinator.refreshNow(triggerCalendarSnapshot = false)
        coordinator.refreshNow(triggerCalendarSnapshot = false)
        assertEquals(0, notificationDispatcher.relayStatusUpdates.size)
        assertEquals(0, notificationDispatcher.failureAlerts.size)

        coordinator.refreshNow(triggerCalendarSnapshot = false)
        assertEquals(1, notificationDispatcher.failureAlerts.size)
        assertEquals(3, notificationDispatcher.failureAlerts.single().first)
        assertEquals(3, settingsStore.getSettings().consecutiveFailures)
        assertEquals(3, coordinator.diagnostics.value.consecutiveFailures)

        // 4th consecutive failure does not spam another alert
        coordinator.refreshNow(triggerCalendarSnapshot = false)
        assertEquals(1, notificationDispatcher.failureAlerts.size)

        // Recovery clears the alert and resets counter
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(EventsPage(emptyList(), false, 0L))
        apiClient.calendarSnapshotResult = RelayCallResult.Success(CalendarSnapshot(emptyList(), 0L))
        val recovered = coordinator.refreshNow(triggerCalendarSnapshot = false)
        assertTrue(recovered is SyncCycleResult.Success)
        assertEquals(1, notificationDispatcher.dismissedFailureAlerts)
        assertEquals(0, settingsStore.getSettings().consecutiveFailures)
        assertEquals(0, coordinator.diagnostics.value.consecutiveFailures)
        assertEquals(0, notificationDispatcher.relayStatusUpdates.size)
    }

    @Test
    fun `first sync deduplicates identical mail across events snapshot retries and mailKey entryId formats`() = runTest {
        val rawEntryId = "AAMk-first-sync-1"
        val receivedWithoutMailKey = mailEvent(1L, "evt-first-1", "dedupe-first-1").copy(
            payload = (mailEvent(1L, "evt-first-1", "dedupe-first-1").payload as RelayEventPayload.MailReceived)
                .copy(entryId = rawEntryId, mailKey = "", subject = "First sync welcome", updatedSeq = 1L),
        )
        val receivedSecondEventSameEntry = mailEvent(2L, "evt-first-2", "dedupe-first-2").copy(
            payload = (mailEvent(2L, "evt-first-2", "dedupe-first-2").payload as RelayEventPayload.MailReceived)
                .copy(entryId = " $rawEntryId ", mailKey = " $rawEntryId ", subject = "First sync welcome", updatedSeq = 2L),
        )
        apiClient.pagesBySinceSeq[0L] = RelayCallResult.Success(
            EventsPage(listOf(receivedWithoutMailKey, receivedSecondEventSameEntry), hasMore = false, lastSeq = 2L),
        )
        val canonicalSnapshotItem = mailItem("entry:$rawEntryId", updatedSeq = 2L).copy(
            entryId = rawEntryId,
            subject = "First sync welcome",
            unread = true,
            isNew = true,
        )
        apiClient.mailSnapshotPages[null to null] = RelayCallResult.Success(
            MailSnapshotPage(
                items = listOf(
                    canonicalSnapshotItem,
                    canonicalSnapshotItem.copy(mailKey = " entry:$rawEntryId "),
                ),
                lastSeq = 2L,
            ),
        )

        val firstSync = coordinator.refreshNow(triggerCalendarSnapshot = false)
        val retrySync = coordinator.refreshNow(triggerCalendarSnapshot = false)

        assertTrue(firstSync is SyncCycleResult.Success)
        assertTrue(retrySync is SyncCycleResult.Success)
        val inbox = localEventStore.observeRecentMail(100).first()
        assertEquals(1, inbox.size)
        assertEquals("entry:$rawEntryId", inbox.single().mailKey)
        assertEquals("First sync welcome", inbox.single().subject)
    }

    private fun mailItem(mailKey: String, updatedSeq: Long) = dev.j3pf.outlookbridge.domain.model.MailItem(
        mailKey = mailKey,
        entryId = mailKey,
        conversationId = null,
        folderName = "Inbox",
        subject = mailKey,
        senderName = "Sender",
        senderEmailAddress = null,
        receivedTime = "2026-12-15T12:00:00Z",
        unread = true,
        isNew = false,
        importance = 1,
        attachmentsCount = 0,
        attachments = emptyList(),
        body = null,
        bodyPreview = null,
        deleted = false,
        contentHash = "hash-$mailKey",
        updatedSeq = updatedSeq,
        updatedAt = "2026-12-15T12:00:01Z",
    )

    private fun mailEvent(seq: Long, eventId: String, dedupeKey: String) = RelayEvent(
        seq = seq,
        eventId = eventId,
        dedupeKey = dedupeKey,
        type = RelayEventType.MailReceived,
        occurredAt = "2026-12-15T12:00:00.000Z",
        receivedAt = "2026-12-15T12:00:01.000Z",
        payload = RelayEventPayload.MailReceived(
            entryId = "entry-$seq",
            conversationId = "conv-$seq",
            folderName = "Inbox",
            subject = "Subject $seq",
            senderName = "Sender $seq",
            senderEmailAddress = "sender$seq@example.com",
            receivedTime = "2026-12-15T12:00:00.000Z",
            unread = true,
            importance = 1,
            attachmentsCount = 0,
            body = "Body $seq",
            bodyPreview = "Preview $seq",
        ),
    )

    private class FakeRelayApiClient : RelayApiClient {
        val requestedSinceSeqs = mutableListOf<Long>()
        val requestedMailCursors = mutableListOf<Pair<String?, Long?>>()
        val requestedMailLimits = mutableListOf<Int>()
        val requestedMailIncludeDeleted = mutableListOf<Boolean>()
        val mailSnapshotPages = mutableMapOf<Pair<String?, Long?>, RelayCallResult<MailSnapshotPage>>()
        var blobDownloads = 0
        val postedAcks = mutableListOf<Long>()
        val markReadRequests = mutableListOf<Pair<String, Boolean>>()
        var markReadResult: RelayCallResult<MarkReadResult> =
            RelayCallResult.Success(MarkReadResult(true, "", false, false, "command", 0L))
        val pagesBySinceSeq = mutableMapOf<Long, RelayCallResult<EventsPage>>()
        var calendarSnapshotResult: RelayCallResult<CalendarSnapshot> =
            RelayCallResult.Success(CalendarSnapshot(emptyList(), 0L))

        override suspend fun checkHealth(baseUrl: String): RelayCallResult<HealthStatus> =
            RelayCallResult.Success(HealthStatus(true, "outlook-relay", "0.1.0", 10L, 0L, 1))

        override suspend fun fetchEvents(baseUrl: String, token: String, sinceSeq: Long, limit: Int): RelayCallResult<EventsPage> {
            requestedSinceSeqs += sinceSeq
            return pagesBySinceSeq[sinceSeq]
                ?: RelayCallResult.Success(EventsPage(emptyList(), false, sinceSeq))
        }

        override suspend fun fetchCalendarSnapshot(baseUrl: String, token: String, includeDeleted: Boolean): RelayCallResult<CalendarSnapshot> =
            calendarSnapshotResult

        override suspend fun markMailRead(
            baseUrl: String,
            token: String,
            mailKey: String,
            read: Boolean,
        ): RelayCallResult<MarkReadResult> {
            markReadRequests += mailKey to read
            return markReadResult
        }

        override suspend fun fetchMails(
            baseUrl: String,
            token: String,
            includeDeleted: Boolean,
            limit: Int,
            before: String?,
            beforeSeq: Long?,
        ): RelayCallResult<MailSnapshotPage> {
            requestedMailCursors += before to beforeSeq
            requestedMailLimits += limit
            requestedMailIncludeDeleted += includeDeleted
            return mailSnapshotPages[before to beforeSeq]
                ?: RelayCallResult.Success(MailSnapshotPage(emptyList(), 0L))
        }

        override suspend fun downloadBlob(
            baseUrl: String,
            token: String,
            blobId: String,
            destinationFile: java.io.File,
        ): RelayCallResult<dev.j3pf.outlookbridge.domain.model.DownloadedBlob> {
            blobDownloads++
            return RelayCallResult.Failure(RelayError.NetworkFailure("Unexpected blob download"))
        }

        override suspend fun postAck(baseUrl: String, token: String, deviceId: String, lastAckSeq: Long): RelayCallResult<AckReceipt> {
            postedAcks += lastAckSeq
            return RelayCallResult.Success(AckReceipt(true, lastAckSeq))
        }
    }

    private class FakeRelayWebSocketClient : RelayWebSocketClient {
        private val flow = MutableSharedFlow<WsClientEvent>(extraBufferCapacity = 16)
        val sentAcks = mutableListOf<Long>()
        val connectAttempts = AtomicInteger(0)
        val closeCalls = AtomicInteger(0)
        override fun connect(baseUrl: String, token: String): Flow<WsClientEvent> {
            connectAttempts.incrementAndGet()
            return flow
        }
        suspend fun emit(event: WsClientEvent) = flow.emit(event)
        override suspend fun sendAck(deviceId: String, lastAckSeq: Long): Boolean {
            sentAcks += lastAckSeq
            return true
        }
        override suspend fun sendPing(): Boolean = true
        override fun close() {
            closeCalls.incrementAndGet()
        }
    }

    private class FakeCalendarSyncAdapter : CalendarSyncAdapter {
        var targetResult: CalendarTargetResult = CalendarTargetResult.Ready(
            CalendarTarget(1L, "Outlook Bridge", "OutlookBridgeLocal", "LOCAL", true, true, true),
        )
        override suspend fun listWritableCalendars(): CalendarListResult = CalendarListResult.Success(emptyList())
        override suspend fun ensureOrCreateTargetCalendar(preferredCalendarId: Long?): CalendarTargetResult = targetResult
        override suspend fun applyCalendarEvent(target: CalendarTarget, input: CalendarUpsertSyncInput): CalendarApplyOutcome =
            CalendarApplyOutcome.Inserted(100L)
        override suspend fun deleteCalendarEvent(target: CalendarTarget, input: CalendarDeleteSyncInput): CalendarDeleteOutcome =
            CalendarDeleteOutcome.Deleted
        override suspend fun reconcileSnapshot(target: CalendarTarget, snapshot: CalendarSnapshot): CalendarReconcileOutcome =
            CalendarReconcileOutcome(snapshot.items.count { !it.deleted }, snapshot.items.count { it.deleted }, emptyList())
    }

    private class FakeNotificationDispatcher : NotificationDispatcher {
        val postedMailNotifications = mutableListOf<NotificationOutboxEntry>()
        val relayStatusUpdates = mutableListOf<String>()
        val cancelledMailKeys = mutableListOf<String>()
        val failureAlerts = mutableListOf<Pair<Int, String?>>()
        var dismissedFailureAlerts = 0
        override fun ensureChannels() = Unit
        override fun postMailNotification(entry: NotificationOutboxEntry, hidePreviewOnLockScreen: Boolean): Boolean {
            postedMailNotifications += entry
            return true
        }
        override fun cancelMailNotifications(mailKey: String, notificationIds: List<Int>) {
            cancelledMailKeys += mailKey
        }
        override fun postCalendarSyncSummary(updatedCount: Int, deletedCount: Int, errorMessage: String?) = Unit
        override fun updateRelayStatusNotification(statusText: String) {
            relayStatusUpdates += statusText
        }
        override fun postConnectionFailureAlert(attempts: Int, detail: String?) {
            failureAlerts += attempts to detail
        }
        override fun dismissConnectionFailureAlert() {
            dismissedFailureAlerts++
        }
    }

    private class FakeTokenStore(private var token: String?) : TokenStore {
        override suspend fun getToken(): String? = token
        override suspend fun saveToken(token: String) {
            this.token = token
        }
        override suspend fun clearToken() {
            this.token = null
        }
    }

    private class FakeSettingsStore(initial: AppSettings) : SettingsStore {
        private val state = MutableStateFlow(initial)
        override val settings: Flow<AppSettings> = state
        override suspend fun getSettings(): AppSettings = state.value
        override suspend fun updateRelayBaseUrl(url: String) {
            state.value = state.value.copy(relayBaseUrl = url)
        }
        override suspend fun updateBackgroundServiceEnabled(enabled: Boolean) {
            state.value = state.value.copy(backgroundServiceEnabled = enabled)
        }
        override suspend fun updateSelectedCalendar(calendarId: Long?, accountName: String?, accountType: String?) {
            state.value = state.value.copy(
                selectedCalendarId = calendarId,
                selectedCalendarAccountName = accountName,
                selectedCalendarAccountType = accountType,
            )
        }
        override suspend fun updateNotificationPrefs(mailEnabled: Boolean, calendarSyncEnabled: Boolean, hideLockScreenPreview: Boolean) {
            state.value = state.value.copy(
                mailNotificationsEnabled = mailEnabled,
                calendarSyncEnabled = calendarSyncEnabled,
                hidePreviewOnLockScreen = hideLockScreenPreview,
            )
        }
        override suspend fun updatePreferredLanguage(languageTag: String) {
            state.value = state.value.copy(preferredLanguage = languageTag)
        }
        override suspend fun recordConnectionFailure(): Int {
            val count = state.value.consecutiveFailures + 1
            state.value = state.value.copy(consecutiveFailures = count)
            return count
        }
        override suspend fun resetConnectionFailures() {
            state.value = state.value.copy(consecutiveFailures = 0)
        }
    }
}
