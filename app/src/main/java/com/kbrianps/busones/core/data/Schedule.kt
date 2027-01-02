package com.kbrianps.busones.core.data

import com.kbrianps.busones.core.model.LineDir
import java.time.DayOfWeek
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneOffset
import java.time.temporal.ChronoUnit

private val WEEKDAYS = listOf("segunda", "terça", "quarta", "quinta", "sexta", "sábado", "domingo")
private val HOLIDAYS = setOf("01-01", "01-20", "04-21", "04-23", "05-01", "09-07", "10-12", "11-02", "11-15", "11-20", "12-25")
private val RIO = ZoneOffset.ofHours(-3)

private fun easter(year: Int): LocalDate {
    val a = year % 19
    val b = year / 100
    val c = year % 100
    val h = (19 * a + b - b / 4 - (b - (b + 8) / 25 + 1) / 3 + 15) % 30
    val l = (32 + 2 * (b % 4) + 2 * (c / 4) - h - c % 4) % 7
    val n = h + l - 7 * ((a + 11 * h + 22 * l) / 451) + 114
    return LocalDate.of(year, n / 31, n % 31 + 1)
}

fun serviceDay(date: LocalDate): Int = when {
    date.toString().substring(5) in HOLIDAYS || ChronoUnit.DAYS.between(easter(date.year), date) in setOf(-47L, -2L, 60L) -> 2
    date.dayOfWeek == DayOfWeek.SUNDAY -> 2
    date.dayOfWeek == DayOfWeek.SATURDAY -> 1
    else -> 0
}

data class Schedule(val everyMin: Int? = null, val back: String? = null)

fun schedule(dirs: List<LineDir>, nowMs: Long): Schedule? {
    val freq = dirs.flatMap { it.freq }
    if (freq.isEmpty()) return null
    val rio = Instant.ofEpochMilli(nowMs).atOffset(RIO)
    val today = rio.toLocalDate()
    fun running(type: Int, hour: Int) = freq.filter { (day, from, to) -> day == type && hour in from until to }
    val now = running(serviceDay(today), rio.hour)
    if (now.isNotEmpty()) return Schedule(everyMin = now.minOf { it[3] })
    for (h in rio.hour + 1 until 24 * 8) {
        val days = h / 24
        val date = today.plusDays(days.toLong())
        if (running(serviceDay(date), h % 24).isEmpty()) continue
        val day = when (days) {
            0 -> ""
            1 -> "amanhã "
            else -> "${WEEKDAYS[date.dayOfWeek.value - 1]} "
        }
        return Schedule(back = "$day${if (h % 24 <= 1) "à" else "às"} ${h % 24}h")
    }
    return null
}

fun restingText(count: Int, more: Boolean = false): String =
    if (count == 1) "${if (more) "Mais um" else "Um"} está na garagem ou parado fora do trajeto."
    else "${if (more) "Mais " else ""}$count estão na garagem ou parados fora do trajeto."

fun whyEmpty(
    code: String,
    dirs: List<LineDir>,
    where: String,
    resting: Int,
    nowMs: Long,
    offline: Boolean = false,
    failed: Boolean = false,
): String {
    if (offline) return "Sem internet. Os ônibus aparecem quando a conexão voltar."
    if (failed) return "O GPS da Prefeitura não respondeu. Tentando de novo."
    val plan = schedule(dirs, nowMs)
    if (plan?.back != null) return "A $code não roda neste horário. Volta ${plan.back}, pela tabela da Prefeitura."
    if (resting > 0) return "Nenhum ônibus $where em viagem agora. ${restingText(resting)}"
    return "Nenhum ônibus $where está transmitindo agora." + (plan?.everyMin?.let { " Pela tabela, passa um a cada $it min." } ?: "")
}
