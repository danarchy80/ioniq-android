package com.ioniq.ble

import kotlinx.coroutines.flow.StateFlow

/**
 * Common transport interface for OBD-II adapters.
 * Both BLE (GATT) and Classic (RFCOMM/SPP) managers implement this,
 * so VehicleRepository can poll PIDs over either transport transparently.
 */
interface ObdTransport {

    enum class ConnectionState { DISCONNECTED, CONNECTING, CONNECTED, DISCONNECTING }

    companion object {
        const val MAX_RECONNECT_ATTEMPTS = 5
    }

    val connectionState: StateFlow<ConnectionState>
    val isReconnecting: StateFlow<Boolean>
    val reconnectCount: StateFlow<Int>

    /** Connect to the given device. Implementation chooses BLE or RFCOMM. */
    fun connectToDevice(device: android.bluetooth.BluetoothDevice)

    /** Send an ELM327 AT/OBD command, trimmed response, or null on timeout. */
    suspend fun sendCommand(command: String, timeoutMs: Long = 5000L): String?

    /** Convenience: send a PID query. Default 5 s timeout gives the ELM chip
     *  enough headroom when stuck in a "Searching…" cycle before we bail. */
    suspend fun readPid(pid: String): String? = sendCommand(pid)

    /**
     * Standard ELM327 AT initialization sequence shared by all transports.
     * Sends: ATZ (reset), ATE0 (echo off), ATL0 (linefeeds off),
     *        ATS0 (spaces off), ATH0 (headers off), ATSP6 (protocol).
     *
     * Protocol: we lock ISO 15765-4 CAN 11-bit 500 kbaud (ATSP6) instead of
     * auto-detect (ATSP0). With ATSP0 the ELM sweeps every protocol on the
     * first query, which regularly takes longer than our 5 s command timeout
     * on clone adapters — then our recovery flush aborts the sweep and the
     * next query restarts it from protocol 1. The search NEVER completes
     * ("SEARCHING... STOPPED" forever), so the car is never reached even
     * with the ignition on. A locked protocol sends each query straight onto
     * the CAN bus — responses are then sub-second and there is nothing to
     * abort. If the 0100 probe fails with the locked protocol, fall back to
     * a single ATSP0 auto-detect with a budget big enough to let the sweep
     * finish once.
     *
     * Implementations can override if they need transport-specific init.
     */
    suspend fun initializeElm(timeoutMs: Long = 5000L) {
        val commands = listOf("ATZ", "ATE0", "ATL0", "ATS0", "ATH0", "ATSP6")
        for (cmd in commands) {
            val resp = sendCommand(cmd, timeoutMs = timeoutMs)
            timber.log.Timber.d("Init $cmd → ${resp ?: "TIMEOUT"}")
        }

        // Probe with a standard 0100 over the default (functional 7DF) header.
        // With the car on and the protocol locked this answers in well under
        // a second, confirming the bus is live.
        val probe = sendCommand("0100", timeoutMs = 8000L)
        timber.log.Timber.d("Protocol check 0100 → ${probe ?: "TIMEOUT"}")
        if (probe == null || probe.contains("UNABLE", ignoreCase = true)) {
            timber.log.Timber.w("0100 probe failed on ATSP6 — falling back to auto-detect")
            sendCommand("ATSP0", timeoutMs = timeoutMs)
            // One generous-budget query so the auto-detect sweep can actually
            // finish instead of being aborted by our timeout + flush.
            val auto = sendCommand("0100", timeoutMs = 15_000L)
            timber.log.Timber.d("Auto-detect 0100 → ${auto ?: "TIMEOUT"}")
            if (auto != null && !auto.contains("UNABLE", ignoreCase = true)) {
                // Persist the detected protocol so later sessions skip the sweep.
                val cur = sendCommand("ATDP", timeoutMs = timeoutMs)
                timber.log.Timber.i("Auto-detect found protocol: ${cur ?: "unknown"}")
            }
        }
        timber.log.Timber.i("ELM initialization complete")
    }

    fun disconnect()
    fun release()
    fun enableAutoReconnect()
    fun disableAutoReconnect()
}

/** Convenience typealias — implementers can use bare `ConnectionState` without `ObdTransport.` prefix. */
typealias ConnectionState = ObdTransport.ConnectionState
