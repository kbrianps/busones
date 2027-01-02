package com.kbrianps.busones.ui.components

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color as AndroidColor
import android.graphics.Paint
import android.graphics.Path
import android.graphics.RectF
import android.graphics.Typeface
import android.provider.Settings
import android.view.Gravity
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.viewinterop.AndroidView
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.repeatOnLifecycle
import com.kbrianps.busones.core.data.MapBus
import com.kbrianps.busones.core.data.Spot
import com.kbrianps.busones.core.data.estimatePosition
import com.kbrianps.busones.core.data.glide
import com.kbrianps.busones.core.data.goesTo
import com.kbrianps.busones.core.data.reading
import com.kbrianps.busones.core.geo.haversineM
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineDir
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.ui.MapCommand
import kotlinx.coroutines.delay
import org.maplibre.android.MapLibre
import org.maplibre.android.camera.CameraPosition
import org.maplibre.android.camera.CameraUpdateFactory
import org.maplibre.android.geometry.LatLng
import org.maplibre.android.geometry.LatLngBounds
import org.maplibre.android.maps.MapLibreMap
import org.maplibre.android.maps.MapView
import org.maplibre.android.maps.Style
import org.maplibre.android.style.expressions.Expression
import org.maplibre.android.style.layers.CircleLayer
import org.maplibre.android.style.layers.LineLayer
import org.maplibre.android.style.layers.Property
import org.maplibre.android.style.layers.PropertyFactory
import org.maplibre.android.style.layers.SymbolLayer
import org.maplibre.android.style.sources.GeoJsonSource
import org.maplibre.geojson.Feature
import org.maplibre.geojson.FeatureCollection
import org.maplibre.geojson.LineString
import org.maplibre.geojson.Point
import kotlin.math.abs
import kotlin.math.acos
import kotlin.math.cos
import kotlin.math.pow

private class ReadyMap(val map: MapLibreMap, val style: Style)

@Composable
fun BusMap(
    overview: List<MapBus>,
    pinnedBusIds: List<String>,
    routes: List<Pair<LineDetail, LineDir>>,
    silentIds: Set<String>,
    serverOffsetMs: Long,
    showNumbers: Boolean,
    colorKey: Map<String, Int>,
    colorOf: (LineDetail) -> Int,
    selectedLine: LineDetail?,
    selectedDirIndex: Int?,
    buses: List<Bus>,
    selectedBusId: String?,
    selectedStopId: String?,
    userLocation: Pt?,
    mapCommand: MapCommand?,
    coveredBottomPx: Float,
    sheetOpen: Boolean,
    onBusTap: (String, String) -> Unit,
    onEmptyTap: (Pt) -> Unit,
    onLongPress: (Pt) -> Unit,
    place: Pt?,
    modifier: Modifier = Modifier,
) {
    val context = LocalContext.current
    val latestOnBusTap by rememberUpdatedState(onBusTap)
    val latestCoveredBottomPx by rememberUpdatedState(coveredBottomPx)
    val latestOnEmptyTap by rememberUpdatedState(onEmptyTap)
    val latestOnLongPress by rememberUpdatedState(onLongPress)
    val latestOffsetMs by rememberUpdatedState(serverOffsetMs)
    val spots = remember { HashMap<String, Spot>() }
    val drawn = remember { HashMap<String, Spot>() }
    var ready by remember { mutableStateOf<ReadyMap?>(null) }
    val mapView = remember {
        MapLibre.getInstance(context)
        MapView(context).apply { onCreate(null) }
    }

    AndroidView(modifier = modifier, factory = { mapView })

    val lifecycle = LocalLifecycleOwner.current.lifecycle
    DisposableEffect(lifecycle, mapView) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> mapView.onStart()
                Lifecycle.Event.ON_RESUME -> mapView.onResume()
                Lifecycle.Event.ON_PAUSE -> mapView.onPause()
                Lifecycle.Event.ON_STOP -> mapView.onStop()
                else -> Unit
            }
        }
        lifecycle.addObserver(observer)
        var disposed = false
        mapView.getMapAsync { map ->
            if (disposed) return@getMapAsync
            mapView.isFocusable = false
            setUpMap(map, context, { line, id -> latestOnBusTap(line, id) }, { latestOnEmptyTap(it) }, { latestOnLongPress(it) })
            val json = context.assets.open("map-style.json").bufferedReader().use { it.readText() }
            map.setStyle(Style.Builder().fromJson(json)) { style ->
                if (disposed) return@setStyle
                addLiveLayers(style, context)
                ready = ReadyMap(map, style)
            }
        }
        onDispose {
            disposed = true
            ready = null
            lifecycle.removeObserver(observer)
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.RESUMED)) mapView.onPause()
            if (lifecycle.currentState.isAtLeast(Lifecycle.State.STARTED)) mapView.onStop()
            mapView.onDestroy()
        }
    }

    LaunchedEffect(ready, colorKey, overview, pinnedBusIds, selectedLine, selectedDirIndex, buses, selectedBusId, silentIds, showNumbers) {
        val style = ready?.style ?: return@LaunchedEffect
        val shown = if (selectedLine == null) overview else buses
            .filter { (it.idle == null || it.id == selectedBusId) && selectedLine?.goesTo(it.dirIndex, selectedDirIndex) != false }
            .map { MapBus(selectedLine, it, it.id in pinnedBusIds) }
        val map = ready?.map ?: return@LaunchedEffect
        val still = Settings.Global.getFloat(context.contentResolver, Settings.Global.ANIMATOR_DURATION_SCALE, 1f) == 0f
        fun advance(): Boolean {
            val serverNow = System.currentTimeMillis() + latestOffsetMs
            val next = shown.associate { (line, bus) ->
                bus.id to if (still) reading(bus) else glide(spots[bus.id], estimatePosition(line, bus, serverNow))
            }
            spots.clear()
            spots.putAll(next)
            val halfPixelM = map.projection.getMetersPerPixelAtLatitude(RIO_LAT) * context.resources.displayMetrics.density / 2
            return next.any { (id, spot) -> drawn[id]?.let { haversineM(it.at, spot.at) > halfPixelM } ?: true }
        }
        fun draw() {
            drawn.clear()
            drawn.putAll(spots)
            renderBuses(style, context, shown, spots, selectedBusId, silentIds, showNumbers, colorOf)
        }
        advance()
        draw()
        if (still || shown.isEmpty()) return@LaunchedEffect
        lifecycle.repeatOnLifecycle(Lifecycle.State.STARTED) {
            while (true) {
                delay(250L)
                if (advance()) draw()
            }
        }
    }

    LaunchedEffect(ready, colorKey, routes, selectedLine, selectedDirIndex, selectedStopId) {
        val style = ready?.style ?: return@LaunchedEffect
        renderRoute(style, routes, selectedLine, selectedDirIndex, selectedStopId, colorOf)
    }

    LaunchedEffect(ready, userLocation) {
        val style = ready?.style ?: return@LaunchedEffect
        style.setFeatures(SOURCE_USER, listOfNotNull(userLocation?.let { Feature.fromGeometry(it.toPoint()) }))
    }

    LaunchedEffect(ready, place) {
        val style = ready?.style ?: return@LaunchedEffect
        style.setFeatures(SOURCE_PLACE, listOfNotNull(place?.let { Feature.fromGeometry(it.toPoint()) }))
    }

    LaunchedEffect(ready, mapCommand?.nonce) {
        val map = ready?.map ?: return@LaunchedEffect
        val cmd = mapCommand ?: return@LaunchedEffect
        val d = context.resources.displayMetrics.density
        when (cmd.kind) {
            MapCommand.Kind.FIT_LINE -> {
                repeat(3) { withFrameNanos { } }
                val line = selectedLine ?: return@LaunchedEffect
                val pts = line.dirs.filter { line.goesTo(it.index, cmd.dirIndex) }.flatMap { it.geometry.points }
                if (sheetOpen) map.fit(pts, topPx = 60 * d, bottomPx = mapView.height * 0.58f, sidePx = 28 * d)
                else map.fit(pts, topPx = 130 * d, bottomPx = 90 * d + latestCoveredBottomPx, sidePx = 36 * d, leftPx = 100 * d)
            }
            MapCommand.Kind.FIT_BUSES ->
                map.fit(overview.map { Pt(it.bus.lat, it.bus.lon) }, topPx = 130 * d, bottomPx = 90 * d, sidePx = 36 * d, leftPx = 100 * d)
            MapCommand.Kind.CENTER_USER, MapCommand.Kind.CENTER_POINT, MapCommand.Kind.CENTER_BUS -> {
                val lat = cmd.lat ?: return@LaunchedEffect
                val lon = cmd.lon ?: return@LaunchedEffect
                val metersPerDp = 78271.5 * cos(Math.toRadians(lat)) / 2.0.pow(CENTER_ZOOM)
                val target = LatLng(if (sheetOpen) lat - SHEET_SHIFT_DP * metersPerDp / 111320.0 else lat, lon)
                map.animateCamera(CameraUpdateFactory.newLatLngZoom(target, CENTER_ZOOM), 400)
            }
        }
    }
}

private fun setUpMap(map: MapLibreMap, context: Context, onBusTap: (String, String) -> Unit, onEmptyTap: (Pt) -> Unit, onLongPress: (Pt) -> Unit) {
    map.cameraPosition = CameraPosition.Builder().target(LatLng(RIO_LAT, RIO_LON)).zoom(11.2).build()
    map.setMinZoomPreference(8.0)
    map.setMaxZoomPreference(18.5)
    map.uiSettings.apply {
        isLogoEnabled = false
        isCompassEnabled = false
        isRotateGesturesEnabled = false
        isTiltGesturesEnabled = false
        attributionGravity = Gravity.TOP or Gravity.END
        val margin = (12 * context.resources.displayMetrics.density).toInt()
        setAttributionMargins(0, margin * 10, margin, 0)
    }
    map.addOnMapClickListener { latLng ->
        val p = map.projection.toScreenLocation(latLng)
        val reach = 10 * context.resources.displayMetrics.density
        val hit = map.queryRenderedFeatures(RectF(p.x - reach, p.y - reach, p.x + reach, p.y + reach), LAYER_BUSES).firstOrNull()
        if (hit != null) onBusTap(hit.getStringProperty("line"), hit.getStringProperty("bus")) else onEmptyTap(Pt(latLng.latitude, latLng.longitude))
        hit != null
    }
    map.addOnMapLongClickListener { latLng ->
        onLongPress(Pt(latLng.latitude, latLng.longitude))
        true
    }
}

private fun addLiveLayers(style: Style, context: Context) {
    listOf(SOURCE_ROUTE, SOURCE_STOPS, SOURCE_PLACE, SOURCE_USER, SOURCE_BUSES).forEach { style.addSource(GeoJsonSource(it)) }
    val lineColor = Expression.toColor(Expression.get("color"))
    style.addLayer(
        LineLayer("live-route", SOURCE_ROUTE).withProperties(
            PropertyFactory.lineColor(lineColor),
            PropertyFactory.lineWidth(5f),
            PropertyFactory.lineOpacity(0.9f),
            PropertyFactory.lineCap(Property.LINE_CAP_ROUND),
            PropertyFactory.lineJoin(Property.LINE_JOIN_ROUND),
        )
    )
    val selected = Expression.eq(Expression.get("selected"), true)
    style.addLayer(
        CircleLayer("live-stops", SOURCE_STOPS).withProperties(
            PropertyFactory.circleRadius(4f),
            PropertyFactory.circleColor(AndroidColor.WHITE),
            PropertyFactory.circleStrokeColor(lineColor),
            PropertyFactory.circleStrokeWidth(2f),
        ).apply { minZoom = 13f }
    )
    style.addLayer(
        CircleLayer("live-stop-selected", SOURCE_STOPS).withProperties(
            PropertyFactory.circleRadius(7f),
            PropertyFactory.circleColor(lineColor),
            PropertyFactory.circleStrokeColor(AndroidColor.WHITE),
            PropertyFactory.circleStrokeWidth(2.5f),
        ).withFilter(selected)
    )
    style.addLayer(
        SymbolLayer(LAYER_BUSES, SOURCE_BUSES).withProperties(
            PropertyFactory.iconImage(Expression.get("icon")),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
            PropertyFactory.symbolSortKey(Expression.get("order")),
            PropertyFactory.iconRotate(Expression.get("heading")),
            PropertyFactory.iconRotationAlignment(Property.ICON_ROTATION_ALIGNMENT_MAP),
            PropertyFactory.iconSize(
                Expression.interpolate(
                    Expression.linear(), Expression.zoom(),
                    Expression.stop(10, 0.72f), Expression.stop(13, 0.9f), Expression.stop(15, 1.1f),
                )
            ),
        )
    )
    style.addImage("user-pin", uprightPin(context, 0xFFE0282E.toInt()))
    style.addImage("place-pin", uprightPin(context, 0xFF10222E.toInt()))
    style.addLayer(
        SymbolLayer("live-place", SOURCE_PLACE).withProperties(
            PropertyFactory.iconImage("place-pin"),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
    )
    style.addLayer(
        SymbolLayer("live-user", SOURCE_USER).withProperties(
            PropertyFactory.iconImage("user-pin"),
            PropertyFactory.iconAnchor(Property.ICON_ANCHOR_BOTTOM),
            PropertyFactory.iconAllowOverlap(true),
            PropertyFactory.iconIgnorePlacement(true),
        )
    )
}

private fun renderRoute(
    style: Style,
    routes: List<Pair<LineDetail, LineDir>>,
    line: LineDetail?,
    dirIndex: Int?,
    selectedStopId: String?,
    colorOf: (LineDetail) -> Int,
) {
    fun hex(own: LineDetail) = String.format("#%06X", colorOf(own) and 0xFFFFFF)
    val dirs = line?.dirs.orEmpty().filter { line?.goesTo(it.index, dirIndex) != false }
    val drawn = if (line == null) routes else dirs.map { line to it }
    style.setFeatures(SOURCE_ROUTE, drawn.filter { it.second.geometry.points.size >= 2 }.map { (own, dir) ->
        Feature.fromGeometry(LineString.fromLngLats(dir.geometry.points.map { it.toPoint() })).apply {
            addStringProperty("color", hex(own))
        }
    })
    val color = line?.let(::hex)
    style.setFeatures(SOURCE_STOPS, dirs.flatMap { it.stops }.map { stop ->
        Feature.fromGeometry(Point.fromLngLat(stop.lon, stop.lat)).apply {
            addStringProperty("color", color)
            addBooleanProperty("selected", stop.id == selectedStopId)
        }
    })
}

private fun renderBuses(
    style: Style,
    context: Context,
    items: List<MapBus>,
    spots: Map<String, Spot>,
    selectedBusId: String?,
    silentIds: Set<String>,
    showNumbers: Boolean,
    colorOf: (LineDetail) -> Int,
) {
    style.setFeatures(SOURCE_BUSES, items.map { (line, bus, pinned) ->
        val spot = spots[bus.id] ?: reading(bus)
        val look = BusLook(
            color = colorOf(line),
            label = if (showNumbers) line.code else "",
            pointed = spot.headingDeg != null,
            selected = bus.id == selectedBusId,
            pinned = pinned,
            silent = bus.id in silentIds,
        )
        val icon = look.toString()
        if (style.getImage(icon) == null) style.addImage(icon, busIcon(context, look))
        Feature.fromGeometry(spot.at.toPoint()).apply {
            addStringProperty("icon", icon)
            addNumberProperty("heading", if (showNumbers) 0.0 else spot.headingDeg ?: 0.0)
            addStringProperty("line", line.code)
            addStringProperty("bus", bus.id)
            addNumberProperty("order", if (look.selected) 2 else if (pinned) 1 else 0)
        }
    })
}

private fun Style.setFeatures(source: String, features: List<Feature>) {
    getSourceAs<GeoJsonSource>(source)?.setGeoJson(FeatureCollection.fromFeatures(features))
}

private fun Pt.toPoint(): Point = Point.fromLngLat(lon, lat)

private fun MapLibreMap.fit(points: List<Pt>, topPx: Float, bottomPx: Float, sidePx: Float, leftPx: Float = sidePx) {
    if (points.isEmpty()) return
    val distinct = points.distinct()
    if (distinct.size == 1) {
        animateCamera(CameraUpdateFactory.newLatLngZoom(LatLng(distinct[0].lat, distinct[0].lon), CENTER_ZOOM), 350)
        return
    }
    val bounds = LatLngBounds.Builder().includes(distinct.map { LatLng(it.lat, it.lon) }).build()
    animateCamera(
        CameraUpdateFactory.newLatLngBounds(bounds, leftPx.toInt(), topPx.toInt(), sidePx.toInt(), bottomPx.toInt()),
        400,
    )
}

private data class BusLook(
    val color: Int,
    val label: String,
    val pointed: Boolean,
    val selected: Boolean,
    val pinned: Boolean,
    val silent: Boolean,
)

private fun pointedPath(radius: Float, tip: Float): Path {
    val angle = Math.toDegrees(acos(radius / abs(tip)).toDouble()).toFloat()
    val toTip = if (tip > 0) -90f else 90f
    return Path().apply {
        moveTo(0f, -tip)
        arcTo(RectF(-radius, -radius, radius, radius), toTip + angle, 360 - 2 * angle)
        close()
    }
}

private fun Canvas.outline(shape: Path, width: Float, argb: Int) {
    val paint = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeWidth = width
        color = argb
    }
    drawPath(shape, paint)
}

private fun fillPaint(argb: Int) = Paint(Paint.ANTI_ALIAS_FLAG).apply { color = argb }

private fun uprightPin(context: Context, color: Int): Bitmap {
    val d = context.resources.displayMetrics.density
    val bitmap = Bitmap.createBitmap((36 * d).toInt(), (45 * d).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(d, d)
    canvas.translate(18f, 17f)
    val shape = pointedPath(13f, -25f)
    canvas.outline(shape, 3.5f, AndroidColor.WHITE)
    canvas.drawPath(shape, fillPaint(color))
    canvas.drawCircle(0f, 0f, 5f, fillPaint(AndroidColor.WHITE))
    return bitmap
}

private fun busIcon(context: Context, look: BusLook): Bitmap {
    val d = context.resources.displayMetrics.density
    val inner = if (look.silent) look.color else AndroidColor.WHITE
    val text = fillPaint(inner).apply {
        textSize = 14f
        typeface = Typeface.DEFAULT_BOLD
        textAlign = Paint.Align.CENTER
    }
    val numbered = look.label.isNotEmpty()
    val plate = if (numbered) maxOf(34f, text.measureText(look.label) + 14f) else 0f
    val width = if (numbered) plate + 12f else 48f
    val height = if (numbered) 36f else 48f
    val bitmap = Bitmap.createBitmap((width * d).toInt(), (height * d).toInt(), Bitmap.Config.ARGB_8888)
    val canvas = Canvas(bitmap)
    canvas.scale(d, d)
    canvas.translate(width / 2, height / 2)
    val radius = if (look.selected || look.pinned) 11f else 9f
    val shape = when {
        numbered -> Path().apply { addRoundRect(RectF(-plate / 2, -12f, plate / 2, 12f), 8f, 8f, Path.Direction.CW) }
        look.pointed -> pointedPath(radius, radius * 1.95f)
        else -> Path().apply { addCircle(0f, 0f, radius, Path.Direction.CW) }
    }
    if (look.selected || look.pinned) canvas.outline(shape, 8f, if (look.selected) 0xFFFFC400.toInt() else 0xFF10222E.toInt())
    canvas.outline(shape, 3.5f, if (look.silent) look.color else AndroidColor.WHITE)
    canvas.drawPath(shape, fillPaint(if (look.silent) AndroidColor.WHITE else look.color))
    if (numbered) canvas.drawText(look.label, 0f, 5f, text) else canvas.drawCircle(0f, 0f, radius * 0.36f, fillPaint(inner))
    return bitmap
}

private const val SOURCE_ROUTE = "live-route"
private const val SOURCE_STOPS = "live-stops"
private const val SOURCE_USER = "live-user"
private const val SOURCE_PLACE = "live-place"
private const val SOURCE_BUSES = "live-buses"
private const val LAYER_BUSES = "live-buses"
private const val CENTER_ZOOM = 14.5
private const val SHEET_SHIFT_DP = 180.0
private const val RIO_LAT = -22.9068
private const val RIO_LON = -43.1729
