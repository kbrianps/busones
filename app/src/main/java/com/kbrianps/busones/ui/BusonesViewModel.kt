package com.kbrianps.busones.ui

import com.kbrianps.busones.core.data.stopsFirst
import android.Manifest
import android.annotation.SuppressLint
import android.app.Application
import android.content.Context
import android.content.pm.PackageManager
import android.location.Location
import android.location.LocationListener
import android.location.LocationManager
import android.os.Handler
import android.os.Looper
import androidx.core.content.ContextCompat
import androidx.lifecycle.AndroidViewModel
import androidx.lifecycle.viewModelScope
import com.kbrianps.busones.AppGraph
import com.kbrianps.busones.core.data.MAX_FIX_AGE_MS
import com.kbrianps.busones.core.data.mergeBuses
import com.kbrianps.busones.core.data.LiveLine
import com.kbrianps.busones.core.data.MAX_PINNED_BUSES
import com.kbrianps.busones.core.data.assignColors
import com.kbrianps.busones.core.data.goesTo
import com.kbrianps.busones.core.data.overviewBuses
import com.kbrianps.busones.core.data.togglePinnedBus
import com.kbrianps.busones.core.data.watchedLines
import com.kbrianps.busones.core.geo.matchLines
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.core.model.Pt
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.ensureActive
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import kotlin.coroutines.resume
import java.net.UnknownHostException

class BusonesViewModel(app: Application) : AndroidViewModel(app) {
    private val graph = AppGraph(app)
    private val repo = graph.repository
    private val prefs = graph.preferences

    private val _state = MutableStateFlow(BusonesUiState())
    val state: StateFlow<BusonesUiState> = _state.asStateFlow()

    private var allLines: List<LineSummary> = emptyList()
    private var pollJob: Job? = null
    private var selectionJob: Job? = null
    private var overviewJob: Job? = null
    private var stopSearchJob: Job? = null
    private var placeJob: Job? = null
    private var overviewFitted = false
    private var foreground = false
    private var nonce = 0L

    init {
        viewModelScope.launch {
            prefs.prefs.collect { p ->
                val watched = watchedLines(p.favorites, p.pinnedBuses)
                val sameWatched = watched == watchedLines(_state.value.favorites, _state.value.pinnedBuses)
                val colors = assignColors(p.colorSlots, watched)
                if (colors != p.colorSlots) launch { prefs.setColorSlots(colors) }
                _state.update {
                    it.copy(
                        colorSlots = colors,
                        showRoutes = p.showRoutes,
                        showNumbers = p.showNumbers,
                        favorites = p.favorites,
                        pinnedBuses = p.pinnedBuses,
                        dirChoice = p.dirChoice,
                        live = it.live.filterKeys { code -> code in watched },
                    )
                }
                if (!sameWatched || overviewJob == null) {
                    overviewFitted = false
                    startOverview()
                }
            }
        }
        viewModelScope.launch {
            val loaded = withContext(Dispatchers.IO) { runCatching { repo.lines() }.getOrDefault(emptyList()) }
            allLines = loaded
            _state.update { old ->
                old.copy(
                    catalogReady = true,
                    catalog = loaded,
                    suggestions = if (old.query.isBlank()) emptyList() else matchLines(loaded, old.query).take(25),
                )
            }
        }
    }

    fun onQueryChange(q: String) {
        _state.update { old ->
            old.copy(
                query = q,
                suggestions = if (q.isBlank()) emptyList() else matchLines(allLines, q).take(25),
                stopSuggestions = if (q.trim().length < 3) emptyList() else old.stopSuggestions,
            ).let { it.copy(stopsFirst = stopsFirst(it.suggestions, q)) }
        }
        stopSearchJob?.cancel()
        if (q.trim().length < 3) return
        stopSearchJob = viewModelScope.launch {
            val found = withContext(Dispatchers.IO) { repo.searchStops(q) }
            _state.update { if (it.query == q) it.copy(stopSuggestions = found) else it }
        }
    }

    fun clearQuery() {
        _state.update { it.copy(query = "", suggestions = emptyList(), stopSuggestions = emptyList()) }
    }

    fun searchLine(code: String) {
        selectLine(code)
        if (code !in _state.value.favorites) toggleFavorite(code)
    }

    fun selectLine(code: String, busId: String? = null) {
        // Códigos de linha do Rio são só letras e dígitos (até 7). Sanitizar
        // também evita path traversal no deep link exportado.
        val clean = code.trim().uppercase().filter { it.isLetterOrDigit() }.take(10)
        if (clean.isEmpty()) return
        selectionJob?.cancel()
        pollJob?.cancel()
        overviewJob?.cancel()
        val known = _state.value.live[clean]?.buses.orEmpty()
        val bus = known.firstOrNull { it.id == busId }
        _state.update {
            it.copy(
                query = "",
                suggestions = emptyList(),
                stopSuggestions = emptyList(),
                place = null,
                selectedLine = null,
                selectedDirIndex = null,
                buses = known,
                lastFetchedAtMs = null,
                fetching = true,
                error = null,
                notice = null,
                selectedBusId = null,
                selectedStopId = null,
                lineTab = 0,
                overlay = Overlay.LINE,
                details = false,
                selectedCode = clean,
            )
        }
        selectionJob = viewModelScope.launch {
            val detail = withContext(Dispatchers.IO) { repo.lineDetail(clean) }
            if (detail == null) {
                _state.update {
                    it.copy(
                        fetching = false,
                        overlay = Overlay.NONE,
                        selectedCode = null,
                        error = "Linha $clean não encontrada no catálogo do Rio.",
                    )
                }
                startOverview()
                return@launch
            }
            val saved = _state.value.dirChoice[detail.code]?.takeIf { it in detail.dirs.indices }
            val dir = if (bus == null || detail.goesTo(bus.dirIndex, saved)) saved else null
            _state.update {
                it.copy(
                    selectedLine = detail,
                    selectedDirIndex = dir,
                    selectedBusId = bus?.id,
                    mapCommand = if (bus != null) {
                        MapCommand(MapCommand.Kind.CENTER_BUS, ++nonce, lat = bus.lat, lon = bus.lon)
                    } else {
                        MapCommand(MapCommand.Kind.FIT_LINE, ++nonce, lineCode = detail.code, dirIndex = dir)
                    },
                )
            }
            startPolling(detail)
        }
    }

    private fun startOverview() {
        overviewJob?.cancel()
        val current = _state.value
        if (!foreground || current.selectedLine != null || current.overlay == Overlay.LINE) return
        val codes = watchedLines(current.favorites, current.pinnedBuses)
        if (codes.isEmpty()) return
        overviewJob = viewModelScope.launch {
            while (isActive) {
                coroutineScope { codes.forEach { code -> launch { refreshWatched(code) } } }
                if (!overviewFitted) fitOverview()
                delay(10_000L)
            }
        }
    }

    private suspend fun refreshWatched(code: String) {
        val line = withContext(Dispatchers.IO) { repo.lineDetail(code) } ?: return
        val previous = _state.value.live[code]?.buses.orEmpty()
        val snap = withContext(Dispatchers.IO) { runCatching { repo.fetchLine(line, previous) }.getOrNull() }
        currentCoroutineContext().ensureActive()
        _state.update { old ->
            if (snap == null) {
                old.copy(live = old.live + (code to LiveLine(line, previous, failed = true)))
            } else {
                val merged = mergeBuses(previous, snap.buses, snap.fetchedAtMs + snap.serverOffsetMs)
                old.copy(live = old.live + (code to LiveLine(line, merged)), serverOffsetMs = snap.serverOffsetMs)
            }
        }
    }

    private fun fitOverview() {
        val current = _state.value
        val serverNow = System.currentTimeMillis() + current.serverOffsetMs
        if (current.overlay != Overlay.NONE) return
        if (overviewBuses(current.live, current.favorites, current.pinnedBuses, current.dirChoice, serverNow).isEmpty()) return
        overviewFitted = true
        _state.update { it.copy(mapCommand = MapCommand(MapCommand.Kind.FIT_BUSES, ++nonce)) }
    }

    fun togglePinnedBus(line: String, id: String) {
        val next = togglePinnedBus(_state.value.pinnedBuses, line, id)
        if (next == null) {
            _state.update { it.copy(notice = "Você pode fixar até $MAX_PINNED_BUSES ônibus. Solte um deles antes.") }
            return
        }
        _state.update { it.copy(pinnedBuses = next) }
        viewModelScope.launch { prefs.setPinnedBuses(next) }
    }

    private fun startPolling(line: LineDetail) {
        pollJob?.cancel()
        pollJob = viewModelScope.launch {
            var failures = 0
            while (isActive && _state.value.selectedLine?.code == line.code) {
                var nextDelayMs = 10_000L
                _state.update { it.copy(fetching = true) }
                try {
                    val snap = withContext(Dispatchers.IO) { repo.fetchLine(line, _state.value.buses) }
                    if (_state.value.selectedLine?.code != line.code) break
                    failures = 0
                    _state.update { old ->
                        val serverNow = snap.fetchedAtMs + snap.serverOffsetMs
                        val merged = mergeBuses(old.buses, snap.buses, serverNow)
                        if (snap.buses.isEmpty()) nextDelayMs = 4_000L
                        else if (old.buses.size >= 4 && snap.buses.size * 2 < old.buses.size) nextDelayMs = 6_000L
                        val watched = line.code in watchedLines(old.favorites, old.pinnedBuses)
                        old.copy(
                            live = if (watched) old.live + (line.code to LiveLine(line, merged)) else old.live,
                            buses = merged,
                            fetching = false,
                            error = null,
                            serverOffsetMs = snap.serverOffsetMs,
                            lastFetchedAtMs = snap.fetchedAtMs,
                            minuteUtc = snap.minuteUtc,
                        )
                    }
                } catch (e: CancellationException) {
                    throw e
                } catch (t: Throwable) {
                    if (_state.value.selectedLine?.code != line.code) break
                    val offline = t is UnknownHostException
                    failures++
                    _state.update { old ->
                        val cutoff = System.currentTimeMillis() + old.serverOffsetMs - MAX_FIX_AGE_MS
                        val alive = old.buses.filter { it.fixAtMs >= cutoff }
                        old.copy(
                            buses = alive,
                            fetching = false,
                            offline = offline,
                            error = (if (offline) "Sem internet" else "O GPS da Prefeitura não respondeu") +
                                if (alive.isNotEmpty()) ", mostrando a última leitura." else ".",
                        )
                    }
                }
                delay(if (failures > 0) 20_000L else nextDelayMs)
            }
        }
    }

    private val locationListener = object : LocationListener {
        override fun onLocationChanged(location: Location) {
            val point = Pt(location.latitude, location.longitude)
            val first = _state.value.userLocation == null
            _state.update {
                val idle = it.overlay == Overlay.NONE && it.favorites.isEmpty() && it.pinnedBuses.isEmpty()
                it.copy(
                    userLocation = point,
                    mapCommand = if (first && idle) {
                        MapCommand(MapCommand.Kind.CENTER_USER, ++nonce, lat = point.lat, lon = point.lon)
                    } else it.mapCommand,
                )
            }
        }

        @Deprecated("Deprecated in Java")
        override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
        override fun onProviderEnabled(provider: String) {}
        override fun onProviderDisabled(provider: String) {}
    }

    private fun locationManager() =
        getApplication<Application>().getSystemService(Context.LOCATION_SERVICE) as? LocationManager

    private fun hasLocationPermission(): Boolean =
        listOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION).any {
            ContextCompat.checkSelfPermission(getApplication(), it) == PackageManager.PERMISSION_GRANTED
        }

    @SuppressLint("MissingPermission")
    fun watchUser() {
        val manager = locationManager() ?: return
        if (!foreground || !hasLocationPermission()) return
        manager.removeUpdates(locationListener)
        val providers = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
        providers.mapNotNull { runCatching { manager.getLastKnownLocation(it) }.getOrNull() }
            .maxByOrNull { it.time }
            ?.takeIf { System.currentTimeMillis() - it.time < 5 * 60_000L }
            ?.let(locationListener::onLocationChanged)
        providers.forEach { provider ->
            runCatching { manager.requestLocationUpdates(provider, 5_000L, 8f, locationListener, Looper.getMainLooper()) }
        }
    }

    /** Para o polling quando o app vai para segundo plano (bateria e dados). */
    fun onAppBackground() {
        foreground = false
        locationManager()?.removeUpdates(locationListener)
        pollJob?.cancel()
        pollJob = null
        overviewJob?.cancel()
    }

    /** Retoma o polling da linha selecionada ao voltar para o primeiro plano. */
    fun onAppForeground() {
        foreground = true
        watchUser()
        val line = _state.value.selectedLine ?: return startOverview()
        if (pollJob?.isActive != true) startPolling(line)
    }

    fun setShowRoutes(show: Boolean) {
        viewModelScope.launch { prefs.setShowRoutes(show) }
    }

    fun setShowNumbers(show: Boolean) {
        viewModelScope.launch { prefs.setShowNumbers(show) }
    }

    fun selectDir(index: Int?) {
        val line = _state.value.selectedLine ?: return
        if (index != null && index !in line.dirs.indices) return
        val choice = if (index == null) _state.value.dirChoice - line.code else _state.value.dirChoice + (line.code to index)
        viewModelScope.launch { prefs.setDirections(choice) }
        _state.update {
            it.copy(
                dirChoice = choice,
                selectedDirIndex = index,
                selectedBusId = null,
                selectedStopId = null,
                mapCommand = MapCommand(MapCommand.Kind.FIT_LINE, ++nonce, lineCode = line.code, dirIndex = index),
            )
        }
    }

    fun selectLineTab(tab: Int) {
        _state.update { it.copy(lineTab = tab, selectedStopId = if (tab == 1) it.selectedStopId else null) }
    }

    fun selectBus(id: String) {
        _state.update { it.copy(selectedBusId = if (it.selectedBusId == id) null else id) }
    }

    fun selectStop(id: String) {
        _state.update {
            it.copy(
                selectedStopId = if (it.selectedStopId == id) null else id,
            )
        }
    }

    fun toggleFavorite(code: String? = null) {
        val target = code?.trim()?.takeIf { it.isNotEmpty() } ?: _state.value.selectedLine?.code ?: return
        val current = _state.value.favorites
        val next: List<String>
        var notice: String? = _state.value.notice
        if (target in current) {
            next = current - target
        } else if (current.size >= _state.value.maxFavorites) {
            next = current
            notice = "Você pode fixar até ${_state.value.maxFavorites} linhas."
        } else {
            next = current + target
            if (next.size == 1) notice = "Linha $target fixada. Busque outras para ver todas juntas no mapa."
        }
        _state.update { it.copy(favorites = next, notice = notice) }
        if (next != current) {
            viewModelScope.launch { prefs.setFavorites(next) }
        }
    }

    fun openSettings() {
        _state.update { it.copy(overlay = Overlay.SETTINGS, notice = null) }
    }

    fun closeSettings() {
        _state.update {
            it.copy(overlay = if (it.selectedLine != null) Overlay.LINE else Overlay.NONE)
        }
    }

    fun openNearby() {
        _state.update { it.copy(overlay = Overlay.NEARBY) }
    }

    fun closeNearby() {
        _state.update {
            it.copy(overlay = if (it.selectedLine != null) Overlay.LINE else Overlay.NONE, place = null)
        }
    }

    fun showDetails(open: Boolean) {
        _state.update {
            val bus = it.buses.firstOrNull { b -> b.id == it.selectedBusId }
            val line = it.selectedLine
            it.copy(
                details = open,
                mapCommand = when {
                    bus != null -> MapCommand(MapCommand.Kind.CENTER_BUS, ++nonce, lat = bus.lat, lon = bus.lon)
                    line != null -> MapCommand(MapCommand.Kind.FIT_LINE, ++nonce, lineCode = line.code, dirIndex = it.selectedDirIndex)
                    else -> it.mapCommand
                },
            )
        }
    }

    fun closeLine() {
        selectionJob?.cancel()
        pollJob?.cancel()
        _state.update {
            it.copy(
                overlay = Overlay.NONE,
                details = false,
                selectedCode = null,
                selectedLine = null,
                selectedDirIndex = null,
                buses = emptyList(),
                fetching = false,
                error = null,
                selectedBusId = null,
                selectedStopId = null,
                lineTab = 0,
            )
        }
        fitOverview()
        startOverview()
    }

    fun dismissNotice() {
        _state.update { it.copy(notice = null) }
    }

    fun clearError() {
        _state.update { it.copy(error = null) }
    }

    fun centerOn(lat: Double, lon: Double) {
        _state.update {
            it.copy(mapCommand = MapCommand(MapCommand.Kind.CENTER_POINT, ++nonce, lat = lat, lon = lon))
        }
    }

    fun onLocationDenied() {
        _state.update {
            it.copy(notice = "Sem a localização, busque um ponto pelo nome ou segure o dedo no mapa.")
        }
    }

    /** Obtém a localização (uma vez) e abre a lista de pontos próximos. */
    fun showPlace(at: Pt, name: String = "") {
        placeJob?.cancel()
        _state.update {
            it.copy(
                place = Place(at, name),
                query = "",
                suggestions = emptyList(),
                stopSuggestions = emptyList(),
                nearbyLoading = true,
                nearbyStops = emptyList(),
                overlay = Overlay.NEARBY,
                notice = null,
                mapCommand = MapCommand(MapCommand.Kind.CENTER_POINT, ++nonce, lat = at.lat, lon = at.lon),
            )
        }
        placeJob = viewModelScope.launch { loadNearby(at) }
    }

    private suspend fun loadNearby(at: Pt) {
        val stops = withContext(Dispatchers.IO) {
            runCatching { repo.nearbyStops(at.lat, at.lon) }.getOrDefault(emptyList())
        }
        _state.update { it.copy(nearbyStops = stops, nearbyLoading = false) }
    }

    fun locateAndShowNearby() {
        placeJob?.cancel()
        placeJob = viewModelScope.launch {
            val location = currentLocation()
            if (location == null) {
                _state.update { it.copy(notice = "Não consegui obter sua localização agora.") }
                return@launch
            }
            val pt = Pt(location.latitude, location.longitude)
            val ageMin = ((System.currentTimeMillis() - location.time).coerceAtLeast(0L) / 60_000L)
            _state.update {
                it.copy(
                    userLocation = pt,
                    place = null,
                    nearbyLoading = true,
                    nearbyStops = emptyList(),
                    overlay = Overlay.NEARBY,
                    notice = if (ageMin >= 5) "Usando sua última localização conhecida (há $ageMin min)." else null,
                    mapCommand = MapCommand(
                        MapCommand.Kind.CENTER_USER,
                        ++nonce,
                        lat = pt.lat,
                        lon = pt.lon,
                    ),
                )
            }
            loadNearby(pt)
        }
    }

    @SuppressLint("MissingPermission")
    private suspend fun currentLocation(): Location? {
        val ctx = getApplication<Application>()
        val fine = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
        val coarse = ContextCompat.checkSelfPermission(ctx, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
        if (!fine && !coarse) return null
        val lm = ctx.getSystemService(Context.LOCATION_SERVICE) as? LocationManager ?: return null

        val last = listOf(LocationManager.GPS_PROVIDER, LocationManager.NETWORK_PROVIDER)
            .mapNotNull { provider -> runCatching { lm.getLastKnownLocation(provider) }.getOrNull() }
            .maxByOrNull { it.time }
        if (last != null && System.currentTimeMillis() - last.time < 90_000L) return last

        val provider = when {
            lm.isProviderEnabled(LocationManager.GPS_PROVIDER) -> LocationManager.GPS_PROVIDER
            lm.isProviderEnabled(LocationManager.NETWORK_PROVIDER) -> LocationManager.NETWORK_PROVIDER
            else -> return last
        }
        val fresh = withTimeoutOrNull(8_000L) {
            suspendCancellableCoroutine<Location?> { cont ->
                val handler = Handler(Looper.getMainLooper())
                val listener = object : android.location.LocationListener {
                    override fun onLocationChanged(location: Location) {
                        lm.removeUpdates(this)
                        if (cont.isActive) cont.resume(location)
                    }

                    @Deprecated("Deprecated in Java")
                    override fun onStatusChanged(provider: String?, status: Int, extras: android.os.Bundle?) {}
                    override fun onProviderEnabled(provider: String) {}
                    override fun onProviderDisabled(provider: String) {}
                }
                cont.invokeOnCancellation { lm.removeUpdates(listener) }
                runCatching {
                    lm.requestSingleUpdate(provider, listener, Looper.getMainLooper())
                }.onFailure {
                    if (cont.isActive) cont.resume(null)
                }
            }
        }
        return fresh ?: last
    }
}
