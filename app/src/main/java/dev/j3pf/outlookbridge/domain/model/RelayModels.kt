package dev.j3pf.outlookbridge.domain.model

import java.io.File

data class HealthStatus(
    val ok: Boolean,
    val service: String,
    val version: String,
    val uptimeSec: Long,
    val lastSeq: Long,
    val wsClients: Int,
)

sealed class RelayEventType(val wireName: String) {
    data object MailReceived : RelayEventType("mail.received")
    object MailUpsert : Unknown("mail.upsert")
    object MailDelete : Unknown("mail.delete")
    data object CalendarUpsert : RelayEventType("calendar.upsert")
    data object CalendarDelete : RelayEventType("calendar.delete")
    data object DaemonHeartbeat : RelayEventType("daemon.heartbeat")
    open class Unknown(val raw: String) : RelayEventType(raw) {
        override fun equals(other: Any?): Boolean = other is Unknown && raw == other.raw
        override fun hashCode(): Int = raw.hashCode()
        override fun toString(): String = "Unknown(raw=$raw)"
    }

    companion object {
        fun fromWire(value: String): RelayEventType = when (value) {
            "mail.received" -> MailReceived
            "mail.upsert" -> MailUpsert
            "mail.delete" -> MailDelete
            "calendar.upsert" -> CalendarUpsert
            "calendar.delete" -> CalendarDelete
            "daemon.heartbeat" -> DaemonHeartbeat
            else -> Unknown(value)
        }
    }
}

data class MailAttachment(
    val attachmentId: String,
    val fileName: String,
    val contentType: String,
    val sizeBytes: Long? = null,
    val index: Int? = null,
    val isInline: Boolean? = null,
    val downloadable: Boolean? = null,
    val cached: Boolean = false,
    val blobId: String? = null,
)

sealed interface RelayEventPayload {
    data class MailReceived(
        val entryId: String,
        val conversationId: String,
        val folderName: String,
        val subject: String,
        val senderName: String,
        val senderEmailAddress: String,
        val receivedTime: String,
        val unread: Boolean,
        val importance: Int,
        val attachmentsCount: Int,
        val body: String,
        val bodyPreview: String,
        val mailKey: String = entryId,
        val isNew: Boolean = true,
        val notify: Boolean = true,
        val attachments: List<MailAttachment> = emptyList(),
        val contentHash: String? = null,
        val updatedSeq: Long? = null,
        val updatedAt: String? = null,
    ) : RelayEventPayload

    data class MailUpsert(
        val mailKey: String,
        val entryId: String = "",
        val conversationId: String = "",
        val folderName: String = "",
        val subject: String = "",
        val senderName: String = "",
        val senderEmailAddress: String = "",
        val receivedTime: String = "",
        val unread: Boolean = false,
        val importance: Int = 0,
        val attachmentsCount: Int = 0,
        val body: String = "",
        val bodyPreview: String = "",
        val isNew: Boolean = false,
        val notify: Boolean = false,
        val attachments: List<MailAttachment> = emptyList(),
        val deleted: Boolean = false,
        val contentHash: String? = null,
        val updatedSeq: Long? = null,
        val updatedAt: String? = null,
    ) : RelayEventPayload

    data class MailDelete(
        val mailKey: String,
        val entryId: String? = null,
        val reason: String? = null,
    ) : RelayEventPayload

    data class CalendarUpsert(
        val calendarKey: String,
        val globalAppointmentId: String?,
        val entryId: String?,
        val subject: String,
        val startUtc: String,
        val endUtc: String,
        val allDay: Boolean,
        val location: String?,
        val organizer: String?,
        val bodyPreview: String?,
        val isRecurring: Boolean,
        val meetingStatus: Int,
        val responseStatus: Int,
        val busyStatus: Int,
        val reminderMinutes: Int,
    ) : RelayEventPayload

    data class CalendarDelete(
        val calendarKey: String,
    ) : RelayEventPayload

    data class DaemonHeartbeat(
        val fieldNames: Set<String> = emptySet(),
    ) : RelayEventPayload

    data class Unknown(
        val rawType: String,
    ) : RelayEventPayload
}

data class RelayEvent(
    val seq: Long,
    val eventId: String,
    val dedupeKey: String,
    val type: RelayEventType,
    val occurredAt: String,
    val receivedAt: String,
    val payload: RelayEventPayload,
)

data class EventsPage(
    val events: List<RelayEvent>,
    val hasMore: Boolean,
    val lastSeq: Long,
)

data class MailItem(
    val mailKey: String,
    val entryId: String?,
    val conversationId: String?,
    val folderName: String?,
    val subject: String,
    val senderName: String?,
    val senderEmailAddress: String?,
    val receivedTime: String,
    val unread: Boolean,
    val isNew: Boolean,
    val importance: Int?,
    val attachmentsCount: Int,
    val attachments: List<MailAttachment>,
    val body: String?,
    val bodyPreview: String?,
    val deleted: Boolean,
    val contentHash: String,
    val updatedSeq: Long,
    val updatedAt: String,
)

data class MailSnapshotPage(
    val items: List<MailItem>,
    val lastSeq: Long,
)

data class MailSnapshotCursor(
    val before: String,
    val beforeSeq: Long,
)

data class MarkReadResult(
    val ok: Boolean,
    val mailKey: String,
    val unread: Boolean,
    val isNew: Boolean,
    val commandId: String,
    val updatedSeq: Long,
)

sealed interface AttachmentRequestResult {
    data class Ready(
        val blobId: String,
        val downloadUrl: String,
        val fileName: String,
        val contentType: String,
        val sizeBytes: Long?,
        val commandId: String? = null,
    ) : AttachmentRequestResult

    data class Pending(
        val commandId: String,
        val mailKey: String? = null,
        val attachmentId: String? = null,
    ) : AttachmentRequestResult
}

sealed interface AttachmentStatusResult {
    data class Ready(
        val blobId: String,
        val downloadUrl: String,
        val fileName: String,
        val contentType: String,
        val sizeBytes: Long?,
    ) : AttachmentStatusResult

    data class Pending(val commandId: String) : AttachmentStatusResult
    data class Failed(val commandId: String, val error: String) : AttachmentStatusResult
    data object Idle : AttachmentStatusResult
}

data class DownloadedBlob(
    val file: File,
    val contentType: String?,
    val contentLength: Long?,
    val fileName: String?,
)

data class CalendarSnapshotItem(
    val calendarKey: String,
    val globalAppointmentId: String?,
    val entryId: String?,
    val subject: String,
    val startUtc: String,
    val endUtc: String,
    val allDay: Boolean,
    val location: String?,
    val organizer: String?,
    val bodyPreview: String?,
    val isRecurring: Boolean,
    val meetingStatus: Int,
    val responseStatus: Int,
    val busyStatus: Int,
    val reminderMinutes: Int,
    val deleted: Boolean,
    val contentHash: String,
    val updatedSeq: Long,
    val updatedAt: String,
)

data class CalendarSnapshot(
    val items: List<CalendarSnapshotItem>,
    val lastSeq: Long,
)

data class AckReceipt(
    val ok: Boolean,
    val lastAckSeq: Long,
)

sealed interface WsServerFrame {
    data class Hello(val lastSeq: Long, val serverTime: String) : WsServerFrame
    data class Event(val event: RelayEvent) : WsServerFrame
    data class Pong(val serverTime: String) : WsServerFrame
    data class Ack(val lastAckSeq: Long) : WsServerFrame
    data class Error(val error: String) : WsServerFrame
    data class AttachmentReady(
        val mailKey: String,
        val attachmentId: String,
        val blobId: String,
        val fileName: String,
        val contentType: String,
        val sizeBytes: Long?,
        val downloadUrl: String,
    ) : WsServerFrame
    data class AttachmentFailed(
        val mailKey: String,
        val attachmentId: String,
        val commandId: String,
        val error: String,
    ) : WsServerFrame
    data class Unknown(val rawType: String) : WsServerFrame
}

typealias AttachmentReadyFrame = WsServerFrame.AttachmentReady
typealias AttachmentFailedFrame = WsServerFrame.AttachmentFailed
