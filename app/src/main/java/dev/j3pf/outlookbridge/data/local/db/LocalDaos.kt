package dev.j3pf.outlookbridge.data.local.db

import androidx.room.Dao
import androidx.room.Insert
import androidx.room.OnConflictStrategy
import androidx.room.Query
import androidx.room.Update
import kotlinx.coroutines.flow.Flow

@Dao
interface SeenEventDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: SeenEventEntity): Long

    @Query("SELECT EXISTS(SELECT 1 FROM seen_events WHERE eventId = :eventId)")
    suspend fun existsByEventId(eventId: String): Boolean

    @Query("SELECT EXISTS(SELECT 1 FROM seen_events WHERE dedupeKey = :dedupeKey)")
    suspend fun existsByDedupeKey(dedupeKey: String): Boolean

    @Query("SELECT COUNT(*) FROM seen_events")
    suspend fun count(): Int
}

@Dao
interface MailMessageDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: MailMessageEntity)

    @Query("SELECT * FROM mail_messages WHERE deleted = 0 ORDER BY receivedTime DESC, seq DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<MailMessageEntity>>

    @Query("SELECT * FROM mail_messages WHERE mailKey = :mailKey LIMIT 1")
    fun observeByMailKey(mailKey: String): Flow<MailMessageEntity?>

    @Query("SELECT * FROM mail_messages WHERE mailKey = :identifier OR eventId = :identifier LIMIT 1")
    fun observeByIdentifier(identifier: String): Flow<MailMessageEntity?>

    @Query("SELECT * FROM mail_messages WHERE mailKey = :mailKey LIMIT 1")
    suspend fun getByMailKey(mailKey: String): MailMessageEntity?

    @Query("SELECT * FROM mail_messages WHERE entryId = :entryId")
    suspend fun getByEntryId(entryId: String): List<MailMessageEntity>

    @Query("SELECT * FROM mail_messages WHERE mailKey IN (:keys)")
    suspend fun getByMailKeys(keys: List<String>): List<MailMessageEntity>

    @Query("DELETE FROM mail_messages WHERE mailKey = :mailKey")
    suspend fun deleteByMailKey(mailKey: String)

    @Query("UPDATE mail_messages SET unread = 0, isNew = 0 WHERE mailKey = :mailKey")
    suspend fun markRead(mailKey: String)

    @Query("UPDATE mail_messages SET deleted = 1 WHERE mailKey = :mailKey")
    suspend fun markDeleted(mailKey: String)

    @Query("SELECT COUNT(*) FROM mail_messages")
    suspend fun count(): Int
}

@Dao
interface PendingMarkReadDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: PendingMarkReadEntity)

    @Query("SELECT * FROM pending_mark_read WHERE mailKey = :mailKey LIMIT 1")
    suspend fun getByMailKey(mailKey: String): PendingMarkReadEntity?

    @Query("SELECT * FROM pending_mark_read WHERE mailKey IN (:keys)")
    suspend fun getByMailKeys(keys: List<String>): List<PendingMarkReadEntity>

    @Query("SELECT * FROM pending_mark_read ORDER BY queuedAt, mailKey")
    suspend fun getPending(): List<PendingMarkReadEntity>

    @Query("UPDATE pending_mark_read SET attempts = attempts + 1, lastError = :error WHERE mailKey = :mailKey")
    suspend fun incrementAttempt(mailKey: String, error: String?)

    @Query("DELETE FROM pending_mark_read WHERE mailKey = :mailKey")
    suspend fun remove(mailKey: String)

    @Query("SELECT COUNT(*) FROM pending_mark_read")
    suspend fun count(): Int
}

@Dao
interface CalendarMappingDao {
    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun upsert(entity: CalendarMappingEntity)

    @Query("SELECT * FROM synced_calendar_mappings WHERE calendarKey = :calendarKey LIMIT 1")
    suspend fun getByCalendarKey(calendarKey: String): CalendarMappingEntity?

    @Query("SELECT * FROM synced_calendar_mappings WHERE deleted = 0 ORDER BY updatedSeq DESC")
    fun observeActive(): Flow<List<CalendarMappingEntity>>

    @Query("SELECT * FROM synced_calendar_mappings ORDER BY updatedSeq DESC")
    fun observeAll(): Flow<List<CalendarMappingEntity>>
}

@Dao
interface NotificationOutboxDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: NotificationOutboxEntity): Long

    @Query("SELECT * FROM notification_outbox WHERE status = 'PENDING' ORDER BY receivedTime, eventId")
    suspend fun getPending(): List<NotificationOutboxEntity>

    @Query("SELECT * FROM notification_outbox WHERE eventId = :eventId LIMIT 1")
    suspend fun getByEventId(eventId: String): NotificationOutboxEntity?

    @Query("SELECT notificationId FROM notification_outbox WHERE mailKey = :mailKey AND status != 'SKIPPED'")
    suspend fun getNotificationIdsForMailKey(mailKey: String): List<Int>

    @Query("SELECT EXISTS(SELECT 1 FROM notification_outbox WHERE mailKey = :mailKey AND status != 'SKIPPED')")
    suspend fun existsForMailKey(mailKey: String): Boolean

    @Query("UPDATE notification_outbox SET mailKey = :targetMailKey WHERE mailKey = :sourceMailKey")
    suspend fun reassignMailKey(sourceMailKey: String, targetMailKey: String)

    @Query("UPDATE notification_outbox SET status = 'POSTED' WHERE eventId = :eventId")
    suspend fun markPosted(eventId: String)

    @Query("SELECT COUNT(*) FROM notification_outbox")
    suspend fun count(): Int
}

@Dao
interface SyncStateDao {
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insertIfAbsent(state: SyncStateEntity = SyncStateEntity())

    @Insert(onConflict = OnConflictStrategy.REPLACE)
    suspend fun replace(state: SyncStateEntity)

    @Update
    suspend fun update(state: SyncStateEntity)

    @Query("SELECT * FROM sync_state WHERE id = 1 LIMIT 1")
    suspend fun get(): SyncStateEntity?

    @Query("SELECT * FROM sync_state WHERE id = 1 LIMIT 1")
    fun observe(): Flow<SyncStateEntity?>

    @Query("UPDATE sync_state SET lastAckSeq = MAX(lastAckSeq, :seq) WHERE id = 1")
    suspend fun advanceAck(seq: Long)
}
