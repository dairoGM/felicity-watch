package com.dairoroberto.felicitywatch.domain.events

import java.time.Duration
import java.time.Instant
import java.time.ZoneId

enum class EventSeverity { CRITICAL, WARNING, INFO }

enum class EventCategory { OUTAGE, BATTERY, GRID, SOLAR, SYSTEM }

enum class AlarmSource { INVERTER, BATTERY }

/** Una alarma tal cual la registró Felicity, ya con sus horas convertidas a instantes reales. */
data class DeviceAlarm(
    val code: String,
    /** Nombre interno estable de Felicity (ej. "W_BAT_OpenCircuit"). */
    val key: String,
    val source: AlarmSource,
    val deviceSn: String,
    val start: Instant,
    /** null = sigue activa. */
    val end: Instant?,
    /** Texto original de Felicity (en inglés), para el instalador. */
    val originalHint: String?,
    val level: Int?
)

/**
 * Un evento como lo ve el usuario: una o varias alarmas que ocurrieron
 * juntas (o un tramo del historial local, como un apagón de la calle),
 * explicadas en una frase.
 */
data class SystemEvent(
    val id: String,
    val severity: EventSeverity,
    val category: EventCategory,
    /** Etiqueta corta en mayúsculas para la tarjeta, ej. "CORTE TOTAL". */
    val label: String,
    val title: String,
    val summary: String,
    val start: Instant,
    val end: Instant?,
    /** La casa se quedó sin corriente durante el evento. */
    val causedOutage: Boolean,
    val alarms: List<DeviceAlarm>,
    /** Texto corto de causa para la tarjeta de la lista; el detalle la confirma con el historial. */
    val probableCause: String?,
    /** Etiquetas secundarias, ej. "voltaje bajo". */
    val tags: List<String> = emptyList(),
    /** Zona de la planta en que se muestran las horas. */
    val zone: ZoneId
) {
    val duration: Duration? get() = end?.let { Duration.between(start, it) }
    val isOngoing: Boolean get() = end == null
}

/** Una lectura del historial de Felicity, reducida a lo que usa el análisis. */
data class HistoryPoint(
    val time: Instant,
    val gridVoltage: Double? = null,
    val outputVoltage: Double? = null,
    val loadWatts: Int? = null,
    val pvWatts: Int? = null,
    val batteryVoltage: Double? = null,
    val batteryCurrent: Double? = null,
    val socPercent: Int? = null,
    val temperatureCelsius: Double? = null,
    /** Texto del estado del BMS (solo batería). */
    val bmsState: String? = null
)

enum class CauseConfidence { HIGH, MEDIUM, LOW }

enum class StepTone { OK, WARNING, CRITICAL }

data class TimelineStep(
    val time: Instant,
    val title: String,
    val detail: String?,
    val tone: StepTone
)

/** "¿Fue la batería?": lo que veía el inversor contra lo que reportaba la batería. */
data class BatteryComparison(
    val inverterVoltage: Double?,
    val inverterSoc: Int?,
    val inverterCurrent: Double?,
    val batteryVoltage: Double?,
    val batterySoc: Int?,
    val batteryTemperature: Double?,
    val batteryHadAlarms: Boolean,
    val batteryWasFine: Boolean,
    val verdict: String
)

data class RuledOut(val subject: String, val reason: String)

/** Explicación completa de un evento para la pantalla de detalle. */
data class IncidentExplanation(
    val headline: String,
    val explanation: String,
    val steps: List<TimelineStep>,
    val comparison: BatteryComparison?,
    val cause: String?,
    val confidence: CauseConfidence?,
    val ruledOut: List<RuledOut>,
    /** Aviso de seguridad que va antes de la lista de revisión. */
    val safetyNote: String?,
    val checks: List<String>,
    /** true si se pudo leer el historial de Felicity alrededor del evento. */
    val usedHistory: Boolean
)
