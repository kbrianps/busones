package com.kbrianps.busones.ui.theme

import androidx.compose.material3.LocalTextStyle
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.ProvideTextStyle
import androidx.compose.material3.lightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.unit.sp

val Ink = Color(0xFF10222E)
val ActionBlue = Color(0xFF1557D6)
val LiveAmber = Color(0xFFFFC400)
val NeutralBlue = Color(0xFF303F9F)
val BusGreen = Color(0xFF188038)

private val LightColors = lightColorScheme(
    primary = Ink,
    onPrimary = Color.White,
    primaryContainer = Color(0xFFEEF2F4),
    onPrimaryContainer = Ink,
    secondary = Color(0xFF0F8471),
    onSecondary = Color.White,
    tertiary = LiveAmber,
    onTertiary = Color.Black,
    background = Color(0xFFF4F5F3),
    onBackground = Ink,
    surface = Color.White,
    onSurface = Ink,
    surfaceVariant = Color(0xFFEEF2F4),
    onSurfaceVariant = Color(0xFF566672),
    outline = Color(0xFFDCE3E7),
    error = Color(0xFFC5221F),
    onError = Color.White,
)

@Composable
fun BusonesTheme(content: @Composable () -> Unit) {
    MaterialTheme(colorScheme = LightColors) {
        ProvideTextStyle(LocalTextStyle.current.copy(letterSpacing = 0.sp), content)
    }
}
