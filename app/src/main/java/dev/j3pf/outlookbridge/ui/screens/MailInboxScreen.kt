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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.CloudDownload
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.ErrorOutline
import androidx.compose.foundation.BorderStroke
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.platform.testTag
import androidx.compose.ui.text.font.FontFamily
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
import dev.j3pf.outlookbridge.ui.components.BridgeAppHeader
import dev.j3pf.outlookbridge.ui.components.BridgeEmptyStateCard
import dev.j3pf.outlookbridge.ui.components.BridgePillButton
import dev.j3pf.outlookbridge.ui.components.BridgeSectionContainer
import dev.j3pf.outlookbridge.ui.components.BridgeSurfaceCard
import dev.j3pf.outlookbridge.ui.theme.BridgeTokens
import dev.j3pf.outlookbridge.ui.theme.elevatedDeck
import dev.j3pf.outlookbridge.ui.theme.hairline
import dev.j3pf.outlookbridge.ui.theme.insetBlock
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
            .then(if (state.recentMail.isEmpty()) Modifier.verticalScroll(rememberScrollState()) else Modifier)
            .padding(horizontal = 20.dp, vertical = 12.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        BridgeAppHeader(
            greeting = appStr(R.string.inbox_title),
            subtitle = appStr(R.string.inbox_subtitle),
            isRefreshing = state.isRefreshing,
            onRefreshNow = onRefreshNow,
            connectionState = state.diagnostics.connectionState,
            compact = true,
        )

        if (state.diagnostics.connectionState != ConnectionState.CONNECTED) {
            Surface(
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(BridgeTokens.insetRadius),
                color = MaterialTheme.colorScheme.tertiaryContainer.copy(alpha = 0.44f),
                border = BorderStroke(BridgeTokens.hairlineWidth, MaterialTheme.colorScheme.tertiary.copy(alpha = 0.26f)),
            ) {
                Row(
                    modifier = Modifier.padding(horizontal = 14.dp, vertical = 11.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Icon(
                        imageVector = Icons.Default.CloudOff,
                        contentDescription = null,
                        tint = MaterialTheme.colorScheme.tertiary,
                        modifier = Modifier.size(18.dp),
                    )
                    Text(
                        appStr(
                            R.string.inbox_offline_cache_notice,
                            appStr(state.diagnostics.connectionState.labelRes()),
                        ),
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
        }

        if (state.recentMail.isEmpty()) {
            BridgeEmptyStateCard(
                title = appStr(R.string.inbox_empty),
                body = appStr(R.string.home_mail_empty),
                actionLabel = appStr(R.string.action_refresh),
                onAction = onRefreshNow,
                modifier = Modifier
                    .fillMaxWidth()
                    .testTag("inbox-empty-state"),
            )
        } else {
            Column(
                modifier = Modifier
                    .weight(1f)
                    .verticalScroll(rememberScrollState()),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                state.recentMail.forEach { mail ->
                    val isNewUnread = mail.unread && mail.isNew
                    val cardColor = when {
                        isNewUnread -> lerp(
                            MaterialTheme.colorScheme.elevatedDeck,
                            MaterialTheme.colorScheme.tertiaryContainer,
                            0.3f,
                        )
                        mail.unread -> MaterialTheme.colorScheme.elevatedDeck
                        else -> MaterialTheme.colorScheme.insetBlock
                    }
                    val unreadDotColor = if (isNewUnread) {
                        MaterialTheme.colorScheme.tertiary
                    } else {
                        MaterialTheme.colorScheme.primary
                    }
                    BridgeSurfaceCard(
                        modifier = Modifier
                            .fillMaxWidth()
                            .testTag("mail-card-${mail.mailKey}"),
                        onClick = { onOpenMail(mail.mailKey) },
                        containerColor = cardColor,
                        borderColor = if (isNewUnread) {
                            MaterialTheme.colorScheme.tertiary.copy(alpha = 0.62f)
                        } else {
                            MaterialTheme.colorScheme.hairline
                        },
                    ) {
                        Column(
                            modifier = Modifier.padding(horizontal = 14.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(5.dp),
                        ) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(8.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                if (mail.unread) {
                                    Canvas(
                                        modifier = Modifier
                                            .size(8.dp)
                                            .testTag("mail-unread-dot-${mail.mailKey}"),
                                    ) {
                                        drawCircle(color = unreadDotColor)
                                    }
                                }
                                Text(
                                    mail.senderName.ifBlank { mail.senderEmailAddress },
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.labelLarge.copy(
                                        fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                if (isNewUnread) {
                                    Surface(
                                        color = MaterialTheme.colorScheme.tertiaryContainer,
                                        contentColor = MaterialTheme.colorScheme.onTertiaryContainer,
                                        shape = CircleShape,
                                        modifier = Modifier.testTag("mail-new-badge-${mail.mailKey}"),
                                    ) {
                                        Text(
                                            appStr(R.string.mail_badge_new),
                                            style = MaterialTheme.typography.labelSmall.copy(fontWeight = FontWeight.Bold),
                                            modifier = Modifier.padding(horizontal = 9.dp, vertical = 4.dp),
                                        )
                                    }
                                }
                            }
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                horizontalArrangement = Arrangement.spacedBy(12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                            ) {
                                Text(
                                    mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
                                    modifier = Modifier.weight(1f),
                                    style = MaterialTheme.typography.titleMedium.copy(
                                        fontWeight = if (mail.unread) FontWeight.Bold else FontWeight.Medium,
                                    ),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    formatRelayTimestamp(
                                        mail.receivedTime,
                                        state.treatRelayZAsLocalTime,
                                        state.preferredLanguage,
                                    ),
                                    style = MaterialTheme.typography.labelSmall.copy(
                                        fontFamily = FontFamily.Monospace,
                                        fontFeatureSettings = "tnum",
                                    ),
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    maxLines = 1,
                                )
                            }
                            Text(
                                mail.bodyPreview,
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurfaceVariant,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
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
    val readStatus = when {
        mail.unread && mail.isNew -> R.string.mail_status_new_unread
        mail.unread -> R.string.mail_status_unread
        else -> R.string.mail_status_read
    }
    val statusContainer = when {
        mail.unread && mail.isNew -> MaterialTheme.colorScheme.tertiaryContainer
        mail.unread -> MaterialTheme.colorScheme.primaryContainer
        else -> MaterialTheme.colorScheme.insetBlock
    }
    val statusForeground = when {
        mail.unread && mail.isNew -> MaterialTheme.colorScheme.onTertiaryContainer
        mail.unread -> MaterialTheme.colorScheme.onPrimaryContainer
        else -> MaterialTheme.colorScheme.onSurfaceVariant
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 20.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            BridgePillButton(text = appStr(R.string.inbox_back), onClick = onBack)
            Text(
                appStr(R.string.inbox_detail_heading),
                style = MaterialTheme.typography.titleLarge,
                modifier = Modifier.weight(1f),
            )
        }

        BridgeSurfaceCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mail-detail-status"),
        ) {
            Column(
                modifier = Modifier.padding(18.dp),
                verticalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                Text(
                    mail.subject.ifBlank { appStr(R.string.inbox_no_subject) },
                    style = MaterialTheme.typography.headlineSmall,
                )
                Surface(shape = CircleShape, color = statusContainer) {
                    Text(
                        appStr(readStatus),
                        color = statusForeground,
                        style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.Bold),
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 7.dp),
                    )
                }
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
                    style = MaterialTheme.typography.bodySmall.copy(fontFamily = FontFamily.Monospace),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                Text(
                    appStr(R.string.inbox_folder_seq, mail.folderName, mail.seq),
                    style = MaterialTheme.typography.labelSmall.copy(
                        fontFamily = FontFamily.Monospace,
                        fontFeatureSettings = "tnum",
                    ),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }

        BridgeSurfaceCard(
            modifier = Modifier
                .fillMaxWidth()
                .testTag("mail-detail-body"),
            containerColor = MaterialTheme.colorScheme.elevatedDeck,
        ) {
            Text(
                text = mail.body.ifBlank { mail.bodyPreview },
                style = MaterialTheme.typography.bodyLarge,
                modifier = Modifier.padding(18.dp),
            )
        }

        if (downloadable.isNotEmpty()) {
            BridgeSectionContainer(
                title = appStr(R.string.attachment_section),
                modifier = Modifier.fillMaxWidth(),
            ) {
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
                    BridgePillButton(
                        text = appStr(
                            if (showInlineAttachments) R.string.attachment_hide_inline else R.string.attachment_show_inline,
                            inlineAttachments.size,
                        ),
                        onClick = { showInlineAttachments = !showInlineAttachments },
                    )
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
        }
        attachmentOpenError?.let { error ->
            Surface(
                shape = RoundedCornerShape(BridgeTokens.insetRadius),
                color = MaterialTheme.colorScheme.errorContainer,
                modifier = Modifier.fillMaxWidth(),
            ) {
                Text(
                    error,
                    color = MaterialTheme.colorScheme.onErrorContainer,
                    style = MaterialTheme.typography.bodySmall,
                    modifier = Modifier.padding(14.dp),
                )
            }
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
    val iconTint = if (state is AttachmentDownloadState.Failed) {
        MaterialTheme.colorScheme.error
    } else {
        MaterialTheme.colorScheme.secondary
    }
    BridgeSurfaceCard(
        modifier = Modifier
            .fillMaxWidth()
            .testTag("attachment-chip-${attachment.attachmentId}"),
        onClick = { onClick(mailKey, attachment) },
        containerColor = if (state is AttachmentDownloadState.Failed) {
            MaterialTheme.colorScheme.errorContainer.copy(alpha = 0.4f)
        } else {
            MaterialTheme.colorScheme.elevatedDeck
        },
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 12.dp),
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            when (state) {
                AttachmentDownloadState.Loading, AttachmentDownloadState.Pending ->
                    CircularProgressIndicator(
                        modifier = Modifier
                            .size(20.dp)
                            .testTag("attachment-progress-${attachment.attachmentId}"),
                        strokeWidth = 2.dp,
                    )
                is AttachmentDownloadState.Ready -> Icon(
                    Icons.Default.CheckCircle,
                    contentDescription = statusText,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
                is AttachmentDownloadState.Failed -> Icon(
                    Icons.Default.ErrorOutline,
                    contentDescription = statusText,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
                AttachmentDownloadState.Idle -> Icon(
                    imageVector = if (attachment.cached) Icons.Default.CheckCircle else Icons.Default.CloudDownload,
                    contentDescription = statusText,
                    tint = iconTint,
                    modifier = Modifier.size(20.dp),
                )
            }
            Column(
                modifier = Modifier.weight(1f),
                verticalArrangement = Arrangement.spacedBy(2.dp),
            ) {
                Text(
                    attachment.fileName,
                    style = MaterialTheme.typography.bodyMedium.copy(fontWeight = FontWeight.SemiBold),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(sizeText, style = MaterialTheme.typography.labelSmall, color = MaterialTheme.colorScheme.onSurfaceVariant)
                Text(
                    statusText,
                    color = if (state is AttachmentDownloadState.Failed) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
                    style = MaterialTheme.typography.labelSmall,
                )
            }
        }
    }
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
