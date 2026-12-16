package dev.j3pf.outlookbridge.notifications

import android.Manifest
import android.app.Notification
import android.app.NotificationManager
import android.app.PendingIntent
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import androidx.core.app.NotificationCompat
import androidx.core.app.NotificationManagerCompat
import androidx.core.content.ContextCompat
import dev.j3pf.outlookbridge.MainActivity
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import dev.j3pf.outlookbridge.domain.rules.DeterministicNotificationId
import dev.j3pf.outlookbridge.domain.rules.NotificationIdGenerator
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.i18n.localizedFor

class AndroidNotificationDispatcher(
    context: Context,
    private val mailAlertsImportance: Int = NotificationManager.IMPORTANCE_DEFAULT,
    private val languageProvider: () -> String = { AppLocale.SPANISH },
) : NotificationDispatcher {
    private val appContext = context.applicationContext ?: context

    override fun ensureChannels() {
        NotificationChannels.ensureCreated(appContext, mailAlertsImportance, languageProvider())
    }

    override fun postMailNotification(
        entry: NotificationOutboxEntry,
        hidePreviewOnLockScreen: Boolean,
    ): Boolean = postMailNotification(entry, hidePreviewOnLockScreen, mailKey = null)

    override fun postMailNotification(
        entry: NotificationOutboxEntry,
        hidePreviewOnLockScreen: Boolean,
        mailKey: String?,
    ): Boolean {
        if (!canPostNotifications()) return false
        ensureChannels()

        val title = entry.senderDisplay.trim().ifEmpty { localizedString(R.string.notif_new_mail_title) }
        val content = listOf(entry.subject.trim(), entry.bodyPreview.trim())
            .filter(String::isNotEmpty)
            .joinToString(separator = "\n")
            .ifEmpty { localizedString(R.string.notif_open_to_view) }
        val bigText = entry.body.takeIf { it.isNotBlank() } ?: entry.bodyPreview
        val builder = NotificationCompat.Builder(appContext, NotificationChannels.MAIL_ALERTS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mailContentIntent(entry, mailKey))

        if (hidePreviewOnLockScreen) {
            val publicVersion = NotificationCompat.Builder(appContext, NotificationChannels.MAIL_ALERTS)
                .setSmallIcon(R.drawable.ic_notification)
                .setContentTitle(localizedString(R.string.notif_new_mail_title))
                .setContentText(localizedString(R.string.notif_public_new_mail_text, appName()))
                .setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
                .setOnlyAlertOnce(true)
                .build()
            builder
                .setVisibility(NotificationCompat.VISIBILITY_PRIVATE)
                .setPublicVersion(publicVersion)
        } else {
            builder.setVisibility(NotificationCompat.VISIBILITY_PUBLIC)
        }

        return notifySafely(entry.notificationId, builder.build())
    }

    override fun cancelMailNotifications(mailKey: String, notificationIds: List<Int>) {
        val ids = (notificationIds + NotificationIdGenerator.forMailKey(mailKey)).toSet()
        try {
            val manager = NotificationManagerCompat.from(appContext)
            ids.forEach(manager::cancel)
        } catch (_: SecurityException) {
            Unit
        }
    }

    override fun postCalendarSyncSummary(
        updatedCount: Int,
        deletedCount: Int,
        errorMessage: String?,
    ) {
        if (!canPostNotifications()) return
        ensureChannels()
        val error = errorMessage?.trim()?.takeIf(String::isNotEmpty)
        val title = if (error == null) {
            localizedString(R.string.notif_calendar_complete_title)
        } else {
            localizedString(R.string.notif_calendar_attention_title)
        }
        val text = error ?: localizedString(R.string.notif_calendar_counts, updatedCount, deletedCount)
        val notification = NotificationCompat.Builder(appContext, NotificationChannels.CALENDAR_SYNC)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setContentIntent(calendarSummaryIntent(error != null))
            .build()
        notifySafely(DeterministicNotificationId.CALENDAR_SYNC_NOTIFICATION_ID, notification)
    }

    override fun updateRelayStatusNotification(statusText: String) {
        if (!canPostNotifications()) return
        ensureChannels()
        notifySafely(DeterministicNotificationId.SERVICE_NOTIFICATION_ID, buildRelayStatusNotification(statusText))
    }

    fun buildRelayStatusNotification(statusText: String): Notification {
        ensureChannels()
        return NotificationCompat.Builder(appContext, NotificationChannels.RELAY_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(appName())
            .setContentText(statusText.trim().ifEmpty { localizedString(R.string.notif_relay_running_default) })
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityIntent())
            .addAction(
                android.R.drawable.ic_media_pause,
                localizedString(R.string.notif_action_stop),
                stopServiceIntent(),
            )
            .build()
    }

    override fun postConnectionFailureAlert(attempts: Int, detail: String?) {
        if (!canPostNotifications()) return
        ensureChannels()
        val body = detail?.trim()?.takeIf(String::isNotEmpty)?.let {
            localizedString(R.string.notif_connection_failed_body_detail, attempts, it)
        } ?: localizedString(R.string.notif_connection_failed_body, attempts)
        val notification = NotificationCompat.Builder(appContext, NotificationChannels.RELAY_STATUS)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentTitle(localizedString(R.string.notif_connection_failed_title))
            .setContentText(body)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(false)
            .setAutoCancel(true)
            .setContentIntent(mainActivityIntent("DIAGNOSTICS", CONNECTION_ALERT_NOTIFICATION_ID))
            .build()
        notifySafely(CONNECTION_ALERT_NOTIFICATION_ID, notification)
    }

    override fun dismissConnectionFailureAlert() {
        try {
            NotificationManagerCompat.from(appContext).cancel(CONNECTION_ALERT_NOTIFICATION_ID)
        } catch (_: SecurityException) {
            // Notification permission may have changed since the alert was posted.
        }
    }

    private fun mailContentIntent(entry: NotificationOutboxEntry, mailKey: String?): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            entry.notificationId,
            Intent(appContext, MainActivity::class.java)
                .putExtra(EXTRA_MAIL_EVENT_ID, entry.eventId)
                .apply { mailKey?.let { putExtra(EXTRA_MAIL_KEY, it) } }
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun mainActivityIntent(
        initialTab: String? = null,
        requestCode: Int = DeterministicNotificationId.SERVICE_NOTIFICATION_ID,
    ): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            requestCode,
            Intent(appContext, MainActivity::class.java)
                .apply { initialTab?.let { putExtra(EXTRA_INITIAL_TAB, it) } }
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun calendarSummaryIntent(hasError: Boolean): PendingIntent = mainActivityIntent(
        initialTab = if (hasError) "DIAGNOSTICS" else "MEETINGS",
        requestCode = DeterministicNotificationId.CALENDAR_SYNC_NOTIFICATION_ID,
    )

    private fun localizedString(resourceId: Int, vararg args: Any): String =
        appContext.localizedFor(languageProvider()).getString(resourceId, *args)

    private fun stopServiceIntent(): PendingIntent {
        val serviceClassName = "${appContext.packageName}.sync.RelayForegroundService"
        val intent = Intent(ACTION_STOP_RELAY_SERVICE)
            .setClassName(appContext.packageName, serviceClassName)
        return PendingIntent.getService(
            appContext,
            STOP_SERVICE_REQUEST_CODE,
            intent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun canPostNotifications(): Boolean = try {
        if (
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            ContextCompat.checkSelfPermission(appContext, Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        ) {
            false
        } else {
            NotificationManagerCompat.from(appContext).areNotificationsEnabled()
        }
    } catch (_: SecurityException) {
        false
    }

    private fun notifySafely(notificationId: Int, notification: Notification): Boolean = try {
        NotificationManagerCompat.from(appContext).notify(notificationId, notification)
        true
    } catch (_: SecurityException) {
        false
    }

    private fun appName(): String = appContext.applicationInfo.loadLabel(appContext.packageManager).toString()

    companion object {
        const val EXTRA_MAIL_EVENT_ID = "extra_mail_event_id"
        const val EXTRA_MAIL_KEY = "extra_mail_key"
        const val EXTRA_INITIAL_TAB = "extra_initial_tab"
        const val ACTION_STOP_RELAY_SERVICE = "dev.j3pf.outlookbridge.action.STOP_RELAY_SERVICE"
        const val SERVICE_NOTIFICATION_ID = DeterministicNotificationId.SERVICE_NOTIFICATION_ID
        const val CONNECTION_ALERT_NOTIFICATION_ID = DeterministicNotificationId.CONNECTION_ALERT_NOTIFICATION_ID

        private const val STOP_SERVICE_REQUEST_CODE = SERVICE_NOTIFICATION_ID + 1
    }
}
