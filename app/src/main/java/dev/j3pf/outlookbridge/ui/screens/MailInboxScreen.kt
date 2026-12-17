package dev.j3pf.outlookbridge.ui.screens

import androidx.compose.foundation.Canvas
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.domain.model.MailAttachment
import dev.j3pf.outlookbridge.domain.model.MailMessage
import dev.j3pf.outlookbridge.domain.rules.RelayTimestampParser
import dev.j3pf.outlookbridge.sync.AttachmentDownloadState
import dev.j3pf.outlookbridge.ui.AttachmentUiKey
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
    onAttachmentClick: (String, MailAttachment) -> Unit = { _, _ -> },
) {
    val selectedMail = state.selectedMail
    if (selectedMail != null) {
        MailDetailView(
            mail = selectedMail,
            treatZAsLocal = state.treatRelayZAsLocalTime,
            preferredLanguage = state.preferredLanguage,
            attachmentStates = state.attachmentStates,
            attachmentOpenError = state.attachmentOpenError,
            onBack = onCloseMailDetail,
            onAttachmentClick = onAttachmentClick,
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
                    val isNewUnread = mail.unread && mail.isNew
                    val cardColor = when {
                        isNewUnread -> MaterialTheme.colorScheme.primaryContainer
                        mail.unread -> MaterialTheme.colorScheme.surface
                        else -> MaterialTheme.colorScheme.surfaceVariant
                    }
                    val unreadDotColor = if (isNewUnread) {
                        MaterialTheme.colorScheme.primary
                    } else {
                        MaterialTheme.colorScheme.secondary
                    }
                    Card(
                        modifier = Modifier
                            .fillMaxWidth()
                            .clickable { onOpenMail(mail.mailKey) }
                            .testTag("mail-card-${mail.mailKey}"),
                        colors = CardDefaults.cardColors(containerColor = cardColor),
                    ) {
                        Column(
                            modifier = Modifier.padding(12.dp),
                            verticalArrangement = Arrangement.spacedBy(4.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                            ) {
                                if (mail.unread) {
                                    Canvas(
                                        modifier = Modifier
                                            .size(9.dp)
                                            .testTag("mail-unread-dot-${mail.mailKey}"),
                                    ) {
                                        drawCircle(color = unreadDotColor)
                                    }
                                }
                                Text(
                                    mail.senderName.ifBlank { mail.senderEmailAddress },
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Normal,
                                    ),
                                    modifier = Modifier.weight(1f),
                                )
                                if (isNewUnread) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.primary,
                                        contentColor = MaterialTheme.colorScheme.onPrimary,
                                        shape = CircleShape,
                                        modifier = Modifier.testTag("mail-new-badge-${mail.mailKey}"),
                                    ) {
                                        Text(
                                            appStr(R.string.mail_badge_new),
                                            style = MaterialTheme.typography.labelSmall,
                                            modifier = Modifier.padding(horizontal = 8.dp, vertical = 3.dp),
                                        )
                                    }
                                }
                            }
                            Text(
                                mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
                                style = MaterialTheme.typography.titleMedium.copy(
                                    fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Normal,
                                ),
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
    attachmentStates: Map<AttachmentUiKey, AttachmentDownloadState>,
    attachmentOpenError: String?,
    onBack: () -> Unit,
    onAttachmentClick: (String, MailAttachment) -> Unit,
    modifier: Modifier = Modifier,
) {
    var showInlineAttachments by remember(mail.mailKey) { mutableStateOf(false) }
    val downloadable = mail.attachments.filter { it.downloadable == true }
    val regularAttachments = downloadable.filter { it.isInline != true }
    val inlineAttachments = downloadable.filter { it.isInline == true }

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
        val readStatus = when {
            mail.unread && mail.isNew -> R.string.mail_status_new_unread
            mail.unread -> R.string.mail_status_unread
            else -> R.string.mail_status_read
        }
        Text(appStr(readStatus), style = MaterialTheme.typography.labelLarge)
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
        if (downloadable.isNotEmpty()) {
            Text(appStr(R.string.attachment_section), style = MaterialTheme.typography.titleMedium)
            regularAttachments.forEach { attachment ->
                AttachmentChip(
                    mailKey = mail.mailKey,
                    attachment = attachment,
                    state = attachmentStates[AttachmentUiKey(mail.mailKey, attachment.attachmentId)]
                        ?: AttachmentDownloadState.Idle,
                    preferredLanguage = preferredLanguage,
                    onClick = onAttachmentClick,
                )
            }
            if (inlineAttachments.isNotEmpty()) {
                OutlinedButton(onClick = { showInlineAttachments = !showInlineAttachments }) {
                    Text(
                        appStr(
                            if (showInlineAttachments) R.string.attachment_hide_inline else R.string.attachment_show_inline,
                            inlineAttachments.size,
                        ),
                    )
                }
                if (showInlineAttachments) {
                    inlineAttachments.forEach { attachment ->
                        AttachmentChip(
                            mailKey = mail.mailKey,
                            attachment = attachment,
                            state = attachmentStates[AttachmentUiKey(mail.mailKey, attachment.attachmentId)]
                                ?: AttachmentDownloadState.Idle,
                            preferredLanguage = preferredLanguage,
                            onClick = onAttachmentClick,
                        )
                    }
                }
            }
        }
        attachmentOpenError?.let { error ->
            Text(error, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
        }
    }
}

@Composable
private fun AttachmentChip(
    mailKey: String,
    attachment: MailAttachment,
    state: AttachmentDownloadState,
    preferredLanguage: String,
    onClick: (String, MailAttachment) -> Unit,
) {
    val statusText = when (state) {
        AttachmentDownloadState.Idle -> appStr(if (attachment.cached) R.string.attachment_status_downloaded else R.string.attachment_status_cloud)
        AttachmentDownloadState.Loading -> appStr(R.string.attachment_status_loading)
        AttachmentDownloadState.Pending -> appStr(R.string.attachment_status_pending)
        is AttachmentDownloadState.Ready -> appStr(R.string.attachment_status_downloaded)
        is AttachmentDownloadState.Failed -> appStr(R.string.attachment_status_failed)
    }
    val sizeBytes = (state as? AttachmentDownloadState.Ready)?.sizeBytes ?: attachment.sizeBytes
    val sizeText = formatAttachmentSize(sizeBytes, preferredLanguage)
    AssistChip(
        onClick = { onClick(mailKey, attachment) },
        label = {
            Column {
                Text(attachment.fileName, maxLines = 1, overflow = TextOverflow.Ellipsis)
                Text(sizeText, style = MaterialTheme.typography.labelSmall)
                Text(
                    statusText,
                    color = if (state is AttachmentDownloadState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        },
        leadingIcon = {
            when (state) {
                AttachmentDownloadState.Loading, AttachmentDownloadState.Pending ->
                    CircularProgressIndicator(
                        modifier = Modifier.size(18.dp).testTag("attachment-progress-${attachment.attachmentId}"),
                        strokeWidth = 2.dp,
                    )
                is AttachmentDownloadState.Ready -> Icon(Icons.Default.CheckCircle, contentDescription = statusText)
                is AttachmentDownloadState.Failed -> Icon(Icons.Default.ErrorOutline, contentDescription = statusText)
                AttachmentDownloadState.Idle -> if (attachment.cached) {
                    Icon(Icons.Default.CheckCircle, contentDescription = statusText)
                } else {
                    Icon(Icons.Default.CloudDownload, contentDescription = statusText)
                }
            }
        },
        modifier = Modifier.fillMaxWidth().testTag("attachment-chip-${attachment.attachmentId}"),
    )
}

@Composable
private fun formatAttachmentSize(sizeBytes: Long?, preferredLanguage: String): String {
    if (sizeBytes == null) return appStr(R.string.attachment_unknown_size)
    if (sizeBytes < 1024L) return appStr(R.string.attachment_size_bytes, sizeBytes)
    val units = listOf("KB", "MB", "GB")
    var size = sizeBytes.toDouble()
    var unitIndex = -1
    do {
        size /= 1024.0
        unitIndex++
    } while (size >= 1024.0 && unitIndex < units.lastIndex)
    val formatted = String.format(Locale.forLanguageTag(preferredLanguage), "%.1f", size)
    return "$formatted ${units[unitIndex]}"
}
