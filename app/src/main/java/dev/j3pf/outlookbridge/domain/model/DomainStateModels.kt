package dev.j3pf.outlookbridge.domain.model

data class MailMessage(
    val eventId: String,
    val dedupeKey: String,
    val seq: Long,
    val senderName: String,
    val senderEmailAddress: String,
    val subject: String,
    val receivedTime: String,
    val bodyPreview: String,
    val body: String,
    val unread: Boolean,
    val importance: Int,
    val attachmentsCount: Int,
    val conversationId: String,
    val folderName: String,
    val mailKey: String = eventId,
    val isNew: Boolean = false,
    val deleted: Boolean = false,
    val attachments: List<MailAttachment> = emptyList(),
    val contentHash: String = "",
    val updatedSeq: Long = seq,
    val updatedAt: String = receivedTime,
)

enum class NotificationOutboxStatus {
    PENDING,
    POSTED,
    SKIPPED,
}

data class NotificationOutboxEntry(
    val eventId: String,
    val notificationId: Int,
    val senderDisplay: String,
    val subject: String,
    val bodyPreview: String,
    val body: String,
    val receivedTime: String,
    val status: NotificationOutboxStatus,
)

data class CalendarMapping(
    val calendarKey: String,
    val androidEventId: Long?,
    val contentHash: String,
    val updatedSeq: Long,
    val deleted: Boolean,
    val subject: String = "",
    val startUtc: String = "",
    val endUtc: String = "",
    val allDay: Boolean = false,
    val location: String? = null,
    val organizer: String? = null,
    val bodyPreview: String? = null,
    val isRecurring: Boolean = false,
    val busyStatusRaw: Int = 2,
    val meetingStatusRaw: Int = 0,
    val responseStatusRaw: Int = 0,
    val reminderMinutes: Int = 0,
)

data class CalendarTarget(
    val calendarId: Long,
    val displayName: String,
    val accountName: String,
    val accountType: String,
    val isLocalDedicated: Boolean,
    val isWritable: Boolean,
    val syncIdSupported: Boolean = true,
)

enum class ConnectionState {
    DISCONNECTED,
    CONNECTING,
    CONNECTED,
    AUTH_ERROR,
    NETWORK_ERROR,
}

data class LocalDiagnosticsSnapshot(
    val localLastSeq: Long,
    val lastAckSeq: Long,
    val helloLastSeq: Long?,
    val lastHeartbeatAt: String?,
    val lastEventAt: String?,
    val lastRestSyncAt: String?,
    val historyGapDetected: Boolean,
    val historyGapDetail: String?,
    val lastError: String?,
)

data class SyncDiagnostics(
    val connectionState: ConnectionState,
    val serviceRunning: Boolean,
    val backgroundEnabled: Boolean,
    val helloLastSeq: Long?,
    val localLastSeq: Long,
    val lastAckSeq: Long,
    val lastHeartbeatAt: String?,
    val lastEventAt: String?,
    val lastRestSyncAt: String?,
    val historyGapDetected: Boolean,
    val historyGapDetail: String?,
    val lastError: String?,
    val selectedCalendarName: String?,
    val selectedCalendarId: Long?,
    val consecutiveFailures: Int = 0,
)

data class AppSettings(
    val relayBaseUrl: String,
    val deviceId: String,
    val backgroundServiceEnabled: Boolean,
    val selectedCalendarId: Long?,
    val selectedCalendarAccountName: String?,
    val selectedCalendarAccountType: String?,
    val mailNotificationsEnabled: Boolean,
    val calendarSyncEnabled: Boolean,
    val hidePreviewOnLockScreen: Boolean,
    val preferredLanguage: String = DEFAULT_LANGUAGE_TAG,
    val consecutiveFailures: Int = 0,
    val treatRelayZAsLocalTime: Boolean = true,
) {
    companion object {
        const val DEFAULT_LANGUAGE_TAG = "es"
    }
}

data class PermissionStatus(
    val notificationsGranted: Boolean,
    val readCalendarGranted: Boolean,
    val writeCalendarGranted: Boolean,
)
