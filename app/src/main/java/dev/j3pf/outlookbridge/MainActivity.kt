package dev.j3pf.outlookbridge

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import dev.j3pf.outlookbridge.sync.RelayForegroundService
import dev.j3pf.outlookbridge.sync.SyncFallbackWorker
import dev.j3pf.outlookbridge.ui.OutlookBridgeRootContent
import dev.j3pf.outlookbridge.ui.OutlookBridgeViewModel
import dev.j3pf.outlookbridge.ui.ServiceController
import dev.j3pf.outlookbridge.ui.theme.OutlookBridgeTheme

class MainActivity : ComponentActivity() {

    private val viewModel: OutlookBridgeViewModel by viewModels {
        val container = (application as OutlookBridgeApp).container
        OutlookBridgeViewModel.Factory(
            syncCoordinator = container.syncCoordinator,
            localEventStore = container.localEventStore,
            settingsStore = container.settingsStore,
            tokenStore = container.tokenStore,
            calendarSyncAdapter = container.calendarSyncAdapter,
            serviceController = object : ServiceController {
                override fun startService() {
                    SyncFallbackWorker.ensureScheduled(applicationContext)
                    RelayForegroundService.start(applicationContext)
                }

                override fun stopService() {
                    SyncFallbackWorker.cancel(applicationContext)
                    RelayForegroundService.stop(applicationContext)
                }
            },
            initialPermissions = readPermissionStatus(),
        )
    }

    private val requestNotificationLauncher = registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        viewModel.onPermissionsUpdated(readPermissionStatus())
    }

    private val requestCalendarLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        viewModel.onPermissionsUpdated(readPermissionStatus())
        if (readPermissionStatus().let { it.readCalendarGranted && it.writeCalendarGranted }) {
            viewModel.ensureOrCreateDedicatedCalendar()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        handleNotificationIntent(intent)

        setContent {
            val state by viewModel.uiState.collectAsStateWithLifecycle()
            OutlookBridgeTheme {
                OutlookBridgeRootContent(
                    state = state,
                    onSelectTab = viewModel::selectTab,
                    onRelayUrlChanged = viewModel::onRelayUrlChanged,
                    onTokenInputChanged = viewModel::onTokenInputChanged,
                    onSaveConnectionConfig = viewModel::saveConnectionConfig,
                    onTestReachability = viewModel::testReachability,
                    onValidateToken = viewModel::validateToken,
                    onToggleBackgroundService = viewModel::toggleBackgroundService,
                    onToggleMailNotifications = viewModel::toggleMailNotifications,
                    onToggleCalendarSync = viewModel::toggleCalendarSync,
                    onToggleHideLockScreenPreview = viewModel::toggleHideLockScreenPreview,
                    onRefreshCalendars = viewModel::loadWritableCalendars,
                    onSelectCalendar = viewModel::selectCalendar,
                    onRequestNotificationPermission = ::requestNotificationPermissionIfNeeded,
                    onRequestCalendarPermissions = ::requestCalendarPermissions,
                    onOpenMail = viewModel::openMailDetail,
                    onCloseMailDetail = viewModel::closeMailDetail,
                    onRefreshNow = viewModel::refreshNow,
                )
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleNotificationIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        viewModel.onPermissionsUpdated(readPermissionStatus())
    }

    private fun handleNotificationIntent(intent: Intent?) {
        val mailEventId = intent?.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID)
        if (!mailEventId.isNullOrBlank()) {
            intent.removeExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID)
            viewModel.openMailDetail(mailEventId)
        }
    }

    private fun requestNotificationPermissionIfNeeded() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            requestNotificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
        } else {
            viewModel.onPermissionsUpdated(readPermissionStatus())
        }
    }

    private fun requestCalendarPermissions() {
        requestCalendarLauncher.launch(
            arrayOf(
                Manifest.permission.READ_CALENDAR,
                Manifest.permission.WRITE_CALENDAR,
            ),
        )
    }

    private fun readPermissionStatus(): PermissionStatus {
        val notificationsGranted = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS) ==
                PackageManager.PERMISSION_GRANTED
        } else {
            true
        }
        val readCal = ContextCompat.checkSelfPermission(this, Manifest.permission.READ_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        val writeCal = ContextCompat.checkSelfPermission(this, Manifest.permission.WRITE_CALENDAR) ==
            PackageManager.PERMISSION_GRANTED
        return PermissionStatus(
            notificationsGranted = notificationsGranted,
            readCalendarGranted = readCal,
            writeCalendarGranted = writeCal,
        )
    }
}
