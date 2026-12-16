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
import androidx.lifecycle.lifecycleScope
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import dev.j3pf.outlookbridge.sync.RelayForegroundService
import dev.j3pf.outlookbridge.sync.SyncFallbackWorker
import dev.j3pf.outlookbridge.ui.AppTab
import dev.j3pf.outlookbridge.ui.OutlookBridgeRootContent
import dev.j3pf.outlookbridge.ui.OutlookBridgeViewModel
import dev.j3pf.outlookbridge.ui.ServiceController
import dev.j3pf.outlookbridge.ui.theme.OutlookBridgeTheme
import kotlinx.coroutines.launch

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
                    RelayForegroundService.stop(applicationContext)
                }

                override fun ensurePeriodicSync() {
                    SyncFallbackWorker.ensureScheduled(applicationContext)
                }
            },
            initialPermissions = readPermissionStatus(),
            appContext = applicationContext,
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
        val container = (application as OutlookBridgeApp).container
        lifecycleScope.launch {
            if (container.settingsStore.getSettings().relayBaseUrl.isNotBlank()) {
                SyncFallbackWorker.ensureScheduled(applicationContext)
            }
        }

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
                    onToggleTreatRelayZAsLocalTime = viewModel::toggleTreatRelayZAsLocalTime,
                    onRefreshCalendars = viewModel::loadWritableCalendars,
                    onSelectCalendar = viewModel::selectCalendar,
                    onSelectLanguage = viewModel::selectLanguage,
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

    override fun onStart() {
        super.onStart()
        (application as OutlookBridgeApp).container.syncCoordinator.onAppForeground()
    }

    override fun onStop() {
        (application as OutlookBridgeApp).container.syncCoordinator.onAppBackground()
        super.onStop()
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

        val tabName = intent?.getStringExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB)
        if (!tabName.isNullOrBlank()) {
            intent.removeExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB)
            AppTab.entries.firstOrNull { it.name == tabName }?.let(viewModel::selectTab)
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
