package dev.j3pf.outlookbridge.sync

import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.SyncDiagnostics
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import dev.j3pf.outlookbridge.domain.ports.CalendarApplyOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteOutcome
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.ports.EventApplyResult
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import dev.j3pf.outlookbridge.domain.ports.RelayApiClient
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.RelayWebSocketClient
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import dev.j3pf.outlookbridge.domain.ports.WsClientEvent
import dev.j3pf.outlookbridge.domain.rules.BackoffPolicy
import dev.j3pf.outlookbridge.domain.rules.CursorPaginationRules
import dev.j3pf.outlookbridge.notifications.NotificationOutboxProcessor
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.onStart
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.time.Instant
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger

sealed interface SyncCycleResult {
    data class Success(val eventsApplied: Int) : SyncCycleResult
    data class AuthFailure(val message: String) : SyncCycleResult
    data class NetworkFailure(val message: String) : SyncCycleResult
    data class MissingConfig(val message: String) : SyncCycleResult
}

class SyncCoordinator(
    private val apiClient: RelayApiClient,
    private val webSocketClient: RelayWebSocketClient,
    private val localEventStore: LocalEventStore,
    private val calendarSyncAdapter: CalendarSyncAdapter,
    private val notificationDispatcher: NotificationDispatcher,
    private val outboxProcessor: NotificationOutboxProcessor,
    private val tokenStore: TokenStore,
    private val settingsStore: SettingsStore,
    private val nowIsoProvider: () -> String = { Instant.now().toString() },
    private val scope: CoroutineScope = CoroutineScope(SupervisorJob() + Dispatchers.IO),
    private val backoffSleeper: suspend (Long, CompletableDeferred<Unit>) -> Unit = { delayMs, signal ->
        withTimeoutOrNull(delayMs) { signal.await() }
    },
) {
    private val refreshMutex = Mutex()
    private val calendarMutex = Mutex()
    private val wsLoopActive = AtomicBoolean(false)
    private val reconnectAttempt = AtomicInteger(0)

    @Volatile
    private var realtimeJob: Job? = null

    @Volatile
    private var catchUpJob: Job? = null

    @Volatile
    private var initialCatchUpDone = false

    @Volatile
    private var reconnectSignal = CompletableDeferred<Unit>()

    private val connectionStateFlow = MutableStateFlow(ConnectionState.DISCONNECTED)
    private val serviceRunningFlow = MutableStateFlow(false)
    private val selectedCalendarNameFlow = MutableStateFlow<String?>(null)
    private val diagnosticsState = MutableStateFlow(
        SyncDiagnostics(
            connectionState = ConnectionState.DISCONNECTED,
            serviceRunning = false,
            backgroundEnabled = false,
            helloLastSeq = null,
            localLastSeq = 0L,
            lastAckSeq = 0L,
            lastHeartbeatAt = null,
            lastEventAt = null,
            lastRestSyncAt = null,
            historyGapDetected = false,
            historyGapDetail = null,
            lastError = null,
            selectedCalendarName = null,
            selectedCalendarId = null,
        ),
    )

    val diagnostics: StateFlow<SyncDiagnostics> = diagnosticsState.asStateFlow()

    init {
        scope.launch {
            combine(
                localEventStore.observeDiagnosticsSnapshot()
                    .onStart { emit(localEventStore.getDiagnosticsState()) },
                settingsStore.settings,
                connectionStateFlow,
                serviceRunningFlow,
                selectedCalendarNameFlow,
            ) { local, settings, conn, running, calName ->
                SyncDiagnostics(
                    connectionState = conn,
                    serviceRunning = running,
                    backgroundEnabled = settings.backgroundServiceEnabled,
                    helloLastSeq = local.helloLastSeq,
                    localLastSeq = local.localLastSeq,
                    lastAckSeq = local.lastAckSeq,
                    lastHeartbeatAt = local.lastHeartbeatAt,
                    lastEventAt = local.lastEventAt,
                    lastRestSyncAt = local.lastRestSyncAt,
                    historyGapDetected = local.historyGapDetected,
                    historyGapDetail = local.historyGapDetail,
                    lastError = local.lastError,
                    selectedCalendarName = calName,
                    selectedCalendarId = settings.selectedCalendarId,
                )
            }.collectLatest { snapshot ->
                diagnosticsState.value = snapshot
            }
        }
    }

    suspend fun testReachability(baseUrl: String): RelayCallResult<HealthStatus> =
        apiClient.checkHealth(baseUrl)

    suspend fun validateToken(baseUrl: String, token: String): RelayCallResult<EventsPage> =
        apiClient.fetchEvents(baseUrl = baseUrl, token = token, sinceSeq = 0L, limit = 1)

    suspend fun listWritableCalendars(): CalendarListResult =
        calendarSyncAdapter.listWritableCalendars()

    private fun setConnectionState(state: ConnectionState) {
        connectionStateFlow.value = state
        diagnosticsState.value = diagnosticsState.value.copy(connectionState = state)
    }

    fun setServiceRunning(running: Boolean) {
        serviceRunningFlow.value = running
        diagnosticsState.value = diagnosticsState.value.copy(serviceRunning = running)
        if (!running && connectionStateFlow.value == ConnectionState.CONNECTED) {
            setConnectionState(ConnectionState.DISCONNECTED)
        }
    }

    fun startRealtimeSync() {
        if (realtimeJob?.isActive == true) return
        wsLoopActive.set(true)
        realtimeJob = scope.launch {
            while (wsLoopActive.get()) {
                val settings = settingsStore.getSettings()
                val token = safeGetToken()
                if (!settings.backgroundServiceEnabled) {
                    setConnectionState(ConnectionState.DISCONNECTED)
                    break
                }
                if (settings.relayBaseUrl.isBlank() || token.isNullOrBlank()) {
                    setConnectionState(ConnectionState.DISCONNECTED)
                    localEventStore.recordSyncMetadata(lastError = "Relay URL or mobile token not configured.")
                    break
                }
                if (connectionStateFlow.value == ConnectionState.AUTH_ERROR) {
                    break
                }

                runRealtimeSessionOnce(settings, token)

                if (!wsLoopActive.get() || connectionStateFlow.value == ConnectionState.AUTH_ERROR) {
                    break
                }
                val attempt = reconnectAttempt.getAndIncrement()
                val delayMs = BackoffPolicy.nextDelayMillis(attempt)
                val signal = CompletableDeferred<Unit>().also { reconnectSignal = it }
                backoffSleeper(delayMs, signal)
            }
        }
    }

    fun stopRealtimeSync() {
        wsLoopActive.set(false)
        reconnectSignal.complete(Unit)
        webSocketClient.close()
        catchUpJob?.cancel()
        catchUpJob = null
        realtimeJob?.cancel()
        realtimeJob = null
        initialCatchUpDone = false
        setConnectionState(ConnectionState.DISCONNECTED)
    }

    fun shutdown() {
        stopRealtimeSync()
        scope.cancel()
    }

    fun onNetworkAvailable() {
        if (connectionStateFlow.value == ConnectionState.AUTH_ERROR) return
        reconnectAttempt.set(0)
        reconnectSignal.complete(Unit)
        scope.launch {
            val settings = settingsStore.getSettings()
            if (settings.backgroundServiceEnabled && settings.relayBaseUrl.isNotBlank()) {
                if (realtimeJob?.isActive != true) {
                    startRealtimeSync()
                } else {
                    refreshNow(triggerCalendarSnapshot = true)
                }
            }
        }
    }

    suspend fun onTokenReplaced(newToken: String): SyncCycleResult {
        tokenStore.saveToken(newToken.trim())
        reconnectAttempt.set(0)
        if (connectionStateFlow.value == ConnectionState.AUTH_ERROR) {
            setConnectionState(ConnectionState.DISCONNECTED)
        }
        localEventStore.recordSyncMetadata(clearLastError = true)
        val result = refreshNow(triggerCalendarSnapshot = true)
        val settings = settingsStore.getSettings()
        if (result is SyncCycleResult.Success && settings.backgroundServiceEnabled) {
            setConnectionState(ConnectionState.CONNECTED)
            if (realtimeJob?.isActive != true && serviceRunningFlow.value) {
                startRealtimeSync()
            }
        }
        return result
    }

    internal suspend fun runRealtimeSessionOnceForTest() {
        val settings = settingsStore.getSettings()
        val token = tokenStore.getToken().orEmpty()
        runRealtimeSessionOnce(settings, token)
    }

    private suspend fun runRealtimeSessionOnce(settings: AppSettings, token: String) {
        initialCatchUpDone = false
        setConnectionState(ConnectionState.CONNECTING)
        notificationDispatcher.updateRelayStatusNotification("Connecting to Relay...")
        var localCatchUpJob: Job? = null

        webSocketClient.connect(settings.relayBaseUrl, token).collect { event ->
            when (event) {
                WsClientEvent.Connected -> {
                    setConnectionState(ConnectionState.CONNECTED)
                    notificationDispatcher.updateRelayStatusNotification("Connected to Outlook Relay")
                    localCatchUpJob?.cancel()
                    localCatchUpJob = scope.launch {
                        val result = refreshNow(triggerCalendarSnapshot = true)
                        if (result is SyncCycleResult.Success) {
                            initialCatchUpDone = true
                            reconnectAttempt.set(0)
                        }
                    }.also { catchUpJob = it }
                }

                is WsClientEvent.Frame -> {
                    handleWsFrame(settings, event.frame)
                }

                is WsClientEvent.AuthRejected -> {
                    setConnectionState(ConnectionState.AUTH_ERROR)
                    val message = "WebSocket authentication rejected (HTTP ${event.code})."
                    localEventStore.recordSyncMetadata(lastError = message)
                    notificationDispatcher.updateRelayStatusNotification("Authentication error (HTTP ${event.code})")
                    webSocketClient.close()
                }

                is WsClientEvent.Disconnected -> {
                    if (connectionStateFlow.value != ConnectionState.AUTH_ERROR) {
                        setConnectionState(
                            if (event.isError) ConnectionState.NETWORK_ERROR else ConnectionState.DISCONNECTED,
                        )
                        if (event.isError) {
                            localEventStore.recordSyncMetadata(lastError = "Relay connection lost: ${event.reason}")
                        }
                    }
                    notificationDispatcher.updateRelayStatusNotification("Reconnecting to Relay...")
                }
            }
        }
        localCatchUpJob?.cancel()
        catchUpJob = null
    }

    private suspend fun handleWsFrame(settings: AppSettings, frame: WsServerFrame) {
        when (frame) {
            is WsServerFrame.Hello -> {
                localEventStore.recordSyncMetadata(helloLastSeq = frame.lastSeq)
            }

            is WsServerFrame.Event -> {
                if (initialCatchUpDone) {
                    reconnectAttempt.set(0)
                }
                val currentSeq = localEventStore.getLastSeq()
                val contiguous = initialCatchUpDone && frame.event.seq == currentSeq + 1L
                val applyResult = localEventStore.applyEventsAtomically(
                    events = listOf(frame.event),
                    advanceCursor = contiguous,
                )
                dispatchAppliedSideEffects(settings, applyResult)

                if (frame.event.seq > currentSeq + 1L) {
                    refreshNow(triggerCalendarSnapshot = false)
                } else if (contiguous) {
                    val ackSeq = localEventStore.getLastSeq()
                    if (ackSeq > localEventStore.getLastAckSeq()) {
                        if (webSocketClient.sendAck(settings.deviceId, ackSeq)) {
                            localEventStore.markAcked(ackSeq)
                        }
                    }
                }
            }

            is WsServerFrame.Ack -> {
                localEventStore.markAcked(frame.lastAckSeq)
            }

            is WsServerFrame.Error -> {
                localEventStore.recordSyncMetadata(lastError = "Relay WS error: ${frame.error}")
            }

            is WsServerFrame.Pong, is WsServerFrame.Unknown -> Unit
        }
    }

    suspend fun refreshNow(triggerCalendarSnapshot: Boolean = true): SyncCycleResult = refreshMutex.withLock {
        val settings = settingsStore.getSettings()
        val token = safeGetToken()
        if (settings.relayBaseUrl.isBlank() || token.isNullOrBlank()) {
            val msg = "Relay URL or mobile token is not configured."
            localEventStore.recordSyncMetadata(lastError = msg)
            return@withLock SyncCycleResult.MissingConfig(msg)
        }

        notificationDispatcher.ensureChannels()
        var sinceSeq = localEventStore.getLastSeq()
        var totalApplied = 0
        var isFirstPage = true
        var nonFatalCalendarError: String? = null

        while (true) {
            when (val res = apiClient.fetchEvents(settings.relayBaseUrl, token, sinceSeq, limit = 500)) {
                is RelayCallResult.Failure -> {
                    return@withLock handleRelayFailure(res.error)
                }

                is RelayCallResult.Success -> {
                    val page = res.value
                    if (isFirstPage) {
                        val gap = CursorPaginationRules.evaluateHistoryGap(
                            localLastSeq = sinceSeq,
                            firstReturnedSeq = page.events.firstOrNull()?.seq,
                            serverLastSeq = page.lastSeq,
                        )
                        if (gap.gapDetected) {
                            localEventStore.recordSyncMetadata(
                                historyGapDetected = true,
                                historyGapDetail = gap.detail,
                            )
                        }
                    }
                    isFirstPage = false

                    val applied = localEventStore.applyEventsAtomically(
                        events = page.events,
                        advanceCursor = true,
                    )
                    totalApplied += applied.newlyAppliedCount
                    val calError = dispatchAppliedSideEffects(settings, applied)
                    if (calError != null) nonFatalCalendarError = calError

                    val nextSeq = CursorPaginationRules.nextSinceSeq(sinceSeq, page)
                    if (!page.hasMore || page.events.isEmpty() || nextSeq <= sinceSeq) {
                        break
                    }
                    sinceSeq = nextSeq
                }
            }
        }

        if (settings.mailNotificationsEnabled) {
            outboxProcessor.processPending(settings.hidePreviewOnLockScreen)
        }

        if (triggerCalendarSnapshot && settings.calendarSyncEnabled) {
            val calErr = reconcileCalendarSnapshot(settings, token)
            if (calErr != null) nonFatalCalendarError = calErr
        }

        val durableSeq = localEventStore.getLastSeq()
        val ackedSeq = localEventStore.getLastAckSeq()
        if (durableSeq > ackedSeq) {
            when (val ackRes = apiClient.postAck(settings.relayBaseUrl, token, settings.deviceId, durableSeq)) {
                is RelayCallResult.Success -> localEventStore.markAcked(durableSeq)
                is RelayCallResult.Failure -> {
                    if (ackRes.error is RelayError.Unauthorized) {
                        return@withLock handleRelayFailure(ackRes.error)
                    }
                }
            }
        }

        if (connectionStateFlow.value != ConnectionState.CONNECTED && serviceRunningFlow.value) {
            setConnectionState(ConnectionState.CONNECTED)
        }

        localEventStore.recordSyncMetadata(
            lastRestSyncAt = nowIsoProvider(),
            lastError = nonFatalCalendarError,
            clearLastError = nonFatalCalendarError == null,
        )
        SyncCycleResult.Success(eventsApplied = totalApplied)
    }

    private suspend fun dispatchAppliedSideEffects(
        settings: AppSettings,
        applied: EventApplyResult,
    ): String? {
        if (settings.mailNotificationsEnabled) {
            outboxProcessor.processPending(settings.hidePreviewOnLockScreen)
        }
        if (!settings.calendarSyncEnabled || (applied.calendarUpserts.isEmpty() && applied.calendarDeletes.isEmpty())) {
            return null
        }

        return calendarMutex.withLock {
            val target = resolveCalendarTarget(settings) ?: return@withLock localEventStore.getDiagnosticsState().lastError
            var lastCalError: String? = null
            var updatedCount = 0
            var deletedCount = 0

            for (upsert in applied.calendarUpserts) {
                when (val outcome = calendarSyncAdapter.applyCalendarEvent(target, upsert)) {
                    is CalendarApplyOutcome.Inserted, is CalendarApplyOutcome.Updated -> updatedCount++
                    is CalendarApplyOutcome.Unchanged -> Unit
                    CalendarApplyOutcome.PermissionDenied -> {
                        lastCalError = "Calendar permission denied."
                    }
                    is CalendarApplyOutcome.ProviderError -> {
                        lastCalError = outcome.message
                    }
                }
            }
            for (delete in applied.calendarDeletes) {
                when (val outcome = calendarSyncAdapter.deleteCalendarEvent(target, delete)) {
                    CalendarDeleteOutcome.Deleted -> deletedCount++
                    CalendarDeleteOutcome.AlreadyAbsent -> Unit
                    CalendarDeleteOutcome.PermissionDenied -> {
                        lastCalError = "Calendar permission denied."
                    }
                    is CalendarDeleteOutcome.ProviderError -> {
                        lastCalError = outcome.message
                    }
                }
            }
            if (lastCalError != null) {
                localEventStore.recordSyncMetadata(lastError = lastCalError)
                notificationDispatcher.postCalendarSyncSummary(updatedCount, deletedCount, lastCalError)
            }
            lastCalError
        }
    }

    private suspend fun reconcileCalendarSnapshot(settings: AppSettings, token: String): String? =
        calendarMutex.withLock {
            val target = resolveCalendarTarget(settings) ?: return@withLock localEventStore.getDiagnosticsState().lastError
            when (val snapRes = apiClient.fetchCalendarSnapshot(settings.relayBaseUrl, token, includeDeleted = true)) {
                is RelayCallResult.Success -> {
                    val outcome = calendarSyncAdapter.reconcileSnapshot(target, snapRes.value)
                    outcome.errors.firstOrNull()?.also { err ->
                        localEventStore.recordSyncMetadata(lastError = err)
                        notificationDispatcher.postCalendarSyncSummary(outcome.upsertedCount, outcome.deletedCount, err)
                    }
                }
                is RelayCallResult.Failure -> {
                    if (snapRes.error is RelayError.Unauthorized) {
                        setConnectionState(ConnectionState.AUTH_ERROR)
                    }
                    snapRes.error.message.also { localEventStore.recordSyncMetadata(lastError = it) }
                }
            }
        }

    private suspend fun safeGetToken(): String? = try {
        tokenStore.getToken()
    } catch (_: Exception) {
        null
    }

    private suspend fun resolveCalendarTarget(settings: AppSettings): CalendarTarget? {
        return when (val targetRes = calendarSyncAdapter.ensureOrCreateTargetCalendar(settings.selectedCalendarId)) {
            is CalendarTargetResult.Ready -> {
                val target = targetRes.target
                selectedCalendarNameFlow.value = target.displayName
                if (settings.selectedCalendarId != target.calendarId) {
                    settingsStore.updateSelectedCalendar(target.calendarId, target.accountName, target.accountType)
                }
                target
            }
            CalendarTargetResult.PermissionDenied -> {
                localEventStore.recordSyncMetadata(lastError = "Calendar permission required to sync meetings.")
                null
            }
            is CalendarTargetResult.SelectionRequired -> {
                localEventStore.recordSyncMetadata(lastError = targetRes.reason)
                null
            }
            is CalendarTargetResult.Error -> {
                localEventStore.recordSyncMetadata(lastError = targetRes.message)
                null
            }
        }
    }

    private suspend fun handleRelayFailure(error: RelayError): SyncCycleResult {
        return when (error) {
            is RelayError.Unauthorized -> {
                setConnectionState(ConnectionState.AUTH_ERROR)
                val msg = "Authentication failed (HTTP 401)."
                localEventStore.recordSyncMetadata(lastError = msg)
                SyncCycleResult.AuthFailure(msg)
            }
            is RelayError.InsecureTransport -> {
                setConnectionState(ConnectionState.NETWORK_ERROR)
                localEventStore.recordSyncMetadata(lastError = error.message)
                SyncCycleResult.MissingConfig(error.message)
            }
            else -> {
                setConnectionState(ConnectionState.NETWORK_ERROR)
                localEventStore.recordSyncMetadata(lastError = error.message)
                SyncCycleResult.NetworkFailure(error.message)
            }
        }
    }
}
