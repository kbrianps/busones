package com.kbrianps.busones.ui.screens

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import androidx.activity.compose.BackHandler
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.foundation.verticalScroll
import androidx.compose.material3.Button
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
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.layout.positionInRoot
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.core.content.ContextCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.LifecycleEventObserver
import androidx.lifecycle.compose.LocalLifecycleOwner
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.kbrianps.busones.R
import com.kbrianps.busones.core.data.isSilent
import com.kbrianps.busones.core.data.label
import com.kbrianps.busones.core.data.overviewBuses
import com.kbrianps.busones.core.data.overviewRoutes
import com.kbrianps.busones.core.model.LineSummary
import com.kbrianps.busones.ui.BusonesUiState
import com.kbrianps.busones.ui.BusonesViewModel
import com.kbrianps.busones.ui.Overlay
import com.kbrianps.busones.ui.components.BusMap
import com.kbrianps.busones.ui.components.LineBadge
import com.kbrianps.busones.ui.components.PinButton
import com.kbrianps.busones.ui.components.SheetShape
import com.kbrianps.busones.ui.components.busPlace
import com.kbrianps.busones.ui.theme.BusonesTheme
import kotlin.math.roundToInt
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

        var chipTop by remember { mutableFloatStateOf(0f) }
        var cardHeight by remember { mutableIntStateOf(0) }
        var rootHeight by remember { mutableIntStateOf(0) }
        Box(
            modifier = Modifier
                .fillMaxSize()
                .onSizeChanged { rootHeight = it.height }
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
                coveredTopPx = if (state.overlay == Overlay.LINE && !state.details) chipTop + cardHeight else 0f,
                sheetOpen = state.details || state.overlay == Overlay.NEARBY,
                onEmptyTap = { if (state.overlay == Overlay.LINE && !state.details) vm.closeLine() },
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
                    onSearchSubmit = { state.suggestions.firstOrNull()?.let { vm.selectLine(it.code) } },
                )
                if (state.query.isNotBlank()) {
                    SuggestionsCard(
                        state = state,
                        onSelect = {
                            focusManager.clearFocus()
                            vm.selectLine(it)
                        },
                        onFavorite = { vm.toggleFavorite(it) },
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
            if (state.overlay == Overlay.NONE || focused) {
                val empty = !focused && state.favorites.isEmpty() && state.pinnedBuses.isEmpty()
                if (!empty && state.query.isBlank()) {
                    PinnedRail(
                        state = state,
                        onLine = { vm.selectLine(it) },
                        onBus = vm::selectLine,
                        onClose = vm::closeLine,
                        onActivePlaced = { chipTop = it },
                        modifier = Modifier
                            .align(Alignment.TopStart)
                            .statusBarsPadding()
                            .navigationBarsPadding()
                            .padding(top = 74.dp),
                    )
                }
                Column(
                    modifier = Modifier.align(Alignment.BottomEnd),
                    horizontalAlignment = Alignment.End,
                ) {
                    LocateButton(
                        onClick = requestLocation,
                        modifier = if (empty) Modifier else Modifier.navigationBarsPadding(),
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
                        .offset { IntOffset(86.dp.roundToPx(), chipTop.roundToInt().coerceAtMost(rootHeight - cardHeight - 24.dp.roundToPx()).coerceAtLeast(0)) }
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
            .height(54.dp),
        shape = RoundedCornerShape(16.dp),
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
                        text = "Buscar linha",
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
    onFavorite: (String) -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = RoundedCornerShape(16.dp),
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
            state.suggestions.isEmpty() -> Text(
                text = "Nenhuma linha com “${state.query}”. Tente o número ou um bairro do trajeto.",
                modifier = Modifier.padding(16.dp),
                style = MaterialTheme.typography.bodyMedium,
                color = MaterialTheme.colorScheme.onSurfaceVariant,
            )
            else -> LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 390.dp),
            ) {
                items(state.suggestions, key = { it.code }) { line ->
                    SearchRow(
                        line = line,
                        colors = state.lineColors(line.code, line.colorArgb, line.textColorArgb),
                        favorite = line.code in state.favorites,
                        onSelect = { onSelect(line.code) },
                        onFavorite = { onFavorite(line.code) },
                    )
                }
            }
        }
    }
}

@Composable
private fun SearchRow(
    line: LineSummary,
    colors: Pair<Color, Color>,
    favorite: Boolean,
    onSelect: () -> Unit,
    onFavorite: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onSelect)
            .padding(start = 12.dp, end = 4.dp),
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
        PinButton(pinned = favorite, what = "linha ${line.code}", onClick = onFavorite)
    }
}

@Composable
private fun LocateButton(onClick: () -> Unit, modifier: Modifier = Modifier) {
    Surface(
        onClick = onClick,
        modifier = modifier
            .padding(end = 14.dp, bottom = 14.dp)
            .size(50.dp),
        shape = RoundedCornerShape(16.dp),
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
    onActivePlaced: (Float) -> Unit,
    modifier: Modifier = Modifier,
) {
    val byCode = remember(state.catalog) { state.catalog.associateBy { it.code } }
    val serverNow = System.currentTimeMillis() + state.serverOffsetMs
    val focused = state.overlay == Overlay.LINE
    val pinnedFocus = focused && state.pinnedBuses.any { it.line == state.selectedCode && it.id == state.selectedBusId }
    @Composable
    fun LineChip(code: String) {
        val active = focused && !pinnedFocus && code == state.selectedCode
        RailChip(
            code = code,
            colors = state.lineColors(code, byCode[code]?.colorArgb, byCode[code]?.textColorArgb),
            label = "Linha $code",
            active = active,
            onPlaced = onActivePlaced,
            onClick = { if (active) onClose() else onLine(code) },
        )
    }

    Column(
        modifier = modifier
            .verticalScroll(rememberScrollState())
            .padding(start = 12.dp, top = 4.dp, end = 8.dp, bottom = 12.dp),
        verticalArrangement = Arrangement.spacedBy(9.dp),
    ) {
        state.selectedCode?.takeIf { focused && !pinnedFocus && it !in state.favorites }?.let { LineChip(it) }
        state.pinnedBuses.forEach { pin ->
            val active = pinnedFocus && pin.id == state.selectedBusId
            val entry = state.live[pin.line]
            val silent = (!focused || pin.line == state.selectedCode) && entry != null && entry.buses.none { it.id == pin.id && !it.isSilent(serverNow) }
            RailChip(
                code = pin.line,
                colors = state.lineColors(pin.line, byCode[pin.line]?.colorArgb, byCode[pin.line]?.textColorArgb),
                label = "Ônibus ${pin.id}, linha ${pin.line}" + if (silent) ", sem sinal" else "",
                pinned = true,
                silent = silent,
                active = active,
                onPlaced = onActivePlaced,
                onClick = { if (active) onClose() else onBus(pin.line, pin.id) },
            )
        }
        state.favorites.forEach { LineChip(it) }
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
    onPlaced: (Float) -> Unit = {},
    onClick: () -> Unit,
) {
    val content = if (silent) Color.White else colors.second
    Surface(
        onClick = onClick,
        modifier = Modifier
            .size(width = 62.dp, height = 42.dp)
            .then(if (active) Modifier.onGloballyPositioned { onPlaced(it.positionInRoot().y) } else Modifier)
            .semantics {
                contentDescription = label
                selected = active
            },
        shape = RoundedCornerShape(12.dp),
        color = if (silent) Color(0xFF8A949B) else colors.first,
        border = BorderStroke(if (active) 3.dp else 2.dp, if (active) MaterialTheme.colorScheme.onSurface else Color.White),
        shadowElevation = 4.dp,
    ) {
        Row(horizontalArrangement = Arrangement.Center, verticalAlignment = Alignment.CenterVertically) {
            if (pinned) {
                Icon(painterResource(R.drawable.ic_pushpin), contentDescription = null, tint = content, modifier = Modifier.size(14.dp))
            }
            Text(
                text = code,
                color = content,
                fontSize = if (code.length > 6) 11.sp else if (code.length > 4 || pinned) 14.sp else 17.sp,
                fontWeight = FontWeight.ExtraBold,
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
    val headsign = dirs.firstOrNull { it.index == if (bus != null) bus.dirIndex else state.selectedDirIndex }?.headsign.orEmpty()
    val title = when {
        line == null -> "Abrindo a linha…"
        headsign.isNotBlank() -> "Para $headsign"
        else -> line.name.ifBlank { "Linha $code" }
    }
    val where = when {
        state.error != null -> "Sem atualização agora"
        bus != null -> busPlace(bus)
        pin != null -> "Sem sinal agora"
        else -> null
    }
    val saved = pin != null || code in state.favorites
    val accent = state.lineColors(code, line?.colorArgb, line?.textColorArgb).first
    Surface(
        modifier = modifier.width(264.dp),
        shape = RoundedCornerShape(16.dp),
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 8.dp,
    ) {
        Column(Modifier.padding(12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Column(Modifier.padding(horizontal = 2.dp)) {
                Text(title, fontSize = 16.sp, lineHeight = 20.sp, fontWeight = FontWeight.Bold, maxLines = 1, overflow = TextOverflow.Ellipsis)
                if (where != null) {
                    Text(
                        text = where,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                        fontSize = 13.sp,
                        lineHeight = 18.sp,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
            }
            if (dirs.size > 1 && pin == null) {
                val scrolls = dirs.size > 2
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(12.dp))
                        .background(Color(0xFFEEF2F4))
                        .then(if (scrolls) Modifier.horizontalScroll(rememberScrollState()) else Modifier)
                        .padding(3.dp),
                ) {
                    val slot = if (scrolls) Modifier.width(80.dp) else Modifier.weight(1f)
                    dirs.forEach { dir ->
                        DirOption(dir.label(), state.selectedDirIndex == dir.index, accent, slot) { vm.selectDir(dir.index) }
                    }
                    DirOption(if (scrolls) "Todos" else "Ambos", state.selectedDirIndex == null, accent, slot) { vm.selectDir(null) }
                }
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                CardAction("Detalhes", null, true, line != null, Modifier.weight(1f)) { vm.showDetails(true) }
                CardAction(
                    label = if (saved) "Remover" else "Fixar",
                    icon = if (saved) R.drawable.ic_close else R.drawable.ic_pushpin_empty,
                    primary = false,
                    enabled = true,
                    modifier = Modifier.weight(1f),
                ) {
                    if (pin != null) vm.togglePinnedBus(pin.line, pin.id) else vm.toggleFavorite(code)
                    if (saved) vm.closeLine()
                }
            }
        }
    }
}

@Composable
private fun DirOption(label: String, selected: Boolean, accent: Color, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.height(38.dp),
        shape = RoundedCornerShape(9.dp),
        color = if (selected) accent else Color.Transparent,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = label,
                color = if (selected) Color.White else MaterialTheme.colorScheme.onSurface,
                fontSize = 14.sp,
                fontWeight = FontWeight.SemiBold,
                maxLines = 1,
            )
        }
    }
}

@Composable
private fun CardAction(label: String, icon: Int?, primary: Boolean, enabled: Boolean, modifier: Modifier, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    val content = if (primary) Color.White else ink
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = modifier.height(44.dp),
        shape = RoundedCornerShape(12.dp),
        color = if (!primary) Color.Transparent else if (enabled) ink else ink.copy(alpha = 0.5f),
        border = if (primary) null else BorderStroke(1.5.dp, Color(0xFFDCE3E7)),
    ) {
        Row(
            horizontalArrangement = Arrangement.spacedBy(5.dp, Alignment.CenterHorizontally),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            if (icon != null) Icon(painterResource(icon), contentDescription = null, tint = content, modifier = Modifier.size(18.dp))
            Text(label, color = content, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1)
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
            text = "Busque uma linha e toque no alfinete para fixar. Dá para acompanhar até $maxLines de uma vez.",
            fontSize = 15.sp,
            lineHeight = 21.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        Button(
            onClick = onLocate,
            shape = RoundedCornerShape(14.dp),
            modifier = Modifier
                .padding(top = 8.dp)
                .fillMaxWidth()
                .height(50.dp),
        ) {
            Text("Ver pontos perto de mim", fontSize = 16.sp, fontWeight = FontWeight.SemiBold)
        }
    }
}
