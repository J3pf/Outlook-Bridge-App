package dev.j3pf.outlookbridge.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.i18n.localizedFor
import dev.j3pf.outlookbridge.ui.screens.DiagnosticsScreen
import dev.j3pf.outlookbridge.ui.screens.MailInboxScreen
import dev.j3pf.outlookbridge.ui.screens.MeetingsScreen
import dev.j3pf.outlookbridge.ui.screens.SetupScreen

val LocalAppContext = staticCompositionLocalOf<Context> {
    error("LocalAppContext must be provided by OutlookBridgeRootContent")
}

@Composable
fun appStr(@StringRes resId: Int, vararg args: Any): String =
    LocalAppContext.current.getString(resId, *args)

@Composable
fun OutlookBridgeRootContent(
    state: MainUiState,
    onSelectTab: (AppTab) -> Unit,
    onRelayUrlChanged: (String) -> Unit,
    onTokenInputChanged: (String) -> Unit,
    onSaveConnectionConfig: () -> Unit,
    onTestReachability: () -> Unit,
    onValidateToken: () -> Unit,
    onToggleBackgroundService: (Boolean) -> Unit,
    onToggleMailNotifications: (Boolean) -> Unit,
    onToggleCalendarSync: (Boolean) -> Unit,
    onToggleHideLockScreenPreview: (Boolean) -> Unit,
    onToggleTreatRelayZAsLocalTime: (Boolean) -> Unit,
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (CalendarTarget) -> Unit,
    onSelectLanguage: (String) -> Unit = {},
    onRequestNotificationPermission: () -> Unit,
    onRequestCalendarPermissions: () -> Unit,
    onOpenMail: (String) -> Unit,
    onCloseMailDetail: () -> Unit,
    onRefreshNow: () -> Unit,
    onAttachmentClick: (String, MailAttachment) -> Unit = { _, _ -> },
) {
    val localizedContext = LocalContext.current.localizedFor(state.preferredLanguage)
    CompositionLocalProvider(LocalAppContext provides localizedContext) {
        Scaffold(
            bottomBar = {
                NavigationBar {
                    AppTab.entries.forEach { tab ->
                        val icon = when (tab) {
                            AppTab.SETUP -> Icons.Default.Settings
                            AppTab.INBOX -> Icons.Default.Email
                            AppTab.MEETINGS -> Icons.Default.CalendarMonth
                            AppTab.DIAGNOSTICS -> Icons.Default.Build
                        }
                        NavigationBarItem(
                            selected = state.selectedTab == tab,
                            onClick = { onSelectTab(tab) },
                            icon = { Icon(icon, contentDescription = appStr(tab.labelRes)) },
                            label = { Text(appStr(tab.labelRes)) },
                        )
                    }
                }
            },
        ) { padding ->
            val contentModifier = Modifier.padding(padding)
            when (state.selectedTab) {
                AppTab.SETUP -> SetupScreen(
                    state = state,
                    onRelayUrlChanged = onRelayUrlChanged,
                    onTokenInputChanged = onTokenInputChanged,
                    onSaveConnectionConfig = onSaveConnectionConfig,
                    onTestReachability = onTestReachability,
                    onValidateToken = onValidateToken,
                    onToggleBackgroundService = onToggleBackgroundService,
                    onToggleMailNotifications = onToggleMailNotifications,
                    onToggleCalendarSync = onToggleCalendarSync,
                    onToggleHideLockScreenPreview = onToggleHideLockScreenPreview,
                    onToggleTreatRelayZAsLocalTime = onToggleTreatRelayZAsLocalTime,
                    onRefreshCalendars = onRefreshCalendars,
                    onSelectCalendar = onSelectCalendar,
                    onSelectLanguage = onSelectLanguage,
                    onRequestNotificationPermission = onRequestNotificationPermission,
                    onRequestCalendarPermissions = onRequestCalendarPermissions,
                    modifier = contentModifier,
                )
                AppTab.INBOX -> MailInboxScreen(
                    state = state,
                    onOpenMail = onOpenMail,
                    onCloseMailDetail = onCloseMailDetail,
                    onRefreshNow = onRefreshNow,
                    onAttachmentClick = onAttachmentClick,
                    modifier = contentModifier,
                )
                AppTab.MEETINGS -> MeetingsScreen(
                    state = state,
                    onRefreshNow = onRefreshNow,
                    modifier = contentModifier,
                )
                AppTab.DIAGNOSTICS -> DiagnosticsScreen(
                    state = state,
                    modifier = contentModifier,
                )
            }
        }
    }
}
