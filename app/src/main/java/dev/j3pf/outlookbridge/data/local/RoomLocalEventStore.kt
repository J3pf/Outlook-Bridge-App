package dev.j3pf.outlookbridge.data.local

import androidx.room.withTransaction
import dev.j3pf.outlookbridge.data.local.db.CalendarMappingEntity
import dev.j3pf.outlookbridge.data.local.db.MailMessageEntity
import dev.j3pf.outlookbridge.data.local.db.NotificationOutboxEntity
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.PendingMarkReadEntity
import dev.j3pf.outlookbridge.data.local.db.SeenEventEntity
import dev.j3pf.outlookbridge.data.local.db.SyncStateEntity
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.LocalDiagnosticsSnapshot
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxStatus
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import dev.j3pf.outlookbridge.domain.ports.EventApplyResult
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.MarkMailReadOutcome
import dev.j3pf.outlookbridge.domain.ports.PendingMarkReadAction
import dev.j3pf.outlookbridge.domain.rules.NotificationIdGenerator
import dev.j3pf.outlookbridge.domain.rules.RelayTimestampParser
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import kotlinx.serialization.json.put
import java.time.Instant

class RoomLocalEventStore(
    private val database: OutlookBridgeDatabase,
) : LocalEventStore {
    private val seenEvents get() = database.seenEventDao()
    private val mailMessages get() = database.mailMessageDao()
    private val pendingMarkReads get() = database.pendingMarkReadDao()
    private val notificationOutbox get() = database.notificationOutboxDao()
    private val syncState get() = database.syncStateDao()

    override suspend fun applyEventsAtomically(
        events: List<RelayEvent>,
        advanceCursor: Boolean,
    ): EventApplyResult = database.withTransaction {
        syncState.insertIfAbsent(SyncStateEntity())
        var state = syncState.get() ?: SyncStateEntity()
        var newlyAppliedCount = 0
        val pendingNotifications = mutableListOf<NotificationOutboxEntry>()
        val calendarUpserts = mutableListOf<CalendarUpsertSyncInput>()
        val calendarDeletes = mutableListOf<CalendarDeleteSyncInput>()

        events.forEach { event ->
            val alreadySeen = seenEvents.existsByEventId(event.eventId) ||
                seenEvents.existsByDedupeKey(event.dedupeKey)
            if (alreadySeen) return@forEach

            val insertedRowId = seenEvents.insert(
                SeenEventEntity(
                    eventId = event.eventId,
                    dedupeKey = event.dedupeKey,
                    seq = event.seq,
                    type = event.type.wireName,
                    occurredAt = event.occurredAt,
                    receivedAt = event.receivedAt,
                    appliedAt = event.receivedAt,
                ),
            )
            if (insertedRowId == -1L) return@forEach

            newlyAppliedCount += 1
            when (event.type) {
                RelayEventType.MailReceived -> {
                    val payload = event.payload as? RelayEventPayload.MailReceived ?: return@forEach
                    val rawMailKey = payload.mailKey.trim().ifBlank { payload.entryId.trim() }
                    if (rawMailKey.isBlank()) return@forEach
                    val mail = payload.toEntity(event, rawMailKey)
                    val canonicalMailKey = upsertMailEntity(mail)
                    if (payload.isNew && payload.notify && !notificationOutbox.existsForMailKey(canonicalMailKey)) {
                        val senderDisplay = payload.senderName.ifBlank { payload.senderEmailAddress }
                        val notification = NotificationOutboxEntity(
                            eventId = event.eventId,
                            notificationId = NotificationIdGenerator.forMailKey(canonicalMailKey),
                            senderDisplay = senderDisplay,
                            subject = payload.subject,
                            bodyPreview = payload.bodyPreview,
                            body = payload.body,
                            receivedTime = payload.receivedTime,
                            status = NotificationOutboxStatus.PENDING.name,
                            mailKey = canonicalMailKey,
                        )
                        if (notificationOutbox.insert(notification) != -1L) {
                            pendingNotifications += notification.toDomain()
                        }
                    }
                }
                RelayEventType.MailUpsert -> {
                    val payload = event.payload as? RelayEventPayload.MailUpsert ?: return@forEach
                    val rawMailKey = payload.mailKey.trim().ifBlank { payload.entryId.trim() }
                    if (rawMailKey.isBlank()) return@forEach
                    val mail = payload.toEntity(event, rawMailKey)
                    if (payload.deleted) {
                        markMailDeleted(mail.mailKey, event, payload.entryId)
                    } else {
                        upsertMailEntity(mail)
                    }
                }
                RelayEventType.MailDelete -> {
                    val payload = event.payload as? RelayEventPayload.MailDelete ?: return@forEach
                    val rawMailKey = payload.mailKey.trim().ifBlank { payload.entryId?.trim().orEmpty() }
                    if (rawMailKey.isNotBlank()) markMailDeleted(rawMailKey, event, payload.entryId)
                }
                RelayEventType.CalendarUpsert -> {
                    (event.payload as? RelayEventPayload.CalendarUpsert)?.let { payload ->
                        calendarUpserts += CalendarUpsertSyncInput(seq = event.seq, payload = payload)
                    }
                }
                RelayEventType.CalendarDelete -> {
                    (event.payload as? RelayEventPayload.CalendarDelete)?.let { payload ->
                        calendarDeletes += CalendarDeleteSyncInput(seq = event.seq, calendarKey = payload.calendarKey)
                    }
                }
                RelayEventType.DaemonHeartbeat, is RelayEventType.Unknown -> Unit
            }
        }

        val latestEventAt = events.maxByOrNull(RelayEvent::seq)?.occurredAt
            ?.let { latestTimestamp(state.lastEventAt, it) }
            ?: state.lastEventAt
        val latestHeartbeatAt = events
            .filter { it.type == RelayEventType.DaemonHeartbeat }
            .maxByOrNull(RelayEvent::seq)
            ?.occurredAt
            ?.let { latestTimestamp(state.lastHeartbeatAt, it) }
            ?: state.lastHeartbeatAt
        val pageLastSeq = events.maxOfOrNull(RelayEvent::seq) ?: state.localLastSeq
        val nextCursor = if (advanceCursor && pageLastSeq > state.localLastSeq) pageLastSeq else state.localLastSeq
        state = state.copy(
            localLastSeq = nextCursor,
            lastHeartbeatAt = latestHeartbeatAt,
            lastEventAt = latestEventAt,
        )
        syncState.replace(state)

        EventApplyResult(
            newlyAppliedCount = newlyAppliedCount,
            newLastSeq = state.localLastSeq,
            pendingMailNotifications = pendingNotifications,
            calendarUpserts = calendarUpserts,
            calendarDeletes = calendarDeletes,
            latestHeartbeatAt = state.lastHeartbeatAt,
            latestEventAt = state.lastEventAt,
        )
    }

    override suspend fun upsertMailSnapshot(items: List<MailItem>, lastSeq: Long?) {
        database.withTransaction {
            items.forEach { item ->
                if (item.mailKey.isBlank()) return@forEach
                upsertMailEntity(item.toEntity(existing = null))
            }
        }
    }

    override suspend fun markMailReadOptimistic(mailKey: String): MarkMailReadOutcome = database.withTransaction {
        mailMessages.markRead(mailKey)
        pendingMarkReads.upsert(
            PendingMarkReadEntity(
                mailKey = mailKey,
                read = true,
                queuedAt = Instant.now().toString(),
            ),
        )
        MarkMailReadOutcome(
            mailKey = mailKey,
            notificationIdsToCancel = notificationOutbox.getNotificationIdsForMailKey(mailKey).distinct(),
        )
    }

    override suspend fun reconcileMarkReadSuccess(mailKey: String, updatedSeq: Long?) {
        database.withTransaction {
            mailMessages.getByMailKey(mailKey)?.let { existing ->
                mailMessages.upsert(
                    existing.copy(
                        unread = false,
                        isNew = false,
                        updatedSeq = maxOf(existing.updatedSeq, updatedSeq ?: existing.updatedSeq),
                    ),
                )
            }
            pendingMarkReads.remove(mailKey)
        }
    }

    override suspend fun getPendingMarkReadActions(): List<PendingMarkReadAction> =
        pendingMarkReads.getPending().map(PendingMarkReadEntity::toDomain)

    override suspend fun incrementPendingMarkReadAttempt(mailKey: String, error: String?) {
        pendingMarkReads.incrementAttempt(mailKey, error)
    }

    override suspend fun updateAttachmentState(mailKey: String, attachment: MailAttachment) {
        database.withTransaction {
            val existing = mailMessages.getByMailKey(mailKey) ?: return@withTransaction
            val attachments = existing.attachmentsJson.decodeAttachments().toMutableList()
            val index = attachments.indexOfFirst { it.attachmentId == attachment.attachmentId }
            if (index >= 0) attachments[index] = attachment else attachments += attachment
            mailMessages.upsert(
                existing.copy(
                    attachmentsJson = attachments.encodeAttachments(),
                    attachmentsCount = attachments.size,
                ),
            )
        }
    }

    override suspend fun getLastSeq(): Long = syncState.get()?.localLastSeq ?: 0L

    override suspend fun getLastAckSeq(): Long = syncState.get()?.lastAckSeq ?: 0L

    override suspend fun markAcked(seq: Long) {
        database.withTransaction {
            syncState.insertIfAbsent(SyncStateEntity())
            syncState.advanceAck(seq)
        }
    }

    override suspend fun getDiagnosticsState(): LocalDiagnosticsSnapshot =
        (syncState.get() ?: SyncStateEntity()).toDiagnostics()

    override suspend fun recordSyncMetadata(
        helloLastSeq: Long?,
        lastRestSyncAt: String?,
        lastHeartbeatAt: String?,
        historyGapDetected: Boolean?,
        historyGapDetail: String?,
        lastError: String?,
        clearLastError: Boolean,
    ) {
        database.withTransaction {
            syncState.insertIfAbsent(SyncStateEntity())
            val current = syncState.get() ?: SyncStateEntity()
            syncState.replace(
                current.copy(
                    helloLastSeq = helloLastSeq ?: current.helloLastSeq,
                    lastRestSyncAt = lastRestSyncAt ?: current.lastRestSyncAt,
                    lastHeartbeatAt = lastHeartbeatAt?.let { latestTimestamp(current.lastHeartbeatAt, it) }
                        ?: current.lastHeartbeatAt,
                    historyGapDetected = historyGapDetected ?: current.historyGapDetected,
                    historyGapDetail = when {
                        historyGapDetected == false -> null
                        historyGapDetail != null -> historyGapDetail
                        else -> current.historyGapDetail
                    },
                    lastError = if (clearLastError) null else lastError ?: current.lastError,
                ),
            )
        }
    }

    override fun observeRecentMail(limit: Int): Flow<List<MailMessage>> {
        val safeLimit = limit.coerceAtLeast(0)
        val fetchLimit = if (safeLimit == 0) 0 else maxOf(safeLimit, 500)
        return mailMessages.observeRecent(fetchLimit).map { rows ->
            rows.map(MailMessageEntity::toDomain)
                .sortedWith(
                    compareByDescending<MailMessage> {
                        RelayTimestampParser.parseInstantOrNull(it.receivedTime) ?: Instant.EPOCH
                    }.thenByDescending { it.seq },
                )
                .take(safeLimit)
        }
    }

    override fun observeMailByKey(mailKey: String): Flow<MailMessage?> =
        mailMessages.observeByMailKey(mailKey).map { it?.toDomain() }

    override fun observeMailById(eventId: String): Flow<MailMessage?> =
        mailMessages.observeByIdentifier(eventId).map { it?.toDomain() }

    override fun observeSyncedMeetings(): Flow<List<CalendarMapping>> =
        database.calendarMappingDao().observeActive().map { rows -> rows.map(CalendarMappingEntity::toDomain) }

    override suspend fun getPendingNotificationOutbox(): List<NotificationOutboxEntry> =
        notificationOutbox.getPending().map(NotificationOutboxEntity::toDomain)

    override suspend fun markNotificationPosted(eventId: String) {
        notificationOutbox.markPosted(eventId)
    }

    override fun observeDiagnosticsSnapshot(): Flow<LocalDiagnosticsSnapshot> =
        syncState.observe().map { (it ?: SyncStateEntity()).toDiagnostics() }

    private suspend fun upsertMailEntity(incoming: MailMessageEntity): String {
        val normalizedIncoming = incoming.copy(
            mailKey = incoming.mailKey.trim(),
            entryId = incoming.entryId?.trim()?.takeIf { it.isNotEmpty() },
        )
        val matches = findMatchingMails(normalizedIncoming.mailKey, normalizedIncoming.entryId)
        val effectiveEntryId = normalizedIncoming.entryId
            ?: matches.firstNotNullOfOrNull { it.entryId?.trim()?.takeIf(String::isNotEmpty) }
        val bestExisting = matches.maxWithOrNull(
            compareBy<MailMessageEntity> { it.updatedSeq }
                .thenBy { effectiveEntryId == null || it.mailKey != effectiveEntryId }
                .thenBy { it.seq },
        )
        val canonicalKey = chooseCanonicalMailKey(normalizedIncoming, effectiveEntryId, matches)
        val baseWinner = when {
            bestExisting == null -> normalizedIncoming
            normalizedIncoming.updatedSeq < bestExisting.updatedSeq -> bestExisting
            bestExisting.deleted && !normalizedIncoming.deleted && normalizedIncoming.updatedSeq <= bestExisting.updatedSeq ->
                bestExisting
            else -> {
                val eventAnchor = matches.firstOrNull { !it.eventId.startsWith("snapshot:") } ?: bestExisting
                if (normalizedIncoming.eventId.startsWith("snapshot:") && !eventAnchor.eventId.startsWith("snapshot:")) {
                    normalizedIncoming.copy(
                        eventId = eventAnchor.eventId,
                        dedupeKey = eventAnchor.dedupeKey,
                        seq = eventAnchor.seq,
                    )
                } else {
                    normalizedIncoming
                }
            }
        }.copy(
            mailKey = canonicalKey,
            entryId = normalizedIncoming.entryId ?: effectiveEntryId,
        )

        val allKeys = (matches.map { it.mailKey } + canonicalKey).distinct()
        val pendingEntries = pendingMarkReads.getByMailKeys(allKeys)
        val hasPendingRead = pendingEntries.any { it.read }
        if (hasPendingRead && pendingEntries.none { it.mailKey == canonicalKey }) {
            pendingMarkReads.upsert(pendingEntries.first().copy(mailKey = canonicalKey))
        }
        pendingEntries
            .filter { it.mailKey != canonicalKey }
            .forEach { pendingMarkReads.remove(it.mailKey) }

        matches
            .filter { it.mailKey != canonicalKey }
            .forEach { superseded ->
                notificationOutbox.reassignMailKey(superseded.mailKey, canonicalKey)
                mailMessages.deleteByMailKey(superseded.mailKey)
            }

        val finalEntity = if (hasPendingRead) {
            baseWinner.copy(unread = false, isNew = false)
        } else {
            baseWinner
        }
        mailMessages.upsert(finalEntity)
        return canonicalKey
    }

    private suspend fun markMailDeleted(mailKey: String, event: RelayEvent, entryId: String?) {
        val normalizedKey = mailKey.trim()
        val normalizedEntryId = entryId?.trim()?.takeIf { it.isNotEmpty() }
        val matches = findMatchingMails(normalizedKey, normalizedEntryId)
        val effectiveEntryId = normalizedEntryId
            ?: matches.firstNotNullOfOrNull { it.entryId?.trim()?.takeIf(String::isNotEmpty) }
        val current = matches.maxWithOrNull(
            compareBy<MailMessageEntity> { it.updatedSeq }
                .thenBy { effectiveEntryId == null || it.mailKey != effectiveEntryId }
                .thenBy { it.seq },
        )
        if (current != null) {
            if (event.seq < current.updatedSeq) return
            val canonicalKey = chooseCanonicalMailKey(
                incoming = current.copy(mailKey = normalizedKey, entryId = effectiveEntryId, updatedSeq = event.seq),
                effectiveEntryId = effectiveEntryId,
                matches = matches,
            )
            matches
                .filter { it.mailKey != canonicalKey }
                .forEach { superseded ->
                    notificationOutbox.reassignMailKey(superseded.mailKey, canonicalKey)
                    pendingMarkReads.getByMailKey(superseded.mailKey)?.let { pending ->
                        if (pendingMarkReads.getByMailKey(canonicalKey) == null) {
                            pendingMarkReads.upsert(pending.copy(mailKey = canonicalKey))
                        }
                        pendingMarkReads.remove(superseded.mailKey)
                    }
                    mailMessages.deleteByMailKey(superseded.mailKey)
                }
            mailMessages.upsert(
                current.copy(
                    mailKey = canonicalKey,
                    entryId = effectiveEntryId ?: current.entryId,
                    seq = maxOf(current.seq, event.seq),
                    updatedSeq = maxOf(current.updatedSeq, event.seq),
                    updatedAt = event.receivedAt,
                    deleted = true,
                ),
            )
            return
        }
        mailMessages.upsert(
            MailMessageEntity(
                mailKey = normalizedKey,
                eventId = event.eventId,
                dedupeKey = event.dedupeKey,
                seq = event.seq,
                entryId = normalizedEntryId,
                conversationId = null,
                folderName = null,
                senderName = null,
                senderEmailAddress = null,
                subject = "",
                receivedTime = event.occurredAt,
                bodyPreview = null,
                body = null,
                unread = false,
                isNew = false,
                importance = null,
                attachmentsCount = 0,
                attachmentsJson = "[]",
                contentHash = "",
                updatedSeq = event.seq,
                updatedAt = event.receivedAt,
                deleted = true,
            ),
        )
    }

    private suspend fun findMatchingMails(mailKey: String, entryId: String?): List<MailMessageEntity> {
        val candidateKeys = linkedSetOf(mailKey)
        if (entryId != null) {
            candidateKeys += entryId
            candidateKeys += "entry:$entryId"
        } else if (!mailKey.startsWith("entry:") && mailKey.isNotEmpty()) {
            candidateKeys += "entry:$mailKey"
        }
        if (mailKey.startsWith("entry:")) {
            mailKey.removePrefix("entry:").trim().takeIf { it.isNotEmpty() }?.let { candidateKeys += it }
        }
        val byKey = mailMessages.getByMailKeys(candidateKeys.toList())
        val byEntry = if (entryId != null) mailMessages.getByEntryId(entryId) else emptyList()
        val effectiveLookupEntry = entryId ?: mailKey.removePrefix("entry:").trim().takeIf { it.isNotEmpty() }
        return (byKey + byEntry)
            .distinctBy { it.mailKey }
            .filter { candidate ->
                if (candidate.mailKey == mailKey) return@filter true
                val candidateEntry = candidate.entryId?.trim()?.takeIf { it.isNotEmpty() }
                effectiveLookupEntry == null || candidateEntry == null || candidateEntry == effectiveLookupEntry
            }
    }

    private fun chooseCanonicalMailKey(
        incoming: MailMessageEntity,
        effectiveEntryId: String?,
        matches: List<MailMessageEntity>,
    ): String {
        val candidates = (matches.map { it.mailKey to it.updatedSeq } + (incoming.mailKey to incoming.updatedSeq))
        return candidates.maxWith(
            compareBy<Pair<String, Long>> { (key, _) ->
                effectiveEntryId == null || key != effectiveEntryId
            }.thenBy { (key, _) ->
                effectiveEntryId != null && key == "entry:$effectiveEntryId"
            }.thenBy { (_, seq) ->
                seq
            }.thenBy { (key, _) ->
                key == incoming.mailKey
            },
        ).first
    }

    private fun latestTimestamp(current: String?, candidate: String): String =
        if (current == null || candidate > current) candidate else current
}

private fun RelayEventPayload.MailReceived.toEntity(event: RelayEvent, mailKey: String) = MailMessageEntity(
    mailKey = mailKey,
    eventId = event.eventId,
    dedupeKey = event.dedupeKey,
    seq = event.seq,
    entryId = entryId.trim().ifBlank { null },
    conversationId = conversationId,
    folderName = folderName,
    senderName = senderName,
    senderEmailAddress = senderEmailAddress,
    subject = subject,
    receivedTime = receivedTime,
    bodyPreview = bodyPreview,
    body = body,
    unread = unread,
    isNew = isNew,
    importance = importance,
    attachmentsCount = attachmentsCount,
    attachmentsJson = attachments.encodeAttachments(),
    contentHash = contentHash.orEmpty(),
    updatedSeq = updatedSeq ?: event.seq,
    updatedAt = updatedAt ?: event.receivedAt,
    deleted = false,
)

private fun RelayEventPayload.MailUpsert.toEntity(event: RelayEvent, mailKey: String) = MailMessageEntity(
    mailKey = mailKey,
    eventId = event.eventId,
    dedupeKey = event.dedupeKey,
    seq = event.seq,
    entryId = entryId.trim().ifBlank { null },
    conversationId = conversationId.ifBlank { null },
    folderName = folderName.ifBlank { null },
    senderName = senderName.ifBlank { null },
    senderEmailAddress = senderEmailAddress.ifBlank { null },
    subject = subject,
    receivedTime = receivedTime.ifBlank { event.occurredAt },
    bodyPreview = bodyPreview.ifBlank { null },
    body = body.ifBlank { null },
    unread = unread,
    isNew = isNew,
    importance = importance,
    attachmentsCount = attachmentsCount,
    attachmentsJson = attachments.encodeAttachments(),
    contentHash = contentHash.orEmpty(),
    updatedSeq = updatedSeq ?: event.seq,
    updatedAt = updatedAt ?: event.receivedAt,
    deleted = deleted,
)

private fun MailItem.toEntity(existing: MailMessageEntity?) = MailMessageEntity(
    mailKey = mailKey,
    eventId = existing?.eventId ?: "snapshot:$mailKey",
    dedupeKey = existing?.dedupeKey ?: "snapshot:$mailKey:$updatedSeq",
    seq = existing?.seq ?: updatedSeq,
    entryId = entryId?.trim()?.takeIf { it.isNotEmpty() },
    conversationId = conversationId,
    folderName = folderName,
    senderName = senderName,
    senderEmailAddress = senderEmailAddress,
    subject = subject,
    receivedTime = receivedTime,
    bodyPreview = bodyPreview,
    body = body,
    unread = unread,
    isNew = isNew,
    importance = importance,
    attachmentsCount = attachmentsCount,
    attachmentsJson = attachments.encodeAttachments(),
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    updatedAt = updatedAt,
    deleted = deleted,
)

private fun MailMessageEntity.toDomain() = MailMessage(
    eventId = eventId,
    dedupeKey = dedupeKey,
    seq = seq,
    senderName = senderName.orEmpty(),
    senderEmailAddress = senderEmailAddress.orEmpty(),
    subject = subject,
    receivedTime = receivedTime,
    bodyPreview = bodyPreview.orEmpty(),
    body = body.orEmpty(),
    unread = unread,
    importance = importance ?: 0,
    attachmentsCount = attachmentsCount,
    conversationId = conversationId.orEmpty(),
    folderName = folderName.orEmpty(),
    mailKey = mailKey,
    isNew = isNew,
    deleted = deleted,
    attachments = attachmentsJson.decodeAttachments(),
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    updatedAt = updatedAt,
)

private fun List<MailAttachment>.encodeAttachments(): String = buildJsonArray {
    forEach { attachment ->
        add(
            buildJsonObject {
                put("attachmentId", attachment.attachmentId)
                put("fileName", attachment.fileName)
                put("contentType", attachment.contentType)
                put("sizeBytes", attachment.sizeBytes?.let(::kotlinxJsonPrimitive) ?: JsonNull)
                put("index", attachment.index?.let(::kotlinxJsonPrimitive) ?: JsonNull)
                put("isInline", attachment.isInline?.let(::kotlinxJsonPrimitive) ?: JsonNull)
                put("downloadable", attachment.downloadable?.let(::kotlinxJsonPrimitive) ?: JsonNull)
                put("cached", attachment.cached)
                put("blobId", attachment.blobId?.let(::kotlinxJsonPrimitive) ?: JsonNull)
            },
        )
    }
}.toString()

private fun String.decodeAttachments(): List<MailAttachment> = runCatching {
    Json.parseToJsonElement(this).jsonArray.mapNotNull { value ->
        val json = value.jsonObject
        val attachmentId = json.stringValue("attachmentId") ?: return@mapNotNull null
        MailAttachment(
            attachmentId = attachmentId,
            fileName = json.stringValue("fileName").orEmpty(),
            contentType = json.stringValue("contentType").orEmpty(),
            sizeBytes = json.longValue("sizeBytes"),
            index = json.intValue("index"),
            isInline = json.booleanValue("isInline"),
            downloadable = json.booleanValue("downloadable"),
            cached = json.booleanValue("cached") ?: false,
            blobId = json.stringValue("blobId"),
        )
    }
}.getOrDefault(emptyList())

private fun JsonObject.stringValue(key: String): String? =
    this[key]?.let { if (it == JsonNull) null else it.jsonPrimitive.contentOrNull }

private fun JsonObject.longValue(key: String): Long? =
    this[key]?.let { if (it == JsonNull) null else it.jsonPrimitive.longOrNull }

private fun JsonObject.intValue(key: String): Int? =
    this[key]?.let { if (it == JsonNull) null else it.jsonPrimitive.intOrNull }

private fun JsonObject.booleanValue(key: String): Boolean? =
    this[key]?.let { if (it == JsonNull) null else it.jsonPrimitive.booleanOrNull }

private fun kotlinxJsonPrimitive(value: String) = kotlinx.serialization.json.JsonPrimitive(value)
private fun kotlinxJsonPrimitive(value: Long) = kotlinx.serialization.json.JsonPrimitive(value)
private fun kotlinxJsonPrimitive(value: Int) = kotlinx.serialization.json.JsonPrimitive(value)
private fun kotlinxJsonPrimitive(value: Boolean) = kotlinx.serialization.json.JsonPrimitive(value)

private fun PendingMarkReadEntity.toDomain() = PendingMarkReadAction(
    mailKey = mailKey,
    read = read,
    queuedAt = queuedAt,
    attempts = attempts,
    lastError = lastError,
)

private fun NotificationOutboxEntity.toDomain() = NotificationOutboxEntry(
    eventId = eventId,
    notificationId = notificationId,
    senderDisplay = senderDisplay,
    subject = subject,
    bodyPreview = bodyPreview,
    body = body,
    receivedTime = receivedTime,
    status = NotificationOutboxStatus.valueOf(status),
)

private fun CalendarMappingEntity.toDomain() = CalendarMapping(
    calendarKey = calendarKey,
    androidEventId = androidEventId,
    contentHash = contentHash,
    updatedSeq = updatedSeq,
    deleted = deleted,
    subject = subject,
    startUtc = startUtc,
    endUtc = endUtc,
    allDay = allDay,
    location = location,
    organizer = organizer,
    bodyPreview = bodyPreview,
    isRecurring = isRecurring,
    busyStatusRaw = busyStatusRaw,
    meetingStatusRaw = meetingStatusRaw,
    responseStatusRaw = responseStatusRaw,
    reminderMinutes = reminderMinutes,
)

private fun SyncStateEntity.toDiagnostics() = LocalDiagnosticsSnapshot(
    localLastSeq = localLastSeq,
    lastAckSeq = lastAckSeq,
    helloLastSeq = helloLastSeq,
    lastHeartbeatAt = lastHeartbeatAt,
    lastEventAt = lastEventAt,
    lastRestSyncAt = lastRestSyncAt,
    historyGapDetected = historyGapDetected,
    historyGapDetail = historyGapDetail,
    lastError = lastError,
)
