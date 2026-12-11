package com.ioniq.auto

import android.os.Bundle
import android.os.Process
import android.support.v4.media.MediaBrowserCompat
import android.support.v4.media.MediaDescriptionCompat
import android.support.v4.media.session.MediaSessionCompat
import androidx.media.MediaBrowserServiceCompat
import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.flow.combine
import kotlinx.coroutines.launch
import timber.log.Timber

/**
 * Android Auto MediaBrowserService
 *
 * Exposes live IONIQ 5 telemetry from [VehicleRepository] as browsable items
 * on Android Auto / Automotive OS head units and pushes updates via
 * [notifyChildrenChanged] whenever new snapshots arrive.
 */
internal object AutomotiveContentFormatter {
    const val ROOT_ID = "__ioniq_root"
    const val MEDIA_ID_DASHBOARD = "dashboard"
    const val MEDIA_ID_CHARGING = "charging"

    private const val MEDIA_ID_BATTERY = "battery"
    private const val MEDIA_ID_DRIVE = "drive"
    private const val MEDIA_ID_TEMPERATURE = "temperature"
    private const val MEDIA_ID_SESSION = "session"
    private const val MEDIA_ID_CELLS = "cells"
    private const val MEDIA_ID_AUX_TPMS = "aux_tpms"
    private const val SYSTEM_UID = 1000

    private val ALLOWED_CALLER_PACKAGES = setOf(
        "com.google.android.projection.gearhead", // Android Auto
        "com.google.android.carassistant",
        "com.android.car.media",                  // Android Automotive OS
        "com.android.car.carlauncher",
        "com.android.systemui"
    )

    internal data class AutoEntry(val id: String, val title: String, val subtitle: String)

    fun isCallerAllowed(
        clientPackageName: String,
        clientUid: Int,
        ownPackageName: String,
        ownUid: Int
    ): Boolean =
        clientUid == ownUid ||
            clientUid == SYSTEM_UID ||
            clientPackageName == ownPackageName ||
            clientPackageName in ALLOWED_CALLER_PACKAGES

    fun buildDashboardEntries(
        telemetry: VehicleTelemetry?,
        state: ObdTransport.ConnectionState
    ): List<AutoEntry> {
        if (telemetry == null) {
            val statusLabel = when (state) {
                ObdTransport.ConnectionState.CONNECTED -> "Waiting for first BMS reading…"
                ObdTransport.ConnectionState.CONNECTING -> "Connecting to OBD-II adapter…"
                else -> "OBD-II adapter disconnected"
            }
            return listOf(AutoEntry(MEDIA_ID_BATTERY, "Battery & Pack", statusLabel))
        }

        val batteryParts = buildList {
            telemetry.soc?.let { add("SOC %.1f%%".format(it)) }
            telemetry.bmsSoc?.let { add("BMS %.1f%%".format(it)) }
            telemetry.batteryVoltage?.let { add("%.1f V".format(it)) }
            telemetry.soh?.let { add("SOH %.1f%%".format(it)) }
        }
        val driveParts = buildList {
            telemetry.chargePower?.let { add("%.1f kW".format(it)) }
            telemetry.clusterRange?.let { add("Range %d km".format(it)) }
            val gear = when (telemetry.vcuGear) {
                0 -> "P"; 1 -> "R"; 2 -> "N"; 3 -> "D"; else -> null
            }
            gear?.let { add("Gear $it") }
        }
        val tempParts = buildList {
            if (telemetry.batteryTempMin != null && telemetry.batteryTempMax != null) {
                add("Pack %.0f–%.0f°C".format(telemetry.batteryTempMin, telemetry.batteryTempMax))
            } else {
                telemetry.batteryTempMax?.let { add("Pack %.0f°C".format(it)) }
            }
            telemetry.hvacCabinTemp?.let { add("Cabin %.1f°C".format(it)) }
            telemetry.motorStatorTemp?.let { add("Motor %.0f°C".format(it)) }
        }
        val auxTpmsParts = buildList {
            telemetry.auxBatteryVoltage?.let { add("12V %.2f V".format(it)) }
            if (telemetry.tpmsFlPsi != null && telemetry.tpmsFrPsi != null &&
                telemetry.tpmsRlPsi != null && telemetry.tpmsRrPsi != null
            ) {
                add(
                    "PSI %.0f/%.0f/%.0f/%.0f".format(
                        telemetry.tpmsFlPsi, telemetry.tpmsFrPsi,
                        telemetry.tpmsRlPsi, telemetry.tpmsRrPsi
                    )
                )
            }
        }

        return buildList {
            add(
                AutoEntry(
                    MEDIA_ID_BATTERY,
                    "Battery & Health",
                    batteryParts.ifEmpty { listOf("No pack data") }.joinToString(" · ")
                )
            )
            if (driveParts.isNotEmpty()) {
                add(AutoEntry(MEDIA_ID_DRIVE, "Power & Range", driveParts.joinToString(" · ")))
            }
            add(
                AutoEntry(
                    MEDIA_ID_TEMPERATURE,
                    "Temperatures",
                    tempParts.ifEmpty { listOf("No thermal data") }.joinToString(" · ")
                )
            )
            if (auxTpmsParts.isNotEmpty()) {
                add(AutoEntry(MEDIA_ID_AUX_TPMS, "12V & Tires", auxTpmsParts.joinToString(" · ")))
            }
        }
    }

    fun buildChargingEntries(telemetry: VehicleTelemetry?): List<AutoEntry> {
        if (telemetry == null) {
            return listOf(AutoEntry(MEDIA_ID_SESSION, "Charging Status", "Waiting for telemetry…"))
        }

        val stateLabel = when (telemetry.chargingState) {
            ChargingState.CHARGING_DC -> "DC Fast Charge"
            ChargingState.CHARGING_AC -> "AC Charging"
            ChargingState.CHARGING_COMPLETE -> "Charge Complete"
            ChargingState.NOT_CHARGING -> "Not Charging"
        }
        val sessionParts = buildList {
            add(stateLabel)
            telemetry.chargePower?.let { if (it > 0.1f) add("%.1f kW".format(it)) }
            telemetry.chargeTimeRemainingMin?.let { add("${it}m left") }
            telemetry.evseSessionEnergyKwh?.let { add("%.1f kWh added".format(it)) }
        }

        val cellParts = buildList {
            val min = telemetry.cellVoltageMin
            val max = telemetry.cellVoltageMax
            if (min != null && max != null) {
                add("%d–%d mV (Δ %d mV)".format(min, max, max - min))
            }
            telemetry.isolationResistanceKohm?.let { add("Iso %,d kΩ".format(it)) }
        }

        return listOf(
            AutoEntry(MEDIA_ID_SESSION, "Charging Session", sessionParts.joinToString(" · ")),
            AutoEntry(
                MEDIA_ID_CELLS,
                "Cell Balance & Isolation",
                cellParts.ifEmpty { listOf("Waiting for BMS cell scan") }.joinToString(" · ")
            )
        )
    }
}

class AutomotiveService : MediaBrowserServiceCompat() {

    companion object {
        const val ROOT_ID = AutomotiveContentFormatter.ROOT_ID
        const val MEDIA_ID_DASHBOARD = AutomotiveContentFormatter.MEDIA_ID_DASHBOARD
        const val MEDIA_ID_CHARGING = AutomotiveContentFormatter.MEDIA_ID_CHARGING
    }

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)
    private lateinit var repo: VehicleRepository
    private var mediaSession: MediaSessionCompat? = null

    override fun onCreate() {
        super.onCreate()
        repo = VehicleRepository.getInstance(this)
        mediaSession = MediaSessionCompat(this, "IoniqAutomotiveService").apply {
            isActive = true
        }
        sessionToken = mediaSession?.sessionToken

        serviceScope.launch {
            combine(repo.vehicleState, repo.connectionState) { t, s ->
                (t?.timestamp ?: -1L) to s
            }.collect {
                notifyChildrenChanged(ROOT_ID)
                notifyChildrenChanged(MEDIA_ID_DASHBOARD)
                notifyChildrenChanged(MEDIA_ID_CHARGING)
            }
        }
        Timber.d("AutomotiveService created and observing live VehicleRepository")
    }

    override fun onGetRoot(
        clientPackageName: String,
        clientUid: Int,
        rootHints: Bundle?
    ): BrowserRoot? {
        if (!AutomotiveContentFormatter.isCallerAllowed(clientPackageName, clientUid, packageName, Process.myUid())) {
            Timber.w("Rejected MediaBrowser caller: pkg=$clientPackageName uid=$clientUid")
            return null
        }
        return BrowserRoot(ROOT_ID, null)
    }

    override fun onLoadChildren(
        parentId: String,
        result: Result<MutableList<MediaBrowserCompat.MediaItem>>
    ) {
        val telemetry = repo.vehicleState.value
        val connState = repo.connectionState.value
        val items = when (parentId) {
            ROOT_ID -> {
                val dashSub = telemetry?.soc?.let { "SOC %.0f%%".format(it) } ?: connState.name
                val chargeSub = telemetry?.chargingState?.name?.replace('_', ' ') ?: "Status"
                listOf(
                    buildBrowsableChild(MEDIA_ID_DASHBOARD, "Live Dashboard", dashSub),
                    buildBrowsableChild(MEDIA_ID_CHARGING, "Charging & Cells", chargeSub)
                )
            }
            MEDIA_ID_DASHBOARD ->
                AutomotiveContentFormatter.buildDashboardEntries(telemetry, connState).map {
                    buildPlayableChild(it.id, it.title, it.subtitle)
                }
            MEDIA_ID_CHARGING ->
                AutomotiveContentFormatter.buildChargingEntries(telemetry).map {
                    buildPlayableChild(it.id, it.title, it.subtitle)
                }
            else -> emptyList()
        }
        result.sendResult(items.toMutableList())
    }

    private fun buildBrowsableChild(id: String, title: String, subtitle: String):
        MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build()
        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_BROWSABLE
        )
    }

    private fun buildPlayableChild(id: String, title: String, subtitle: String):
        MediaBrowserCompat.MediaItem {
        val description = MediaDescriptionCompat.Builder()
            .setMediaId(id)
            .setTitle(title)
            .setSubtitle(subtitle)
            .build()
        return MediaBrowserCompat.MediaItem(
            description,
            MediaBrowserCompat.MediaItem.FLAG_PLAYABLE
        )
    }

    override fun onDestroy() {
        serviceScope.cancel()
        mediaSession?.release()
        mediaSession = null
        super.onDestroy()
    }
}
