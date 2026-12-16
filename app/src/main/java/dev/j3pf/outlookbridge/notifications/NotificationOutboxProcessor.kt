package dev.j3pf.outlookbridge.notifications

import dev.j3pf.outlookbridge.domain.model.NotificationOutboxStatus
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class NotificationOutboxProcessor(
    private val localEventStore: LocalEventStore,
    private val notificationDispatcher: NotificationDispatcher,
    private val mailKeyLookup: suspend (String) -> String? = { null },
) {
    private val processMutex = Mutex()

    suspend fun processPending(hidePreviewOnLockScreen: Boolean): Int = processMutex.withLock {
        val pending = localEventStore.getPendingNotificationOutbox()
        if (pending.isEmpty()) return@withLock 0

        notificationDispatcher.ensureChannels()
        var postedCount = 0
        for (entry in pending) {
            if (entry.status != NotificationOutboxStatus.PENDING) continue
            val mailKey = mailKeyLookup(entry.eventId)
            if (notificationDispatcher.postMailNotification(entry, hidePreviewOnLockScreen, mailKey)) {
                localEventStore.markNotificationPosted(entry.eventId)
                postedCount++
            }
        }
        postedCount
    }
}
