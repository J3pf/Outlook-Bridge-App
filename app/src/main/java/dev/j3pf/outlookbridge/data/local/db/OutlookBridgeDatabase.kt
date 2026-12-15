package dev.j3pf.outlookbridge.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase

@Database(
    entities = [
        SeenEventEntity::class,
        MailMessageEntity::class,
        CalendarMappingEntity::class,
        NotificationOutboxEntity::class,
        SyncStateEntity::class,
    ],
    version = 1,
    exportSchema = true,
)
abstract class OutlookBridgeDatabase : RoomDatabase() {
    abstract fun seenEventDao(): SeenEventDao
    abstract fun mailMessageDao(): MailMessageDao
    abstract fun calendarMappingDao(): CalendarMappingDao
    abstract fun notificationOutboxDao(): NotificationOutboxDao
    abstract fun syncStateDao(): SyncStateDao
}
