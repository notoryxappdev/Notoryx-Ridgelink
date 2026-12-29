package app.ridgelink.desktop.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val Forest = Color(0xFF1B4D3E)
private val Gold = Color(0xFFC9A227)
private val Mist = Color(0xFFF4F1E8)

private val LightColors = lightColorScheme(
    primary = Forest,
    onPrimary = Color.White,
    secondary = Gold,
    background = Mist,
    surface = Color.White,
    surfaceVariant = Color(0xFFE4EDE8),
)

private val DarkColors = darkColorScheme(
    primary = Color(0xFF8FCBB0),
    onPrimary = Color(0xFF003828),
    secondary = Gold,
    background = Color(0xFF101614),
    surface = Color(0xFF18211E),
)

@Composable
fun RidgelinkTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = if (isSystemInDarkTheme()) DarkColors else LightColors,
        content = content,
    )
}
