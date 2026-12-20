package com.example.ui.theme

import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

private val DarkColorScheme = darkColorScheme(
    primary = WEPurpleLight,
    onPrimary = Color.White,
    primaryContainer = WEPurpleContainerDark,
    onPrimaryContainer = Color(0xFFE9DDFF),
    secondary = Band5Color,
    onSecondary = Color.White,
    tertiary = Band24Color,
    background = DarkBackground,
    onBackground = DarkOnSurface,
    surface = DarkSurface,
    onSurface = DarkOnSurface,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = DarkOnSurfaceVariant,
    error = StatusOffline,
    onError = Color.White,
    errorContainer = Color(0xFF45161C),
    onErrorContainer = Color(0xFFFFDADF)
)

private val LightColorScheme = lightColorScheme(
    primary = WEPurple,
    onPrimary = Color.White,
    primaryContainer = WEPurpleContainerLight,
    onPrimaryContainer = WEPurpleDark,
    secondary = Band5Color,
    onSecondary = Color.White,
    tertiary = Band24Color,
    background = LightBackground,
    onBackground = LightOnSurface,
    surface = LightSurface,
    onSurface = LightOnSurface,
    surfaceVariant = LightSurfaceVariant,
    onSurfaceVariant = LightOnSurfaceVariant,
    error = StatusOffline,
    onError = Color.White,
    errorContainer = Color(0xFFFEE2E2),
    onErrorContainer = Color(0xFF7F1D1D)
)

@Composable
fun MyApplicationTheme(
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val colorScheme = if (darkTheme) DarkColorScheme else LightColorScheme
    MaterialTheme(
        colorScheme = colorScheme,
        typography = Typography,
        content = content
    )
}
