package dev.j3pf.outlookbridge.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val LightColors = lightColorScheme(
    primary = Color(0xFF0F4C81),
    onPrimary = Color.White,
    primaryContainer = Color(0xFFD6E3F5),
    onPrimaryContainer = Color(0xFF09233D),
    secondary = Color(0xFF3E6373),
    surface = Color(0xFFF8FAFC),
    background = Color(0xFFF8FAFC),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF9AC5F4),
    onPrimary = Color(0xFF062E52),
    primaryContainer = Color(0xFF0E3E6B),
    onPrimaryContainer = Color(0xFFD6E3F5),
    secondary = Color(0xFFA7C8D9),
)

@Composable
fun OutlookBridgeTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    MaterialTheme(
        colorScheme = if (darkTheme) DarkColors else LightColors,
        content = content,
    )
}
