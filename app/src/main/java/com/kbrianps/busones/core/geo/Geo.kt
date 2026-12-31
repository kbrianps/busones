package com.kbrianps.busones.core.geo

import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineDir
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.RouteGeometry
import com.kbrianps.busones.core.model.StopItem
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.max
import kotlin.math.min
import kotlin.math.sin
import kotlin.math.sqrt

/** Decodifica o polyline no formato do Google (mesmo usado pelo export do busones). */
fun decodePolyline(encoded: String): List<Pt> {
    if (encoded.isEmpty()) return emptyList()
    val out = ArrayList<Pt>()
    var i = 0
    var lat = 0
    var lon = 0
    while (i < encoded.length) {
        var values = IntArray(2)
        for (k in 0..1) {
            var result = 0
            var shift = 0
            var b: Int
            do {
                if (i >= encoded.length) return out
                b = encoded[i++].code - 63
                result = result or ((b and 0x1f) shl shift)
                shift += 5
            } while (b >= 0x20)
            values[k] = if ((result and 1) != 0) (result shr 1).inv() else (result shr 1)
        }
        lat += values[0]
        lon += values[1]
        out.add(Pt(lat / 100_000.0, lon / 100_000.0))
    }
    return out
}

private const val EARTH_M_PER_DEG = 111_320.0

fun haversineM(a: Pt, b: Pt): Double {
    val p = Math.toRadians(1.0)
    val dLat = (b.lat - a.lat) * p
    val dLon = (b.lon - a.lon) * p
    val x = sin(dLat / 2) * sin(dLat / 2) +
        cos(a.lat * p) * cos(b.lat * p) * sin(dLon / 2) * sin(dLon / 2)
    return 2 * 6_371_000.0 * atan2(sqrt(x), sqrt(1 - x))
}

fun buildGeometry(points: List<Pt>): RouteGeometry {
    if (points.isEmpty()) return RouteGeometry(emptyList(), DoubleArray(0), 0.0)
    val cum = DoubleArray(points.size)
    for (i in 1 until points.size) {
        cum[i] = cum[i - 1] + haversineM(points[i - 1], points[i])
    }
    return RouteGeometry(points, cum, cum.last())
}

data class Projection(val alongM: Double, val distanceM: Double)

/**
 * Projeta um ponto sobre o polyline em coordenadas planas locais e devolve
 * a distância percorrida ao longo do traçado e a distância até ele.
 */
fun RouteGeometry.project(lat: Double, lon: Double, prevAlongM: Double? = null): Projection? {
    if (points.size < 2) return null
    val lat0 = Math.toRadians(lat)
    val kx = EARTH_M_PER_DEG * cos(lat0)
    val ky = EARTH_M_PER_DEG
    val px = (lon - points[0].lon) * kx
    val py = (lat - points[0].lat) * ky

    // 1ª passada: menor distância ao traçado.
    var minDist = Double.MAX_VALUE
    for (i in 1 until points.size) {
        val ax = (points[i - 1].lon - points[0].lon) * kx
        val ay = (points[i - 1].lat - points[0].lat) * ky
        val bx = (points[i].lon - points[0].lon) * kx
        val by = (points[i].lat - points[0].lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 1e-9) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val qx = ax + t * dx
        val qy = ay + t * dy
        val d = hypot(px - qx, py - qy)
        if (d < minDist) minDist = d
    }

    // 2ª passada: em trechos sobrepostos, prefere o ramo mais perto do
    // progresso anterior do mesmo veículo (continuidade), não o sorteado.
    var bestAlong = 0.0
    var bestDist = Double.MAX_VALUE
    var bestGap = Double.MAX_VALUE
    for (i in 1 until points.size) {
        val ax = (points[i - 1].lon - points[0].lon) * kx
        val ay = (points[i - 1].lat - points[0].lat) * ky
        val bx = (points[i].lon - points[0].lon) * kx
        val by = (points[i].lat - points[0].lat) * ky
        val dx = bx - ax
        val dy = by - ay
        val len2 = dx * dx + dy * dy
        val t = if (len2 <= 1e-9) 0.0 else (((px - ax) * dx + (py - ay) * dy) / len2).coerceIn(0.0, 1.0)
        val qx = ax + t * dx
        val qy = ay + t * dy
        val d = hypot(px - qx, py - qy)
        if (prevAlongM != null && d > minDist + 40.0) continue
        val segLen = cumulativeM[i] - cumulativeM[i - 1]
        val along = (cumulativeM[i - 1] + t * segLen).coerceIn(0.0, totalM)
        if (prevAlongM != null) {
            val gap = abs(along - prevAlongM)
            if (gap < bestGap || (gap == bestGap && d < bestDist)) {
                bestAlong = along
                bestDist = d
                bestGap = gap
            }
        } else if (d < bestDist) {
            bestAlong = along
            bestDist = d
        }
    }
    if (bestDist == Double.MAX_VALUE) return null
    return Projection(bestAlong, bestDist)
}

/** Próxima parada do sentido a partir da posição percorrida no traçado. */
fun nextStopAlong(stops: List<StopItem>, alongM: Double): Pair<StopItem, Int>? {
    if (stops.isEmpty()) return null
    var idx = stops.indexOfFirst { it.distM >= alongM - 2.0 }
    if (idx < 0) idx = stops.lastIndex
    // Quantas paradas faltam até o alvo: a próxima conta como 1.
    val target = stops[idx]
    val stopsTo = stops.count { it.distM > alongM + 2.0 && it.distM <= target.distM + 0.5 }
        .coerceAtLeast(1)
    return target to stopsTo
}

fun stopsAway(stops: List<StopItem>, targetIndex: Int, alongM: Double): Int? {
    if (targetIndex !in stops.indices) return null
    val target = stops[targetIndex]
    if (target.distM < alongM - 2.0) return null // já passou
    return stops.count { it.distM > alongM + 2.0 && it.distM <= target.distM + 0.5 }
        .coerceAtLeast(1)
}

fun bearingDeg(a: Pt, b: Pt): Double {
    val lat1 = Math.toRadians(a.lat)
    val lat2 = Math.toRadians(b.lat)
    val dLon = Math.toRadians(b.lon - a.lon)
    val y = sin(dLon) * cos(lat2)
    val x = cos(lat1) * sin(lat2) - sin(lat1) * cos(lat2) * cos(dLon)
    return (Math.toDegrees(atan2(y, x)) + 360.0) % 360.0
}

/** Distância angular mínima entre dois rumos, em graus. */
fun bearingDelta(a: Double, b: Double): Double {
    val d = abs(a - b) % 360.0
    return min(d, 360.0 - d)
}

private fun chooseNearestDir(candidates: List<LineDir>, lat: Double?, lon: Double?): Int? {
    if (lat == null || lon == null) return null
    var bestIndex: Int? = null
    var bestDist = Double.MAX_VALUE
    for (dir in candidates) {
        if (dir.geometry.points.size < 2) continue
        val proj = dir.geometry.project(lat, lon) ?: continue
        if (proj.distanceM < bestDist) {
            bestDist = proj.distanceM
            bestIndex = dir.index
        }
    }
    return bestIndex
}

fun lineDirForBus(
    line: LineDetail?,
    shapeId: String,
    directionId: Int?,
    sentido: String,
    lat: Double? = null,
    lon: Double? = null,
): Int? {
    if (line == null || line.dirs.isEmpty()) return null
    if (line.dirs.size == 1) return 0
    val byDirection = if (directionId != null) line.dirs.filter { it.dirId == directionId } else emptyList()
    val bySentido = when (sentido.lowercase()) {
        "ida" -> line.dirs.filter { it.dirId == 0 }
        "volta" -> line.dirs.filter { it.dirId == 1 }
        "circular" -> line.dirs.filter { it.circular }
        else -> emptyList()
    }
    val directional = byDirection.ifEmpty { bySentido }
    if (directional.isNotEmpty()) {
        // O shape_id do ITS às vezes vem de outro fornecedor com id de shape de
        // outro sentido; o sentido do feed manda e o shape_id só desempata
        // variantes dentro desse sentido.
        if (shapeId.isNotEmpty()) {
            val exact = directional.firstOrNull { it.shapeId.equals(shapeId, ignoreCase = true) }
            if (exact != null) return exact.index
        }
        if (directional.size == 1) return directional[0].index
        return chooseNearestDir(directional, lat, lon) ?: directional[0].index
    }
    if (shapeId.isNotEmpty()) {
        val exact = line.dirs.firstOrNull { it.shapeId.equals(shapeId, ignoreCase = true) }
        if (exact != null) return exact.index
    }
    return chooseNearestDir(line.dirs, lat, lon) ?: 0
}

/** Normaliza texto para busca: minúsculas e sem acentos. */
fun normalizeSearch(s: String): String {
    val n = java.text.Normalizer.normalize(s, java.text.Normalizer.Form.NFD)
    return n.replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "").lowercase().trim()
}

fun matchLines(lines: List<com.kbrianps.busones.core.model.LineSummary>, query: String): List<com.kbrianps.busones.core.model.LineSummary> {
    val q = normalizeSearch(query)
    if (q.isEmpty()) return emptyList()
    val compact = q.replace(" ", "")
    return lines.asSequence()
        .filter { normalizeSearch(it.code).contains(compact) || normalizeSearch(it.name).contains(q) }
        .sortedWith(
            compareBy<com.kbrianps.busones.core.model.LineSummary> {
                when {
                    normalizeSearch(it.code) == compact -> 0
                    normalizeSearch(it.code).startsWith(compact) -> 1
                    else -> 2
                }
            }.thenBy { it.code.length }.thenBy { it.code }
        )
        .toList()
}

private fun pointAlong(geom: RouteGeometry, alongM: Double): Pt {
    val target = alongM.coerceIn(0.0, geom.totalM)
    val i = geom.cumulativeM.indexOfFirst { it >= target }
    if (i <= 0) return geom.points[0]
    val span = geom.cumulativeM[i] - geom.cumulativeM[i - 1]
    val t = if (span > 0) (target - geom.cumulativeM[i - 1]) / span else 0.0
    val a = geom.points[i - 1]
    val b = geom.points[i]
    return Pt(a.lat + (b.lat - a.lat) * t, a.lon + (b.lon - a.lon) * t)
}

fun headingAlong(geom: RouteGeometry, alongM: Double): Double? {
    if (geom.points.size < 2) return null
    val a = pointAlong(geom, alongM - 30)
    val b = pointAlong(geom, alongM + 60)
    val dx = (b.lon - a.lon) * kotlin.math.cos(Math.toRadians(a.lat))
    val dy = b.lat - a.lat
    if (kotlin.math.hypot(dx, dy) < 1e-7) return null
    return (Math.toDegrees(kotlin.math.atan2(dx, dy)) + 360) % 360
}
