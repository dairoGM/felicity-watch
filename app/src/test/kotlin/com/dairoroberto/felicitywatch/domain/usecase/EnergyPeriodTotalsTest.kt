package com.dairoroberto.felicitywatch.domain.usecase

import com.dairoroberto.felicitywatch.data.local.PowerReadingEntity
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId

/**
 * Cubre el reporte de "Total generado" de PV, con foco en el bug real: el
 * tile desaparecía por completo cuando el día no traía el contador
 * `ePvToday` del inversor, aunque la app tuviera cientos de lecturas de
 * potencia para ese mismo día.
 */
class EnergyPeriodTotalsTest {

    private val zone: ZoneId = ZoneId.of("America/Santo_Domingo")
    private val day = LocalDate.of(2026, 10, 1)

    private fun millisAt(hour: Int, minute: Int = 0): Long =
        day.atTime(hour, minute).atZone(zone).toInstant().toEpochMilli()

    private fun reading(
        hour: Int,
        minute: Int = 0,
        pvWatts: Int? = null,
        pvEnergyTodayKwh: Double? = null
    ) = PowerReadingEntity(
        timestampEpochMillis = millisAt(hour, minute),
        pvPowerWatts = pvWatts,
        gridPowerWatts = null,
        socPercent = null,
        pvEnergyTodayKwh = pvEnergyTodayKwh
    )

    @Test
    fun `con contador del inversor usa el ultimo valor del dia, no estimado`() {
        val readings = listOf(
            reading(hour = 8, pvWatts = 500, pvEnergyTodayKwh = 1.0),
            reading(hour = 12, pvWatts = 1500, pvEnergyTodayKwh = 4.5),
            reading(hour = 18, pvWatts = 200, pvEnergyTodayKwh = 7.2)
        )

        val result = dailyPvEnergyKwh(readings, zone)

        assertEquals(1, result.size)
        val entry = result.getValue(day)
        assertEquals(7.2, entry.kwh, 0.001)
        assertFalse(entry.estimated)
    }

    @Test
    fun `sin contador del inversor estima integrando la potencia y lo marca`() {
        // Sin ePvToday en ninguna lectura del dia: este era exactamente el
        // caso de la captura del usuario (486 lecturas de potencia, 0
        // lecturas con el contador) donde el tile de total desaparecia.
        val readings = listOf(
            reading(hour = 10, minute = 0, pvWatts = 1000),
            reading(hour = 11, minute = 0, pvWatts = 2000)
        )

        val result = dailyPvEnergyKwh(readings, zone)

        assertEquals(1, result.size)
        val entry = result.getValue(day)
        // Trapecio: promedio 1500W * 1h = 1.5 kWh.
        assertEquals(1.5, entry.kwh, 0.001)
        assertTrue(entry.estimated)
    }

    @Test
    fun `un hueco largo de lecturas no se integra como generacion continua`() {
        val readings = listOf(
            reading(hour = 8, pvWatts = 1000),
            // 6 horas de hueco (muy por encima del intervalo de polling
            // maximo configurable, 1h): la app pudo estar cerrada o sin
            // conexion, integrar ese tramo a 1000W inventaria generacion
            // que nunca se midio.
            reading(hour = 14, pvWatts = 1000),
            reading(hour = 14, minute = 30, pvWatts = 1000)
        )

        val result = dailyPvEnergyKwh(readings, zone)

        val entry = result.getValue(day)
        // Solo se integra el tramo 14:00-14:30 (0.5h * 1000W = 0.5 kWh); el
        // hueco de 8am a 2pm se descarta.
        assertEquals(0.5, entry.kwh, 0.001)
    }

    @Test
    fun `un dia sin ningun dato de pv no aparece en el resultado`() {
        val readings = listOf(
            reading(hour = 8, pvWatts = null, pvEnergyTodayKwh = null)
        )

        val result = dailyPvEnergyKwh(readings, zone)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `un solo punto de potencia no alcanza para integrar`() {
        val readings = listOf(reading(hour = 12, pvWatts = 1500))

        val result = dailyPvEnergyKwh(readings, zone)

        assertTrue(result.isEmpty())
    }

    @Test
    fun `un rango de varios dias mezcla dias con contador y dias estimados`() {
        val day2 = day.plusDays(1)
        fun millisDay2(hour: Int): Long = day2.atTime(hour, 0).atZone(zone).toInstant().toEpochMilli()

        val readings = listOf(
            // Día 1: con contador.
            reading(hour = 18, pvWatts = 100, pvEnergyTodayKwh = 5.0),
            // Día 2: sin contador, se estima.
            PowerReadingEntity(
                timestampEpochMillis = millisDay2(10),
                pvPowerWatts = 1000,
                gridPowerWatts = null,
                socPercent = null
            ),
            PowerReadingEntity(
                timestampEpochMillis = millisDay2(11),
                pvPowerWatts = 2000,
                gridPowerWatts = null,
                socPercent = null
            )
        )

        val result = dailyPvEnergyKwh(readings, zone)

        assertEquals(2, result.size)
        assertFalse(result.getValue(day).estimated)
        assertTrue(result.getValue(day2).estimated)
        assertEquals(1.5, result.getValue(day2).kwh, 0.001) // (1000+2000)/2 * 1h
    }
}
