package com.roomsweep.app.ui

import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color

val Ink = Color(0xFF0B0F14)
val Panel = Color(0xFF141B23)
val PanelHi = Color(0xFF1C2631)
val Signal = Color(0xFF39FF88)
val Amber = Color(0xFFFFB020)
val Danger = Color(0xFFFF4D5E)
val Muted = Color(0xFF8A99A8)
val Paper = Color(0xFFE6EDF3)

private val Scheme = darkColorScheme(
    primary = Signal,
    onPrimary = Ink,
    secondary = Amber,
    onSecondary = Ink,
    background = Ink,
    onBackground = Paper,
    surface = Panel,
    onSurface = Paper,
    surfaceVariant = PanelHi,
    onSurfaceVariant = Muted,
    error = Danger,
)

@Composable
fun RoomSweepTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = Scheme, typography = Typography(), content = content)
}
