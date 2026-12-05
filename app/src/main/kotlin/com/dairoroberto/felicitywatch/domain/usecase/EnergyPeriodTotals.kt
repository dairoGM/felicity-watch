package com.dairoroberto.felicitywatch.domain.usecase

import com.dairoroberto.felicitywatch.data.local.PowerReadingEntity
import java.time.Instant
import java.time.ZoneId
import com.dairoroberto.felicitywatch.data.time.TrustedClock

/** Totales de energía PV generada para Hoy / últimos 7 días / últimos 30
 * días — las tres ventanas quedan dentro de lo que el historial local
 * puede calcular con precisión real (se retiene solo 30 días, ver
 * [com.dairoroberto.felicitywatch.data.repository.PowerHistoryRepository]),
 * sin aproximar "mes" o "año" con datos que no existen. */
data class EnergyPeriodTotals(
    val todayKwh: Double,
    val last7DaysKwh: Double,
    val last30DaysKwh: Double
)

/** Energía de un día y si viene del contador del inversor o fue estimada por
 * esta app — la UI lo usa para avisar cuando el número es una aproximación. */
data class DailyPvEnergy(val kwh: Double, val estimated: Boolean)

/**
 * kWh generados por día dentro de [readings].
 *
 * Fuente primaria: el ÚLTIMO valor de "energía del día" (`ePvToday`) leído en
 * cada fecha local — el inversor ya acumula y resetea a medianoche, así que
 * sumar lecturas inflaría el número.
 *
 * Fallback por día: cuando ESE día no tiene ni una sola lectura con
 * `ePvToday` poblado (campo que, según el propio mapper, "no es consistente
 * entre modelos" — en la práctica, algunos snapshots del inversor
 * simplemente no lo traen), se integra la potencia instantánea
 * (`pvPowerWatts`) en el tiempo con la regla del trapecio. Sin este
 * respaldo, un día entero sin ese campo hacía desaparecer el tile de total
 * por completo — no un número impreciso, directamente nada — aunque la app
 * tuviera cientos de lecturas de potencia para ese mismo día, visibles en el
 * propio gráfico de abajo.
 */
fun dailyPvEnergyKwh(readings: List<PowerReadingEntity>, zone: ZoneId): Map<java.time.LocalDate, DailyPvEnergy> {
    val byDay = readings.groupBy { Instant.ofEpochMilli(it.timestampEpochMillis).atZone(zone).toLocalDate() }

    return byDay.mapNotNull { (day, dayReadings) ->
        val fromCounter = dayReadings
            .filter { it.pvEnergyTodayKwh != null }
            .maxByOrNull { it.timestampEpochMillis }
            ?.pvEnergyTodayKwh

        val entry = if (fromCounter != null) {
            DailyPvEnergy(fromCounter, estimated = false)
        } else {
            integratePvEnergyKwh(dayReadings)?.let { DailyPvEnergy(it, estimated = true) }
        }
        entry?.let { day to it }
    }.toMap()
}

/**
 * Integra `pvPowerWatts` en el tiempo (regla del trapecio) para estimar la
 * energía del día cuando no hay contador del inversor que usar.
 *
 * No es tan preciso como `ePvToday` (que el inversor calcula internamente,
 * probablemente con más resolución temporal que el intervalo de polling de
 * esta app), pero es muchísimo mejor que no mostrar nada: con el intervalo
 * por defecto (30s) el error es marginal para una curva de generación solar,
 * que cambia suavemente salvo por nubes pasajeras.
 */
private fun integratePvEnergyKwh(dayReadings: List<PowerReadingEntity>): Double? {
    val points = dayReadings
        .filter { it.pvPowerWatts != null }
        .sortedBy { it.timestampEpochMillis }
    if (points.size < 2) return null

    var wattSeconds = 0.0
    for (i in 1 until points.size) {
        val prev = points[i - 1]
        val curr = points[i]
        val deltaSeconds = (curr.timestampEpochMillis - prev.timestampEpochMillis) / 1000.0
        // Hueco de lecturas (app cerrada, sin conexión): un hueco largo no es
        // generación continua a ese nivel de potencia, así que no se integra
        // ese tramo — evita inflar el total por una desconexión de horas.
        if (deltaSeconds <= 0 || deltaSeconds > MAX_GAP_SECONDS) continue
        val avgWatts = (prev.pvPowerWatts!! + curr.pvPowerWatts!!) / 2.0
        wattSeconds += avgWatts * deltaSeconds
    }
    return wattSeconds / 3_600_000.0 // Ws -> kWh
}

/** El intervalo de polling es configurable hasta 1h
 * ([com.dairoroberto.felicitywatch.data.local.AppPreferences.MAX_POLLING_INTERVAL_SECONDS]);
 * el umbral de hueco tiene que quedar holgadamente por encima de eso o
 * descartaría tramos legítimos de alguien con un intervalo largo, no solo
 * desconexiones reales. */
private const val MAX_GAP_SECONDS = 2 * 3_600

/**
 * Mismo criterio que [com.dairoroberto.felicitywatch.ui.report.DailyGenerationReportCard]:
 * el inversor acumula internamente y resetea "energía del día" a
 * medianoche, así que el total de cada día es el ÚLTIMO valor leído ese
 * día (no una suma de lecturas, que inflaría el número).
 */
fun computeEnergyPeriodTotals(readings: List<PowerReadingEntity>, now: Instant): EnergyPeriodTotals {
    val zone = TrustedClock.zone()
    val today = now.atZone(zone).toLocalDate()

    val dailyTotals = readings
        .filter { it.pvEnergyTodayKwh != null }
        .groupBy { Instant.ofEpochMilli(it.timestampEpochMillis).atZone(zone).toLocalDate() }
        .mapValues { (_, dayReadings) -> dayReadings.maxBy { it.timestampEpochMillis }.pvEnergyTodayKwh!! }

    val todayKwh = dailyTotals[today] ?: 0.0
    val last7DaysKwh = dailyTotals.filterKeys { !it.isBefore(today.minusDays(6)) }.values.sum()
    val last30DaysKwh = dailyTotals.filterKeys { !it.isBefore(today.minusDays(29)) }.values.sum()

    return EnergyPeriodTotals(todayKwh = todayKwh, last7DaysKwh = last7DaysKwh, last30DaysKwh = last30DaysKwh)
}
