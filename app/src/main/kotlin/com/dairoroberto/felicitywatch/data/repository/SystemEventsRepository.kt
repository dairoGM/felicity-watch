package com.dairoroberto.felicitywatch.data.repository

import com.dairoroberto.felicitywatch.data.local.CredentialsStore
import com.dairoroberto.felicitywatch.data.local.PowerReadingDao
import com.dairoroberto.felicitywatch.data.remote.FelicityApiClient
import com.dairoroberto.felicitywatch.data.remote.FelicityTimeZone
import com.dairoroberto.felicitywatch.data.remote.dto.StorageHistoryRequest
import com.dairoroberto.felicitywatch.data.remote.dto.WarningListRequest
import com.dairoroberto.felicitywatch.domain.events.AlarmSource
import com.dairoroberto.felicitywatch.domain.events.DeviceAlarm
import com.dairoroberto.felicitywatch.domain.events.EventAnalyzer
import com.dairoroberto.felicitywatch.domain.events.GridSample
import com.dairoroberto.felicitywatch.domain.events.HistoryPoint
import com.dairoroberto.felicitywatch.domain.events.IncidentExplanation
import com.dairoroberto.felicitywatch.domain.events.SystemEvent
import com.google.gson.JsonObject
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.flow.first
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.LocalDateTime
import java.time.LocalTime
import java.time.ZoneId
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.time.format.DateTimeParseException
import javax.inject.Inject
import javax.inject.Singleton
import com.dairoroberto.felicitywatch.data.time.TrustedClock

/**
 * Eventos del sistema: alarmas de Felicity (inversor y batería) más los
 * apagones de la calle que se ven en el historial local. Las horas de
 * Felicity vienen en hora local de la planta ("timeZone": "UTC-05:00"), así
 * que se interpretan con esa zona y no con la del teléfono.
 */
@Singleton
class SystemEventsRepository @Inject constructor(
    private val apiClient: FelicityApiClient,
    private val credentialsStore: CredentialsStore,
    private val felicityRepository: FelicityRepository,
    private val powerReadingDao: PowerReadingDao
) {
    data class EventsResult(
        val events: List<SystemEvent>,
        val zone: ZoneId,
        val inverterSn: String?,
        val batterySn: String?
    )

    @Volatile
    private var lastResult: EventsResult? = null

    /** Evento ya cargado por id, para abrir el detalle sin volver a pedir la lista. */
    fun cachedEvent(id: String): SystemEvent? = lastResult?.events?.firstOrNull { it.id == id }

    fun cachedResult(): EventsResult? = lastResult

    suspend fun loadEvents(days: Long = DEFAULT_DAYS): EventsResult = coroutineScope {
        val (username, password) = credentials()
        val (inverterSn, batterySn) = felicityRepository.resolveSerials()

        // El rango se pide en hora de la planta; mientras no se conoce su zona,
        // un día de margen a cada lado cubre cualquier diferencia horaria.
        val now = TrustedClock.now()
        val left = LocalDateTime.ofInstant(now.minus(Duration.ofDays(days + 1)), ZoneOffset.UTC)
        val right = LocalDateTime.ofInstant(now.plus(Duration.ofDays(1)), ZoneOffset.UTC)

        val inverterRaw = inverterSn?.let { sn -> async { fetchWarnings(username, password, sn, left, right) } }
        val batteryRaw = batterySn?.let { sn -> async { fetchWarnings(username, password, sn, left, right) } }
        val inverterItems = inverterRaw?.await().orEmpty()
        val batteryItems = batteryRaw?.await().orEmpty()

        val zone = (inverterItems + batteryItems).firstNotNullOfOrNull { FelicityTimeZone.parse(it.string("timeZone") ?: it.string("deviceTimeZone")) }
            ?: lastResult?.zone
            ?: TrustedClock.zone()

        val cutoff = now.minus(Duration.ofDays(days))
        val alarms = inverterItems.mapNotNull { toAlarm(it, AlarmSource.INVERTER, inverterSn.orEmpty(), zone) } +
            batteryItems.mapNotNull { toAlarm(it, AlarmSource.BATTERY, batterySn.orEmpty(), zone) }

        val alarmEvents = EventAnalyzer.groupAlarms(alarms.filter { it.start >= cutoff }.distinctBy { Triple(it.key, it.start, it.source) }, zone)

        val samples = powerReadingDao.observeBetween(cutoff.toEpochMilli(), now.toEpochMilli()).first().map {
            GridSample(Instant.ofEpochMilli(it.timestampEpochMillis), it.gridVoltage, it.gridPowerWatts, it.outputVoltage)
        }
        val gridEvents = EventAnalyzer.gridOutages(samples, zone, now)

        val result = EventsResult(
            events = (alarmEvents + gridEvents).sortedByDescending { it.start },
            zone = zone,
            inverterSn = inverterSn,
            batterySn = batterySn
        )
        lastResult = result
        result
    }

    /** Explicación del evento con el historial de Felicity alrededor de su hora. */
    suspend fun explain(event: SystemEvent): IncidentExplanation = coroutineScope {
        val result = lastResult
        val inverterSn = result?.inverterSn
        val batterySn = result?.batterySn
        if (event.alarms.isEmpty()) {
            return@coroutineScope EventAnalyzer.explain(event, emptyList(), emptyList(), batteryHadAlarms = false)
        }
        val (username, password) = credentials()
        val from = event.start.minus(Duration.ofMinutes(30))
        val to = (event.end ?: event.start).plus(Duration.ofMinutes(15))

        val inverter = inverterSn?.let { sn -> async { runCatching { fetchHistory(username, password, sn, from, to, event.zone, AlarmSource.INVERTER) }.getOrDefault(emptyList()) } }
        val battery = batterySn?.let { sn -> async { runCatching { fetchHistory(username, password, sn, from, to, event.zone, AlarmSource.BATTERY) }.getOrDefault(emptyList()) } }

        val batteryHadAlarms = result?.events.orEmpty().any { e ->
            e.alarms.any { it.source == AlarmSource.BATTERY && it.start <= to && (it.end ?: Instant.MAX) >= from }
        }
        EventAnalyzer.explain(event, inverter?.await().orEmpty(), battery?.await().orEmpty(), batteryHadAlarms)
    }

    // ------------------------------------------------------------------ red

    private fun credentials(): Pair<String, String> {
        val username = credentialsStore.fsolarUsername
        val password = credentialsStore.fsolarPassword
        if (username.isNullOrBlank() || password.isNullOrBlank()) throw FelicityCredentialsMissingException()
        return username to password
    }

    private suspend fun fetchWarnings(
        username: String,
        password: String,
        sn: String,
        left: LocalDateTime,
        right: LocalDateTime
    ): List<JsonObject> {
        val all = mutableListOf<JsonObject>()
        var page = 1
        while (page <= MAX_WARNING_PAGES) {
            val response = apiClient.listWarnings(
                username, password,
                WarningListRequest(
                    deviceSn = sn,
                    leftDate = left.format(REQUEST_FORMAT),
                    rightDate = right.format(REQUEST_FORMAT),
                    pageNum = page,
                    pageSize = WARNING_PAGE_SIZE
                )
            )
            val items = response.items()
            all += items
            if (items.size < WARNING_PAGE_SIZE) break
            page++
        }
        return all
    }

    /**
     * Pide solo las páginas del día que cubren [from, to]. La lista viene del
     * registro más nuevo al más viejo, ~1 cada 5 min: se estima la página por
     * la hora y se corrige hacia adelante o atrás si quedó corta.
     */
    private suspend fun fetchHistory(
        username: String,
        password: String,
        sn: String,
        from: Instant,
        to: Instant,
        zone: ZoneId,
        source: AlarmSource
    ): List<HistoryPoint> {
        val days = generateSequence(from.atZone(zone).toLocalDate()) { it.plusDays(1) }
            .takeWhile { !it.isAfter(to.atZone(zone).toLocalDate()) }
            .toList()
        val points = mutableListOf<HistoryPoint>()
        for (day in days) {
            val endOfDay = day.plusDays(1).atStartOfDay(zone).toInstant()
            val target = if (to.isBefore(endOfDay)) to else endOfDay
            val minutesFromEnd = Duration.between(target, endOfDay).toMinutes().coerceAtLeast(0)
            var page = (minutesFromEnd / 5 / HISTORY_PAGE_SIZE).toInt() + 1
            val visited = mutableSetOf<Int>()
            repeat(MAX_HISTORY_PAGES) {
                if (page < 1 || !visited.add(page)) return@repeat
                val items = apiClient.listStorageHistory(
                    username, password,
                    StorageHistoryRequest(sn, day.atStartOfDay().format(REQUEST_FORMAT), page, HISTORY_PAGE_SIZE)
                ).items()
                val parsed = items.mapNotNull { toHistoryPoint(it, day, zone, source) }
                points += parsed.filter { it.time >= from && it.time <= to }
                if (parsed.isEmpty()) return@repeat
                val newest = parsed.maxOf { it.time }
                val oldest = parsed.minOf { it.time }
                page = when {
                    newest < to && page > 1 && (page - 1) !in visited -> page - 1
                    oldest > from && items.size == HISTORY_PAGE_SIZE -> page + 1
                    else -> return@repeat
                }
            }
        }
        return points.distinctBy { it.time }.sortedBy { it.time }
    }

    // -------------------------------------------------------------- parseo

    private fun toAlarm(item: JsonObject, source: AlarmSource, sn: String, zone: ZoneId): DeviceAlarm? {
        val start = parseLocal(item.string("dataTimeStr"), zone) ?: return null
        val end = parseLocal(item.string("modifyTimeStr"), zone)?.takeIf { it >= start }
        val key = item.string("warringName")?.takeIf { it.startsWith("W_") || it.startsWith("F_") }
            ?: item.string("warnCode")?.let { "CODE_$it" }
            ?: return null
        return DeviceAlarm(
            code = item.string("warnCode").orEmpty(),
            key = key,
            source = source,
            deviceSn = item.string("deviceSn") ?: sn,
            start = start,
            end = end,
            originalHint = item.string("troubleShootingName"),
            level = item.string("level")?.toIntOrNull()
        )
    }

    private fun toHistoryPoint(item: JsonObject, day: LocalDate, zone: ZoneId, source: AlarmSource): HistoryPoint? {
        // "dataTime" trae fecha y hora locales ("2026-12-04T23:55:00");
        // "dataTimeStr" solo la hora ("23:25:42") y se completa con el día pedido.
        val time = item.string("dataTime")?.let { runCatching { LocalDateTime.parse(it).atZone(zone).toInstant() }.getOrNull() }
            ?: item.string("dataTimeStr")?.let { runCatching { LocalTime.parse(it).atDate(day).atZone(zone).toInstant() }.getOrNull() }
            ?: return null
        val battInfo = item.get("battInfoEntity")?.takeIf { it.isJsonObject }?.asJsonObject
        return when (source) {
            AlarmSource.INVERTER -> HistoryPoint(
                time = time,
                gridVoltage = item.double("acRInVolt")?.takeIf { it >= 1.0 },
                outputVoltage = item.double("acROutVolt")?.takeIf { it >= 1.0 },
                loadWatts = item.double("acTotalOutActPower")?.let { (it * 1000).toInt() },
                pvWatts = item.double("pvTotalPower")?.let { (it * 1000).toInt() },
                batteryVoltage = item.double("emsVoltage") ?: item.double("battVolt"),
                batteryCurrent = item.double("emsCurrent") ?: item.double("battCurr"),
                socPercent = (item.double("emsSoc") ?: item.double("battSoc"))?.toInt()
            )
            AlarmSource.BATTERY -> HistoryPoint(
                time = time,
                batteryVoltage = item.double("battVolt"),
                batteryCurrent = item.double("battCurr"),
                socPercent = item.double("battSoc")?.toInt(),
                temperatureCelsius = item.double("tempMax"),
                bmsState = battInfo?.string("bmsState") ?: item.string("bmsState")
            )
        }
    }

    private fun JsonObject.string(key: String): String? {
        val e = get(key) ?: return null
        if (e.isJsonNull || !e.isJsonPrimitive) return null
        return e.asString.takeIf { it.isNotBlank() && it.lowercase() != "null" }
    }

    private fun JsonObject.double(key: String): Double? = string(key)?.toDoubleOrNull()

    companion object {
        const val DEFAULT_DAYS = 30L
        private const val WARNING_PAGE_SIZE = 200
        private const val MAX_WARNING_PAGES = 5
        private const val HISTORY_PAGE_SIZE = 30
        private const val MAX_HISTORY_PAGES = 4
        private val REQUEST_FORMAT: DateTimeFormatter = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss")
        private val ALARM_FORMATS = listOf(
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss"),
            DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm")
        )

        internal fun parseLocal(raw: String?, zone: ZoneId): Instant? {
            if (raw.isNullOrBlank()) return null
            for (format in ALARM_FORMATS) {
                try {
                    return LocalDateTime.parse(raw.trim(), format).atZone(zone).toInstant()
                } catch (e: DateTimeParseException) {
                    // Probar el siguiente formato.
                }
            }
            return null
        }
    }
}
