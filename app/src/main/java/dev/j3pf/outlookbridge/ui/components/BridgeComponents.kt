package dev.j3pf.outlookbridge.ui.components

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.spring
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.clickable
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ColumnScope
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.CloudOff
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.R
import dev.j3pf.outlookbridge.domain.model.ConnectionState
import dev.j3pf.outlookbridge.ui.appStr
import dev.j3pf.outlookbridge.ui.labelRes
import dev.j3pf.outlookbridge.ui.theme.BridgeTokens
import dev.j3pf.outlookbridge.ui.theme.bridgeStatusTone
import dev.j3pf.outlookbridge.ui.theme.elevatedDeck
import dev.j3pf.outlookbridge.ui.theme.hairline

@Composable
fun BridgeCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    BridgeSurfaceCard(modifier = modifier, onClick = onClick, content = content)
}

@Composable
fun BridgeSurfaceCard(
    modifier: Modifier = Modifier,
    onClick: (() -> Unit)? = null,
    containerColor: Color = MaterialTheme.colorScheme.elevatedDeck,
    borderColor: Color = MaterialTheme.colorScheme.hairline,
    content: @Composable () -> Unit,
) {
    val interactionSource = remember { MutableInteractionSource() }
    val isPressed by interactionSource.collectIsPressedAsState()
    val scale by animateFloatAsState(
        targetValue = if (onClick != null && isPressed) BridgeTokens.cardPressScale else 1f,
        animationSpec = spring(),
        label = "bridge-surface-card-press-scale",
    )
    val interactionModifier = if (onClick == null) {
        Modifier
    } else {
        Modifier.clickable(
            interactionSource = interactionSource,
            indication = null,
            onClick = onClick,
        )
    }
    Surface(
        modifier = modifier
            .graphicsLayer {
                scaleX = scale
                scaleY = scale
            }
            .then(interactionModifier),
        shape = RoundedCornerShape(BridgeTokens.cardRadius),
        color = containerColor,
        border = BorderStroke(BridgeTokens.hairlineWidth, borderColor),
        shadowElevation = 0.dp,
    ) {
        content()
    }
}

@Composable
fun BridgeSectionContainer(
    title: String,
    modifier: Modifier = Modifier,
    content: @Composable ColumnScope.() -> Unit,
) {
    BridgeCard(modifier = modifier) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(18.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.Bold)
            HorizontalDivider(
                thickness = BridgeTokens.hairlineWidth,
                color = MaterialTheme.colorScheme.hairline,
            )
            content()
        }
    }
}

@Composable
fun BridgePillButton(
    text: String,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true,
    prominent: Boolean = false,
    icon: ImageVector? = null,
) {
    val background = if (prominent) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.primaryContainer
    val foreground = if (prominent) MaterialTheme.colorScheme.onPrimary else MaterialTheme.colorScheme.primary
    Button(
        onClick = onClick,
        modifier = modifier.defaultMinSize(minHeight = 40.dp),
        enabled = enabled,
        shape = CircleShape,
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 9.dp),
        colors = ButtonDefaults.buttonColors(
            containerColor = background,
            contentColor = foreground,
            disabledContainerColor = MaterialTheme.colorScheme.surfaceVariant,
            disabledContentColor = MaterialTheme.colorScheme.onSurfaceVariant,
        ),
    ) {
        if (icon != null) {
            androidx.compose.material3.Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(17.dp),
            )
            Spacer(Modifier.size(7.dp))
        }
        Text(text, maxLines = 1, softWrap = false, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
fun BridgeStatusChip(
    state: ConnectionState,
    modifier: Modifier = Modifier,
) {
    val tone = bridgeStatusTone(state)
    val transition = rememberInfiniteTransition(label = "bridge-status-pulse")
    val pulseAlpha by transition.animateFloat(
        initialValue = 0.46f,
        targetValue = 1f,
        animationSpec = infiniteRepeatable(tween(780), repeatMode = RepeatMode.Reverse),
        label = "bridge-status-dot-alpha",
    )
    Surface(
        modifier = modifier,
        shape = CircleShape,
        color = tone.container,
        border = BorderStroke(1.dp, tone.border),
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 11.dp, vertical = 7.dp),
            horizontalArrangement = Arrangement.spacedBy(7.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Canvas(Modifier.size(7.dp)) {
                drawCircle(color = tone.foreground.copy(alpha = if (state == ConnectionState.CONNECTING) pulseAlpha else 1f))
            }
            Text(
                text = appStr(state.labelRes()),
                color = tone.foreground,
                style = MaterialTheme.typography.labelMedium.copy(fontWeight = FontWeight.SemiBold),
                maxLines = 1,
            )
        }
    }
}

@Composable
fun BridgeAppHeader(
    greeting: String,
    subtitle: String,
    isRefreshing: Boolean,
    onRefreshNow: () -> Unit,
    connectionState: ConnectionState,
    modifier: Modifier = Modifier,
    showRefreshAction: Boolean = true,
    compact: Boolean = false,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(if (compact) 8.dp else 12.dp),
    ) {
        Row(
            modifier = Modifier,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                Text(
                    greeting,
                    style = if (compact) MaterialTheme.typography.titleLarge else MaterialTheme.typography.headlineSmall,
                    color = MaterialTheme.colorScheme.onSurface,
                )
                Text(
                    subtitle,
                    style = if (compact) MaterialTheme.typography.bodySmall else MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
            if (showRefreshAction) {
                BridgePillButton(
                    text = appStr(if (isRefreshing) R.string.action_syncing else R.string.action_refresh),
                    onClick = onRefreshNow,
                    enabled = !isRefreshing,
                    icon = if (isRefreshing) null else Icons.Default.Refresh,
                )
            }
        }
        BridgeStatusChip(connectionState)
    }
}

@Composable
fun BridgeEmptyStateCard(
    title: String,
    body: String,
    actionLabel: String,
    onAction: () -> Unit,
    modifier: Modifier = Modifier,
    icon: ImageVector = Icons.Default.CloudOff,
) {
    BridgeCard(modifier = modifier) {
        Column(
            modifier = Modifier.padding(horizontal = 24.dp, vertical = 28.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Surface(
                shape = CircleShape,
                color = MaterialTheme.colorScheme.primaryContainer,
                modifier = Modifier.size(54.dp),
            ) {
                androidx.compose.material3.Icon(
                    imageVector = icon,
                    contentDescription = null,
                    tint = MaterialTheme.colorScheme.primary,
                    modifier = Modifier.padding(14.dp),
                )
            }
            Text(
                title,
                style = MaterialTheme.typography.titleLarge,
                fontWeight = FontWeight.Bold,
                textAlign = TextAlign.Center,
            )
            Text(
                body,
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                textAlign = TextAlign.Center,
            )
            BridgePillButton(
                text = actionLabel,
                onClick = onAction,
                prominent = true,
            )
        }
    }
}
