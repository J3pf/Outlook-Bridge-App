package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.ui.MainUiState

@Composable
fun DiagnosticsScreen(
    state: MainUiState,
    modifier: Modifier = Modifier,
) {
    val diag = state.diagnostics
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Text("Sync Diagnostics", style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DiagnosticRow("Connection State", diag.connectionState.name)
                DiagnosticRow("Foreground Service", if (diag.serviceRunning) "Running" else "Stopped")
                DiagnosticRow("Background Enabled", if (diag.backgroundEnabled) "Enabled" else "Disabled")
                DiagnosticRow("WS hello.lastSeq", diag.helloLastSeq?.toString() ?: "—")
                DiagnosticRow("Local Event Cursor (lastSeq)", diag.localLastSeq.toString())
                DiagnosticRow("Last Acknowledged (lastAckSeq)", diag.lastAckSeq.toString())
                DiagnosticRow("Latest Daemon Heartbeat", diag.lastHeartbeatAt ?: "—")
                DiagnosticRow("Latest Event Received", diag.lastEventAt ?: "—")
                DiagnosticRow("Last REST Catch-Up", diag.lastRestSyncAt ?: "—")
                DiagnosticRow(
                    "Retained History Gap",
                    if (diag.historyGapDetected) "Detected" else "None",
                )
                diag.historyGapDetail?.let { detail ->
                    Text(
                        detail,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
                diag.lastError?.let { err ->
                    Text(
                        "Last Error: $err",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }
    }
}

@Composable
private fun DiagnosticRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween,
    ) {
        Text(label, style = MaterialTheme.typography.bodyMedium)
        Text(value, style = MaterialTheme.typography.bodyMedium)
    }
}
