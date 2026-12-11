package com.ioniq.ui

import android.bluetooth.BluetoothDevice
import androidx.lifecycle.ViewModel
import androidx.lifecycle.ViewModelProvider
import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository
import com.ioniq.data.repository.VehicleRepository.PollStatus
import com.ioniq.ha.HomeAssistantClient
import kotlinx.coroutines.flow.StateFlow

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

    fun startScan() = repo.startScan()
    fun stopScan() = repo.stopScan()
    fun connect(device: BluetoothDevice) = repo.connect(device)
    fun disconnect() = repo.disconnect()
    fun reconnect() = repo.reconnect()
    fun refreshPairedDevices() = repo.refreshPairedDevices()
    fun pairClassic(device: BluetoothDevice): Boolean = repo.pair(device)
    fun clearScanError() = repo.clearScanError()
    fun clearConnectionError() = repo.clearConnectionError()

    fun configureHomeAssistant(wsUrl: String, token: String) =
        repo.configureHomeAssistant(wsUrl, token)

    fun disconnectHomeAssistant() = repo.disconnectHomeAssistant()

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
