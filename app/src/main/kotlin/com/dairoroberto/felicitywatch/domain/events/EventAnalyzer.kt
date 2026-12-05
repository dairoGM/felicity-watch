package com.dairoroberto.felicitywatch.domain.events

import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.BATTERY_LOW_OUTPUT_OFF
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.BATTERY_LOW_SOC
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.BATTERY_OPEN_CIRCUIT
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.BATTERY_UNDERVOLTAGE
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.GRID_PHASE
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog.SYSTEM_LOCAL_OFF
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import kotlin.math.abs

/** Una lectura del historial local de la app, lo mínimo para detectar apagones de la calle. */
data class GridSample(
    val time: Instant,
    val gridVoltage: Double?,
    val gridPowerWatts: Int?,
    val outputVoltage: Double?
)

/**
 * Convierte alarmas sueltas y el historial en eventos entendibles, y arma la
 * explicación de cada uno. Todo es puro (sin red ni Android) para poder
 * probarlo con los datos reales de un incidente.
 */
object EventAnalyzer {

    /** Alarmas que empiezan a menos de esto de la anterior son el mismo incidente. */
    private val GROUPING_WINDOW: Duration = Duration.ofMinutes(3)

    /** Apagones de la calle más cortos que esto son parpadeos, no eventos. */
    private val MIN_GRID_OUTAGE: Duration = Duration.ofMinutes(2)

    /** Más de esto sin lecturas locales: no se sabe qué pasó en el medio. */
    private val MAX_SAMPLE_GAP: Duration = Duration.ofMinutes(15)

    // ---------------------------------------------------------------- lista

    fun groupAlarms(alarms: List<DeviceAlarm>, zone: ZoneId): List<SystemEvent> {
        if (alarms.isEmpty()) return emptyList()
        val sorted = alarms.sortedBy { it.start }
        val groups = mutableListOf(mutableListOf(sorted.first()))
        for (alarm in sorted.drop(1)) {
            val current = groups.last()
            if (Duration.between(current.last().start, alarm.start) <= GROUPING_WINDOW) {
                current += alarm
            } else {
                groups += mutableListOf(alarm)
            }
        }
        return groups.map { eventFromAlarms(it, zone) }
    }

    private fun eventFromAlarms(alarms: List<DeviceAlarm>, zone: ZoneId): SystemEvent {
        val keys = alarms.map { it.key }.toSet()
        val start = alarms.minOf { it.start }
        val end = if (alarms.any { it.end == null }) null else alarms.mapNotNull { it.end }.maxOrNull()
        val durationText = end?.let { EventFormat.duration(Duration.between(start, it)) }
        val id = "alarm-${start.toEpochMilli()}-${alarms.first().key}"

        fun outageTitle() = if (durationText != null) "La casa se quedó sin corriente $durationText" else "La casa está sin corriente"
        val ongoingNote = if (end == null) " Sigue activo." else ""

        return when {
            BATTERY_LOW_OUTPUT_OFF in keys && BATTERY_OPEN_CIRCUIT in keys -> SystemEvent(
                id = id, severity = EventSeverity.CRITICAL, category = EventCategory.OUTAGE,
                label = "CORTE TOTAL · GRAVE",
                title = outageTitle(),
                summary = "El inversor dejó de ver la batería y se apagó.$ongoingNote",
                start = start, end = end, causedOutage = true, alarms = alarms,
                probableCause = "Causa probable: conexión entre batería e inversor",
                zone = zone
            )
            BATTERY_LOW_OUTPUT_OFF in keys -> SystemEvent(
                id = id, severity = EventSeverity.CRITICAL, category = EventCategory.OUTAGE,
                label = "CORTE TOTAL · GRAVE",
                title = outageTitle(),
                summary = "La batería se agotó y el inversor cortó la salida para protegerla.$ongoingNote",
                start = start, end = end, causedOutage = true, alarms = alarms,
                probableCause = "Causa probable: batería agotada",
                zone = zone
            )
            SYSTEM_LOCAL_OFF in keys -> SystemEvent(
                id = id, severity = EventSeverity.INFO, category = EventCategory.SYSTEM,
                label = "SISTEMA · INFORMATIVO",
                title = "El inversor se apagó desde el equipo",
                summary = "Alguien lo apagó con el botón o desde su pantalla.$ongoingNote",
                start = start, end = end, causedOutage = true, alarms = alarms,
                probableCause = null, zone = zone
            )
            BATTERY_OPEN_CIRCUIT in keys -> SystemEvent(
                id = id, severity = EventSeverity.WARNING, category = EventCategory.BATTERY,
                label = "BATERÍA · AVISO",
                title = "El inversor perdió la batería un momento",
                summary = "No hubo corte en la casa, pero la conexión con la batería falló.$ongoingNote",
                start = start, end = end, causedOutage = false, alarms = alarms,
                probableCause = "Causa probable: cable de batería flojo",
                zone = zone
            )
            BATTERY_LOW_SOC in keys -> SystemEvent(
                id = id, severity = EventSeverity.WARNING, category = EventCategory.BATTERY,
                label = "BATERÍA · AVISO",
                title = "La batería llegó a su nivel mínimo",
                summary = if (end != null) {
                    "El inversor avisó que quedaba poca carga. No hubo corte: el aviso se cerró solo cuando la batería volvió a cargar."
                } else {
                    "El inversor avisa que queda poca carga en la batería."
                },
                start = start, end = end, causedOutage = false, alarms = alarms,
                probableCause = null, zone = zone
            )
            BATTERY_UNDERVOLTAGE in keys -> SystemEvent(
                id = id, severity = EventSeverity.WARNING, category = EventCategory.BATTERY,
                label = "BATERÍA · AVISO",
                title = "Voltaje de batería bajo",
                summary = "El voltaje que llegaba de la batería estaba por debajo de lo normal. No hubo corte.$ongoingNote",
                start = start, end = end, causedOutage = false, alarms = alarms,
                probableCause = null, zone = zone
            )
            GRID_PHASE in keys -> SystemEvent(
                id = id, severity = EventSeverity.WARNING, category = EventCategory.GRID,
                label = "RED ELÉCTRICA · AVISO",
                title = "Problema en la corriente de la calle",
                summary = "La red llegó con un problema de fase y el inversor dejó de usarla" +
                    if (end != null) " hasta que se normalizó." else ".$ongoingNote",
                start = start, end = end, causedOutage = false, alarms = alarms,
                probableCause = null, zone = zone
            )
            else -> {
                val main = alarms.maxBy { severityRank(AlarmCatalog.infoFor(it.key).severity) }
                val info = AlarmCatalog.infoFor(main.key)
                val outage = alarms.any { AlarmCatalog.infoFor(it.key).shutsDownOutput }
                SystemEvent(
                    id = id, severity = info.severity, category = info.category,
                    label = labelFor(info.category, info.severity),
                    title = info.title,
                    summary = info.meaning + ongoingNote,
                    start = start, end = end, causedOutage = outage, alarms = alarms,
                    probableCause = null, zone = zone
                )
            }
        }
    }

    /**
     * Apagones de la calle según el historial local: tramos en que la entrada
     * de red no tenía voltaje. La casa pudo seguir con batería; eso se dice
     * en el texto.
     */
    fun gridOutages(samples: List<GridSample>, zone: ZoneId, now: Instant): List<SystemEvent> {
        val sorted = samples.filter { it.gridVoltage != null || it.gridPowerWatts != null || it.outputVoltage != null }
            .sortedBy { it.time }
        if (sorted.isEmpty()) return emptyList()

        fun isOff(s: GridSample) = s.gridVoltage == null && (s.gridPowerWatts ?: 0) <= 0
        val nominal = nominalVoltage(sorted.mapNotNull { it.gridVoltage })

        val events = mutableListOf<SystemEvent>()
        var i = 0
        while (i < sorted.size) {
            if (!isOff(sorted[i])) { i++; continue }
            val startIndex = i
            var lastOff = sorted[i]
            var end: Instant? = null
            i++
            while (i < sorted.size) {
                val s = sorted[i]
                if (Duration.between(lastOff.time, s.time) > MAX_SAMPLE_GAP) {
                    // Sin datos en el medio: el tramo termina en la última lectura conocida.
                    end = lastOff.time
                    break
                }
                if (!isOff(s)) { end = s.time; break }
                lastOff = s
                i++
            }
            if (end == null && Duration.between(lastOff.time, now) > MAX_SAMPLE_GAP) end = lastOff.time

            val start = sorted[startIndex].time
            val span = sorted.subList(startIndex, i.coerceAtMost(sorted.size))
            val duration = Duration.between(start, end ?: now)
            if (end != null && duration < MIN_GRID_OUTAGE) continue

            val houseKeptPower = span.count { it.outputVoltage != null } >= span.size / 2.0
            val afterReturn = if (end != null) {
                sorted.filter { it.time >= end && it.time <= end.plus(Duration.ofMinutes(30)) }.mapNotNull { it.gridVoltage }
            } else emptyList()
            val lowOnReturn = afterReturn.isNotEmpty() && afterReturn.min() < nominal * 0.92

            val summary = buildString {
                append(if (houseKeptPower) "La casa siguió con la batería sin cortes." else "La casa también se quedó sin corriente.")
                if (lowOnReturn) {
                    append(" La red volvió baja: ")
                    append(rangeText(afterReturn.min(), afterReturn.max()))
                    append(", cuando lo normal es ${nominal.toInt()} V.")
                }
            }
            events += SystemEvent(
                id = "grid-${start.toEpochMilli()}",
                severity = if (houseKeptPower) EventSeverity.INFO else EventSeverity.CRITICAL,
                category = EventCategory.GRID,
                label = if (houseKeptPower) "RED ELÉCTRICA · INFORMATIVO" else "CORTE TOTAL · GRAVE",
                title = if (end != null) "Se fue la corriente de la calle ${EventFormat.duration(duration)}" else "No hay corriente de la calle",
                summary = summary,
                start = start, end = end,
                causedOutage = !houseKeptPower,
                alarms = emptyList(),
                probableCause = null,
                tags = if (lowOnReturn) listOf("voltaje bajo") else emptyList(),
                zone = zone
            )
        }
        return events
    }

    private fun rangeText(min: Double, max: Double): String {
        val lo = min.toInt()
        val hi = max.toInt()
        return if (lo == hi) "$lo V" else "$lo–$hi V"
    }

    /** 120 V o 230 V según lo que mide la red cuando está presente. */
    fun nominalVoltage(voltages: List<Double>): Double {
        if (voltages.isEmpty()) return 120.0
        val median = voltages.sorted()[voltages.size / 2]
        return if (median > 180) 230.0 else 120.0
    }

    private fun severityRank(s: EventSeverity) = when (s) {
        EventSeverity.CRITICAL -> 2
        EventSeverity.WARNING -> 1
        EventSeverity.INFO -> 0
    }

    private fun labelFor(category: EventCategory, severity: EventSeverity): String {
        val area = when (category) {
            EventCategory.OUTAGE -> "CORTE TOTAL"
            EventCategory.BATTERY -> "BATERÍA"
            EventCategory.GRID -> "RED ELÉCTRICA"
            EventCategory.SOLAR -> "PANELES"
            EventCategory.SYSTEM -> "SISTEMA"
        }
        val level = when (severity) {
            EventSeverity.CRITICAL -> "GRAVE"
            EventSeverity.WARNING -> "AVISO"
            EventSeverity.INFO -> "INFORMATIVO"
        }
        return "$area · $level"
    }

    // -------------------------------------------------------------- detalle

    /**
     * Explicación del evento cruzando sus alarmas con el historial de
     * Felicity alrededor de esa hora ([inverter] y [battery] pueden venir
     * vacíos si no se pudo leer: la explicación se arma igual, con menos
     * certeza).
     */
    fun explain(
        event: SystemEvent,
        inverter: List<HistoryPoint>,
        battery: List<HistoryPoint>,
        batteryHadAlarms: Boolean
    ): IncidentExplanation {
        val zone = event.zone
        val keys = event.alarms.map { it.key }.toSet()
        val inv = inverter.sortedBy { it.time }
        val bat = battery.sortedBy { it.time }
        val usedHistory = inv.isNotEmpty()

        val before = inv.lastOrNull {
            it.time <= event.start.minusSeconds(60) && it.time >= event.start.minus(Duration.ofMinutes(30))
        }
        val windowEnd = event.end?.plusSeconds(60) ?: event.start.plus(Duration.ofMinutes(5))
        val during = inv.filter { it.time >= event.start.minusSeconds(60) && it.time <= windowEnd }
        val atEvent = during.minByOrNull { it.batteryVoltage ?: Double.MAX_VALUE } ?: during.firstOrNull()
        val gridPresent = (atEvent?.gridVoltage ?: before?.gridVoltage ?: 0.0) >= 1.0

        val openCircuit = BATTERY_OPEN_CIRCUIT in keys
        val outputOff = BATTERY_LOW_OUTPUT_OFF in keys
        val batteryLowAlarm = BATTERY_LOW_SOC in keys || BATTERY_UNDERVOLTAGE in keys

        // ¿Fue la batería? Solo tiene sentido si el inversor reclamó por la batería.
        val comparison = if ((openCircuit || batteryLowAlarm) && atEvent?.batteryVoltage != null) {
            val batAt = bat.minByOrNull { abs(Duration.between(it.time, atEvent.time).seconds) }
                ?.takeIf { abs(Duration.between(it.time, atEvent.time).toMinutes()) <= 10 }
            if (batAt?.batteryVoltage == null) null else {
                val fine = batAt.batteryVoltage - atEvent.batteryVoltage >= 5 &&
                    !batteryHadAlarms && (batAt.socPercent ?: 100) > 10
                BatteryComparison(
                    inverterVoltage = atEvent.batteryVoltage,
                    inverterSoc = atEvent.socPercent,
                    inverterCurrent = atEvent.batteryCurrent,
                    batteryVoltage = batAt.batteryVoltage,
                    batterySoc = batAt.socPercent,
                    batteryTemperature = batAt.temperatureCelsius,
                    batteryHadAlarms = batteryHadAlarms,
                    batteryWasFine = fine,
                    verdict = if (fine) {
                        "La batería estaba bien y nunca se desconectó. La energía se perdió en el camino: el cableado entre la batería y el inversor."
                    } else {
                        "La batería también reportaba un problema en ese momento: la falla estuvo en la propia batería."
                    }
                )
            }
        } else null

        val chargingAmps = before?.batteryCurrent?.takeIf { it > 2 }
        val steps = buildSteps(event, keys, before, atEvent, inv, gridPresent, openCircuit, outputOff, chargingAmps)

        // Causa
        var cause: String? = null
        var confidence: CauseConfidence? = null
        var safety: String? = null
        var checks: List<String> = emptyList()
        val wiringChecks = listOf(
            "Ajusta los terminales del cable de batería, en la batería y en el inversor.",
            "Busca plástico derretido o terminales oscurecidos por calor.",
            "Revisa el breaker o fusible de continua entre ambos."
        )
        when {
            openCircuit && comparison?.batteryWasFine != false -> {
                cause = buildString {
                    append("Un terminal flojo o un breaker de batería con mal contacto.")
                    if (chargingAmps != null && chargingAmps >= 15) {
                        append(" Con ${EventFormat.amps(chargingAmps)} de carga, una conexión floja se calienta y puede abrir un instante.")
                    }
                    if (event.end != null) append(" Que volviera sola indica un contacto intermitente, no un cable cortado.")
                }
                confidence = if (comparison?.batteryWasFine == true) CauseConfidence.HIGH else CauseConfidence.MEDIUM
                safety = "Antes de tocar nada, apaga el sistema y abre el breaker de batería."
                checks = wiringChecks
            }
            openCircuit -> {
                cause = "La propia batería: su protección interna se activó o tiene un problema."
                confidence = CauseConfidence.MEDIUM
                checks = listOf(
                    "Mira si la batería muestra alguna alarma en su pantalla o luces.",
                    "Consulta al instalador o al fabricante de la batería con la hora del evento."
                )
            }
            outputOff -> {
                cause = "La batería se descargó por completo y el inversor cortó la salida para protegerla."
                confidence = if ((before?.socPercent ?: 100) <= 20 || BATTERY_LOW_SOC in keys) CauseConfidence.HIGH else CauseConfidence.MEDIUM
                checks = listOf(
                    "Revisa qué equipos estaban encendidos a esa hora: el consumo superó lo que la batería podía cubrir.",
                    "Si pasa seguido, la batería puede estar perdiendo capacidad.",
                    "Si había apagón de la calle, considera reducir el consumo durante los apagones largos."
                )
            }
            SYSTEM_LOCAL_OFF in keys -> {
                cause = "Alguien apagó el inversor desde el equipo."
                confidence = CauseConfidence.HIGH
                checks = listOf("Si nadie lo apagó, revisa que el botón del inversor no quede al alcance de niños o se presione solo.")
            }
            event.category == EventCategory.GRID && event.alarms.isNotEmpty() -> {
                cause = "Un problema en la red de la calle, ajeno a tu sistema."
                confidence = CauseConfidence.MEDIUM
                checks = listOf("Si se repite, avisa a la empresa eléctrica con la fecha y la hora.")
            }
        }

        val ruledOut = buildList {
            if (usedHistory && (event.causedOutage || openCircuit)) {
                val pv = atEvent?.pvWatts ?: before?.pvWatts ?: 0
                val hour = event.start.atZone(zone).hour
                if (pv < 20) {
                    add(RuledOut("Paneles", if (hour >= 19 || hour < 6) "era de noche, producían 0 W." else "no estaban produciendo, y sin ellos la casa sigue con batería o red."))
                } else {
                    add(RuledOut("Paneles", "seguían produciendo ${EventFormat.power(pv)}."))
                }
                val gridV = atEvent?.gridVoltage ?: before?.gridVoltage
                if (gridV != null && gridV >= 1) add(RuledOut("Red de la calle", "estaba presente, a ${EventFormat.volts(gridV)}."))
                if (comparison?.batteryWasFine == true) {
                    val temp = comparison.batteryTemperature?.let { ", ${it.toInt()} °C" } ?: ""
                    add(RuledOut("Batería", "sin alarmas, voltaje y temperatura normales$temp."))
                }
            }
        }

        val explanation = when {
            openCircuit && outputOff -> buildString {
                append("El inversor perdió la conexión con la batería. Sin batería, se apagó para protegerse, y con él toda la casa")
                append(if (gridPresent) ", aunque había corriente de la calle." else ".")
                event.duration?.let { append(" ${EventFormat.capitalized(EventFormat.duration(it))} después la conexión volvió y todo arrancó solo.") }
            }
            else -> event.summary
        }

        return IncidentExplanation(
            headline = event.title,
            explanation = explanation,
            steps = steps,
            comparison = comparison,
            cause = cause,
            confidence = confidence,
            ruledOut = ruledOut,
            safetyNote = safety,
            checks = checks,
            usedHistory = usedHistory
        )
    }

    private fun buildSteps(
        event: SystemEvent,
        keys: Set<String>,
        before: HistoryPoint?,
        atEvent: HistoryPoint?,
        inv: List<HistoryPoint>,
        gridPresent: Boolean,
        openCircuit: Boolean,
        outputOff: Boolean,
        chargingAmps: Double?
    ): List<TimelineStep> = buildList {
        if (before != null) add(TimelineStep(before.time, "Todo normal", describeState(before), StepTone.OK))

        val order = listOf(BATTERY_OPEN_CIRCUIT, BATTERY_UNDERVOLTAGE, BATTERY_LOW_SOC, GRID_PHASE, SYSTEM_LOCAL_OFF)
        val firstByKey = event.alarms.groupBy { it.key }.mapValues { (_, v) -> v.minBy { it.start } }
        val sortedKeys = firstByKey.keys.filter { it != BATTERY_LOW_OUTPUT_OFF }
            .sortedWith(compareBy({ firstByKey.getValue(it).start }, { order.indexOf(it).let { i -> if (i < 0) 99 else i } }))
        for (key in sortedKeys) {
            // Con circuito abierto, el "voltaje bajo" es consecuencia, no otro paso.
            if (openCircuit && key == BATTERY_UNDERVOLTAGE) continue
            val info = AlarmCatalog.infoFor(key)
            val detail = if (key == BATTERY_OPEN_CIRCUIT && before?.batteryVoltage != null && atEvent?.batteryVoltage != null &&
                before.batteryVoltage - atEvent.batteryVoltage >= 5
            ) {
                "Marcó «batería en circuito abierto»: el voltaje que le llegaba cayó de ${EventFormat.volts(before.batteryVoltage)} a ${EventFormat.volts(atEvent.batteryVoltage)} de golpe."
            } else info.meaning
            add(TimelineStep(firstByKey.getValue(key).start, info.title, detail, if (info.severity == EventSeverity.CRITICAL) StepTone.CRITICAL else StepTone.WARNING))
        }
        if (outputOff) {
            val info = AlarmCatalog.infoFor(BATTERY_LOW_OUTPUT_OFF)
            val detail = if (gridPresent) "Sin batería válida, el inversor corta su salida. Por eso se fue todo aunque había corriente de la calle." else info.meaning
            add(TimelineStep(firstByKey.getValue(BATTERY_LOW_OUTPUT_OFF).start, info.title, detail, StepTone.CRITICAL))
        }

        val end = event.end ?: return@buildList
        val title = if (event.causedOutage) "Volvió la corriente" else "Se normalizó"
        val detail = buildString {
            append(
                when {
                    openCircuit && outputOff -> "La conexión con la batería regresó y el inversor arrancó solo."
                    event.causedOutage -> "El inversor arrancó solo."
                    else -> "La alarma se cerró sola."
                }
            )
            if (chargingAmps != null) {
                val recharged = inv.firstOrNull { it.time > end && (it.batteryCurrent ?: 0.0) >= chargingAmps * 0.8 }
                if (recharged != null) {
                    append(" A las ${EventFormat.shortTime(recharged.time, event.zone)} ya cargaba otra vez a ${EventFormat.amps(recharged.batteryCurrent!!)}.")
                }
            }
        }
        add(TimelineStep(end, title, detail, StepTone.OK))
    }

    /** "La red alimentaba la casa (1,7 kW) y cargaba la batería a 30 A. Batería al 90 %." */
    fun describeState(p: HistoryPoint): String = buildString {
        val load = p.loadWatts?.let { " (${EventFormat.power(it)})" } ?: ""
        val gridOn = (p.gridVoltage ?: 0.0) >= 1.0
        append(if (gridOn) "La red alimentaba la casa$load" else "La batería alimentaba la casa$load")
        val amps = p.batteryCurrent
        when {
            amps != null && amps > 2 -> append(" y cargaba la batería a ${EventFormat.amps(amps)}")
            amps != null && amps < -2 && gridOn -> append(" con ayuda de la batería")
        }
        append('.')
        p.pvWatts?.takeIf { it >= 20 }?.let { append(" Los paneles daban ${EventFormat.power(it)}.") }
        p.socPercent?.let { append(" Batería al $it %.") }
    }
}
