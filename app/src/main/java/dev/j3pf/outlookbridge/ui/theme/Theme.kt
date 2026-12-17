package dev.j3pf.outlookbridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp

private val LightColors = lightColorScheme(
    primary = BridgePalette.Cobalt,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFDCE8FF),
    onPrimaryContainer = Color(0xFF102C62),
    secondary = BridgePalette.RelayTeal,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFFD3F2EC),
    onSecondaryContainer = Color(0xFF0A3D38),
    tertiary = BridgePalette.WarmAmber,
    onTertiary = Color.White,
    tertiaryContainer = Color(0xFFFFE8C2),
    onTertiaryContainer = Color(0xFF4A2B00),
    error = Color(0xFFB93835),
    onError = Color.White,
    errorContainer = Color(0xFFFFDAD6),
    onErrorContainer = Color(0xFF410002),
    background = BridgePalette.Paper,
    onBackground = Color(0xFF182230),
    surface = BridgePalette.White,
    onSurface = Color(0xFF182230),
    surfaceVariant = BridgePalette.Mist,
    onSurfaceVariant = Color(0xFF536175),
    outline = Color(0xFF9AA8BC),
    outlineVariant = Color(0xFFD5DEEA),
)

private val DarkColors = darkColorScheme(
    primary = BridgePalette.SkyCobalt,
    onPrimary = Color(0xFF10253F),
    primaryContainer = Color(0xFF173A63),
    onPrimaryContainer = Color(0xFFDCEBFF),
    secondary = BridgePalette.BrightTeal,
    onSecondary = Color(0xFF003731),
    secondaryContainer = Color(0xFF064E49),
    onSecondaryContainer = Color(0xFFA7F3E7),
    tertiary = BridgePalette.AmberGold,
    onTertiary = Color(0xFF3A2800),
    tertiaryContainer = Color(0xFF5B4100),
    onTertiaryContainer = Color(0xFFFFE08A),
    error = Color(0xFFFF8A80),
    onError = Color(0xFF5F1410),
    errorContainer = Color(0xFF7A2922),
    onErrorContainer = Color(0xFFFFDAD6),
    background = BridgePalette.Obsidian,
    onBackground = Color(0xFFE6EDF7),
    surface = BridgePalette.Slate,
    onSurface = Color(0xFFE6EDF7),
    surfaceVariant = BridgePalette.SlateRaised,
    onSurfaceVariant = Color(0xFFA4B2C6),
    outline = Color(0xFF738198),
    outlineVariant = Color(0xFF344154),
)

private val BridgeTypography = Typography().let { defaults ->
    defaults.copy(
        headlineLarge = defaults.headlineLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.8).sp),
        headlineMedium = defaults.headlineMedium.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.6).sp),
        headlineSmall = defaults.headlineSmall.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.4).sp),
        titleLarge = defaults.titleLarge.copy(fontWeight = FontWeight.Bold, letterSpacing = (-0.2).sp),
        titleMedium = defaults.titleMedium.copy(fontWeight = FontWeight.SemiBold),
    )
}

@Composable
fun OutlookBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        typography = BridgeTypography,
        content = content,
    )
}
