package com.ioniq.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.bluelink.*
import kotlinx.coroutines.delay

@Composable
fun TelemetrySourceBanner(
    source: TelemetrySource,
    updatedEpochMs: Long?,
    isSyncing: Boolean,
    canSyncRemote: Boolean,
    onSyncCached: () -> Unit,
    onConnectObd: () -> Unit
) {
    val accent = when (source) {
        TelemetrySource.OBD_LIVE -> ChipGood
        TelemetrySource.HOME_ASSISTANT, TelemetrySource.BLUELINK_CLOUD -> ChipAccent
        TelemetrySource.LOCAL_CACHE -> ChipWarn
        TelemetrySource.NONE -> ChipLabel
    }
    val ageText = remember(updatedEpochMs, source) {
        if (source == TelemetrySource.OBD_LIVE) "Real-time 2s CAN"
        else if (updatedEpochMs == null || updatedEpochMs <= 0L) "No snapshot yet"
        else {
            val mins = ((System.currentTimeMillis() - updatedEpochMs).coerceAtLeast(0L) / 60_000L)
            when {
                mins < 1L -> "Updated just now"
                mins < 60L -> "Updated ${mins}m ago"
                else -> "Updated ${mins / 60L}h ${mins % 60L}m ago"
            }
        }
    }

    IoniqCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderColor = accent.copy(alpha = 0.35f),
        cornerSize = 24.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = source.badgeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
                Text(
                    text = ageText,
                    style = MaterialTheme.typography.bodySmall,
                    color = ChipLabel
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (source != TelemetrySource.OBD_LIVE && canSyncRemote) {
                    FilledTonalIconButton(
                        onClick = onSyncCached,
                        enabled = !isSyncing
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Sync cached status")
                        }
                    }
                }
                if (source != TelemetrySource.OBD_LIVE) {
                    AssistChip(
                        onClick = onConnectObd,
                        label = { Text("Connect OBD") },
                        leadingIcon = {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun RemoteControlsCard(
    snapshot: RemoteVehicleSnapshot?,
    commandStatus: RemoteCommandStatus,
    isSyncing: Boolean,
    evaluateWakeGuard: () -> WakeCooldownGuard.Decision,
    onCommand: (RemoteCommand) -> Unit,
    onForceWake: () -> Unit
) {
    var unlocked by remember { mutableStateOf(false) }
    var remainingUnlockSec by remember { mutableIntStateOf(0) }
    var targetTempC by remember { mutableFloatStateOf(21.0f) }
    var defrost by remember { mutableStateOf(false) }
    var wakeDecision by remember { mutableStateOf(evaluateWakeGuard()) }

    // Auto-relock after 60 seconds and tick wake cooldown every second
    LaunchedEffect(unlocked, commandStatus.timestampMs, isSyncing) {
        if (unlocked) remainingUnlockSec = 60
        while (true) {
            wakeDecision = evaluateWakeGuard()
            if (unlocked) {
                delay(1000L)
                remainingUnlockSec -= 1
                if (remainingUnlockSec <= 0) unlocked = false
            } else {
                delay(5000L)
            }
        }
    }

    val busy = commandStatus.inFlight != null || isSyncing
    val controlsEnabled = unlocked && !busy

    IoniqCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                SectionHeader("REMOTE CONTROLS")
                Text(
                    text = if (unlocked) "Unlocked · auto-locks in ${remainingUnlockSec}s"
                    else "Guarded — unlock switch to send vehicle commands",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unlocked) ChipWarn else ChipLabel
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (unlocked) Icons.Default.LockOpen else Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (unlocked) ChipWarn else ChipLabel,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Switch(checked = unlocked, onCheckedChange = { unlocked = it })
            }
        }

        Spacer(Modifier.height(14.dp))

        // Lock / Unlock
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val lockBadge = when (snapshot?.isLocked) {
                true -> "LOCKED"
                false -> "UNLOCKED"
                null -> "DOORS"
            }
            Text(
                text = lockBadge,
                style = MaterialTheme.typography.labelMedium,
                color = when (snapshot?.isLocked) {
                    true -> ChipGood
                    false -> ChipWarn
                    null -> ChipLabel
                },
                modifier = Modifier.width(84.dp)
            )
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.Lock) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Lock")
            }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.Unlock) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Unlock")
            }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // Climate
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { targetTempC = (targetTempC - 0.5f).coerceAtLeast(17.0f) },
                    enabled = controlsEnabled
                ) { Icon(Icons.Default.Remove, contentDescription = "Decrease temp") }
                Text(
                    text = "%.1f°C".format(targetTempC),
                    style = MaterialTheme.typography.titleMedium,
                    color = ChipValue,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = { targetTempC = (targetTempC + 0.5f).coerceAtMost(27.0f) },
                    enabled = controlsEnabled
                ) { Icon(Icons.Default.Add, contentDescription = "Increase temp") }
            }
            FilterChip(
                selected = defrost,
                onClick = { defrost = !defrost },
                enabled = controlsEnabled,
                label = { Text("Defrost") }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.StartClimate(targetTempC, defrost)) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Start Climate") }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.StopClimate) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Stop Climate") }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // Charging
        val limitsLabel = buildList {
            if (snapshot?.isPluggedIn == true) add("Plugged In")
            snapshot?.acChargeLimitPct?.let { add("AC $it%") }
            snapshot?.dcChargeLimitPct?.let { add("DC $it%") }
        }.joinToString(" · ")
        if (limitsLabel.isNotEmpty()) {
            Text(limitsLabel, style = MaterialTheme.typography.labelSmall, color = ChipLabel)
            Spacer(Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.StartCharge) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Start Charge") }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.StopCharge) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Stop Charge") }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // 12V-Guarded Force Wake
        val wakeLabel = when (val d = wakeDecision) {
            WakeCooldownGuard.Decision.Allowed -> "Wake Car & Force Refresh (12V)"
            is WakeCooldownGuard.Decision.CooldownActive ->
                "Wake Cooldown (%02d:%02d)".format(d.remainingSeconds / 60, d.remainingSeconds % 60)
            is WakeCooldownGuard.Decision.LowAuxBattery -> d.reason
        }
        OutlinedButton(
            onClick = onForceWake,
            enabled = controlsEnabled && wakeDecision is WakeCooldownGuard.Decision.Allowed,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(wakeLabel)
        }

        if (commandStatus.inFlight != null || !commandStatus.lastMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            val statusText = commandStatus.inFlight?.let { "Sending ${it.label}…" }
                ?: commandStatus.lastMessage.orEmpty()
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = if (commandStatus.isError) ChipBad else ChipAccent
            )
        }
    }
}