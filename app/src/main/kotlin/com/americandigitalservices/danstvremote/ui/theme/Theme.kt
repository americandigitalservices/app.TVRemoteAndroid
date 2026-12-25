package com.americandigitalservices.danstvremote.ui.theme

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val RemoteBackground = Color(0xFF17171C)
val RemoteSurface = Color(0xFF21222A)
val RemoteSurfaceElevated = Color(0xFF2A2B35)
val RemoteBorder = Color(0x22FFFFFF)
val RemoteAccentCyan = Color(0xFF58B6FF)
val RemoteAccentGreen = Color(0xFF34D399)
val RemoteAccentRed = Color(0xFFF87171)

private val DansDarkColorScheme = darkColorScheme(
    primary = RemoteAccentCyan,
    onPrimary = Color(0xFF0A111A),
    secondary = Color(0xFFA86BFF),
    background = RemoteBackground,
    surface = RemoteSurface,
    surfaceVariant = RemoteSurfaceElevated,
    onBackground = Color.White,
    onSurface = Color.White,
    onSurfaceVariant = Color(0xFFB4B8C5),
    outline = RemoteBorder,
)

@Composable
fun DansTVRemoteTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = DansDarkColorScheme,
        content = content,
    )
}
