package dev.j3pf.outlookbridge.domain.ports

import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AppSettings
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.LocalDiagnosticsSnapshot
import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.DownloadedBlob
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.WsServerFrame
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.flowOf
import java.io.File

sealed interface RelayError {
    val message: String

    data class Unauthorized(override val message: String) : RelayError
    data class BadRequest(override val message: String) : RelayError
    data class NotFound(override val message: String) : RelayError
    data class ServerError(val code: Int, override val message: String) : RelayError
    data class InsecureTransport(override val message: String) : RelayError
    data class NetworkFailure(override val message: String) : RelayError
    data class MalformedPayload(override val message: String) : RelayError
    data class UnsupportedOperation(override val message: String) : RelayError
}

sealed interface RelayCallResult<out T> {
    data class Success<T>(val value: T) : RelayCallResult<T>
    data class Failure(val error: RelayError) : RelayCallResult<Nothing>
}

sealed interface WsClientEvent {
    data object Connected : WsClientEvent
    data class Frame(val frame: WsServerFrame) : WsClientEvent
    data class AuthRejected(val code: Int, val message: String) : WsClientEvent
    data class Disconnected(val reason: String, val isError: Boolean) : WsClientEvent
}

interface RelayApiClient {
    suspend fun checkHealth(baseUrl: String): RelayCallResult<HealthStatus>
    suspend fun fetchEvents(
        baseUrl: String,
        token: String,
        sinceSeq: Long,
        limit: Int = 500,
    ): RelayCallResult<EventsPage>

    suspend fun fetchCalendarSnapshot(
        baseUrl: String,
        token: String,
        includeDeleted: Boolean = true,
    ): RelayCallResult<CalendarSnapshot>

    suspend fun postAck(
        baseUrl: String,
        token: String,
        deviceId: String,
        lastAckSeq: Long,
    ): RelayCallResult<AckReceipt>

    suspend fun fetchMails(
        baseUrl: String,
        token: String,
        includeDeleted: Boolean = false,
        limit: Int = 500,
        before: String? = null,
        beforeSeq: Long? = null,
    ): RelayCallResult<MailSnapshotPage> = unsupportedMailOperation()

    suspend fun markMailRead(
        baseUrl: String,
        token: String,
        mailKey: String,
        read: Boolean = true,
    ): RelayCallResult<MarkReadResult> = unsupportedMailOperation()

    suspend fun requestAttachment(
        baseUrl: String,
        token: String,
        mailKey: String,
        attachmentId: String,
    ): RelayCallResult<AttachmentRequestResult> = unsupportedMailOperation()

    suspend fun fetchAttachmentStatus(
        baseUrl: String,
        token: String,
        mailKey: String,
        attachmentId: String,
    ): RelayCallResult<AttachmentStatusResult> = unsupportedMailOperation()

    suspend fun downloadBlob(
        baseUrl: String,
        token: String,
        blobId: String,
        destinationFile: File,
    ): RelayCallResult<DownloadedBlob> = unsupportedMailOperation()
}

private fun <T> unsupportedMailOperation(): RelayCallResult<T> =
    RelayCallResult.Failure(RelayError.UnsupportedOperation("This Relay API client does not support mail operations."))

interface RelayWebSocketClient {
    fun connect(baseUrl: String, token: String): Flow<WsClientEvent>
    suspend fun sendAck(deviceId: String, lastAckSeq: Long): Boolean
    suspend fun sendPing(): Boolean
    fun close()
}

interface TokenStore {
    suspend fun getToken(): String?
    suspend fun saveToken(token: String)
    suspend fun clearToken()
}

interface SettingsStore {
    val settings: Flow<AppSettings>
    suspend fun getSettings(): AppSettings
    suspend fun updateRelayBaseUrl(url: String)
    suspend fun updateBackgroundServiceEnabled(enabled: Boolean)
    suspend fun updateSelectedCalendar(
        calendarId: Long?,
        accountName: String?,
        accountType: String?,
    )
    suspend fun updateNotificationPrefs(
        mailEnabled: Boolean,
        calendarSyncEnabled: Boolean,
        hideLockScreenPreview: Boolean,
    )
    suspend fun updatePreferredLanguage(languageTag: String) = Unit
    suspend fun updateTreatRelayZAsLocalTime(enabled: Boolean) = Unit
    suspend fun recordConnectionFailure(): Int = 0
    suspend fun resetConnectionFailures() = Unit
}

data class CalendarUpsertSyncInput(
    val seq: Long,
    val payload: RelayEventPayload.CalendarUpsert,
)

data class CalendarDeleteSyncInput(
    val seq: Long,
    val calendarKey: String,
)

data class EventApplyResult(
    val newlyAppliedCount: Int,
    val newLastSeq: Long,
    val pendingMailNotifications: List<NotificationOutboxEntry>,
    val calendarUpserts: List<CalendarUpsertSyncInput>,
    val calendarDeletes: List<CalendarDeleteSyncInput>,
    val latestHeartbeatAt: String?,
    val latestEventAt: String?,
)

data class MarkMailReadOutcome(
    val mailKey: String,
    val notificationIdsToCancel: List<Int>,
)

data class PendingMarkReadAction(
    val mailKey: String,
    val read: Boolean,
    val queuedAt: String,
    val attempts: Int,
    val lastError: String?,
)

interface LocalEventStore {
    suspend fun applyEventsAtomically(
        events: List<RelayEvent>,
        advanceCursor: Boolean,
    ): EventApplyResult

    suspend fun upsertMailSnapshot(items: List<MailItem>, lastSeq: Long? = null) = Unit
    suspend fun markMailReadOptimistic(mailKey: String): MarkMailReadOutcome =
        MarkMailReadOutcome(mailKey, emptyList())
    suspend fun reconcileMarkReadSuccess(mailKey: String, updatedSeq: Long?) = Unit
    suspend fun getPendingMarkReadActions(): List<PendingMarkReadAction> = emptyList()
    suspend fun incrementPendingMarkReadAttempt(mailKey: String, error: String?) = Unit
    suspend fun updateAttachmentState(mailKey: String, attachment: MailAttachment) = Unit

    suspend fun getLastSeq(): Long
    suspend fun getLastAckSeq(): Long
    suspend fun markAcked(seq: Long)
    suspend fun getDiagnosticsState(): LocalDiagnosticsSnapshot
    suspend fun recordSyncMetadata(
        helloLastSeq: Long? = null,
        lastRestSyncAt: String? = null,
        lastHeartbeatAt: String? = null,
        historyGapDetected: Boolean? = null,
        historyGapDetail: String? = null,
        lastError: String? = null,
        clearLastError: Boolean = false,
    )

    fun observeRecentMail(limit: Int = 100): Flow<List<MailMessage>>
    fun observeMailByKey(mailKey: String): Flow<MailMessage?> = flowOf(null)
    fun observeMailById(eventId: String): Flow<MailMessage?>
    fun observeSyncedMeetings(): Flow<List<CalendarMapping>>
    suspend fun getPendingNotificationOutbox(): List<NotificationOutboxEntry>
    suspend fun markNotificationPosted(eventId: String)
    fun observeDiagnosticsSnapshot(): Flow<LocalDiagnosticsSnapshot>
}

sealed interface CalendarListResult {
    data class Success(val calendars: List<CalendarTarget>) : CalendarListResult
    data object PermissionDenied : CalendarListResult
    data class Error(val message: String) : CalendarListResult
}

sealed interface CalendarTargetResult {
    data class Ready(val target: CalendarTarget) : CalendarTargetResult
    data object PermissionDenied : CalendarTargetResult
    data class SelectionRequired(val reason: String, val available: List<CalendarTarget>) : CalendarTargetResult
    data class Error(val message: String) : CalendarTargetResult
}

sealed interface CalendarApplyOutcome {
    data class Inserted(val androidEventId: Long) : CalendarApplyOutcome
    data class Updated(val androidEventId: Long) : CalendarApplyOutcome
    data class Unchanged(val androidEventId: Long) : CalendarApplyOutcome
    data object PermissionDenied : CalendarApplyOutcome
    data class ProviderError(val message: String, val syncIdUnsupported: Boolean = false) : CalendarApplyOutcome
}

sealed interface CalendarDeleteOutcome {
    data object Deleted : CalendarDeleteOutcome
    data object AlreadyAbsent : CalendarDeleteOutcome
    data object PermissionDenied : CalendarDeleteOutcome
    data class ProviderError(val message: String) : CalendarDeleteOutcome
}

data class CalendarReconcileOutcome(
    val upsertedCount: Int,
    val deletedCount: Int,
    val errors: List<String>,
)

interface CalendarSyncAdapter {
    suspend fun listWritableCalendars(): CalendarListResult
    suspend fun ensureOrCreateTargetCalendar(preferredCalendarId: Long?): CalendarTargetResult
    suspend fun applyCalendarEvent(
        target: CalendarTarget,
        input: CalendarUpsertSyncInput,
    ): CalendarApplyOutcome

    suspend fun deleteCalendarEvent(
        target: CalendarTarget,
        input: CalendarDeleteSyncInput,
    ): CalendarDeleteOutcome

    suspend fun reconcileSnapshot(
        target: CalendarTarget,
        snapshot: CalendarSnapshot,
    ): CalendarReconcileOutcome
}

interface NotificationDispatcher {
    fun ensureChannels()
    fun postMailNotification(
        entry: NotificationOutboxEntry,
        hidePreviewOnLockScreen: Boolean,
    ): Boolean

    fun postMailNotification(
        entry: NotificationOutboxEntry,
        hidePreviewOnLockScreen: Boolean,
        mailKey: String?,
    ): Boolean = postMailNotification(entry, hidePreviewOnLockScreen)

    fun cancelMailNotifications(mailKey: String, notificationIds: List<Int> = emptyList()) = Unit

    fun postCalendarSyncSummary(
        updatedCount: Int,
        deletedCount: Int,
        errorMessage: String?,
    )

    fun updateRelayStatusNotification(statusText: String)

    fun postConnectionFailureAlert(attempts: Int, detail: String?) = Unit

    fun dismissConnectionFailureAlert() = Unit
}
