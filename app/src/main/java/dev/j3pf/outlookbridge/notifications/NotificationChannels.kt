package dev.j3pf.outlookbridge.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build

object NotificationChannels {
    const val MAIL_ALERTS = "mail_alerts"
    const val CALENDAR_SYNC = "calendar_sync"
    const val RELAY_STATUS = "relay_status"

    fun ensureCreated(
        context: Context,
        mailAlertsImportance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                MAIL_ALERTS,
                "Mail alerts",
                mailAlertsImportance,
            ).apply {
                description = "Notifications for new mail received from the relay."
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CALENDAR_SYNC,
                "Calendar sync",
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = "Calendar synchronization updates and errors."
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                RELAY_STATUS,
                "Relay status",
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = "Ongoing relay connection status."
            },
        )
    }
}
