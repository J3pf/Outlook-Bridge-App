package dev.j3pf.outlookbridge.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.sqlite.db.SupportSQLiteDatabase
import androidx.sqlite.db.SupportSQLiteOpenHelper
import androidx.sqlite.db.framework.FrameworkSQLiteOpenHelperFactory
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.data.local.security.AndroidKeystoreCipherProvider
import dev.j3pf.outlookbridge.data.local.security.KeystoreTokenStore
import dev.j3pf.outlookbridge.data.local.security.TokenKeyStore
import dev.j3pf.outlookbridge.data.local.settings.DataStoreSettingsStore
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailItem
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.rules.NotificationIdGenerator
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.File
import java.util.UUID
import javax.crypto.SecretKey
import javax.crypto.spec.SecretKeySpec

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [35])
class RoomLocalEventStoreTest {
    private val context: Context = ApplicationProvider.getApplicationContext()
    private var database: OutlookBridgeDatabase? = null
    private val settingsScopes = mutableListOf<CoroutineScope>()
    private val settingsFiles = mutableListOf<File>()

    @After
    fun tearDown() {
        database?.close()
        settingsScopes.forEach(CoroutineScope::cancel)
        settingsFiles.forEach(File::delete)
    }

    @Test
    fun wsAndRestOverlapAndDedupeKeyCollisionCreateOneMailAndNotification() = runBlocking {
        val store = newStore()
        val wsEvent = mailEvent(seq = 10, eventId = "event-10", dedupeKey = "dedupe-10")
        val restOverlap = wsEvent.copy(seq = 11)
        val sameDedupeDifferentId = mailEvent(seq = 12, eventId = "event-12", dedupeKey = "dedupe-10")
        val sameEventDifferentDedupe = mailEvent(seq = 13, eventId = "event-10", dedupeKey = "dedupe-other")

        val first = store.applyEventsAtomically(listOf(wsEvent), advanceCursor = true)
        val overlap = store.applyEventsAtomically(listOf(restOverlap), advanceCursor = true)
        val dedupeCollision = store.applyEventsAtomically(listOf(sameDedupeDifferentId), advanceCursor = true)
        val eventIdCollision = store.applyEventsAtomically(listOf(sameEventDifferentDedupe), advanceCursor = true)

        assertEquals(1, first.newlyAppliedCount)
        assertEquals(0, overlap.newlyAppliedCount)
        assertEquals(0, dedupeCollision.newlyAppliedCount)
        assertEquals(0, eventIdCollision.newlyAppliedCount)
        assertEquals(1, database!!.mailMessageDao().count())
        assertEquals(1, database!!.notificationOutboxDao().count())
        assertEquals(13L, store.getLastSeq())
        val mail = store.observeRecentMail().first().single()
        assertEquals("Sender", mail.senderName)
        val notification = store.getPendingNotificationOutbox().single()
        assertEquals("Sender", notification.senderDisplay)
        assertEquals(NotificationIdGenerator.forMailKey(mail.mailKey), notification.notificationId)
    }

    @Test
    fun mailUpsertInsertsSilentlyAndMailDeleteCreatesHiddenTombstone() = runBlocking {
        val store = newStore()
        val upsert = RelayEvent(
            seq = 3,
            eventId = "upsert-3",
            dedupeKey = "mail:upsert:key-3",
            type = RelayEventType.MailUpsert,
            occurredAt = "2026-01-01T10:00:00Z",
            receivedAt = "2026-01-01T10:00:01Z",
            payload = RelayEventPayload.MailUpsert(
                mailKey = "key-3",
                entryId = "entry-3",
                subject = "Historical",
                receivedTime = "2026-01-01T09:00:00Z",
                unread = true,
                isNew = false,
                notify = false,
                updatedSeq = 3,
            ),
        )
        store.applyEventsAtomically(listOf(upsert), advanceCursor = true)

        assertEquals("key-3", store.observeRecentMail().first().single().mailKey)
        assertTrue(store.getPendingNotificationOutbox().isEmpty())

        val update = upsert.copy(
            seq = 4,
            eventId = "upsert-4",
            dedupeKey = "mail:upsert:key-3:v2",
            payload = (upsert.payload as RelayEventPayload.MailUpsert).copy(
                folderName = "Archive",
                body = "Updated body",
                attachments = listOf(MailAttachment("att-3", "report.pdf", "application/pdf")),
                updatedSeq = 4,
            ),
        )
        store.applyEventsAtomically(listOf(update), advanceCursor = true)
        val updated = store.observeMailByKey("key-3").first()!!
        assertEquals("Archive", updated.folderName)
        assertEquals("Updated body", updated.body)
        assertEquals("att-3", updated.attachments.single().attachmentId)
        assertTrue(store.getPendingNotificationOutbox().isEmpty())

        val delete = RelayEvent(
            seq = 5,
            eventId = "delete-5",
            dedupeKey = "mail:delete:key-3",
            type = RelayEventType.MailDelete,
            occurredAt = "2026-01-01T10:01:00Z",
            receivedAt = "2026-01-01T10:01:01Z",
            payload = RelayEventPayload.MailDelete(mailKey = "key-3"),
        )
        store.applyEventsAtomically(listOf(delete), advanceCursor = true)

        assertTrue(store.observeRecentMail().first().isEmpty())
        assertTrue(store.observeMailById("key-3").first()!!.deleted)
    }

    @Test
    fun receivedMailNotifiesOnlyWhenBothNewAndNotifyAreTrue() = runBlocking {
        val store = newStore()
        listOf(false to true, true to false, false to false).forEachIndexed { index, flags ->
            val base = mailEvent(index + 1L, "quiet-$index", "quiet-dedupe-$index")
            val quiet = base.copy(
                payload = (base.payload as RelayEventPayload.MailReceived).copy(
                    isNew = flags.first,
                    notify = flags.second,
                ),
            )
            store.applyEventsAtomically(listOf(quiet), advanceCursor = true)
        }

        assertTrue(store.getPendingNotificationOutbox().isEmpty())
    }

    @Test
    fun migrationFromV1PreservesRowsAndCreatesMailKeyPrimaryKeyAndPendingReadQueue() {
        val dbFile = File(System.getProperty("java.io.tmpdir"), "mig-${UUID.randomUUID().toString().take(8)}.db")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(database: SupportSQLiteDatabase) {
                        database.execSQL(
                            """CREATE TABLE mail_messages (
                                eventId TEXT NOT NULL PRIMARY KEY, dedupeKey TEXT NOT NULL UNIQUE,
                                seq INTEGER NOT NULL, senderName TEXT NOT NULL,
                                senderEmailAddress TEXT NOT NULL, subject TEXT NOT NULL,
                                receivedTime TEXT NOT NULL, bodyPreview TEXT NOT NULL,
                                body TEXT NOT NULL, unread INTEGER NOT NULL, importance INTEGER NOT NULL,
                                attachmentsCount INTEGER NOT NULL, conversationId TEXT NOT NULL,
                                folderName TEXT NOT NULL
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """CREATE TABLE notification_outbox (
                                eventId TEXT NOT NULL PRIMARY KEY, notificationId INTEGER NOT NULL,
                                senderDisplay TEXT NOT NULL, subject TEXT NOT NULL,
                                bodyPreview TEXT NOT NULL, body TEXT NOT NULL,
                                receivedTime TEXT NOT NULL, status TEXT NOT NULL
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """INSERT INTO mail_messages VALUES
                                ('event-old', 'dedupe-old', 5, 'Old', 'old@example.test', 'Old subject',
                                 '2026-01-01T08:00:00Z', 'Old preview', 'Old body', 1, 1, 0, 'conv', 'Inbox'),
                                ('event-new', 'dedupe-new', 8, 'New', 'new@example.test', 'New subject',
                                 '2026-01-01T09:00:00Z', 'New preview', 'New body', 0, 2, 1, 'conv', 'Inbox'),
                                ('event-fallback', 'dedupe-fallback', 4, 'Fallback', 'f@example.test', 'Fallback',
                                 '2026-01-01T07:00:00Z', '', '', 1, 0, 0, '', '')""".trimIndent(),
                        )
                        database.execSQL(
                            "INSERT INTO notification_outbox VALUES ('event-new', 10001, 'New', 'New subject', 'Preview', 'Body', '2026-01-01T09:00:00Z', 'POSTED')",
                        )
                    }

                    override fun onUpgrade(database: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            OutlookBridgeDatabase.MIGRATION_1_2.migrate(db)

            val columns = mutableMapOf<String, Int>()
            db.query("PRAGMA table_info(mail_messages)").use { cursor ->
                while (cursor.moveToNext()) columns[cursor.getString(1)] = cursor.getInt(5)
            }
            assertEquals(1, columns["mailKey"])
            assertFalse(columns.containsKey("eventId") && columns["eventId"] == 1)
            assertEquals(3, db.query("SELECT COUNT(*) FROM mail_messages").use { it.moveToFirst(); it.getInt(0) })
            db.query("SELECT eventId, isNew, attachmentsJson, contentHash, updatedSeq, updatedAt, deleted FROM mail_messages WHERE mailKey = 'event-new'").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("event-new", cursor.getString(0))
                assertEquals(0, cursor.getInt(1))
                assertEquals("[]", cursor.getString(2))
                assertEquals("", cursor.getString(3))
                assertEquals(8L, cursor.getLong(4))
                assertEquals("2026-01-01T09:00:00Z", cursor.getString(5))
                assertEquals(0, cursor.getInt(6))
            }
            assertEquals("event-new", db.query("SELECT mailKey FROM notification_outbox WHERE eventId = 'event-new'").use { it.moveToFirst(); it.getString(0) })
            assertEquals(1, db.query("SELECT COUNT(*) FROM sqlite_master WHERE type = 'table' AND name = 'pending_mark_read'").use { it.moveToFirst(); it.getInt(0) })
            assertEquals("event-fallback", db.query("SELECT mailKey FROM mail_messages WHERE eventId = 'event-fallback'").use { it.moveToFirst(); it.getString(0) })
        } finally {
            helper.close()
            dbFile.delete()
        }
    }

    @Test
    fun migrationDeduplicatesMatchingEntryIdsByHighestSequence() {
        val dbFile = File(System.getProperty("java.io.tmpdir"), "dup-${UUID.randomUUID().toString().take(8)}.db")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(1) {
                    override fun onCreate(database: SupportSQLiteDatabase) {
                        database.execSQL(
                            """CREATE TABLE mail_messages (
                                eventId TEXT NOT NULL PRIMARY KEY, dedupeKey TEXT NOT NULL UNIQUE,
                                seq INTEGER NOT NULL, entryId TEXT NOT NULL, senderName TEXT NOT NULL,
                                senderEmailAddress TEXT NOT NULL, subject TEXT NOT NULL,
                                receivedTime TEXT NOT NULL, bodyPreview TEXT NOT NULL, body TEXT NOT NULL,
                                unread INTEGER NOT NULL, importance INTEGER NOT NULL,
                                attachmentsCount INTEGER NOT NULL, conversationId TEXT NOT NULL,
                                folderName TEXT NOT NULL
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """CREATE TABLE notification_outbox (
                                eventId TEXT NOT NULL PRIMARY KEY, notificationId INTEGER NOT NULL,
                                senderDisplay TEXT NOT NULL, subject TEXT NOT NULL,
                                bodyPreview TEXT NOT NULL, body TEXT NOT NULL,
                                receivedTime TEXT NOT NULL, status TEXT NOT NULL
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """INSERT INTO mail_messages VALUES
                                ('event-old', 'dedupe-old', 5, 'entry-key', 'Old', 'old@example.test',
                                 'Old subject', '2026-01-01T08:00:00Z', '', '', 1, 1, 0, '', ''),
                                ('event-new', 'dedupe-new', 8, 'entry-key', 'New', 'new@example.test',
                                 'New subject', '2026-01-01T09:00:00Z', '', '', 0, 1, 0, '', '')""".trimIndent(),
                        )
                    }

                    override fun onUpgrade(database: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            OutlookBridgeDatabase.MIGRATION_1_2.migrate(db)
            assertEquals(1, db.query("SELECT COUNT(*) FROM mail_messages").use { it.moveToFirst(); it.getInt(0) })
            db.query("SELECT mailKey, eventId, unread FROM mail_messages").use { cursor ->
                assertTrue(cursor.moveToFirst())
                assertEquals("entry-key", cursor.getString(0))
                assertEquals("event-new", cursor.getString(1))
                assertEquals(0, cursor.getInt(2))
            }
        } finally {
            helper.close()
            dbFile.delete()
        }
    }

    @Test
    fun staleMailUpdatesAreIgnoredAndPendingReadGuardsSnapshotsUntilReconciled() = runBlocking {
        val store = newStore()
        val initial = mailEvent(10, "received-10", "received-dedupe").copy(
            payload = (mailEvent(10, "received-10", "received-dedupe").payload as RelayEventPayload.MailReceived)
                .copy(mailKey = "mail-key", updatedSeq = 10, subject = "Current"),
        )
        store.applyEventsAtomically(listOf(initial), advanceCursor = true)

        val stale = RelayEvent(
            seq = 11,
            eventId = "upsert-stale",
            dedupeKey = "upsert-stale-key",
            type = RelayEventType.MailUpsert,
            occurredAt = "2026-01-01T10:01:00Z",
            receivedAt = "2026-01-01T10:01:01Z",
            payload = RelayEventPayload.MailUpsert(
                mailKey = "mail-key",
                subject = "Stale",
                receivedTime = "2026-01-01T09:59:00Z",
                unread = true,
                updatedSeq = 9,
            ),
        )
        store.applyEventsAtomically(listOf(stale), advanceCursor = true)
        assertEquals("Current", store.observeMailByKey("mail-key").first()!!.subject)

        val outcome = store.markMailReadOptimistic("mail-key")
        assertEquals(listOf(NotificationIdGenerator.forMailKey("mail-key")), outcome.notificationIdsToCancel)
        assertFalse(store.observeMailByKey("mail-key").first()!!.unread)
        assertFalse(store.observeMailByKey("mail-key").first()!!.isNew)

        val unreadUpsert = RelayEvent(
            seq = 12,
            eventId = "upsert-after-read",
            dedupeKey = "upsert-after-read-key",
            type = RelayEventType.MailUpsert,
            occurredAt = "2026-01-01T10:02:00Z",
            receivedAt = "2026-01-01T10:02:01Z",
            payload = RelayEventPayload.MailUpsert(
                mailKey = "mail-key",
                subject = "Upsert after read",
                receivedTime = "2026-01-01T09:59:00Z",
                unread = true,
                isNew = true,
                updatedSeq = 12,
            ),
        )
        store.applyEventsAtomically(listOf(unreadUpsert), advanceCursor = true)
        assertFalse(store.observeMailByKey("mail-key").first()!!.unread)
        assertFalse(store.observeMailByKey("mail-key").first()!!.isNew)

        store.upsertMailSnapshot(
            listOf(mailItem("mail-key", updatedSeq = 12, unread = true, isNew = true, subject = "Snapshot")),
            lastSeq = 500,
        )
        assertEquals("Snapshot", store.observeMailByKey("mail-key").first()!!.subject)
        assertFalse(store.observeMailByKey("mail-key").first()!!.unread)
        assertFalse(store.observeMailByKey("mail-key").first()!!.isNew)
        assertEquals(
            listOf(MailAttachment("att-1", "report.pdf", "application/pdf", cached = false)),
            store.observeMailByKey("mail-key").first()!!.attachments,
        )
        store.updateAttachmentState(
            "mail-key",
            MailAttachment("att-1", "report.pdf", "application/pdf", cached = true, blobId = "blob-1"),
        )
        assertEquals("blob-1", store.observeMailByKey("mail-key").first()!!.attachments.single().blobId)
        assertEquals(12L, store.getLastSeq())

        store.incrementPendingMarkReadAttempt("mail-key", "offline")
        val action = store.getPendingMarkReadActions().single()
        assertTrue(action.read)
        assertEquals(1, action.attempts)
        assertEquals("offline", action.lastError)
        store.reconcileMarkReadSuccess("mail-key", updatedSeq = 13)
        assertTrue(store.getPendingMarkReadActions().isEmpty())
        assertFalse(store.observeMailByKey("mail-key").first()!!.unread)
        assertEquals(13L, store.observeMailByKey("mail-key").first()!!.updatedSeq)
    }

    @Test
    fun failedMailWriteRollsBackSeenEventAndCursorTogether() = runBlocking {
        val store = newStore()
        database!!.openHelper.writableDatabase.execSQL(
            "CREATE TRIGGER fail_mail_insert BEFORE INSERT ON mail_messages " +
                "BEGIN SELECT RAISE(ABORT, 'forced mail insert failure'); END",
        )

        val failure = runCatching {
            store.applyEventsAtomically(listOf(mailEvent(42, "event-42", "dedupe-42")), advanceCursor = true)
        }.exceptionOrNull()

        assertNotNull("The trigger must abort the transaction", failure)
        assertEquals(0, database!!.seenEventDao().count())
        assertEquals(0, database!!.mailMessageDao().count())
        assertEquals(0L, store.getLastSeq())
    }

    @Test
    fun cursorCanRemainHeldWhileHeartbeatAndSyncDiagnosticsArePersisted() = runBlocking {
        val store = newStore()
        val heartbeat = RelayEvent(
            seq = 5,
            eventId = "heartbeat-5",
            dedupeKey = "heartbeat-key-5",
            type = RelayEventType.DaemonHeartbeat,
            occurredAt = "2026-01-01T10:00:00Z",
            receivedAt = "2026-01-01T10:00:01Z",
            payload = RelayEventPayload.DaemonHeartbeat(),
        )

        store.applyEventsAtomically(listOf(heartbeat), advanceCursor = false)
        store.markAcked(4)
        store.recordSyncMetadata(
            helloLastSeq = 9,
            lastRestSyncAt = "2026-01-01T10:05:00Z",
            historyGapDetected = true,
            historyGapDetail = "retained history gap",
            lastError = "sanitized failure",
        )

        val diagnostics = store.getDiagnosticsState()
        assertEquals(0L, diagnostics.localLastSeq)
        assertEquals(4L, diagnostics.lastAckSeq)
        assertEquals(9L, diagnostics.helloLastSeq)
        assertEquals(heartbeat.occurredAt, diagnostics.lastHeartbeatAt)
        assertEquals(heartbeat.occurredAt, diagnostics.lastEventAt)
        assertEquals("2026-01-01T10:05:00Z", diagnostics.lastRestSyncAt)
        assertTrue(diagnostics.historyGapDetected)
        assertEquals("retained history gap", diagnostics.historyGapDetail)
        assertEquals("sanitized failure", diagnostics.lastError)
    }

    @Test
    fun notificationOutboxCanBeReplayedAndMarkedPosted() = runBlocking {
        val store = newStore()
        val event = mailEvent(1, "mail-1", "dedupe-1", senderName = "", senderEmail = "sender@example.test")
        store.applyEventsAtomically(listOf(event), advanceCursor = true)

        val replay = store.getPendingNotificationOutbox().single()
        assertEquals("sender@example.test", replay.senderDisplay)
        assertEquals(event.eventId, replay.eventId)
        store.markNotificationPosted(event.eventId)

        assertTrue(store.getPendingNotificationOutbox().isEmpty())
        assertEquals("POSTED", database!!.notificationOutboxDao().getByEventId(event.eventId)!!.status)
    }

    @Test
    fun calendarMappingRepositoryPreservesRawFieldsAndUpdatesByCalendarKey() = runBlocking {
        val repository = RoomCalendarMappingRepository(database().calendarMappingDao())
        val mapping = CalendarMapping(
            calendarKey = "cal-key",
            androidEventId = 9L,
            contentHash = "hash",
            updatedSeq = 7,
            deleted = false,
            subject = "Planning",
            startUtc = "2026-01-01T10:00:00Z",
            endUtc = "2026-01-01T11:00:00Z",
            allDay = false,
            location = null,
            organizer = "organizer@example.test",
            bodyPreview = "Details",
            isRecurring = true,
            busyStatusRaw = 88,
            meetingStatusRaw = 99,
            responseStatusRaw = 101,
            reminderMinutes = 15,
        )
        repository.upsert(mapping)

        assertEquals(mapping, repository.get("cal-key"))
        repository.upsert(mapping.copy(updatedSeq = 8, deleted = true))
        assertEquals(8L, repository.get("cal-key")!!.updatedSeq)
        assertTrue(repository.get("cal-key")!!.deleted)
    }

    @Test
    fun encryptedTokenStoreRoundTripsAndClearsWithoutWritingPlaintext() = runBlocking {
        val tokenFileName = "token-test-${UUID.randomUUID()}.blob"
        val tokenStore = KeystoreTokenStore(context, AndroidKeystoreCipherProvider(TestTokenKeyStore()), tokenFileName)
        val token = "Bearer highly-sensitive-token"

        tokenStore.saveToken(token)
        val stored = File(context.filesDir, tokenFileName)
        assertTrue(stored.exists())
        assertFalse(stored.readBytes().toString(Charsets.ISO_8859_1).contains(token))
        assertEquals(token, tokenStore.getToken())
        tokenStore.clearToken()
        assertNull(tokenStore.getToken())
    }

    @Test
    fun settingsPersistNonsecretPreferencesAndGeneratedDeviceId() = runBlocking {
        val settingsFile = File(context.cacheDir, "settings-${UUID.randomUUID()}.preferences_pb")
        val firstStore = newSettingsStore(settingsFile)
        val initial = firstStore.getSettings()
        assertEquals(initial.deviceId, UUID.fromString(initial.deviceId).toString())

        firstStore.updateRelayBaseUrl("https://relay.example")
        firstStore.updateBackgroundServiceEnabled(true)
        firstStore.updateSelectedCalendar(77L, "Local", "LOCAL")
        firstStore.updateNotificationPrefs(mailEnabled = false, calendarSyncEnabled = true, hideLockScreenPreview = true)
        val configured = firstStore.settings.first()
        assertEquals(initial.deviceId, configured.deviceId)
        assertEquals("https://relay.example", configured.relayBaseUrl)
        assertTrue(configured.backgroundServiceEnabled)
        assertEquals(77L, configured.selectedCalendarId)
        assertEquals("Local", configured.selectedCalendarAccountName)
        assertEquals("LOCAL", configured.selectedCalendarAccountType)
        assertFalse(configured.mailNotificationsEnabled)
        assertTrue(configured.calendarSyncEnabled)
        assertTrue(configured.hidePreviewOnLockScreen)

        val closedScope = settingsScopes.last()
        closedScope.cancel()
        closedScope.coroutineContext[kotlinx.coroutines.Job]?.join()
        val reopened = newSettingsStore(settingsFile).getSettings()
        assertEquals(configured, reopened)
    }

    @Test
    fun `reopened file database preserves cursor and deduplicates repeated mail without re-enqueuing outbox`() = runBlocking {
        val dbFile = File(System.getProperty("java.io.tmpdir"), "rm-${UUID.randomUUID().toString().take(8)}.db")
        try {
            val firstDb = Room.databaseBuilder(context, OutlookBridgeDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val firstStore = RoomLocalEventStore(firstDb)
            val firstApply = firstStore.applyEventsAtomically(
                listOf(mailEvent(seq = 1L, eventId = "evt-restart-1", dedupeKey = "entry:restart-1")),
                advanceCursor = true,
            )
            assertEquals(1, firstApply.newlyAppliedCount)
            firstStore.markNotificationPosted("evt-restart-1")
            firstDb.close()

            val reopenedDb = Room.databaseBuilder(context, OutlookBridgeDatabase::class.java, dbFile.absolutePath)
                .allowMainThreadQueries()
                .build()
            val reopenedStore = RoomLocalEventStore(reopenedDb)
            assertEquals(1L, reopenedStore.getLastSeq())

            val replay = reopenedStore.applyEventsAtomically(
                listOf(
                    mailEvent(seq = 1L, eventId = "evt-restart-1", dedupeKey = "entry:restart-1"),
                    mailEvent(seq = 2L, eventId = "evt-restart-2", dedupeKey = "entry:restart-1"),
                ),
                advanceCursor = true,
            )
            assertEquals(0, replay.newlyAppliedCount)
            assertTrue(reopenedStore.getPendingNotificationOutbox().isEmpty())
            assertEquals(1, reopenedStore.observeRecentMail(10).first().size)
            assertEquals(2L, reopenedStore.getLastSeq())
            reopenedDb.close()
        } finally {
            dbFile.delete()
        }
    }

    @Test
    fun `observeRecentMail orders messages by receivedTime descending rather than seq descending`() = runBlocking {
        val store = newStore()
        store.applyEventsAtomically(
            listOf(
                mailEvent(seq = 8L, eventId = "evt-old", dedupeKey = "d-old", receivedTime = "2026-12-16T07:39:20Z"),
                mailEvent(seq = 9L, eventId = "evt-newest", dedupeKey = "d-newest", receivedTime = "2026-12-16T08:39:31Z"),
                mailEvent(seq = 10L, eventId = "evt-middle", dedupeKey = "d-middle", receivedTime = "2026-12-16T08:37:33Z"),
            ),
            advanceCursor = true,
        )

        val ordered = store.observeRecentMail(10).first()
        assertEquals(listOf("evt-newest", "evt-middle", "evt-old"), ordered.map { it.eventId })
    }

    @Test
    fun `mailKey and entryId mismatches across snapshot events and delete consolidate without duplicates`() = runBlocking {
        val store = newStore()
        // 1. Snapshot arrives first with canonical key "entry:e-100"
        store.upsertMailSnapshot(
            listOf(
                mailItem(mailKey = "entry:e-100", updatedSeq = 5L, unread = true, isNew = true, subject = "Snapshot first")
                    .copy(entryId = "e-100"),
            ),
            lastSeq = 5L,
        )
        // 2. Fallback mail.received arrives without mailKey (keyed by entryId "e-100")
        val fallbackEvent = mailEvent(6L, "evt-e100", "dedupe-e100").copy(
            payload = (mailEvent(6L, "evt-e100", "dedupe-e100").payload as RelayEventPayload.MailReceived)
                .copy(entryId = "e-100", mailKey = "", subject = "Updated via event", updatedSeq = 6L),
        )
        store.applyEventsAtomically(listOf(fallbackEvent), advanceCursor = true)

        val rowsAfterEvent = store.observeRecentMail(10).first()
        assertEquals(1, rowsAfterEvent.size)
        assertEquals("entry:e-100", rowsAfterEvent.single().mailKey)
        assertEquals("Updated via event", rowsAfterEvent.single().subject)
        assertEquals("entry:e-100", database!!.notificationOutboxDao().getByEventId("evt-e100")!!.mailKey)

        // 3. Mark read on canonical key then receive stale fallback upsert — stays read & 1 row
        store.markMailReadOptimistic("entry:e-100")
        // 4. Delete by entryId-only payload deletes the canonical row
        val deleteEvent = RelayEvent(
            seq = 7L,
            eventId = "evt-del-e100",
            dedupeKey = "dedupe-del-e100",
            type = RelayEventType.MailDelete,
            occurredAt = "2026-01-01T10:05:00Z",
            receivedAt = "2026-01-01T10:05:01Z",
            payload = RelayEventPayload.MailDelete(mailKey = "", entryId = "e-100"),
        )
        store.applyEventsAtomically(listOf(deleteEvent), advanceCursor = true)
        assertTrue(store.observeRecentMail(10).first().isEmpty())
        assertTrue(store.observeMailByKey("entry:e-100").first()!!.deleted)
        assertEquals(1, database!!.mailMessageDao().count())
    }

    @Test
    fun `stale upsert and tombstone guards hold when same mailKey has different entryId`() = runBlocking {
        val store = newStore()
        store.upsertMailSnapshot(
            listOf(
                mailItem(mailKey = "stable-key", updatedSeq = 10L, unread = false, isNew = false, subject = "Newer")
                    .copy(entryId = "entry-new-folder"),
            ),
            lastSeq = 10L,
        )
        val staleDifferentEntry = RelayEvent(
            seq = 11L,
            eventId = "evt-stale-move",
            dedupeKey = "dedupe-stale-move",
            type = RelayEventType.MailUpsert,
            occurredAt = "2026-01-01T10:01:00Z",
            receivedAt = "2026-01-01T10:01:01Z",
            payload = RelayEventPayload.MailUpsert(
                mailKey = "stable-key",
                entryId = "entry-old-folder",
                subject = "STALE",
                receivedTime = "2026-01-01T09:59:00Z",
                updatedSeq = 3L,
            ),
        )
        store.applyEventsAtomically(listOf(staleDifferentEntry), advanceCursor = true)
        assertEquals("Newer", store.observeMailByKey("stable-key").first()!!.subject)

        val deleteEvent = RelayEvent(
            seq = 12L,
            eventId = "evt-delete-stable",
            dedupeKey = "dedupe-delete-stable",
            type = RelayEventType.MailDelete,
            occurredAt = "2026-01-01T10:02:00Z",
            receivedAt = "2026-01-01T10:02:01Z",
            payload = RelayEventPayload.MailDelete(mailKey = "stable-key", entryId = "entry-new-folder"),
        )
        store.applyEventsAtomically(listOf(deleteEvent), advanceCursor = true)
        store.applyEventsAtomically(listOf(staleDifferentEntry.copy(eventId = "evt-resurrect", dedupeKey = "dedupe-resurrect")), advanceCursor = true)
        assertTrue(store.observeRecentMail(10).first().isEmpty())
        assertTrue(store.observeMailByKey("stable-key").first()!!.deleted)
    }

    @Test
    fun `migration 2 to 3 deduplicates existing mail_messages sharing entryId and updates outbox pointers`() {
        val dbFile = File(System.getProperty("java.io.tmpdir"), "mig23-${UUID.randomUUID().toString().take(8)}.db")
        val helper = FrameworkSQLiteOpenHelperFactory().create(
            SupportSQLiteOpenHelper.Configuration.builder(context)
                .name(dbFile.absolutePath)
                .callback(object : SupportSQLiteOpenHelper.Callback(2) {
                    override fun onCreate(database: SupportSQLiteDatabase) {
                        database.execSQL(
                            """CREATE TABLE mail_messages (
                                `mailKey` TEXT NOT NULL, `eventId` TEXT NOT NULL, `dedupeKey` TEXT NOT NULL,
                                `seq` INTEGER NOT NULL, `entryId` TEXT, `conversationId` TEXT,
                                `folderName` TEXT, `senderName` TEXT, `senderEmailAddress` TEXT,
                                `subject` TEXT NOT NULL, `receivedTime` TEXT NOT NULL, `bodyPreview` TEXT,
                                `body` TEXT, `unread` INTEGER NOT NULL, `isNew` INTEGER NOT NULL,
                                `importance` INTEGER, `attachmentsCount` INTEGER NOT NULL,
                                `attachmentsJson` TEXT NOT NULL, `contentHash` TEXT NOT NULL,
                                `updatedSeq` INTEGER NOT NULL, `updatedAt` TEXT NOT NULL,
                                `deleted` INTEGER NOT NULL, PRIMARY KEY(`mailKey`)
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """CREATE TABLE notification_outbox (
                                `eventId` TEXT NOT NULL, `notificationId` INTEGER NOT NULL,
                                `senderDisplay` TEXT NOT NULL, `subject` TEXT NOT NULL,
                                `bodyPreview` TEXT NOT NULL, `body` TEXT NOT NULL,
                                `receivedTime` TEXT NOT NULL, `status` TEXT NOT NULL,
                                `mailKey` TEXT NOT NULL DEFAULT '', PRIMARY KEY(`eventId`)
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """CREATE TABLE pending_mark_read (
                                `mailKey` TEXT NOT NULL, `read` INTEGER NOT NULL,
                                `queuedAt` TEXT NOT NULL, `attempts` INTEGER NOT NULL DEFAULT 0,
                                `lastError` TEXT, PRIMARY KEY(`mailKey`)
                            )""".trimIndent(),
                        )
                        database.execSQL(
                            """INSERT INTO mail_messages VALUES
                                ('dup-entry', 'evt-1', 'd-1', 1, 'dup-entry', NULL, 'Inbox', 'S', 's@e', 'Subj', '2026-01-01T09:00:00Z', 'P', 'B', 1, 1, 1, 0, '[]', 'h1', 1, '2026-01-01T09:00:01Z', 0),
                                ('entry:dup-entry', 'snapshot:entry:dup-entry', 'snapshot:entry:dup-entry:2', 2, 'dup-entry', NULL, 'Inbox', 'S', 's@e', 'Subj', '2026-01-01T09:00:00Z', 'P', 'B', 1, 0, 1, 0, '[]', 'h2', 2, '2026-01-01T09:01:00Z', 0)""".trimIndent(),
                        )
                        database.execSQL(
                            "INSERT INTO notification_outbox VALUES ('evt-1', 1001, 'S', 'Subj', 'P', 'B', '2026-01-01T09:00:00Z', 'POSTED', 'dup-entry')",
                        )
                        database.execSQL(
                            "INSERT INTO pending_mark_read VALUES ('dup-entry', 1, '2026-01-01T09:02:00Z', 0, NULL)",
                        )
                    }

                    override fun onUpgrade(database: SupportSQLiteDatabase, oldVersion: Int, newVersion: Int) = Unit
                })
                .build(),
        )
        try {
            val db = helper.writableDatabase
            OutlookBridgeDatabase.MIGRATION_2_3.migrate(db)
            assertEquals(1, db.query("SELECT COUNT(*) FROM mail_messages").use { it.moveToFirst(); it.getInt(0) })
            assertEquals("entry:dup-entry", db.query("SELECT mailKey FROM mail_messages").use { it.moveToFirst(); it.getString(0) })
            assertEquals("entry:dup-entry", db.query("SELECT mailKey FROM notification_outbox WHERE eventId = 'evt-1'").use { it.moveToFirst(); it.getString(0) })
            assertEquals("entry:dup-entry", db.query("SELECT mailKey FROM pending_mark_read").use { it.moveToFirst(); it.getString(0) })
        } finally {
            helper.close()
            dbFile.delete()
        }
    }

    private fun mailItem(
        mailKey: String,
        updatedSeq: Long,
        unread: Boolean,
        isNew: Boolean,
        subject: String = "Snapshot",
    ) = MailItem(
        mailKey = mailKey,
        entryId = "entry-$mailKey",
        conversationId = "conversation-1",
        folderName = "Inbox",
        subject = subject,
        senderName = "Sender",
        senderEmailAddress = "sender@example.test",
        receivedTime = "2026-01-01T09:59:00Z",
        unread = unread,
        isNew = isNew,
        importance = 1,
        attachmentsCount = 0,
        attachments = listOf(MailAttachment("att-1", "report.pdf", "application/pdf", cached = false)),
        body = "Body",
        bodyPreview = "Preview",
        deleted = false,
        contentHash = "hash-$updatedSeq",
        updatedSeq = updatedSeq,
        updatedAt = "2026-01-01T10:00:00Z",
    )

    private fun newStore(): LocalEventStore = RoomLocalEventStore(database())

    private fun database(): OutlookBridgeDatabase {
        database?.let { return it }
        return Room.inMemoryDatabaseBuilder(context, OutlookBridgeDatabase::class.java)
            .allowMainThreadQueries()
            .build()
            .also { database = it }
    }

    private fun newSettingsStore(file: File): DataStoreSettingsStore {
        settingsFiles += file
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        settingsScopes += scope
        val dataStore: DataStore<Preferences> = PreferenceDataStoreFactory.create(
            scope = scope,
            produceFile = { file },
        )
        return DataStoreSettingsStore(dataStore)
    }

    private fun mailEvent(
        seq: Long,
        eventId: String,
        dedupeKey: String,
        senderName: String = "Sender",
        senderEmail: String = "sender@example.test",
        receivedTime: String = "2026-01-01T09:59:00Z",
    ) = RelayEvent(
        seq = seq,
        eventId = eventId,
        dedupeKey = dedupeKey,
        type = RelayEventType.MailReceived,
        occurredAt = "2026-01-01T10:00:00Z",
        receivedAt = "2026-01-01T10:00:01Z",
        payload = RelayEventPayload.MailReceived(
            entryId = "entry-$eventId",
            conversationId = "conversation-1",
            folderName = "Inbox",
            subject = "Subject",
            senderName = senderName,
            senderEmailAddress = senderEmail,
            receivedTime = receivedTime,
            unread = true,
            importance = 1,
            attachmentsCount = 2,
            body = "Private body",
            bodyPreview = "Preview",
        ),
    )

    private class TestTokenKeyStore : TokenKeyStore {
        private val key = SecretKeySpec(ByteArray(32) { it.toByte() }, "AES")

        override fun getOrCreateAesKey(): SecretKey = key
    }
}
