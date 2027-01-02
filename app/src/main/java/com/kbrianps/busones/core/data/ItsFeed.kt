package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.geo.headingAlong
import com.kbrianps.busones.core.geo.lineDirForBus
import com.kbrianps.busones.core.geo.nextStopAlong
import com.kbrianps.busones.core.geo.project
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.contentOrNull
import java.time.Instant

/** Linha crua do feed ITS da SMTR (API GPS 2.0). */
data class RawFix(
    val id: String,
    val vendor: String,
    val mode: String,
    val service: String,
    val sentido: String,
    val lat: Double,
    val lon: Double,
    val speedKmh: Double?,
    val bearingDeg: Double?,
    val shapeId: String,
    val directionId: Int?,
    val fixAtMs: Long,
    val quality: String,
)

data class ItsPage(
    val rows: List<RawFix>,
    val minuteUtc: String?,
    val providers: Map<String, String>,
    val nextCursor: String?,
    val serverOffsetMs: Long,
)

const val MAX_FIX_AGE_MS: Long = 10 * 60_000L
const val SILENT_AFTER_MS: Long = 2 * 60_000L

private val json = Json { isLenient = true }

fun parseIsoMs(raw: String?): Long? {
    val s = raw?.trim()?.takeIf { it.isNotEmpty() } ?: return null
    return runCatching { Instant.parse(s).toEpochMilli() }.getOrNull()
}

fun parseItsPage(body: String, serverOffsetMs: Long = 0L): ItsPage {
    val root = json.parseToJsonElement(body).jsonObject
    val minute = root["minuto_utc"]?.jsonPrimitive?.contentOrNull
    val providers = (root["providers_status"] as? JsonObject)?.mapValues { (_, v) ->
        v.jsonPrimitive.contentOrNull ?: v.toString()
    }.orEmpty()
    val cursor = root["next_cursor"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
    val rows = (root["data"] as? JsonArray).orEmpty().mapNotNull { el ->
        val o = el as? JsonObject ?: return@mapNotNull null
        val id = o["id_veiculo"]?.jsonPrimitive?.contentOrNull?.trim().orEmpty()
        if (id.isEmpty()) return@mapNotNull null
        val lat = o["latitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        val lon = o["longitude"]?.jsonPrimitive?.doubleOrNull ?: return@mapNotNull null
        if (!lat.isFinite() || !lon.isFinite() || lat !in -90.0..90.0 || lon !in -180.0..180.0) return@mapNotNull null
        val fixAt = parseIsoMs(o["datetime"]?.jsonPrimitive?.contentOrNull) ?: return@mapNotNull null
        RawFix(
            id = id,
            vendor = o["fornecedor"]?.jsonPrimitive?.contentOrNull ?: "",
            mode = o["modo"]?.jsonPrimitive?.contentOrNull?.lowercase() ?: "",
            service = o["servico"]?.jsonPrimitive?.contentOrNull?.trim() ?: "",
            sentido = o["sentido"]?.jsonPrimitive?.contentOrNull?.trim() ?: "",
            lat = lat,
            lon = lon,
            speedKmh = o["velocidade"]?.jsonPrimitive?.doubleOrNull,
            bearingDeg = o["direcao"]?.jsonPrimitive?.doubleOrNull,
            shapeId = o["shape_id"]?.jsonPrimitive?.contentOrNull?.trim() ?: "",
            directionId = o["direction_id"]?.jsonPrimitive?.intOrNull,
            fixAtMs = fixAt,
            quality = o["qualidade_sinal"]?.jsonPrimitive?.contentOrNull ?: "",
        )
    }
    return ItsPage(rows, minute, providers, cursor, serverOffsetMs)
}

/**
 * Variações numéricas do código de serviço para consultar o ITS.
 * Só considera uma variação que NÃO seja outra linha do catálogo: "010" e "10"
 * são linhas diferentes no Rio, então "010" nunca deve cair em "10".
 */
fun serviceCodeCandidates(lineCode: String, catalogCodes: Set<String>): List<String> {
    val code = lineCode.trim()
    val out = linkedSetOf(code)
    if (code.isNotEmpty() && code.all { it.isDigit() }) {
        val trimmed = code.trimStart('0')
        if (trimmed.isNotEmpty() && trimmed != code && trimmed !in catalogCodes) out += trimmed
        val padded = code.padStart(3, '0')
        if (padded != code && padded !in catalogCodes) out += padded
    }
    return out.toList()
}

/**
 * Regras de higiene do lado do cliente, espelhando o que o backend busones
 * aprendeu da operação:
 *  - só ônibus/BRT do serviço pedido;
 *  - um registro por veículo (fica o fix mais novo; empate prefere shape);
 *  - corte de idade de 5 min (fix antigo não vira ônibus fantasma no mapa);
 *  - sentido vem do shape_id/direction_id/sentido do feed, nunca de dois polls;
 *  - posição ao longo do traçado e próxima parada são derivadas do GTFS.
 */
fun cleanBuses(
    line: LineDetail?,
    acceptedCodes: Set<String>,
    raw: List<RawFix>,
    nowMs: Long,
    maxAgeMs: Long = MAX_FIX_AGE_MS,
    previousBuses: List<Bus> = emptyList(),
): List<Bus> {
    val accepted = acceptedCodes.map { it.trim().lowercase() }.filter { it.isNotEmpty() }.toSet()
    val previousById = HashMap<String, Bus>(previousBuses.size)
    for (b in previousBuses) previousById[b.id] = b
    val byVehicle = HashMap<String, RawFix>()
    for (f in raw) {
        if (f.mode !in setOf("onibus", "brt") && f.mode.isNotEmpty()) continue
        if (accepted.isNotEmpty() && f.service.lowercase() !in accepted) continue
        val prev = byVehicle[f.id]
        if (prev == null || isBetterFix(f, prev)) byVehicle[f.id] = f
    }
    val out = ArrayList<Bus>()
    for (f in byVehicle.values) {
        val age = nowMs - f.fixAtMs
        if (age > maxAgeMs) continue
        if (age < -60_000L) continue // relógio absurdo no futuro
        val dirIndex = lineDirForBus(line, f.shapeId, f.directionId, f.sentido, f.lat, f.lon)
        val dir = line?.dirs?.getOrNull(dirIndex ?: -1)
        val prev = previousById[f.id]
        var alongM: Double? = null
        var routeM: Double? = null
        var nextStop = null as com.kbrianps.busones.core.model.StopItem?
        var mToNext: Double? = null
        var stopsTo: Int? = null
        if (dir != null && dir.geometry.points.size >= 2) {
            val prevAlong = if (prev != null && prev.dirIndex == dirIndex) prev.alongM else null
            val proj = dir.geometry.project(f.lat, f.lon, prevAlong)
            if (proj != null && onRoute(dir.geometry, proj.alongM, proj.distanceM)) {
                alongM = proj.alongM
                routeM = proj.distanceM
                val next = nextStopAlong(dir.stops, alongM)
                if (next != null) {
                    nextStop = next.first
                    stopsTo = next.second
                    mToNext = (next.first.distM - alongM).coerceAtLeast(0.0)
                }
            }
        }
        val moving = f.speedKmh == null || f.speedKmh > STOPPED_KMH
        val movedAtMs = if (moving) f.fixAtMs else prev?.movedAtMs ?: 0L
        out.add(
            Bus(
                id = f.id,
                lineCode = line?.code ?: f.service,
                vendor = f.vendor,
                mode = f.mode,
                sentido = f.sentido,
                lat = f.lat,
                lon = f.lon,
                speedKmh = f.speedKmh,
                bearingDeg = f.bearingDeg,
                shapeId = f.shapeId,
                directionId = f.directionId,
                fixAtMs = f.fixAtMs,
                dirIndex = dirIndex,
                alongM = alongM,
                nextStop = nextStop,
                distanceToNextStopM = mToNext,
                stopsToNext = stopsTo,
                headingDeg = if (dir != null && alongM != null) headingAlong(dir.geometry, alongM) else null,
                routeM = routeM,
                paceMs = paceMs(f, alongM, dirIndex, prev),
                movedAtMs = movedAtMs,
                idle = restingPlace(line, f, movedAtMs),
            )
        )
    }
    return out.sortedWith(busOrder)
}

private val busOrder = compareBy<Bus>({ it.dirIndex ?: 99 }, { it.alongM ?: Double.MAX_VALUE }, { it.id })

/**
 * Combina a leitura nova com os veículos já conhecidos. O minuto aberto do ITS
 * cresce em degraus e às vezes volta vazio/parcial no começo do minuto; um
 * ônibus visto há poucos segundos não deve sumir do mapa por causa disso.
 * Só a idade (> 5 min) tira um veículo; para cada id fica sempre o fix mais novo.
 */
fun mergeBuses(
    previous: List<Bus>,
    latest: List<Bus>,
    serverNowMs: Long,
    maxAgeMs: Long = MAX_FIX_AGE_MS,
): List<Bus> {
    val byId = LinkedHashMap<String, Bus>(previous.size + latest.size)
    for (b in previous) byId[b.id] = b
    for (b in latest) {
        val old = byId[b.id]
        if (old == null || b.fixAtMs >= old.fixAtMs) byId[b.id] = b
    }
    return byId.values
        .filter { serverNowMs - it.fixAtMs <= maxAgeMs }
        .sortedWith(busOrder)
}

private fun isBetterFix(a: RawFix, b: RawFix): Boolean {
    if (a.fixAtMs != b.fixAtMs) return a.fixAtMs > b.fixAtMs
    if (a.shapeId.isNotEmpty() != b.shapeId.isNotEmpty()) return a.shapeId.isNotEmpty()
    return a.quality == "NOMINAL" && b.quality != "NOMINAL"
}
