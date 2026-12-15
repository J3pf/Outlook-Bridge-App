package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotItemDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarUpsertPayloadDto
import dev.j3pf.outlookbridge.data.network.dto.EventsPageDto
import dev.j3pf.outlookbridge.data.network.dto.HealthResponseDto
import dev.j3pf.outlookbridge.data.network.dto.MailReceivedPayloadDto
import dev.j3pf.outlookbridge.data.network.dto.RelayEventDto
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.decodeFromJsonElement

internal fun HealthResponseDto.toDomain() = HealthStatus(
    ok = ok,
    service = service,
    version = version,
    uptimeSec = uptimeSec,
    lastSeq = lastSeq,
    wsClients = wsClients,
)

internal fun EventsPageDto.toDomain(json: Json) = EventsPage(
    events = events.map { it.toDomain(json) },
    hasMore = hasMore,
    lastSeq = lastSeq,
)

internal fun RelayEventDto.toDomain(json: Json): RelayEvent {
    val eventType = RelayEventType.fromWire(type)
    val eventPayload = when (eventType) {
        RelayEventType.MailReceived -> {
            val dto = json.decodeFromJsonElement<MailReceivedPayloadDto>(payload)
            RelayEventPayload.MailReceived(
                entryId = dto.entryId,
                conversationId = dto.conversationId,
                folderName = dto.folderName,
                subject = dto.subject,
                senderName = dto.senderName,
                senderEmailAddress = dto.senderEmailAddress,
                receivedTime = dto.receivedTime,
                unread = dto.unread,
                importance = dto.importance,
                attachmentsCount = dto.attachmentsCount,
                body = dto.body,
                bodyPreview = dto.bodyPreview,
            )
        }
        RelayEventType.CalendarUpsert -> {
            val dto = json.decodeFromJsonElement<CalendarUpsertPayloadDto>(payload)
            RelayEventPayload.CalendarUpsert(
                calendarKey = dto.calendarKey,
                globalAppointmentId = dto.globalAppointmentId,
                entryId = dto.entryId,
                subject = dto.subject,
                startUtc = dto.startUtc,
                endUtc = dto.endUtc,
                allDay = dto.allDay,
                location = dto.location,
                organizer = dto.organizer,
                bodyPreview = dto.bodyPreview,
                isRecurring = dto.isRecurring,
                meetingStatus = dto.meetingStatus,
                responseStatus = dto.responseStatus,
                busyStatus = dto.busyStatus,
                reminderMinutes = dto.reminderMinutes,
            )
        }
        RelayEventType.CalendarDelete -> {
            val calendarKey = json.decodeFromJsonElement<dev.j3pf.outlookbridge.data.network.dto.CalendarDeletePayloadDto>(payload).calendarKey
            RelayEventPayload.CalendarDelete(calendarKey)
        }
        RelayEventType.DaemonHeartbeat -> RelayEventPayload.DaemonHeartbeat(
            fieldNames = (payload as? JsonObject)?.keys.orEmpty(),
        )
        is RelayEventType.Unknown -> RelayEventPayload.Unknown(eventType.raw)
    }
    return RelayEvent(
        seq = seq,
        eventId = eventId,
        dedupeKey = dedupeKey,
        type = eventType,
        occurredAt = occurredAt,
        receivedAt = receivedAt,
        payload = eventPayload,
    )
}

internal fun CalendarSnapshotDto.toDomain() = CalendarSnapshot(
    items = items.map(CalendarSnapshotItemDto::toDomain),
    lastSeq = lastSeq,
)

private fun CalendarSnapshotItemDto.toDomain() = CalendarSnapshotItem(
    calendarKey = calendarKey,
    globalAppointmentId = globalAppointmentId,
    entryId = entryId,
    subject = subject,
    startUtc = startUtc,
    endUtc = endUtc,
    allDay = allDay,
    location = location,
    organizer = organizer,
    bodyPreview = bodyPreview,
    isRecurring = isRecurring,
    meetingStatus = meetingStatus,
    responseStatus = responseStatus,
    busyStatus = busyStatus,
    reminderMinutes = reminderMinutes,
    deleted = deleted,
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    updatedAt = updatedAt,
)

internal fun dev.j3pf.outlookbridge.data.network.dto.AckResponseDto.toDomain() = AckReceipt(
    ok = ok,
    lastAckSeq = lastAckSeq,
)
