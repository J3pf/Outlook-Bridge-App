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
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.labelRes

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
        Text(appStr(R.string.diag_title), style = MaterialTheme.typography.headlineSmall)

        Card(modifier = Modifier.fillMaxWidth()) {
            Column(
                modifier = Modifier.padding(16.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DiagnosticRow(appStr(R.string.diag_connection_state), appStr(diag.connectionState.labelRes()))
                DiagnosticRow(
                    appStr(R.string.diag_consecutive_failures),
                    diag.consecutiveFailures.toString(),
                )
                DiagnosticRow(
                    appStr(R.string.diag_foreground_service),
                    appStr(if (diag.serviceRunning) R.string.diag_service_running else R.string.diag_service_stopped),
                )
                DiagnosticRow(
                    appStr(R.string.diag_background_mode),
                    appStr(if (diag.backgroundEnabled) R.string.diag_enabled else R.string.diag_disabled),
                )
                DiagnosticRow(appStr(R.string.diag_ws_hello_seq), diag.helloLastSeq?.toString() ?: "—")
                DiagnosticRow(appStr(R.string.diag_local_seq), diag.localLastSeq.toString())
                DiagnosticRow(appStr(R.string.diag_ack_seq), diag.lastAckSeq.toString())
                DiagnosticRow(appStr(R.string.diag_last_heartbeat), diag.lastHeartbeatAt ?: "—")
                DiagnosticRow(appStr(R.string.diag_last_event), diag.lastEventAt ?: "—")
                DiagnosticRow(appStr(R.string.diag_last_rest), diag.lastRestSyncAt ?: "—")
                DiagnosticRow(
                    appStr(R.string.diag_history_gap),
                    appStr(if (diag.historyGapDetected) R.string.diag_gap_detected else R.string.diag_gap_none),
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
                        appStr(R.string.diag_last_error, err),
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
