package dev.j3pf.outlookbridge.data.network

import dev.j3pf.outlookbridge.data.network.dto.AckResponseDto
import dev.j3pf.outlookbridge.data.network.dto.AttachmentRequestResponseDto
import dev.j3pf.outlookbridge.data.network.dto.AttachmentStatusResponseDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarSnapshotItemDto
import dev.j3pf.outlookbridge.data.network.dto.CalendarUpsertPayloadDto
import dev.j3pf.outlookbridge.data.network.dto.EventsPageDto
import dev.j3pf.outlookbridge.data.network.dto.HealthResponseDto
import dev.j3pf.outlookbridge.data.network.dto.MailAttachmentDto
import dev.j3pf.outlookbridge.data.network.dto.MailDeletePayloadDto
import dev.j3pf.outlookbridge.data.network.dto.MailItemDto
import dev.j3pf.outlookbridge.data.network.dto.MailReceivedPayloadDto
import dev.j3pf.outlookbridge.data.network.dto.MailSnapshotResponseDto
import dev.j3pf.outlookbridge.data.network.dto.MailUpsertPayloadDto
import dev.j3pf.outlookbridge.data.network.dto.MarkReadResponseDto
import dev.j3pf.outlookbridge.data.network.dto.RelayEventDto
import dev.j3pf.outlookbridge.domain.model.AckReceipt
import dev.j3pf.outlookbridge.domain.model.AttachmentRequestResult
import dev.j3pf.outlookbridge.domain.model.AttachmentStatusResult
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshot
import dev.j3pf.outlookbridge.domain.model.CalendarSnapshotItem
import dev.j3pf.outlookbridge.domain.model.EventsPage
import dev.j3pf.outlookbridge.domain.model.HealthStatus
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.MailSnapshotPage
import dev.j3pf.outlookbridge.domain.model.MarkReadResult
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.decodeFromJsonElement
import kotlinx.serialization.json.intOrNull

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
    val eventPayload = when {
        eventType == RelayEventType.MailReceived -> {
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
                mailKey = dto.mailKey?.trim()?.takeIf { it.isNotEmpty() } ?: dto.entryId.trim(),
                isNew = dto.isNew,
                notify = dto.notify,
                attachments = dto.attachments.map(MailAttachmentDto::toDomain),
                contentHash = dto.contentHash,
                updatedSeq = dto.updatedSeq,
                updatedAt = dto.updatedAt,
            )
        }
        eventType == RelayEventType.MailUpsert -> {
            val dto = json.decodeFromJsonElement<MailUpsertPayloadDto>(payload)
            RelayEventPayload.MailUpsert(
                mailKey = dto.mailKey.trim().ifBlank { dto.entryId.trim() },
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
                isNew = dto.isNew,
                notify = dto.notify,
                attachments = dto.attachments.map(MailAttachmentDto::toDomain),
                deleted = dto.deleted,
                contentHash = dto.contentHash,
                updatedSeq = dto.updatedSeq,
                updatedAt = dto.updatedAt,
            )
        }
        eventType == RelayEventType.MailDelete -> {
            val dto = json.decodeFromJsonElement<MailDeletePayloadDto>(payload)
            RelayEventPayload.MailDelete(dto.mailKey.trim(), dto.entryId?.trim()?.takeIf { it.isNotEmpty() }, dto.reason)
        }
        eventType == RelayEventType.CalendarUpsert -> {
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
        eventType == RelayEventType.CalendarDelete -> {
            val calendarKey = json.decodeFromJsonElement<dev.j3pf.outlookbridge.data.network.dto.CalendarDeletePayloadDto>(payload).calendarKey
            RelayEventPayload.CalendarDelete(calendarKey)
        }
        eventType == RelayEventType.DaemonHeartbeat -> RelayEventPayload.DaemonHeartbeat(
            fieldNames = (payload as? JsonObject)?.keys.orEmpty(),
        )
        else -> RelayEventPayload.Unknown(eventType.wireName)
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

internal fun MailSnapshotResponseDto.toDomain() = MailSnapshotPage(
    items = items.map(MailItemDto::toDomain),
    lastSeq = lastSeq,
)

private fun MailItemDto.toDomain() = MailItem(
    mailKey = mailKey.trim(),
    entryId = entryId?.trim()?.takeIf { it.isNotEmpty() },
    conversationId = conversationId,
    folderName = folderName,
    subject = subject,
    senderName = senderName,
    senderEmailAddress = senderEmailAddress,
    receivedTime = receivedTime,
    unread = unread,
    isNew = isNew,
    importance = (importance as? JsonPrimitive)?.intOrNull,
    attachmentsCount = attachmentsCount,
    attachments = attachments.map(MailAttachmentDto::toDomain),
    body = body,
    bodyPreview = bodyPreview,
    deleted = deleted,
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    updatedAt = updatedAt,
)

private fun MailAttachmentDto.toDomain() = MailAttachment(
    attachmentId = attachmentId,
    fileName = fileName,
    contentType = contentType,
    sizeBytes = sizeBytes,
    index = index,
    isInline = isInline,
    downloadable = downloadable,
    cached = cached,
    blobId = blobId,
)

internal fun MarkReadResponseDto.toDomain() = MarkReadResult(
    ok = ok,
    mailKey = mailKey,
    unread = unread,
    isNew = isNew,
    commandId = commandId,
    updatedSeq = updatedSeq,
)

internal fun AttachmentRequestResponseDto.toDomain(): AttachmentRequestResult = when (status) {
    "ready" -> AttachmentRequestResult.Ready(
        blobId = requireNotNull(blobId),
        downloadUrl = requireNotNull(downloadUrl),
        fileName = requireNotNull(fileName),
        contentType = requireNotNull(contentType),
        sizeBytes = sizeBytes,
        commandId = commandId,
    )
    "pending" -> AttachmentRequestResult.Pending(
        commandId = requireNotNull(commandId),
        mailKey = mailKey,
        attachmentId = attachmentId,
    )
    else -> error("Unsupported attachment request status: $status")
}

internal fun AttachmentStatusResponseDto.toDomain(): AttachmentStatusResult = when (status) {
    "ready" -> AttachmentStatusResult.Ready(
        blobId = requireNotNull(blobId),
        downloadUrl = requireNotNull(downloadUrl),
        fileName = requireNotNull(fileName),
        contentType = requireNotNull(contentType),
        sizeBytes = sizeBytes,
    )
    "pending" -> AttachmentStatusResult.Pending(requireNotNull(commandId))
    "failed" -> AttachmentStatusResult.Failed(requireNotNull(commandId), requireNotNull(error))
    "idle" -> AttachmentStatusResult.Idle
    else -> error("Unsupported attachment status: $status")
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

internal fun AckResponseDto.toDomain() = AckReceipt(
    ok = ok,
    lastAckSeq = lastAckSeq,
)
