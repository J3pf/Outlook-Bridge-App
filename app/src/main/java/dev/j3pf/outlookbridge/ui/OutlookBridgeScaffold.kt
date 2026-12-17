package dev.j3pf.outlookbridge.ui

import android.content.Context
import androidx.annotation.StringRes
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Home
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.Badge
import androidx.compose.material3.BadgedBox
import androidx.compose.material3.Icon
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.NavigationBarItemDefaults
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.domain.model.CalendarTarget
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.i18n.localizedFor
import dev.j3pf.outlookbridge.ui.screens.DiagnosticsScreen
import dev.j3pf.outlookbridge.ui.screens.HomeDashboardScreen
import dev.j3pf.outlookbridge.ui.screens.MailInboxScreen
import dev.j3pf.outlookbridge.ui.screens.MeetingsScreen
import dev.j3pf.outlookbridge.ui.screens.SetupScreen
import dev.j3pf.outlookbridge.ui.theme.elevatedDeck
import dev.j3pf.outlookbridge.ui.theme.hairline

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
            containerColor = androidx.compose.material3.MaterialTheme.colorScheme.background,
            bottomBar = {
                Column {
                    Box(
                        Modifier
                            .fillMaxWidth()
                            .height(1.dp)
                            .background(androidx.compose.material3.MaterialTheme.colorScheme.hairline),
                    )
                    NavigationBar(
                        containerColor = androidx.compose.material3.MaterialTheme.colorScheme.elevatedDeck,
                        tonalElevation = 0.dp,
                    ) {
                        val unreadOrNewCount = state.recentMail.count { it.unread || it.isNew }
                        AppTab.entries.forEach { tab ->
                            val icon = when (tab) {
                                AppTab.HOME -> Icons.Default.Home
                                AppTab.INBOX -> Icons.Default.Email
                                AppTab.MEETINGS -> Icons.Default.CalendarMonth
                                AppTab.DIAGNOSTICS -> Icons.Default.Build
                                AppTab.SETUP -> Icons.Default.Settings
                            }
                            val selected = state.selectedTab == tab
                            NavigationBarItem(
                                selected = selected,
                                onClick = { onSelectTab(tab) },
                                icon = {
                                    BadgedBox(
                                        badge = {
                                            if (tab == AppTab.INBOX && unreadOrNewCount > 0) {
                                                Badge(
                                                    containerColor = androidx.compose.material3.MaterialTheme.colorScheme.tertiary,
                                                    contentColor = androidx.compose.material3.MaterialTheme.colorScheme.onTertiary,
                                                ) {
                                                    Text(if (unreadOrNewCount > 99) "99+" else unreadOrNewCount.toString())
                                                }
                                            }
                                        },
                                    ) {
                                        Icon(icon, contentDescription = appStr(tab.labelRes))
                                    }
                                },
                                label = {
                                    Text(
                                        appStr(tab.labelRes),
                                        fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                                        maxLines = 1,
                                    )
                                },
                                colors = NavigationBarItemDefaults.colors(
                                    indicatorColor = androidx.compose.material3.MaterialTheme.colorScheme.primaryContainer,
                                    selectedIconColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                                    selectedTextColor = androidx.compose.material3.MaterialTheme.colorScheme.primary,
                                    unselectedIconColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                    unselectedTextColor = androidx.compose.material3.MaterialTheme.colorScheme.onSurfaceVariant,
                                ),
                            )
                        }
                    }
                }
            },
        ) { padding ->
            val contentModifier = Modifier.padding(padding)
            when (state.selectedTab) {
                AppTab.HOME -> HomeDashboardScreen(
                    state = state,
                    onSelectTab = onSelectTab,
                    onOpenMail = onOpenMail,
                    onRefreshNow = onRefreshNow,
                    modifier = contentModifier,
                )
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
