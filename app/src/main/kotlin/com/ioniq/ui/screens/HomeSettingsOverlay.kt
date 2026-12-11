package com.ioniq.ui.screens

import android.bluetooth.BluetoothManager
import android.content.Intent
import android.provider.Settings
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.Email
import androidx.compose.material.icons.filled.Visibility
import androidx.compose.material.icons.filled.VisibilityOff
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.text.input.VisualTransformation
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.BuildConfig
import com.ioniq.diag.LogBuffer
import com.ioniq.diag.SupportEmailSender
import com.ioniq.ha.HomeAssistantClient.HaState
import com.ioniq.ui.VehicleViewModel
import com.ioniq.ui.theme.IoniqBg
import com.ioniq.ui.theme.IoniqSurfaceLowest

// ─────────────────── Unified Settings Screen ───────────────────

@Composable
fun SettingsOverlay(
    viewModel: VehicleViewModel,
    onDismiss: () -> Unit
) {
    val context = LocalContext.current
    val logVersion by LogBuffer.version.collectAsState()
    val logLines = remember(logVersion) { LogBuffer.drain() }

    val vehicleState by viewModel.vehicleState.collectAsState()
    val transportName by viewModel.connectedTransportName.collectAsState()
    val haState by viewModel.haState.collectAsState()
    val savedHaUrl by viewModel.haConfiguredUrl.collectAsState()

    var haUrlInput by remember(savedHaUrl) { mutableStateOf(savedHaUrl ?: "") }
    var haTokenInput by remember { mutableStateOf("") }
    var showToken by remember { mutableStateOf(false) }
    // Destructive credential removal is guarded (locked) by default.
    var unlockHaRemoval by remember { mutableStateOf(false) }

    Surface(
        modifier = Modifier.fillMaxSize(),
        color = IoniqBg,
        contentColor = MaterialTheme.colorScheme.onSurface
    ) {
        LazyColumn(
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 20.dp),
            contentPadding = PaddingValues(vertical = 16.dp),
            verticalArrangement = Arrangement.spacedBy(14.dp)
        ) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically
                ) {
                    Text(
                        "Settings",
                        style = MaterialTheme.typography.headlineMedium,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                    IconButton(onClick = onDismiss) {
                        Icon(
                            Icons.Default.Close,
                            contentDescription = "Close",
                            tint = MaterialTheme.colorScheme.onSurface
                        )
                    }
                }
            }

            // ── Device & App Summary Card ──
            item {
                IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 24.dp) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(6.dp)
                    ) {
                        StatRow("Device", "${android.os.Build.MANUFACTURER} ${android.os.Build.MODEL}")
                        StatRow("Android", "${android.os.Build.VERSION.RELEASE} (API ${android.os.Build.VERSION.SDK_INT})")
                        val pkgInfo = remember {
                            runCatching { context.packageManager.getPackageInfo(context.packageName, 0) }.getOrNull()
                        }
                        StatRow(
                            "App",
                            "${pkgInfo?.versionName ?: "unknown"} (${pkgInfo?.longVersionCode ?: BuildConfig.VERSION_CODE})"
                        )
                        val btEnabled = runCatching {
                            (context.getSystemService(BluetoothManager::class.java))?.adapter?.isEnabled == true
                        }.getOrDefault(false)
                        StatRow("Bluetooth", if (btEnabled) "On" else "Off")
                        StatRow("Active Transport", transportName ?: "None")
                        StatRow("Log Buffer", "${logLines.size} lines")
                    }
                }
            }

            // ── Home Assistant Integration Card ──
            item {
                val (haPillLabel, haPillColor) = when {
                    haState == HaState.AUTHENTICATED -> "Authenticated" to ChipGood
                    haState == HaState.CONNECTING -> "Connecting" to ChipWarn
                    haState == HaState.ERROR -> "Error" to ChipBad
                    !savedHaUrl.isNullOrBlank() -> "Disconnected" to ChipWarn
                    else -> "Not Configured" to ChipNeutral
                }
                SectionHeader("Home Assistant") {
                    StatusPill(
                        text = haPillLabel,
                        color = haPillColor,
                        pulsing = haState == HaState.AUTHENTICATED
                    )
                }
            }

            item {
                IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 24.dp) {
                    Column(
                        modifier = Modifier.fillMaxWidth(),
                        verticalArrangement = Arrangement.spacedBy(10.dp)
                    ) {
                        OutlinedTextField(
                            value = haUrlInput,
                            onValueChange = { haUrlInput = it },
                            label = { Text("Server URL (http:// or ws://)") },
                            placeholder = { Text("http://homeassistant.local:8123") },
                            singleLine = true,
                            modifier = Modifier.fillMaxWidth()
                        )

                        OutlinedTextField(
                            value = haTokenInput,
                            onValueChange = { haTokenInput = it },
                            label = {
                                Text(
                                    if (!savedHaUrl.isNullOrBlank()) "Long-Lived Token (leave blank to keep saved)"
                                    else "Long-Lived Access Token"
                                )
                            },
                            singleLine = true,
                            visualTransformation = if (showToken) VisualTransformation.None else PasswordVisualTransformation(),
                            trailingIcon = {
                                IconButton(onClick = { showToken = !showToken }) {
                                    Icon(
                                        imageVector = if (showToken) Icons.Default.VisibilityOff else Icons.Default.Visibility,
                                        contentDescription = if (showToken) "Hide token" else "Show token"
                                    )
                                }
                            },
                            modifier = Modifier.fillMaxWidth()
                        )

                        val canSave = haUrlInput.isNotBlank() &&
                            (haTokenInput.isNotBlank() || !savedHaUrl.isNullOrBlank())

                        Button(
                            onClick = {
                                viewModel.configureHomeAssistant(haUrlInput, haTokenInput)
                                haTokenInput = ""
                                unlockHaRemoval = false
                            },
                            enabled = canSave,
                            modifier = Modifier.fillMaxWidth(),
                            shape = RoundedCornerShape(999.dp),
                            colors = ButtonDefaults.buttonColors(
                                containerColor = ChipAccent,
                                contentColor = IoniqBg
                            )
                        ) {
                            Text("Save & Connect", fontWeight = FontWeight.Bold)
                        }

                        if (!savedHaUrl.isNullOrBlank()) {
                            Row(
                                modifier = Modifier.fillMaxWidth(),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.SpaceBetween
                            ) {
                                Text(
                                    "Unlock credential removal",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = ChipLabel
                                )
                                Switch(
                                    checked = unlockHaRemoval,
                                    onCheckedChange = { unlockHaRemoval = it }
                                )
                            }
                            if (unlockHaRemoval) {
                                OutlinedButton(
                                    onClick = {
                                        viewModel.disconnectHomeAssistant()
                                        haUrlInput = ""
                                        haTokenInput = ""
                                        unlockHaRemoval = false
                                    },
                                    modifier = Modifier.fillMaxWidth(),
                                    shape = RoundedCornerShape(999.dp)
                                ) {
                                    Icon(Icons.Default.Delete, contentDescription = null, tint = ChipBad, modifier = Modifier.size(16.dp))
                                    Spacer(Modifier.width(6.dp))
                                    Text("Remove Saved HA Credentials", color = ChipBad, fontSize = 13.sp)
                                }
                            }
                        }
                    }
                }
            }

            // ── Live Diagnostics Log Panel ──
            item {
                SectionHeader("Recent Logs") {
                    if (logLines.isNotEmpty()) {
                        OutlinedButton(
                            onClick = { LogBuffer.clearMemory() },
                            shape = RoundedCornerShape(999.dp),
                            contentPadding = PaddingValues(horizontal = 12.dp, vertical = 2.dp)
                        ) {
                            Text("Clear View", style = MaterialTheme.typography.labelSmall, color = ChipLabel)
                        }
                    }
                }
            }

            item {
                Surface(
                    color = IoniqSurfaceLowest,
                    shape = RoundedCornerShape(20.dp),
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(240.dp)
                ) {
                    if (logLines.isEmpty()) {
                        Box(Modifier.fillMaxWidth().padding(24.dp), contentAlignment = Alignment.Center) {
                            Text("No log entries in view.", color = ChipLabel)
                        }
                    } else {
                        LazyColumn(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(10.dp),
                            verticalArrangement = Arrangement.spacedBy(2.dp)
                        ) {
                            items(logLines.reversed()) { line ->
                                Text(
                                    line,
                                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                                    fontSize = 11.sp,
                                    fontFamily = FontFamily.Monospace
                                )
                            }
                        }
                    }
                }
            }

            // ── Action Buttons ──
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp)
                ) {
                    OutlinedButton(
                        onClick = {
                            runCatching {
                                val intent = Intent(Settings.ACTION_BLUETOOTH_SETTINGS).apply {
                                    if (context !is android.app.Activity) {
                                        addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                                    }
                                }
                                context.startActivity(intent)
                            }
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("BT Settings", fontSize = 13.sp)
                    }

                    OutlinedButton(
                        onClick = {
                            SupportEmailSender.launch(context, vehicleState)
                        },
                        modifier = Modifier.weight(1f),
                        shape = RoundedCornerShape(999.dp)
                    ) {
                        Icon(Icons.Default.Email, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                        Text("Support Email", fontSize = 13.sp)
                    }
                }
                Spacer(Modifier.height(8.dp))
            }
        }
    }
}

@Composable
private fun StatRow(label: String, value: String) {
    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.SpaceBetween
    ) {
        Text(label, color = ChipLabel, style = MaterialTheme.typography.bodyMedium)
        Text(value, color = ChipValue, style = MaterialTheme.typography.bodyMedium, fontWeight = FontWeight.Medium)
    }
}
