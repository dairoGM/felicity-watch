package com.dairoroberto.felicitywatch.domain.events

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertTrue
import org.junit.Test
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset

/**
 * Datos reales del corte del 4 de diciembre de 2026 (planta en UTC-05:00):
 * alarmas 19, 18 y 22 a las 23:23, cerradas a las 23:24:52, e historial de
 * Felicity de inversor y batería alrededor de esa hora.
 */
class EventAnalyzerTest {

    private val zone = ZoneOffset.ofHours(-5)
    private fun t(s: String): Instant = LocalDateTime.parse("2026-12-04T$s").atZone(zone).toInstant()

    private fun alarm(key: String, code: String, start: String = "23:23:00", end: String? = "23:24:52", source: AlarmSource = AlarmSource.INVERTER) =
        DeviceAlarm(code, key, source, "120308004826040053", t(start), end?.let { t(it) }, null, 1)

    private val nightAlarms = listOf(
        alarm(AlarmCatalog.BATTERY_LOW_OUTPUT_OFF, "22"),
        alarm(AlarmCatalog.BATTERY_OPEN_CIRCUIT, "19"),
        alarm(AlarmCatalog.BATTERY_UNDERVOLTAGE, "18")
    )

    private val inverterHistory = listOf(
        HistoryPoint(t("23:15:00"), gridVoltage = 108.2, loadWatts = 1740, pvWatts = 0, batteryVoltage = 54.0, batteryCurrent = 30.1, socPercent = 89),
        HistoryPoint(t("23:20:00"), gridVoltage = 108.1, loadWatts = 1750, pvWatts = 0, batteryVoltage = 54.0, batteryCurrent = 30.1, socPercent = 90),
        HistoryPoint(t("23:23:28"), gridVoltage = 110.2, loadWatts = 210, pvWatts = 0, batteryVoltage = 32.3, batteryCurrent = 0.0, socPercent = 0),
        HistoryPoint(t("23:25:00"), gridVoltage = 109.8, loadWatts = 230, pvWatts = 0, batteryVoltage = 53.6, batteryCurrent = 0.0, socPercent = 91),
        HistoryPoint(t("23:25:42"), gridVoltage = 108.8, loadWatts = 220, pvWatts = 0, batteryVoltage = 53.7, batteryCurrent = 14.6, socPercent = 91),
        HistoryPoint(t("23:30:00"), gridVoltage = 109.8, loadWatts = 1090, pvWatts = 0, batteryVoltage = 54.0, batteryCurrent = 30.2, socPercent = 91)
    )

    private val batteryHistory = listOf(
        HistoryPoint(t("23:20:00"), batteryVoltage = 53.77, batteryCurrent = 30.0, socPercent = 90, temperatureCelsius = 31.0),
        HistoryPoint(t("23:25:00"), batteryVoltage = 53.5, batteryCurrent = -0.7, socPercent = 91, temperatureCelsius = 31.0),
        HistoryPoint(t("23:30:00"), batteryVoltage = 53.79, batteryCurrent = 30.2, socPercent = 91, temperatureCelsius = 31.0)
    )

    @Test
    fun `las tres alarmas de anoche son un solo corte total`() {
        val events = EventAnalyzer.groupAlarms(nightAlarms, zone)
        assertEquals(1, events.size)
        val e = events.single()
        assertEquals(EventSeverity.CRITICAL, e.severity)
        assertTrue(e.causedOutage)
        assertEquals("La casa se quedó sin corriente 1 min 52 s", e.title)
        assertEquals(t("23:24:52"), e.end)
    }

    @Test
    fun `alarmas separadas por horas son eventos distintos`() {
        val lowSoc = DeviceAlarm("20", AlarmCatalog.BATTERY_LOW_SOC, AlarmSource.INVERTER, "INV",
            LocalDateTime.parse("2026-12-03T06:51:00").atZone(zone).toInstant(),
            LocalDateTime.parse("2026-12-03T08:44:29").atZone(zone).toInstant(), null, 1)
        val events = EventAnalyzer.groupAlarms(nightAlarms + lowSoc, zone)
        assertEquals(2, events.size)
        val warning = events.first { it.severity == EventSeverity.WARNING }
        assertEquals("La batería llegó a su nivel mínimo", warning.title)
        assertFalse(warning.causedOutage)
    }

    @Test
    fun `el detalle concluye que la bateria estaba bien y culpa al cableado`() {
        val event = EventAnalyzer.groupAlarms(nightAlarms, zone).single()
        val x = EventAnalyzer.explain(event, inverterHistory, batteryHistory, batteryHadAlarms = false)

        assertNotNull(x.comparison)
        val c = x.comparison!!
        assertEquals(32.3, c.inverterVoltage!!, 0.01)
        assertEquals(53.5, c.batteryVoltage!!, 0.01)
        assertTrue(c.batteryWasFine)
        assertEquals(CauseConfidence.HIGH, x.confidence)
        assertTrue(x.cause!!.startsWith("Un terminal flojo"))
        assertTrue(x.cause!!.contains("30 A"))
        assertNotNull(x.safetyNote)
        assertEquals(3, x.checks.size)
        assertTrue(x.explanation.contains("aunque había corriente de la calle"))

        val titles = x.steps.map { it.title }
        assertEquals(
            listOf("Todo normal", "El inversor dejó de ver la batería", "El inversor se apagó: casa sin corriente", "Volvió la corriente"),
            titles
        )
        assertTrue(x.steps[0].detail!!.contains("cargaba la batería a 30 A"))
        assertTrue(x.steps[1].detail!!.contains("de 54 V a 32,3 V"))
        assertTrue(x.steps.last().detail!!.contains("A las 23:30 ya cargaba otra vez a 30 A"))

        val ruledOut = x.ruledOut.map { it.subject }
        assertEquals(listOf("Paneles", "Red de la calle", "Batería"), ruledOut)
        assertTrue(x.ruledOut[0].reason.contains("era de noche"))
    }

    @Test
    fun `sin historial igual explica con confianza media`() {
        val event = EventAnalyzer.groupAlarms(nightAlarms, zone).single()
        val x = EventAnalyzer.explain(event, emptyList(), emptyList(), batteryHadAlarms = false)
        assertFalse(x.usedHistory)
        assertEquals(null, x.comparison)
        assertEquals(CauseConfidence.MEDIUM, x.confidence)
    }

    @Test
    fun `si la bateria tambien estaba baja la culpa es de la bateria`() {
        val event = EventAnalyzer.groupAlarms(nightAlarms, zone).single()
        val lowBattery = batteryHistory.map { it.copy(batteryVoltage = 33.0, socPercent = 2) }
        val x = EventAnalyzer.explain(event, inverterHistory, lowBattery, batteryHadAlarms = false)
        assertFalse(x.comparison!!.batteryWasFine)
        assertTrue(x.cause!!.startsWith("La propia batería"))
    }

    @Test
    fun `apagon de la calle con la casa en bateria y red que vuelve baja`() {
        val samples = buildList {
            var time = t("20:40:00")
            while (time < t("22:54:00")) {
                add(GridSample(time, gridVoltage = null, gridPowerWatts = 0, outputVoltage = 119.9))
                time = time.plusSeconds(60)
            }
            add(GridSample(t("22:54:46"), gridVoltage = 114.9, gridPowerWatts = 3060, outputVoltage = 114.9))
            add(GridSample(t("23:00:58"), gridVoltage = 108.2, gridPowerWatts = 3180, outputVoltage = 108.3))
            add(GridSample(t("23:11:14"), gridVoltage = 105.8, gridPowerWatts = 2940, outputVoltage = 106.3))
        }
        val events = EventAnalyzer.gridOutages(samples, zone, now = t("23:30:00"))
        assertEquals(1, events.size)
        val e = events.single()
        assertEquals(EventSeverity.INFO, e.severity)
        assertFalse(e.causedOutage)
        assertEquals(t("22:54:46"), e.end)
        assertTrue(e.summary.startsWith("La casa siguió con la batería"))
        assertTrue(e.summary.contains("105–114 V"))
        assertEquals(listOf("voltaje bajo"), e.tags)
    }

    @Test
    fun `parpadeos de la red no son eventos`() {
        val samples = listOf(
            GridSample(t("10:00:00"), 120.0, 500, 120.0),
            GridSample(t("10:00:30"), null, 0, 120.0),
            GridSample(t("10:01:00"), 120.0, 500, 120.0)
        )
        assertTrue(EventAnalyzer.gridOutages(samples, zone, now = t("11:00:00")).isEmpty())
    }

    @Test
    fun `una alarma desconocida igual se explica`() {
        val info = AlarmCatalog.infoFor("F_PV_OverVoltage")
        assertEquals("Falla en los paneles", info.title)
        assertEquals(EventCategory.SOLAR, info.category)
        assertEquals(EventSeverity.CRITICAL, info.severity)
    }

    @Test
    fun `duraciones legibles`() {
        assertEquals("1 min 52 s", EventFormat.duration(java.time.Duration.ofSeconds(112)))
        assertEquals("1 h 53 min", EventFormat.duration(java.time.Duration.ofMinutes(113)))
        assertEquals("45 s", EventFormat.duration(java.time.Duration.ofSeconds(45)))
    }
}
