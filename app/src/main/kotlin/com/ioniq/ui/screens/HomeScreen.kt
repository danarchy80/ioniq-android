package com.ioniq.ui.screens

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.Spring
import androidx.compose.animation.core.spring
import androidx.compose.animation.expandHorizontally
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkHorizontally
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.RowScope
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.BluetoothSearching
import androidx.compose.material.icons.filled.Bluetooth
import androidx.compose.material.icons.filled.Refresh
import androidx.compose.material.icons.filled.Speed
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.FloatingToolbarDefaults
import androidx.compose.material3.HorizontalFloatingToolbar
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.MediumFlexibleTopAppBar
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBarDefaults
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.input.nestedscroll.nestedScroll
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.ble.ObdTransport
import com.ioniq.bluelink.RemoteCommand
import com.ioniq.bluelink.RemoteCommandStatus
import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.bluelink.WakeCooldownGuard
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.ha.HomeAssistantClient
import com.ioniq.ui.VehicleViewModel
import com.ioniq.ui.theme.SpaceGrotesk
import kotlinx.coroutines.flow.StateFlow

// ─────────────────────────── HomeScreen ───────────────────────────

private const val TAB_TELEMETRY = 0
private const val TAB_DEVICES = 1
private const val TAB_SETTINGS = 2

@Composable
fun HomeScreen(
    viewModel: VehicleViewModel,
    bluetoothReady: StateFlow<Boolean>,
    onRequestPermissions: () -> Unit
) {
    var tab by remember { mutableIntStateOf(TAB_TELEMETRY) }
    val scanResults by viewModel.scanResults.collectAsState()
    val isScanning by viewModel.isScanning.collectAsState()
    val connectionState by viewModel.connectionState.collectAsState()
    val isReconnecting by viewModel.isReconnecting.collectAsState()
    val reconnectAttempts by viewModel.reconnectAttempts.collectAsState()
    val connectionError by viewModel.connectionError.collectAsState()
    val connectedTransportName by viewModel.connectedTransportName.collectAsState()
    val hasLastDevice by viewModel.hasLastDevice.collectAsState()
    val vehicleState by viewModel.vehicleState.collectAsState(initial = null)
    val scanError by viewModel.scanError.collectAsState()
    val btReady by bluetoothReady.collectAsState()
    val pollStatus by viewModel.pollStatus.collectAsState()
    val pollFailCount by viewModel.pollFailCount.collectAsState()
    val context = LocalContext.current

    val telemetrySource by viewModel.telemetrySource.collectAsState()
    val remoteSnapshot by viewModel.remoteSnapshot.collectAsState(initial = null)
    val bluelinkConfigured by viewModel.bluelinkConfigured.collectAsState()
    val isRemoteSyncing by viewModel.isRemoteSyncing.collectAsState()
    val remoteCommandStatus by viewModel.remoteCommandStatus.collectAsState()
    val haState by viewModel.haState.collectAsState()

    val isConnected = connectionState == ObdTransport.ConnectionState.CONNECTED

    val canUseRemote = bluelinkConfigured ||
        (haState == HomeAssistantClient.HaState.AUTHENTICATED && remoteSnapshot != null)

    // Auto-focus the relevant tab when the link state changes (unless user is in Settings).
    LaunchedEffect(connectionState, btReady) {
        if (tab == TAB_SETTINGS) return@LaunchedEffect
        tab = when {
            isConnected -> TAB_TELEMETRY
            else -> TAB_DEVICES
        }
    }

    val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()

    Scaffold(
        modifier = Modifier.nestedScroll(scrollBehavior.nestedScrollConnection),
        containerColor = MaterialTheme.colorScheme.background,
        contentWindowInsets = WindowInsets(0, 0, 0, 0),
        topBar = {
            MediumFlexibleTopAppBar(
                title = {
                    Text(
                        "IONIQ 5",
                        fontFamily = SpaceGrotesk,
                        fontWeight = FontWeight.Bold,
                        color = MaterialTheme.colorScheme.onSurface
                    )
                },
                subtitle = {
                    Text(
                        "E-GMP 800V · ${telemetrySource.badgeLabel}",
                        style = MaterialTheme.typography.labelMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant
                    )
                },
                actions = {
                    if (btReady) {
                        StatusPill(
                            text = when {
                                isReconnecting -> "Reconnecting"
                                isConnected -> "Live"
                                connectionState == ObdTransport.ConnectionState.CONNECTING -> "Connecting"
                                else -> "Disconnected"
                            },
                            color = when {
                                isConnected && !isReconnecting -> ChipGood
                                connectionState == ObdTransport.ConnectionState.CONNECTING || isReconnecting -> ChipWarn
                                else -> ChipBad
                            },
                            pulsing = isConnected && !isReconnecting,
                            modifier = Modifier.padding(end = 12.dp)
                        )
                    }
                },
                colors = TopAppBarDefaults.topAppBarColors(
                    containerColor = MaterialTheme.colorScheme.background,
                    scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer
                ),
                scrollBehavior = scrollBehavior
            )
        }
    ) { padding ->
        Box(modifier = Modifier.padding(padding).fillMaxSize()) {
            when (tab) {
                TAB_TELEMETRY -> TelemetryTab(
                    isConnected = isConnected,
                    btReady = btReady,
                    connectionState = connectionState,
                    pollStatus = pollStatus,
                    pollFailCount = pollFailCount,
                    vehicleState = vehicleState,
                    telemetrySource = telemetrySource,
                    remoteSnapshot = remoteSnapshot,
                    canUseRemote = canUseRemote,
                    isRemoteSyncing = isRemoteSyncing,
                    remoteCommandStatus = remoteCommandStatus,
                    evaluateWakeGuard = viewModel::evaluateWakeCooldown,
                    onSyncCached = { viewModel.syncRemoteStatus(forceWake = false) },
                    onForceWake = { viewModel.syncRemoteStatus(forceWake = true) },
                    onRemoteCommand = viewModel::executeRemoteCommand,
                    onGoToDevices = { tab = TAB_DEVICES }
                )
                TAB_DEVICES -> DevicesTab(
                    viewModel = viewModel,
                    btReady = btReady,
                    isConnected = isConnected,
                    connectionState = connectionState,
                    isReconnecting = isReconnecting,
                    reconnectAttempts = reconnectAttempts,
                    connectionError = connectionError,
                    transportName = connectedTransportName,
                    hasLastDevice = hasLastDevice,
                    scanResults = scanResults,
                    isScanning = isScanning,
                    scanError = scanError,
                    onRequestPermissions = onRequestPermissions,
                    context = context
                )
                TAB_SETTINGS -> SettingsOverlay(
                    viewModel = viewModel,
                    onDismiss = { tab = TAB_TELEMETRY }
                )
            }

            ExpressiveFloatingNavDock(
                selectedTab = tab,
                isConnected = isConnected,
                canUseRemote = canUseRemote,
                btReady = btReady,
                isScanning = isScanning,
                onSelectTab = { tab = it },
                onSyncCached = { viewModel.syncRemoteStatus(forceWake = false) },
                onToggleScan = { if (isScanning) viewModel.stopScan() else viewModel.startScan() },
                modifier = Modifier
                    .align(Alignment.BottomCenter)
                    .windowInsetsPadding(WindowInsets.navigationBars)
                    .padding(horizontal = 16.dp, vertical = 12.dp)
            )
        }
    }
}

// ─────────────────────────── Floating dock ───────────────────────────

@Composable
private fun ExpressiveFloatingNavDock(
    selectedTab: Int,
    isConnected: Boolean,
    canUseRemote: Boolean,
    btReady: Boolean,
    isScanning: Boolean,
    onSelectTab: (Int) -> Unit,
    onSyncCached: () -> Unit,
    onToggleScan: () -> Unit,
    modifier: Modifier = Modifier
) {
    val showSyncFab = selectedTab == TAB_TELEMETRY && !isConnected && canUseRemote
    val showScanFab = selectedTab == TAB_DEVICES && btReady

    val dockItems: @Composable RowScope.() -> Unit = {
        ExpressiveDockItem(
            selected = selectedTab == TAB_TELEMETRY,
            icon = Icons.Default.Speed,
            label = "Telemetry",
            onClick = { onSelectTab(TAB_TELEMETRY) }
        )
        ExpressiveDockItem(
            selected = selectedTab == TAB_DEVICES,
            icon = Icons.Default.Bluetooth,
            label = "Devices",
            onClick = { onSelectTab(TAB_DEVICES) }
        )
        ExpressiveDockItem(
            selected = selectedTab == TAB_SETTINGS,
            icon = Icons.Default.Tune,
            label = "Settings",
            onClick = { onSelectTab(TAB_SETTINGS) }
        )
    }

    when {
        showSyncFab -> HorizontalFloatingToolbar(
            expanded = true,
            modifier = modifier,
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(onClick = onSyncCached) {
                    Icon(Icons.Default.Refresh, contentDescription = "Sync cached status")
                }
            },
            content = dockItems
        )
        showScanFab -> HorizontalFloatingToolbar(
            expanded = true,
            modifier = modifier,
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
            floatingActionButton = {
                FloatingToolbarDefaults.VibrantFloatingActionButton(onClick = onToggleScan) {
                    Icon(
                        if (isScanning) Icons.Default.Stop else Icons.AutoMirrored.Filled.BluetoothSearching,
                        contentDescription = if (isScanning) "Stop scan" else "Scan"
                    )
                }
            },
            content = dockItems
        )
        else -> HorizontalFloatingToolbar(
            expanded = true,
            modifier = modifier,
            colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors(),
            content = dockItems
        )
    }
}

@Composable
private fun RowScope.ExpressiveDockItem(
    selected: Boolean,
    icon: ImageVector,
    label: String,
    onClick: () -> Unit
) {
    val containerColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.primary else Color.Transparent,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "dockContainer"
    )
    val contentColor by animateColorAsState(
        targetValue = if (selected) MaterialTheme.colorScheme.onPrimary
        else MaterialTheme.colorScheme.onSurfaceVariant,
        animationSpec = spring(
            dampingRatio = Spring.DampingRatioMediumBouncy,
            stiffness = Spring.StiffnessMediumLow
        ),
        label = "dockContent"
    )
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(containerColor)
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            modifier = Modifier.size(18.dp),
            tint = contentColor
        )
        AnimatedVisibility(
            visible = selected,
            enter = expandHorizontally() + fadeIn(),
            exit = shrinkHorizontally() + fadeOut()
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                Spacer(Modifier.width(6.dp))
                Text(
                    label,
                    color = contentColor,
                    style = MaterialTheme.typography.labelMedium,
                    fontWeight = FontWeight.SemiBold,
                    maxLines = 1
                )
            }
        }
    }
}

// ─────────────────────────── Telemetry tab ───────────────────────────

@Composable
private fun TelemetryTab(
    isConnected: Boolean,
    btReady: Boolean,
    connectionState: ObdTransport.ConnectionState,
    pollStatus: VehicleRepository.PollStatus,
    pollFailCount: Int,
    vehicleState: VehicleTelemetry?,
    telemetrySource: TelemetrySource,
    remoteSnapshot: RemoteVehicleSnapshot?,
    canUseRemote: Boolean,
    isRemoteSyncing: Boolean,
    remoteCommandStatus: RemoteCommandStatus,
    evaluateWakeGuard: () -> WakeCooldownGuard.Decision,
    onSyncCached: () -> Unit,
    onForceWake: () -> Unit,
    onRemoteCommand: (RemoteCommand) -> Unit,
    onGoToDevices: () -> Unit
) {
    when {
        isConnected || vehicleState != null || canUseRemote -> TelemetryDashboard(
            telemetry = vehicleState,
            pollStatus = pollStatus,
            pollFailCount = pollFailCount,
            telemetrySource = telemetrySource,
            remoteSnapshot = remoteSnapshot,
            canUseRemoteControls = canUseRemote,
            isRemoteSyncing = isRemoteSyncing,
            remoteCommandStatus = remoteCommandStatus,
            evaluateWakeGuard = evaluateWakeGuard,
            onSyncCached = onSyncCached,
            onForceWake = onForceWake,
            onRemoteCommand = onRemoteCommand,
            onConnectObd = onGoToDevices,
            modifier = Modifier
                .fillMaxSize()
                .padding(horizontal = 16.dp, vertical = 4.dp)
        )
        btReady && connectionState != ObdTransport.ConnectionState.DISCONNECTED -> {
            Box(Modifier.fillMaxSize(), contentAlignment = Alignment.Center) {
                ExpressiveLoadingState("Connecting to OBD-II adapter…")
            }
        }
        else -> Box(Modifier.fillMaxSize().padding(16.dp), contentAlignment = Alignment.Center) {
            IoniqCard(modifier = Modifier.fillMaxWidth(), cornerSize = 28.dp) {
                Column(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalAlignment = Alignment.CenterHorizontally
                ) {
                    Text(
                        "NO ADAPTER CONNECTED",
                        style = MaterialTheme.typography.labelMedium,
                        color = ChipLabel,
                        letterSpacing = 2.sp
                    )
                    Spacer(Modifier.height(8.dp))
                    Text(
                        "Connect your OBD-II adapter to start streaming telemetry.",
                        style = MaterialTheme.typography.bodyMedium,
                        color = ChipNeutral
                    )
                    Spacer(Modifier.height(16.dp))
                    Button(
                        onClick = onGoToDevices,
                        shapes = ButtonDefaults.shapes(),
                        colors = ButtonDefaults.buttonColors(
                            containerColor = MaterialTheme.colorScheme.primary,
                            contentColor = MaterialTheme.colorScheme.onPrimary
                        )
                    ) {
                        Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(18.dp))
                        Spacer(Modifier.width(8.dp))
                        Text("Open Devices", fontWeight = FontWeight.Bold)
                    }
                }
            }
        }
    }
}

// ─────────────────────────── Devices tab ───────────────────────────

@Composable
private fun DevicesTab(
    viewModel: VehicleViewModel,
    btReady: Boolean,
    isConnected: Boolean,
    connectionState: ObdTransport.ConnectionState,
    isReconnecting: Boolean,
    reconnectAttempts: Int,
    connectionError: String?,
    transportName: String?,
    hasLastDevice: Boolean,
    scanResults: List<android.bluetooth.BluetoothDevice>,
    isScanning: Boolean,
    scanError: String?,
    onRequestPermissions: () -> Unit,
    context: android.content.Context
) {
    LazyColumn(
        modifier = Modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp, vertical = 4.dp),
        contentPadding = PaddingValues(top = 8.dp, bottom = 112.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp)
    ) {
        if (btReady) {
            item {
                ConnectionStatusCard(
                    state = connectionState,
                    isReconnecting = isReconnecting,
                    attempts = reconnectAttempts,
                    transportName = transportName,
                    canReconnect = hasLastDevice,
                    onDisconnect = { viewModel.disconnect() },
                    onReconnect = { viewModel.reconnect() }
                )
            }
        }
        if (connectionError != null) {
            item {
                ErrorBannerCard(
                    message = connectionError,
                    onDismiss = { viewModel.clearConnectionError() }
                )
            }
        }
        when {
            !btReady -> {
                item { BluetoothSetupCard(onRequestPermissions, context) }
                item { GettingStartedCard() }
            }
            isConnected -> {
                item { PairedDevicesSection(viewModel) }
            }
            else -> {
                item { ScannerSection(viewModel, scanResults, isScanning, scanError) }
                item { PairedDevicesSection(viewModel) }
                item { GettingStartedCard() }
            }
        }
    }
}
