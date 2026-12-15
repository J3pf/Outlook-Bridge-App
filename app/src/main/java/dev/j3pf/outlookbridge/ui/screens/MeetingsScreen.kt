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
import dev.j3pf.outlookbridge.ui.MainUiState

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
            Text("Synced Meetings", style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(onClick = onRefreshNow, enabled = !state.isRefreshing) {
                Text(if (state.isRefreshing) "Syncing..." else "Refresh")
            }
        }

        val targetText = state.diagnostics.selectedCalendarName
            ?: state.selectedCalendarId?.let { "Calendar ID $it" }
            ?: "No target calendar selected"
        Text("Target calendar: $targetText", style = MaterialTheme.typography.bodySmall)

        if (state.syncedMeetings.isEmpty()) {
            Text("No synced meetings stored locally.", style = MaterialTheme.typography.bodyMedium)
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
                            Text(
                                "${meeting.startUtc} → ${meeting.endUtc}",
                                style = MaterialTheme.typography.bodySmall,
                            )
                            meeting.location?.takeIf { it.isNotBlank() }?.let { loc ->
                                Text("Location: $loc", style = MaterialTheme.typography.bodySmall)
                            }
                            Text(
                                "Android Event ID: ${meeting.androidEventId ?: "Pending"} • Updated seq: ${meeting.updatedSeq}",
                                style = MaterialTheme.typography.labelSmall,
                            )
                        }
                    }
                }
            }
        }
    }
}
