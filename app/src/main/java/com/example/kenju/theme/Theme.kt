package com.example.kenju.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable

private val KenjuDarkScheme = darkColorScheme(
    primary = AccentBlue,
    onPrimary = TextPrimary,
    background = DarkBackground,
    onBackground = TextPrimary,
    surface = DarkSurface,
    onSurface = TextPrimary,
    surfaceVariant = DarkSurfaceVariant,
    onSurfaceVariant = TextSecondary,
    error = ErrorRed,
    onError = TextPrimary
)

@Composable
fun KenjuTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = KenjuDarkScheme,
        content = content
    )
}
