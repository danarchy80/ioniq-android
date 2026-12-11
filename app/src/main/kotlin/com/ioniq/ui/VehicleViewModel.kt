package com.ioniq.ui

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import androidx.lifecycle.viewModelScope
import com.ioniq.ble.ObdTransport
import com.ioniq.bluelink.BluelinkAuthResult
import com.ioniq.bluelink.BluelinkOtpChallenge
import com.ioniq.bluelink.BluelinkRegion
import com.ioniq.bluelink.BluelinkVehicle
import com.ioniq.bluelink.RemoteCommand
import com.ioniq.bluelink.RemoteCommandStatus
import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.bluelink.WakeCooldownGuard
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.data.repository.VehicleRepository.PollStatus
import com.ioniq.ha.HomeAssistantClient
import com.ioniq.ui.theme.ThemeMode
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.launch

class VehicleViewModel(
    private val repo: VehicleRepository
) : ViewModel() {

    val scanResults: StateFlow<List<BluetoothDevice>> = repo.scanResults
    val scanError: StateFlow<String?> = repo.scanError
    val isScanning: StateFlow<Boolean> = repo.isScanning
    val connectionState: StateFlow<ObdTransport.ConnectionState> = repo.connectionState
    val isInitialState: StateFlow<Boolean> = repo.isInitialState
    val isReconnecting: StateFlow<Boolean> = repo.isReconnecting
    val reconnectAttempts: StateFlow<Int> = repo.reconnectAttempts
    val connectionError: StateFlow<String?> = repo.connectionError
    val connectedTransportName: StateFlow<String?> = repo.connectedTransportName
    val hasLastDevice: StateFlow<Boolean> = repo.hasLastDevice
    val vehicleState: StateFlow<VehicleTelemetry?> = repo.vehicleState
    val pairedClassicDevices: StateFlow<List<BluetoothDevice>> = repo.pairedClassicDevices

    /** High-level poll health for the status banner: POLLING / VEHICLE_OFF / ECU_UNREACHABLE */
    val pollStatus: StateFlow<PollStatus> = repo.pollStatus
    val pollFailCount: StateFlow<Int> = repo.pollFailCount

    /** Home Assistant integration state & saved URL */
    val haState: StateFlow<HomeAssistantClient.HaState> = repo.haState
    val haConfiguredUrl: StateFlow<String?> = repo.haConfiguredUrl
    val haEntityPrefix: StateFlow<String> = repo.haEntityPrefix

    /** Remote telemetry & command state (Bluelink / Home Assistant) */
    val telemetrySource: StateFlow<TelemetrySource> = repo.telemetrySource
    val remoteSnapshot: StateFlow<RemoteVehicleSnapshot?> = repo.remoteSnapshot
    val isRemoteSyncing: StateFlow<Boolean> = repo.isRemoteSyncing
    val remoteCommandStatus: StateFlow<RemoteCommandStatus> = repo.remoteCommandStatus

    /** Bluelink account state */
    val bluelinkConfigured: StateFlow<Boolean> = repo.bluelinkClient.isConfigured
    val bluelinkRegion: StateFlow<BluelinkRegion> = repo.bluelinkClient.region
    val bluelinkEmail: StateFlow<String?> = repo.bluelinkClient.configuredEmail
    val bluelinkVehicles: StateFlow<List<BluelinkVehicle>> = repo.bluelinkClient.vehicles
    val bluelinkSelectedVehicle: StateFlow<BluelinkVehicle?> = repo.bluelinkClient.selectedVehicle
    val bluelinkOtpChallenge: StateFlow<BluelinkOtpChallenge?> = repo.bluelinkClient.otpChallenge
    val bluelinkAuthError: StateFlow<String?> = repo.bluelinkClient.authError

    /** Local sign-in / OTP / vehicle-selection progress & feedback for the Settings screen. */
    private val _bluelinkAuthBusy = MutableStateFlow(false)
    val bluelinkAuthBusy: StateFlow<Boolean> = _bluelinkAuthBusy.asStateFlow()

    private val _bluelinkAuthStatusMessage = MutableStateFlow<String?>(null)
    val bluelinkAuthStatusMessage: StateFlow<String?> = _bluelinkAuthStatusMessage.asStateFlow()

    private fun obdDisconnected(): Boolean =
        repo.connectionState.value != ObdTransport.ConnectionState.CONNECTED

    /** Material You appearance settings */
    val supportsDynamicColor: Boolean = repo.supportsDynamicColor
    val themeMode: StateFlow<ThemeMode> = repo.themeMode
    val dynamicColor: StateFlow<Boolean> = repo.dynamicColor

    fun startScan() = repo.startScan()
    fun stopScan() = repo.stopScan()
    fun connect(device: BluetoothDevice) = repo.connect(device)
    fun disconnect() = repo.disconnect()
    fun reconnect() = repo.reconnect()
    fun refreshPairedDevices() = repo.refreshPairedDevices()
    fun pairClassic(device: BluetoothDevice): Boolean = repo.pair(device)
    fun clearScanError() = repo.clearScanError()
    fun clearConnectionError() = repo.clearConnectionError()

    fun configureHomeAssistant(
        wsUrl: String,
        token: String,
        entityPrefix: String = haEntityPrefix.value
    ) = repo.configureHomeAssistant(wsUrl, token, entityPrefix)

    fun disconnectHomeAssistant() = repo.disconnectHomeAssistant()

    fun evaluateWakeCooldown(): WakeCooldownGuard.Decision = repo.evaluateWakeCooldown()

    fun syncRemoteStatus(forceWake: Boolean) = repo.syncRemoteStatus(forceWake)

    fun executeRemoteCommand(command: RemoteCommand) = repo.executeRemoteCommand(command)

    fun signInBluelink(region: BluelinkRegion, email: String, password: String, pin: String) {
        viewModelScope.launch {
            _bluelinkAuthBusy.value = true
            _bluelinkAuthStatusMessage.value = null
            try {
                repo.bluelinkClient.signIn(region, email, password, pin)
                    .onSuccess { result ->
                        when (result) {
                            is BluelinkAuthResult.Authenticated -> {
                                _bluelinkAuthStatusMessage.value = "Signed in"
                                if (obdDisconnected()) repo.syncRemoteStatus(forceWake = false)
                            }
                            is BluelinkAuthResult.OtpRequired -> {
                                _bluelinkAuthStatusMessage.value = "Verification code required"
                            }
                        }
                    }
                    .onFailure { err ->
                        _bluelinkAuthStatusMessage.value = err.message ?: "Sign-in failed"
                    }
            } finally {
                _bluelinkAuthBusy.value = false
            }
        }
    }

    fun sendBluelinkOtp(notifyType: String) {
        viewModelScope.launch {
            _bluelinkAuthBusy.value = true
            _bluelinkAuthStatusMessage.value = null
            try {
                repo.bluelinkClient.sendOtp(notifyType)
                    .onSuccess { _bluelinkAuthStatusMessage.value = "Verification code sent" }
                    .onFailure { err ->
                        _bluelinkAuthStatusMessage.value = err.message ?: "Failed to send code"
                    }
            } finally {
                _bluelinkAuthBusy.value = false
            }
        }
    }

    fun verifyBluelinkOtp(otpCode: String) {
        viewModelScope.launch {
            _bluelinkAuthBusy.value = true
            _bluelinkAuthStatusMessage.value = null
            try {
                repo.bluelinkClient.verifyOtp(otpCode)
                    .onSuccess {
                        _bluelinkAuthStatusMessage.value = "Verified"
                        if (obdDisconnected()) repo.syncRemoteStatus(forceWake = false)
                    }
                    .onFailure { err ->
                        _bluelinkAuthStatusMessage.value = err.message ?: "Verification failed"
                    }
            } finally {
                _bluelinkAuthBusy.value = false
            }
        }
    }

    fun selectBluelinkVehicle(vehicleId: String) {
        repo.bluelinkClient.selectVehicle(vehicleId)
        if (obdDisconnected()) repo.syncRemoteStatus(forceWake = false)
    }

    fun signOutBluelink() {
        repo.signOutBluelink()
        _bluelinkAuthStatusMessage.value = null
    }

    fun setThemeMode(mode: ThemeMode) = repo.setThemeMode(mode)
    fun setDynamicColor(enabled: Boolean) = repo.setDynamicColor(enabled)

    override fun onCleared() {
        super.onCleared()
        // Do NOT call repo.destroy() here — VehicleRepository is a singleton
        // shared with VehicleMonitorService (foreground).
    }
}

class VehicleViewModelFactory(
    private val repo: VehicleRepository
) : ViewModelProvider.Factory {
    override fun <T : ViewModel> create(modelClass: Class<T>): T {
        if (modelClass.isAssignableFrom(VehicleViewModel::class.java)) {
            @Suppress("UNCHECKED_CAST")
            return VehicleViewModel(repo) as T
        }
        throw IllegalArgumentException("Unknown ViewModel class")
    }
}