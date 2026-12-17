package dev.j3pf.outlookbridge.ui.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.lerp
import androidx.compose.ui.graphics.luminance
import androidx.compose.ui.unit.dp
import dev.j3pf.outlookbridge.domain.model.ConnectionState

object BridgePalette {
    val Paper = Color(0xFFF5F7FB)
    val White = Color(0xFFFFFFFF)
    val Mist = Color(0xFFE9EEF7)
    val Cobalt = Color(0xFF1D4ED8)
    val RelayTeal = Color(0xFF0F766E)
    val WarmAmber = Color(0xFFB45309)

    val Obsidian = Color(0xFF0D1117)
    val Slate = Color(0xFF151B24)
    val SlateRaised = Color(0xFF1E2736)
    val SkyCobalt = Color(0xFF60A5FA)
    val BrightTeal = Color(0xFF2DD4BF)
    val AmberGold = Color(0xFFFBBF24)

    val Connected = Color(0xFF047857)
    val ConnectedDark = Color(0xFF34D399)
    val Connecting = Color(0xFF0284C7)
    val ConnectingDark = Color(0xFF38BDF8)
    val Warning = Color(0xFFB45309)
    val WarningDark = Color(0xFFFBBF24)
    val Danger = Color(0xFFDC4F45)
    val DangerDark = Color(0xFFFB7185)
}

object BridgeTokens {
    val cardRadius = 20.dp
    val insetRadius = 14.dp
    val pillRadius = 999.dp
    val hairlineWidth = 1.dp
    val cardPressScale = 0.97f
}

val ColorScheme.elevatedDeck: Color
    get() = lerp(surface, surfaceVariant, 0.24f)

val ColorScheme.insetBlock: Color
    get() = lerp(surface, surfaceVariant, 0.58f)

val ColorScheme.hairline: Color
    get() = lerp(outlineVariant, surfaceVariant, 0.35f)

data class BridgeStatusTone(
    val foreground: Color,
    val container: Color,
    val border: Color,
)

@Composable
fun bridgeStatusTone(state: ConnectionState): BridgeStatusTone {
    val colorScheme = MaterialTheme.colorScheme
    val isDark = colorScheme.background.luminance() < 0.5f
    val foreground = when (state) {
        ConnectionState.CONNECTED -> if (isDark) BridgePalette.ConnectedDark else BridgePalette.Connected
        ConnectionState.CONNECTING -> if (isDark) BridgePalette.ConnectingDark else BridgePalette.Connecting
        ConnectionState.DISCONNECTED -> if (isDark) BridgePalette.WarningDark else BridgePalette.Warning
        ConnectionState.AUTH_ERROR,
        ConnectionState.NETWORK_ERROR -> if (isDark) BridgePalette.DangerDark else BridgePalette.Danger
    }
    val containerAlpha = if (isDark) 0.22f else 0.09f
    val borderAlpha = if (isDark) 0.48f else 0.28f
    return BridgeStatusTone(
        foreground = foreground,
        container = foreground.copy(alpha = containerAlpha),
        border = foreground.copy(alpha = borderAlpha),
    )
}
