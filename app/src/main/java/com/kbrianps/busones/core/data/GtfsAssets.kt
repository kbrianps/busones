package com.kbrianps.busones.core.data

import android.content.res.AssetManager
import com.kbrianps.busones.core.geo.buildGeometry
import com.kbrianps.busones.core.geo.decodePolyline
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineDir
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.StopItem
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.int
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import java.util.concurrent.ConcurrentHashMap

/**
 * Catálogo GTFS estático empacotado no APK (exportado pelo backend busones a
 * partir do feed oficial da SMTR). O app continua útil para buscar linhas e
 * ver traçados/paradas mesmo sem internet.
 */
class GtfsAssets(private val assets: AssetManager) {
    private val json = Json { isLenient = true }
    private val detailCache = ConcurrentHashMap<String, LineDetail>()

    @Volatile
    private var summaryCache: List<LineSummary>? = null

    fun lines(): List<LineSummary> {
        summaryCache?.let { return it }
        synchronized(this) {
            summaryCache?.let { return it }
            val loaded = runCatching {
                val root = json.parseToJsonElement(assets.open("gtfs/lines.json").bufferedReader().use { it.readText() }).jsonArray
                root.mapNotNull { el ->
                    val a = el as? JsonArray ?: return@mapNotNull null
                    if (a.size < 2) return@mapNotNull null
                    val code = a[0].jsonPrimitive.contentOrNull ?: return@mapNotNull null
                    val name = a.getOrNull(1)?.jsonPrimitive?.contentOrNull ?: ""
                    val type = a.getOrNull(2)?.jsonPrimitive?.intOrNull ?: 700
                    val color = parseColorHex(a.getOrNull(5)?.jsonPrimitive?.contentOrNull, DEFAULT_BLUE)
                    val text = parseColorHex(a.getOrNull(6)?.jsonPrimitive?.contentOrNull, 0xFFFFFFFF.toInt())
                    LineSummary(code, name, type, color, text)
                }
            }.getOrDefault(emptyList())
            summaryCache = loaded
            return loaded
        }
    }

    fun lineDetail(code: String): LineDetail? {
        val key = code.trim().uppercase().filter { it.isLetterOrDigit() }.take(10)
        if (key.isEmpty()) return null
        detailCache[key]?.let { return it }
        val loaded = runCatching {
            val body = assets.open("gtfs/lines/$key.json").bufferedReader().use { it.readText() }
            parseLineDetail(json.parseToJsonElement(body).jsonObject, key)
        }.getOrNull()
        if (loaded != null) detailCache[key] = loaded
        return loaded
    }

    fun stops(): List<StopItem> = runCatching {
        val root = json.parseToJsonElement(assets.open("gtfs/stops.json").bufferedReader().use { it.readText() }).jsonArray
        root.mapNotNull { el ->
            val a = el as? JsonArray ?: return@mapNotNull null
            if (a.size < 4) return@mapNotNull null
            StopItem(
                id = a[0].jsonPrimitive.contentOrNull ?: return@mapNotNull null,
                lat = a[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                lon = a[2].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                name = a[3].jsonPrimitive.contentOrNull ?: "",
                distM = 0.0,
                note = a.getOrNull(4)?.jsonPrimitive?.contentOrNull ?: "",
            )
        }
    }.getOrDefault(emptyList())

    fun stopLines(): Map<String, List<String>> = runCatching {
        val root = json.parseToJsonElement(assets.open("gtfs/stop-lines.json").bufferedReader().use { it.readText() }).jsonObject
        root.mapValues { (_, v) ->
            v.jsonArray.mapNotNull { it.jsonPrimitive.contentOrNull }
        }
    }.getOrDefault(emptyMap())

    private fun parseLineDetail(obj: JsonObject, fallbackCode: String): LineDetail {
        val code = obj["line"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: fallbackCode
        val name = obj["name"]?.jsonPrimitive?.contentOrNull ?: ""
        val type = obj["type"]?.jsonPrimitive?.intOrNull ?: 700
        val color = parseColorHex(obj["color"]?.jsonPrimitive?.contentOrNull, DEFAULT_BLUE)
        val text = parseColorHex(obj["text"]?.jsonPrimitive?.contentOrNull, 0xFFFFFFFF.toInt())
        val dirs = (obj["dirs"] as? JsonArray).orEmpty().mapIndexedNotNull { index, el ->
            val d = el as? JsonObject ?: return@mapIndexedNotNull null
            val stops = (d["stops"] as? JsonArray).orEmpty().mapNotNull { s ->
                val a = s as? JsonArray ?: return@mapNotNull null
                if (a.size < 4) return@mapNotNull null
                StopItem(
                    id = a[0].jsonPrimitive.contentOrNull ?: "",
                    lat = a[1].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                    lon = a[2].jsonPrimitive.doubleOrNull ?: return@mapNotNull null,
                    name = a[3].jsonPrimitive.contentOrNull ?: "",
                    distM = a.getOrNull(4)?.jsonPrimitive?.doubleOrNull ?: 0.0,
                    note = a.getOrNull(5)?.jsonPrimitive?.contentOrNull ?: "",
                )
            }.sortedBy { it.distM }
            val points = decodePolyline(d["poly"]?.jsonPrimitive?.contentOrNull ?: "")
            LineDir(
                index = index,
                dirId = d["dir"]?.jsonPrimitive?.intOrNull ?: index,
                circular = d["circular"]?.jsonPrimitive?.booleanOrNull ?: false,
                headsign = d["headsign"]?.jsonPrimitive?.contentOrNull ?: "",
                lengthM = d["len"]?.jsonPrimitive?.doubleOrNull ?: 0.0,
                shapeId = d["shape"]?.jsonPrimitive?.contentOrNull ?: "",
                plannedKmh = d["planned"]?.jsonPrimitive?.doubleOrNull,
                geometry = buildGeometry(points),
                stops = stops,
                freq = d["freq"]?.jsonArray.orEmpty().map { run -> run.jsonArray.map { it.jsonPrimitive.int } },
            )
        }
        return LineDetail(code, name, type, color, text, dirs)
    }

    companion object {
        const val DEFAULT_BLUE: Int = 0xFF1A73E8.toInt()

        fun parseColorHex(raw: String?, fallback: Int = DEFAULT_BLUE): Int {
            val s = raw?.trim()?.removePrefix("#") ?: return fallback
            if (s.isEmpty()) return fallback
            return runCatching {
                when (s.length) {
                    6 -> (0xFF000000L or s.toLong(16)).toInt()
                    8 -> s.toLong(16).toInt()
                    else -> fallback
                }
            }.getOrDefault(fallback)
        }
    }
}
