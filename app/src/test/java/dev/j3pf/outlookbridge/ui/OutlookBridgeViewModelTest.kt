package dev.j3pf.outlookbridge.ui

import android.content.Context
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.data.local.RoomLocalEventStore
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.ports.CalendarApplyOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarReconcileOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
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
import dev.j3pf.outlookbridge.sync.SyncCoordinator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.advanceUntilIdle
import kotlinx.coroutines.test.resetMain
import kotlinx.coroutines.test.runTest
import kotlinx.coroutines.test.setMain
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@OptIn(ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
class OutlookBridgeViewModelTest {

    private lateinit var db: OutlookBridgeDatabase
    private lateinit var localEventStore: RoomLocalEventStore
    private lateinit var apiClient: FakeApiClient
    private lateinit var calendarAdapter: FakeCalendarAdapter
    private lateinit var tokenStore: FakeTokenStore
    private lateinit var settingsStore: FakeSettingsStore
    private lateinit var coordinatorScope: CoroutineScope
    private lateinit var coordinator: SyncCoordinator
    private lateinit var viewModel: OutlookBridgeViewModel
    private lateinit var appContext: Context
    private lateinit var serviceController: FakeServiceController

    @Before
    fun setup() {
        val testDispatcher = UnconfinedTestDispatcher()
        Dispatchers.setMain(testDispatcher)
        appContext = ApplicationProvider.getApplicationContext()
        db = Room.inMemoryDatabaseBuilder(appContext, OutlookBridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        localEventStore = RoomLocalEventStore(db)
        apiClient = FakeApiClient()
        calendarAdapter = FakeCalendarAdapter()
        tokenStore = FakeTokenStore("secret-bearer-token-xyz")
        settingsStore = FakeSettingsStore()
        coordinatorScope = CoroutineScope(SupervisorJob() + UnconfinedTestDispatcher())
        val notifications = object : NotificationDispatcher {
            override fun ensureChannels() = Unit
            override fun postMailNotification(entry: dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry, hidePreviewOnLockScreen: Boolean) = true
            override fun postCalendarSyncSummary(updatedCount: Int, deletedCount: Int, errorMessage: String?) = Unit
            override fun updateRelayStatusNotification(statusText: String) = Unit
        }
        coordinator = SyncCoordinator(
            apiClient = apiClient,
            webSocketClient = object : RelayWebSocketClient {
                override fun connect(baseUrl: String, token: String): Flow<WsClientEvent> = MutableSharedFlow()
                override suspend fun sendAck(deviceId: String, lastAckSeq: Long) = true
                override suspend fun sendPing() = true
                override fun close() = Unit
            },
            localEventStore = localEventStore,
            calendarSyncAdapter = calendarAdapter,
            notificationDispatcher = notifications,
            outboxProcessor = NotificationOutboxProcessor(localEventStore, notifications),
            tokenStore = tokenStore,
            settingsStore = settingsStore,
            scope = coordinatorScope,
        )
        serviceController = FakeServiceController()
        viewModel = OutlookBridgeViewModel(
            syncCoordinator = coordinator,
            localEventStore = localEventStore,
            settingsStore = settingsStore,
            tokenStore = tokenStore,
            calendarSyncAdapter = calendarAdapter,
            serviceController = serviceController,
            initialPermissions = PermissionStatus(
                notificationsGranted = true,
                readCalendarGranted = true,
                writeCalendarGranted = true,
            ),
            appContext = appContext,
        )
    }

    @After
    fun tearDown() {
        coordinator.shutdown()
        coordinatorScope.cancel()
        db.close()
        Dispatchers.resetMain()
    }

    @Test
    fun `healthz reachability check does not claim token validity`() = runTest {
        apiClient.healthResult = RelayCallResult.Success(HealthStatus(true, "outlook-relay", "0.1.0", 5, 42, 1))
        apiClient.eventsResult = RelayCallResult.Failure(RelayError.Unauthorized("unauthorized"))

        viewModel.onRelayUrlChanged("https://relay.example.com")
        viewModel.testReachability()
        advanceUntilIdle()

        val afterHealth = viewModel.uiState.value
        assertTrue(afterHealth.reachabilityStatus?.contains("Accesible", ignoreCase = true) == true)
        assertNull(afterHealth.tokenValidationStatus)

        viewModel.validateToken()
        advanceUntilIdle()
        val afterToken = viewModel.uiState.value
        assertTrue(afterToken.tokenValidationStatus?.contains("401", ignoreCase = true) == true ||
            afterToken.tokenValidationStatus?.contains("rechazado", ignoreCase = true) == true)
    }

    @Test
    fun `preferred language defaults to Spanish and can switch to English`() = runTest {
        advanceUntilIdle()
        assertEquals("es", viewModel.uiState.value.preferredLanguage)

        viewModel.selectLanguage("en")
        advanceUntilIdle()
        withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                viewModel.uiState.first { it.preferredLanguage == "en" }
            }
        }

        assertEquals("en", settingsStore.getSettings().preferredLanguage)
        assertEquals("en", viewModel.uiState.value.preferredLanguage)

        viewModel.onRelayUrlChanged("https://relay.example.com")
        viewModel.testReachability()
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.reachabilityStatus?.startsWith("Reachable") == true)
    }

    @Test
    fun `treat Relay Z as local time defaults true and persists toggle with calendar snapshot refresh`() = runTest {
        advanceUntilIdle()
        assertTrue(viewModel.uiState.value.treatRelayZAsLocalTime)
        assertTrue(settingsStore.getSettings().treatRelayZAsLocalTime)

        calendarAdapter.targetResult = CalendarTargetResult.Ready(
            CalendarTarget(1L, "Outlook Bridge", "OutlookBridgeLocal", "LOCAL", true, true),
        )
        viewModel.toggleTreatRelayZAsLocalTime(false)
        withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                while (apiClient.calendarSnapshotCalls < 1) {
                    kotlinx.coroutines.delay(10)
                }
            }
        }

        assertFalse(viewModel.uiState.value.treatRelayZAsLocalTime)
        assertFalse(settingsStore.getSettings().treatRelayZAsLocalTime)
        assertEquals(1, apiClient.calendarSnapshotCalls)
    }

    @Test
    fun `saving connection config stores token and schedules periodic sync without starting service`() = runTest {
        viewModel.onRelayUrlChanged("https://relay.example.com/")
        viewModel.onTokenInputChanged("replacement-token")
        viewModel.saveConnectionConfig()
        val state = withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                viewModel.uiState.first { it.tokenValidationStatus != null }
            }
        }

        assertEquals("https://relay.example.com", settingsStore.getSettings().relayBaseUrl)
        assertEquals("replacement-token", tokenStore.getToken())
        assertEquals(1, serviceController.periodicSyncRequests)
        assertFalse(serviceController.started)
        assertEquals("Token guardado en almacenamiento cifrado.", state.tokenValidationStatus)
    }

    @Test
    fun `invalid relay URL uses Spanish localized validation message`() = runTest {
        viewModel.onRelayUrlChanged("http://relay.example.com")
        viewModel.saveConnectionConfig()

        assertEquals(
            "Las conexiones públicas deben usar https://; http:// solo se permite para localhost/loopback.",
            viewModel.uiState.value.configValidationError,
        )
        assertEquals("https://relay.example.com", settingsStore.getSettings().relayBaseUrl)
        assertEquals("secret-bearer-token-xyz", tokenStore.getToken())
        assertEquals(0, serviceController.periodicSyncRequests)
    }

    @Test
    fun `permission denial and missing writable calendar surface guidance without crashing`() = runTest {
        viewModel.onPermissionsUpdated(
            PermissionStatus(
                notificationsGranted = false,
                readCalendarGranted = false,
                writeCalendarGranted = false,
            ),
        )
        calendarAdapter.listResult = CalendarListResult.PermissionDenied
        viewModel.loadWritableCalendars()
        advanceUntilIdle()

        assertFalse(viewModel.uiState.value.permissionStatus.notificationsGranted)
        assertNotNull(viewModel.uiState.value.calendarPickerMessage)

        viewModel.onPermissionsUpdated(
            PermissionStatus(
                notificationsGranted = true,
                readCalendarGranted = true,
                writeCalendarGranted = true,
            ),
        )
        calendarAdapter.listResult = CalendarListResult.Success(emptyList())
        viewModel.loadWritableCalendars()
        advanceUntilIdle()

        assertTrue(viewModel.uiState.value.availableCalendars.isEmpty())
        assertTrue(viewModel.uiState.value.calendarPickerMessage?.contains("escribibles", ignoreCase = true) == true)
    }

    @Test
    fun `opening mail from notification loads offline Room detail and diagnostics never exposes token`() = runTest {
        localEventStore.applyEventsAtomically(
            listOf(
                RelayEvent(
                    seq = 12L,
                    eventId = "evt-offline-1",
                    dedupeKey = "entry:12",
                    type = RelayEventType.MailReceived,
                    occurredAt = "2026-12-15T12:00:00.000Z",
                    receivedAt = "2026-12-15T12:00:01.000Z",
                    payload = RelayEventPayload.MailReceived(
                        entryId = "entry-12",
                        conversationId = "conv-12",
                        folderName = "Inbox",
                        subject = "Quarterly Sync",
                        senderName = "Alice",
                        senderEmailAddress = "alice@example.com",
                        receivedTime = "2026-12-15T12:00:00.000Z",
                        unread = true,
                        importance = 1,
                        attachmentsCount = 0,
                        body = "Full confidential offline body",
                        bodyPreview = "Full confidential",
                    ),
                ),
            ),
            advanceCursor = true,
        )

        viewModel.openMailDetail("evt-offline-1")
        val state = withContext(Dispatchers.Default) {
            withTimeout(2_000) {
                viewModel.uiState.first { it.selectedMail != null }
            }
        }
        assertEquals(AppTab.INBOX, state.selectedTab)
        assertEquals("Full confidential offline body", state.selectedMail?.body)
        assertFalse(state.diagnostics.toString().contains("secret-bearer-token-xyz"))
        assertFalse((state.diagnostics.lastError ?: "").contains("secret-bearer-token-xyz"))
    }

    private class FakeApiClient : RelayApiClient {
        var healthResult: RelayCallResult<HealthStatus> =
            RelayCallResult.Success(HealthStatus(true, "outlook-relay", "0.1.0", 1, 0, 0))
        var eventsResult: RelayCallResult<EventsPage> =
            RelayCallResult.Success(EventsPage(emptyList(), false, 0L))

        override suspend fun checkHealth(baseUrl: String) = healthResult
        override suspend fun fetchEvents(baseUrl: String, token: String, sinceSeq: Long, limit: Int) = eventsResult
        var calendarSnapshotCalls = 0

        override suspend fun fetchCalendarSnapshot(baseUrl: String, token: String, includeDeleted: Boolean): RelayCallResult<CalendarSnapshot> {
            calendarSnapshotCalls++
            return RelayCallResult.Success(CalendarSnapshot(emptyList(), 0L))
        }
        override suspend fun postAck(baseUrl: String, token: String, deviceId: String, lastAckSeq: Long) =
            RelayCallResult.Success(AckReceipt(true, lastAckSeq))
    }

    private class FakeCalendarAdapter : CalendarSyncAdapter {
        var listResult: CalendarListResult = CalendarListResult.Success(
            listOf(CalendarTarget(1L, "Outlook Bridge", "OutlookBridgeLocal", "LOCAL", true, true)),
        )
        var targetResult: CalendarTargetResult = CalendarTargetResult.SelectionRequired("Pick a calendar", emptyList())
        override suspend fun listWritableCalendars() = listResult
        override suspend fun ensureOrCreateTargetCalendar(preferredCalendarId: Long?) = targetResult
        override suspend fun applyCalendarEvent(target: CalendarTarget, input: CalendarUpsertSyncInput) =
            CalendarApplyOutcome.Inserted(1L)
        override suspend fun deleteCalendarEvent(target: CalendarTarget, input: CalendarDeleteSyncInput) =
            CalendarDeleteOutcome.Deleted
        override suspend fun reconcileSnapshot(target: CalendarTarget, snapshot: CalendarSnapshot) =
            CalendarReconcileOutcome(0, 0, emptyList())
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

    private class FakeSettingsStore : SettingsStore {
        private val flow = MutableStateFlow(
            AppSettings(
                relayBaseUrl = "https://relay.example.com",
                deviceId = "dev-1",
                backgroundServiceEnabled = false,
                selectedCalendarId = null,
                selectedCalendarAccountName = null,
                selectedCalendarAccountType = null,
                mailNotificationsEnabled = true,
                calendarSyncEnabled = true,
                hidePreviewOnLockScreen = false,
                preferredLanguage = "es",
                consecutiveFailures = 0,
            ),
        )
        override val settings: Flow<AppSettings> = flow
        override suspend fun getSettings(): AppSettings = flow.value
        override suspend fun updateRelayBaseUrl(url: String) {
            flow.value = flow.value.copy(relayBaseUrl = url)
        }
        override suspend fun updateBackgroundServiceEnabled(enabled: Boolean) {
            flow.value = flow.value.copy(backgroundServiceEnabled = enabled)
        }
        override suspend fun updateSelectedCalendar(calendarId: Long?, accountName: String?, accountType: String?) {
            flow.value = flow.value.copy(
                selectedCalendarId = calendarId,
                selectedCalendarAccountName = accountName,
                selectedCalendarAccountType = accountType,
            )
        }
        override suspend fun updateNotificationPrefs(mailEnabled: Boolean, calendarSyncEnabled: Boolean, hideLockScreenPreview: Boolean) {
            flow.value = flow.value.copy(
                mailNotificationsEnabled = mailEnabled,
                calendarSyncEnabled = calendarSyncEnabled,
                hidePreviewOnLockScreen = hideLockScreenPreview,
            )
        }
        override suspend fun updatePreferredLanguage(languageTag: String) {
            flow.value = flow.value.copy(preferredLanguage = languageTag)
        }
        override suspend fun updateTreatRelayZAsLocalTime(enabled: Boolean) {
            flow.value = flow.value.copy(treatRelayZAsLocalTime = enabled)
        }
        override suspend fun recordConnectionFailure(): Int {
            val failures = flow.value.consecutiveFailures + 1
            flow.value = flow.value.copy(consecutiveFailures = failures)
            return failures
        }
        override suspend fun resetConnectionFailures() {
            flow.value = flow.value.copy(consecutiveFailures = 0)
        }
    }

    private class FakeServiceController : ServiceController {
        var started = false
        var periodicSyncRequests = 0

        override fun startService() {
            started = true
        }

        override fun stopService() {
            started = false
        }

        override fun ensurePeriodicSync() {
            periodicSyncRequests++
        }
    }
}
