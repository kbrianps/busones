package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.geo.haversineM
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.ItsSnapshot
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.StopNearby

class BusRepository(
    private val gtfs: GtfsAssets,
    private val its: ItsClient = ItsClient(),
) {
    @Volatile
    private var catalogCodes: Set<String>? = null

    fun lines(): List<LineSummary> = gtfs.lines()

    fun lineDetail(code: String): LineDetail? = gtfs.lineDetail(code)

    /**
     * Consulta o ITS pela linha e aplica a higiene local. Tenta variações
     * numéricas do código (ex.: "007" e "7") porque o feed nem sempre usa o
     * mesmo zero à esquerda do GTFS.
     */
    suspend fun fetchLine(line: LineDetail, previousBuses: List<Bus> = emptyList()): ItsSnapshot {
        val codes = catalogCodes ?: gtfs.lines().mapTo(HashSet()) { it.code }.also { catalogCodes = it }
        val candidates = serviceCodeCandidates(line.code, codes)
        var lastError: Throwable? = null
        var fallback: ItsSnapshot? = null
        for (code in candidates) {
            try {
                val page = its.fetchLine(code)
                val nowServer = System.currentTimeMillis() + page.serverOffsetMs
                val buses = cleanBuses(line, setOf(line.code, code), page.rows, nowServer, previousBuses = previousBuses)
                val snap = ItsSnapshot(
                    lineCode = line.code,
                    buses = buses,
                    fetchedAtMs = System.currentTimeMillis(),
                    serverOffsetMs = page.serverOffsetMs,
                    minuteUtc = page.minuteUtc,
                    providers = page.providers,
                )
                if (buses.isNotEmpty()) return snap
                if (fallback == null) fallback = snap
            } catch (t: Throwable) {
                lastError = t
            }
        }
        fallback?.let { return it }
        throw lastError ?: IllegalStateException("Sem resposta do ITS para ${line.code}")
    }

    fun nearbyStops(lat: Double, lon: Double, radiusM: Double = 700.0, limit: Int = 20): List<StopNearby> {
        val linesByStop = gtfs.stopLines()
        val here = Pt(lat, lon)
        return gtfs.stops().asSequence()
            .mapNotNull { stop ->
                val d = haversineM(here, Pt(stop.lat, stop.lon))
                if (d > radiusM) return@mapNotNull null
                val served = linesByStop[stop.id].orEmpty()
                if (served.isEmpty()) return@mapNotNull null
                StopNearby(stop.id, stop.name.ifBlank { "Ponto sem nome" }, stop.lat, stop.lon, d, served)
            }
            .sortedBy { it.distanceM }
            .take(limit)
            .toList()
    }
}
