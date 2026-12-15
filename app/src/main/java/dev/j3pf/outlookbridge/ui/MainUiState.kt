package dev.j3pf.outlookbridge.ui

import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.domain.model.SyncDiagnostics

enum class AppTab(val label: String) {
    SETUP("Setup"),
    INBOX("Inbox"),
    MEETINGS("Meetings"),
    DIAGNOSTICS("Diagnostics"),
}

interface ServiceController {
    fun startService()
    fun stopService()
}

data class MainUiState(
    val selectedTab: AppTab = AppTab.SETUP,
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
    val permissionStatus: PermissionStatus = PermissionStatus(false, false, false),
    val availableCalendars: List<CalendarTarget> = emptyList(),
    val selectedCalendarId: Long? = null,
    val calendarPickerMessage: String? = null,
    val recentMail: List<MailMessage> = emptyList(),
    val selectedMail: MailMessage? = null,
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
