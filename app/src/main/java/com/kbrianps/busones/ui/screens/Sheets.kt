package com.kbrianps.busones.ui.screens

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.widthIn
import androidx.compose.material3.HorizontalDivider
import androidx.compose.ui.draw.drawBehind
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.text.style.TextAlign
import com.kbrianps.busones.ui.components.BusPlace
import com.kbrianps.busones.ui.components.FixAge
import com.kbrianps.busones.ui.components.fixAgeText
import com.kbrianps.busones.ui.components.SheetShape
import com.kbrianps.busones.ui.components.busPlace
import com.kbrianps.busones.ui.components.rememberNow
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbrianps.busones.R
import com.kbrianps.busones.core.data.MAX_FIX_AGE_MS
import com.kbrianps.busones.core.data.inDirection
import com.kbrianps.busones.core.data.isSilent
import com.kbrianps.busones.core.data.label
import com.kbrianps.busones.core.geo.stopsAway
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDir
import com.kbrianps.busones.ui.BusonesUiState
import com.kbrianps.busones.ui.BusonesViewModel
import com.kbrianps.busones.ui.components.LineBadge
import com.kbrianps.busones.ui.components.PinButton
import com.kbrianps.busones.ui.formatAge
import com.kbrianps.busones.ui.formatDistance
import com.kbrianps.busones.ui.formatSpeed

@Composable
fun LineSheet(
    state: BusonesUiState,
    vm: BusonesViewModel,
    modifier: Modifier = Modifier,
) {
    val line = state.selectedLine ?: return
    val localNow = rememberNow()
    val serverNow = localNow + state.serverOffsetMs
    val shownDirs = line.dirs.filter { state.selectedDirIndex == null || it.index == state.selectedDirIndex }
    // Mesmo sem nova resposta do feed, um fix com mais de 5 min não fica no ar.
    val liveBuses = state.buses.filter { serverNow - it.fixAtMs <= MAX_FIX_AGE_MS }
    val dirBuses = liveBuses.filter { it.inDirection(state.selectedDirIndex) }

    val (lineColor, content) = state.lineColors(line.code, line.colorArgb, line.textColorArgb)
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SheetShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 14.dp,
    ) {
        Column(Modifier.navigationBarsPadding()) {
            Column(
                Modifier
                    .fillMaxWidth()
                    .background(lineColor)
                    .padding(start = 18.dp, end = 8.dp, top = 12.dp, bottom = 12.dp),
            ) {
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(
                        text = line.code,
                        color = content,
                        fontSize = if (line.code.length > 4) 19.sp else 26.sp,
                        fontWeight = FontWeight.ExtraBold,
                        maxLines = 1,
                    )
                    Text(
                        text = line.name.ifBlank { "Linha ${line.code}" },
                        color = content,
                        fontSize = 16.sp,
                        lineHeight = 20.sp,
                        fontWeight = FontWeight.SemiBold,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                        modifier = Modifier
                            .weight(1f)
                            .padding(start = 14.dp),
                    )
                    PinButton(
                        pinned = line.code in state.favorites,
                        what = "linha ${line.code}",
                        tint = content,
                        onClick = { vm.toggleFavorite(line.code) },
                    )
                    IconButton(onClick = { vm.showDetails(false) }) {
                        Icon(painterResource(R.drawable.ic_close), contentDescription = "Fechar detalhes", tint = content)
                    }
                }
                if (line.dirs.size > 1) {
                    DirectionRow(line.dirs, state.selectedDirIndex, content, vm::selectDir)
                }
            }
            Row(
                modifier = Modifier.padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.spacedBy(22.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                SheetTab("${dirBuses.size} ônibus", selected = state.lineTab == 0) { vm.selectLineTab(0) }
                SheetTab("${shownDirs.sumOf { it.stops.size }} paradas", selected = state.lineTab == 1) { vm.selectLineTab(1) }
                Text(
                    text = state.lastFetchedAtMs?.let { "atualizado há ${formatAge(localNow - it)}" } ?: "buscando",
                    fontSize = 12.sp,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    textAlign = TextAlign.End,
                    maxLines = 1,
                    modifier = Modifier.weight(1f),
                )
            }
            HorizontalDivider(color = MaterialTheme.colorScheme.outline)

            state.error?.let { err ->
                Surface(
                    modifier = Modifier
                        .padding(top = 8.dp)
                        .fillMaxWidth(),
                    shape = RoundedCornerShape(12.dp),
                    color = MaterialTheme.colorScheme.error.copy(alpha = 0.12f),
                ) {
                    Row(
                        modifier = Modifier.padding(start = 12.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = err,
                            color = MaterialTheme.colorScheme.error,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(onClick = { vm.clearError() }) {
                            Icon(
                                painter = painterResource(R.drawable.ic_close),
                                contentDescription = "Fechar aviso",
                                tint = MaterialTheme.colorScheme.error,
                            )
                        }
                    }
                }
            }

            Box(Modifier.padding(horizontal = 8.dp, vertical = 6.dp)) {
                if (state.lineTab == 0) {
                    BusList(
                        state = state,
                        buses = dirBuses,
                        dirs = shownDirs,
                        serverNow = serverNow,
                        onBusTap = { vm.selectBus(it) },
                        onPin = { vm.togglePinnedBus(line.code, it) },
                    )
                } else {
                    StopsList(
                        state = state,
                        buses = liveBuses,
                        dirs = shownDirs,
                        lineColor = lineColor,
                        serverNow = serverNow,
                        onStopTap = { vm.selectStop(it) },
                    )
                }
            }
        }
    }
}

@Composable
private fun DirectionRow(dirs: List<LineDir>, selectedIndex: Int?, content: Color, onSelect: (Int?) -> Unit) {
    val scrolls = dirs.size > 2
    Row(
        modifier = Modifier
            .padding(top = 10.dp, end = 10.dp)
            .fillMaxWidth()
            .then(if (scrolls) Modifier.horizontalScroll(rememberScrollState()) else Modifier),
        horizontalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        val slot = if (scrolls) Modifier.width(120.dp) else Modifier.weight(1f)
        dirs.sortedBy { it.label() }.forEach { dir ->
            DirectionButton(dir.label(), dir.headsign, selectedIndex == dir.index, content, slot) { onSelect(dir.index) }
        }
        DirectionButton(if (scrolls) "Todos" else "Ambos", "", selectedIndex == null, content, slot) { onSelect(null) }
    }
}

@Composable
private fun DirectionButton(
    label: String,
    place: String,
    selected: Boolean,
    content: Color,
    modifier: Modifier,
    onClick: () -> Unit,
) {
    val color = if (selected) MaterialTheme.colorScheme.onSurface else content
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = RoundedCornerShape(11.dp),
        color = if (selected) Color.White else Color.Transparent,
        border = if (selected) null else BorderStroke(1.5.dp, content),
    ) {
        Column(
            modifier = Modifier.padding(horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally,
            verticalArrangement = Arrangement.Center,
        ) {
            Text(label, color = color, fontSize = 14.sp, lineHeight = 17.sp, fontWeight = FontWeight.Bold, maxLines = 1)
            if (place.isNotBlank()) {
                Text(place, color = color, fontSize = 12.sp, lineHeight = 15.sp, maxLines = 1, overflow = TextOverflow.Ellipsis)
            }
        }
    }
}

@Composable
private fun SheetTab(text: String, selected: Boolean, onClick: () -> Unit) {
    val ink = MaterialTheme.colorScheme.onSurface
    Text(
        text = text,
        fontSize = 15.sp,
        fontWeight = FontWeight.SemiBold,
        color = if (selected) ink else MaterialTheme.colorScheme.onSurfaceVariant,
        maxLines = 1,
        modifier = Modifier
            .clickable(onClick = onClick)
            .drawBehind {
                if (selected) drawRect(ink, Offset(0f, size.height - 3.dp.toPx()), Size(size.width, 3.dp.toPx()))
            }
            .padding(vertical = 13.dp),
    )
}

@Composable
private fun BusList(
    state: BusonesUiState,
    buses: List<Bus>,
    dirs: List<LineDir>,
    serverNow: Long,
    onBusTap: (String) -> Unit,
    onPin: (String) -> Unit,
) {
    if (buses.isEmpty()) {
        Text(
            text = if (state.fetching) "Procurando ônibus na rua…" else "Nenhum ônibus ${if (dirs.size > 1) "desta linha" else "deste sentido"} está transmitindo agora.",
            modifier = Modifier.padding(horizontal = 8.dp, vertical = 16.dp),
            fontSize = 15.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 290.dp),
    ) {
        items(buses, key = { it.id }) { bus ->
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 56.dp)
                    .clip(RoundedCornerShape(14.dp))
                    .background(if (state.selectedBusId == bus.id) MaterialTheme.colorScheme.surfaceVariant else Color.Transparent)
                    .clickable { onBusTap(bus.id) }
                    .padding(start = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                val headsign = if (dirs.size > 1) dirs.firstOrNull { it.index == bus.dirIndex }?.headsign.orEmpty() else ""
                BusPlace(
                    place = busPlace(bus),
                    detail = if (bus.isSilent(serverNow)) "Posição antiga, ônibus ${bus.id}"
                    else (if (headsign.isBlank()) "Ônibus ${bus.id}" else "Para $headsign, ônibus ${bus.id}") + (bus.speedKmh?.let { ", ${formatSpeed(it)}" } ?: ""),
                    modifier = Modifier
                        .weight(1f)
                        .padding(end = 12.dp),
                )
                FixAge(serverNow - bus.fixAtMs)
                PinButton(
                    pinned = state.pinnedBuses.any { it.id == bus.id },
                    what = "ônibus ${bus.id}",
                    onClick = { onPin(bus.id) },
                )
            }
        }
    }
}

private data class Arrival(val bus: Bus, val stopsAway: Int, val distanceM: Double)

@Composable
private fun StopsList(
    state: BusonesUiState,
    buses: List<Bus>,
    dirs: List<LineDir>,
    lineColor: Color,
    serverNow: Long,
    onStopTap: (String) -> Unit,
) {
    if (dirs.all { it.stops.isEmpty() }) {
        Text(
            text = "Sem paradas cadastradas para este sentido.",
            modifier = Modifier.padding(vertical = 16.dp),
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )
        return
    }
    val stopDir = dirs.firstOrNull { dir -> dir.stops.any { it.id == state.selectedStopId } }
    val selectedIndex = stopDir?.stops?.indexOfFirst { it.id == state.selectedStopId } ?: -1
    val arrivals = if (stopDir == null) emptyList() else buses.mapNotNull { bus ->
        val along = bus.alongM ?: return@mapNotNull null
        if (bus.dirIndex != stopDir.index) return@mapNotNull null
        val away = stopsAway(stopDir.stops, selectedIndex, along) ?: return@mapNotNull null
        Arrival(bus, away, (stopDir.stops[selectedIndex].distM - along).coerceAtLeast(0.0))
    }.sortedWith(compareBy({ it.stopsAway }, { it.distanceM })).take(4)

    Column {
    if (stopDir != null) {
        val stop = stopDir.stops[selectedIndex]
        Surface(
            modifier = Modifier
                .fillMaxWidth()
                .padding(bottom = 6.dp),
            shape = RoundedCornerShape(14.dp),
            color = MaterialTheme.colorScheme.primaryContainer,
        ) {
            Column(Modifier.padding(12.dp)) {
                Text(
                    text = "Chegando em ${stop.name}",
                    fontWeight = FontWeight.SemiBold,
                    color = MaterialTheme.colorScheme.onPrimaryContainer,
                    style = MaterialTheme.typography.bodyMedium,
                )
                if (arrivals.isEmpty()) {
                    Text(
                        text = "Nenhum ônibus vindo para esta parada agora.",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onPrimaryContainer,
                    )
                } else {
                    arrivals.forEach { a ->
                        Text(
                            text = "${if (a.stopsAway <= 1) "1 parada" else "${a.stopsAway} paradas"}, ${formatDistance(a.distanceM)}, ônibus ${a.bus.id} ${fixAgeText(serverNow - a.bus.fixAtMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onPrimaryContainer,
                        )
                    }
                }
            }
        }
    }

    LazyColumn(
        modifier = Modifier
            .fillMaxWidth()
            .heightIn(max = 250.dp),
    ) {
        dirs.forEach { dir ->
        if (dirs.size > 1) item(key = "head-${dir.index}") {
            Text(
                text = "${dir.label()} para ${dir.headsign}",
                fontSize = 14.sp,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(start = 10.dp, top = 12.dp, bottom = 6.dp),
            )
        }
        itemsIndexed(dir.stops, key = { index, _ -> "${dir.index}-$index" }) { index, stop ->
            val selected = stop.id == state.selectedStopId
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .clip(RoundedCornerShape(12.dp))
                    .background(if (selected) MaterialTheme.colorScheme.primaryContainer else Color.Transparent)
                    .clickable { onStopTap(stop.id) }
                    .padding(horizontal = 10.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Canvas(Modifier.size(width = 28.dp, height = 48.dp)) {
                    val x = 9.dp.toPx()
                    val middle = size.height / 2
                    drawLine(
                        color = lineColor,
                        start = Offset(x, if (index == 0) middle else 0f),
                        end = Offset(x, if (index == dir.stops.lastIndex) middle else size.height),
                        strokeWidth = 5.dp.toPx(),
                    )
                    drawCircle(lineColor, 6.5.dp.toPx(), Offset(x, middle))
                    if (!selected) drawCircle(Color.White, 3.5.dp.toPx(), Offset(x, middle))
                }
                Column(Modifier.weight(1f)) {
                    Text(
                        text = stop.name,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (selected) FontWeight.SemiBold else FontWeight.Normal,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    if (stop.note.isNotBlank()) {
                        Text(
                            text = stop.note,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.onSurfaceVariant,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
                Text(
                    text = formatDistance(stop.distM),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
        }
    }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun NearbySheet(
    state: BusonesUiState,
    vm: BusonesViewModel,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier.fillMaxWidth(),
        shape = SheetShape,
        color = MaterialTheme.colorScheme.surface,
        shadowElevation = 14.dp,
    ) {
        Column(
            modifier = Modifier
                .navigationBarsPadding()
                .padding(start = 20.dp, end = 12.dp, top = 12.dp, bottom = 10.dp),
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Column(Modifier.weight(1f)) {
                    Text(
                        text = "Perto de você",
                        fontWeight = FontWeight.ExtraBold,
                        fontSize = 20.sp,
                    )
                    Text(
                        text = "Pontos em até 700 m",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                IconButton(onClick = { vm.closeNearby() }) {
                    Icon(
                        painter = painterResource(R.drawable.ic_close),
                        contentDescription = "Fechar",
                        tint = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
            }
            Spacer(Modifier.height(6.dp))
            when {
                state.nearbyLoading -> Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .heightIn(min = 120.dp),
                    contentAlignment = Alignment.Center,
                ) { CircularProgressIndicator() }
                state.nearbyStops.isEmpty() -> Text(
                    text = "Nenhum ponto com linhas mapeadas em 700 m. Tente buscar a linha pelo número.",
                    modifier = Modifier.padding(vertical = 20.dp),
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                else -> {
                    val byCode = remember(state.catalog) { state.catalog.associateBy { it.code } }
                    LazyColumn(
                        modifier = Modifier
                            .fillMaxWidth()
                            .heightIn(max = 400.dp),
                    ) {
                        items(state.nearbyStops, key = { it.id }) { stop ->
                            Column(
                                modifier = Modifier
                                    .fillMaxWidth()
                                    .clickable { vm.centerOn(stop.lat, stop.lon) }
                                    .padding(vertical = 8.dp),
                            ) {
                                Row(verticalAlignment = Alignment.CenterVertically) {
                                    Text(
                                        text = stop.name,
                                        fontWeight = FontWeight.Medium,
                                        style = MaterialTheme.typography.bodyMedium,
                                        modifier = Modifier.weight(1f),
                                    )
                                    Text(
                                        text = formatDistance(stop.distanceM),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    )
                                }
                                Spacer(Modifier.height(4.dp))
                                FlowRow(
                                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                                    verticalArrangement = Arrangement.spacedBy(4.dp),
                                ) {
                                    stop.lines.forEach { code ->
                                        val summary = byCode[code]
                                        val (color, text) = state.lineColors(code, summary?.colorArgb, summary?.textColorArgb)
                                        LineBadge(
                                            code = code,
                                            color = color,
                                            textColor = text,
                                            height = 36.dp,
                                            fontSize = 17,
                                            modifier = Modifier.clickable { vm.selectLine(code) },
                                        )
                                    }
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
fun SmallNotice(
    text: String,
    onDismiss: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Surface(
        modifier = modifier,
        shape = RoundedCornerShape(14.dp),
        color = MaterialTheme.colorScheme.inverseSurface,
        shadowElevation = 6.dp,
    ) {
        Row(
            modifier = Modifier.padding(start = 14.dp, end = 4.dp, top = 2.dp, bottom = 2.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = text,
                color = MaterialTheme.colorScheme.inverseOnSurface,
                style = MaterialTheme.typography.bodySmall,
                modifier = Modifier.weight(1f),
            )
            IconButton(onClick = onDismiss) {
                Icon(
                    painter = painterResource(R.drawable.ic_close),
                    contentDescription = "Fechar aviso",
                    tint = MaterialTheme.colorScheme.inverseOnSurface,
                )
            }
        }
    }
}
