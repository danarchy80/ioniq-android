package com.ioniq.service

import android.app.*
import android.content.Intent
import android.content.pm.ServiceInfo
import android.os.Build
import android.os.IBinder
import androidx.core.app.NotificationCompat
import com.ioniq.R
import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.ui.MainActivity
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import timber.log.Timber

/**
 * Foreground Service that keeps the telemetry pipeline alive when the app is
 * backgrounded.
 *
 * Uses a single deduplicated state collector ([monitorJob]) across repeated
 * [onStartCommand] deliveries, surfaces live SOC / kW / sleep status in the
 * ongoing notification, and stays alive across auto-reconnect backoffs instead
 * of stopping prematurely on transient link drops.
 */
class VehicleMonitorService : Service() {

    companion object {
        private const val NOTIFICATION_ID = 1001
        private const val CHANNEL_ID = "vehicle_monitor_channel"

        const val ACTION_DISCONNECT = "com.ioniq.action.DISCONNECT"
        const val ACTION_RECONNECT  = "com.ioniq.action.RECONNECT"

        internal fun formatNotificationText(
            state: ObdTransport.ConnectionState,
            isReconnecting: Boolean,
            reconnectAttempt: Int,
            pollStatus: VehicleRepository.PollStatus,
            telemetry: VehicleTelemetry?
        ): String = when {
            isReconnecting ->
                "Reconnecting ($reconnectAttempt/${ObdTransport.MAX_RECONNECT_ATTEMPTS})…"
            state == ObdTransport.ConnectionState.CONNECTED -> {
                when (pollStatus) {
                    VehicleRepository.PollStatus.VEHICLE_OFF ->
                        buildString {
                            append("Vehicle asleep")
                            telemetry?.soc?.let { append(" · Last %.0f%% SOC".format(it)) }
                        }
                    VehicleRepository.PollStatus.ECU_UNREACHABLE ->
                        "Adapter connected · Waiting for ECU…"
                    VehicleRepository.PollStatus.POLLING -> {
                        val parts = mutableListOf<String>()
                        telemetry?.soc?.let { parts += "%.0f%% SOC".format(it) }
                        telemetry?.chargePower?.let { kw ->
                            if (kotlin.math.abs(kw) >= 0.2f) parts += "%.1f kW".format(kw)
                        }
                        if (parts.isEmpty()) "Connected — monitoring telemetry"
                        else "Live · ${parts.joinToString(" · ")}"
                    }
                }
            }
            state == ObdTransport.ConnectionState.CONNECTING -> "Connecting to adapter…"
            state == ObdTransport.ConnectionState.DISCONNECTING -> "Disconnecting…"
            else -> "Disconnected"
        }
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private lateinit var repo: VehicleRepository
    private var monitorJob: Job? = null

    override fun onCreate() {
        super.onCreate()
        Timber.i("VehicleMonitorService created")
        createNotificationChannel()
        repo = VehicleRepository.getInstance(this)
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_DISCONNECT -> {
                Timber.i("Service received DISCONNECT action")
                monitorJob?.cancel()
                monitorJob = null
                try { repo.disconnect() } catch (e: Exception) { Timber.e(e, "disconnect() failed") }
                stopForeground(STOP_FOREGROUND_REMOVE)
                stopSelf()
                return START_NOT_STICKY
            }
            ACTION_RECONNECT -> {
                Timber.i("Service received RECONNECT action")
                serviceScope.launch {
                    try { repo.reconnect() } catch (e: Exception) { Timber.e(e, "reconnect() failed") }
                }
            }
        }

        val initialText = formatNotificationText(
            state = repo.connectionState.value,
            isReconnecting = repo.isReconnecting.value,
            reconnectAttempt = repo.reconnectAttempts.value,
            pollStatus = repo.pollStatus.value,
            telemetry = repo.vehicleState.value
        )

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
            startForeground(
                NOTIFICATION_ID,
                buildNotification(initialText),
                ServiceInfo.FOREGROUND_SERVICE_TYPE_CONNECTED_DEVICE
            )
        } else {
            startForeground(NOTIFICATION_ID, buildNotification(initialText))
        }

        ensureStateMonitorStarted()
        return START_STICKY
    }

    private fun ensureStateMonitorStarted() {
        if (monitorJob?.isActive == true) return
        monitorJob = serviceScope.launch {
            var lastNotificationText = ""
            var stopWatcherJob: Job? = null

            combine(
                repo.connectionState,
                repo.isReconnecting,
                repo.reconnectAttempts,
                repo.pollStatus,
                repo.vehicleState
            ) { state, reconnecting, attempt, poll, telemetry ->
                val text = formatNotificationText(state, reconnecting, attempt, poll, telemetry)
                Triple(state, reconnecting, text)
            }.collect { (state, reconnecting, text) ->
                if (text != lastNotificationText) {
                    lastNotificationText = text
                    updateNotification(text)
                }

                val trulyIdle = state == ObdTransport.ConnectionState.DISCONNECTED && !reconnecting
                if (trulyIdle) {
                    if (stopWatcherJob?.isActive != true) {
                        stopWatcherJob = launch {
                            delay(2_500L)
                            if (repo.connectionState.value == ObdTransport.ConnectionState.DISCONNECTED &&
                                !repo.isReconnecting.value
                            ) {
                                Timber.i("Connection idle & auto-reconnect finished — stopping foreground service")
                                stopForeground(STOP_FOREGROUND_REMOVE)
                                stopSelf()
                            }
                        }
                    }
                } else {
                    stopWatcherJob?.cancel()
                    stopWatcherJob = null
                }
            }
        }
    }

    override fun onBind(intent: Intent?): IBinder? = null

    override fun onDestroy() {
        super.onDestroy()
        Timber.i("VehicleMonitorService destroyed")
        monitorJob?.cancel()
        serviceScope.cancel()
    }

    // ---- Notification ----

    private fun createNotificationChannel() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            val channel = NotificationChannel(
                CHANNEL_ID,
                "Vehicle Monitor",
                NotificationManager.IMPORTANCE_LOW
            ).apply {
                description = "Persistent Bluetooth connection to OBD-II adapter"
                setShowBadge(false)
            }
            val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
            nm.createNotificationChannel(channel)
        }
    }

    private fun buildNotification(text: String): Notification {
        val mainIntent = PendingIntent.getActivity(
            this, 0,
            Intent(this, MainActivity::class.java),
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val disconnectIntent = PendingIntent.getService(
            this, 1,
            Intent(this, VehicleMonitorService::class.java).apply { action = ACTION_DISCONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )
        val reconnectIntent = PendingIntent.getService(
            this, 2,
            Intent(this, VehicleMonitorService::class.java).apply { action = ACTION_RECONNECT },
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE
        )

        return NotificationCompat.Builder(this, CHANNEL_ID)
            .setContentTitle("Ioniq EV Monitor")
            .setContentText(text)
            .setSmallIcon(R.drawable.ic_notification)
            .setContentIntent(mainIntent)
            .addAction(R.drawable.ic_notification, "Reconnect", reconnectIntent)
            .addAction(R.drawable.ic_notification, "Disconnect", disconnectIntent)
            .setOngoing(true)
            .setOnlyAlertOnce(true)
            .setPriority(NotificationCompat.PRIORITY_LOW)
            .setCategory(NotificationCompat.CATEGORY_SERVICE)
            .build()
    }

    private fun updateNotification(text: String) {
        val nm = getSystemService(NOTIFICATION_SERVICE) as NotificationManager
        nm.notify(NOTIFICATION_ID, buildNotification(text))
    }
}
