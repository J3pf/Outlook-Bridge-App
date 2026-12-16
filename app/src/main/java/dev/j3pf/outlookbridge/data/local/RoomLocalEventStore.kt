package dev.j3pf.outlookbridge.data.local

import androidx.room.withTransaction
import dev.j3pf.outlookbridge.data.local.db.CalendarMappingEntity
import dev.j3pf.outlookbridge.data.local.db.MailMessageEntity
import dev.j3pf.outlookbridge.data.local.db.NotificationOutboxEntity
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.SeenEventEntity
import dev.j3pf.outlookbridge.data.local.db.SyncStateEntity
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.LocalDiagnosticsSnapshot
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxStatus
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.rules.DeterministicNotificationId
import dev.j3pf.outlookbridge.domain.rules.RelayTimestampParser
import dev.j3pf.outlookbridge.domain.ports.CalendarDeleteSyncInput
import dev.j3pf.outlookbridge.domain.ports.CalendarUpsertSyncInput
import dev.j3pf.outlookbridge.domain.ports.EventApplyResult
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import kotlinx.coroutines.flow.Flow
import kotlinx.coroutines.flow.map
import java.time.Instant

class RoomLocalEventStore(
    private val database: OutlookBridgeDatabase,
) : LocalEventStore {
    private val seenEvents get() = database.seenEventDao()
    private val mailMessages get() = database.mailMessageDao()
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
                    val mail = payload.toEntity(event)
                    if (mailMessages.insert(mail) != -1L) {
                        val senderDisplay = payload.senderName.ifBlank { payload.senderEmailAddress }
                        val notification = NotificationOutboxEntity(
                            eventId = event.eventId,
                            notificationId = DeterministicNotificationId.fromEventId(event.eventId),
                            senderDisplay = senderDisplay,
                            subject = payload.subject,
                            bodyPreview = payload.bodyPreview,
                            body = payload.body,
                            receivedTime = payload.receivedTime,
                            status = NotificationOutboxStatus.PENDING.name,
                        )
                        if (notificationOutbox.insert(notification) != -1L) {
                            pendingNotifications += notification.toDomain()
                        }
                    }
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

    override fun observeMailById(eventId: String): Flow<MailMessage?> =
        mailMessages.observeByEventId(eventId).map { it?.toDomain() }

    override fun observeSyncedMeetings(): Flow<List<CalendarMapping>> =
        database.calendarMappingDao().observeActive().map { rows -> rows.map(CalendarMappingEntity::toDomain) }

    override suspend fun getPendingNotificationOutbox(): List<NotificationOutboxEntry> =
        notificationOutbox.getPending().map(NotificationOutboxEntity::toDomain)

    override suspend fun markNotificationPosted(eventId: String) {
        notificationOutbox.markPosted(eventId)
    }

    override fun observeDiagnosticsSnapshot(): Flow<LocalDiagnosticsSnapshot> =
        syncState.observe().map { (it ?: SyncStateEntity()).toDiagnostics() }

    private fun latestTimestamp(current: String?, candidate: String): String =
        if (current == null || candidate > current) candidate else current
}

private fun RelayEventPayload.MailReceived.toEntity(event: RelayEvent) = MailMessageEntity(
    eventId = event.eventId,
    dedupeKey = event.dedupeKey,
    seq = event.seq,
    senderName = senderName,
    senderEmailAddress = senderEmailAddress,
    subject = subject,
    receivedTime = receivedTime,
    bodyPreview = bodyPreview,
    body = body,
    unread = unread,
    importance = importance,
    attachmentsCount = attachmentsCount,
    conversationId = conversationId,
    folderName = folderName,
)

private fun MailMessageEntity.toDomain() = MailMessage(
    eventId = eventId,
    dedupeKey = dedupeKey,
    seq = seq,
    senderName = senderName,
    senderEmailAddress = senderEmailAddress,
    subject = subject,
    receivedTime = receivedTime,
    bodyPreview = bodyPreview,
    body = body,
    unread = unread,
    importance = importance,
    attachmentsCount = attachmentsCount,
    conversationId = conversationId,
    folderName = folderName,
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
