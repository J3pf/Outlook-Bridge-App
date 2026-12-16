package dev.j3pf.outlookbridge.data.local

import android.content.Context
import androidx.datastore.core.DataStore
import androidx.datastore.preferences.core.Preferences
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import dev.j3pf.outlookbridge.data.local.db.OutlookBridgeDatabase
import dev.j3pf.outlookbridge.data.local.db.RoomCalendarMappingRepository
import dev.j3pf.outlookbridge.data.local.security.AndroidKeystoreCipherProvider
import dev.j3pf.outlookbridge.data.local.security.KeystoreTokenStore
import dev.j3pf.outlookbridge.data.local.security.TokenKeyStore
import dev.j3pf.outlookbridge.data.local.settings.DataStoreSettingsStore
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.RelayEvent
import dev.j3pf.outlookbridge.domain.model.RelayEventPayload
import dev.j3pf.outlookbridge.domain.model.RelayEventType
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.rules.DeterministicNotificationId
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
        assertEquals(DeterministicNotificationId.fromEventId(wsEvent.eventId), notification.notificationId)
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
        val dbFile = File(context.cacheDir, "restart-dedupe-${UUID.randomUUID()}.db")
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
