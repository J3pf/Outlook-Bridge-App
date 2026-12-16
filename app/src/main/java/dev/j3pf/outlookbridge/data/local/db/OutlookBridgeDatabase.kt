package dev.j3pf.outlookbridge.data.local.db

import androidx.room.Database
import androidx.room.RoomDatabase
import androidx.room.migration.Migration
import androidx.sqlite.db.SupportSQLiteDatabase

@Database(
    entities = [
        SeenEventEntity::class,
        MailMessageEntity::class,
        PendingMarkReadEntity::class,
        CalendarMappingEntity::class,
        NotificationOutboxEntity::class,
        SyncStateEntity::class,
    ],
    version = 2,
    exportSchema = true,
)
abstract class OutlookBridgeDatabase : RoomDatabase() {
    abstract fun seenEventDao(): SeenEventDao
    abstract fun mailMessageDao(): MailMessageDao
    abstract fun pendingMarkReadDao(): PendingMarkReadDao
    abstract fun calendarMappingDao(): CalendarMappingDao
    abstract fun notificationOutboxDao(): NotificationOutboxDao
    abstract fun syncStateDao(): SyncStateDao

    companion object {
        val MIGRATION_1_2 = object : Migration(1, 2) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    """CREATE TABLE mail_messages_v2 (
                        `mailKey` TEXT NOT NULL,
                        `eventId` TEXT NOT NULL,
                        `dedupeKey` TEXT NOT NULL,
                        `seq` INTEGER NOT NULL,
                        `entryId` TEXT,
                        `conversationId` TEXT,
                        `folderName` TEXT,
                        `senderName` TEXT,
                        `senderEmailAddress` TEXT,
                        `subject` TEXT NOT NULL,
                        `receivedTime` TEXT NOT NULL,
                        `bodyPreview` TEXT,
                        `body` TEXT,
                        `unread` INTEGER NOT NULL,
                        `isNew` INTEGER NOT NULL,
                        `importance` INTEGER,
                        `attachmentsCount` INTEGER NOT NULL,
                        `attachmentsJson` TEXT NOT NULL,
                        `contentHash` TEXT NOT NULL,
                        `updatedSeq` INTEGER NOT NULL,
                        `updatedAt` TEXT NOT NULL,
                        `deleted` INTEGER NOT NULL,
                        PRIMARY KEY(`mailKey`)
                    )""".trimIndent(),
                )
                val hasEntryId = database.hasColumn("mail_messages", "entryId")
                val mailKeyExpression = if (hasEntryId) {
                    "COALESCE(NULLIF(old.entryId, ''), old.eventId)"
                } else {
                    "old.eventId"
                }
                val entryIdExpression = if (hasEntryId) "old.entryId" else "NULL"
                val deduplicateRows = if (hasEntryId) {
                    """WHERE NOT EXISTS (
                        SELECT 1 FROM mail_messages AS newer
                        WHERE COALESCE(NULLIF(newer.entryId, ''), newer.eventId) =
                            COALESCE(NULLIF(old.entryId, ''), old.eventId)
                            AND (newer.seq > old.seq OR
                                (newer.seq = old.seq AND newer.eventId > old.eventId))
                    )"""
                } else {
                    ""
                }
                database.execSQL(
                    """INSERT INTO mail_messages_v2 (
                        mailKey, eventId, dedupeKey, seq, entryId, conversationId,
                        folderName, senderName, senderEmailAddress, subject, receivedTime,
                        bodyPreview, body, unread, isNew, importance, attachmentsCount,
                        attachmentsJson, contentHash, updatedSeq, updatedAt, deleted
                    )
                    SELECT
                        $mailKeyExpression, old.eventId, old.dedupeKey, old.seq,
                        $entryIdExpression, old.conversationId, old.folderName,
                        old.senderName, old.senderEmailAddress, old.subject, old.receivedTime,
                        old.bodyPreview, old.body, old.unread, old.unread, old.importance,
                        old.attachmentsCount, '[]', '', old.seq, old.receivedTime, 0
                    FROM mail_messages AS old
                    $deduplicateRows""".trimIndent(),
                )
                database.execSQL("DROP TABLE mail_messages")
                database.execSQL("ALTER TABLE mail_messages_v2 RENAME TO mail_messages")
                database.execSQL(
                    "ALTER TABLE notification_outbox ADD COLUMN mailKey TEXT NOT NULL DEFAULT ''",
                )
                database.execSQL(
                    """UPDATE notification_outbox
                    SET mailKey = COALESCE((
                        SELECT mail_messages.mailKey FROM mail_messages
                        WHERE mail_messages.eventId = notification_outbox.eventId
                    ), '')""".trimIndent(),
                )
                database.execSQL(
                    """CREATE TABLE IF NOT EXISTS pending_mark_read (
                        `mailKey` TEXT NOT NULL,
                        `read` INTEGER NOT NULL,
                        `queuedAt` TEXT NOT NULL,
                        `attempts` INTEGER NOT NULL DEFAULT 0,
                        `lastError` TEXT,
                        PRIMARY KEY(`mailKey`)
                    )""".trimIndent(),
                )
            }
        }

        private fun SupportSQLiteDatabase.hasColumn(table: String, column: String): Boolean =
            query("PRAGMA table_info(`$table`)").use { cursor ->
                val nameColumn = cursor.getColumnIndex("name")
                generateSequence { if (cursor.moveToNext()) cursor.getString(nameColumn) else null }
                    .any { it == column }
            }
    }
}
