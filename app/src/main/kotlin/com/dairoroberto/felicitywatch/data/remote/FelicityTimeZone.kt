package com.dairoroberto.felicitywatch.data.remote

import java.time.ZoneId
import java.time.ZoneOffset

/**
 * Zona horaria de la planta tal como la manda Felicity en snapshots y
 * alarmas ("timeZone": "UTC-05:00"). Las horas de esas respuestas
 * ("dataTimeStr") vienen en hora local de la planta, así que hay que
 * leerlas con esta zona y no con la del teléfono.
 */
object FelicityTimeZone {
    private val PATTERN = Regex("""(?:UTC|GMT)\s*([+-])(\d{1,2})(?::?(\d{2}))?""")

    /** "UTC-05:00", "UTC+8", "GMT-4" → offset fijo; null si no se entiende. */
    fun parse(raw: String?): ZoneId? {
        val match = PATTERN.find(raw ?: return null) ?: return null
        val sign = if (match.groupValues[1] == "-") -1 else 1
        val hours = match.groupValues[2].toInt()
        val minutes = match.groupValues[3].takeIf { it.isNotEmpty() }?.toInt() ?: 0
        return runCatching { ZoneOffset.ofHoursMinutes(sign * hours, sign * minutes) }.getOrNull()
    }
}
