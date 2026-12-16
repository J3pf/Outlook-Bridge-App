package dev.j3pf.outlookbridge.sync

import android.app.Service
import android.content.Context
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.ServiceCompat
import androidx.core.content.ContextCompat
import dev.j3pf.outlookbridge.OutlookBridgeApp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.i18n.AppLocale
import dev.j3pf.outlookbridge.i18n.localizedFor
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.launch

class RelayForegroundService : Service() {

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var connectivityMonitor: ConnectivityMonitor? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        val container = (application as OutlookBridgeApp).container
        val dispatcher = container.notificationDispatcher
        dispatcher.ensureChannels()

        if (intent?.action == AndroidNotificationDispatcher.ACTION_STOP_RELAY_SERVICE) {
            serviceScope.launch {
                container.settingsStore.updateBackgroundServiceEnabled(false)
                container.syncCoordinator.stopRealtimeSync()
                container.syncCoordinator.setServiceRunning(false)
                if (container.settingsStore.getSettings().relayBaseUrl.isNotBlank()) {
                    SyncFallbackWorker.ensureScheduled(applicationContext)
                } else {
                    SyncFallbackWorker.cancel(applicationContext)
                }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
            }
            return START_NOT_STICKY
        }

        val activeText = applicationContext.localizedFor(AppLocale.SPANISH).getString(R.string.notif_relay_active)
        val notification = dispatcher.buildRelayStatusNotification(activeText)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.UPSIDE_DOWN_CAKE) {
            ServiceCompat.startForeground(
                this,
                AndroidNotificationDispatcher.SERVICE_NOTIFICATION_ID,
                notification,
                ServiceInfo.FOREGROUND_SERVICE_TYPE_REMOTE_MESSAGING,
            )
        } else {
            startForeground(AndroidNotificationDispatcher.SERVICE_NOTIFICATION_ID, notification)
        }

        container.syncCoordinator.setServiceRunning(true)
        if (connectivityMonitor == null) {
            connectivityMonitor = ConnectivityMonitor(applicationContext) {
                container.syncCoordinator.onNetworkAvailable()
            }.also { it.register() }
        }

        serviceScope.launch {
            container.settingsStore.updateBackgroundServiceEnabled(true)
            SyncFallbackWorker.ensureScheduled(applicationContext)
            container.syncCoordinator.startRealtimeSync()
        }
        return START_STICKY
    }

    override fun onDestroy() {
        connectivityMonitor?.unregister()
        connectivityMonitor = null
        (application as? OutlookBridgeApp)?.container?.syncCoordinator?.let {
            it.stopRealtimeSync()
            it.setServiceRunning(false)
        }
        serviceScope.cancel()
        super.onDestroy()
    }

    companion object {
        fun start(context: Context) {
            val intent = Intent(context, RelayForegroundService::class.java)
            ContextCompat.startForegroundService(context, intent)
        }

        fun stop(context: Context) {
            val intent = Intent(context, RelayForegroundService::class.java)
                .setAction(AndroidNotificationDispatcher.ACTION_STOP_RELAY_SERVICE)
            context.startService(intent)
        }
    }
}
