package dev.j3pf.outlookbridge.ui

import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import dev.j3pf.outlookbridge.domain.rules.RelayUrlValidator
import dev.j3pf.outlookbridge.domain.rules.UrlValidationResult
import dev.j3pf.outlookbridge.sync.SyncCoordinator
import dev.j3pf.outlookbridge.sync.SyncCycleResult
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch

@OptIn(ExperimentalCoroutinesApi::class)
class OutlookBridgeViewModel(
    private val syncCoordinator: SyncCoordinator,
    private val localEventStore: LocalEventStore,
    private val settingsStore: SettingsStore,
    private val tokenStore: TokenStore,
    private val calendarSyncAdapter: CalendarSyncAdapter,
    private val serviceController: ServiceController,
    initialPermissions: PermissionStatus,
) : ViewModel() {

    private val selectedMailId = MutableStateFlow<String?>(null)
    private val _uiState = MutableStateFlow(MainUiState(permissionStatus = initialPermissions))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()

    init {
        viewModelScope.launch {
            val existingToken = tokenStore.getToken()
            _uiState.update { it.copy(hasSavedToken = !existingToken.isNullOrBlank()) }
        }

        viewModelScope.launch {
            combine(
                settingsStore.settings,
                syncCoordinator.diagnostics,
                localEventStore.observeRecentMail(100),
                localEventStore.observeSyncedMeetings(),
                selectedMailId.flatMapLatest { id ->
                    if (id == null) flowOf(null) else localEventStore.observeMailById(id)
                },
            ) { settings, diagnostics, mail, meetings, selectedMail ->
                Triple(settings, diagnostics, Triple(mail, meetings, selectedMail))
            }.collectLatest { (settings, diagnostics, triple) ->
                val (mail, meetings, selectedMail) = triple
                _uiState.update { current ->
                    current.copy(
                        relayUrlInput = current.relayUrlInput.ifEmpty { settings.relayBaseUrl },
                        backgroundServiceEnabled = settings.backgroundServiceEnabled,
                        mailNotificationsEnabled = settings.mailNotificationsEnabled,
                        calendarSyncEnabled = settings.calendarSyncEnabled,
                        hidePreviewOnLockScreen = settings.hidePreviewOnLockScreen,
                        selectedCalendarId = settings.selectedCalendarId,
                        recentMail = mail,
                        syncedMeetings = meetings,
                        selectedMail = selectedMail,
                        diagnostics = diagnostics,
                    )
                }
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun onRelayUrlChanged(url: String) {
        _uiState.update {
            it.copy(
                relayUrlInput = url,
                configValidationError = null,
                reachabilityStatus = null,
            )
        }
    }

    fun onTokenInputChanged(token: String) {
        _uiState.update {
            it.copy(
                tokenInput = token,
                tokenValidationStatus = null,
            )
        }
    }

    fun saveConnectionConfig() {
        val current = _uiState.value
        val urlResult = RelayUrlValidator.normalizeAndValidate(current.relayUrlInput)
        if (urlResult is UrlValidationResult.Invalid) {
            _uiState.update { it.copy(configValidationError = urlResult.reason) }
            return
        }
        val normalizedUrl = (urlResult as UrlValidationResult.Valid).httpBaseUrl
        viewModelScope.launch {
            settingsStore.updateRelayBaseUrl(normalizedUrl)
            val newToken = current.tokenInput.trim()
            if (newToken.isNotEmpty()) {
                syncCoordinator.onTokenReplaced(newToken)
                _uiState.update {
                    it.copy(
                        relayUrlInput = normalizedUrl,
                        tokenInput = "",
                        hasSavedToken = true,
                        configValidationError = null,
                        tokenValidationStatus = "Token saved to encrypted storage.",
                    )
                }
            } else {
                _uiState.update {
                    it.copy(
                        relayUrlInput = normalizedUrl,
                        configValidationError = null,
                    )
                }
            }
        }
    }

    fun testReachability() {
        val rawUrl = _uiState.value.relayUrlInput
        val urlResult = RelayUrlValidator.normalizeAndValidate(rawUrl)
        if (urlResult is UrlValidationResult.Invalid) {
            _uiState.update { it.copy(reachabilityStatus = urlResult.reason) }
            return
        }
        val normalized = (urlResult as UrlValidationResult.Valid).httpBaseUrl
        viewModelScope.launch {
            _uiState.update { it.copy(isTestingReachability = true, reachabilityStatus = null) }
            when (val res = syncCoordinator.testReachability(normalized)) {
                is RelayCallResult.Success -> {
                    val h = res.value
                    _uiState.update {
                        it.copy(
                            isTestingReachability = false,
                            reachabilityStatus = "Reachable (${h.service} v${h.version}, lastSeq=${h.lastSeq}). Healthz does not validate token.",
                        )
                    }
                }
                is RelayCallResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isTestingReachability = false,
                            reachabilityStatus = "Unreachable: ${res.error.message}",
                        )
                    }
                }
            }
        }
    }

    fun validateToken() {
        val current = _uiState.value
        val urlResult = RelayUrlValidator.normalizeAndValidate(current.relayUrlInput)
        if (urlResult is UrlValidationResult.Invalid) {
            _uiState.update { it.copy(tokenValidationStatus = urlResult.reason) }
            return
        }
        val normalized = (urlResult as UrlValidationResult.Valid).httpBaseUrl
        viewModelScope.launch {
            _uiState.update { it.copy(isValidatingToken = true, tokenValidationStatus = null) }
            val candidateToken = current.tokenInput.trim().ifEmpty { tokenStore.getToken().orEmpty() }
            if (candidateToken.isBlank()) {
                _uiState.update {
                    it.copy(
                        isValidatingToken = false,
                        tokenValidationStatus = "No mobile token entered or saved.",
                    )
                }
                return@launch
            }
            when (val res = syncCoordinator.validateToken(normalized, candidateToken)) {
                is RelayCallResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isValidatingToken = false,
                            tokenValidationStatus = "Token valid (Relay lastSeq=${res.value.lastSeq}).",
                        )
                    }
                }
                is RelayCallResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isValidatingToken = false,
                            tokenValidationStatus = "Token check failed: ${res.error.message}",
                        )
                    }
                }
            }
        }
    }

    fun toggleBackgroundService(enabled: Boolean) {
        viewModelScope.launch {
            settingsStore.updateBackgroundServiceEnabled(enabled)
            if (enabled) {
                serviceController.startService()
            } else {
                serviceController.stopService()
            }
        }
    }

    fun toggleMailNotifications(enabled: Boolean) {
        viewModelScope.launch {
            val s = settingsStore.getSettings()
            settingsStore.updateNotificationPrefs(enabled, s.calendarSyncEnabled, s.hidePreviewOnLockScreen)
        }
    }

    fun toggleCalendarSync(enabled: Boolean) {
        viewModelScope.launch {
            val s = settingsStore.getSettings()
            settingsStore.updateNotificationPrefs(s.mailNotificationsEnabled, enabled, s.hidePreviewOnLockScreen)
        }
    }

    fun toggleHideLockScreenPreview(hide: Boolean) {
        viewModelScope.launch {
            val s = settingsStore.getSettings()
            settingsStore.updateNotificationPrefs(s.mailNotificationsEnabled, s.calendarSyncEnabled, hide)
        }
    }

    fun loadWritableCalendars() {
        viewModelScope.launch {
            when (val res = calendarSyncAdapter.listWritableCalendars()) {
                is CalendarListResult.Success -> {
                    val msg = if (res.calendars.isEmpty()) {
                        "No writable calendar available on device. Create a local calendar in your calendar app first."
                    } else {
                        null
                    }
                    _uiState.update {
                        it.copy(
                            availableCalendars = res.calendars,
                            calendarPickerMessage = msg,
                        )
                    }
                }
                CalendarListResult.PermissionDenied -> {
                    _uiState.update {
                        it.copy(
                            availableCalendars = emptyList(),
                            calendarPickerMessage = "Calendar read/write permissions are required to list or sync calendars.",
                        )
                    }
                }
                is CalendarListResult.Error -> {
                    _uiState.update {
                        it.copy(calendarPickerMessage = res.message)
                    }
                }
            }
        }
    }

    fun ensureOrCreateDedicatedCalendar() {
        viewModelScope.launch {
            when (val res = calendarSyncAdapter.ensureOrCreateTargetCalendar(_uiState.value.selectedCalendarId)) {
                is CalendarTargetResult.Ready -> {
                    selectCalendar(res.target)
                }
                CalendarTargetResult.PermissionDenied -> {
                    _uiState.update {
                        it.copy(calendarPickerMessage = "Grant calendar permissions to configure a target calendar.")
                    }
                }
                is CalendarTargetResult.SelectionRequired -> {
                    _uiState.update {
                        it.copy(
                            availableCalendars = res.available,
                            calendarPickerMessage = res.reason,
                        )
                    }
                }
                is CalendarTargetResult.Error -> {
                    _uiState.update { it.copy(calendarPickerMessage = res.message) }
                }
            }
        }
    }

    fun selectCalendar(target: CalendarTarget) {
        viewModelScope.launch {
            settingsStore.updateSelectedCalendar(
                calendarId = target.calendarId,
                accountName = target.accountName,
                accountType = target.accountType,
            )
            _uiState.update {
                it.copy(
                    selectedCalendarId = target.calendarId,
                    calendarPickerMessage = "Selected calendar: ${target.displayName}",
                )
            }
        }
    }

    fun onPermissionsUpdated(status: PermissionStatus) {
        _uiState.update { it.copy(permissionStatus = status) }
    }

    fun openMailDetail(eventId: String) {
        selectedMailId.value = eventId
        _uiState.update { it.copy(selectedTab = AppTab.INBOX) }
    }

    fun closeMailDetail() {
        selectedMailId.value = null
    }

    fun refreshNow() {
        viewModelScope.launch {
            _uiState.update { it.copy(isRefreshing = true) }
            when (syncCoordinator.refreshNow(triggerCalendarSnapshot = true)) {
                is SyncCycleResult.Success -> Unit
                is SyncCycleResult.AuthFailure -> Unit
                is SyncCycleResult.NetworkFailure -> Unit
                is SyncCycleResult.MissingConfig -> Unit
            }
            _uiState.update { it.copy(isRefreshing = false) }
        }
    }

    class Factory(
        private val syncCoordinator: SyncCoordinator,
        private val localEventStore: LocalEventStore,
        private val settingsStore: SettingsStore,
        private val tokenStore: TokenStore,
        private val calendarSyncAdapter: CalendarSyncAdapter,
        private val serviceController: ServiceController,
        private val initialPermissions: PermissionStatus,
    ) : ViewModelProvider.Factory {
        @Suppress("UNCHECKED_CAST")
        override fun <T : ViewModel> create(modelClass: Class<T>): T {
            return OutlookBridgeViewModel(
                syncCoordinator = syncCoordinator,
                localEventStore = localEventStore,
                settingsStore = settingsStore,
                tokenStore = tokenStore,
                calendarSyncAdapter = calendarSyncAdapter,
                serviceController = serviceController,
                initialPermissions = initialPermissions,
            ) as T
        }
    }
}
