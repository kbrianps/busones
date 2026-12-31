package com.kbrianps.busones.ui

import androidx.compose.ui.graphics.Color
import kotlin.math.roundToInt

fun formatDistance(meters: Double): String {
    if (meters.isNaN() || meters < 0) return "—"
    return if (meters < 1000) "${meters.roundToInt()} m"
    else String.format(java.util.Locale.forLanguageTag("pt-BR"), "%.1f km", meters / 1000.0)
}

fun formatAge(ageMs: Long): String {
    val sec = (ageMs / 1000).coerceAtLeast(0)
    return if (sec < 60) "$sec s" else "${sec / 60}:${(sec % 60).toString().padStart(2, '0')}"
}

fun formatSpeed(kmh: Double?): String =
    if (kmh == null || !kmh.isFinite()) "—" else "${kmh.roundToInt()} km/h"

fun argbColor(argb: Int): Color = Color(argb)

fun readableLineColor(argb: Int): Color {
    // Cor oficial da linha; em tema escuro um leve clareamento mantém contraste.
    return Color(argb)
}
