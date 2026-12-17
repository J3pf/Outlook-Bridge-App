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
    version = 3,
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

        val MIGRATION_2_3 = object : Migration(2, 3) {
            override fun migrate(database: SupportSQLiteDatabase) {
                database.execSQL(
                    "UPDATE mail_messages SET entryId = NULLIF(TRIM(entryId), '') WHERE entryId IS NOT NULL",
                )
                // Reassign notification_outbox & pending_mark_read pointers to the winning mailKey per non-empty entryId.
                database.execSQL(
                    """UPDATE notification_outbox
                    SET mailKey = COALESCE((
                        SELECT winner.mailKey FROM mail_messages AS current
                        JOIN mail_messages AS winner ON winner.entryId = current.entryId
                        WHERE current.mailKey = notification_outbox.mailKey
                            AND current.entryId IS NOT NULL AND current.entryId != ''
                        ORDER BY
                            (winner.mailKey != winner.entryId) DESC,
                            winner.updatedSeq DESC,
                            winner.seq DESC,
                            winner.mailKey DESC
                        LIMIT 1
                    ), mailKey)
                    WHERE mailKey != ''""".trimIndent(),
                )
                database.execSQL(
                    """DELETE FROM pending_mark_read
                    WHERE EXISTS (
                        SELECT 1 FROM mail_messages AS current
                        JOIN mail_messages AS winner ON winner.entryId = current.entryId
                        WHERE current.mailKey = pending_mark_read.mailKey
                            AND current.entryId IS NOT NULL AND current.entryId != ''
                            AND winner.mailKey != current.mailKey
                            AND (
                                (winner.mailKey != winner.entryId AND current.mailKey = current.entryId)
                                OR (
                                    (winner.mailKey != winner.entryId) = (current.mailKey != current.entryId)
                                    AND (
                                        winner.updatedSeq > current.updatedSeq
                                        OR (winner.updatedSeq = current.updatedSeq AND winner.seq > current.seq)
                                        OR (winner.updatedSeq = current.updatedSeq AND winner.seq = current.seq AND winner.mailKey > current.mailKey)
                                    )
                                )
                            )
                            AND EXISTS (SELECT 1 FROM pending_mark_read AS keep WHERE keep.mailKey = winner.mailKey)
                    )""".trimIndent(),
                )
                database.execSQL(
                    """UPDATE pending_mark_read
                    SET mailKey = COALESCE((
                        SELECT winner.mailKey FROM mail_messages AS current
                        JOIN mail_messages AS winner ON winner.entryId = current.entryId
                        WHERE current.mailKey = pending_mark_read.mailKey
                            AND current.entryId IS NOT NULL AND current.entryId != ''
                        ORDER BY
                            (winner.mailKey != winner.entryId) DESC,
                            winner.updatedSeq DESC,
                            winner.seq DESC,
                            winner.mailKey DESC
                        LIMIT 1
                    ), mailKey)""".trimIndent(),
                )
                database.execSQL(
                    """DELETE FROM mail_messages
                    WHERE entryId IS NOT NULL AND entryId != ''
                        AND EXISTS (
                            SELECT 1 FROM mail_messages AS winner
                            WHERE winner.entryId = mail_messages.entryId
                                AND winner.mailKey != mail_messages.mailKey
                                AND (
                                    (winner.mailKey != winner.entryId AND mail_messages.mailKey = mail_messages.entryId)
                                    OR (
                                        (winner.mailKey != winner.entryId) = (mail_messages.mailKey != mail_messages.entryId)
                                        AND (
                                            winner.updatedSeq > mail_messages.updatedSeq
                                            OR (winner.updatedSeq = mail_messages.updatedSeq AND winner.seq > mail_messages.seq)
                                            OR (winner.updatedSeq = mail_messages.updatedSeq AND winner.seq = mail_messages.seq AND winner.mailKey > mail_messages.mailKey)
                                        )
                                    )
                                )
                        )""".trimIndent(),
                )
                database.execSQL(
                    "CREATE INDEX IF NOT EXISTS `index_mail_messages_entryId` ON `mail_messages` (`entryId`)",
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
