package com.dairoroberto.felicitywatch.ui.events

import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.BatteryAlert
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material.icons.filled.PowerSettingsNew
import androidx.compose.material.icons.filled.WbSunny
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.compositeOver
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.unit.dp
import com.dairoroberto.felicitywatch.domain.events.EventCategory
import com.dairoroberto.felicitywatch.domain.events.EventSeverity
import com.dairoroberto.felicitywatch.domain.events.SystemEvent
import com.dairoroberto.felicitywatch.ui.theme.LocalFelicityColors

/** Color de cada nivel: rojo = hubo corte, ámbar = aviso, teal = informativo. Sirve en modo claro y oscuro. */
@Composable
fun toneColor(severity: EventSeverity): Color {
    val colors = LocalFelicityColors.current
    return when (severity) {
        EventSeverity.CRITICAL -> colors.error
        EventSeverity.WARNING -> colors.pvAccent
        EventSeverity.INFO -> colors.accent
    }
}

/** Fondo tenue del tono sobre la superficie de tarjeta. */
@Composable
fun toneBackground(tone: Color): Color = tone.copy(alpha = 0.10f).compositeOver(LocalFelicityColors.current.surface2)

@Composable
fun toneBorder(tone: Color): BorderStroke = BorderStroke(1.dp, tone.copy(alpha = 0.45f))

fun iconFor(event: SystemEvent): ImageVector = when {
    event.causedOutage -> Icons.Default.PowerSettingsNew
    event.category == EventCategory.BATTERY -> Icons.Default.BatteryAlert
    event.category == EventCategory.GRID -> Icons.Default.Bolt
    event.category == EventCategory.SOLAR -> Icons.Default.WbSunny
    else -> Icons.Default.Memory
}

@Composable
fun EventIcon(event: SystemEvent, tone: Color) {
    Box(
        modifier = Modifier
            .size(40.dp)
            .clip(RoundedCornerShape(12.dp))
            .background(tone.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(iconFor(event), contentDescription = null, tint = tone, modifier = Modifier.size(22.dp))
    }
}

@Composable
fun Pill(text: String, tone: Color) {
    Text(
        text,
        style = MaterialTheme.typography.labelMedium,
        color = tone,
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(tone.copy(alpha = 0.15f))
            .padding(horizontal = 10.dp, vertical = 4.dp)
    )
}
