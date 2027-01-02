package com.kbrianps.busones.ui

import com.kbrianps.busones.core.model.StopGroup
import androidx.compose.ui.graphics.Color
import com.kbrianps.busones.core.data.LINE_PALETTE
import com.kbrianps.busones.core.data.LiveLine
import com.kbrianps.busones.core.data.PinnedBus
import com.kbrianps.busones.core.data.isReddish
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.StopNearby

enum class Overlay { NONE, LINE, NEARBY, SETTINGS }

data class Place(val at: Pt, val name: String)

data class MapCommand(
    val kind: Kind,
    val nonce: Long,
    val lineCode: String? = null,
    val dirIndex: Int? = null,
    val lat: Double? = null,
    val lon: Double? = null,
) {
    enum class Kind { FIT_LINE, FIT_BUSES, CENTER_USER, CENTER_POINT, CENTER_BUS }
}

data class BusonesUiState(
    val catalogReady: Boolean = false,
    val catalog: List<LineSummary> = emptyList(),
    val query: String = "",
    val suggestions: List<LineSummary> = emptyList(),
    val stopSuggestions: List<StopGroup> = emptyList(),
    val stopsFirst: Boolean = false,
    val favorites: List<String> = emptyList(),
    val pinnedBuses: List<PinnedBus> = emptyList(),
    val dirChoice: Map<String, Int> = emptyMap(),
    val colorSlots: Map<String, Int> = emptyMap(),
    val showRoutes: Boolean = false,
    val showNumbers: Boolean = false,
    val live: Map<String, LiveLine> = emptyMap(),
    val selectedLine: LineDetail? = null,
    val selectedDirIndex: Int? = null,
    val buses: List<Bus> = emptyList(),
    val fetching: Boolean = false,
    val error: String? = null,
    val offline: Boolean = false,
    val notice: String? = null,
    val serverOffsetMs: Long = 0L,
    val lastFetchedAtMs: Long? = null,
    val minuteUtc: String? = null,
    val overlay: Overlay = Overlay.NONE,
    val details: Boolean = false,
    val selectedCode: String? = null,
    val selectedBusId: String? = null,
    val selectedStopId: String? = null,
    val nearbyStops: List<StopNearby> = emptyList(),
    val nearbyLoading: Boolean = false,
    val place: Place? = null,
    val userLocation: Pt? = null,
    val mapCommand: MapCommand? = null,
    val lineTab: Int = 0,
    val maxFavorites: Int = 9,
) {
    fun lineColors(code: String, officialArgb: Int?, officialTextArgb: Int?): Pair<Color, Color> {
        val own = colorSlots[code]?.let { LINE_PALETTE.getOrNull(it) }
        if (own != null) return Color(own) to Color.White
        if (officialArgb != null && isReddish(officialArgb)) return Color(LINE_PALETTE[0]) to Color.White
        return Color(officialArgb ?: 0xFF10222E.toInt()) to Color(officialTextArgb ?: 0xFFFFFFFF.toInt())
    }
}
