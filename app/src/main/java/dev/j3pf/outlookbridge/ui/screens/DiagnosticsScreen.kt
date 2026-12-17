package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.components.BridgeAppHeader
import dev.j3pf.outlookbridge.ui.components.BridgeSectionContainer
import dev.j3pf.outlookbridge.ui.theme.BridgeTokens
import dev.j3pf.outlookbridge.ui.theme.hairline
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
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        BridgeAppHeader(
            greeting = appStr(R.string.diag_title),
            subtitle = appStr(R.string.diag_subtitle),
            isRefreshing = state.isRefreshing,
            onRefreshNow = {},
            connectionState = diag.connectionState,
            showRefreshAction = false,
            compact = true,
        )

        BridgeSectionContainer(
            title = appStr(R.string.diag_section_connection),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("diagnostics-section-connection"),
        ) {
            DiagnosticRow(appStr(R.string.diag_connection_state), appStr(diag.connectionState.labelRes()))
            DiagnosticDivider()
            DiagnosticRow(
                appStr(R.string.diag_consecutive_failures),
                diag.consecutiveFailures.toString(),
                technical = true,
            )
            DiagnosticDivider()
            DiagnosticRow(
                appStr(R.string.diag_foreground_service),
                appStr(if (diag.serviceRunning) R.string.diag_service_running else R.string.diag_service_stopped),
            )
            DiagnosticDivider()
            DiagnosticRow(
                appStr(R.string.diag_background_mode),
                appStr(if (diag.backgroundEnabled) R.string.diag_enabled else R.string.diag_disabled),
            )
        }

        BridgeSectionContainer(
            title = appStr(R.string.diag_section_sequences),
            modifier = Modifier
                .fillMaxWidth()
                .testTag("diagnostics-section-sequences"),
        ) {
            DiagnosticRow(appStr(R.string.diag_ws_hello_seq), diag.helloLastSeq?.toString() ?: "—", technical = true)
            DiagnosticDivider()
            DiagnosticRow(appStr(R.string.diag_local_seq), diag.localLastSeq.toString(), technical = true)
            DiagnosticDivider()
            DiagnosticRow(appStr(R.string.diag_ack_seq), diag.lastAckSeq.toString(), technical = true)
        }

        BridgeSectionContainer(
            title = appStr(R.string.diag_section_activity),
            modifier = Modifier.fillMaxWidth(),
        ) {
            DiagnosticRow(appStr(R.string.diag_last_heartbeat), diag.lastHeartbeatAt ?: "—")
            DiagnosticDivider()
            DiagnosticRow(appStr(R.string.diag_last_event), diag.lastEventAt ?: "—")
            DiagnosticDivider()
            DiagnosticRow(appStr(R.string.diag_last_rest), diag.lastRestSyncAt ?: "—")
        }

        BridgeSectionContainer(
            title = appStr(R.string.diag_section_alerts),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (diag.historyGapDetected || diag.historyGapDetail != null) {
                DiagnosticAlert(
                    title = appStr(R.string.diag_history_gap),
                    status = appStr(if (diag.historyGapDetected) R.string.diag_gap_detected else R.string.diag_gap_none),
                    detail = diag.historyGapDetail,
                    warning = true,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics-history-gap-alert"),
                )
            } else {
                DiagnosticRow(appStr(R.string.diag_history_gap), appStr(R.string.diag_gap_none))
            }
            diag.lastError?.let { error ->
                DiagnosticAlert(
                    title = appStr(R.string.diag_last_error, error),
                    status = null,
                    detail = null,
                    warning = false,
                    modifier = Modifier
                        .fillMaxWidth()
                        .testTag("diagnostics-last-error-alert"),
                )
            }
        }
    }
}

@Composable
private fun DiagnosticDivider() {
    HorizontalDivider(
        thickness = BridgeTokens.hairlineWidth,
        color = MaterialTheme.colorScheme.hairline,
    )
}

@Composable
private fun DiagnosticRow(label: String, value: String, technical: Boolean = false) {
    val valueStyle = MaterialTheme.typography.bodySmall.copy(
        fontWeight = if (technical) FontWeight.SemiBold else FontWeight.Medium,
        fontFamily = if (technical) FontFamily.Monospace else FontFamily.Default,
        fontFeatureSettings = if (technical) "tnum" else "normal",
    )
    if (value.length > 16) {
        Column(
            modifier = Modifier.fillMaxWidth(),
            verticalArrangement = Arrangement.spacedBy(3.dp),
        ) {
            Text(
                label,
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                style = valueStyle,
                color = MaterialTheme.colorScheme.onSurface,
            )
        }
    } else {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                label,
                modifier = Modifier.weight(0.55f),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            Text(
                value,
                modifier = Modifier.weight(0.45f),
                style = valueStyle,
                color = MaterialTheme.colorScheme.onSurface,
                textAlign = TextAlign.End,
            )
        }
    }
}

@Composable
private fun DiagnosticAlert(
    title: String,
    status: String?,
    detail: String?,
    warning: Boolean,
    modifier: Modifier = Modifier,
) {
    val container = if (warning) {
        MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.58f)
    } else {
        MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.68f)
    }
    val foreground = if (warning) {
        MaterialTheme.colorScheme.onTertiaryContainer
    } else {
        MaterialTheme.colorScheme.onErrorContainer
    }
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = container,
        border = androidx.compose.foundation.BorderStroke(
            BridgeTokens.hairlineWidth,
            if (warning) MaterialTheme.colorScheme.tertiary.copy(alpha = 0.3f) else MaterialTheme.colorScheme.error.copy(alpha = 0.3f),
        ),
    ) {
        Column(
            modifier = Modifier.padding(14.dp),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            Text(title, style = MaterialTheme.typography.bodySmall.copy(fontWeight = FontWeight.SemiBold), color = foreground)
            status?.let { Text(it, style = MaterialTheme.typography.labelMedium, color = foreground) }
            detail?.let { Text(it, style = MaterialTheme.typography.bodySmall, color = foreground) }
        }
    }
}
