package com.kbrianps.busones.core.model

/** Ponto geográfico simples, independente do SDK de mapa. */
data class Pt(val lat: Double, val lon: Double)

/** Item do catálogo offline (derivado do GTFS oficial da SMTR). */
data class LineSummary(
    val code: String,
    val name: String,
    val type: Int,
    val colorArgb: Int,
    val textColorArgb: Int,
)

data class StopItem(
    val id: String,
    val lat: Double,
    val lon: Double,
    val name: String,
    val distM: Double,
    val note: String,
)

/** Geometria de um sentido com distância acumulada em metros. */
data class RouteGeometry(
    val points: List<Pt>,
    val cumulativeM: DoubleArray,
    val totalM: Double,
)

data class LineDir(
    val index: Int,
    val dirId: Int,
    val circular: Boolean,
    val headsign: String,
    val lengthM: Double,
    val shapeId: String,
    val plannedKmh: Double?,
    val geometry: RouteGeometry,
    val stops: List<StopItem>,
    val freq: List<List<Int>> = emptyList(),
)

data class LineDetail(
    val code: String,
    val name: String,
    val type: Int,
    val colorArgb: Int,
    val textColorArgb: Int,
    val dirs: List<LineDir>,
)

data class StopGroup(
    val id: String,
    val key: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val lines: List<String>,
)

data class StopNearby(
    val id: String,
    val name: String,
    val lat: Double,
    val lon: Double,
    val distanceM: Double,
    val lines: List<String>,
)

/** Um veículo já higienizado e associado ao traçado quando possível. */
data class Bus(
    val id: String,
    val lineCode: String,
    val vendor: String,
    val mode: String,
    val sentido: String,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double?,
    val bearingDeg: Double?,
    val shapeId: String,
    val directionId: Int?,
    val fixAtMs: Long,
    val dirIndex: Int?,
    val alongM: Double?,
    val nextStop: StopItem?,
    val distanceToNextStopM: Double?,
    val stopsToNext: Int?,
    val headingDeg: Double? = null,
    val routeM: Double? = null,
    val paceMs: Double = 0.0,
    val movedAtMs: Long = 0L,
    val idle: Resting? = null,
)

enum class Resting { GARAGE, AWAY }

data class ItsSnapshot(
    val lineCode: String,
    val buses: List<Bus>,
    val fetchedAtMs: Long,
    val serverOffsetMs: Long,
    val minuteUtc: String?,
    val providers: Map<String, String>,
)
