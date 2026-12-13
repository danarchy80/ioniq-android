package com.ioniq.ui.screens

import androidx.compose.foundation.background
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.LinkOff
import androidx.compose.material.icons.filled.Power
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearWavyProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.ble.ObdTransport
import com.ioniq.bluelink.RemoteCommand
import com.ioniq.bluelink.RemoteCommandStatus
import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.bluelink.WakeCooldownGuard
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.ui.theme.JetBrainsMono
import java.text.SimpleDateFormat
import java.util.Date
import java.util.Locale

// ─────────────────── ConnectionStatusCard ───────────────────

@Composable
fun ConnectionStatusCard(
    state: ObdTransport.ConnectionState,
    isReconnecting: Boolean,
    attempts: Int,
    transportName: String? = null,
    canReconnect: Boolean = false,
    onDisconnect: (() -> Unit)? = null,
    onReconnect: (() -> Unit)? = null
) {
    val (pillText, pillColor) = when {
        isReconnecting -> "Reconnecting $attempts/${ObdTransport.MAX_RECONNECT_ATTEMPTS}" to ChipWarn
        else -> when (state) {
            ObdTransport.ConnectionState.CONNECTED -> "Live" to ChipGood
            ObdTransport.ConnectionState.CONNECTING -> "Connecting" to ChipWarn
            ObdTransport.ConnectionState.DISCONNECTING -> "Disconnecting" to ChipWarn
            ObdTransport.ConnectionState.DISCONNECTED -> "Disconnected" to ChipBad
        }
    }
    val canStop = state == ObdTransport.ConnectionState.CONNECTED ||
        state == ObdTransport.ConnectionState.CONNECTING ||
        isReconnecting

    IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 28.dp) {
        Column(Modifier.fillMaxWidth()) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                StatusPill(
                    text = pillText,
                    color = pillColor,
                    pulsing = state == ObdTransport.ConnectionState.CONNECTED && !isReconnecting
                )
                Spacer(Modifier.width(10.dp))
                Column(Modifier.weight(1f)) {
                    Text(
                        when (state) {
                            ObdTransport.ConnectionState.CONNECTED -> "OBD-II BUS STREAM"
                            else -> "ADAPTER LINK"
                        },
                        style = MaterialTheme.typography.labelSmall,
                        color = ChipNeutral,
                        letterSpacing = 1.5.sp
                    )
                    if (!transportName.isNullOrBlank()) {
                        Text(
                            transportName.uppercase(),
                            style = MaterialTheme.typography.labelSmall,
                            color = ChipAccent
                        )
                    }
                }
                if (canStop && onDisconnect != null) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onDisconnect,
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("Disconnect", style = MaterialTheme.typography.labelSmall, color = ChipBad)
                    }
                } else if (state == ObdTransport.ConnectionState.DISCONNECTED && canReconnect && onReconnect != null) {
                    androidx.compose.material3.OutlinedButton(
                        onClick = onReconnect,
                        shapes = ButtonDefaults.shapes(),
                        contentPadding = PaddingValues(horizontal = 14.dp, vertical = 6.dp)
                    ) {
                        Text("Reconnect", style = MaterialTheme.typography.labelSmall, color = ChipAccent)
                    }
                }
            }
            if (isReconnecting) {
                Spacer(Modifier.height(10.dp))
                LinearWavyProgressIndicator(
                    modifier = Modifier.fillMaxWidth(),
                    color = ChipWarn,
                    trackColor = MaterialTheme.colorScheme.outlineVariant
                )
            }
        }
    }
}

// ─────────────────── PollStatus banner ───────────────────

@Composable
fun PollStatusBanner(
    status: VehicleRepository.PollStatus,
    failCount: Int
) {
    if (status == VehicleRepository.PollStatus.POLLING) return
    val accent: Color
    val icon: ImageVector
    val title: String
    val subtitle: String
    when (status) {
        VehicleRepository.PollStatus.POLLING -> return
        VehicleRepository.PollStatus.VEHICLE_OFF -> {
            accent = ChipWarn; icon = Icons.Default.Power
            title = "Vehicle asleep"
            subtitle = "Polling at reduced cadence · failures: $failCount"
        }
        VehicleRepository.PollStatus.ECU_UNREACHABLE -> {
            accent = ChipBad; icon = Icons.Default.LinkOff
            title = "ECU unreachable"
            subtitle = "Retrying — no hard disconnect · failures: $failCount"
        }
    }
    IoniqCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderColor = accent.copy(alpha = 0.4f),
        cornerSize = 28.dp
    ) {
        Row(verticalAlignment = Alignment.CenterVertically) {
            Icon(
                imageVector = icon,
                contentDescription = null,
                modifier = Modifier.size(22.dp),
                tint = accent
            )
            Spacer(Modifier.width(12.dp))
            Column(Modifier.weight(1f)) {
                Text(title, color = ChipValue, style = MaterialTheme.typography.titleSmall, fontWeight = FontWeight.Bold)
                Text(subtitle, color = accent.copy(alpha = 0.9f), style = MaterialTheme.typography.labelSmall)
            }
        }
    }
}

// ─────────────────── TelemetryDashboard ───────────────────

@Composable
fun TelemetryDashboard(
    telemetry: VehicleTelemetry?,
    pollStatus: VehicleRepository.PollStatus = VehicleRepository.PollStatus.POLLING,
    pollFailCount: Int = 0,
    telemetrySource: TelemetrySource = TelemetrySource.OBD_LIVE,
    remoteSnapshot: RemoteVehicleSnapshot? = null,
    canUseRemoteControls: Boolean = false,
    isRemoteSyncing: Boolean = false,
    remoteCommandStatus: RemoteCommandStatus = RemoteCommandStatus(),
    evaluateWakeGuard: () -> WakeCooldownGuard.Decision = { WakeCooldownGuard.Decision.Allowed },
    onSyncCached: () -> Unit = {},
    onForceWake: () -> Unit = {},
    onRemoteCommand: (RemoteCommand) -> Unit = {},
    onConnectObd: () -> Unit = {},
    modifier: Modifier = Modifier
) {
    val updatedEpochMs = remoteSnapshot?.vehicleUpdatedEpochMs ?: telemetry?.timestamp

    if (telemetry == null) {
        if (canUseRemoteControls) {
            LazyColumn(
                modifier = modifier.fillMaxSize(),
                verticalArrangement = Arrangement.spacedBy(14.dp),
                contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp)
            ) {
                item {
                    TelemetrySourceBanner(
                        source = telemetrySource,
                        updatedEpochMs = updatedEpochMs,
                        isSyncing = isRemoteSyncing,
                        canSyncRemote = canUseRemoteControls,
                        onSyncCached = onSyncCached,
                        onConnectObd = onConnectObd
                    )
                }
                if (telemetrySource != TelemetrySource.OBD_LIVE && canUseRemoteControls) {
                    item {
                        RemoteControlsCard(
                            snapshot = remoteSnapshot,
                            commandStatus = remoteCommandStatus,
                            isSyncing = isRemoteSyncing,
                            evaluateWakeGuard = evaluateWakeGuard,
                            onCommand = onRemoteCommand,
                            onForceWake = onForceWake
                        )
                    }
                }
                item {
                    ExpressiveLoadingState(
                        "Waiting for first vehicle reading…",
                        modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp)
                    )
                }
            }
        } else {
            Column(modifier = modifier.fillMaxSize()) {
                if (pollStatus != VehicleRepository.PollStatus.POLLING) {
                    PollStatusBanner(pollStatus, pollFailCount)
                    Spacer(Modifier.height(16.dp))
                }
                ExpressiveLoadingState(
                    "Waiting for first vehicle reading…",
                    modifier = Modifier.weight(1f).fillMaxWidth().padding(vertical = 48.dp)
                )
            }
        }
        return
    }

    LazyColumn(
        modifier = modifier.fillMaxSize(),
        verticalArrangement = Arrangement.spacedBy(14.dp),
        contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp)
    ) {
        item {
            TelemetrySourceBanner(
                source = telemetrySource,
                updatedEpochMs = updatedEpochMs,
                isSyncing = isRemoteSyncing,
                canSyncRemote = canUseRemoteControls,
                onSyncCached = onSyncCached,
                onConnectObd = onConnectObd
            )
        }

        if (telemetrySource == TelemetrySource.OBD_LIVE && pollStatus != VehicleRepository.PollStatus.POLLING) {
            item { PollStatusBanner(pollStatus, pollFailCount) }
        }

        // ── Hero: asymmetric ExpressiveHeroCard ──
        item {
            ExpressiveHeroCard(telemetry = telemetry, source = telemetrySource)
        }

        // ── Remote controls (guarded) ──
        if (telemetrySource != TelemetrySource.OBD_LIVE && canUseRemoteControls) {
            item {
                RemoteControlsCard(
                    snapshot = remoteSnapshot,
                    commandStatus = remoteCommandStatus,
                    isSyncing = isRemoteSyncing,
                    evaluateWakeGuard = evaluateWakeGuard,
                    onCommand = onRemoteCommand,
                    onForceWake = onForceWake
                )
            }
        }

        // ── Real-time vitals grid (2 columns) ──
        item { SectionHeader("Real-Time Vitals") }
        item {
            val v = telemetry.batteryVoltage
            val a = telemetry.batteryCurrent
            val kw = telemetry.chargePower
            Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricTile(
                        label = "Voltage", value = v?.let { "%.1f".format(it) } ?: "—", unit = "V",
                        tint = ChipAccent, modifier = Modifier.weight(1f),
                        fraction = v?.let { (it / 840f).coerceIn(0f, 1f) }
                    )
                    MetricTile(
                        label = "Current", value = a?.let { "%.1f".format(it) } ?: "—", unit = "A",
                        tint = if ((a ?: 0f) >= 0f) ChipAccent else ChipGood, modifier = Modifier.weight(1f),
                        fraction = a?.let { kotlin.math.abs(it) / 250f }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricTile(
                        label = "Power", value = kw?.let { "%.1f".format(it) } ?: "—", unit = "kW",
                        tint = if ((kw ?: 0f) > 0f) ChipGood else ChipNeutral, modifier = Modifier.weight(1f),
                        fraction = kw?.let { kotlin.math.abs(it) / 240f }
                    )
                    MetricTile(
                        label = "Battery", value = telemetry.batteryTempMax?.let { "%.0f".format(it) } ?: "—", unit = "°C",
                        tint = tempColor(telemetry.batteryTempMax), modifier = Modifier.weight(1f),
                        fraction = telemetry.batteryTempMax?.let { (it + 20f) / 80f }
                    )
                }
                Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                    MetricTile(
                        label = "Inlet", value = telemetry.inletTemp?.let { "%.0f".format(it) } ?: "—", unit = "°C",
                        tint = tempColor(telemetry.inletTemp), modifier = Modifier.weight(1f),
                        fraction = telemetry.inletTemp?.let { (it + 20f) / 80f }
                    )
                    MetricTile(
                        label = "Ambient", value = telemetry.ambientTemp?.let { "%.0f".format(it) } ?: "—", unit = "°C",
                        tint = ChipNeutral, modifier = Modifier.weight(1f),
                        fraction = telemetry.ambientTemp?.let { (it + 20f) / 60f }
                    )
                }
            }
        }

        // ── Charging session (UDS E001–E003, while plugged in) ──
        if (telemetry.chargingState == ChargingState.CHARGING_AC ||
            telemetry.chargingState == ChargingState.CHARGING_DC
        ) {
            item {
                val evseKw = telemetry.evseMaxPowerKw
                val bmsKw = if (telemetry.bmsTargetVoltage != null && telemetry.bmsTargetCurrent != null)
                    telemetry.bmsTargetVoltage!! * telemetry.bmsTargetCurrent!! / 1000f else null
                SectionHeader("Charging Session") {
                    when {
                        evseKw != null && bmsKw != null && evseKw < bmsKw * 0.95f ->
                            StatusPill(text = "EVSE-limited", color = ChipWarn)
                        evseKw != null && bmsKw != null ->
                            StatusPill(text = "BMS-limited", color = ChipAccent)
                    }
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SegmentedMetric(index = 0, count = 4, metric = SegMetric(
                        label = "EVSE Max",
                        value = telemetry.evseMaxPowerKw?.let { "%.0f".format(it) } ?: "—",
                        unit = "kW",
                        tint = ChipWarn,
                        fraction = telemetry.evseMaxPowerKw?.let { (it / 350f).coerceIn(0f, 1f) }
                    ))
                    SegmentedMetric(index = 1, count = 4, metric = SegMetric(
                        label = "BMS Target",
                        value = (telemetry.bmsTargetVoltage?.let { v ->
                            telemetry.bmsTargetCurrent?.let { a -> "%.0f".format(v * a / 1000f) }
                        }) ?: "—",
                        unit = "kW",
                        tint = ChipAccent,
                        fraction = telemetry.bmsTargetCurrent?.let { (it / 400f).coerceIn(0f, 1f) }
                    ))
                    SegmentedMetric(index = 2, count = 4, metric = SegMetric(
                        label = "Time Left",
                        value = telemetry.chargeTimeRemainingMin?.let {
                            if (it >= 60) "${it / 60}h %02dm".format(it % 60) else "${it}m"
                        } ?: "—",
                        tint = ChipGood
                    ))
                    SegmentedMetric(index = 3, count = 4, metric = SegMetric(
                        label = "Session Energy",
                        value = telemetry.evseSessionEnergyKwh?.let { "%.1f".format(it) } ?: "—",
                        unit = "kWh",
                        tint = ChipGood,
                        fraction = telemetry.evseSessionEnergyKwh?.let { (it / 100f).coerceIn(0f, 1f) }
                    ))
                    if (telemetry.evseMaxVoltage != null && telemetry.evseMaxCurrent != null) {
                        Text(
                            "EVSE HANDSHAKE ${"%.0f".format(telemetry.evseMaxVoltage)} V · ${"%.0f".format(telemetry.evseMaxCurrent)} A",
                            style = MaterialTheme.typography.labelSmall,
                            color = ChipNeutral,
                            letterSpacing = 1.5.sp
                        )
                    }
                }
            }
        }

        // ── Cell voltages + equilibrium ──
        item {
            val min = telemetry.cellVoltageMin
            val max = telemetry.cellVoltageMax
            val delta = if (min != null && max != null) max - min else null
            SectionHeader("Cell Voltages") {
                if (delta != null) {
                    StatusPill(
                        text = "$delta mV Δ ${if (delta < 50) "Healthy" else if (delta < 100) "Watch" else "Alert"}",
                        color = if (delta < 50) ChipGood else if (delta < 100) ChipWarn else ChipBad
                    )
                }
            }
        }
        item {
            IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 20.dp) {
                Column(Modifier.fillMaxWidth()) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Column {
                            Text("MIN CELL", style = MaterialTheme.typography.labelSmall, color = ChipLabel, letterSpacing = 1.5.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                fmtMv(telemetry.cellVoltageMin),
                                fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                                color = cellColor(telemetry.cellVoltageMin)
                            )
                        }
                        Column(horizontalAlignment = Alignment.End) {
                            Text("MAX CELL", style = MaterialTheme.typography.labelSmall, color = ChipLabel, letterSpacing = 1.5.sp)
                            Spacer(Modifier.height(4.dp))
                            Text(
                                fmtMv(telemetry.cellVoltageMax),
                                fontFamily = JetBrainsMono, fontWeight = FontWeight.Bold, fontSize = 20.sp,
                                color = cellColor(telemetry.cellVoltageMax)
                            )
                        }
                    }
                    Spacer(Modifier.height(14.dp))
                    CellBalanceBar(minMv = telemetry.cellVoltageMin, maxMv = telemetry.cellVoltageMax)
                    Spacer(Modifier.height(6.dp))
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween
                    ) {
                        Text(fmtMv(telemetry.cellVoltageMin), style = MaterialTheme.typography.labelSmall, color = ChipNeutral)
                        Text(fmtMv(telemetry.cellVoltageMax), style = MaterialTheme.typography.labelSmall, color = ChipNeutral)
                    }
                }
            }
        }

        // ── Full cell heatmap (UDS 192-cell block) ──
        val fullCells = telemetry.cellVoltagesCsv
            ?.split(",")?.mapNotNull { it.trim().toIntOrNull() } ?: emptyList()
        if (fullCells.isNotEmpty()) {
            item {
                SectionHeader("Cell Heatmap") {
                    Text(
                        "${fullCells.size} CELLS",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChipNeutral
                    )
                }
            }
            item {
                IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 20.dp) {
                    Column(Modifier.fillMaxWidth()) {
                        CellHeatmap(cells = fullCells)
                    }
                }
            }
        }

        // ── Battery health & capacity (SOH, BMS SOC, Energy, Limits, HV Isolation) ──
        val hasHealthData = telemetry.soh != null ||
            telemetry.usableCapacityKwh != null ||
            telemetry.remainingEnergyKwh != null ||
            telemetry.bmsSoc != null ||
            telemetry.isolationResistanceKohm != null
        if (hasHealthData) {
            item {
                val iso = telemetry.isolationResistanceKohm
                SectionHeader("Battery Health & Capacity") {
                    if (iso != null) {
                        StatusPill(
                            text = if (iso >= 500) "Isolation OK" else if (iso >= 100) "Isolation Watch" else "Isolation Fault",
                            color = if (iso >= 500) ChipGood else if (iso >= 100) ChipWarn else ChipBad
                        )
                    }
                }
            }
            item {
                val soh = telemetry.soh
                val bmsSoc = telemetry.bmsSoc
                val remaining = telemetry.remainingEnergyKwh
                val capacity = telemetry.usableCapacityKwh
                val maxCharge = telemetry.maxChargePowerKw
                val maxDischarge = telemetry.maxDischargePowerKw
                val isolation = telemetry.isolationResistanceKohm
                val bmsTint = socColor(bmsSoc)

                val metrics = mutableListOf<SegMetric>()
                if (soh != null) metrics.add(SegMetric(
                    label = "State of Health",
                    value = "%.1f".format(soh),
                    unit = "%",
                    tint = when {
                        soh >= 90f -> ChipGood
                        soh >= 80f -> ChipWarn
                        else -> ChipBad
                    },
                    fraction = (soh / 100f).coerceIn(0f, 1f)
                ))
                if (bmsSoc != null) metrics.add(SegMetric(
                    label = "BMS Raw SOC",
                    value = "%.1f".format(bmsSoc),
                    unit = "%",
                    tint = bmsTint,
                    fraction = (bmsSoc / 100f).coerceIn(0f, 1f)
                ))
                if (remaining != null) metrics.add(SegMetric(
                    label = "Remaining",
                    value = "%.1f".format(remaining),
                    unit = "kWh",
                    tint = ChipAccent,
                    fraction = (remaining / (capacity ?: 77.4f)).coerceIn(0f, 1f)
                ))
                if (capacity != null) metrics.add(SegMetric(
                    label = "Usable Capacity",
                    value = "%.1f".format(capacity),
                    unit = "kWh",
                    tint = ChipGood,
                    fraction = (capacity / 84f).coerceIn(0f, 1f)
                ))
                if (maxCharge != null) metrics.add(SegMetric(
                    label = "Max Charge Limit",
                    value = "%.0f".format(maxCharge),
                    unit = "kW",
                    tint = ChipGood,
                    fraction = (maxCharge / 260f).coerceIn(0f, 1f)
                ))
                if (maxDischarge != null) metrics.add(SegMetric(
                    label = "Max Discharge",
                    value = "%.0f".format(maxDischarge),
                    unit = "kW",
                    tint = ChipAccent,
                    fraction = (maxDischarge / 300f).coerceIn(0f, 1f)
                ))
                if (isolation != null) metrics.add(SegMetric(
                    label = "HV Isolation Resistance",
                    value = "%,d".format(isolation),
                    unit = "kΩ",
                    tint = if (isolation >= 500) ChipGood else if (isolation >= 100) ChipWarn else ChipBad,
                    fraction = (isolation / 2000f).coerceIn(0f, 1f)
                ))

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    metrics.forEachIndexed { idx, m ->
                        SegmentedMetric(index = idx, count = metrics.size, metric = m)
                    }
                }
            }
        }

        // ── Drive, Motor & Cabin Climate (VCU / Motor / HVAC / Cluster) ──
        val speedKmh = telemetry.vcuSpeed ?: telemetry.clusterDisplaySpeed
        val hasDriveOrThermal = speedKmh != null ||
            telemetry.clusterRange != null ||
            telemetry.odometer != null ||
            telemetry.motorStatorTemp != null ||
            telemetry.motorInverterTemp != null ||
            telemetry.hvacCabinTemp != null
        if (hasDriveOrThermal) {
            item {
                val gearLabel = when (telemetry.vcuGear) {
                    0 -> "GEAR P"
                    1 -> "GEAR R"
                    2 -> "GEAR N"
                    3 -> "GEAR D"
                    else -> null
                }
                SectionHeader("Drive & Thermal") {
                    if (gearLabel != null) {
                        StatusPill(
                            text = if (telemetry.vcuReady == true) "$gearLabel · READY" else gearLabel,
                            color = if (telemetry.vcuReady == true) ChipGood else ChipNeutral
                        )
                    }
                }
            }
            item {
                val range = telemetry.clusterRange
                val odometer = telemetry.odometer
                val stator = telemetry.motorStatorTemp
                val inverter = telemetry.motorInverterTemp
                val cabin = telemetry.hvacCabinTemp

                val metrics = mutableListOf<SegMetric>()
                if (speedKmh != null) metrics.add(SegMetric(
                    label = "Speed",
                    value = "%.0f".format(speedKmh),
                    unit = "km/h",
                    tint = ChipAccent,
                    fraction = (speedKmh / 185f).coerceIn(0f, 1f)
                ))
                if (range != null) metrics.add(SegMetric(
                    label = "Est. Range",
                    value = "$range",
                    unit = "km",
                    tint = ChipGood,
                    fraction = (range / 500f).coerceIn(0f, 1f)
                ))
                if (odometer != null) metrics.add(SegMetric(
                    label = "Odometer",
                    value = "%,.0f".format(odometer),
                    unit = "km",
                    tint = ChipNeutral,
                    fraction = 0.5f
                ))
                if (stator != null) metrics.add(SegMetric(
                    label = "Motor Stator",
                    value = "%.0f".format(stator),
                    unit = "°C",
                    tint = if (stator > 110f) ChipWarn else ChipGood,
                    fraction = ((stator + 20f) / 160f).coerceIn(0f, 1f)
                ))
                if (inverter != null) metrics.add(SegMetric(
                    label = "Inverter",
                    value = "%.0f".format(inverter),
                    unit = "°C",
                    tint = if (inverter > 85f) ChipWarn else ChipGood,
                    fraction = ((inverter + 20f) / 130f).coerceIn(0f, 1f)
                ))
                if (cabin != null) metrics.add(SegMetric(
                    label = "Cabin Temp",
                    value = "%.1f".format(cabin),
                    unit = "°C",
                    tint = ChipAccent,
                    fraction = ((cabin + 10f) / 50f).coerceIn(0f, 1f)
                ))

                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    metrics.forEachIndexed { idx, m ->
                        SegmentedMetric(index = idx, count = metrics.size, metric = m)
                    }
                }
            }
        }

        // ── Body Closures (Doors / Hood / Tailgate) ──
        val hasDoors = telemetry.doorDriverOpen != null ||
            telemetry.doorPassengerOpen != null ||
            telemetry.tailgateOpen != null ||
            telemetry.hoodOpen != null
        if (hasDoors) {
            val openLabels = buildList {
                if (telemetry.doorDriverOpen == true) add("Driver")
                if (telemetry.doorPassengerOpen == true) add("Passenger")
                if (telemetry.doorRearLeftOpen == true) add("Rear L")
                if (telemetry.doorRearRightOpen == true) add("Rear R")
                if (telemetry.tailgateOpen == true) add("Tailgate")
                if (telemetry.hoodOpen == true) add("Hood")
            }
            item {
                SectionHeader("Closures") {
                    StatusPill(
                        text = if (openLabels.isEmpty()) "All Closed" else "${openLabels.size} Open",
                        color = if (openLabels.isEmpty()) ChipGood else ChipWarn
                    )
                }
            }
            if (openLabels.isNotEmpty()) {
                item {
                    IoniqCard(
                        modifier = Modifier.fillMaxWidth(),
                        borderColor = ChipWarn.copy(alpha = 0.4f),
                        cornerSize = 16.dp
                    ) {
                        Text(
                            "OPEN: ${openLabels.joinToString(" · ").uppercase()}",
                            style = MaterialTheme.typography.labelMedium,
                            color = ChipWarn
                        )
                    }
                }
            }
        }

        // ── 12V auxiliary battery ──
        if (telemetry.auxBatteryVoltage != null) {
            item {
                SectionHeader("12V Auxiliary Battery") {
                    if (telemetry.auxBatteryVoltage < 12.2f) StatusPill(text = "Low", color = ChipBad)
                }
            }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricTile(
                            label = "Voltage",
                            value = telemetry.auxBatteryVoltage?.let { "%.2f".format(it) } ?: "—",
                            unit = "V",
                            tint = when {
                                (telemetry.auxBatteryVoltage ?: 99f) < 12.2f -> ChipBad
                                (telemetry.auxBatteryVoltage ?: 99f) < 12.6f -> ChipWarn
                                else -> ChipGood
                            },
                            modifier = Modifier.weight(1f),
                            fraction = telemetry.auxBatteryVoltage?.let { ((it - 11f) / 5f) }
                        )
                        MetricTile(
                            label = "Current",
                            value = telemetry.auxBatteryCurrent?.let { "%.1f".format(it) } ?: "—",
                            unit = "A",
                            tint = if ((telemetry.auxBatteryCurrent ?: 0f) >= 0f) ChipGood else ChipWarn,
                            modifier = Modifier.weight(1f),
                            fraction = telemetry.auxBatteryCurrent?.let { (kotlin.math.abs(it) / 30f) }
                        )
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        MetricTile(
                            label = "Aux SOC",
                            value = telemetry.auxBatterySoc?.let { "%.0f".format(it) } ?: "—",
                            unit = "%",
                            tint = socColor(telemetry.auxBatterySoc),
                            modifier = Modifier.weight(1f),
                            fraction = telemetry.auxBatterySoc?.let { (it / 100f) }
                        )
                        MetricTile(
                            label = "Aux Temp",
                            value = telemetry.auxBatteryTemp?.let { "%.0f".format(it) } ?: "—",
                            unit = "°C",
                            tint = tempColor(telemetry.auxBatteryTemp),
                            modifier = Modifier.weight(1f),
                            fraction = telemetry.auxBatteryTemp?.let { ((it + 20f) / 80f) }
                        )
                    }
                }
            }
        }

        // ── TPMS ──
        val hasAnyTpms = telemetry.tpmsFlPsi != null ||
            telemetry.tpmsFrPsi != null ||
            telemetry.tpmsRlPsi != null ||
            telemetry.tpmsRrPsi != null
        if (hasAnyTpms) {
            item { SectionHeader("Tires") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        TireTile("FL", telemetry.tpmsFlPsi, telemetry.tpmsFlTemp, Modifier.weight(1f))
                        TireTile("FR", telemetry.tpmsFrPsi, telemetry.tpmsFrTemp, Modifier.weight(1f))
                    }
                    Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
                        TireTile("RL", telemetry.tpmsRlPsi, telemetry.tpmsRlTemp, Modifier.weight(1f))
                        TireTile("RR", telemetry.tpmsRrPsi, telemetry.tpmsRrTemp, Modifier.weight(1f))
                    }
                }
            }
        }

        // ── Lifetime charging stats (UDS 0111) ──
        if (telemetry.acChargeCount != null || telemetry.dcChargeCount != null) {
            item { SectionHeader("Lifetime Charging") }
            item {
                Column(verticalArrangement = Arrangement.spacedBy(3.dp)) {
                    SegmentedMetric(index = 0, count = 4, metric = SegMetric(
                        label = "AC Sessions",
                        value = telemetry.acChargeCount?.toString() ?: "—",
                        tint = ChipAccent
                    ))
                    SegmentedMetric(index = 1, count = 4, metric = SegMetric(
                        label = "AC Energy",
                        value = telemetry.acChargeEnergyKwh?.let { "%,d".format(it) } ?: "—",
                        unit = "kWh",
                        tint = ChipAccent
                    ))
                    SegmentedMetric(index = 2, count = 4, metric = SegMetric(
                        label = "DC Sessions",
                        value = telemetry.dcChargeCount?.toString() ?: "—",
                        tint = ChipWarn
                    ))
                    SegmentedMetric(index = 3, count = 4, metric = SegMetric(
                        label = "DC Energy",
                        value = telemetry.dcChargeEnergyKwh?.let { "%,d".format(it) } ?: "—",
                        unit = "kWh",
                        tint = ChipWarn
                    ))
                }
            }
        }

        // ── Cumulative energy ──
        item { SectionHeader("Cumulative Energy") }
        item {
            val charged = telemetry.cumulativeEnergyCharged
            val discharged = telemetry.cumulativeEnergyDischarged
            val scale = maxOf(charged ?: 0f, discharged ?: 0f, 1f)
            IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 20.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    verticalArrangement = Arrangement.spacedBy(16.dp)
                ) {
                    EnergyRow(
                        label = "Charged",
                        value = fmtKwh(charged),
                        tint = ChipGood,
                        fraction = (charged ?: 0f) / scale
                    )
                    EnergyRow(
                        label = "Discharged",
                        value = fmtKwh(discharged),
                        tint = ChipWarn,
                        fraction = (discharged ?: 0f) / scale
                    )
                }
            }
        }
    }
}

// ─────────────────── Segmented telemetry metric ───────────────────

private data class SegMetric(
    val label: String,
    val value: String,
    val unit: String = "",
    val tint: Color,
    val fraction: Float? = null
)

@Composable
private fun SegmentedMetric(
    index: Int,
    count: Int,
    metric: SegMetric
) {
    val trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
    val fill = (metric.fraction ?: 0.35f).coerceIn(0.02f, 1f)
    SegmentedCardItem(
        index = index,
        count = count,
        contentPadding = PaddingValues(14.dp)
    ) {
        Column {
            Text(
                metric.label.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = ChipLabel,
                letterSpacing = 1.5.sp
            )
            Spacer(Modifier.height(6.dp))
            Row(verticalAlignment = Alignment.Bottom) {
                Text(
                    metric.value,
                    fontFamily = JetBrainsMono,
                    fontWeight = FontWeight.Bold,
                    fontSize = 20.sp,
                    color = ChipValue
                )
                if (metric.unit.isNotEmpty()) {
                    Spacer(Modifier.width(4.dp))
                    Text(
                        metric.unit,
                        style = MaterialTheme.typography.labelSmall,
                        color = ChipNeutral,
                        modifier = Modifier.padding(bottom = 2.dp)
                    )
                }
            }
            Spacer(Modifier.height(10.dp))
            Box(
                Modifier
                    .fillMaxWidth()
                    .height(3.dp)
                    .clip(CircleShape)
                    .background(trackColor)
            ) {
                Box(
                    Modifier
                        .fillMaxWidth(fill)
                        .height(3.dp)
                        .clip(CircleShape)
                        .background(metric.tint)
                )
            }
        }
    }
}

// ─────────────────── Expressive Hero card ───────────────────

@Composable
private fun ExpressiveHeroCard(telemetry: VehicleTelemetry, source: TelemetrySource) {
    val charging = telemetry.chargingState == ChargingState.CHARGING_AC ||
        telemetry.chargingState == ChargingState.CHARGING_DC
    val socCol = socColor(telemetry.soc)
    val (chipLabel, chipColor, chipIcon) = chargingChip(telemetry.chargingState)
    val containerColor = if (charging) {
        MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)
    } else {
        MaterialTheme.colorScheme.surfaceContainerHigh
    }
    val socProgress = ((telemetry.soc ?: 0f) / 100f).coerceIn(0f, 1f)

    IoniqCard(
        modifier = Modifier.fillMaxWidth(),
        cornerSize = 32.dp,
        containerColor = containerColor,
        borderColor = socCol.copy(alpha = 0.45f),
        contentPadding = PaddingValues(22.dp)
    ) {
        Column(Modifier.fillMaxWidth()) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Column(Modifier.weight(1f)) {
                    StatusPill(text = chipLabel, color = chipColor, icon = chipIcon)
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "${telemetry.soc?.toInt() ?: "—"}%",
                        style = MaterialTheme.typography.displayLarge,
                        color = socCol
                    )
                    Spacer(Modifier.height(4.dp))
                    val chargePower = telemetry.chargePower
                    val range = telemetry.clusterRange?.let { "$it km range" } ?: "Range —"
                    val power = if (chargePower != null && chargePower != 0f) {
                        " · ${"%.1f kW".format(chargePower)}"
                    } else ""
                    Text(
                        range + power,
                        style = MaterialTheme.typography.titleMedium,
                        color = ChipValue
                    )
                }
                SocRing(
                    soc = telemetry.soc,
                    ringColor = socCol,
                    size = 126,
                    showCenterLabel = false,
                    centerContent = {
                        ExpressiveShapeBadge(
                            icon = chipIcon,
                            tint = socCol,
                            badgeShape = when {
                                charging -> ExpressiveBadgeShape.SOFT_BURST
                                telemetry.vcuReady == true -> ExpressiveBadgeShape.COOKIE_9
                                else -> ExpressiveBadgeShape.SUNNY
                            },
                            size = 54.dp
                        )
                    }
                )
            }
            Spacer(Modifier.height(18.dp))
            if (charging) {
                LinearWavyProgressIndicator(
                    progress = { socProgress },
                    modifier = Modifier.fillMaxWidth(),
                    color = ChipGood,
                    trackColor = MaterialTheme.colorScheme.surfaceContainerHighest
                )
                val remainingMin = telemetry.chargeTimeRemainingMin
                if (remainingMin != null) {
                    Spacer(Modifier.height(6.dp))
                    Text(
                        "Remaining ~${if (remainingMin >= 60) "${remainingMin / 60}h %02dm".format(remainingMin % 60) else "${remainingMin}m"}",
                        style = MaterialTheme.typography.labelSmall,
                        color = ChipNeutral
                    )
                }
            } else {
                EnergyRow(
                    label = "Pack Charge",
                    value = telemetry.remainingEnergyKwh?.let { "%.1f kWh".format(it) }
                        ?: "Updated ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(telemetry.timestamp))}",
                    tint = socCol,
                    fraction = socProgress
                )
            }
        }
    }
}
