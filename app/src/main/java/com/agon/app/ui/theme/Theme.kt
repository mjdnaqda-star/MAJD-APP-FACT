package com.agon.app.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColors = darkColorScheme(
    primary = Gold, onPrimary = Ink, primaryContainer = GoldDark, onPrimaryContainer = GoldLight,
    secondary = GoldLight, onSecondary = Ink, secondaryContainer = SurfaceDark2, onSecondaryContainer = OnDark,
    tertiary = Success, onTertiary = Ink,
    background = Ink, onBackground = OnDark, surface = SurfaceDark, onSurface = OnDark,
    surfaceVariant = SurfaceDark2, onSurfaceVariant = OnDarkMuted,
    error = Danger, onError = OnDark, outline = Color(0xFF3A4453)
)

private val LightColors = lightColorScheme(
    primary = GoldDark, onPrimary = LightSurface, primaryContainer = GoldLight, onPrimaryContainer = Ink,
    secondary = GoldDark, onSecondary = LightSurface, secondaryContainer = Color(0xFFF2E7C9), onSecondaryContainer = LightOn,
    tertiary = Success, onTertiary = LightSurface,
    background = LightBg, onBackground = LightOn, surface = LightSurface, onSurface = LightOn,
    surfaceVariant = Color(0xFFF0EDE4), onSurfaceVariant = LightMuted,
    error = Danger, onError = LightSurface, outline = Color(0xFFD8D2C4)
)

@Composable
fun AgonAppTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit
) {
    MaterialTheme(colorScheme = if (darkTheme) DarkColors else LightColors, content = content)
}
