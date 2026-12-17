package dev.j3pf.outlookbridge.ui

import androidx.annotation.StringRes
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.sync.AttachmentDownloadState
import dev.j3pf.outlookbridge.domain.model.SyncDiagnostics
import dev.j3pf.outlookbridge.i18n.AppLocale

enum class AppTab(@StringRes val labelRes: Int) {
    HOME(R.string.tab_home),
    INBOX(R.string.tab_inbox),
    MEETINGS(R.string.tab_meetings),
    DIAGNOSTICS(R.string.tab_diagnostics),
    SETUP(R.string.tab_setup),
}

@StringRes
fun ConnectionState.labelRes(): Int = when (this) {
    ConnectionState.DISCONNECTED -> R.string.conn_state_disconnected
    ConnectionState.CONNECTING -> R.string.conn_state_connecting
    ConnectionState.CONNECTED -> R.string.conn_state_connected
    ConnectionState.AUTH_ERROR -> R.string.conn_state_auth_error
    ConnectionState.NETWORK_ERROR -> R.string.conn_state_network_error
}

interface ServiceController {
    fun startService()
    fun stopService()
    fun ensurePeriodicSync() = Unit
}

data class AttachmentUiKey(val mailKey: String, val attachmentId: String)

data class MainUiState(
    val selectedTab: AppTab = AppTab.HOME,
    val preferredLanguage: String = AppLocale.SPANISH,
    val relayUrlInput: String = "",
    val tokenInput: String = "",
    val hasSavedToken: Boolean = false,
    val configValidationError: String? = null,
    val reachabilityStatus: String? = null,
    val tokenValidationStatus: String? = null,
    val isTestingReachability: Boolean = false,
    val isValidatingToken: Boolean = false,
    val isRefreshing: Boolean = false,
    val backgroundServiceEnabled: Boolean = false,
    val mailNotificationsEnabled: Boolean = true,
    val calendarSyncEnabled: Boolean = true,
    val hidePreviewOnLockScreen: Boolean = false,
    val treatRelayZAsLocalTime: Boolean = true,
    val permissionStatus: PermissionStatus = PermissionStatus(false, false, false),
    val availableCalendars: List<CalendarTarget> = emptyList(),
    val selectedCalendarId: Long? = null,
    val calendarPickerMessage: String? = null,
    val recentMail: List<MailMessage> = emptyList(),
    val selectedMail: MailMessage? = null,
    val attachmentStates: Map<AttachmentUiKey, AttachmentDownloadState> = emptyMap(),
    val attachmentOpenError: String? = null,
    val syncedMeetings: List<CalendarMapping> = emptyList(),
    val diagnostics: SyncDiagnostics = SyncDiagnostics(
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
