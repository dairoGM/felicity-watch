package com.dairoroberto.felicitywatch.ui.events

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.automirrored.filled.KeyboardArrowRight
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.dairoroberto.felicitywatch.data.repository.SystemEventsRepository
import com.dairoroberto.felicitywatch.domain.events.EventCategory
import com.dairoroberto.felicitywatch.domain.events.EventFormat
import com.dairoroberto.felicitywatch.domain.events.EventSeverity
import com.dairoroberto.felicitywatch.domain.events.SystemEvent
import com.dairoroberto.felicitywatch.ui.theme.LocalFelicityColors
import java.time.Duration
import java.time.Instant
import java.time.LocalDate
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import com.dairoroberto.felicitywatch.data.time.TrustedClock

@Composable
fun EventsScreen(
    onBack: () -> Unit,
    onOpenEvent: (String) -> Unit,
    viewModel: EventsViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val colors = LocalFelicityColors.current

    Column(Modifier.fillMaxSize()) {
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 4.dp, top = 8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver")
            }
            Column(Modifier.weight(1f)) {
                Text("Eventos", style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                Text("Cortes, alarmas y apagones de los últimos 30 días", style = MaterialTheme.typography.bodySmall, color = colors.textMid)
            }
            IconButton(onClick = viewModel::refresh, enabled = state !is EventsUiState.Loading) {
                Icon(Icons.Default.Refresh, contentDescription = "Actualizar")
            }
        }

        when (val s = state) {
            EventsUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                Column(horizontalAlignment = Alignment.CenterHorizontally, verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    CircularProgressIndicator()
                    Text("Consultando las alarmas en Felicity…", style = MaterialTheme.typography.bodyMedium, color = colors.textMid)
                }
            }
            is EventsUiState.Error -> Column(
                Modifier.fillMaxWidth().padding(24.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)
            ) {
                Text("No se pudieron cargar los eventos", style = MaterialTheme.typography.titleMedium)
                Text(s.message, style = MaterialTheme.typography.bodyMedium, color = colors.textMid)
                Button(onClick = viewModel::refresh) { Text("Reintentar") }
            }
            is EventsUiState.Loaded -> {
                if (s.refreshing) LinearProgressIndicator(Modifier.fillMaxWidth())
                EventsList(s.result, onOpenEvent)
            }
        }
    }
}

private sealed interface EventRow {
    data class Header(val text: String) : EventRow
    data class Item(val event: SystemEvent) : EventRow
}

@Composable
private fun EventsList(result: SystemEventsRepository.EventsResult, onOpenEvent: (String) -> Unit) {
    val colors = LocalFelicityColors.current
    val zone = result.zone
    val rows = buildList {
        var lastDay: LocalDate? = null
        for (event in result.events) {
            val day = event.start.atZone(zone).toLocalDate()
            if (day != lastDay) {
                add(EventRow.Header(dayLabel(day, zone)))
                lastDay = day
            }
            add(EventRow.Item(event))
        }
    }

    LazyColumn(
        contentPadding = PaddingValues(start = 16.dp, end = 16.dp, top = 8.dp, bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp)
    ) {
        item { SummaryCard(result.events) }
        if (result.events.isEmpty()) {
            item {
                Text(
                    "Sin eventos en los últimos 30 días: el sistema funcionó sin alarmas ni apagones registrados.",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMid,
                    modifier = Modifier.padding(4.dp)
                )
            }
        }
        items(rows, key = { row -> if (row is EventRow.Item) row.event.id else "h-" + (row as EventRow.Header).text }) { row ->
            when (row) {
                is EventRow.Header -> Text(
                    row.text.uppercase(Locale("es", "ES")),
                    style = MaterialTheme.typography.labelMedium,
                    fontFamily = FontFamily.Monospace,
                    letterSpacing = 1.sp,
                    color = colors.textMid,
                    modifier = Modifier.padding(start = 4.dp, top = 8.dp)
                )
                is EventRow.Item -> EventCard(row.event, onClick = { onOpenEvent(row.event.id) })
            }
        }
        item {
            Text(
                "Los eventos combinan las alarmas que registra Felicity con el historial de lecturas de la app. Las horas son las de tu instalación. Toca un evento para ver la explicación completa.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMid,
                modifier = Modifier.padding(horizontal = 4.dp, vertical = 8.dp)
            )
        }
    }
}

@Composable
private fun SummaryCard(events: List<SystemEvent>) {
    val colors = LocalFelicityColors.current
    val weekAgo = TrustedClock.now().minus(Duration.ofDays(7))
    val recent = events.filter { it.start >= weekAgo }
    val outages = recent.count { it.causedOutage }
    val warnings = recent.count { !it.causedOutage && it.severity == EventSeverity.WARNING }
    val gridOutages = recent.count { it.category == EventCategory.GRID && it.alarms.isEmpty() && !it.causedOutage }
    val solarIssues = recent.count { it.category == EventCategory.SOLAR }
    val active = events.firstOrNull { it.isOngoing && it.severity != EventSeverity.INFO }

    val statusTone = if (active == null) colors.green else toneColor(active.severity)
    Card(
        colors = CardDefaults.cardColors(containerColor = toneBackground(statusTone)),
        border = toneBorder(statusTone),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                Box(Modifier.size(10.dp).clip(CircleShape).background(statusTone))
                Text(
                    if (active == null) "Sin problemas activos" else "Problema activo: ${active.title.lowercase(Locale("es", "ES"))}",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                Counter(outages, if (outages == 1) "corte total" else "cortes totales", toneColor(EventSeverity.CRITICAL), Modifier.weight(1f))
                Counter(warnings, if (warnings == 1) "aviso" else "avisos", toneColor(EventSeverity.WARNING), Modifier.weight(1f))
                Counter(gridOutages, if (gridOutages == 1) "apagón de la calle" else "apagones de la calle", toneColor(EventSeverity.INFO), Modifier.weight(1f))
            }
            Text(
                "Últimos 7 días · " + if (solarIssues == 0) "sin fallas en los paneles" else "$solarIssues aviso(s) de los paneles",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMid
            )
        }
    }
}

@Composable
private fun Counter(value: Int, label: String, tone: androidx.compose.ui.graphics.Color, modifier: Modifier) {
    val colors = LocalFelicityColors.current
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(colors.surface2)
            .padding(10.dp)
    ) {
        Text("$value", style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold, color = if (value == 0) colors.textMid else tone)
        Text(label, style = MaterialTheme.typography.bodySmall, color = colors.textMid)
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun EventCard(event: SystemEvent, onClick: () -> Unit) {
    val colors = LocalFelicityColors.current
    val tone = toneColor(event.severity)
    val important = event.severity != EventSeverity.INFO
    Card(
        colors = CardDefaults.cardColors(containerColor = if (important) toneBackground(tone) else colors.surface2),
        border = if (important) toneBorder(tone) else null,
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.fillMaxWidth().clickable(onClickLabel = "Ver qué pasó", role = Role.Button, onClick = onClick)
    ) {
        Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
            Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                EventIcon(event, tone)
                Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                    Text(event.label, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = tone, letterSpacing = 0.8.sp)
                    Text(event.title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    Text(event.summary, style = MaterialTheme.typography.bodyMedium, color = colors.textMid)
                }
            }
            TimeBar(event)
            if (event.probableCause != null) {
                HorizontalDivider(color = tone.copy(alpha = 0.25f))
                Row(verticalAlignment = Alignment.CenterVertically) {
                    Text(event.probableCause, style = MaterialTheme.typography.bodySmall, color = tone, modifier = Modifier.weight(1f))
                    Text("Ver qué pasó", style = MaterialTheme.typography.labelLarge, fontWeight = FontWeight.SemiBold)
                    Icon(Icons.AutoMirrored.Filled.KeyboardArrowRight, contentDescription = null, modifier = Modifier.size(18.dp))
                }
            }
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun TimeBar(event: SystemEvent) {
    val colors = LocalFelicityColors.current
    val tone = toneColor(event.severity)
    val zone = event.zone
    FlowRow(
        horizontalArrangement = Arrangement.spacedBy(8.dp),
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            Text(EventFormat.time(event.start, zone), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            if (event.end != null) {
                Box(Modifier.size(width = 48.dp, height = 2.dp).clip(RoundedCornerShape(2.dp)).background(tone.copy(alpha = 0.6f)))
                Text(EventFormat.time(event.end, zone), style = MaterialTheme.typography.bodyMedium, fontFamily = FontFamily.Monospace)
            }
        }
        when {
            event.isOngoing -> Pill("sigue activo", tone)
            event.causedOutage && event.alarms.isNotEmpty() -> Pill("se recuperó solo", colors.green)
            event.duration != null && !event.title.contains(EventFormat.duration(event.duration!!)) ->
                Text(EventFormat.duration(event.duration!!), style = MaterialTheme.typography.bodySmall, color = colors.textMid, modifier = Modifier.padding(top = 2.dp))
        }
        event.tags.forEach { Pill(it, toneColor(EventSeverity.WARNING)) }
    }
}

private val dayFormat = DateTimeFormatter.ofPattern("EEEE d MMM", Locale("es", "ES"))

private fun dayLabel(day: LocalDate, zone: ZoneId): String {
    val today = LocalDate.now(zone)
    return when (day) {
        today -> "Hoy · " + day.format(dayFormat)
        today.minusDays(1) -> "Ayer · " + day.format(dayFormat)
        else -> day.format(dayFormat)
    }
}
