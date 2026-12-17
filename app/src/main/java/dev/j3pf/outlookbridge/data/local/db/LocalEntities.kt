package dev.j3pf.outlookbridge.data.local.db

import androidx.room.ColumnInfo
import androidx.room.Entity
import androidx.room.Index
import androidx.room.PrimaryKey

@Entity(
    tableName = "seen_events",
    indices = [Index(value = ["dedupeKey"], unique = true)],
)
data class SeenEventEntity(
    @PrimaryKey val eventId: String,
    val dedupeKey: String,
    val seq: Long,
    val type: String,
    val occurredAt: String,
    val receivedAt: String,
    val appliedAt: String,
)

@Entity(
    tableName = "mail_messages",
    indices = [Index(value = ["entryId"])],
)
data class MailMessageEntity(
    @PrimaryKey val mailKey: String,
    val eventId: String,
    val dedupeKey: String,
    val seq: Long,
    val entryId: String?,
    val conversationId: String?,
    val folderName: String?,
    val senderName: String?,
    val senderEmailAddress: String?,
    val subject: String,
    val receivedTime: String,
    val bodyPreview: String?,
    val body: String?,
    val unread: Boolean,
    val isNew: Boolean,
    val importance: Int?,
    val attachmentsCount: Int,
    val attachmentsJson: String,
    val contentHash: String,
    val updatedSeq: Long,
    val updatedAt: String,
    val deleted: Boolean,
)

@Entity(tableName = "pending_mark_read")
data class PendingMarkReadEntity(
    @PrimaryKey val mailKey: String,
    val read: Boolean,
    val queuedAt: String,
    @ColumnInfo(defaultValue = "0") val attempts: Int = 0,
    val lastError: String? = null,
)

@Entity(tableName = "synced_calendar_mappings")
data class CalendarMappingEntity(
    @PrimaryKey val calendarKey: String,
    val androidEventId: Long?,
    val contentHash: String,
    val updatedSeq: Long,
    val deleted: Boolean,
    val subject: String,
    val startUtc: String,
    val endUtc: String,
    val allDay: Boolean,
    val location: String?,
    val organizer: String?,
    val bodyPreview: String?,
    val isRecurring: Boolean,
    val busyStatusRaw: Int,
    val meetingStatusRaw: Int,
    val responseStatusRaw: Int,
    val reminderMinutes: Int,
)

@Entity(tableName = "notification_outbox")
data class NotificationOutboxEntity(
    @PrimaryKey val eventId: String,
    val notificationId: Int,
    val senderDisplay: String,
    val subject: String,
    val bodyPreview: String,
    val body: String,
    val receivedTime: String,
    val status: String,
    @ColumnInfo(defaultValue = "''") val mailKey: String = "",
)

@Entity(tableName = "sync_state")
data class SyncStateEntity(
    @PrimaryKey val id: Int = SINGLETON_ID,
    val localLastSeq: Long = 0,
    val lastAckSeq: Long = 0,
    val helloLastSeq: Long? = null,
    val lastHeartbeatAt: String? = null,
    val lastEventAt: String? = null,
    val lastRestSyncAt: String? = null,
    val historyGapDetected: Boolean = false,
    val historyGapDetail: String? = null,
    val lastError: String? = null,
) {
    companion object {
        const val SINGLETON_ID = 1
    }
}
