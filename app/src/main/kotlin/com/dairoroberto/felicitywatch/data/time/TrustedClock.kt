package com.dairoroberto.felicitywatch.data.time

import android.content.Context
import android.content.SharedPreferences
import java.time.Clock
import java.time.Instant
import java.time.ZoneId
import java.time.ZoneOffset
import kotlin.math.abs
import kotlin.math.roundToLong

/**
 * Hora real, independiente del reloj del teléfono.
 *
 * Caso real (diciembre 2026): un teléfono con la hora puesta a mano y la
 * zona horaria equivocada guardaba todas las lecturas 1 hora en el futuro.
 * El historial en Supabase, la vista de la master y los clientes quedaban
 * corridos, y comparar con las horas de Felicity no cuadraba.
 *
 * Cada respuesta de Felicity o Supabase trae la hora del servidor en el
 * encabezado `Date`; [onServerDate] calcula cuánto se desvía el teléfono y
 * [now] lo corrige. El desfase se guarda para que valga desde el arranque,
 * antes de la primera respuesta.
 *
 * Zona horaria: lo que el usuario ve en la barra de estado es la hora del
 * teléfono en SU zona, y esa hora suele estar bien aunque la zona esté mal
 * (justamente porque la puso a mano mirando un reloj correcto). Si el
 * teléfono está desfasado, [zone] devuelve la zona que hace que las horas
 * reales se muestren igual que la barra de estado. Si no hay desfase, es la
 * zona del sistema tal cual, con sus cambios de horario.
 */
object TrustedClock {

    private const val PREFS = "trusted_clock"
    private const val KEY_OFFSET = "server_offset_millis"

    /** Por debajo de esto el reloj del teléfono se considera correcto. */
    private const val SIGNIFICANT_SKEW_MILLIS = 2 * 60_000L

    /** El encabezado Date tiene precisión de segundos: cambios menores no se guardan. */
    private const val MIN_UPDATE_MILLIS = 2_000L

    /** Respuestas más lentas que esto dan una medición imprecisa: se ignoran. */
    private const val MAX_ROUND_TRIP_MILLIS = 5_000L

    @Volatile
    private var offsetMillis: Long = 0L

    @Volatile
    private var prefs: SharedPreferences? = null

    fun init(context: Context) {
        val p = context.applicationContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)
        prefs = p
        offsetMillis = p.getLong(KEY_OFFSET, 0L)
    }

    /**
     * Registra la hora de un servidor. [sentAtMillis] y [receivedAtMillis] son
     * del reloj del teléfono (los que da OkHttp); se toma el punto medio como
     * el momento en que el servidor fechó la respuesta.
     */
    fun onServerDate(serverDateMillis: Long, sentAtMillis: Long, receivedAtMillis: Long) {
        val roundTrip = receivedAtMillis - sentAtMillis
        if (roundTrip < 0 || roundTrip > MAX_ROUND_TRIP_MILLIS) return
        val localMid = sentAtMillis + roundTrip / 2
        // Date viene truncado al segundo: el valor real está, en promedio, medio segundo después.
        val sample = serverDateMillis + 500 - localMid
        if (abs(sample - offsetMillis) < MIN_UPDATE_MILLIS) return
        offsetMillis = sample
        prefs?.edit()?.putLong(KEY_OFFSET, sample)?.apply()
    }

    /** Diferencia servidor − teléfono, en milisegundos (negativo = el teléfono va adelantado). */
    val skewMillis: Long get() = offsetMillis

    fun currentTimeMillis(): Long = System.currentTimeMillis() + offsetMillis

    fun now(): Instant = Instant.ofEpochMilli(currentTimeMillis())

    fun zone(): ZoneId {
        val system = ZoneId.systemDefault()
        val skew = offsetMillis
        if (abs(skew) < SIGNIFICANT_SKEW_MILLIS) return system
        // Hora de pared del teléfono = reloj del teléfono + su zona. Para que la
        // hora real se vea igual, la zona efectiva es la del sistema menos el
        // desfase, redondeada a 15 min (las zonas reales van en cuartos de hora).
        val systemOffsetSeconds = system.rules.getOffset(Instant.now()).totalSeconds
        val effective = systemOffsetSeconds - skew / 1000.0
        val rounded = ((effective / 900.0).roundToLong() * 900).coerceIn(-18L * 3600, 18L * 3600)
        return if (rounded.toInt() == systemOffsetSeconds) system else ZoneOffset.ofTotalSeconds(rounded.toInt())
    }

    /** Para `LocalDate.now(TrustedClock.clock)` y similares. */
    val clock: Clock = TrustedJavaClock(null)

    private class TrustedJavaClock(private val fixedZone: ZoneId?) : Clock() {
        override fun getZone(): ZoneId = fixedZone ?: zone()
        override fun withZone(zone: ZoneId): Clock = TrustedJavaClock(zone)
        override fun instant(): Instant = now()
        override fun millis(): Long = currentTimeMillis()
    }

    /** Solo para pruebas. */
    internal fun setOffsetForTest(millis: Long) {
        offsetMillis = millis
    }
}
