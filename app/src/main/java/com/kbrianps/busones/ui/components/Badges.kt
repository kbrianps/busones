package com.kbrianps.busones.ui.components

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.defaultMinSize
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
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
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.kbrianps.busones.R
import com.kbrianps.busones.core.model.Bus
import com.kbrianps.busones.core.data.SILENT_AFTER_MS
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
            .defaultMinSize(minWidth = height * 1.6f, minHeight = height)
            .clip(RoundedCornerShape(8.dp))
            .background(color)
            .padding(horizontal = if (code.length <= 4) 8.dp else 5.dp, vertical = 2.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = code,
            color = textColor,
            fontSize = size.sp,
            fontWeight = FontWeight.ExtraBold,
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

val SheetShape = RoundedCornerShape(topStart = 22.dp, topEnd = 22.dp)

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

fun busPlace(bus: Bus): String = bus.nextStop
    ?.let { "A ${formatDistance(bus.distanceToNextStopM ?: 0.0)} de ${it.name}" }
    ?: if (bus.dirIndex == null) "Sentido ainda não confirmado" else "Fora do trajeto"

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
