package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineDir

const val MAX_PINNED_BUSES = 3

data class PinnedBus(val line: String, val id: String)

data class LiveLine(val line: LineDetail, val buses: List<Bus>, val failed: Boolean = false)

data class MapBus(val line: LineDetail, val bus: Bus, val pinned: Boolean)

fun watchedLines(favorites: List<String>, pinnedBuses: List<PinnedBus>): List<String> =
    (favorites + pinnedBuses.map { it.line }).distinct()

fun togglePinnedBus(pinnedBuses: List<PinnedBus>, line: String, id: String): List<PinnedBus>? = when {
    pinnedBuses.any { it.id == id } -> pinnedBuses.filter { it.id != id }
    pinnedBuses.size >= MAX_PINNED_BUSES -> null
    else -> pinnedBuses + PinnedBus(line, id)
}

val LINE_PALETTE = listOf(
    0xFF1557D6, 0xFF0B8A3E, 0xFFC27C00, 0xFF7B2CBF, 0xFF0891B2, 0xFFC026D3,
    0xFF7A4A21, 0xFF111827, 0xFF6B7A00, 0xFF5B6770, 0xFF1E3A8A, 0xFF0F9D76,
).map { it.toInt() }

fun isReddish(argb: Int): Boolean {
    val r = argb shr 16 and 0xFF
    return r > 120 && (argb shr 8 and 0xFF) < r * 0.45 && (argb and 0xFF) < r * 0.62
}

fun assignColors(previous: Map<String, Int>, codes: List<String>): Map<String, Int> {
    val next = LinkedHashMap<String, Int>()
    for (code in codes) {
        val slot = previous[code] ?: continue
        if (slot in LINE_PALETTE.indices && slot !in next.values) next[code] = slot
    }
    for (code in codes) {
        if (code !in next) next[code] = LINE_PALETTE.indices.firstOrNull { it !in next.values } ?: 0
    }
    return next
}

data class Destination(val index: Int, val name: String)

fun LineDir.destination(): String =
    if (circular) "Circular" else headsign.trim().replace(Regex("^Terminal "), "Term. ")

fun LineDetail.destinations(): List<Destination> = dirs
    .map { Destination(it.index, it.destination()) }
    .filter { it.name.isNotEmpty() }
    .distinctBy { it.name }

fun LineDetail.goesTo(dirIndex: Int?, chosen: Int?): Boolean {
    if (chosen == null || dirIndex == null || dirIndex == chosen) return true
    val name = dirs.getOrNull(chosen)?.destination() ?: return true
    return name.isNotEmpty() && dirs.getOrNull(dirIndex)?.destination() == name
}

fun Bus.isSilent(serverNowMs: Long): Boolean = serverNowMs - fixAtMs > SILENT_AFTER_MS

fun overviewRoutes(
    live: Map<String, LiveLine>,
    favorites: List<String>,
    pinnedBuses: List<PinnedBus>,
    dirChoice: Map<String, Int>,
): List<Pair<LineDetail, LineDir>> = watchedLines(favorites, pinnedBuses).flatMap { code ->
    val entry = live[code] ?: return@flatMap emptyList()
    val pinnedDirs = entry.buses.filter { bus -> pinnedBuses.any { it.id == bus.id } }.mapNotNull { it.dirIndex }
    entry.line.dirs.filter { dir ->
        dir.index in pinnedDirs || (code in favorites && entry.line.goesTo(dir.index, dirChoice[code]))
    }.map { entry.line to it }
}

fun overviewBuses(
    live: Map<String, LiveLine>,
    favorites: List<String>,
    pinnedBuses: List<PinnedBus>,
    dirChoice: Map<String, Int>,
    serverNowMs: Long,
): List<MapBus> = watchedLines(favorites, pinnedBuses).flatMap { code ->
    val entry = live[code] ?: return@flatMap emptyList()
    entry.buses.mapNotNull { bus ->
        val pinned = pinnedBuses.any { it.id == bus.id }
        if (bus.idle != null || serverNowMs - bus.fixAtMs > MAX_FIX_AGE_MS || (!pinned && (code !in favorites || !entry.line.goesTo(bus.dirIndex, dirChoice[code])))) null
        else MapBus(entry.line, bus, pinned)
    }
}
