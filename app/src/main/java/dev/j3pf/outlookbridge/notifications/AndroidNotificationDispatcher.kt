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
import dev.j3pf.outlookbridge.domain.model.NotificationOutboxEntry
import dev.j3pf.outlookbridge.domain.ports.NotificationDispatcher
import dev.j3pf.outlookbridge.domain.rules.DeterministicNotificationId

class AndroidNotificationDispatcher(
    context: Context,
    private val mailAlertsImportance: Int = NotificationManager.IMPORTANCE_DEFAULT,
) : NotificationDispatcher {
    private val appContext = context.applicationContext ?: context

    override fun ensureChannels() {
        NotificationChannels.ensureCreated(appContext, mailAlertsImportance)
    }

    override fun postMailNotification(
        entry: NotificationOutboxEntry,
        hidePreviewOnLockScreen: Boolean,
    ): Boolean {
        if (!canPostNotifications()) return false
        ensureChannels()

        val title = entry.senderDisplay.trim().ifEmpty { "New mail" }
        val content = listOf(entry.subject.trim(), entry.bodyPreview.trim())
            .filter(String::isNotEmpty)
            .joinToString(separator = "\n")
            .ifEmpty { "Open Outlook Bridge to view this message." }
        val bigText = entry.body.takeIf { it.isNotBlank() } ?: entry.bodyPreview
        val builder = NotificationCompat.Builder(appContext, NotificationChannels.MAIL_ALERTS)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(content)
            .setStyle(NotificationCompat.BigTextStyle().bigText(bigText))
            .setCategory(NotificationCompat.CATEGORY_MESSAGE)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mailContentIntent(entry))

        if (hidePreviewOnLockScreen) {
            val publicVersion = NotificationCompat.Builder(appContext, NotificationChannels.MAIL_ALERTS)
                .setSmallIcon(android.R.drawable.ic_dialog_email)
                .setContentTitle("New mail")
                .setContentText("1 new message · ${appName()}")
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

    override fun postCalendarSyncSummary(
        updatedCount: Int,
        deletedCount: Int,
        errorMessage: String?,
    ) {
        if (!canPostNotifications()) return
        ensureChannels()
        val error = errorMessage?.trim()?.takeIf(String::isNotEmpty)
        val title = if (error == null) "Calendar sync complete" else "Calendar sync needs attention"
        val text = error ?: "$updatedCount updated, $deletedCount deleted"
        val notification = NotificationCompat.Builder(appContext, NotificationChannels.CALENDAR_SYNC)
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(title)
            .setContentText(text)
            .setCategory(NotificationCompat.CATEGORY_STATUS)
            .setPriority(NotificationCompat.PRIORITY_DEFAULT)
            .setAutoCancel(true)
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
            .setSmallIcon(android.R.drawable.ic_dialog_email)
            .setContentTitle(appName())
            .setContentText(statusText.trim().ifEmpty { "Relay service is running" })
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(mainActivityIntent())
            .addAction(
                android.R.drawable.ic_media_pause,
                "Stop",
                stopServiceIntent(),
            )
            .build()
    }

    private fun mailContentIntent(entry: NotificationOutboxEntry): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            entry.notificationId,
            Intent(appContext, MainActivity::class.java)
                .putExtra(EXTRA_MAIL_EVENT_ID, entry.eventId)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

    private fun mainActivityIntent(): PendingIntent =
        PendingIntent.getActivity(
            appContext,
            DeterministicNotificationId.SERVICE_NOTIFICATION_ID,
            Intent(appContext, MainActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP or Intent.FLAG_ACTIVITY_SINGLE_TOP),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )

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
        const val ACTION_STOP_RELAY_SERVICE = "dev.j3pf.outlookbridge.action.STOP_RELAY_SERVICE"
        const val SERVICE_NOTIFICATION_ID = DeterministicNotificationId.SERVICE_NOTIFICATION_ID

        private const val STOP_SERVICE_REQUEST_CODE = SERVICE_NOTIFICATION_ID + 1
    }
}
