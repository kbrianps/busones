package com.kbrianps.busones.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbrianps.busones.R
import com.kbrianps.busones.core.data.SILENT_AFTER_MS
import com.kbrianps.busones.core.data.whyEmpty
import com.kbrianps.busones.core.model.Resting
import com.kbrianps.busones.ui.BusonesUiState
import com.kbrianps.busones.core.data.destinations
import com.kbrianps.busones.core.data.goesTo
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.model.LineDetail
import com.kbrianps.busones.ui.formatAge
import com.kbrianps.busones.ui.formatDistance
import kotlinx.coroutines.delay

/** A "placa" da linha: o número é o elemento principal, como no letreiro. */
@Composable
fun LineBadge(
    code: String,
    color: Color,
    textColor: Color = Color.White,
    modifier: Modifier = Modifier,
    height: Dp = 26.dp,
    fontSize: Int = 14,
) {
    val size = when {
        code.length <= 4 -> fontSize
        code.length <= 6 -> (fontSize - 2).coerceAtLeast(10)
        else -> (fontSize - 4).coerceAtLeast(8)
    }
    Box(
        modifier = modifier
            .defaultMinSize(minWidth = height * 1.75f, minHeight = height)
            .clip(CircleShape)
            .background(color)
            .padding(horizontal = if (code.length <= 4) 12.dp else 10.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = code,
            color = textColor,
            fontSize = size.sp,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Clip,
        )
    }
}

@Composable
fun PinButton(pinned: Boolean, what: String, tint: Color? = null, onClick: () -> Unit) {
    IconButton(onClick = onClick) {
        Icon(
            painter = painterResource(if (pinned) R.drawable.ic_pushpin else R.drawable.ic_pushpin_empty),
            contentDescription = if (pinned) "Soltar $what" else "Fixar $what",
            tint = tint ?: if (pinned) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurfaceVariant,
        )
    }
}

@Composable
fun RoundButton(icon: Int, label: String, enabled: Boolean = true, onClick: () -> Unit) {
    Surface(
        onClick = onClick,
        enabled = enabled,
        modifier = Modifier.size(48.dp),
        shape = CircleShape,
        color = MaterialTheme.colorScheme.surfaceVariant,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Icon(
                painter = painterResource(icon),
                contentDescription = label,
                tint = MaterialTheme.colorScheme.onSurface.copy(alpha = if (enabled) 1f else 0.5f),
                modifier = Modifier.size(22.dp),
            )
        }
    }
}

@Composable
fun SheetHead(title: String, detail: String? = null, badge: @Composable () -> Unit = {}, actions: @Composable () -> Unit) {
    Row(
        modifier = Modifier.padding(start = 20.dp, top = 18.dp, end = 16.dp, bottom = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        badge()
        Column(Modifier.weight(1f)) {
            Text(title, fontSize = 18.sp, lineHeight = 23.sp, fontWeight = FontWeight.Bold, maxLines = 3, overflow = TextOverflow.Ellipsis)
            if (detail != null) {
                Text(
                    text = detail,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                    fontSize = 14.sp,
                    lineHeight = 19.sp,
                    maxLines = 2,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        actions()
    }
}

@Composable
fun DestinationPicker(line: LineDetail, chosen: Int?, onSelect: (Int?) -> Unit) {
    val options = remember(line) { line.destinations() }
    val only = options.singleOrNull()
    if (options.isEmpty()) return
    val all = if (options.size == 2) "Ambos" else "Todos"
    Column(Modifier.padding(start = 16.dp, end = 16.dp, bottom = 18.dp)) {
        Text(
            text = if (only == null) "Indo para" else if (line.dirs.first().circular) "Circular" else "Indo para ${only.name}",
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            fontSize = 14.sp,
            modifier = Modifier.padding(start = 4.dp, bottom = 6.dp),
        )
        if (only == null) BoxWithConstraints(
            Modifier
                .fillMaxWidth()
                .background(MaterialTheme.colorScheme.surfaceVariant, RoundedCornerShape(26.dp))
                .padding(4.dp),
        ) {
            val slot = (maxWidth - 4.dp * options.size) / (options.size + 1)
            val stacked = LocalDensity.current.fontScale.let { scale -> options.any { (it.name.length * 8 * scale + 16).dp > slot } }
            val items: @Composable (Modifier) -> Unit = { modifier ->
                options.forEach { (index, name) ->
                    DestinationOption(name, chosen != null && line.goesTo(index, chosen), modifier) { onSelect(index) }
                }
                DestinationOption(all, chosen == null, modifier) { onSelect(null) }
            }
            if (stacked) {
                Column(verticalArrangement = Arrangement.spacedBy(4.dp)) { items(Modifier.fillMaxWidth()) }
            } else {
                Row(horizontalArrangement = Arrangement.spacedBy(4.dp)) { items(Modifier.width(slot)) }
            }
        }
    }
}

@Composable
private fun DestinationOption(name: String, selected: Boolean, modifier: Modifier, onClick: () -> Unit) {
    Surface(
        selected = selected,
        onClick = onClick,
        modifier = modifier.height(48.dp),
        shape = CircleShape,
        color = if (selected) MaterialTheme.colorScheme.surface else Color.Transparent,
        shadowElevation = if (selected) 2.dp else 0.dp,
    ) {
        Box(contentAlignment = Alignment.Center) {
            Text(
                text = name,
                fontSize = 15.sp,
                fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

val SheetShape = RoundedCornerShape(topStart = 28.dp, topEnd = 28.dp)

@Composable
fun rememberNow(): Long {
    var now by remember { mutableLongStateOf(System.currentTimeMillis()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1000L)
            now = System.currentTimeMillis()
        }
    }
    return now
}

fun emptyText(state: BusonesUiState, line: LineDetail, buses: List<Bus>, serverNowMs: Long): String {
    val dirs = line.dirs.filter { line.goesTo(it.index, state.selectedDirIndex) }
    return whyEmpty(
        code = line.code,
        dirs = dirs,
        where = if (dirs.size == line.dirs.size) "desta linha" else "para esse destino",
        resting = buses.count { it.idle != null },
        nowMs = serverNowMs,
        offline = state.offline && state.error != null,
        failed = state.error != null,
    )
}

fun busPlace(bus: Bus): String = when (bus.idle) {
    Resting.GARAGE -> "Na garagem"
    Resting.AWAY -> "Fora do trajeto, sem rodar a linha"
    null -> routePlace(bus)
}

private fun routePlace(bus: Bus): String = bus.nextStop
    ?.let { "A ${formatDistance(bus.distanceToNextStopM ?: 0.0)} de ${it.name}" }
    ?: if (bus.dirIndex == null) "Destino ainda não confirmado" else "Fora do trajeto"

@Composable
fun BusPlace(place: String, detail: String, modifier: Modifier = Modifier) {
    Column(modifier) {
        Text(place, fontSize = 15.sp, fontWeight = FontWeight.SemiBold, maxLines = 1, overflow = TextOverflow.Ellipsis)
        Text(
            text = detail,
            fontSize = 13.sp,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

fun fixAgeText(ageMs: Long): String =
    if (ageMs > SILENT_AFTER_MS) "sem sinal há ${ageMs / 60_000L} min" else "há ${formatAge(ageMs)}"

@Composable
fun FixAge(ageMs: Long) {
    val silent = ageMs > SILENT_AFTER_MS
    Text(
        text = fixAgeText(ageMs).replace("sinal há", "sinal\nhá"),
        textAlign = TextAlign.End,
        fontSize = 13.sp,
        fontWeight = if (silent) FontWeight.Bold else FontWeight.Normal,
        color = if (silent) MaterialTheme.colorScheme.error else MaterialTheme.colorScheme.onSurfaceVariant,
    )
}
