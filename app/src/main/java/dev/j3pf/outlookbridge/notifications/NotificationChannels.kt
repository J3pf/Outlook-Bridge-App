package dev.j3pf.outlookbridge.notifications

import android.app.NotificationChannel
import android.app.NotificationManager
import android.content.Context
import android.os.Build
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.i18n.localizedFor

object NotificationChannels {
    const val MAIL_ALERTS = "mail_alerts"
    const val CALENDAR_SYNC = "calendar_sync"
    const val RELAY_STATUS = "relay_status"

    fun ensureCreated(
        context: Context,
        mailAlertsImportance: Int = NotificationManager.IMPORTANCE_DEFAULT,
        languageTag: String = AppLocale.SPANISH,
    ) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return
        val localizedContext = context.localizedFor(languageTag)
        val manager = context.getSystemService(NotificationManager::class.java) ?: return
        manager.createNotificationChannel(
            NotificationChannel(
                MAIL_ALERTS,
                localizedContext.getString(R.string.channel_mail_name),
                mailAlertsImportance,
            ).apply {
                description = localizedContext.getString(R.string.channel_mail_desc)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                CALENDAR_SYNC,
                localizedContext.getString(R.string.channel_calendar_name),
                NotificationManager.IMPORTANCE_DEFAULT,
            ).apply {
                description = localizedContext.getString(R.string.channel_calendar_desc)
            },
        )
        manager.createNotificationChannel(
            NotificationChannel(
                RELAY_STATUS,
                localizedContext.getString(R.string.channel_relay_name),
                NotificationManager.IMPORTANCE_LOW,
            ).apply {
                description = localizedContext.getString(R.string.channel_relay_desc)
            },
        )
    }
}
