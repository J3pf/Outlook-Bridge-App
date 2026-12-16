package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Card
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.rules.RelayTimestampParser
import dev.j3pf.outlookbridge.ui.MainUiState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.labelRes
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale

internal fun formatRelayTimestamp(
    raw: String,
    treatZAsLocal: Boolean,
    preferredLanguage: String,
): String {
    val instant = RelayTimestampParser.parseInstantOrNull(raw, treatZAsLocal) ?: return raw
    return DateTimeFormatter.ofLocalizedDateTime(FormatStyle.MEDIUM, FormatStyle.SHORT)
        .withLocale(Locale.forLanguageTag(preferredLanguage))
        .withZone(ZoneId.systemDefault())
        .format(instant)
}

@Composable
fun MailInboxScreen(
    state: MainUiState,
    onOpenMail: (String) -> Unit,
    onCloseMailDetail: () -> Unit,
    onRefreshNow: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val selectedMail = state.selectedMail
    if (selectedMail != null) {
        MailDetailView(
            mail = selectedMail,
            treatZAsLocal = state.treatRelayZAsLocalTime,
            preferredLanguage = state.preferredLanguage,
            onBack = onCloseMailDetail,
            modifier = modifier,
        )
        return
    }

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
            Text(appStr(R.string.inbox_title), style = MaterialTheme.typography.headlineSmall)
            OutlinedButton(onClick = onRefreshNow, enabled = !state.isRefreshing) {
                Text(appStr(if (state.isRefreshing) R.string.action_syncing else R.string.action_refresh))
            }
        }

        if (state.diagnostics.connectionState != ConnectionState.CONNECTED) {
            Text(
                appStr(
                    R.string.inbox_offline_cache_notice,
                    appStr(state.diagnostics.connectionState.labelRes()),
                ),
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.secondary,
            )
        }

        if (state.recentMail.isEmpty()) {
            Text(appStr(R.string.inbox_empty), style = MaterialTheme.typography.bodyMedium)
        } else {
            LazyColumn(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                items(state.recentMail, key = { it.eventId }) { mail ->
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenMail(mail.eventId) },
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Text(
                                mail.senderName.ifBlank { mail.senderEmailAddress },
                                style = MaterialTheme.typography.labelLarge,
                            )
                            Text(
                                mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
                                style = MaterialTheme.typography.titleMedium,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                mail.bodyPreview,
                                style = MaterialTheme.typography.bodySmall,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            Text(
                                formatRelayTimestamp(
                                    mail.receivedTime,
                                    state.treatRelayZAsLocalTime,
                                    state.preferredLanguage,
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

@Composable
private fun MailDetailView(
    mail: MailMessage,
    treatZAsLocal: Boolean,
    preferredLanguage: String,
    onBack: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        OutlinedButton(onClick = onBack) {
            Text(appStr(R.string.inbox_back))
        }
        Text(
            mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
            style = MaterialTheme.typography.headlineSmall,
        )
        Text(
            appStr(
                R.string.inbox_from,
                mail.senderName.ifBlank { mail.senderEmailAddress },
                mail.senderEmailAddress,
            ),
            style = MaterialTheme.typography.bodyMedium,
        )
        Text(
            appStr(
                R.string.inbox_received,
                formatRelayTimestamp(mail.receivedTime, treatZAsLocal, preferredLanguage),
            ),
            style = MaterialTheme.typography.bodySmall,
        )
        Text(appStr(R.string.inbox_folder_seq, mail.folderName, mail.seq), style = MaterialTheme.typography.bodySmall)
        Card(modifier = Modifier.fillMaxWidth()) {
            Text(
                text = mail.body.ifBlank { mail.bodyPreview },
                style = MaterialTheme.typography.bodyMedium,
                modifier = Modifier.padding(16.dp),
            )
        }
    }
}
