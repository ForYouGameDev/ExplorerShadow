package com.shadow.githubuploader.ui

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import com.shadow.githubuploader.data.ThemeMode

val Blue = Color(0xFF7C8CFF)
val Purple = Color(0xFFB07CFF)
val Ink = Color(0xFF0E0F1A)
val Panel = Color(0xFF171829)
val PanelHigh = Color(0xFF1F2138)
val Good = Color(0xFF4CD7A0)
val Bad = Color(0xFFFF6B7A)
val Warn = Color(0xFFFFC66B)

private val Dark = darkColorScheme(
    primary = Blue, onPrimary = Color(0xFF0B0D2A),
    secondary = Purple, onSecondary = Color(0xFF1B0B33),
    tertiary = Color(0xFF6FD3FF),
    background = Ink, onBackground = Color(0xFFE6E7F5),
    surface = Panel, onSurface = Color(0xFFE6E7F5),
    surfaceVariant = PanelHigh, onSurfaceVariant = Color(0xFFA9ACCB),
    surfaceContainer = Panel, surfaceContainerHigh = PanelHigh, surfaceContainerHighest = Color(0xFF292B47),
    primaryContainer = Color(0xFF2B2F6B), onPrimaryContainer = Color(0xFFDDE0FF),
    error = Bad, outline = Color(0xFF50537A),
)

private val Light = lightColorScheme(
    primary = Color(0xFF4A57D6), onPrimary = Color.White,
    secondary = Color(0xFF7B3FD1), onSecondary = Color.White,
    background = Color(0xFFF7F7FF), surface = Color.White,
    surfaceVariant = Color(0xFFE9EAF8),
    primaryContainer = Color(0xFFDDE0FF), error = Color(0xFFBA1A2B),
)

@Composable
fun ShadowTheme(mode: ThemeMode, content: @Composable () -> Unit) {
    val dark = when (mode) {
        ThemeMode.DARK -> true
        ThemeMode.LIGHT -> false
        ThemeMode.SYSTEM -> isSystemInDarkTheme()
    }
    MaterialTheme(colorScheme = if (dark) Dark else Light, content = content)
}
