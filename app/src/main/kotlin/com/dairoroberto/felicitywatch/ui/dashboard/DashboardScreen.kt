package com.dairoroberto.felicitywatch.ui.dashboard

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.IntrinsicSize
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.ArrowDownward
import androidx.compose.material.icons.filled.ArrowUpward
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.CheckCircle
import androidx.compose.material.icons.filled.Error
import androidx.compose.material.icons.filled.Phone
import androidx.compose.material.icons.filled.Notifications
import androidx.compose.material.icons.filled.Chat
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Schedule
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.material3.pulltorefresh.PullToRefreshBox
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import kotlinx.coroutines.delay
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import androidx.hilt.navigation.compose.hiltViewModel
import com.dairoroberto.felicitywatch.domain.model.GridState
import com.dairoroberto.felicitywatch.domain.usecase.filterToDay
import com.dairoroberto.felicitywatch.ui.components.MetricSparkline
import com.dairoroberto.felicitywatch.ui.components.ProgressRing
import com.dairoroberto.felicitywatch.ui.theme.JetBrainsMonoFamily
import com.dairoroberto.felicitywatch.ui.theme.LocalFelicityColors
import com.dairoroberto.felicitywatch.ui.theme.SpaceGroteskFamily
import java.time.Duration
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.format.FormatStyle
import java.util.Locale
import kotlin.math.roundToInt
import com.dairoroberto.felicitywatch.data.time.TrustedClock

/**
 * Jerarquía visual pensada para lo que el cliente necesita ver primero:
 * 1) Estado de la red (hero) — lo más crítico.
 * 2) Métricas en vivo (PV/Batería/Consumo) — el pulso del sistema.
 * 3) Autonomía/Tiempo de carga con anillos de progreso — solo sin corriente,
 *    lado a lado, más memorable que un número suelto.
 * 4) Reloj + estado de conexión con Felicity comparten una sola fila
 *    compacta — es contexto/diagnóstico, no algo que el cliente mire a
 *    diario, así que no necesita dos tarjetas grandes separadas.
 * 5) Canales de aviso como chips compactos — es configuración de fondo.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardScreen(viewModel: DashboardViewModel = hiltViewModel()) {
    val state by viewModel.uiState.collectAsState()
    val isRefreshing by viewModel.isRefreshing.collectAsState()
    val pollingIntervalSeconds by viewModel.pollingIntervalSeconds.collectAsState()
    val lowVoltageThreshold by viewModel.lowVoltageThreshold.collectAsState()
    val trialDaysRemaining by viewModel.freeTrialDaysRemaining.collectAsState()

    // Sin esto, tras terminar el onboarding el Panel se quedaba mostrando
    // "Esperando primera lectura…" hasta el próximo ciclo del servicio en
    // segundo plano (hasta 30s+) sin que el usuario supiera que podía
    // deslizar hacia abajo para forzarla — se dispara sola una vez al
    // entrar si todavía no hay ningún estado de red conocido.
    LaunchedEffect(state.liveGridState) {
        if (state.liveGridState == GridState.UNKNOWN) {
            viewModel.refreshNow()
        }
    }

    DashboardContent(
        state = state,
        isRefreshing = isRefreshing,
        onRefresh = { viewModel.refreshNow() },
        pollingIntervalSeconds = pollingIntervalSeconds,
        lowVoltageThreshold = lowVoltageThreshold,
        trialDaysRemaining = trialDaysRemaining,
        showPullToRefresh = true,
        showChannelsRow = true
    )
}

/**
 * Cuerpo visual del Panel, extraído de [DashboardScreen] para poder
 * reutilizarlo en la pestaña Clientes (detalle de un cliente puntual, ver
 * ui.clients.ClientDetailScreen) con un [DashboardUiState] reconstruido a
 * partir de lecturas remotas de Supabase, en vez del estado en vivo local.
 *
 * [showPullToRefresh]/[onRefresh]: un cliente remoto no tiene una lectura
 * "ahora mismo" que forzar, así que esa pantalla pasa `false` y omite el
 * pull-to-refresh. [showChannelsRow]: los canales de aviso (voz/push/
 * WhatsApp) son configuración de ESTE teléfono, no del cliente remoto —
 * tampoco aplican ahí.
 */
@OptIn(ExperimentalMaterial3Api::class)
@Composable
fun DashboardContent(
    state: DashboardUiState,
    isRefreshing: Boolean,
    onRefresh: () -> Unit,
    pollingIntervalSeconds: Int,
    lowVoltageThreshold: Int,
    trialDaysRemaining: Int?,
    showPullToRefresh: Boolean,
    showChannelsRow: Boolean
) {
    // Metrica cuyo detalle se esta mostrando; null = ningun modal abierto.
    var metricDetail by remember { mutableStateOf<MetricDetail?>(null) }
    var showGridTimeline by remember { mutableStateOf(false) }

    // Tick cada segundo: alimenta los textos "hace X min", que de lo
    // contrario quedarían congelados hasta la próxima recomposición aunque
    // el tiempo transcurrido sí cambie. En DashboardScreen esto además
    // alimenta el reloj en vivo (ClockAndConnectionRow lo muestra siempre,
    // aunque el "reloj" en sí solo tiene sentido para el propio teléfono).
    var now by remember { mutableStateOf(TrustedClock.now()) }
    LaunchedEffect(Unit) {
        while (true) {
            delay(1_000L)
            now = TrustedClock.now()
        }
    }

    metricDetail?.let { detail ->
        MetricDetailDialog(
            detail = detail,
            readings = state.allReadingsInRetention,
            liveInverter = state.inverter,
            liveBattery = state.battery,
            onDismiss = { metricDetail = null }
        )
    }

    if (showGridTimeline) {
        GridDayTimelineDialog(
            segments = remember(state.allReadingsInRetention, now) {
                com.dairoroberto.felicitywatch.domain.usecase.buildGridSegments(state.allReadingsInRetention, now.toEpochMilli())
            },
            onDismiss = { showGridTimeline = false }
        )
    }

    val content: @Composable androidx.compose.foundation.layout.BoxScope.() -> Unit = {
        LazyColumn(
            modifier = Modifier.fillMaxSize(),
            contentPadding = PaddingValues(16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            // Aviso de periodo de prueba, arriba del todo: es lo único que
            // avisa al cliente de que su acceso tiene fecha de caducidad.
            // Sin esto, la app simplemente dejaba de funcionar un día y el
            // usuario no tenía forma de haberlo previsto.
            trialDaysRemaining?.let { days ->
                item { FreeTrialBanner(days) }
            }
            item { ClockAndConnectionRow(state, now, pollingIntervalSeconds) }
            item {
                GridHeroCard(
                    state = state,
                    now = now,
                    lowVoltageThreshold = lowVoltageThreshold,
                    onOpenVoltageDetail = { metricDetail = MetricDetail.VOLTAGE },
                    onOpenGridTimeline = { showGridTimeline = true }
                )
            }
            item { MetricsRow(state, now) { detail -> metricDetail = detail } }
            // Autonomía (anillo) y Excedente Solar (dos barras PV/Consumo)
            // lado a lado — el segundo reemplaza al antiguo anillo de "Carga
            // completa/Descarga", que duplicaba las mismas horas que ya
            // muestra Autonomía en el escenario sin red/sin excedente. El
            // card standalone de excedente que existía antes (PvSurplusCard)
            // se retiró para no repetir la misma información dos veces.
            item { BatteryProjectionRow(state) }
            if (showChannelsRow) {
                item { ChannelsRow(state) }
            }
        }
    }

    if (showPullToRefresh) {
        PullToRefreshBox(
            isRefreshing = isRefreshing,
            onRefresh = onRefresh,
            modifier = Modifier.fillMaxSize(),
            content = content
        )
    } else {
        Box(Modifier.fillMaxSize()) { content() }
    }
}

@Composable
private fun ClockAndConnectionRow(
    state: DashboardUiState,
    now: Instant,
    pollingIntervalSeconds: Int
) {
    val colors = LocalFelicityColors.current
    val healthy = state.connectionHealthy
    val timeFormatter = remember { DateTimeFormatter.ofPattern("HH:mm:ss") }
    val dateFormatter = remember { DateTimeFormatter.ofPattern("d MMM").withLocale(Locale("es", "ES")) }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Row(
            modifier = Modifier.fillMaxWidth().padding(horizontal = 16.dp, vertical = 12.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Row(
                modifier = Modifier.weight(1.4f),
                verticalAlignment = Alignment.CenterVertically
            ) {
                Icon(
                    if (healthy) Icons.Default.CheckCircle else Icons.Default.Error,
                    contentDescription = null,
                    tint = if (healthy) colors.green else MaterialTheme.colorScheme.error,
                    modifier = Modifier.size(18.dp)
                )
                Column(Modifier.padding(start = 8.dp)) {
                    Text(
                        if (healthy) "Conectado" else "Sin conexión",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textHi,
                        fontWeight = FontWeight.Bold
                    )
                    val lastReadingAt = state.lastSuccessfulReadingAt
                    if (state.connectionHealthy && lastReadingAt != null) {
                        Text(
                            "Última lectura ${exactReadingTime(lastReadingAt)}",
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMid,
                            maxLines = 1
                        )
                    } else {
                        Text(
                            connectionSubtitle(state, now),
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textMid,
                            maxLines = 1
                        )
                    }
                    // Antigüedad del dato en sí, distinta de la de la
                    // lectura: hace visible el defasaje de la nube.
                    dataAgeLabel(state, now)?.let { label ->
                        Text(
                            label,
                            style = MaterialTheme.typography.labelSmall,
                            color = colors.textLow,
                            maxLines = 1
                        )
                    }
                }
            }

            // Anilla con la cuenta regresiva a la próxima lectura. Ocupa un
            // ancho fijo, así el resto del card no se mueve al cambiar de
            // "27" a "9".
            val lastReadingAt = state.lastSuccessfulReadingAt
            val remaining = if (healthy) {
                secondsUntilNextReading(lastReadingAt, now, pollingIntervalSeconds)
            } else null
            if (remaining != null) {
                NextReadingRing(
                    remainingSeconds = remaining,
                    intervalSeconds = pollingIntervalSeconds,
                    modifier = Modifier.padding(end = 12.dp)
                )
            }

            Box(
                Modifier
                    .width(1.dp)
                    .height(30.dp)
                    .background(colors.hairline)
            )
            Column(
                modifier = Modifier.weight(1f).padding(start = 14.dp),
                horizontalAlignment = Alignment.End
            ) {
                Text(
                    timeFormatter.format(now.atZone(TrustedClock.zone())),
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 20.sp
                )
                Text(
                    dateFormatter.format(now.atZone(TrustedClock.zone())),
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textMid
                )
            }
        }
    }
}

private fun connectionSubtitle(state: DashboardUiState, now: Instant): String {
    if (!state.connectionHealthy) return state.lastError ?: "Desliza para reintentar"
    val lastReadingAt = state.lastSuccessfulReadingAt ?: return "—"
    return readingTimestampLabel(lastReadingAt, now)
}

/**
 * Antigüedad del DATO, que no es lo mismo que la antigüedad de la lectura.
 *
 * "Última lectura" dice cuándo la app le preguntó a Felicity; esto dice de
 * qué momento es el dato que Felicity respondió ("dataTimeStr" del
 * snapshot). Entre los dos está el defasaje real: el inversor sube sus
 * datos a la nube cada cierto tiempo, así que incluso una lectura recién
 * hecha puede traer un valor de varios minutos antes. Sin este número el
 * defasaje es invisible y un consumo viejo parece actual.
 */
private fun dataAgeLabel(state: DashboardUiState, now: Instant): String? {
    val reportedAt = state.inverter?.deviceReportedAt ?: return null
    val secondsAgo = Duration.between(reportedAt, now).seconds
    // Un dato "del futuro" solo puede venir de un desfase de reloj entre el
    // inversor y el teléfono; mostrar "hace -40s" confundiría más que ayudar.
    if (secondsAgo < 0) return null

    val formatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale("es", "ES"))
    val time = formatter.format(reportedAt.atZone(TrustedClock.zone()))
    val age = when {
        secondsAgo < 60 -> "hace ${secondsAgo}s"
        secondsAgo < 3600 -> "hace ${secondsAgo / 60}min"
        else -> "hace ${secondsAgo / 3600}h ${(secondsAgo % 3600) / 60}min"
    }
    return "Dato del inversor: $time ($age)"
}

private fun readingTimestampLabel(instant: Instant, now: Instant): String {
    val formatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale("es", "ES"))
    val time = formatter.format(instant.atZone(TrustedClock.zone()))
    val secondsAgo = Duration.between(instant, now).seconds.coerceAtLeast(0)
    return "$time (hace ${secondsAgo}s)"
}

/**
 * Cuenta regresiva a la próxima lectura, como anilla que se vacía.
 *
 * Va en un tamaño FIJO y no como texto en línea: el texto "Próxima en 27s"
 * cambia de ancho al bajar a "9s", y eso desplazaba el resto del card en cada
 * segundo. Un círculo de lado fijo mantiene el layout quieto, y el número
 * queda centrado dentro sin empujar nada.
 */
@Composable
private fun NextReadingRing(
    remainingSeconds: Int,
    intervalSeconds: Int,
    modifier: Modifier = Modifier
) {
    val colors = LocalFelicityColors.current
    val reading = remainingSeconds <= 0
    val accent = if (reading) colors.green else colors.accent

    // Fracción que queda por transcurrir. Se anima para que el arco no salte
    // de un segundo al siguiente.
    val target = if (intervalSeconds > 0) {
        (remainingSeconds.toFloat() / intervalSeconds).coerceIn(0f, 1f)
    } else 0f
    val progress by animateFloatAsState(
        targetValue = target,
        animationSpec = tween(durationMillis = 400),
        label = "nextReadingProgress"
    )

    Box(modifier = modifier.size(RING_SIZE), contentAlignment = Alignment.Center) {
        // Pista de fondo: deja ver el círculo completo aunque quede poco arco.
        CircularProgressIndicator(
            progress = { 1f },
            modifier = Modifier.fillMaxSize(),
            color = colors.hairline.copy(alpha = 0.45f),
            strokeWidth = RING_STROKE,
            trackColor = Color.Transparent
        )
        CircularProgressIndicator(
            progress = { progress },
            modifier = Modifier.fillMaxSize(),
            color = accent,
            strokeWidth = RING_STROKE,
            trackColor = Color.Transparent
        )
        if (reading) {
            Icon(
                Icons.Default.Refresh,
                contentDescription = "Leyendo ahora",
                tint = accent,
                modifier = Modifier.size(14.dp)
            )
        } else {
            Text(
                remainingSeconds.toString(),
                fontFamily = JetBrainsMonoFamily,
                fontWeight = FontWeight.Medium,
                fontSize = 13.sp,
                color = accent
            )
        }
    }
}

private val RING_SIZE = 40.dp
private val RING_STROKE = 3.dp

/** Hora exacta de la última lectura, con segundos. */
private fun exactReadingTime(instant: Instant): String {
    val formatter = DateTimeFormatter.ofPattern("hh:mm:ss a").withLocale(Locale("es", "ES"))
    return formatter.format(instant.atZone(TrustedClock.zone()))
}

/**
 * Segundos que faltan para la próxima lectura del servicio.
 *
 * Es una ESTIMACIÓN: el servicio duerme el intervalo configurado entre
 * lecturas, así que el momento de la próxima se deduce de la última más el
 * intervalo. Si una lectura tarda o falla, el conteo llega a 0 y se queda
 * ahí hasta que entre la siguiente — por eso la UI muestra "ahora…" en vez
 * de números negativos.
 */
private fun secondsUntilNextReading(
    lastReadingAt: Instant?,
    now: Instant,
    intervalSeconds: Int
): Int? {
    if (lastReadingAt == null) return null
    val elapsed = Duration.between(lastReadingAt, now).seconds
    if (elapsed < 0) return null
    return (intervalSeconds - elapsed).coerceAtLeast(0L).toInt()
}

@Composable
private fun GridHeroCard(
    state: DashboardUiState,
    now: Instant,
    lowVoltageThreshold: Int,
    onOpenVoltageDetail: () -> Unit,
    onOpenGridTimeline: () -> Unit
) {
    val colors = LocalFelicityColors.current
    val online = state.liveGridState == GridState.ONLINE
    val unknown = state.liveGridState == GridState.UNKNOWN
    val accent = if (unknown) colors.textLow else if (online) colors.green else MaterialTheme.colorScheme.error

    // Misma fuente que el Reporte (pestaña Corriente): se reconstruyen los
    // tramos reales desde el historial de 30 días, en vez de depender de
    // lastGridChangeAt (que solo se actualiza cuando una regla de alerta
    // se dispara y podía quedar desfasado) — así el Panel y el Reporte
    // nunca pueden mostrar un "lleva X tiempo" distinto entre sí.
    val segments = remember(state.allReadingsInRetention, now) {
        com.dairoroberto.felicitywatch.domain.usecase.buildGridSegments(state.allReadingsInRetention, now.toEpochMilli())
    }
    val lastSegment = segments.lastOrNull()
    val elapsedText = if (!unknown && lastSegment != null && lastSegment.online == online) {
        val elapsed = Duration.between(Instant.ofEpochMilli(lastSegment.startEpochMillis), now)
        val hours = elapsed.toHours()
        val minutes = elapsed.toMinutes() % 60
        if (hours > 0) "${hours}h ${minutes}min" else "${minutes}min"
    } else {
        null
    }

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = Modifier.fillMaxWidth()
    ) {
        Column(Modifier.padding(18.dp)) {
            // Alineado arriba: con dos pastillas apiladas a la derecha, centrar
            // dejaria el titulo "ESTADO DE LA RED" a media altura del par.
            Row(verticalAlignment = Alignment.Top, modifier = Modifier.fillMaxWidth()) {
                // Padding vertical pequeno: alinea el titulo con la primera
                // pastilla, que tiene su propio padding interno.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.weight(1f).padding(top = 4.dp)
                ) {
                    Box(
                        Modifier
                            .size(10.dp)
                            .clip(CircleShape)
                            .background(accent)
                    )
                    Text(
                        "  ESTADO DE LA RED",
                        style = MaterialTheme.typography.labelSmall,
                        color = colors.textHi,
                        fontWeight = FontWeight.Bold
                    )
                }
                // Solo el tiempo transcurrido: el voltaje va al pie del card,
                // junto a la hora de inicio del tramo. Clickeable: abre la
                // línea de tiempo de hoy (00-23) con los tramos con/sin
                // corriente, para ver de un vistazo cuántos cortes hubo y
                // cuándo, sin tener que ir al Reporte.
                if (elapsedText != null) {
                    StatusPill(
                        icon = Icons.Default.Schedule,
                        text = elapsedText,
                        accent = accent,
                        onClick = onOpenGridTimeline
                    )
                }
            }
            Text(
                when {
                    unknown -> "Esperando primera lectura…"
                    online -> "Con corriente eléctrica"
                    else -> "Sin corriente eléctrica"
                },
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 26.sp,
                modifier = Modifier.padding(top = 10.dp)
            )
            // Sin conexión con Felicity el estado mostrado es el ÚLTIMO
            // conocido, no una lectura actual — se aclara explícitamente en
            // vez de afirmar "sin corriente" (que el usuario leía como un
            // corte real cuando en realidad solo se cayó la comunicación).
            if (!state.connectionHealthy && !unknown) {
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.padding(top = 8.dp)
                ) {
                    Icon(
                        Icons.Default.Error,
                        contentDescription = null,
                        tint = colors.textMid,
                        modifier = Modifier.size(13.dp)
                    )
                    Text(
                        "Sin conexión con Felicity · último estado conocido",
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMid,
                        modifier = Modifier.padding(start = 5.dp)
                    )
                }
            } else {
                // Pie del card: la hora de inicio del tramo a la izquierda y el
                // voltaje de la fuente que alimenta la casa a la derecha. Son
                // los dos datos de contexto del estado, así que comparten fila
                // en vez de apilarse y alargar el card.
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    modifier = Modifier.fillMaxWidth().padding(top = 8.dp)
                ) {
                    Text(
                        gridSinceLabel(lastSegment, online, unknown),
                        style = MaterialTheme.typography.bodySmall,
                        color = colors.textMid,
                        modifier = Modifier.weight(1f).clickable(onClick = onOpenGridTimeline)
                    )
                    // Con corriente, el voltaje de la calle; sin ella, el de salida
                    // del inversor hacia la casa. Su color es INDEPENDIENTE del
                    // `accent` de arriba (que solo refleja si hay o no corriente):
                    // antes reusaba ese mismo color, y sin corriente ya era rojo por
                    // el estado de red, asi que la pastilla salia roja aunque el
                    // voltaje estuviera perfectamente normal. Aqui rojo significa
                    // SOLO una cosa: el voltaje cayo por debajo del umbral.
                    val volts = currentVoltage(state, online, unknown)
                    if (volts != null) {
                        val low = volts < lowVoltageThreshold
                        StatusPill(
                            icon = Icons.Default.Bolt,
                            text = formatVolts(volts),
                            accent = if (low) MaterialTheme.colorScheme.error else colors.green,
                            onClick = onOpenVoltageDetail
                        )
                    }
                }
            }
        }
    }
}

/** "Desde las 09:15am" — hora exacta en que comenzó el tramo vigente,
 * complementa el badge de tiempo transcurrido con un ancla temporal
 * concreta (mismo criterio de formato 12h que usa el Reporte). */
private fun gridSinceLabel(
    lastSegment: com.dairoroberto.felicitywatch.ui.components.GridSegment?,
    online: Boolean,
    unknown: Boolean
): String {
    if (unknown || lastSegment == null || lastSegment.online != online) {
        return "Todavía no se confirmó ningún cambio"
    }
    val zoned = Instant.ofEpochMilli(lastSegment.startEpochMillis).atZone(TrustedClock.zone())
    val hourFormatter = DateTimeFormatter.ofPattern("hh:mm").withLocale(Locale("es", "ES"))
    val suffix = if (zoned.hour < 12) "am" else "pm"
    return "Desde las ${hourFormatter.format(zoned)}$suffix"
}

@Composable
private fun MetricsRow(
    state: DashboardUiState,
    now: Instant,
    onOpenDetail: (MetricDetail) -> Unit
) {
    // IntrinsicSize.Min + fillMaxHeight en cada card: la fila mide el alto
    // del contenido más alto y los tres cards lo adoptan, así ninguno queda
    // más corto que sus vecinos cuando solo uno trae dato extra (ej. el
    // estimado de carga en Batería).
    Row(
        horizontalArrangement = Arrangement.spacedBy(10.dp),
        modifier = Modifier.fillMaxWidth().height(IntrinsicSize.Min)
    ) {
        val pvPower = state.inverter?.pvPowerWatts
        // Excedente ACUMULADO del día — cuánta energía sobró de generación
        // sobre consumo, integrando la potencia neta en el tiempo (no un
        // instantáneo). Va como highlight del card de PV: es el mismo
        // mecanismo que usa Batería para su estimado de carga, así que
        // agregarlo aquí no descuadra la fila (alto reservado siempre) — a
        // diferencia de antes, que vivía en el card de Excedente Solar y
        // lo hacía más alto que el de Autonomía.
        val todaySurplusKwh = remember(state.allReadingsInRetention) {
            val zone = TrustedClock.zone()
            val today = java.time.LocalDate.now(zone)
            val todayReadings = state.allReadingsInRetention.filterToDay(today, zone)
            com.dairoroberto.felicitywatch.domain.usecase.SolarSurplusEstimator
                .dailySurplusKwh(todayReadings, zone)
        }
        MetricCard(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            label = "GENERACIÓN PV",
            onClick = { onOpenDetail(MetricDetail.PV) },
            valueText = pvPower?.let { formatPowerValue(it) } ?: "—",
            unit = pvPower?.let { formatPowerUnit(it) } ?: "W",
            errorReason = missingValueReason(
                readingExists = state.inverter != null,
                fieldPresent = pvPower != null,
                readingError = state.inverterError
            ),
            lastReadingAt = state.lastSuccessfulReadingAt,
            now = now,
            highlightText = if (todaySurplusKwh > 0.0) {
                String.format(Locale("es", "ES"), "%.2f kWh sobrante hoy", todaySurplusKwh)
            } else null,
            highlightColor = LocalFelicityColors.current.pvAccent,
            highlightIcon = Icons.Default.Bolt,
            sparkline = pvHistoryToday(state),
            sparklineColor = LocalFelicityColors.current.pvAccent
        )
        val loadPower = state.inverter?.loadPowerWatts
        val soc = state.battery?.socPercent
        // Con corriente de red, el inversor siempre carga la batería mientras
        // no esté al 100% (confirmado por el usuario) — la flecha va en verde
        // hacia arriba en ese caso sin importar PV vs consumo. Sin red,
        // cargando (verde, arriba) si la generación PV supera el consumo de
        // la casa (el excedente va a la batería); descargando (rojo, abajo)
        // en el caso contrario. Nunca se usa el signo de current/voltage de
        // la batería para esto (no siempre confiables/presentes).
        val chargingIndicator: Boolean? = when {
            soc != null && soc >= 100 -> null
            state.liveGridState == GridState.ONLINE && soc != null -> true
            pvPower != null && loadPower != null -> pvPower > loadPower
            else -> null
        }
        val colors = LocalFelicityColors.current
        val timeToFullText = timeToFullChargeLabel(state)
        // Verde solo cuando hay un estimado real de llegar al 100%; los
        // avisos de excedente insuficiente van en tono neutro para no
        // leerse como una buena noticia.
        val timeToFullColor = if (timeToFullText != null &&
            timeToFullText != "Sin excedente" &&
            timeToFullText != "Carga muy lenta"
        ) colors.green else colors.textMid
        val chargeWatts = batteryChargeWatts(state)
        MetricCard(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            label = "BATERÍA",
            onClick = { onOpenDetail(MetricDetail.BATTERY) },
            valueText = soc?.toString() ?: "—",
            unit = "%",
            errorReason = missingValueReason(
                readingExists = state.battery != null,
                fieldPresent = state.battery?.socPercent != null,
                readingError = state.batteryError
            ),
            lastReadingAt = state.lastSuccessfulReadingAt,
            now = now,
            chargingIndicator = chargingIndicator,
            // Carga entrante y tiempo al 100% en la misma linea: "+630W" dice
            // cuanto entra y "2h 39m" cuanto falta, que juntos se leen como
            // una sola frase en vez de dos datos sueltos.
            highlightText = when {
                chargeWatts != null && timeToFullText != null ->
                    "+" + formatPowerValue(chargeWatts) + formatPowerUnit(chargeWatts) +
                        " · " + timeToFullText
                chargeWatts != null ->
                    "+" + formatPowerValue(chargeWatts) + formatPowerUnit(chargeWatts)
                else -> timeToFullText
            },
            highlightColor = if (chargeWatts != null) colors.green else timeToFullColor,
            highlightIcon = if (chargeWatts != null) Icons.Default.Bolt else Icons.Default.Schedule,
            sparkline = socHistoryToday(state),
            sparklineMax = 100f,
            sparklineColor = colors.chargeAccent
        )
        MetricCard(
            modifier = Modifier.weight(1f).fillMaxHeight(),
            label = "CONSUMO",
            onClick = { onOpenDetail(MetricDetail.LOAD) },
            valueText = loadPower?.let { formatPowerValue(it) } ?: "—",
            unit = loadPower?.let { formatPowerUnit(it) } ?: "W",
            errorReason = missingValueReason(
                readingExists = state.inverter != null,
                fieldPresent = loadPower != null,
                readingError = state.inverterError
            ),
            lastReadingAt = state.lastSuccessfulReadingAt,
            now = now,
            sparkline = loadHistoryToday(state),
            sparklineColor = colors.accent
        )
    }
}

/**
 * Compara PV generado contra consumo de la casa con una barra doble, y
 * traduce la diferencia al lenguaje que le importa al usuario: cuánto de
 * ese excedente va a la batería (si no está llena) o cuánto déficit debe
 * cubrir la batería/red. No usa datos nuevos — pvPowerWatts y
 * loadPowerWatts ya existen en InverterReading — solo les da una lectura
 * visual dedicada en vez de dejar que el usuario reste dos tarjetas
 * separadas mentalmente.
 */
/**
 * Reemplaza al antiguo anillo de "Carga completa/Descarga" (que repetía las
 * mismas horas que ya muestra el anillo de Autonomía en el escenario sin
 * red/sin excedente) y al card standalone de excedente solar que existía
 * antes — misma información (PV vs consumo de la casa), en el mismo tamaño
 * de card que ProjectionCard para que la fila quede pareja, con dos barras
 * VERTICALES en vez de un anillo: más directo para comparar dos magnitudes
 * a la vez que una cuenta de horas.
 */
@Composable
private fun PvSurplusMiniCard(state: DashboardUiState, modifier: Modifier = Modifier) {
    val colors = LocalFelicityColors.current
    val pv = state.inverter?.pvPowerWatts
    val load = state.inverter?.loadPowerWatts

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            if (pv == null || load == null) {
                Box(modifier = Modifier.height(104.dp), contentAlignment = Alignment.Center) {
                    Text("—", fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = colors.textLow)
                }
            } else {
                val maxScale = maxOf(pv, load, 1)
                Row(
                    horizontalArrangement = Arrangement.spacedBy(20.dp),
                    verticalAlignment = Alignment.Bottom,
                    modifier = Modifier.height(104.dp)
                ) {
                    SurplusVerticalBar(label = "PV", value = pv, maxScale = maxScale, color = colors.pvAccent)
                    SurplusVerticalBar(label = "Consumo", value = load, maxScale = maxScale, color = MaterialTheme.colorScheme.error)
                }
            }
            Text(
                "EXCEDENTE SOLAR",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textHi,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp)
            )
            // Con corriente de red el excedente NO es pv - load: la red cubre
            // el consumo de la casa, así que todo el PV queda disponible para
            // la batería. Restarle el consumo daba un número engañoso — con
            // 1200 W de PV y 1300 W de consumo decía "100 W de déficit"
            // estando la casa perfectamente alimentada por la calle.
            val online = state.liveGridState == GridState.ONLINE
            val subtitle = if (pv != null && load != null) {
                if (online) {
                    when {
                        pv > 0 -> "+${formatPowerValue(pv)} ${formatPowerUnit(pv)} disponible · la red cubre el consumo"
                        else -> "Sin generación · la red cubre el consumo"
                    }
                } else {
                    val surplus = pv - load
                    when {
                        surplus > 0 -> "+${formatPowerValue(surplus)} ${formatPowerUnit(surplus)} de excedente"
                        surplus < 0 -> "${formatPowerValue(-surplus)} ${formatPowerUnit(-surplus)} de déficit"
                        else -> "PV y consumo equilibrados"
                    }
                }
            } else {
                "Sin datos suficientes"
            }
            Text(
                subtitle,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textLow,
                textAlign = TextAlign.Center,
                maxLines = 2,
                minLines = 2,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

@Composable
private fun SurplusVerticalBar(
    label: String,
    value: Int,
    maxScale: Int,
    color: androidx.compose.ui.graphics.Color
) {
    val colors = LocalFelicityColors.current
    val fraction = (value.toFloat() / maxScale).coerceIn(0.03f, 1f)

    Column(horizontalAlignment = Alignment.CenterHorizontally) {
        Text(
            "${formatPowerValue(value)}${formatPowerUnit(value)}",
            style = MaterialTheme.typography.labelSmall,
            color = colors.textHi,
            fontWeight = FontWeight.Medium
        )
        Box(
            Modifier
                .padding(top = 4.dp)
                .width(28.dp)
                .height(56.dp)
                .clip(RoundedCornerShape(6.dp))
                .background(colors.hairline),
            contentAlignment = Alignment.BottomCenter
        ) {
            Box(
                Modifier
                    .fillMaxWidth()
                    .fillMaxHeight(fraction)
                    .clip(RoundedCornerShape(6.dp))
                    .background(color)
            )
        }
        Text(
            label,
            style = MaterialTheme.typography.labelSmall,
            color = colors.textMid,
            modifier = Modifier.padding(top = 4.dp)
        )
    }
}

/**
 * Aviso de periodo de prueba en el Panel del cliente.
 *
 * Se vuelve rojo en los últimos 3 días: hasta ahí es informativo, a partir de
 * ahí es una fecha límite real, y el cambio de color es lo que hace que el
 * usuario lo note antes de quedarse sin acceso de golpe.
 */
@Composable
private fun FreeTrialBanner(daysRemaining: Int) {
    val colors = LocalFelicityColors.current
    val urgent = daysRemaining <= 3
    val accent = if (urgent) MaterialTheme.colorScheme.error else colors.accent

    Row(
        verticalAlignment = Alignment.CenterVertically,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(12.dp))
            .background(accent.copy(alpha = 0.12f))
            .padding(horizontal = 12.dp, vertical = 10.dp)
    ) {
        Icon(
            Icons.Default.Schedule,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(18.dp)
        )
        Column(Modifier.padding(start = 10.dp)) {
            Text(
                when {
                    daysRemaining <= 0 -> "Tu periodo de prueba termina hoy"
                    daysRemaining == 1 -> "Te queda 1 día de prueba"
                    else -> "Te quedan $daysRemaining días de prueba"
                },
                style = MaterialTheme.typography.bodySmall,
                fontWeight = FontWeight.SemiBold,
                color = accent
            )
            Text(
                "Al terminar deberás enviar el ID de tu transferencia para seguir usando la app.",
                style = MaterialTheme.typography.labelSmall,
                color = colors.textMid
            )
        }
    }
}

/** Autonomía (anillo de progreso) y Excedente Solar (dos barras PV/Consumo)
 * lado a lado, mismo alto — más memorable que tarjetas apiladas de solo
 * texto, y evita repetir las mismas horas de autonomía dos veces con
 * distinto nombre (antes el segundo anillo mostraba "Descarga" con el
 * mismo número que ya muestra Autonomía). */
@Composable
private fun BatteryProjectionRow(state: DashboardUiState) {
    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
        BatteryRuntimeRing(state, modifier = Modifier.weight(1f))
        PvSurplusMiniCard(state, modifier = Modifier.weight(1f))
    }
}

/**
 * Fórmula: (capacidadAh × voltaje × SOC% / 100) / consumoW = horas. Solo
 * tiene sentido SIN corriente de red: con red presente, la casa la abastece
 * la red (no la batería) y de hecho la batería está cargando — mostrar una
 * cuenta regresiva de horas ahí sería engañoso, como si se estuviera
 * gastando algo que en realidad está protegido/en reserva. Con red, el
 * anillo pasa a un estado "Protegida" en vez de calcular una autonomía
 * hipotética.
 * El anillo muestra SOC% (no las horas) — es la variable de la que depende
 * directamente cuánto durará, y da una referencia visual consistente con
 * el anillo de carga (que también usa SOC como progreso).
 */
@Composable
private fun BatteryRuntimeRing(state: DashboardUiState, modifier: Modifier = Modifier) {
    val colors = LocalFelicityColors.current
    val soc = state.battery?.socPercent
    val loadWatts = state.inverter?.loadPowerWatts
    val pvWatts = state.inverter?.pvPowerWatts
    val capacityAh = state.battery?.capacityAh
    val voltage = state.battery?.voltage
    val onGrid = state.liveGridState == GridState.ONLINE

    // Pasa pvWatts: sin esto, con el sol generando más que el consumo (la
    // batería ni se está descargando) igual se calculaban horas como si
    // toda la casa dependiera solo de la batería. Ver el comentario de
    // estimateBatteryRuntimeHours para el detalle.
    val runtimeHours: Double? = if (!onGrid) {
        com.dairoroberto.felicitywatch.domain.usecase.estimateBatteryRuntimeHours(
            soc, loadWatts, capacityAh, voltage, pvWatts
        )
    } else null

    val protected = onGrid && soc != null
    // El sol cubre el consumo actual: no hay déficit que descargue la
    // batería ahora mismo. Distinto de "protected" (que es por RED), pero
    // se muestra igual — para el usuario el resultado práctico es el mismo:
    // la batería no se está gastando.
    val solarCovered = runtimeHours == Double.POSITIVE_INFINITY

    val ringColor = when {
        protected || solarCovered -> colors.green
        runtimeHours == null -> colors.textLow
        runtimeHours > 5 -> colors.green
        runtimeHours > 2 -> MaterialTheme.colorScheme.secondary
        else -> MaterialTheme.colorScheme.error
    }

    ProjectionCard(
        label = "AUTONOMÍA",
        ringColor = if (protected || solarCovered || runtimeHours != null) ringColor else colors.textLow,
        progress = (soc ?: 0) / 100f,
        subtitle = when {
            protected -> "Con corriente — no se descarga"
            solarCovered -> "El sol cubre el consumo — no se descarga"
            runtimeHours == null -> "Sin consumo que estimar"
            else -> null
        },
        modifier = modifier
    ) {
        if (protected || solarCovered) {
            Icon(
                Icons.Default.CheckCircle,
                contentDescription = "Batería protegida",
                tint = colors.green,
                modifier = Modifier.size(22.dp)
            )
        } else if (runtimeHours != null) {
            val hours = runtimeHours.toLong()
            val minutes = ((runtimeHours - hours) * 60).toLong()
            Text(
                if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m",
                fontFamily = SpaceGroteskFamily,
                fontWeight = FontWeight.SemiBold,
                fontSize = 18.sp,
                color = ringColor
            )
        } else {
            Text("—", fontFamily = SpaceGroteskFamily, fontWeight = FontWeight.SemiBold, fontSize = 22.sp, color = colors.textLow)
        }
    }
}

@Composable
private fun ProjectionCard(
    label: String,
    ringColor: androidx.compose.ui.graphics.Color,
    progress: Float,
    modifier: Modifier = Modifier,
    /** Motivo breve de por qué no hay una estimación activa ahora mismo (ej.
     * "Sin excedente solar ahora") — sin esto el usuario solo veía un "—"
     * congelado sin saber si es un bug o un estado esperado. */
    subtitle: String? = null,
    ringContent: @Composable () -> Unit
) {
    val colors = LocalFelicityColors.current
    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(16.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
    ) {
        Column(
            Modifier.fillMaxWidth().padding(vertical = 16.dp, horizontal = 8.dp),
            horizontalAlignment = Alignment.CenterHorizontally
        ) {
            ProgressRing(
                progress = progress,
                color = ringColor,
                trackColor = colors.hairline,
                size = 104.dp,
                strokeWidth = 9.dp
            ) {
                ringContent()
            }
            Text(
                label,
                style = MaterialTheme.typography.labelSmall,
                color = colors.textHi,
                fontWeight = FontWeight.Bold,
                modifier = Modifier.padding(top = 10.dp)
            )
            // Alto reservado siempre (2 líneas), tenga o no subtítulo, para
            // que esta card y la de al lado midan exactamente lo mismo — antes
            // la que sí traía un motivo (ej. "Sin excedente solar ahora") se
            // veía más alta que la otra, descuadrando la fila.
            Text(
                subtitle.orEmpty(),
                style = MaterialTheme.typography.labelSmall,
                color = colors.textLow,
                textAlign = TextAlign.Center,
                maxLines = 2,
                minLines = 2,
                modifier = Modifier.padding(top = 2.dp)
            )
        }
    }
}

/**
 * Tiempo estimado para que la batería llegue al 100% con la carga que está
 * entrando AHORA, venga del sol o de la red.
 *
 * Fórmula: energía faltante (Wh) / carga entrante (W) = horas.
 * La energía faltante es capacidadAh × voltaje × (100 − SOC) / 100, misma
 * base que usa el anillo de Autonomía para el cálculo inverso.
 *
 * Antes esto solo se calculaba SIN corriente de red, partiendo del excedente
 * solar. El problema es que con red presente el inversor también carga, y el
 * usuario se quedaba sin el dato justo en el escenario más común. Ahora se
 * apoya en [batteryChargeWatts], que resuelve de dónde viene la carga, así
 * que el estimado aplica en ambos casos.
 *
 * Devuelve null cuando no aplica o no es calculable: batería al 100%, nada
 * entrando, o falta algún dato del equipo.
 */
private fun timeToFullChargeLabel(state: DashboardUiState): String? {
    val soc = state.battery?.socPercent ?: return null
    if (soc >= 100) return null

    val capacityAh = state.battery?.capacityAh ?: return null
    val voltage = state.battery?.voltage ?: return null
    if (capacityAh <= 0 || voltage <= 0) return null

    // Sin carga entrante no hay nada que estimar. Se distingue el caso "no
    // está cargando" del caso "no se puede calcular": si hay PV pero el
    // consumo se lo come todo, eso es información útil y se dice.
    val chargeWatts = batteryChargeWatts(state)
    if (chargeWatts == null || chargeWatts <= 0) {
        val pv = state.inverter?.pvPowerWatts
        val load = state.inverter?.loadPowerWatts
        return if (state.liveGridState == GridState.OFFLINE && pv != null && load != null && pv <= load) {
            "Sin excedente"
        } else null
    }

    val missingWh = capacityAh * voltage * ((100 - soc) / 100.0)
    val hoursToFull = missingWh / chargeWatts

    // Con carga muy baja el estimado se dispara a decenas de horas. El número
    // exacto ahí no significa nada (el sol se va mucho antes), pero el HECHO
    // de que no alcanza sí es información valiosa — se comunica de forma
    // cualitativa en vez de ocultarlo.
    if (hoursToFull > 24) return "Carga muy lenta"

    val totalMinutes = (hoursToFull * 60).toLong()
    val hours = totalMinutes / 60
    val minutes = totalMinutes % 60
    return if (hours > 0) "${hours}h ${minutes}m" else "${minutes}m"
}

private fun formatPowerValue(watts: Int): String =
    if (watts >= 1000) String.format(Locale("es", "ES"), "%.2f", watts / 1000.0) else watts.toString()

private fun formatPowerUnit(watts: Int): String = if (watts >= 1000) "kW" else "W"

/**
 * Distingue por qué una métrica muestra "—": si nunca se pudo leer el
 * dispositivo (error real), o si la lectura tuvo éxito pero Felicity no
 * trajo ese campo puntual en este ciclo (típico cuando el equipo está
 * desconectado por un corte de luz — no es un bug de la app).
 */
private fun missingValueReason(readingExists: Boolean, fieldPresent: Boolean, readingError: String?): String? {
    if (fieldPresent) return null
    if (!readingExists) return readingError ?: "No se pudo leer el equipo"
    return "El equipo no reportó este dato en el último ciclo"
}

/** Misma etiqueta que "Última lectura" del primer card (hora exacta + hace
 * Xs), pero con la hora que el EQUIPO reportó — distinta de cuándo la app
 * consultó; si es vieja, el equipo está desconectado (ej. corte de luz le
 * quita WiFi al collector), no un bug de la app. */
private fun lastReadingLabel(lastReadingAt: Instant?, now: Instant): String? {
    if (lastReadingAt == null) return null
    return "Última lectura: ${readingTimestampLabel(lastReadingAt, now)}"
}

@Composable
private fun MetricCard(
    modifier: Modifier = Modifier,
    label: String,
    valueText: String,
    unit: String,
    errorReason: String? = null,
    lastReadingAt: Instant? = null,
    now: Instant = TrustedClock.now(),
    /** true = cargando (PV > consumo), false = descargando, null = sin dato
     * suficiente para saberlo (no se muestra ninguna flecha). */
    chargingIndicator: Boolean? = null,
    /** Dato derivado destacado bajo el valor principal — ej. en Batería,
     * el tiempo estimado para llegar al 100% con la carga solar actual. */
    highlightText: String? = null,
    highlightColor: androidx.compose.ui.graphics.Color? = null,
    /** Icono del highlight. Por defecto un reloj (proyecciones de tiempo);
     * el rayo se usa cuando el dato es una medicion en vivo. */
    highlightIcon: androidx.compose.ui.graphics.vector.ImageVector = Icons.Default.Schedule,
    /** Tendencia del dia para la curva compacta al pie del card. Vacia = no
     * se dibuja, pero el espacio se reserva igual. */
    sparkline: List<Float> = emptyList(),
    /** Techo fijo para la curva. Necesario en porcentajes, donde la altura
     * debe significar lo mismo entre aperturas del Panel. */
    sparklineMax: Float? = null,
    /** Color de la curva. Por defecto el acento; cada metrica pasa el suyo
     * para que la curva y el resto del card hablen del mismo dato. */
    sparklineColor: androidx.compose.ui.graphics.Color? = null,
    /** Abre el detalle de la metrica. null = card no interactivo. */
    onClick: (() -> Unit)? = null
) {
    val colors = LocalFelicityColors.current
    Card(
        modifier = if (onClick != null) modifier.clickable(onClick = onClick) else modifier,
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(14.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp)
    ) {
        Column(Modifier.padding(horizontal = 10.dp, vertical = 14.dp)) {
            Row(verticalAlignment = Alignment.CenterVertically, modifier = Modifier.fillMaxWidth()) {
                Text(
                    label,
                    style = MaterialTheme.typography.bodySmall,
                    color = colors.textHi,
                    fontSize = 11.sp,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    softWrap = false,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Visible,
                    modifier = Modifier.weight(1f)
                )
                if (chargingIndicator != null) {
                    Icon(
                        if (chargingIndicator) Icons.Default.ArrowUpward else Icons.Default.ArrowDownward,
                        contentDescription = if (chargingIndicator) "Cargando" else "Descargando",
                        tint = if (chargingIndicator) colors.green else MaterialTheme.colorScheme.error,
                        modifier = Modifier.size(16.dp)
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.Bottom,
                modifier = Modifier.padding(top = 4.dp).fillMaxWidth()
            ) {
                Text(
                    valueText,
                    fontFamily = JetBrainsMonoFamily,
                    fontWeight = FontWeight.Medium,
                    fontSize = 24.sp,
                    maxLines = 1,
                    overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                    modifier = Modifier.weight(1f, fill = false)
                )
                Text(
                    " $unit",
                    style = MaterialTheme.typography.bodyMedium,
                    color = colors.textMid,
                    maxLines = 1
                )
            }
            // Dato derivado destacado (ej. "100% en 2h 15min") — va justo
            // bajo el valor principal para que se lea como parte de la
            // métrica, no como una nota al pie. El alto se reserva SIEMPRE
            // (aunque no haya texto) para que los tres cards de la fila
            // midan exactamente lo mismo y no se descuadren cuando solo
            // uno tiene dato extra.
            Row(
                verticalAlignment = Alignment.CenterVertically,
                modifier = Modifier.padding(top = 4.dp).height(14.dp)
            ) {
                if (highlightText != null) {
                    Icon(
                        highlightIcon,
                        contentDescription = null,
                        tint = highlightColor ?: colors.textMid,
                        modifier = Modifier.size(12.dp)
                    )
                    Text(
                        highlightText,
                        style = MaterialTheme.typography.labelSmall,
                        fontWeight = FontWeight.SemiBold,
                        color = highlightColor ?: colors.textMid,
                        maxLines = 1,
                        softWrap = false,
                        overflow = androidx.compose.ui.text.style.TextOverflow.Ellipsis,
                        modifier = Modifier.padding(start = 3.dp)
                    )
                }
            }
            // Curva de tendencia del día, común a los tres cards: da sintonía
            // visual entre ellos y contexto al número grande, que por sí solo
            // no dice si viene subiendo o bajando. El alto se reserva siempre
            // para que la fila no se descuadre mientras se acumulan lecturas.
            MetricSparkline(
                values = sparkline,
                color = sparklineColor ?: colors.accent,
                maxValueOverride = sparklineMax,
                height = 24.dp,
                modifier = Modifier.padding(top = 8.dp)
            )
            if (errorReason != null) {
                Text(
                    errorReason,
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.error,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
            lastReadingLabel(lastReadingAt, now)?.let { label ->
                // 2 líneas fijas: el texto envuelve distinto según el ancho
                // disponible de cada card, y sin esto un card podía quedar
                // una línea más alto que sus vecinos.
                Text(
                    label,
                    style = MaterialTheme.typography.labelSmall,
                    color = colors.textLow,
                    maxLines = 2,
                    minLines = 2,
                    modifier = Modifier.padding(top = 4.dp)
                )
            }
        }
    }
}

/** Fila compacta de chips, en vez de una tarjeta grande con iconos de
 * 32dp — los canales son configuración de fondo, no algo que el cliente
 * revise a diario, así que no necesitan tanto espacio vertical. */
@Composable
private fun ChannelsRow(state: DashboardUiState) {
    val colors = LocalFelicityColors.current
    val event = state.latestEvent
    val timeFormatter = DateTimeFormatter.ofLocalizedTime(FormatStyle.SHORT).withLocale(Locale("es", "ES"))

    fun timeFor(sent: Boolean): String {
        if (event == null || !sent) return "—"
        return timeFormatter.format(event.triggeredAt.atZone(TrustedClock.zone()))
    }

    Row(horizontalArrangement = Arrangement.spacedBy(8.dp), modifier = Modifier.fillMaxWidth()) {
        ChannelChip(
            icon = Icons.Default.Phone,
            label = "Voz",
            configured = state.voiceConfigured,
            lastFired = timeFor(event?.voiceSent == true),
            modifier = Modifier.weight(1f)
        )
        ChannelChip(
            icon = Icons.Default.Notifications,
            label = "Push",
            configured = state.pushConfigured,
            lastFired = timeFor(event?.pushSent == true),
            modifier = Modifier.weight(1f)
        )
        ChannelChip(
            icon = Icons.Default.Chat,
            label = "WhatsApp",
            configured = state.whatsappConfigured,
            lastFired = timeFor(event?.whatsappSent == true),
            modifier = Modifier.weight(1f)
        )
    }
}

@Composable
private fun ChannelChip(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    label: String,
    configured: Boolean,
    lastFired: String,
    modifier: Modifier = Modifier
) {
    val colors = LocalFelicityColors.current
    val accent = if (configured) colors.green else colors.textLow

    Card(
        colors = CardDefaults.cardColors(containerColor = colors.surface2),
        shape = RoundedCornerShape(12.dp),
        elevation = CardDefaults.cardElevation(defaultElevation = 1.dp),
        modifier = modifier
    ) {
        Row(
            modifier = Modifier.padding(horizontal = 10.dp, vertical = 10.dp),
            verticalAlignment = Alignment.CenterVertically
        ) {
            Box(
                Modifier
                    .size(7.dp)
                    .clip(CircleShape)
                    .background(accent)
            )
            Icon(icon, contentDescription = label, tint = accent, modifier = Modifier.padding(start = 6.dp).size(16.dp))
            Column(Modifier.padding(start = 6.dp)) {
                Text(label, style = MaterialTheme.typography.labelSmall, color = colors.textHi, fontWeight = FontWeight.Bold, maxLines = 1)
                Text(lastFired, style = MaterialTheme.typography.labelSmall, color = colors.textLow, maxLines = 1)
            }
        }
    }
}

/**
 * Watts que están ENTRANDO a la batería, para el card de Batería.
 *
 * Dos fuentes, en orden de preferencia:
 *
 * 1. La propia batería: voltaje x corriente es la potencia REAL medida por el
 *    equipo. Es el dato bueno cuando está disponible.
 * 2. PV menos consumo de la casa: el excedente solar, que es lo que queda
 *    para la batería. Se usa como respaldo porque el campo `current` de la
 *    batería no siempre viene en el snapshot.
 *
 * Devuelve null cuando no hay carga que mostrar (batería llena, o
 * descargando) o cuando faltan los datos para calcularlo. El signo importa:
 * un valor negativo significa que la batería se está descargando, y en ese
 * caso este indicador no aplica — de eso ya informa la flecha del card.
 */
private fun batteryChargeWatts(state: DashboardUiState): Int? {
    val soc = state.battery?.socPercent
    // Al 100% el inversor deja de meter carga: mostrar watts ahí sería
    // engañoso incluso si el equipo reporta una corriente residual.
    if (soc != null && soc >= 100) return null

    // Vía 1: medición directa de la batería. La corriente positiva es carga.
    val voltage = state.battery?.voltage
    val current = state.battery?.current
    if (voltage != null && current != null && voltage > 0) {
        val watts = voltage * current
        // Se descarta el ruido cercano a cero: el equipo reporta corrientes
        // mínimas en reposo que no son carga real.
        if (watts >= MIN_MEANINGFUL_CHARGE_WATTS) return watts.roundToInt()
        // Con corriente negativa (descargando) o casi nula no se cae a la
        // vía 2: la medición directa ya respondió que no está cargando.
        if (watts <= -MIN_MEANINGFUL_CHARGE_WATTS) return null
    }

    // Vía 2: estimación por balance de energía. Cuánto queda para la batería
    // depende de quién esté cubriendo el consumo de la casa:
    //
    // - Con red: la calle cubre el consumo, así que todo el PV va a batería.
    // - Sin red: la casa se alimenta del PV, y solo el sobrante carga.
    //
    // Antes se restaba el consumo en ambos casos, lo que subestimaba la carga
    // con corriente presente (y podía dar cero teniendo la batería cargando).
    val pv = state.inverter?.pvPowerWatts ?: return null
    val available = if (state.liveGridState == GridState.ONLINE) {
        pv
    } else {
        val load = state.inverter?.loadPowerWatts ?: return null
        pv - load
    }
    return if (available >= MIN_MEANINGFUL_CHARGE_WATTS) available else null
}

/** Por debajo de esto no es carga, es ruido de medición del equipo. */
private const val MIN_MEANINGFUL_CHARGE_WATTS = 10

/**
 * Serie del día de hoy para las curvas compactas de los cards.
 *
 * Se toma del historial de 30 días que el Panel ya tiene cargado, filtrando
 * al día actual — no hace consultas nuevas. Las lecturas sin el campo pedido
 * se descartan: un null no es un cero, y graficarlo como cero inventaría una
 * caída que no ocurrió.
 *
 * Se limita a las últimas [SPARKLINE_MAX_POINTS] muestras porque en 24dp de
 * alto y unos 90dp de ancho no hay resolución para más, y con el intervalo
 * de 5s el día entero serían miles de puntos.
 */
private fun todaySeries(
    state: DashboardUiState,
    selector: (com.dairoroberto.felicitywatch.data.local.PowerReadingEntity) -> Int?
): List<Float> {
    val zone = TrustedClock.zone()
    val today = java.time.LocalDate.now(zone)
    val values = state.allReadingsInRetention
        .asSequence()
        .filter {
            Instant.ofEpochMilli(it.timestampEpochMillis).atZone(zone).toLocalDate() == today
        }
        .mapNotNull { selector(it)?.toFloat() }
        .toList()

    if (values.size <= SPARKLINE_MAX_POINTS) return values
    // Se muestrea de forma uniforme en vez de cortar el inicio: interesa la
    // forma de TODO el día, no solo el último tramo.
    val step = values.size.toFloat() / SPARKLINE_MAX_POINTS
    return (0 until SPARKLINE_MAX_POINTS).map { values[(it * step).toInt()] }
}

private fun pvHistoryToday(state: DashboardUiState): List<Float> =
    todaySeries(state) { it.pvPowerWatts }

private fun socHistoryToday(state: DashboardUiState): List<Float> =
    todaySeries(state) { it.socPercent }

private fun loadHistoryToday(state: DashboardUiState): List<Float> =
    todaySeries(state) { it.loadPowerWatts }

/** Resolución máxima útil para una curva de ~90dp de ancho. */
private const val SPARKLINE_MAX_POINTS = 60

/**
 * Voltaje de la fuente que está alimentando la casa ahora, en voltios.
 *
 * Con corriente de red: el voltaje de la calle (AC de entrada del inversor).
 * Sin corriente: el voltaje de salida del banco de baterías, que es de donde
 * sale la energía en ese momento.
 *
 * Devuelve null si el equipo no reporta el voltaje que corresponde al estado
 * actual. Eso pasa de verdad: el voltaje de red no viene en el snapshot de
 * todos los modelos, y la API no es consistente en el nombre del campo. Se
 * prefiere no mostrar la pastilla antes que mostrar un valor equivocado o un
 * "—" que el usuario leería como una falla.
 */
private fun currentVoltage(state: DashboardUiState, online: Boolean, unknown: Boolean): Double? {
    if (unknown) return null

    // Ambos son voltaje de SALIDA AC (110/120V), en la misma escala: el de
    // la red cuando la calle alimenta la casa, el de salida del inversor
    // cuando lo hace la bateria. NO se usa battery.voltage aqui: ese es el
    // voltaje DC del banco (48V nominal, ~55V observado), una magnitud
    // fisica distinta que no es comparable con el voltaje de red.
    val volts = if (online) {
        state.inverter?.gridVoltage
    } else {
        state.inverter?.outputVoltage
    } ?: return null

    // Un voltaje casi nulo no es un dato útil: sería una contradicción del
    // propio equipo estando la casa alimentada. El umbral es 1V y no 0 porque
    // la vía inactiva no reporta un 0 limpio, sino fracciones de voltio
    // (0,5-0,6V medidos en vivo).
    return if (volts >= 1.0) volts else null
}

/** Un decimal: el voltaje fluctúa y más precisión sería ruido. */
private fun formatVolts(volts: Double): String =
    String.format(Locale("es", "ES"), "%.1f V", volts)

/**
 * Pastilla de dato instantáneo del estado de la red (tiempo transcurrido,
 * voltaje).
 *
 * Se extrajo del badge de tiempo que ya existía para que el voltaje se vea
 * exactamente igual: son dos lecturas del mismo estado y deben leerse como un
 * par, no como un badge destacado más una nota al pie.
 *
 * Toma el color del estado (verde con corriente, rojo sin ella) en vez de un
 * gris neutro, así el par completo refuerza de un vistazo si hay corriente.
 */
@Composable
private fun StatusPill(
    icon: androidx.compose.ui.graphics.vector.ImageVector,
    text: String,
    accent: Color,
    onClick: (() -> Unit)? = null
) {
    Row(
        modifier = (if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .clip(RoundedCornerShape(50))
            .background(accent.copy(alpha = 0.14f))
            .padding(horizontal = 10.dp, vertical = 5.dp),
        verticalAlignment = Alignment.CenterVertically
    ) {
        Icon(
            icon,
            contentDescription = null,
            tint = accent,
            modifier = Modifier.size(13.dp)
        )
        Text(
            text,
            style = MaterialTheme.typography.labelSmall,
            fontWeight = FontWeight.Bold,
            color = accent,
            maxLines = 1,
            softWrap = false,
            modifier = Modifier.padding(start = 4.dp)
        )
    }
}
