package com.ioniq.ui

import android.Manifest
import android.bluetooth.BluetoothAdapter
import android.bluetooth.BluetoothManager
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Surface
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.ui.Modifier
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.ioniq.ble.ObdTransport
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.service.VehicleMonitorService
import com.ioniq.ui.screens.HomeScreen
import com.ioniq.ui.theme.IoniqTheme
import com.ioniq.ui.theme.resolveIsDarkTheme
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import timber.log.Timber

class MainActivity : ComponentActivity() {

    private val viewModel: VehicleViewModel by viewModels {
        VehicleViewModelFactory(VehicleRepository.getInstance(this))
    }

    // Expose permission state to Compose
    private val _bluetoothReady = MutableStateFlow(false)
    val bluetoothReady: StateFlow<Boolean> = _bluetoothReady.asStateFlow()
    private var askedNotificationPermission = false

    // Permission launcher (Android 12+ needs BLUETOOTH_SCAN + BLUETOOTH_CONNECT;
    // Android 13+ also requests POST_NOTIFICATIONS, though declining notifications
    // must not block Bluetooth connectivity).
    private val blePermissionLauncher = registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions()
    ) { results ->
        val btGranted = hasRequiredBlePermissions()
        Timber.i("BLE permissions result: btGranted=$btGranted — $results")
        if (btGranted) {
            checkBluetoothEnabled()
        } else {
            _bluetoothReady.value = false
        }
    }

    // Launcher to prompt user to enable Bluetooth
    private val enableBtLauncher = registerForActivityResult(
        ActivityResultContracts.StartActivityForResult()
    ) { result ->
        if (result.resultCode == RESULT_OK) {
            Timber.i("Bluetooth enabled by user")
            _bluetoothReady.value = true
        } else {
            Timber.w("User declined to enable Bluetooth")
            _bluetoothReady.value = false
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        Timber.i("=== MainActivity.onCreate START ===")
        Timber.i("Device: ${Build.MANUFACTURER} ${Build.MODEL}, Android ${Build.VERSION.SDK_INT}")
        
        try {
            Timber.i("Setting Compose content...")
            setContent {
                Timber.i("Compose content executing")

                // Observe connection state so we can start/stop the foreground service
                val connState by viewModel.connectionState.collectAsStateWithLifecycle()
                val isInitialState by viewModel.isInitialState.collectAsStateWithLifecycle()
                val isReconnecting by viewModel.isReconnecting.collectAsStateWithLifecycle()
                LaunchedEffect(connState, isInitialState, isReconnecting) {
                    Timber.i("Connection state changed to $connState (initial=$isInitialState, reconnecting=$isReconnecting)")
                    if (connState == ObdTransport.ConnectionState.CONNECTED) {
                        // Start foreground service to keep poll running while backgrounded
                        Timber.i("Starting VehicleMonitorService (foreground)")
                        val intent = Intent(this@MainActivity, VehicleMonitorService::class.java)
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                            startForegroundService(intent)
                        } else {
                            startService(intent)
                        }
                    } else if ((connState == ObdTransport.ConnectionState.DISCONNECTED ||
                                connState == ObdTransport.ConnectionState.DISCONNECTING) &&
                               !isReconnecting &&
                               !isInitialState) {
                        // Stop service only on a terminal disconnect (never mid-auto-reconnect)
                        Timber.i("Stopping VehicleMonitorService")
                        stopService(Intent(this@MainActivity, VehicleMonitorService::class.java))
                    }
                }

                val themeMode by viewModel.themeMode.collectAsStateWithLifecycle()
                val dynamicColor by viewModel.dynamicColor.collectAsStateWithLifecycle()

                val isDark = resolveIsDarkTheme(themeMode, isSystemInDarkTheme())
                DisposableEffect(isDark) {
                    val transparent = android.graphics.Color.TRANSPARENT
                    if (isDark) {
                        enableEdgeToEdge(
                            statusBarStyle = SystemBarStyle.dark(transparent),
                            navigationBarStyle = SystemBarStyle.dark(transparent)
                        )
                    } else {
                        enableEdgeToEdge(
                            statusBarStyle = SystemBarStyle.light(transparent, transparent),
                            navigationBarStyle = SystemBarStyle.light(transparent, transparent)
                        )
                    }
                    onDispose {}
                }

                IoniqTheme(themeMode = themeMode, dynamicColor = dynamicColor) {
                    Timber.i("Inside IoniqTheme")
                    Surface(
                        modifier = Modifier.fillMaxSize(),
                        color = MaterialTheme.colorScheme.background
                    ) {
                        Timber.i("Inside Surface, about to create HomeScreen")
                        HomeScreen(viewModel, _bluetoothReady, ::requestBlePermissions)
                        Timber.i("HomeScreen created successfully")
                    }
                }
            }
            Timber.i("=== MainActivity.onCreate COMPLETE ===")
        } catch (e: Exception) {
            Timber.e(e, "CRASH during MainActivity.onCreate:")
            throw e
        }
    }

    override fun onStart() {
        super.onStart()
        Timber.i("MainActivity.onStart")
        requestBlePermissions()
    }

    private fun requiredBlePermissions(): Array<String> =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            arrayOf(
                Manifest.permission.BLUETOOTH_SCAN,
                Manifest.permission.BLUETOOTH_CONNECT
            )
        } else {
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION)
        }

    private fun hasRequiredBlePermissions(): Boolean =
        requiredBlePermissions().all {
            checkSelfPermission(it) == PackageManager.PERMISSION_GRANTED
        }

    fun requestBlePermissions() {
        Timber.i("requestBlePermissions called, SDK=${Build.VERSION.SDK_INT}")
        val requiredBt = requiredBlePermissions()
        val missingBt = requiredBt.filter {
            checkSelfPermission(it) != PackageManager.PERMISSION_GRANTED
        }
        val shouldAskNotif = !askedNotificationPermission &&
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) != PackageManager.PERMISSION_GRANTED
        val requestList = buildList {
            addAll(missingBt)
            if (shouldAskNotif) {
                askedNotificationPermission = true
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }

        if (missingBt.isNotEmpty()) {
            Timber.i("Launching permission request for: ${requestList.joinToString()}")
            blePermissionLauncher.launch(requestList.toTypedArray())
        } else {
            // Required BT permissions are already granted; prompt for notifications once if needed
            // only when user explicitly tapped Grant or on first launch without blocking BT readiness.
            if (requestList.isNotEmpty()) {
                blePermissionLauncher.launch(requestList.toTypedArray())
            }
            checkBluetoothEnabled()
        }
    }

    private fun checkBluetoothEnabled() {
        Timber.i("checkBluetoothEnabled")
        val adapter = getSystemService(BluetoothManager::class.java)?.adapter
        when {
            adapter == null -> {
                Timber.e("No Bluetooth adapter on this device")
                _bluetoothReady.value = false
            }
            !adapter.isEnabled -> {
                Timber.w("Bluetooth is disabled — prompting user")
                enableBtLauncher.launch(Intent(BluetoothAdapter.ACTION_REQUEST_ENABLE))
            }
            else -> {
                Timber.i("Bluetooth is enabled and ready")
                _bluetoothReady.value = true
            }
        }
    }
}
