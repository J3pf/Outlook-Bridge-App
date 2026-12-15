package dev.j3pf.outlookbridge.sync

import android.content.BroadcastReceiver
import android.content.Context
import android.content.Intent
import dev.j3pf.outlookbridge.OutlookBridgeApp
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch

class BootReceiver : BroadcastReceiver() {
    override fun onReceive(context: Context, intent: Intent?) {
        val action = intent?.action ?: return
        if (action != Intent.ACTION_BOOT_COMPLETED && action != Intent.ACTION_MY_PACKAGE_REPLACED) {
            return
        }
        val app = context.applicationContext as? OutlookBridgeApp ?: return
        val pendingResult = goAsync()
        CoroutineScope(SupervisorJob() + Dispatchers.IO).launch {
            try {
                val settings = app.container.settingsStore.getSettings()
                if (settings.backgroundServiceEnabled) {
                    // Always ensure allowed periodic WorkManager fallback; do not crash if OS restricts FGS on boot.
                    SyncFallbackWorker.ensureScheduled(context.applicationContext)
                    try {
                        RelayForegroundService.start(context.applicationContext)
                    } catch (_: RuntimeException) {
                        // Modern Android background-start restrictions may forbid FGS from boot.
                    }
                }
            } finally {
                pendingResult.finish()
            }
        }
    }
}
