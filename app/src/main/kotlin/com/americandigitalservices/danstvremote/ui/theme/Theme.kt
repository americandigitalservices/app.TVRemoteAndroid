package com.americandigitalservices.danstvremote.ui.theme

import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color

val RemoteBackground = Color(0xFF0F1117)
val RemoteSurface = Color(0xFF1B1F2B)
val RemoteSurfaceElevated = Color(0xFF262C3D)
val RemoteBorder = Color(0x3DFFFFFF)
val RemoteAccentCyan = Color(0xFF67C3FF)
val RemoteAccentGreen = Color(0xFF4ADE80)
val RemoteAccentRed = Color(0xFFF87171)
val RemoteTextPrimary = Color(0xFFF8FAFC)
val RemoteTextSecondary = Color(0xFFCBD5E1)

private val DansDarkColorScheme = darkColorScheme(
    primary = RemoteAccentCyan,
    onPrimary = Color(0xFF07131E),
    primaryContainer = Color(0xFF153852),
    onPrimaryContainer = Color(0xFFD9F0FF),
    secondary = Color(0xFFB580FF),
    onSecondary = Color(0xFF150826),
    background = RemoteBackground,
    onBackground = RemoteTextPrimary,
    surface = RemoteSurface,
    onSurface = RemoteTextPrimary,
    surfaceVariant = RemoteSurfaceElevated,
    onSurfaceVariant = RemoteTextSecondary,
    surfaceContainerLowest = Color(0xFF0B0D12),
    surfaceContainerLow = Color(0xFF141822),
    surfaceContainer = RemoteSurface,
    surfaceContainerHigh = Color(0xFF222736),
    surfaceContainerHighest = RemoteSurfaceElevated,
    outline = Color(0x66FFFFFF),
    outlineVariant = RemoteBorder,
    error = RemoteAccentRed,
    onError = Color(0xFF260808),
)

@Composable
fun DansTVRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = DansDarkColorScheme) {
        Surface(
            modifier = Modifier.fillMaxSize(),
            color = RemoteBackground,
            contentColor = RemoteTextPrimary,
            content = content,
        )
    }
}
