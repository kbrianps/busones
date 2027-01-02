package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.geo.haversineM
import com.kbrianps.busones.core.geo.normalizeSearch
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.StopGroup
import com.kbrianps.busones.core.model.StopItem
import com.kbrianps.busones.core.model.StopNearby

private const val SAME_STOP_M = 300.0

fun stopGroups(stops: List<StopItem>, stopLines: Map<String, List<String>>): List<StopGroup> {
    val byName = LinkedHashMap<String, MutableList<StopGroup>>()
    for (stop in stops) {
        val lines = stopLines[stop.id].orEmpty()
        val key = normalizeSearch(stop.name)
        if (lines.isEmpty() || key.isEmpty()) continue
        val same = byName.getOrPut(key) { mutableListOf() }
        val at = same.indexOfFirst { haversineM(Pt(it.lat, it.lon), Pt(stop.lat, stop.lon)) <= SAME_STOP_M }
        if (at >= 0) same[at] = same[at].copy(lines = (same[at].lines + lines).distinct())
        else same += StopGroup(stop.id, key, stop.name, stop.lat, stop.lon, lines)
    }
    return byName.values.flatten()
}

fun mergeSameName(nearest: List<StopNearby>): List<StopNearby> =
    nearest.groupBy { normalizeSearch(it.name) }.values.map { same ->
        same.first().copy(lines = same.flatMap { it.lines }.distinct())
    }

fun matchStops(groups: List<StopGroup>, query: String, limit: Int = 5): List<StopGroup> {
    val q = normalizeSearch(query)
    if (q.length < 3) return emptyList()
    return groups.filter { q in it.key }.sortedWith(
        compareBy<StopGroup> {
            when {
                it.key == q -> 0
                it.key.startsWith(q) -> 1
                " $q" in it.key -> 2
                else -> 3
            }
        }.thenByDescending { it.lines.size }.thenBy { it.name }
    ).take(limit)
}

fun stopsFirst(lines: List<LineSummary>, query: String): Boolean {
    val compact = normalizeSearch(query).replace(" ", "")
    return lines.none { normalizeSearch(it.code).startsWith(compact) }
}

fun linesPreview(lines: List<String>): String {
    val rest = lines.size - 4
    val verb = if (lines.size == 1) "Passa" else "Passam"
    return "$verb ${lines.take(4).joinToString(", ")}${if (rest > 0) " e mais $rest" else ""}"
}
