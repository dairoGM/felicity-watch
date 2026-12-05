package com.dairoroberto.felicitywatch.domain.usecase

import com.dairoroberto.felicitywatch.data.repository.SystemReading
import com.dairoroberto.felicitywatch.domain.model.BatteryReading
import com.dairoroberto.felicitywatch.domain.model.InverterReading
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test
import java.time.Instant

/** Valores tomados del historial real del 4-5 de diciembre de 2026. */
class BatteryPowerWattsTest {

    private val now = Instant.parse("2026-12-05T04:20:00Z")

    private fun inverter(pv: Int?, grid: Int?, load: Int?) =
        InverterReading(now, "INV", gridPowerWatts = grid, pvPowerWatts = pv, loadPowerWatts = load)

    private fun battery(volt: Double?, curr: Double?, bmsPower: Double? = null) =
        BatteryReading(now, "BAT", socPercent = 90, voltage = volt, current = curr, healthPercent = null, powerWatts = bmsPower)

    @Test
    fun `de noche con red cargando a 30A la potencia es positiva`() {
        // Antes: FV(0) - carga(1750) = -1750, como si estuviera descargando.
        val reading = SystemReading(inverter(pv = 0, grid = 3490, load = 1750), battery(54.0, 30.1))
        assertEquals(1625, batteryPowerWattsOf(reading))
    }

    @Test
    fun `de noche sin red descargando la potencia es negativa`() {
        val reading = SystemReading(inverter(pv = 0, grid = 0, load = 490), battery(53.1, -10.2))
        assertEquals(-542, batteryPowerWattsOf(reading))
    }

    @Test
    fun `sin voltaje o corriente usa bmsPower`() {
        val reading = SystemReading(inverter(pv = 0, grid = 3490, load = 1750), battery(null, null, bmsPower = 1628.99))
        assertEquals(1629, batteryPowerWattsOf(reading))
    }

    @Test
    fun `sin datos de bateria usa el balance FV mas red menos carga`() {
        val reading = SystemReading(inverter(pv = 0, grid = 3490, load = 1750), battery = null)
        assertEquals(1740, batteryPowerWattsOf(reading))
    }

    @Test
    fun `sin bateria ni inversor no inventa un valor`() {
        assertNull(batteryPowerWattsOf(SystemReading(inverter = null, battery = null)))
    }
}
