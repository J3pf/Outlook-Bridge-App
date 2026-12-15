package dev.j3pf.outlookbridge.ui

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
import androidx.compose.ui.Modifier
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.ui.screens.DiagnosticsScreen
import dev.j3pf.outlookbridge.ui.screens.MailInboxScreen
import dev.j3pf.outlookbridge.ui.screens.MeetingsScreen
import dev.j3pf.outlookbridge.ui.screens.SetupScreen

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
    onRefreshCalendars: () -> Unit,
    onSelectCalendar: (CalendarTarget) -> Unit,
    onRequestNotificationPermission: () -> Unit,
    onRequestCalendarPermissions: () -> Unit,
    onOpenMail: (String) -> Unit,
    onCloseMailDetail: () -> Unit,
    onRefreshNow: () -> Unit,
) {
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
                        icon = { Icon(icon, contentDescription = tab.label) },
                        label = { Text(tab.label) },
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
                onRefreshCalendars = onRefreshCalendars,
                onSelectCalendar = onSelectCalendar,
                onRequestNotificationPermission = onRequestNotificationPermission,
                onRequestCalendarPermissions = onRequestCalendarPermissions,
                modifier = contentModifier,
            )
            AppTab.INBOX -> MailInboxScreen(
                state = state,
                onOpenMail = onOpenMail,
                onCloseMailDetail = onCloseMailDetail,
                onRefreshNow = onRefreshNow,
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
