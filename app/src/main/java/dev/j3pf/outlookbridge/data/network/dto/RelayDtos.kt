package dev.j3pf.outlookbridge.data.network.dto

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonNull

@Serializable
data class HealthResponseDto(
    val ok: Boolean,
    val service: String,
    val version: String,
    val uptimeSec: Long,
    val lastSeq: Long,
    val wsClients: Int,
)

@Serializable
data class RelayEventDto(
    val seq: Long,
    val eventId: String,
    val dedupeKey: String,
    val type: String,
    val occurredAt: String,
    val receivedAt: String,
    val payload: JsonElement = JsonNull,
)

@Serializable
data class EventsPageDto(
    val events: List<RelayEventDto>,
    val hasMore: Boolean,
    val lastSeq: Long,
)

@Serializable
data class CalendarSnapshotDto(
    val items: List<CalendarSnapshotItemDto>,
    val lastSeq: Long,
)

@Serializable
data class CalendarSnapshotItemDto(
    val calendarKey: String,
    val globalAppointmentId: String? = null,
    val entryId: String? = null,
    val subject: String,
    val startUtc: String,
    val endUtc: String,
    val allDay: Boolean = false,
    val location: String? = null,
    val organizer: String? = null,
    val bodyPreview: String? = null,
    val isRecurring: Boolean = false,
    val meetingStatus: Int = 0,
    val responseStatus: Int = 0,
    val busyStatus: Int = 2,
    val reminderMinutes: Int = 0,
    val deleted: Boolean = false,
    val contentHash: String = "",
    val updatedSeq: Long = 0,
    val updatedAt: String = "",
)

@Serializable
data class AckRequestDto(
    val deviceId: String,
    val platform: String,
    val lastAckSeq: Long,
)

@Serializable
data class AckResponseDto(
    val ok: Boolean,
    val lastAckSeq: Long,
)

@Serializable
data class MailReceivedPayloadDto(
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
)

@Serializable
data class CalendarUpsertPayloadDto(
    val calendarKey: String,
    val subject: String,
    val startUtc: String,
    val endUtc: String,
    val globalAppointmentId: String? = null,
    val entryId: String? = null,
    val allDay: Boolean = false,
    val location: String? = null,
    val organizer: String? = null,
    val bodyPreview: String? = null,
    val isRecurring: Boolean = false,
    val meetingStatus: Int = 0,
    val responseStatus: Int = 0,
    val busyStatus: Int = 2,
    val reminderMinutes: Int = 0,
)

@Serializable
data class CalendarDeletePayloadDto(
    val calendarKey: String,
)

@Serializable
data class DaemonHeartbeatPayloadDto(
    val properties: Map<String, JsonElement> = emptyMap(),
)

@Serializable
data class WsInboundFrame(
    val type: String,
    val lastSeq: Long? = null,
    val serverTime: String? = null,
    val event: RelayEventDto? = null,
    val lastAckSeq: Long? = null,
    val error: String? = null,
)

@Serializable
data class WsOutboundFrame(
    val type: String,
    val deviceId: String? = null,
    val platform: String? = null,
    val lastAckSeq: Long? = null,
)
