package dev.j3pf.outlookbridge

import android.Manifest
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.compose.setContent
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.runtime.getValue
import androidx.core.content.ContextCompat
import androidx.core.content.FileProvider
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.PermissionStatus
import dev.j3pf.outlookbridge.notifications.AndroidNotificationDispatcher
import dev.j3pf.outlookbridge.sync.RelayForegroundService
import dev.j3pf.outlookbridge.sync.SyncFallbackWorker
import dev.j3pf.outlookbridge.ui.AppTab
import dev.j3pf.outlookbridge.ui.OutlookBridgeRootContent
import dev.j3pf.outlookbridge.ui.OutlookBridgeViewModel
import dev.j3pf.outlookbridge.ui.ServiceController
import dev.j3pf.outlookbridge.ui.theme.OutlookBridgeTheme
import dev.j3pf.outlookbridge.i18n.localizedFor
import kotlinx.coroutines.flow.collect
import kotlinx.coroutines.launch
import java.io.File

internal fun launchAttachmentViewer(
    context: Context,
    file: File,
    mimeType: String,
    uriForFile: (Context, File) -> android.net.Uri = { providerContext, attachmentFile ->
        FileProvider.getUriForFile(
            providerContext,
            "${providerContext.packageName}.fileprovider",
            attachmentFile,
        )
    },
    startViewer: (Intent) -> Unit,
    onUnavailable: () -> Unit,
): Boolean {
    return try {
        if (!file.isFile) {
            onUnavailable()
            false
        } else {
            val uri = uriForFile(context, file)
            startViewer(
                Intent(Intent.ACTION_VIEW)
                    .setDataAndType(uri, mimeType.ifBlank { "*/*" })
                    .addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION),
            )
            true
        }
    } catch (_: ActivityNotFoundException) {
        onUnavailable()
        false
    } catch (_: java.io.FileNotFoundException) {
        onUnavailable()
        false
    } catch (_: IllegalArgumentException) {
        onUnavailable()
        false
    } catch (_: SecurityException) {
        onUnavailable()
        false
    }
}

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
            attachmentDownloadManager = container.attachmentDownloadManager,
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
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                viewModel.attachmentOpenEvents.collect(::openAttachment)
            }
        }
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
                    onAttachmentClick = viewModel::onAttachmentClick,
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
        val mailKey = intent?.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_KEY)
        val mailEventId = intent?.getStringExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID)
        val targetMail = mailKey?.takeIf(String::isNotBlank) ?: mailEventId
        if (!targetMail.isNullOrBlank()) {
            intent?.removeExtra(AndroidNotificationDispatcher.EXTRA_MAIL_KEY)
            intent?.removeExtra(AndroidNotificationDispatcher.EXTRA_MAIL_EVENT_ID)
            viewModel.openMailDetail(targetMail)
        }

        val tabName = intent?.getStringExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB)
        if (!tabName.isNullOrBlank()) {
            intent.removeExtra(AndroidNotificationDispatcher.EXTRA_INITIAL_TAB)
            AppTab.entries.firstOrNull { it.name == tabName }?.let(viewModel::selectTab)
        }
    }

    private fun openAttachment(event: dev.j3pf.outlookbridge.ui.AttachmentOpenEvent) {
        launchAttachmentViewer(
            context = this,
            file = event.file,
            mimeType = event.contentType,
            startViewer = ::startActivity,
            onUnavailable = ::showAttachmentOpenError,
        )
    }

    private fun showAttachmentOpenError() {
        viewModel.reportAttachmentOpenError()
        val localizedContext = localizedFor(viewModel.uiState.value.preferredLanguage)
        Toast.makeText(
            localizedContext,
            localizedContext.getString(R.string.attachment_open_failed),
            Toast.LENGTH_LONG,
        ).show()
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
