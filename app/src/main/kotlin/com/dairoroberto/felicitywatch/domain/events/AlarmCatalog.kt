package com.dairoroberto.felicitywatch.domain.events

/**
 * Traducción de las alarmas de Felicity a lenguaje simple. La clave es el
 * nombre interno ("W_BAT_OpenCircuit"), más estable que el número: el mismo
 * número puede significar otra cosa en otro modelo de inversor, el nombre no.
 *
 * Las entradas con nombre son las que se han visto en cuentas reales
 * (T-REX-LP, 2026). Para cualquier otra se arma un texto genérico a partir
 * del prefijo (W_ = aviso, F_ = falla; BAT, GRID, PV, SYS…), así una alarma
 * nueva nunca aparece como un código sin explicar.
 */
object AlarmCatalog {

    data class AlarmInfo(
        val title: String,
        /** Qué significa, en una frase, para quien no sabe de electricidad. */
        val meaning: String,
        val category: EventCategory,
        val severity: EventSeverity,
        /** Con esta alarma el inversor corta la salida: la casa se queda sin corriente. */
        val shutsDownOutput: Boolean = false
    )

    const val BATTERY_OPEN_CIRCUIT = "W_BAT_OpenCircuit"
    const val BATTERY_UNDERVOLTAGE = "W_BAT_UV"
    const val BATTERY_LOW_OUTPUT_OFF = "W_BAT_SOCLowOffAC"
    const val BATTERY_LOW_SOC = "W_BAT_SOCLow"
    const val GRID_PHASE = "W_GRID_Phase"
    const val SYSTEM_LOCAL_OFF = "W_SYS_LocalOff"

    private val known = mapOf(
        BATTERY_OPEN_CIRCUIT to AlarmInfo(
            title = "El inversor dejó de ver la batería",
            meaning = "Marcó «batería en circuito abierto»: no le llegaba corriente desde la batería.",
            category = EventCategory.BATTERY,
            severity = EventSeverity.WARNING
        ),
        BATTERY_UNDERVOLTAGE to AlarmInfo(
            title = "Voltaje de batería bajo",
            meaning = "El voltaje que le llegaba de la batería estaba por debajo de lo normal.",
            category = EventCategory.BATTERY,
            severity = EventSeverity.WARNING
        ),
        BATTERY_LOW_OUTPUT_OFF to AlarmInfo(
            title = "El inversor se apagó: casa sin corriente",
            meaning = "Sin una batería válida, el inversor corta su salida para protegerse.",
            category = EventCategory.OUTAGE,
            severity = EventSeverity.CRITICAL,
            shutsDownOutput = true
        ),
        BATTERY_LOW_SOC to AlarmInfo(
            title = "La batería llegó a su nivel mínimo",
            meaning = "Quedaba poca carga en la batería.",
            category = EventCategory.BATTERY,
            severity = EventSeverity.WARNING
        ),
        GRID_PHASE to AlarmInfo(
            title = "Problema en la corriente de la calle",
            meaning = "La red llegó con las fases desordenadas o desbalanceadas, y el inversor dejó de usarla.",
            category = EventCategory.GRID,
            severity = EventSeverity.WARNING
        ),
        SYSTEM_LOCAL_OFF to AlarmInfo(
            title = "El inversor se apagó desde el propio equipo",
            meaning = "Alguien lo apagó con el botón o desde su pantalla.",
            category = EventCategory.SYSTEM,
            severity = EventSeverity.INFO,
            shutsDownOutput = true
        )
    )

    fun infoFor(key: String): AlarmInfo = known[key] ?: generic(key)

    fun isKnown(key: String): Boolean = key in known

    private fun generic(key: String): AlarmInfo {
        val parts = key.split('_')
        val isFault = parts.firstOrNull().equals("F", ignoreCase = true)
        val area = parts.getOrNull(1)?.uppercase().orEmpty()
        val (category, subject) = when {
            area.startsWith("BAT") -> EventCategory.BATTERY to "la batería"
            area.startsWith("GRID") || area.startsWith("AC") -> EventCategory.GRID to "la corriente de la calle"
            area.startsWith("PV") -> EventCategory.SOLAR to "los paneles"
            else -> EventCategory.SYSTEM to "el inversor"
        }
        return AlarmInfo(
            title = if (isFault) "Falla en $subject" else "Aviso sobre $subject",
            meaning = "El equipo registró una alarma que la app todavía no sabe explicar. Abajo está el texto original de Felicity.",
            category = category,
            severity = if (isFault) EventSeverity.CRITICAL else EventSeverity.WARNING
        )
    }
}
