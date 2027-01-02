package com.kbrianps.busones.ui.screens

import androidx.compose.foundation.lazy.LazyListScope
import androidx.compose.foundation.lazy.rememberLazyListState
import com.kbrianps.busones.core.data.linesPreview
import com.kbrianps.busones.core.model.Pt
import com.kbrianps.busones.core.model.StopGroup
import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.relocation.BringIntoViewRequester
import androidx.compose.foundation.relocation.bringIntoViewRequester
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kbrianps.busones.R
import com.kbrianps.busones.core.data.isSilent
import com.kbrianps.busones.core.data.overviewBuses
import com.kbrianps.busones.core.data.overviewRoutes
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.ui.BusonesUiState
import com.kbrianps.busones.ui.BusonesViewModel
import com.kbrianps.busones.ui.Overlay
import com.kbrianps.busones.ui.components.BusMap
import com.kbrianps.busones.ui.components.DestinationPicker
import com.kbrianps.busones.ui.components.LineBadge
import com.kbrianps.busones.ui.components.RoundButton
import com.kbrianps.busones.ui.components.SheetHead
import com.kbrianps.busones.ui.components.SheetShape
import com.kbrianps.busones.ui.components.busPlace
import com.kbrianps.busones.ui.components.emptyText
import com.kbrianps.busones.core.data.MAX_FIX_AGE_MS
import com.kbrianps.busones.core.data.goesTo
import com.kbrianps.busones.ui.theme.ActionBlue
import com.kbrianps.busones.ui.theme.BusonesTheme
import kotlinx.coroutines.delay

@Composable
fun BusonesApp(vm: BusonesViewModel) {
    val state by vm.state.collectAsStateWithLifecycle()
    val context = LocalContext.current
    val focusManager = LocalFocusManager.current
    val window = (context as? android.app.Activity)?.window
    LaunchedEffect(window) {
        if (window != null) {
            val controller = androidx.core.view.WindowCompat.getInsetsController(window, window.decorView)
            controller.isAppearanceLightStatusBars = true
            controller.isAppearanceLightNavigationBars = true
        }
    }

    val lifecycleOwner = LocalLifecycleOwner.current
    DisposableEffect(lifecycleOwner) {
        val observer = LifecycleEventObserver { _, event ->
            when (event) {
                Lifecycle.Event.ON_START -> vm.onAppForeground()
                Lifecycle.Event.ON_STOP -> vm.onAppBackground()
                else -> Unit
            }
        }
        lifecycleOwner.lifecycle.addObserver(observer)
        onDispose { lifecycleOwner.lifecycle.removeObserver(observer) }
    }

    BackHandler(enabled = state.overlay != Overlay.NONE) {
        when (state.overlay) {
            Overlay.LINE -> if (state.details) vm.showDetails(false) else vm.closeLine()
            Overlay.NEARBY -> vm.closeNearby()
            Overlay.SETTINGS -> vm.closeSettings()
            Overlay.NONE -> Unit
        }
    }

    var wantsNearby by remember { mutableStateOf(false) }
    var askedLocation by rememberSaveable { mutableStateOf(false) }
    val locationLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { result ->
        val granted = result[Manifest.permission.ACCESS_FINE_LOCATION] == true ||
            result[Manifest.permission.ACCESS_COARSE_LOCATION] == true ||
            hasLocationPermission(context)
        if (granted) vm.watchUser()
        if (wantsNearby) {
            if (granted) vm.locateAndShowNearby() else vm.onLocationDenied()
        }
        wantsNearby = false
    }
    val requestLocation = {
        if (hasLocationPermission(context)) {
            vm.locateAndShowNearby()
        } else {
            wantsNearby = true
            locationLauncher.launch(LOCATION_PERMISSIONS)
        }
    }
    LaunchedEffect(Unit) {
        if (!askedLocation && !hasLocationPermission(context)) locationLauncher.launch(LOCATION_PERMISSIONS)
        askedLocation = true
    }

    BusonesTheme {
        if (state.overlay == Overlay.SETTINGS) {
            SettingsScreen(
                showRoutes = state.showRoutes,
                showNumbers = state.showNumbers,
                onShowRoutes = vm::setShowRoutes,
                onShowNumbers = vm::setShowNumbers,
                onBack = vm::closeSettings,
            )
            return@BusonesTheme
        }

        var clock by remember { mutableLongStateOf(System.currentTimeMillis()) }
        LaunchedEffect(state.lastFetchedAtMs, state.live) {
            while (true) {
                clock = System.currentTimeMillis()
                delay(10_000L)
            }
        }
        val silentIds = remember(clock, state.buses, state.live, state.serverOffsetMs) {
            (state.buses + state.live.values.flatMap { it.buses })
                .filter { it.isSilent(clock + state.serverOffsetMs) }
                .map { it.id }
                .toSet()
        }
        val routes = remember(state.showRoutes, state.live, state.favorites, state.pinnedBuses, state.dirChoice) {
            if (state.showRoutes) overviewRoutes(state.live, state.favorites, state.pinnedBuses, state.dirChoice) else emptyList()
        }

        var cardHeight by remember { mutableIntStateOf(0) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .background(MaterialTheme.colorScheme.background),
        ) {
            val overview = remember(state.live, state.favorites, state.pinnedBuses, state.dirChoice) {
                overviewBuses(
                    state.live, state.favorites, state.pinnedBuses, state.dirChoice,
                    System.currentTimeMillis() + state.serverOffsetMs,
                )
            }
            val pinnedBusIds = remember(state.pinnedBuses) { state.pinnedBuses.map { it.id } }
            BusMap(
                overview = overview,
                pinnedBusIds = pinnedBusIds,
                routes = routes,
                silentIds = silentIds,
                serverOffsetMs = state.serverOffsetMs,
                showNumbers = state.showNumbers,
                colorKey = state.colorSlots,
                colorOf = { state.lineColors(it.code, it.colorArgb, it.textColorArgb).first.toArgb() },
                selectedLine = state.selectedLine,
                selectedDirIndex = state.selectedDirIndex,
                buses = state.buses,
                selectedBusId = state.selectedBusId,
                selectedStopId = state.selectedStopId,
                userLocation = state.userLocation,
                mapCommand = state.mapCommand,
                onBusTap = { line, id -> if (state.selectedLine == null) vm.selectLine(line, id) else vm.selectBus(id) },
                coveredBottomPx = if (state.overlay == Overlay.LINE && !state.details) cardHeight.toFloat() else 0f,
                sheetOpen = state.details || state.overlay == Overlay.NEARBY,
                onEmptyTap = {
                    if (state.overlay == Overlay.LINE && !state.details) vm.closeLine()
                    if (state.overlay == Overlay.NEARBY) vm.showPlace(it)
                },
                onLongPress = { vm.showPlace(it) },
                place = state.place?.at.takeIf { state.overlay == Overlay.NEARBY },
                modifier = Modifier.fillMaxSize(),
            )

            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .statusBarsPadding()
                    .padding(horizontal = 12.dp)
                    .padding(top = 8.dp),
            ) {
                if (!(state.overlay == Overlay.LINE && state.details)) SearchBar(
                    onSettings = vm::openSettings,
                    query = state.query,
                    onQueryChange = vm::onQueryChange,
                    onClear = vm::clearQuery,
                    onSearchSubmit = {
                        val stop = state.stopSuggestions.firstOrNull()
                        val line = state.suggestions.firstOrNull()
                        if (stop != null && (state.stopsFirst || line == null)) vm.showPlace(Pt(stop.lat, stop.lon), stop.name)
                        else if (line != null) vm.searchLine(line.code)
                    },
                )
                if (state.query.isNotBlank()) {
                    SuggestionsCard(
                        state = state,
                        onSelect = {
                            focusManager.clearFocus()
                            vm.searchLine(it)
                        },
                        onStop = {
                            focusManager.clearFocus()
                            vm.showPlace(Pt(it.lat, it.lon), it.name)
                        },
                        modifier = Modifier.padding(top = 8.dp),
                    )
                }
                state.notice?.let { notice ->
                    SmallNotice(
                        text = notice,
                        onDismiss = vm::dismissNotice,
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(top = 8.dp),
                    )
                }
            }

            val focused = state.overlay == Overlay.LINE && !state.details
            val lift = if (focused && state.query.isBlank()) with(LocalDensity.current) { cardHeight.toDp() } else 0.dp
            if (state.overlay == Overlay.NONE || focused) {
                val empty = !focused && state.favorites.isEmpty() && state.pinnedBuses.isEmpty()
                if (!empty && state.query.isBlank()) {
                    PinnedRail(
                        state = state,
                        onLine = { vm.selectLine(it) },
                        onBus = vm::selectLine,
                        onClose = vm::closeLine,
                        lift = lift,
                        modifier = Modifier
                            .align(Alignment.BottomStart)
                            .statusBarsPadding()
                            .then(if (focused) Modifier else Modifier.navigationBarsPadding())
                            .padding(top = 74.dp, bottom = lift),
                    )
                }
                Column(
                    modifier = Modifier.align(Alignment.BottomEnd),
                    horizontalAlignment = Alignment.End,
                ) {
                    LocateButton(
                        onClick = requestLocation,
                        modifier = if (empty) Modifier else if (focused) Modifier.padding(bottom = lift) else Modifier.navigationBarsPadding(),
                    )
                    if (empty) {
                        Surface(shape = SheetShape, color = MaterialTheme.colorScheme.surface, shadowElevation = 14.dp) {
                            Welcome(maxLines = state.maxFavorites, onLocate = requestLocation)
                        }
                    }
                }
            }

            if (focused && state.query.isBlank()) {
                FocusCard(
                    state = state,
                    vm = vm,
                    modifier = Modifier
                        .align(Alignment.BottomCenter)
                        .onSizeChanged { cardHeight = it.height },
                )
            }

            when (state.overlay) {
                Overlay.LINE -> if (state.details) LineSheet(state = state, vm = vm, modifier = Modifier.align(Alignment.BottomCenter))
                Overlay.NEARBY -> NearbySheet(state = state, vm = vm, modifier = Modifier.align(Alignment.BottomCenter))
                else -> Unit
            }
        }
    }
}

private val LOCATION_PERMISSIONS = arrayOf(
    Manifest.permission.ACCESS_FINE_LOCATION,
    Manifest.permission.ACCESS_COARSE_LOCATION,
)

private fun hasLocationPermission(context: Context): Boolean {
    val fine = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED
    val coarse = ContextCompat.checkSelfPermission(context, Manifest.permission.ACCESS_COARSE_LOCATION) == PackageManager.PERMISSION_GRANTED
    return fine || coarse
}

@Composable
private fun SearchBar(
    query: String,
    onQueryChange: (String) -> Unit,
    onClear: () -> Unit,
    onSearchSubmit: () -> Unit,
    onSettings: () -> Unit,
) {
    val focusManager = LocalFocusManager.current
    Surface(
        modifier = Modifier
            .fillMaxWidth()
            .height(56.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier
                .fillMaxSize()
                .padding(start = 16.dp, end = 4.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Icon(painter = painterResource(R.drawable.ic_search), contentDescription = null)
            Spacer(Modifier.width(12.dp))
            Box(Modifier.weight(1f)) {
                if (query.isEmpty()) {
                    Text(
                        text = "Buscar linha ou ponto",
                        fontSize = 17.sp,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                BasicTextField(
                    value = query,
                    onValueChange = onQueryChange,
                    singleLine = true,
                    textStyle = TextStyle(
                        color = MaterialTheme.colorScheme.onSurface,
                        fontSize = 17.sp,
                        fontWeight = FontWeight.Medium,
                    ),
                    cursorBrush = SolidColor(MaterialTheme.colorScheme.primary),
                    keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                    keyboardActions = KeyboardActions(onSearch = {
                        onSearchSubmit()
                        focusManager.clearFocus()
                    }),
                    modifier = Modifier.fillMaxWidth(),
                )
            }
            IconButton(onClick = if (query.isEmpty()) onSettings else onClear) {
                Icon(
                    painter = painterResource(if (query.isEmpty()) R.drawable.ic_gear else R.drawable.ic_close),
                    contentDescription = if (query.isEmpty()) "Ajustes" else "Limpar busca",
                    tint = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun SuggestionsCard(
    state: BusonesUiState,
    onSelect: (String) -> Unit,
    onStop: (StopGroup) -> Unit,
    modifier: Modifier = Modifier,
) {
    val list = rememberLazyListState()
    LaunchedEffect(state.query, state.stopSuggestions) { list.scrollToItem(0) }
    val stops: LazyListScope.() -> Unit = {
        items(state.stopSuggestions, key = { "stop-${it.id}" }) { StopRow(it) { onStop(it) } }
    }
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
    ) {
        when {
            !state.catalogReady -> Row(
                modifier = Modifier.padding(16.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                Spacer(Modifier.width(10.dp))
                Text("Carregando linhas do Rio…", style = MaterialTheme.typography.bodyMedium)
            }
            state.suggestions.isEmpty() && state.stopSuggestions.isEmpty() -> Text(
                text = "Nada com “${state.query}”. Tente o número da linha ou o nome de um ponto.",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyColumn(
                state = list,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 390.dp),
            ) {
                if (state.stopsFirst) stops()
                items(state.suggestions, key = { it.code }) { line ->
                    SearchRow(
                        line = line,
                        colors = state.lineColors(line.code, line.colorArgb, line.textColorArgb),
                        onSelect = { onSelect(line.code) },
                    )
                }
                if (!state.stopsFirst) stops()
            }
        }
    }
}

@Composable
private fun StopRow(stop: StopGroup, onSelect: () -> Unit) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp, vertical = 8.dp),
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Box(
            modifier = Modifier
                .size(width = 49.dp, height = 28.dp)
                .background(MaterialTheme.colorScheme.surfaceVariant, CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(painterResource(R.drawable.ic_spot), contentDescription = null, modifier = Modifier.size(18.dp))
        }
        Column(Modifier.weight(1f)) {
            Text(stop.name, style = MaterialTheme.typography.bodyMedium, maxLines = 1, overflow = TextOverflow.Ellipsis)
            Text(
                text = linesPreview(stop.lines),
                fontSize = 13.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchRow(
    line: LineSummary,
    colors: Pair<Color, Color>,
    onSelect: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(min = 50.dp)
            .clickable(onClick = onSelect)
            .padding(horizontal = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        LineBadge(
            code = line.code,
            color = colors.first,
            textColor = colors.second,
            height = 28.dp,
            fontSize = 15,
        )
        Spacer(Modifier.width(10.dp))
        Text(
            text = line.name,
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.weight(1f),
        )
    }
}

@Composable
private fun LocateButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .padding(end = 12.dp, bottom = 14.dp)
            .size(52.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 6.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(painter = painterResource(R.drawable.ic_place), contentDescription = "Pontos perto de mim")
        }
    }
}

@Composable
private fun PinnedRail(
    state: BusonesUiState,
    onLine: (String) -> Unit,
    onBus: (String, String) -> Unit,
    onClose: () -> Unit,
    lift: Dp,
    modifier: Modifier = Modifier,
) {
    val byCode = remember(state.catalog) { state.catalog.associateBy { it.code } }
    val serverNow = System.currentTimeMillis() + state.serverOffsetMs
    val focused = state.overlay == Overlay.LINE
    val pinnedFocus = focused && state.pinnedBuses.any { it.line == state.selectedCode && it.id == state.selectedBusId }
    @Composable
    fun LineChip(code: String) {
        val active = focused && !pinnedFocus && code == state.selectedCode
        val entry = state.live[code]
        val empty = !focused && entry != null && !entry.failed && entry.buses.none {
            it.idle == null && serverNow - it.fixAtMs <= MAX_FIX_AGE_MS && entry.line.goesTo(it.dirIndex, state.dirChoice[code])
        }
        RailChip(
            code = code,
            colors = state.lineColors(code, byCode[code]?.colorArgb, byCode[code]?.textColorArgb),
            label = "Linha $code" + if (empty) ", nenhum ônibus agora" else "",
            silent = empty,
            active = active,
            lift = lift,
            onClick = { if (active) onClose() else onLine(code) },
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 14.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        state.pinnedBuses.forEach { pin ->
            val active = pinnedFocus && pin.id == state.selectedBusId
            val entry = state.live[pin.line]
            val silent = (!focused || pin.line == state.selectedCode) && entry != null && entry.buses.none { it.id == pin.id && it.idle == null && !it.isSilent(serverNow) }
            RailChip(
                code = pin.line,
                colors = state.lineColors(pin.line, byCode[pin.line]?.colorArgb, byCode[pin.line]?.textColorArgb),
                label = "Ônibus ${pin.id}, linha ${pin.line}" + if (silent) ", fora de circulação ou sem sinal" else "",
                pinned = true,
                silent = silent,
                active = active,
                lift = lift,
                onClick = { if (active) onClose() else onBus(pin.line, pin.id) },
            )
        }
        state.favorites.forEach { LineChip(it) }
        state.selectedCode?.takeIf { focused && !pinnedFocus && it !in state.favorites }?.let { LineChip(it) }
    }
}

@Composable
private fun RailChip(
    code: String,
    colors: Pair<Color, Color>,
    label: String,
    pinned: Boolean = false,
    silent: Boolean = false,
    active: Boolean = false,
    lift: Dp = 0.dp,
    onClick: () -> Unit,
) {
    val color = if (silent) Color(0xFF8A949B) else colors.first
    val content = if (!active) MaterialTheme.colorScheme.onSurface else if (silent) Color.White else colors.second
    val bring = remember { BringIntoViewRequester() }
    LaunchedEffect(active, lift) { if (active) bring.bringIntoView() }
    Surface(
        onClick = onClick,
        modifier = Modifier
            .bringIntoViewRequester(bring)
            .defaultMinSize(minWidth = 86.dp)
            .height(44.dp)
            .semantics {
                contentDescription = label
                selected = active
            },
        shape = CircleShape,
        color = if (active) color else MaterialTheme.colorScheme.surface,
        shadowElevation = 4.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 13.dp, end = 15.dp),
            horizontalArrangement = Arrangement.spacedBy(8.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            val mark = if (active) content else color
            if (pinned) {
                Icon(painterResource(R.drawable.ic_pushpin), contentDescription = null, tint = mark, modifier = Modifier.size(15.dp))
            } else {
                Box(
                    Modifier
                        .size(12.dp)
                        .background(mark, CircleShape),
                )
            }
            Text(
                text = code,
                color = content,
                fontSize = if (code.length > 4) 14.sp else 16.sp,
                fontWeight = FontWeight.Bold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun FocusCard(state: BusonesUiState, vm: BusonesViewModel, modifier: Modifier = Modifier) {
    val code = state.selectedCode ?: return
    val line = state.selectedLine
    val bus = state.buses.firstOrNull { it.id == state.selectedBusId }
    val pin = state.pinnedBuses.firstOrNull { it.line == code && it.id == state.selectedBusId }
    val dirs = line?.dirs.orEmpty()
    val headsign = bus?.dirIndex?.let { dirs.getOrNull(it) }?.headsign.orEmpty()
    val title = when {
        line == null -> "Abrindo a linha…"
        headsign.isNotBlank() -> "Para $headsign"
        else -> line.name.ifBlank { "Linha $code" }
    }
    val where = when {
        bus != null -> busPlace(bus)
        pin != null && state.error == null -> "Sem sinal agora"
        else -> null
    }
    val running = line != null && state.buses.any { it.idle == null && line.goesTo(it.dirIndex, state.selectedDirIndex) }
    val reason = state.error ?: if (line != null && pin == null && !running && !state.fetching) {
        emptyText(state, line, state.buses, System.currentTimeMillis() + state.serverOffsetMs)
    } else null
    val saved = pin != null || code in state.favorites
    Surface(
        modifier = modifier
            .fillMaxWidth()
            .pointerInput(Unit) { detectTapGestures { } },
        shape = SheetShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 14.dp,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            SheetHead(title = title, detail = where) {
                RoundButton(R.drawable.ic_list, "Ver ônibus e paradas", enabled = line != null) { vm.showDetails(true) }
                RoundButton(if (saved) R.drawable.ic_trash else R.drawable.ic_pushpin_empty, if (saved) "Remover" else "Fixar") {
                    if (pin != null) vm.togglePinnedBus(pin.line, pin.id) else vm.toggleFavorite(code)
                    if (saved) vm.closeLine()
                }
            }
            if (reason != null) Text(
                text = reason,
                fontSize = 15.sp,
                lineHeight = 21.sp,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
                modifier = Modifier.padding(start = 20.dp, end = 20.dp, bottom = 14.dp),
            )
            if (line != null && pin == null) DestinationPicker(line, state.selectedDirIndex, vm::selectDir)
        }
    }
}

@Composable
private fun Welcome(maxLines: Int, onLocate: () -> Unit) {
    Column(
        modifier = Modifier
            .navigationBarsPadding()
            .padding(20.dp),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Text("Suas linhas, juntas no mapa", fontSize = 20.sp, fontWeight = FontWeight.ExtraBold)
        Text(
            text = "Busque uma linha e ela fica no mapa. Dá para acompanhar até $maxLines de uma vez.\n\nPara ver os pontos de um lugar, busque pelo nome ou segure o dedo no mapa.",
            fontSize = 15.sp,
            lineHeight = 21.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onLocate,
            colors = ButtonDefaults.buttonColors(containerColor = ActionBlue),
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .height(54.dp),
        ) {
            Text("Ver pontos perto de mim", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
