package dev.j3pf.outlookbridge.notifications

import android.Manifest
import android.app.Application
import android.app.Notification
import android.app.NotificationManager
import android.content.Context
import android.content.pm.PackageManager
import androidx.core.app.NotificationCompat
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxStatus
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import dev.j3pf.outlookbridge.domain.rules.DeterministicNotificationId
import dev.j3pf.outlookbridge.domain.rules.NotificationIdGenerator
import dev.j3pf.outlookbridge.MainActivity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.RuntimeEnvironment
import org.robolectric.Shadows.shadowOf
import org.robolectric.annotation.Config

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [33])
class AndroidNotificationDispatcherTest {
    private val context: Context
        get() = RuntimeEnvironment.getApplication()

    @Before
    fun grantNotificationPermission() {
        shadowOf(context as Application).grantPermissions(Manifest.permission.POST_NOTIFICATIONS)
    }

    @Test
    fun `ensureChannels creates stable channels and accepts mail importance`() {
        val dispatcher = AndroidNotificationDispatcher(
            context = context,
            mailAlertsImportance = NotificationManager.IMPORTANCE_HIGH,
        )

        dispatcher.ensureChannels()

        val manager = context.getSystemService(NotificationManager::class.java)
        val mailChannel = manager.getNotificationChannel(NotificationChannels.MAIL_ALERTS)
        assertEquals(NotificationManager.IMPORTANCE_HIGH, mailChannel.importance)
        assertEquals("Alertas de correo", mailChannel.name.toString())
        assertEquals("Notificaciones de nuevos correos recibidos desde el Relay.", mailChannel.description)
        assertNotNull(manager.getNotificationChannel(NotificationChannels.CALENDAR_SYNC))
        assertEquals(NotificationManager.IMPORTANCE_LOW, manager.getNotificationChannel(NotificationChannels.RELAY_STATUS).importance)
    }

    @Test
    fun `mail notification uses body in expanded style and body preview as fallback`() {
        val dispatcher = AndroidNotificationDispatcher(context)
        val bodyEntry = mailEntry("mail-body", body = "Full body text", bodyPreview = "Short preview")
        val previewEntry = mailEntry("mail-preview", sender = "  ", subject = "  ", body = "  ", bodyPreview = "Preview fallback")

        assertTrue(dispatcher.postMailNotification(bodyEntry, hidePreviewOnLockScreen = false))
        assertTrue(dispatcher.postMailNotification(previewEntry, hidePreviewOnLockScreen = false))

        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val bodyNotification = manager.getNotification(bodyEntry.notificationId)
        assertEquals("Sender Name", bodyNotification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Subject line\nShort preview", bodyNotification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Full body text", bodyNotification.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString())
        val previewNotification = manager.getNotification(previewEntry.notificationId)
        assertEquals("Nuevo correo", previewNotification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Preview fallback", previewNotification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Preview fallback", previewNotification.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT).toString())
    }

    @Test
    fun `calendar sync summary uses its stable notification id`() {
        val dispatcher = AndroidNotificationDispatcher(context)

        dispatcher.postCalendarSyncSummary(updatedCount = 2, deletedCount = 1, errorMessage = null)

        val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
            .getNotification(DeterministicNotificationId.CALENDAR_SYNC_NOTIFICATION_ID)
        assertEquals("Sincronización de calendario completa", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("2 actualizados, 1 eliminados", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
    }

    @Test
    fun `language provider keeps English notification strings available`() {
        val dispatcher = AndroidNotificationDispatcher(context, languageProvider = { "en" })
        val entry = mailEntry("english-fallback", sender = "  ", subject = "  ", bodyPreview = "  ", body = "  ")

        assertTrue(dispatcher.postMailNotification(entry, hidePreviewOnLockScreen = false))

        val manager = context.getSystemService(NotificationManager::class.java)
        val notification = shadowOf(manager).getNotification(entry.notificationId)
        assertEquals("New mail", notification.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals("Open Outlook Bridge to view this message.", notification.extras.getCharSequence(Notification.EXTRA_TEXT).toString())
        assertEquals("Mail alerts", manager.getNotificationChannel(NotificationChannels.MAIL_ALERTS).name.toString())
    }

    @Test
    fun `private mail notification exposes only generic text in public version`() {
        val dispatcher = AndroidNotificationDispatcher(context)
        val entry = mailEntry("private-mail", sender = "Private Sender", subject = "Private subject", bodyPreview = "Private preview")

        assertTrue(dispatcher.postMailNotification(entry, hidePreviewOnLockScreen = true))

        val notification = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(entry.notificationId)
        assertEquals(NotificationCompat.VISIBILITY_PRIVATE, notification.visibility)
        val publicVersion = notification.publicVersion
        assertNotNull(publicVersion)
        val publicText = listOf(
            publicVersion!!.extras.getCharSequence(Notification.EXTRA_TITLE),
            publicVersion.extras.getCharSequence(Notification.EXTRA_TEXT),
            publicVersion.extras.getCharSequence(NotificationCompat.EXTRA_BIG_TEXT),
        ).joinToString(" ")
        assertTrue(publicText.contains("Outlook Bridge"))
        assertFalse(publicText.contains("Private Sender"))
        assertFalse(publicText.contains("Private subject"))
        assertFalse(publicText.contains("Private preview"))
    }

    @Test
    fun `mail tap intent carries event id and notification id is deterministic`() {
        val dispatcher = AndroidNotificationDispatcher(context)
        val entry = mailEntry("tap-event")

        assertTrue(dispatcher.postMailNotification(entry, hidePreviewOnLockScreen = false))

        val notification = shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(entry.notificationId)
        val tapIntent = shadowOf(notification.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, tapIntent.component?.className)
        assertEquals("tap-event", tapIntent.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID))
        assertEquals(DeterministicNotificationId.fromEventId(entry.eventId), entry.notificationId)
        assertNotNull(shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(DeterministicNotificationId.fromEventId(entry.eventId)))
    }

    @Test
    fun `outbox notification tap carries mail key and preserves event id`() = kotlinx.coroutines.test.runTest {
        val entry = mailEntry("event-compat")
        val store = FakeLocalEventStore(listOf(entry))
        val dispatcher = AndroidNotificationDispatcher(context)
        val processor = NotificationOutboxProcessor(
            store,
            dispatcher,
            mailKeyLookup = { eventId -> if (eventId == entry.eventId) "entry:mail-1" else null },
        )

        assertEquals(1, processor.processPending(hidePreviewOnLockScreen = false))
        val notification = shadowOf(context.getSystemService(NotificationManager::class.java))
            .getNotification(entry.notificationId)
        val tapIntent = shadowOf(notification.contentIntent).savedIntent
        assertEquals("event-compat", tapIntent.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID))
        assertEquals("entry:mail-1", tapIntent.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_KEY))
    }

    @Test
    fun `canceling by mail key and notification ids dismisses active mail notifications`() {
        val dispatcher = AndroidNotificationDispatcher(context)
        val mailKey = "entry:mail-cancel"
        val entry = mailEntry("event-cancel").copy(notificationId = NotificationIdGenerator.forMailKey(mailKey))
        assertTrue(dispatcher.postMailNotification(entry, hidePreviewOnLockScreen = false, mailKey = mailKey))
        assertNotNull(shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(entry.notificationId))

        dispatcher.cancelMailNotifications(mailKey = mailKey, notificationIds = listOf(entry.notificationId, 12345))

        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        assertNull(manager.getNotification(entry.notificationId))
        assertNull(manager.getNotification(12345))
    }

    @Test
    fun `posting when notification permission is denied does not crash`() {
        shadowOf(context as Application).denyPermissions(Manifest.permission.POST_NOTIFICATIONS)
        val dispatcher = AndroidNotificationDispatcher(context)

        assertFalse(dispatcher.postMailNotification(mailEntry("denied"), hidePreviewOnLockScreen = false))
        assertNull(shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(mailEntry("denied").notificationId))
    }

    @Test
    fun `outbox processor marks successful posts and does not notify them again`() = kotlinx.coroutines.test.runTest {
        val entry = mailEntry("outbox-event")
        val store = FakeLocalEventStore(listOf(entry))
        val dispatcher = RecordingDispatcher()
        val processor = NotificationOutboxProcessor(store, dispatcher)

        assertEquals(1, processor.processPending(hidePreviewOnLockScreen = true))
        assertEquals(0, processor.processPending(hidePreviewOnLockScreen = true))
        assertEquals(1, dispatcher.postedEvents.size)
        assertEquals(listOf("outbox-event"), store.markedPosted)
        assertEquals(listOf(true), dispatcher.hidePreviewValues)
    }

    @Test
    fun `calendar sync summary notification opens meetings on success and diagnostics on error`() {
        val dispatcher = AndroidNotificationDispatcher(context)

        dispatcher.postCalendarSyncSummary(updatedCount = 1, deletedCount = 0, errorMessage = "Error de prueba")
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val errorNotif = manager.getNotification(DeterministicNotificationId.CALENDAR_SYNC_NOTIFICATION_ID)
        assertNotNull(errorNotif.contentIntent)
        val errorIntent = shadowOf(errorNotif.contentIntent).savedIntent
        assertEquals(MainActivity::class.java.name, errorIntent.component?.className)
        assertEquals("DIAGNOSTICS", errorIntent.getStringExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB))

        dispatcher.postCalendarSyncSummary(updatedCount = 2, deletedCount = 1, errorMessage = null)
        val okNotif = manager.getNotification(DeterministicNotificationId.CALENDAR_SYNC_NOTIFICATION_ID)
        assertNotNull(okNotif.contentIntent)
        val okIntent = shadowOf(okNotif.contentIntent).savedIntent
        assertEquals("MEETINGS", okIntent.getStringExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB))
    }

    @Test
    fun `connection failure alert is non-ongoing, opens diagnostics, and clears on dismiss`() {
        val dispatcher = AndroidNotificationDispatcher(context)

        dispatcher.postConnectionFailureAlert(attempts = 3, detail = "Sin conexión")
        val manager = shadowOf(context.getSystemService(NotificationManager::class.java))
        val alert = manager.getNotification(DeterministicNotificationId.CONNECTION_ALERT_NOTIFICATION_ID)
        assertNotNull(alert)
        assertEquals(0, alert.flags and Notification.FLAG_ONGOING_EVENT)
        assertNotNull(alert.contentIntent)
        val intent = shadowOf(alert.contentIntent).savedIntent
        assertEquals("DIAGNOSTICS", intent.getStringExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB))
        assertEquals("Sin conexión con Outlook Relay", alert.extras.getCharSequence(Notification.EXTRA_TITLE).toString())
        assertEquals(
            "No se pudo conectar tras 3 intentos seguidos: Sin conexión",
            alert.extras.getCharSequence(Notification.EXTRA_TEXT).toString(),
        )

        dispatcher.dismissConnectionFailureAlert()
        assertNull(manager.getNotification(DeterministicNotificationId.CONNECTION_ALERT_NOTIFICATION_ID))
    }

    @Test
    fun `manifest declares non-zero launcher icon resources`() {
        val appInfo = context.packageManager.getApplicationInfo(context.packageName, PackageManager.GET_META_DATA)
        assertTrue("Expected non-zero launcher icon", appInfo.icon != 0)
    }

    @Test
    fun `relay status notification is ongoing and uses stable service id`() {
        val dispatcher = AndroidNotificationDispatcher(context)

        val notification = dispatcher.buildRelayStatusNotification("Connected")

        assertTrue(notification.flags and Notification.FLAG_ONGOING_EVENT != 0)
        assertNotNull(notification.contentIntent)
        dispatcher.updateRelayStatusNotification("Connected")
        assertNotNull(shadowOf(context.getSystemService(NotificationManager::class.java)).getNotification(DeterministicNotificationId.SERVICE_NOTIFICATION_ID))
        val stopAction = notification.actions.firstOrNull { action ->
            shadowOf(action.actionIntent).savedIntent.action == AndroidNotificationDispatcher.ACTION_STOP_RELAY_SERVICE
        }
        assertNotNull(stopAction)
    }

    private fun mailEntry(
        eventId: String,
        sender: String = "Sender Name",
        subject: String = "Subject line",
        body: String = "Full message body",
        bodyPreview: String = "Message preview",
    ) = NotificationOutboxEntry(
        eventId = eventId,
        notificationId = DeterministicNotificationId.fromEventId(eventId),
        senderDisplay = sender,
        subject = subject,
        bodyPreview = bodyPreview,
        body = body,
        receivedTime = "2026-12-15T12:00:00Z",
        status = NotificationOutboxStatus.PENDING,
    )

    private class FakeLocalEventStore(entries: List<NotificationOutboxEntry>) : dev.j3pf.outlookbridge.domain.ports.LocalEventStore {
        private val allEntries = entries.associateBy { it.eventId }.toMutableMap()
        val markedPosted = mutableListOf<String>()

        override suspend fun getPendingNotificationOutbox(): List<NotificationOutboxEntry> =
            allEntries.values.filter { it.status == NotificationOutboxStatus.PENDING }

        override suspend fun markNotificationPosted(eventId: String) {
            markedPosted += eventId
            allEntries[eventId]?.let { allEntries[eventId] = it.copy(status = NotificationOutboxStatus.POSTED) }
        }

        override suspend fun applyEventsAtomically(events: List<dev.j3pf.outlookbridge.domain.model.RelayEvent>, advanceCursor: Boolean) = error("Not used")
        override suspend fun getLastSeq(): Long = error("Not used")
        override suspend fun getLastAckSeq(): Long = error("Not used")
        override suspend fun markAcked(seq: Long) = error("Not used")
        override suspend fun getDiagnosticsState(): dev.j3pf.outlookbridge.domain.model.LocalDiagnosticsSnapshot = error("Not used")
        override suspend fun recordSyncMetadata(
            helloLastSeq: Long?,
            lastRestSyncAt: String?,
            lastHeartbeatAt: String?,
            historyGapDetected: Boolean?,
            historyGapDetail: String?,
            lastError: String?,
            clearLastError: Boolean,
        ) = error("Not used")
        override fun observeRecentMail(limit: Int) = error("Not used")
        override fun observeMailById(eventId: String) = error("Not used")
        override fun observeSyncedMeetings() = error("Not used")
        override fun observeDiagnosticsSnapshot() = error("Not used")
    }

    private class RecordingDispatcher : NotificationDispatcher {
        val postedEvents = mutableListOf<String>()
        val hidePreviewValues = mutableListOf<Boolean>()

        override fun ensureChannels() = Unit
        override fun postMailNotification(entry: NotificationOutboxEntry, hidePreviewOnLockScreen: Boolean): Boolean {
            postedEvents += entry.eventId
            hidePreviewValues += hidePreviewOnLockScreen
            return true
        }
        override fun postCalendarSyncSummary(updatedCount: Int, deletedCount: Int, errorMessage: String?) = Unit
        override fun updateRelayStatusNotification(statusText: String) = Unit
    }
}
