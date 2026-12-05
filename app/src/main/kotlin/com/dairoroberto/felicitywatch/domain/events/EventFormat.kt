package com.dairoroberto.felicitywatch.domain.events

import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.abs
import kotlin.math.roundToInt

/** Formatos en español compartidos por el análisis y la UI de Eventos. */
object EventFormat {
    private val es = Locale("es", "ES")
    private val hourMinute = DateTimeFormatter.ofPattern("HH:mm")
    private val hourMinuteSecond = DateTimeFormatter.ofPattern("HH:mm:ss")

    /** "45 s", "1 min 30 s", "12 min", "1 h 53 min", "2 días 3 h". */
    fun duration(d: Duration): String {
        val total = d.seconds.coerceAtLeast(0)
        val days = total / 86_400
        val hours = (total % 86_400) / 3_600
        val minutes = (total % 3_600) / 60
        val seconds = total % 60
        return when {
            days > 0 -> if (hours > 0) "$days ${if (days == 1L) "día" else "días"} $hours h" else "$days ${if (days == 1L) "día" else "días"}"
            hours > 0 -> if (minutes > 0) "$hours h $minutes min" else "$hours h"
            minutes >= 10 -> "$minutes min"
            minutes > 0 -> if (seconds > 0) "$minutes min $seconds s" else "$minutes min"
            else -> "$seconds s"
        }
    }

    /** Hora local de la planta; con segundos solo si no son :00 (las alarmas traen minutos, las recuperaciones segundos). */
    fun time(instant: Instant, zone: ZoneId): String {
        val local = instant.atZone(zone)
        return if (local.second == 0) local.format(hourMinute) else local.format(hourMinuteSecond)
    }

    fun shortTime(instant: Instant, zone: ZoneId): String = instant.atZone(zone).format(hourMinute)

    fun volts(v: Double): String =
        if (abs(v - v.roundToInt()) < 0.05) "${v.roundToInt()} V" else String.format(es, "%.1f V", v)

    fun amps(a: Double): String = "${abs(a).roundToInt()} A"

    fun power(watts: Int): String =
        if (abs(watts) >= 1000) String.format(es, "%.1f kW", watts / 1000.0) else "$watts W"

    fun capitalized(text: String): String = text.replaceFirstChar { it.titlecase(es) }
}
