package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Build
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import java.util.Locale
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.CalendarMapping
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.ui.AppTab
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.components.BridgeAppHeader
import dev.j3pf.outlookbridge.ui.components.BridgeCard
import dev.j3pf.outlookbridge.ui.components.BridgeEmptyStateCard
import dev.j3pf.outlookbridge.ui.components.BridgePillButton
import dev.j3pf.outlookbridge.ui.components.BridgeStatusChip
import dev.j3pf.outlookbridge.ui.theme.insetBlock

@Composable
fun HomeDashboardScreen(
    state: MainUiState,
    onSelectTab: (AppTab) -> Unit,
    onOpenMail: (String) -> Unit,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val configured = state.relayUrlInput.isNotBlank() && state.hasSavedToken
    val recentMail = state.recentMail.take(4)
    val recentMeetings = state.syncedMeetings
        .asSequence()
        .filterNot(CalendarMapping::deleted)
        .sortedBy(CalendarMapping::startUtc)
        .take(3)
        .toList()

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(20.dp),
    ) {
        BridgeAppHeader(
            greeting = appStr(R.string.home_greeting),
            subtitle = appStr(R.string.home_subtitle),
            isRefreshing = state.isRefreshing,
            onRefreshNow = onRefreshNow,
            connectionState = state.diagnostics.connectionState,
        )

        if (configured) {
            SyncControlDeck(state = state, onRefreshNow = onRefreshNow)
        } else {
            BridgeEmptyStateCard(
                title = appStr(R.string.home_unconfigured_title),
                body = appStr(R.string.home_unconfigured_body),
                actionLabel = appStr(R.string.home_unconfigured_cta),
                onAction = { onSelectTab(AppTab.SETUP) },
                modifier = Modifier.fillMaxWidth(),
            )
        }

        if (configured || recentMail.isNotEmpty()) {
            RecentMailSection(
                state = state,
                mails = recentMail,
                onOpenMail = onOpenMail,
                onViewAll = { onSelectTab(AppTab.INBOX) },
            )
        }

        if (configured || recentMeetings.isNotEmpty()) {
            UpcomingMeetingsSection(
                state = state,
                meetings = recentMeetings,
                onSelectMeetings = { onSelectTab(AppTab.MEETINGS) },
            )
        }

        QuickAccessSection(
            onOpenSetup = { onSelectTab(AppTab.SETUP) },
            onOpenDiagnostics = { onSelectTab(AppTab.DIAGNOSTICS) },
        )
    }
}

@Composable
private fun SyncControlDeck(
    state: MainUiState,
    onRefreshNow: () -> Unit,
) {
    BridgeCard(modifier = Modifier.fillMaxWidth()) {
        Column(
            modifier = Modifier.padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        appStr(R.string.home_control_title),
                        style = MaterialTheme.typography.titleMedium,
                    )
                    Text(
                        appStr(R.string.home_control_subtitle),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                BridgeStatusChip(state.diagnostics.connectionState)
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DashboardMetric(
                    label = appStr(R.string.home_metric_unread),
                    value = state.recentMail.count { it.unread || it.isNew }.toString(),
                    modifier = Modifier.weight(1f),
                )
                DashboardMetric(
                    label = appStr(R.string.home_metric_meetings),
                    value = state.syncedMeetings.count { !it.deleted }.toString(),
                    modifier = Modifier.weight(1f),
                )
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
                    Text(
                        appStr(R.string.home_metric_last_sync),
                        style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.SemiBold),
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                    val lastSync = state.diagnostics.lastRestSyncAt?.let {
                        formatRelayTimestamp(it, state.treatRelayZAsLocalTime, state.preferredLanguage)
                    } ?: appStr(R.string.home_last_sync_never)
                    Text(
                        lastSync,
                        style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BridgePillButton(
                    text = appStr(if (state.isRefreshing) R.string.action_syncing else R.string.action_refresh),
                    onClick = onRefreshNow,
                    enabled = !state.isRefreshing,
                )
            }
        }
    }
}

@Composable
private fun DashboardMetric(
    label: String,
    value: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .padding(vertical = 3.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp),
    ) {
        Text(
            value,
            style = MaterialTheme.typography.headlineSmall.copy(
                fontWeight = FontWeight.Bold,
                fontFeatureSettings = "tnum",
            ),
            color = MaterialTheme.colorScheme.primary,
        )
        Text(
            label.uppercase(Locale.forLanguageTag("en")),
            style = MaterialTheme.typography.labelSmall.copy(
                fontWeight = FontWeight.SemiBold,
                letterSpacing = 0.8.sp,
            ),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun RecentMailSection(
    state: MainUiState,
    mails: List<MailMessage>,
    onOpenMail: (String) -> Unit,
    onViewAll: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading(
            title = appStr(R.string.home_recent_mail),
            summary = appStr(
                R.string.home_mail_summary,
                state.recentMail.size,
                state.recentMail.count { it.unread },
            ),
            actionLabel = appStr(R.string.home_view_all_mail),
            onAction = onViewAll,
        )
        if (mails.isEmpty()) {
            EmptyActivityCard(
                icon = Icons.Default.Email,
                text = appStr(R.string.home_mail_empty),
            )
        } else {
            mails.forEach { mail ->
                RecentMailCard(
                    mail = mail,
                    state = state,
                    onClick = { onOpenMail(mail.mailKey) },
                )
            }
        }
    }
}

@Composable
private fun RecentMailCard(
    mail: MailMessage,
    state: MainUiState,
    onClick: () -> Unit,
) {
    val unreadOrNew = mail.unread || mail.isNew
    val unreadDotColor = MaterialTheme.colorScheme.tertiary
    BridgeCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(6.dp),
        ) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                if (unreadOrNew) {
                    Canvas(Modifier.size(8.dp)) {
                        drawCircle(color = unreadDotColor)
                    }
                }
                Text(
                    mail.senderName.ifBlank { mail.senderEmailAddress },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.labelLarge.copy(
                        fontWeight = if (unreadOrNew) FontWeight.Bold else FontWeight.Medium,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                if (mail.unread && mail.isNew) {
                    Surface(
                        shape = CircleShape,
                        color = MaterialTheme.colorScheme.tertiaryContainer,
                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                    ) {
                        Text(
                            appStr(R.string.mail_badge_new),
                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                        )
                    }
                }
            }
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
                    modifier = Modifier.weight(1f),
                    style = MaterialTheme.typography.titleSmall.copy(
                        fontWeight = if (unreadOrNew) FontWeight.Bold else FontWeight.SemiBold,
                    ),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    formatRelayTimestamp(mail.receivedTime, state.treatRelayZAsLocalTime, state.preferredLanguage),
                    modifier = Modifier.padding(start = 10.dp),
                    style = MaterialTheme.typography.labelSmall.copy(fontFeatureSettings = "tnum"),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
private fun UpcomingMeetingsSection(
    state: MainUiState,
    meetings: List<CalendarMapping>,
    onSelectMeetings: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        SectionHeading(
            title = appStr(R.string.home_upcoming_meetings),
            summary = appStr(R.string.home_meeting_summary, state.syncedMeetings.count { !it.deleted }),
            actionLabel = appStr(R.string.home_view_all_meetings),
            onAction = onSelectMeetings,
        )
        val targetCalendar = state.diagnostics.selectedCalendarName
            ?: state.selectedCalendarId?.let { appStr(R.string.meetings_target_calendar_id, it) }
            ?: appStr(R.string.meetings_no_target_calendar)
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.insetBlock,
        ) {
            Text(
                appStr(R.string.home_target_calendar, targetCalendar),
                modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (meetings.isEmpty()) {
            EmptyActivityCard(
                icon = Icons.Default.CalendarMonth,
                text = appStr(R.string.home_meetings_empty),
            )
        } else {
            meetings.forEach { meeting ->
                MeetingCard(
                    meeting = meeting,
                    state = state,
                    onClick = onSelectMeetings,
                )
            }
        }
    }
}

@Composable
private fun MeetingCard(
    meeting: CalendarMapping,
    state: MainUiState,
    onClick: () -> Unit,
) {
    BridgeCard(
        modifier = Modifier.fillMaxWidth(),
        onClick = onClick,
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 16.dp, vertical = 13.dp),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                meeting.subject.ifBlank { meeting.calendarKey },
                style = MaterialTheme.typography.titleMedium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val start = formatRelayTimestamp(
                meeting.startUtc,
                state.treatRelayZAsLocalTime,
                state.preferredLanguage,
            )
            val end = formatRelayTimestamp(
                meeting.endUtc,
                state.treatRelayZAsLocalTime,
                state.preferredLanguage,
            )
            Text(
                "$start → $end",
                style = MaterialTheme.typography.bodySmall.copy(fontFeatureSettings = "tnum"),
                color = MaterialTheme.colorScheme.primary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            meeting.location?.takeIf(String::isNotBlank)?.let { location ->
                Text(
                    appStr(R.string.meetings_location, location),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }
}

@Composable
private fun SectionHeading(
    title: String,
    summary: String,
    actionLabel: String,
    onAction: () -> Unit,
) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(title, style = MaterialTheme.typography.titleLarge)
            Text(
                summary,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
        TextButton(onClick = onAction) {
            Text(actionLabel, maxLines = 1, softWrap = false)
        }
    }
}

@Composable
private fun EmptyActivityCard(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
) {
    BridgeCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 16.dp, vertical = 19.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(20.dp),
            )
            Text(
                text,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
        }
    }
}

@Composable
private fun QuickAccessSection(
    onOpenSetup: () -> Unit,
    onOpenDiagnostics: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
        Text(appStr(R.string.home_quick_access), style = MaterialTheme.typography.titleLarge)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            QuickAccessCard(
                title = appStr(R.string.tab_setup),
                detail = appStr(R.string.home_setup_detail),
                icon = Icons.Default.Settings,
                onClick = onOpenSetup,
                modifier = Modifier.weight(1f),
            )
            QuickAccessCard(
                title = appStr(R.string.tab_diagnostics),
                detail = appStr(R.string.home_diagnostics_detail),
                icon = Icons.Default.Build,
                onClick = onOpenDiagnostics,
                modifier = Modifier.weight(1f),
            )
        }
    }
}

@Composable
private fun QuickAccessCard(
    title: String,
    detail: String,
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    BridgeCard(modifier = modifier, onClick = onClick) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp),
        ) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = null,
                tint = MaterialTheme.colorScheme.secondary,
                modifier = Modifier.size(19.dp),
            )
            Text(
                title,
                style = MaterialTheme.typography.titleSmall.copy(fontWeight = FontWeight.Bold),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                detail,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
