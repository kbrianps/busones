package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.geo.haversineM
import com.kbrianps.busones.core.geo.headingAlong
import com.kbrianps.busones.core.geo.pointAlong
import com.kbrianps.busones.core.geo.project
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.Resting
import com.kbrianps.busones.core.model.RouteGeometry

const val STOPPED_KMH = 3.0
private const val ON_ROUTE_M = 150.0
private const val AT_TERMINAL_M = 250.0
private const val FAR_FROM_ROUTE_M = 1_500.0
private const val GARAGE_STREET_M = 35.0
private const val PARKED_AFTER_MS = 3 * 60_000L
private const val ESTIMATE_MS = 90_000L
private const val ESTIMATE_ROUTE_M = 50.0

private val GARAGES = listOf(
    doubleArrayOf(-22.954096, -43.351612, -22.949245, -43.346931),
    doubleArrayOf(-22.816655, -43.189539, -22.81396, -43.186029),
    doubleArrayOf(-22.896425, -43.534164, -22.892652, -43.530653),
    doubleArrayOf(-22.817194, -43.283155, -22.814499, -43.279645),
    doubleArrayOf(-22.883489, -43.627195, -22.880794, -43.624854),
    doubleArrayOf(-22.93092, -43.255656, -22.928225, -43.25273),
    doubleArrayOf(-22.863008, -43.535919, -22.861391, -43.532994),
    doubleArrayOf(-22.890496, -43.293687, -22.887801, -43.291347),
    doubleArrayOf(-22.877021, -43.421239, -22.874865, -43.418314),
    doubleArrayOf(-22.818272, -43.303049, -22.816116, -43.300123),
    doubleArrayOf(-22.818811, -43.395495, -22.815577, -43.391984),
    doubleArrayOf(-22.885106, -43.496717, -22.88295, -43.493792),
    doubleArrayOf(-22.869475, -43.293687, -22.867319, -43.290177),
    doubleArrayOf(-22.902893, -43.556398, -22.900737, -43.554057),
    doubleArrayOf(-22.859774, -43.372091, -22.85654, -43.370335),
    doubleArrayOf(-22.86193, -43.356878, -22.859774, -43.354538),
    doubleArrayOf(-22.878099, -43.369165, -22.875943, -43.36741),
    doubleArrayOf(-22.881333, -43.358633, -22.879177, -43.356293),
    doubleArrayOf(-22.918523, -43.609057, -22.915828, -43.606716),
    doubleArrayOf(-22.903432, -43.298953, -22.901276, -43.297198),
    doubleArrayOf(-22.961103, -43.396665, -22.959486, -43.39491),
    doubleArrayOf(-22.897503, -43.561664, -22.895347, -43.559908),
    doubleArrayOf(-22.868397, -43.259166, -22.86678, -43.257996),
)

data class Spot(val at: Pt, val alongM: Double?, val headingDeg: Double?, val dirIndex: Int?)

fun onRoute(geom: RouteGeometry, alongM: Double, distanceM: Double): Boolean {
    val atEnd = alongM < 1 || alongM > geom.totalM - 1
    return distanceM <= if (atEnd) AT_TERMINAL_M else ON_ROUTE_M
}

private fun inGarage(lat: Double, lon: Double): Boolean =
    GARAGES.any { (south, west, north, east) -> lat in south..north && lon in west..east }

fun restingPlace(line: LineDetail?, fix: RawFix, movedAtMs: Long): Resting? {
    val routes = line?.dirs.orEmpty()
        .filter { it.geometry.points.size >= 2 }
        .mapNotNull { dir -> dir.geometry.project(fix.lat, fix.lon)?.let { dir.geometry to it } }
    if (routes.isEmpty()) return null
    val nearest = routes.minOf { it.second.distanceM }
    if (nearest > GARAGE_STREET_M && inGarage(fix.lat, fix.lon)) return Resting.GARAGE
    if (routes.any { (geom, proj) -> onRoute(geom, proj.alongM, proj.distanceM) }) return null
    return if (nearest > FAR_FROM_ROUTE_M || fix.fixAtMs - movedAtMs > PARKED_AFTER_MS) Resting.AWAY else null
}

fun paceMs(fix: RawFix, alongM: Double?, dirIndex: Int?, previous: Bus?): Double {
    val now = (fix.speedKmh ?: 0.0) / 3.6
    if (alongM == null) return 0.0
    if (previous != null && previous.dirIndex == dirIndex && previous.alongM != null) {
        val seconds = (fix.fixAtMs - previous.fixAtMs) / 1000.0
        if (seconds == 0.0) return previous.paceMs
        val recent = (alongM - previous.alongM).coerceAtLeast(0.0) / seconds
        if (seconds in 10.0..120.0 && recent <= 25) return recent * 0.6 + now * 0.3
    }
    return now * 0.9
}

fun reading(bus: Bus): Spot = Spot(Pt(bus.lat, bus.lon), null, bus.headingDeg, bus.dirIndex)

fun estimatePosition(line: LineDetail, bus: Bus, serverNowMs: Long): Spot {
    val dir = bus.dirIndex?.let { line.dirs.getOrNull(it) }
    if (dir == null || bus.idle != null || bus.alongM == null || (bus.routeM ?: 0.0) > ESTIMATE_ROUTE_M) return reading(bus)
    val seconds = (serverNowMs - bus.fixAtMs).coerceIn(0L, ESTIMATE_MS) / 1000.0
    val alongM = (bus.alongM + bus.paceMs * seconds).coerceAtMost(dir.geometry.totalM)
    return Spot(pointAlong(dir.geometry, alongM), alongM, headingAlong(dir.geometry, alongM), bus.dirIndex)
}

fun glide(shown: Spot?, target: Spot): Spot {
    if (shown == null || shown.dirIndex != target.dirIndex) return target
    val gap = haversineM(shown.at, target.at)
    if (gap > 400) return target
    if (shown.alongM != null && target.alongM != null && shown.alongM > target.alongM && gap < 60) return shown
    fun mix(a: Double, b: Double) = a + (b - a) * 0.25
    return target.copy(
        at = Pt(mix(shown.at.lat, target.at.lat), mix(shown.at.lon, target.at.lon)),
        alongM = if (shown.alongM != null && target.alongM != null) mix(shown.alongM, target.alongM) else target.alongM,
    )
}
