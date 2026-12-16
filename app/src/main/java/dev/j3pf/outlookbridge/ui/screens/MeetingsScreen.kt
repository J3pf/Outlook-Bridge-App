package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr

@Composable
fun MeetingsScreen(
    state: MainUiState,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                appStr(R.string.meetings_title),
                style = MaterialTheme.typography.headlineSmall,
                modifier = Modifier.weight(1f).padding(end = 8.dp),
            )
            OutlinedButton(onClick = onRefreshNow, enabled = !state.isRefreshing) {
                Text(
                    appStr(if (state.isRefreshing) R.string.action_syncing else R.string.action_refresh),
                    maxLines = 1,
                    softWrap = false,
                )
            }
        }

        val targetText = state.diagnostics.selectedCalendarName
            ?: state.selectedCalendarId?.let { appStr(R.string.meetings_target_calendar_id, it) }
            ?: appStr(R.string.meetings_no_target_calendar)
        Text(appStr(R.string.meetings_target_calendar, targetText), style = MaterialTheme.typography.bodySmall)

        if (state.syncedMeetings.isEmpty()) {
            Text(appStr(R.string.meetings_empty), style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.syncedMeetings, key = { it.calendarKey }) { meeting ->
                    Card(modifier = Modifier.fillMaxWidth()) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                meeting.subject.ifBlank { meeting.calendarKey },
                                style = MaterialTheme.typography.titleMedium,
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
                            Text("$start → $end", style = MaterialTheme.typography.bodySmall)
                            meeting.location?.takeIf { it.isNotBlank() }?.let { loc ->
                                Text(appStr(R.string.meetings_location, loc), style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                appStr(
                                    R.string.meetings_event_meta,
                                    meeting.androidEventId?.toString() ?: appStr(R.string.meetings_pending_id),
                                    meeting.updatedSeq,
                                ),
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
