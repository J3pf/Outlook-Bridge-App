package dev.j3pf.outlookbridge.notifications

import dev.j3pf.outlookbridge.domain.model.NotificationOutboxStatus
import dev.j3pf.outlookbridge.domain.ports.LocalEventStore
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher

class NotificationOutboxProcessor(
    private val localEventStore: LocalEventStore,
    private val notificationDispatcher: NotificationDispatcher,
) {
    suspend fun processPending(hidePreviewOnLockScreen: Boolean): Int {
        val pending = localEventStore.getPendingNotificationOutbox()
        if (pending.isEmpty()) return 0

        notificationDispatcher.ensureChannels()
        var postedCount = 0
        for (entry in pending) {
            if (entry.status != NotificationOutboxStatus.PENDING) continue
            if (notificationDispatcher.postMailNotification(entry, hidePreviewOnLockScreen)) {
                localEventStore.markNotificationPosted(entry.eventId)
                postedCount++
            }
        }
        return postedCount
    }
}
