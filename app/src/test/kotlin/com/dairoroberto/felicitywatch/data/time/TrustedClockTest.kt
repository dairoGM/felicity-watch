package com.dairoroberto.felicitywatch.data.time

import com.dairoroberto.felicitywatch.data.remote.FelicityTimeZone
import org.junit.After
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Before
import org.junit.Test
import java.time.LocalDateTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.util.TimeZone
import kotlin.math.abs

class TrustedClockTest {

    private lateinit var originalZone: TimeZone

    @Before
    fun setUp() {
        originalZone = TimeZone.getDefault()
        TrustedClock.setOffsetForTest(0)
    }

    @After
    fun tearDown() {
        TimeZone.setDefault(originalZone)
        TrustedClock.setOffsetForTest(0)
    }

    @Test
    fun `calcula el desfase con el punto medio de la peticion`() {
        // Teléfono 59 min adelantado: envió a las 1000, recibió a las 1400 (reloj del teléfono).
        val phoneSent = 1_000_000_000_000L
        val server = phoneSent + 200 - 59 * 60_000L
        TrustedClock.onServerDate(server, phoneSent, phoneSent + 400)
        assertTrue(abs(TrustedClock.skewMillis - (-59 * 60_000L + 500)) <= 1)
    }

    @Test
    fun `ignora respuestas lentas`() {
        TrustedClock.onServerDate(0L, 1_000_000L, 1_000_000L + 10_000)
        assertEquals(0L, TrustedClock.skewMillis)
    }

    @Test
    fun `con el reloj bien usa la zona del sistema`() {
        TimeZone.setDefault(TimeZone.getTimeZone("America/Havana"))
        TrustedClock.setOffsetForTest(800)
        assertEquals(ZoneId.of("America/Havana"), TrustedClock.zone())
    }

    @Test
    fun `zona equivocada con hora visible correcta se sigue viendo igual`() {
        // Caso real: zona UTC-6 configurada, hora puesta a mano en hora de Cuba
        // (UTC-5) → el reloj del teléfono va 1 h adelantado.
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-06:00"))
        TrustedClock.setOffsetForTest(-59 * 60_000L)
        assertEquals(ZoneOffset.ofHours(-5), TrustedClock.zone())
    }

    @Test
    fun `la hora corregida en la zona efectiva coincide con la barra de estado`() {
        TimeZone.setDefault(TimeZone.getTimeZone("GMT-06:00"))
        TrustedClock.setOffsetForTest(-60 * 60_000L)
        val shownByPhone = LocalDateTime.now(ZoneId.systemDefault())
        val shownByApp = LocalDateTime.now(TrustedClock.clock)
        assertTrue(abs(java.time.Duration.between(shownByPhone, shownByApp).seconds) <= 2)
    }

    @Test
    fun `lee la zona horaria de Felicity`() {
        assertEquals(ZoneOffset.ofHours(-5), FelicityTimeZone.parse("UTC-05:00"))
        assertEquals(ZoneOffset.ofHours(8), FelicityTimeZone.parse("UTC+8"))
        assertEquals(ZoneOffset.ofHoursMinutes(5, 30), FelicityTimeZone.parse("GMT+05:30"))
        assertNull(FelicityTimeZone.parse("desconocida"))
        assertNull(FelicityTimeZone.parse(null))
    }
}
