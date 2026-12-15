package dev.j3pf.outlookbridge.domain.model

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
    data object CalendarUpsert : RelayEventType("calendar.upsert")
    data object CalendarDelete : RelayEventType("calendar.delete")
    data object DaemonHeartbeat : RelayEventType("daemon.heartbeat")
    data class Unknown(val raw: String) : RelayEventType(raw)

    companion object {
        fun fromWire(value: String): RelayEventType = when (value) {
            "mail.received" -> MailReceived
            "calendar.upsert" -> CalendarUpsert
            "calendar.delete" -> CalendarDelete
            "daemon.heartbeat" -> DaemonHeartbeat
            else -> Unknown(value)
        }
    }
}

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
    data class Unknown(val rawType: String) : WsServerFrame
}
