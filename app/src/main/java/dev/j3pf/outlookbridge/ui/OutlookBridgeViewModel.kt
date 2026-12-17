package dev.j3pf.outlookbridge.ui

import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.ports.CalendarListResult
import dev.j3pf.outlookbridge.domain.ports.CalendarSyncAdapter
import dev.j3pf.outlookbridge.domain.ports.CalendarTargetResult
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.RelayCallResult
import dev.j3pf.outlookbridge.domain.ports.RelayError
import dev.j3pf.outlookbridge.domain.ports.SettingsStore
import dev.j3pf.outlookbridge.domain.ports.TokenStore
import dev.j3pf.outlookbridge.domain.rules.RelayUrlValidator
import dev.j3pf.outlookbridge.domain.rules.UrlValidationError
import dev.j3pf.outlookbridge.domain.rules.UrlValidationResult
import dev.j3pf.outlookbridge.sync.AttachmentDownloadManager
import dev.j3pf.outlookbridge.sync.AttachmentDownloadState
import dev.j3pf.outlookbridge.sync.SyncCoordinator
import dev.j3pf.outlookbridge.sync.SyncCycleResult
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.i18n.localizedFor
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.flow.collectLatest
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.flow.receiveAsFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import java.io.File
import java.util.Locale

data class AttachmentOpenEvent(val file: File, val contentType: String)

@OptIn(ExperimentalCoroutinesApi::class)
class OutlookBridgeViewModel(
    private val syncCoordinator: SyncCoordinator,
    private val localEventStore: LocalEventStore,
    private val settingsStore: SettingsStore,
    private val tokenStore: TokenStore,
    private val calendarSyncAdapter: CalendarSyncAdapter,
    private val serviceController: ServiceController,
    initialPermissions: PermissionStatus,
    private val appContext: Context? = null,
    private val attachmentDownloadManager: AttachmentDownloadManager? = null,
) : ViewModel() {

    private val selectedMailId = MutableStateFlow<String?>(null)
    private val attachmentOpenChannel = Channel<AttachmentOpenEvent>(Channel.BUFFERED)
    private var attachmentStateJob: Job? = null
    private val _uiState = MutableStateFlow(MainUiState(permissionStatus = initialPermissions))
    val uiState: StateFlow<MainUiState> = _uiState.asStateFlow()
    val attachmentOpenEvents = attachmentOpenChannel.receiveAsFlow()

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
                        treatRelayZAsLocalTime = settings.treatRelayZAsLocalTime,
                        preferredLanguage = settings.preferredLanguage,
                        selectedCalendarId = settings.selectedCalendarId,
                        recentMail = mail,
                        syncedMeetings = meetings,
                        selectedMail = selectedMail,
                        diagnostics = diagnostics,
                    )
                }
                observeAttachmentStates(selectedMail)
            }
        }
    }

    fun selectTab(tab: AppTab) {
        _uiState.update { it.copy(selectedTab = tab) }
    }

    fun selectLanguage(languageTag: String) {
        val normalized = AppLocale.normalize(languageTag)
        _uiState.update { it.copy(preferredLanguage = normalized) }
        viewModelScope.launch {
            settingsStore.updatePreferredLanguage(normalized)
        }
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
            _uiState.update { it.copy(configValidationError = str(urlErrorRes(urlResult))) }
            return
        }
        val normalizedUrl = (urlResult as UrlValidationResult.Valid).httpBaseUrl
        viewModelScope.launch {
            settingsStore.updateRelayBaseUrl(normalizedUrl)
            serviceController.ensurePeriodicSync()
            val newToken = current.tokenInput.trim()
            if (newToken.isNotEmpty()) {
                syncCoordinator.onTokenReplaced(newToken)
                _uiState.update {
                    it.copy(
                        relayUrlInput = normalizedUrl,
                        tokenInput = "",
                        hasSavedToken = true,
                        configValidationError = null,
                        tokenValidationStatus = str(R.string.vm_token_saved),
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
            _uiState.update { it.copy(reachabilityStatus = str(urlErrorRes(urlResult))) }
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
                            reachabilityStatus = str(R.string.vm_reachable_format, h.service, h.version, h.lastSeq),
                        )
                    }
                }
                is RelayCallResult.Failure -> {
                    _uiState.update {
                        it.copy(
                            isTestingReachability = false,
                            reachabilityStatus = str(R.string.vm_unreachable_format, res.error.message),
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
            _uiState.update { it.copy(tokenValidationStatus = str(urlErrorRes(urlResult))) }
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
                        tokenValidationStatus = str(R.string.vm_no_token_entered),
                    )
                }
                return@launch
            }
            when (val res = syncCoordinator.validateToken(normalized, candidateToken)) {
                is RelayCallResult.Success -> {
                    _uiState.update {
                        it.copy(
                            isValidatingToken = false,
                            tokenValidationStatus = str(R.string.vm_token_valid_format, res.value.lastSeq),
                        )
                    }
                }
                is RelayCallResult.Failure -> {
                    val message = if (res.error is RelayError.Unauthorized) {
                        str(R.string.vm_token_rejected)
                    } else {
                        str(R.string.vm_token_validation_failed, res.error.message)
                    }
                    _uiState.update {
                        it.copy(
                            isValidatingToken = false,
                            tokenValidationStatus = message,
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

    fun toggleTreatRelayZAsLocalTime(enabled: Boolean) {
        _uiState.update { it.copy(treatRelayZAsLocalTime = enabled) }
        viewModelScope.launch {
            settingsStore.updateTreatRelayZAsLocalTime(enabled)
            syncCoordinator.refreshNow(triggerCalendarSnapshot = true)
        }
    }

    fun loadWritableCalendars() {
        viewModelScope.launch {
            when (val res = calendarSyncAdapter.listWritableCalendars()) {
                is CalendarListResult.Success -> {
                    val msg = if (res.calendars.isEmpty()) {
                        str(R.string.vm_no_writable_calendar)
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
                            calendarPickerMessage = str(R.string.vm_calendar_permissions_required),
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
                        it.copy(calendarPickerMessage = str(R.string.vm_calendar_permissions_to_configure))
                    }
                }
                is CalendarTargetResult.SelectionRequired -> {
                    _uiState.update {
                        it.copy(
                            availableCalendars = res.available,
                            calendarPickerMessage = if (res.available.isEmpty()) {
                                str(R.string.vm_no_writable_calendar)
                            } else {
                                res.reason
                            },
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
                    calendarPickerMessage = str(R.string.vm_selected_calendar, target.displayName),
                )
            }
        }
    }

    fun onPermissionsUpdated(status: PermissionStatus) {
        _uiState.update { it.copy(permissionStatus = status) }
    }

    fun openMailDetail(mailKey: String) {
        selectedMailId.value = mailKey
        _uiState.update { it.copy(selectedTab = AppTab.INBOX, attachmentOpenError = null) }
        viewModelScope.launch {
            val mail = localEventStore.observeMailById(mailKey).first()
            syncCoordinator.markMailAsRead(mail?.mailKey ?: mailKey)
        }
    }

    fun onAttachmentClick(mailKey: String, attachment: MailAttachment) {
        val manager = attachmentDownloadManager ?: return
        _uiState.update { it.copy(attachmentOpenError = null) }
        viewModelScope.launch {
            when (val result = manager.requestAndDownload(mailKey, attachment)) {
                is AttachmentDownloadState.Ready -> attachmentOpenChannel.send(
                    AttachmentOpenEvent(result.file, result.contentType),
                )
                AttachmentDownloadState.Idle,
                AttachmentDownloadState.Loading,
                AttachmentDownloadState.Pending,
                is AttachmentDownloadState.Failed -> Unit
            }
        }
    }

    fun reportAttachmentOpenError() {
        _uiState.update { it.copy(attachmentOpenError = str(R.string.attachment_open_failed)) }
    }

    private fun observeAttachmentStates(mail: MailMessage?) {
        attachmentStateJob?.cancel()
        val manager = attachmentDownloadManager
        val attachments = mail?.attachments?.filter { it.downloadable == true }.orEmpty()
        if (manager == null || mail == null || attachments.isEmpty()) {
            _uiState.update { it.copy(attachmentStates = emptyMap()) }
            return
        }
        attachmentStateJob = viewModelScope.launch {
            val stateFlows = attachments.map { attachment ->
                manager.stateFor(mail.mailKey, attachment.attachmentId)
            }
            combine(stateFlows) { states ->
                attachments.mapIndexed { index, attachment ->
                    AttachmentUiKey(mail.mailKey, attachment.attachmentId) to states[index]
                }.toMap()
            }.collect { states ->
                _uiState.update { it.copy(attachmentStates = states) }
            }
        }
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
        private val appContext: Context? = null,
        private val attachmentDownloadManager: AttachmentDownloadManager? = null,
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
                appContext = appContext,
                attachmentDownloadManager = attachmentDownloadManager,
            ) as T
        }
    }

    private fun str(resId: Int, vararg args: Any): String {
        val localizedContext = appContext?.localizedFor(_uiState.value.preferredLanguage)
        if (localizedContext != null) return localizedContext.getString(resId, *args)

        val fallback = when (resId) {
            R.string.vm_token_saved -> "Token guardado en almacenamiento cifrado."
            R.string.vm_reachable_format -> "Accesible (%1\$s v%2\$s, lastSeq=%3\$d). /healthz no valida el token."
            R.string.vm_unreachable_format -> "No accesible: %1\$s"
            R.string.vm_no_token_entered -> "No hay token móvil ingresado ni guardado."
            R.string.vm_token_valid_format -> "Token válido (lastSeq=%1\$d)."
            R.string.vm_token_rejected -> "Token rechazado (HTTP 401)."
            R.string.vm_token_validation_failed -> "Falló la validación del token: %1\$s"
            R.string.vm_no_writable_calendar -> "No hay calendarios escribibles en el dispositivo. Crea primero un calendario local en tu app de calendario."
            R.string.vm_calendar_permissions_required -> "Se requieren permisos de lectura y escritura de calendario para listar o sincronizar calendarios."
            R.string.vm_calendar_permissions_to_configure -> "Concede los permisos de calendario para configurar un calendario de destino."
            R.string.vm_selected_calendar -> "Calendario seleccionado: %1\$s"
            R.string.url_err_blank -> "La URL del Relay no puede estar vacía."
            R.string.url_err_malformed -> "La URL del Relay no tiene un formato válido."
            R.string.url_err_missing_scheme -> "La URL debe incluir esquema (https://, o http:// solo para pruebas locales)."
            R.string.url_err_missing_host -> "La URL del Relay debe incluir un host."
            R.string.url_err_invalid_port -> "El puerto de la URL debe estar entre 1 y 65535."
            R.string.url_err_public_http -> "Las conexiones públicas deben usar https://; http:// solo se permite para localhost/loopback."
            R.string.url_err_unsupported_scheme -> "Esquema de URL no compatible."
            else -> return ""
        }
        return if (args.isEmpty()) fallback else String.format(Locale.ROOT, fallback, *args)
    }

    private fun urlErrorRes(result: UrlValidationResult.Invalid): Int = when (result.errorCode) {
        UrlValidationError.BLANK -> R.string.url_err_blank
        UrlValidationError.MALFORMED -> R.string.url_err_malformed
        UrlValidationError.MISSING_SCHEME -> R.string.url_err_missing_scheme
        UrlValidationError.MISSING_HOST -> R.string.url_err_missing_host
        UrlValidationError.INVALID_PORT -> R.string.url_err_invalid_port
        UrlValidationError.PUBLIC_HTTP_FORBIDDEN -> R.string.url_err_public_http
        UrlValidationError.UNSUPPORTED_SCHEME -> R.string.url_err_unsupported_scheme
        null -> R.string.url_err_malformed
    }
}
