package com.dairoroberto.felicitywatch.service

import android.app.Notification
import android.app.PendingIntent
import android.app.Service
import android.content.Intent
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.dairoroberto.felicitywatch.data.local.AppPreferences
import com.dairoroberto.felicitywatch.data.local.CredentialsStore
import com.dairoroberto.felicitywatch.domain.usecase.DeviceAccessRevokedException
import com.dairoroberto.felicitywatch.domain.usecase.RunMonitoringCycleUseCase
import com.dairoroberto.felicitywatch.domain.usecase.describeMonitoringError
import com.dairoroberto.felicitywatch.notification.NotificationChannels
import com.dairoroberto.felicitywatch.ui.MainActivity
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.cancel
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import java.time.Duration
import java.time.Instant
import javax.inject.Inject
import com.dairoroberto.felicitywatch.data.time.TrustedClock

/**
 * Foreground Service tipo dataSync (guía sección 6). Android mata procesos
 * en background agresivamente (Xiaomi/MIUI confirmado como entorno real del
 * usuario); esta es la única forma confiable de garantizar polling continuo.
 * WorkManager actúa como respaldo (ver [ServiceWatchdogWorker]).
 *
 * El ciclo de lectura en sí vive en [RunMonitoringCycleUseCase], compartido
 * con las lecturas manuales (Panel/Ajustes); este servicio solo se encarga
 * de la cadencia, contar fallos consecutivos y la notificación.
 *
 * La cadencia es la que el usuario elija en Ajustes (ver
 * AppPreferences.pollingIntervalSeconds; 30s es solo el valor inicial): se
 * relee en CADA vuelta del bucle, así que un cambio en Ajustes se aplica a
 * partir de la lectura siguiente sin reiniciar el servicio.
 */
@AndroidEntryPoint
class MonitoringForegroundService : Service() {

    @Inject lateinit var runMonitoringCycleUseCase: RunMonitoringCycleUseCase
    @Inject lateinit var credentialsStore: CredentialsStore
    @Inject lateinit var stateHolder: MonitoringStateHolder
    @Inject lateinit var appPreferences: AppPreferences

    private val serviceScope = CoroutineScope(Dispatchers.IO + Job())
    private var pollingJob: Job? = null
    private var tickerJob: Job? = null
    private var lastReadingAt: Instant? = null

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onCreate() {
        super.onCreate()
        NotificationChannels.ensureCreated(this)
        startForeground(NOTIFICATION_ID, buildPersistentNotification("Iniciando vigilancia…"))
        stateHolder.setServiceRunning(true)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        if (pollingJob?.isActive != true) {
            startPollingLoop()
            startNotificationTicker()
        }
        return START_STICKY
    }

    private fun startPollingLoop() {
        pollingJob = serviceScope.launch {
            while (true) {
                runCycle()
                val intervalSeconds = appPreferences.pollingIntervalSeconds.first()
                delay(intervalSeconds * 1000L)
            }
        }
    }

    private fun startNotificationTicker() {
        tickerJob = serviceScope.launch {
            while (true) {
                delay(TICKER_INTERVAL_MILLIS)
                if (stateHolder.consecutiveFailures.value < MAX_CONSECUTIVE_FAILURES_BEFORE_WARNING) {
                    val secondsSinceLastReading = lastReadingAt?.let {
                        Duration.between(it, TrustedClock.now()).seconds
                    }
                    val text = if (secondsSinceLastReading != null) {
                        "Vigilando el inversor · última lectura hace $secondsSinceLastReading s"
                    } else {
                        "Vigilando el inversor · esperando primera lectura…"
                    }
                    updatePersistentNotification(text)
                }
            }
        }
    }

    private suspend fun runCycle() {
        if (!credentialsStore.hasFsolarCredentials()) {
            stateHolder.reportFailure("Faltan credenciales de FSolar")
            updatePersistentNotification("Sin credenciales de FSolar configuradas")
            return
        }

        try {
            runMonitoringCycleUseCase.run()
            lastReadingAt = TrustedClock.now()
            updatePersistentNotification("Vigilando el inversor · última lectura hace 0 s")
        } catch (e: DeviceAccessRevokedException) {
            // No es una falla de conexión real — no debe sumar al contador
            // de fallos consecutivos ni disparar el aviso de "sin conexión".
            // RootViewModel ya reacciona al cambio de clientApprovalConfirmed
            // (escrito dentro del propio ciclo) y saca al usuario a la
            // pantalla de código; aquí solo se refleja en la notificación.
            updatePersistentNotification("Acceso revocado por el dispositivo principal")
        } catch (e: Exception) {
            stateHolder.reportFailure(describeMonitoringError(e))
            val failures = stateHolder.consecutiveFailures.value
            if (failures >= MAX_CONSECUTIVE_FAILURES_BEFORE_WARNING) {
                val minutesSinceLastReading = lastReadingAt?.let {
                    Duration.between(it, TrustedClock.now()).toMinutes()
                } ?: 0
                updatePersistentNotification("Sin conexión con Felicity desde hace $minutesSinceLastReading min")
            }
        }
    }

    private fun buildPersistentNotification(text: String): Notification {
        val openAppIntent = Intent(this, MainActivity::class.java)
        val pendingIntent = PendingIntent.getActivity(
            this, 0, openAppIntent,
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT
        )

        return NotificationCompat.Builder(this, NotificationChannels.SERVICE_CHANNEL_ID)
            .setSmallIcon(android.R.drawable.ic_menu_view)
            .setContentTitle("Felicity Watch")
            .setContentText(text)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setContentIntent(pendingIntent)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .build()
    }

    private fun updatePersistentNotification(text: String) {
        val manager = getSystemService(NOTIFICATION_SERVICE) as? android.app.NotificationManager ?: return
        manager.notify(NOTIFICATION_ID, buildPersistentNotification(text))
    }

    override fun onDestroy() {
        pollingJob?.cancel()
        tickerJob?.cancel()
        serviceScope.cancel()
        stateHolder.setServiceRunning(false)
        super.onDestroy()
    }

    companion object {
        const val NOTIFICATION_ID = 1001
        const val TICKER_INTERVAL_MILLIS = 5_000L
        const val MAX_CONSECUTIVE_FAILURES_BEFORE_WARNING = 5
    }
}
