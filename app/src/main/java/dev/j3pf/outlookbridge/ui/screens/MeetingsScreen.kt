package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CalendarMonth
import androidx.compose.material.icons.filled.Place
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.components.BridgeAppHeader
import dev.j3pf.outlookbridge.ui.components.BridgeEmptyStateCard
import dev.j3pf.outlookbridge.ui.components.BridgeSurfaceCard
import dev.j3pf.outlookbridge.ui.theme.BridgeTokens
import dev.j3pf.outlookbridge.ui.theme.hairline
import dev.j3pf.outlookbridge.ui.theme.insetBlock

@Composable
fun MeetingsScreen(
    state: MainUiState,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BridgeAppHeader(
            greeting = appStr(R.string.meetings_title),
            subtitle = appStr(R.string.meetings_subtitle),
            isRefreshing = state.isRefreshing,
            onRefreshNow = onRefreshNow,
            connectionState = state.diagnostics.connectionState,
            compact = true,
        )

        val targetText = state.diagnostics.selectedCalendarName
            ?: state.selectedCalendarId?.let { appStr(R.string.meetings_target_calendar_id, it) }
            ?: appStr(R.string.meetings_no_target_calendar)
        Surface(
            shape = CircleShape,
            color = MaterialTheme.colorScheme.insetBlock,
            border = BorderStroke(BridgeTokens.hairlineWidth, MaterialTheme.colorScheme.hairline),
        ) {
            Row(
                modifier = Modifier.padding(horizontal = 13.dp, vertical = 8.dp),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Default.CalendarMonth,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.secondary,
                    modifier = Modifier.size(16.dp),
                )
                Text(
                    appStr(R.string.meetings_target_calendar, targetText),
                    style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Medium),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (state.syncedMeetings.isEmpty()) {
            BridgeEmptyStateCard(
                title = appStr(R.string.meetings_empty),
                body = appStr(R.string.home_meetings_empty),
                actionLabel = appStr(R.string.action_refresh),
                onAction = onRefreshNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("meetings-empty-state"),
                icon = Icons.Default.CalendarMonth,
            )
        } else {
            LazyColumn(
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                items(state.syncedMeetings, key = { it.calendarKey }) { meeting ->
                    BridgeSurfaceCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("meeting-card-${meeting.calendarKey}"),
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 16.dp, vertical = 15.dp),
                            verticalArrangement = Arrangement.spacedBy(9.dp),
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
                            Surface(
                                shape = RoundedCornerShape(10.dp),
                                color = MaterialTheme.colorScheme.primaryContainer,
                            ) {
                                Text(
                                    "$start → $end",
                                    modifier = Modifier.padding(horizontal = 11.dp, vertical = 8.dp),
                                    style = MaterialTheme.typography.labelMedium.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            meeting.location?.takeIf { it.isNotBlank() }?.let { location ->
                                Row(
                                    horizontalArrangement = Arrangement.spacedBy(7.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                ) {
                                    Icon(
                                        imageVector = Icons.Default.Place,
                                        contentDescription = null,
                                        tint = MaterialTheme.colorScheme.secondary,
                                        modifier = Modifier.size(16.dp),
                                    )
                                    Text(
                                        appStr(R.string.meetings_location, location),
                                        style = MaterialTheme.typography.bodySmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                            Text(
                                appStr(
                                    R.string.meetings_event_meta,
                                    meeting.androidEventId?.toString() ?: appStr(R.string.meetings_pending_id),
                                    meeting.updatedSeq,
                                ),
                                style = MaterialTheme.typography.labelSmall.copy(
                                    fontFamily = FontFamily.Monospace,
                                    fontFeatureSettings = "tnum",
                                ),
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                    }
                }
            }
        }
    }
}
