package com.dairoroberto.felicitywatch.ui.events

import android.content.Intent
import androidx.compose.animation.animateContentSize
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.ExpandLess
import androidx.compose.material.icons.filled.ExpandMore
import androidx.compose.material.icons.filled.Share
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.dairoroberto.felicitywatch.domain.events.AlarmCatalog
import com.dairoroberto.felicitywatch.domain.events.AlarmSource
import com.dairoroberto.felicitywatch.domain.events.BatteryComparison
import com.dairoroberto.felicitywatch.domain.events.CauseConfidence
import com.dairoroberto.felicitywatch.domain.events.EventFormat
import com.dairoroberto.felicitywatch.domain.events.EventSeverity
import com.dairoroberto.felicitywatch.domain.events.IncidentExplanation
import com.dairoroberto.felicitywatch.domain.events.StepTone
import com.dairoroberto.felicitywatch.domain.events.SystemEvent
import com.dairoroberto.felicitywatch.ui.theme.LocalFelicityColors
import java.time.format.DateTimeFormatter
import java.util.Locale

@Composable
fun EventDetailScreen(
    onBack: () -> Unit,
    viewModel: EventDetailViewModel = hiltViewModel()
) {
    val state by viewModel.state.collectAsState()
    val colors = LocalFelicityColors.current

    Column(Modifier.fillMaxSize()) {
        val loaded = state as? EventDetailUiState.Loaded
        Row(
            verticalAlignment = Alignment.CenterVertically,
            modifier = Modifier.fillMaxWidth().padding(start = 4.dp, end = 16.dp, top = 8.dp)
        ) {
            IconButton(onClick = onBack) {
                Icon(Icons.AutoMirrored.Filled.ArrowBack, contentDescription = "Volver a eventos")
            }
            if (loaded != null) {
                val event = loaded.event
                Column {
                    Text(event.label, style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = toneColor(event.severity), letterSpacing = 0.8.sp)
                    Text(dateRange(event), style = MaterialTheme.typography.bodySmall, color = colors.textMid)
                }
            }
        }

        when (val s = state) {
            EventDetailUiState.Loading -> Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) { CircularProgressIndicator() }
            is EventDetailUiState.NotFound -> Text(s.message, modifier = Modifier.padding(24.dp), color = colors.textMid)
            is EventDetailUiState.Loaded -> DetailContent(s.event, s.explanation)
        }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun DetailContent(event: SystemEvent, explanation: IncidentExplanation?) {
    val colors = LocalFelicityColors.current
    val tone = toneColor(event.severity)
    val context = LocalContext.current

    Column(
        Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(start = 16.dp, end = 16.dp, top = 4.dp, bottom = 32.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        // Resumen
        Card(
            colors = CardDefaults.cardColors(containerColor = toneBackground(tone)),
            border = toneBorder(tone),
            shape = RoundedCornerShape(16.dp)
        ) {
            Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                Text(event.title, style = MaterialTheme.typography.headlineSmall, fontWeight = FontWeight.SemiBold)
                Text(explanation?.explanation ?: event.summary, style = MaterialTheme.typography.bodyLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when {
                        event.isOngoing -> Pill("Sigue activo", tone)
                        event.causedOutage && event.alarms.isNotEmpty() -> Pill("Se recuperó solo", colors.green)
                    }
                    if (explanation?.confidence != null && explanation.safetyNote != null) Pill("Puede repetirse", toneColor(EventSeverity.CRITICAL))
                    event.tags.forEach { Pill(it, toneColor(EventSeverity.WARNING)) }
                }
            }
        }

        if (explanation == null) {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(12.dp), modifier = Modifier.padding(8.dp)) {
                CircularProgressIndicator(Modifier.size(20.dp), strokeWidth = 2.dp)
                Text("Revisando el historial del inversor y la batería a esa hora…", style = MaterialTheme.typography.bodyMedium, color = colors.textMid)
            }
            return@Column
        }

        if (explanation.steps.isNotEmpty()) {
            Section("Paso a paso") {
                explanation.steps.forEachIndexed { index, step ->
                    StepRow(
                        time = EventFormat.time(step.time, event.zone),
                        title = step.title,
                        detail = step.detail,
                        dot = when (step.tone) {
                            StepTone.OK -> colors.green
                            StepTone.WARNING -> toneColor(EventSeverity.WARNING)
                            StepTone.CRITICAL -> toneColor(EventSeverity.CRITICAL)
                        },
                        emphasize = step.tone == StepTone.CRITICAL,
                        isLast = index == explanation.steps.lastIndex
                    )
                }
            }
        }

        explanation.comparison?.let { ComparisonSection(it) }

        if (explanation.cause != null) {
            Section(
                title = "Causa probable",
                trailingPill = explanation.confidence?.let { confidenceLabel(it) }
            ) {
                Text(explanation.cause, style = MaterialTheme.typography.bodyLarge)
                if (explanation.ruledOut.isNotEmpty()) {
                    Text("DESCARTADO", style = MaterialTheme.typography.labelSmall, fontFamily = FontFamily.Monospace, color = colors.textMid, modifier = Modifier.padding(top = 4.dp))
                    explanation.ruledOut.forEach { item ->
                        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            Icon(Icons.Default.Check, contentDescription = null, tint = colors.green, modifier = Modifier.size(18.dp).padding(top = 2.dp))
                            Text(
                                buildString { append(item.subject); append(": "); append(item.reason) },
                                style = MaterialTheme.typography.bodyMedium,
                                color = colors.textMid
                            )
                        }
                    }
                }
            }
        }

        if (explanation.checks.isNotEmpty()) {
            val amber = toneColor(EventSeverity.WARNING)
            Card(
                colors = CardDefaults.cardColors(containerColor = toneBackground(amber)),
                border = toneBorder(amber),
                shape = RoundedCornerShape(16.dp)
            ) {
                Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("Qué revisar", style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold)
                    explanation.safetyNote?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = amber, fontWeight = FontWeight.Medium) }
                    explanation.checks.forEachIndexed { i, check ->
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Text("${i + 1}.", style = MaterialTheme.typography.bodyLarge, fontWeight = FontWeight.SemiBold)
                            Text(check, style = MaterialTheme.typography.bodyLarge)
                        }
                    }
                }
            }
        }

        if (!explanation.usedHistory && event.alarms.isNotEmpty()) {
            Text(
                "No se pudo leer el historial de Felicity de esa hora: la explicación se basa solo en las alarmas.",
                style = MaterialTheme.typography.bodySmall,
                color = colors.textMid
            )
        }

        if (event.alarms.isNotEmpty()) TechnicalDetails(event)

        OutlinedButton(
            onClick = {
                val send = Intent(Intent.ACTION_SEND).apply {
                    type = "text/plain"
                    putExtra(Intent.EXTRA_SUBJECT, event.title)
                    putExtra(Intent.EXTRA_TEXT, shareText(event, explanation))
                }
                context.startActivity(Intent.createChooser(send, "Compartir evento"))
            },
            modifier = Modifier.fillMaxWidth().heightIn(min = 48.dp)
        ) {
            Icon(Icons.Default.Share, contentDescription = null, modifier = Modifier.size(18.dp))
            Text("Compartir con mi instalador", modifier = Modifier.padding(start = 8.dp))
        }
    }
}

@Composable
private fun Section(
    title: String,
    trailingPill: String? = null,
    content: @Composable () -> Unit
) {
    val colors = LocalFelicityColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(16.dp)
    ) {
        Column(Modifier.padding(18.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(title, style = MaterialTheme.typography.titleMedium, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                trailingPill?.let { Pill(it, colors.accent) }
            }
            content()
        }
    }
}

@Composable
private fun StepRow(time: String, title: String, detail: String?, dot: Color, emphasize: Boolean, isLast: Boolean) {
    val colors = LocalFelicityColors.current
    Row(Modifier.fillMaxWidth().height(IntrinsicSize.Min), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Column(Modifier.width(14.dp).fillMaxHeight(), horizontalAlignment = Alignment.CenterHorizontally) {
            Box(Modifier.padding(top = 4.dp).size(12.dp).clip(CircleShape).background(dot))
            if (!isLast) Box(Modifier.padding(top = 4.dp).width(2.dp).weight(1f).background(colors.hairline))
        }
        Column(Modifier.weight(1f).padding(bottom = if (isLast) 0.dp else 14.dp), verticalArrangement = Arrangement.spacedBy(3.dp)) {
            Text(time, style = MaterialTheme.typography.bodySmall, fontFamily = FontFamily.Monospace, color = colors.textMid)
            Text(title, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, color = if (emphasize) dot else Color.Unspecified)
            detail?.let { Text(it, style = MaterialTheme.typography.bodyMedium, color = colors.textMid) }
        }
    }
}

@Composable
private fun ComparisonSection(c: BatteryComparison) {
    val colors = LocalFelicityColors.current
    val red = toneColor(EventSeverity.CRITICAL)
    val batteryTone = if (c.batteryWasFine) colors.green else red
    Section("¿Fue la batería?") {
        Text("Comparamos lo que veía cada equipo en el mismo minuto:", style = MaterialTheme.typography.bodyMedium, color = colors.textMid)
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
            ReadingBox(
                label = "El inversor veía",
                value = c.inverterVoltage?.let { EventFormat.volts(it) } ?: "—",
                detail = listOfNotNull(c.inverterSoc?.let { "$it %" }, c.inverterCurrent?.let { EventFormat.amps(it) }).joinToString(" · "),
                tone = red,
                modifier = Modifier.weight(1f)
            )
            ReadingBox(
                label = "La batería reportaba",
                value = c.batteryVoltage?.let { EventFormat.volts(it) } ?: "—",
                detail = listOfNotNull(
                    c.batterySoc?.let { "$it %" },
                    c.batteryTemperature?.let { "${it.toInt()} °C" },
                    if (c.batteryHadAlarms) "con alarmas" else "sin alarmas"
                ).joinToString(" · "),
                tone = batteryTone,
                modifier = Modifier.weight(1f)
            )
        }
        Text(
            c.verdict,
            style = MaterialTheme.typography.bodyLarge,
            modifier = Modifier.fillMaxWidth().clip(RoundedCornerShape(12.dp)).background(batteryTone.copy(alpha = 0.10f)).padding(12.dp)
        )
    }
}

@Composable
private fun ReadingBox(label: String, value: String, detail: String, tone: Color, modifier: Modifier) {
    val colors = LocalFelicityColors.current
    Column(
        modifier
            .clip(RoundedCornerShape(12.dp))
            .background(tone.copy(alpha = 0.08f))
            .padding(12.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)
    ) {
        Text(label, style = MaterialTheme.typography.labelMedium, color = tone)
        Text(value, style = MaterialTheme.typography.headlineMedium, fontWeight = FontWeight.SemiBold)
        if (detail.isNotEmpty()) Text(detail, style = MaterialTheme.typography.bodySmall, color = colors.textMid)
    }
}

@Composable
private fun TechnicalDetails(event: SystemEvent) {
    val colors = LocalFelicityColors.current
    var expanded by remember { mutableStateOf(false) }
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(16.dp),
        modifier = Modifier.animateContentSize()
    ) {
        Column(Modifier.padding(horizontal = 18.dp, vertical = 6.dp)) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(min = 48.dp)
                    .clickable(role = Role.Button, onClickLabel = if (expanded) "Ocultar" else "Mostrar") { expanded = !expanded }
            ) {
                Text("Detalles técnicos (para el instalador)", style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.SemiBold, modifier = Modifier.weight(1f))
                Icon(if (expanded) Icons.Default.ExpandLess else Icons.Default.ExpandMore, contentDescription = null)
            }
            if (expanded) {
                Column(Modifier.padding(bottom = 12.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    event.alarms.distinctBy { it.key to it.source }.forEach { alarm ->
                        Column {
                            Text(
                                "Cód. ${alarm.code} · ${alarm.key}" + (alarm.level?.let { " · nivel $it" } ?: ""),
                                style = MaterialTheme.typography.bodyMedium,
                                fontFamily = FontFamily.Monospace
                            )
                            Text(
                                "${if (alarm.source == AlarmSource.INVERTER) "Inversor" else "Batería"}: ${AlarmCatalog.infoFor(alarm.key).title}",
                                style = MaterialTheme.typography.bodySmall,
                                color = colors.textMid
                            )
                            alarm.originalHint?.let { Text("Felicity: $it", style = MaterialTheme.typography.bodySmall, color = colors.textMid) }
                        }
                    }
                    val serials = event.alarms.map { "${if (it.source == AlarmSource.INVERTER) "Inversor" else "Batería"} ${it.deviceSn}" }.distinct()
                    Text(serials.joinToString(" · "), style = MaterialTheme.typography.bodySmall, color = colors.textMid)
                }
            }
        }
    }
}

private val dateFormat = DateTimeFormatter.ofPattern("EEEE d MMM", Locale("es", "ES"))

private fun dateRange(event: SystemEvent): String {
    val day = EventFormat.capitalized(event.start.atZone(event.zone).format(dateFormat))
    val start = EventFormat.time(event.start, event.zone)
    return if (event.end != null) "$day · $start a ${EventFormat.time(event.end, event.zone)}" else "$day · desde las $start"
}

private fun confidenceLabel(c: CauseConfidence) = when (c) {
    CauseConfidence.HIGH -> "Confianza alta"
    CauseConfidence.MEDIUM -> "Confianza media"
    CauseConfidence.LOW -> "Confianza baja"
}

/** Texto plano para WhatsApp/correo: lo que el instalador necesita sin abrir la app. */
internal fun shareText(event: SystemEvent, e: IncidentExplanation?): String = buildString {
    appendLine(event.title)
    appendLine(dateRange(event))
    appendLine()
    appendLine(e?.explanation ?: event.summary)
    if (e != null && e.steps.isNotEmpty()) {
        appendLine()
        appendLine("Paso a paso:")
        e.steps.forEach { appendLine("• ${EventFormat.time(it.time, event.zone)} ${it.title}" + (it.detail?.let { d -> ". $d" } ?: "")) }
    }
    e?.comparison?.let {
        appendLine()
        appendLine("Inversor veía ${it.inverterVoltage?.let(EventFormat::volts) ?: "—"}; batería reportaba ${it.batteryVoltage?.let(EventFormat::volts) ?: "—"}.")
        appendLine(it.verdict)
    }
    e?.cause?.let {
        appendLine()
        appendLine("Causa probable: $it")
    }
    if (event.alarms.isNotEmpty()) {
        appendLine()
        appendLine("Alarmas: " + event.alarms.distinctBy { it.key }.joinToString(", ") { "${it.code} ${it.key}" })
        appendLine("Equipos: " + event.alarms.map { it.deviceSn }.distinct().joinToString(", "))
    }
    append("— Felicity Watch")
}
