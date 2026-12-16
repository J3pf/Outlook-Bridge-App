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
    @Insert(onConflict = OnConflictStrategy.IGNORE)
    suspend fun insert(entity: MailMessageEntity): Long

    @Query("SELECT * FROM mail_messages ORDER BY receivedTime DESC, seq DESC LIMIT :limit")
    fun observeRecent(limit: Int): Flow<List<MailMessageEntity>>

    @Query("SELECT * FROM mail_messages WHERE eventId = :eventId LIMIT 1")
    fun observeByEventId(eventId: String): Flow<MailMessageEntity?>

    @Query("SELECT COUNT(*) FROM mail_messages")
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
