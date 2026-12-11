package com.ioniq.data.repository

import android.bluetooth.BluetoothDevice
import android.content.Context
import android.content.SharedPreferences
import androidx.security.crypto.EncryptedSharedPreferences
import androidx.security.crypto.MasterKey
import com.ioniq.ble.BleScanner
import com.ioniq.ble.ClassicBtDeviceProvider
import com.ioniq.ble.ObdTransport
import com.ioniq.ble.ObdTransportFactory
import com.ioniq.ble.TransportHint
import com.ioniq.bluelink.*
import com.ioniq.data.db.IoniqDatabase
import com.ioniq.data.model.CellReading
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.ha.HomeAssistantClient
import com.ioniq.obd.BmsParsers
import com.ioniq.obd.EcuConfig
import com.ioniq.obd.IccuPids
import com.ioniq.obd.IoniqPids
import com.ioniq.obd.ObdParser
import com.ioniq.obd.ObdPids
import com.ioniq.obd.VehicleParsers
import com.ioniq.obd.withEcu
import com.ioniq.ui.theme.ThemeMode
import com.ioniq.ui.theme.ThemePreferences
import com.ioniq.util.CapacityCalibrator
import com.ioniq.util.VinDecoder
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import timber.log.Timber
import java.time.Instant

/**
 * Central repository orchestrating:
 *   BLE Scanner → ObdTransport (BLE or classic RFCOMM) → OBD PID polling → Room DB → Home Assistant
 *
 * Lifecycle: singleton instance, call destroy() when app exits.
 */
class VehicleRepository private constructor(private val context: Context) {

    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val scanner = BleScanner(context)
    private val classicProvider = ClassicBtDeviceProvider(context)
    private val db = IoniqDatabase.getDatabase(context)
    private val telemetryDao = db.telemetryDao()
    private val cellReadingDao = db.cellReadingDao()

    // Plain prefs for per-VIN calibration state (IccuPids DID memory,
    // CapacityCalibrator observations) + UI theme preferences.
    private val prefs: SharedPreferences =
        context.getSharedPreferences("vehicle_prefs", Context.MODE_PRIVATE)
    private val themePreferences = ThemePreferences(
        context.getSharedPreferences("ui_theme_prefs", Context.MODE_PRIVATE)
    )
    private var vin: String? = null

    // ---- Active transport (BLE or classic RFCOMM) ----
    private var transport: ObdTransport? = null
    private var transportFlowsMirrorJob: Job? = null

    // ---- Home Assistant client (lazy init with saved config) ----
    private var haClient: HomeAssistantClient? = null
    private var haCollectorJob: Job? = null

    companion object {
        // Keep 30 days of historical telemetry in Room (cascades to cell_readings).
        private const val TELEMETRY_RETENTION_MS = 30L * 24 * 60 * 60 * 1000L

        @Volatile
        private var INSTANCE: VehicleRepository? = null

        fun getInstance(context: Context): VehicleRepository {
            return INSTANCE ?: synchronized(this) {
                INSTANCE ?: VehicleRepository(context.applicationContext).also { INSTANCE = it }
            }
        }
    }

    // ---- Exposed state (mirrored from active transport & scanner) ----
    val scanResults: StateFlow<List<BluetoothDevice>> = scanner.scanResults
    val scanError: StateFlow<String?> = scanner.scanError
    val isScanning: StateFlow<Boolean> = scanner.isScanningState

    private val _connectionState = MutableStateFlow(ObdTransport.ConnectionState.DISCONNECTED)
    val connectionState: StateFlow<ObdTransport.ConnectionState> = _connectionState.asStateFlow()
    private val _isInitialState = MutableStateFlow(true)
    val isInitialState: StateFlow<Boolean> = _isInitialState.asStateFlow()
    private val _isReconnecting = MutableStateFlow(false)
    val isReconnecting: StateFlow<Boolean> = _isReconnecting.asStateFlow()

    private val _reconnectAttempts = MutableStateFlow(0)
    val reconnectAttempts: StateFlow<Int> = _reconnectAttempts.asStateFlow()

    private val _connectionError = MutableStateFlow<String?>(null)
    val connectionError: StateFlow<String?> = _connectionError.asStateFlow()

    private val _connectedTransportName = MutableStateFlow<String?>(null)
    val connectedTransportName: StateFlow<String?> = _connectedTransportName.asStateFlow()

    private val _hasLastDevice = MutableStateFlow(false)
    val hasLastDevice: StateFlow<Boolean> = _hasLastDevice.asStateFlow()

    private val _haState = MutableStateFlow(HomeAssistantClient.HaState.DISCONNECTED)
    val haState: StateFlow<HomeAssistantClient.HaState> = _haState.asStateFlow()

    private val _haConfiguredUrl = MutableStateFlow<String?>(null)
    val haConfiguredUrl: StateFlow<String?> = _haConfiguredUrl.asStateFlow()

    // ---- Material You Theme Preferences ----
    val supportsDynamicColor: Boolean = themePreferences.supportsDynamicColor
    private val _themeMode = MutableStateFlow(themePreferences.loadThemeMode())
    val themeMode: StateFlow<ThemeMode> = _themeMode.asStateFlow()

    private val _dynamicColor = MutableStateFlow(themePreferences.loadDynamicColor())
    val dynamicColor: StateFlow<Boolean> = _dynamicColor.asStateFlow()

    fun setThemeMode(mode: ThemeMode) {
        themePreferences.saveThemeMode(mode)
        _themeMode.value = mode
    }

    fun setDynamicColor(enabled: Boolean) {
        themePreferences.saveDynamicColor(enabled)
        _dynamicColor.value = themePreferences.loadDynamicColor()
    }

    /**
     * High-level poll health — surfaced to the UI as a status banner
     * instead of triggering a hard disconnect on failure.
     */
    enum class PollStatus { POLLING, VEHICLE_OFF, ECU_UNREACHABLE }

    private val _pollStatus = MutableStateFlow(PollStatus.POLLING)
    val pollStatus: StateFlow<PollStatus> = _pollStatus.asStateFlow()

    private val _pollFailCount = MutableStateFlow(0)
    val pollFailCount: StateFlow<Int> = _pollFailCount.asStateFlow()

    private val _vehicleState = MutableStateFlow<VehicleTelemetry?>(null)
    val vehicleState: StateFlow<VehicleTelemetry?> = _vehicleState.asStateFlow()

    // ---- Bluelink remote telemetry + command integration ----
    private val bluelinkPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "bluelink_config_encrypted",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val bluelinkStore: BluelinkCredentialStore by lazy { BluelinkCredentialStore(bluelinkPrefs) }
    val bluelinkClient: BluelinkClient by lazy { BluelinkClient(bluelinkStore) }

    private val _telemetrySource = MutableStateFlow(TelemetrySource.NONE)
    val telemetrySource: StateFlow<TelemetrySource> = _telemetrySource.asStateFlow()

    private val _remoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val remoteSnapshot: StateFlow<RemoteVehicleSnapshot?> = _remoteSnapshot.asStateFlow()

    private val _haRemoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    private val _obdLiveTelemetry = MutableStateFlow<VehicleTelemetry?>(null)
    private val _roomCachedTelemetry = MutableStateFlow<VehicleTelemetry?>(null)

    private val _isRemoteSyncing = MutableStateFlow(false)
    val isRemoteSyncing: StateFlow<Boolean> = _isRemoteSyncing.asStateFlow()

    private val _remoteCommandStatus = MutableStateFlow(RemoteCommandStatus())
    val remoteCommandStatus: StateFlow<RemoteCommandStatus> = _remoteCommandStatus.asStateFlow()

    private val _haEntityPrefix = MutableStateFlow<String>("")
    val haEntityPrefix: StateFlow<String> = _haEntityPrefix.asStateFlow()

    private var combineCollectorJob: Job? = null

    private var pollJob: Job? = null
    private var pollStartJob: Job? = null
    private var pollStopJob: Job? = null

    // Last connected device + transport hint, for manual / notification "Reconnect".
    private var lastDevice: BluetoothDevice? = null
    private var lastHint: TransportHint = TransportHint.AUTO

    init {
        scope.launch {
            runCatching {
                migrateLegacyHaConfig()
                _haConfiguredUrl.value = haPrefs.getString("ha_ws_url", null)?.takeIf { it.isNotBlank() }
                _haEntityPrefix.value = haPrefs.getString("ha_entity_prefix", "") ?: ""
                _roomCachedTelemetry.value = telemetryDao.getLatestTelemetry()
                startSourceResolution()
                initHaClient()
            }.onFailure { Timber.w(it, "Initial HA config check failed") }

            // One-shot initial cached sync when OBD is not connected and Bluelink is configured.
            if (_connectionState.value != ObdTransport.ConnectionState.CONNECTED &&
                _haRemoteSnapshot.value == null &&
                bluelinkClient.isConfigured.value
            ) {
                syncRemoteStatus(forceWake = false)
            }
        }
    }

    /**
     * Collects the six telemetry-source flows and resolves a single priority-ordered
     * state (`OBD_LIVE > HOME_ASSISTANT > BLUELINK_CLOUD > LOCAL_CACHE > NONE`), driving
     * `_telemetrySource`, `_remoteSnapshot` and `_vehicleState`.
     */
    private fun startSourceResolution() {
        combineCollectorJob?.cancel()
        combineCollectorJob = scope.launch {
            val obdConnected = _connectionState
                .map { it == ObdTransport.ConnectionState.CONNECTED }
            val haAuthenticated = _haState
                .map { it == HomeAssistantClient.HaState.AUTHENTICATED }

            val leftCombined = combine(
                obdConnected,
                _obdLiveTelemetry,
                haAuthenticated,
                ::Triple
            )
            val rightCombined = combine(
                _haRemoteSnapshot,
                bluelinkClient.latestSnapshot,
                _roomCachedTelemetry,
                ::Triple
            )

            combine(leftCombined, rightCombined) { left, right ->
                SourcePriorityResolver.resolve(
                    isObdConnected = left.first,
                    obdTelemetry = left.second,
                    isHaAuthenticated = left.third,
                    haSnapshot = right.first,
                    bluelinkSnapshot = right.second,
                    roomCachedTelemetry = right.third
                )
            }.collect { resolved ->
                _telemetrySource.value = resolved.source
                _remoteSnapshot.value = resolved.remoteSnapshot
                resolved.telemetry?.let { _vehicleState.value = it }
            }
        }
    }

    fun clearConnectionError() {
        _connectionError.value = null
    }

    fun clearScanError() {
        scanner.clearError()
    }

    // ---- Scanning ----
    fun startScan() = scanner.startScan()
    fun stopScan() = scanner.stopScan()

    // ---- Connection ----

    /** Connect using auto-selected transport (based on device.type). */
    fun connect(device: BluetoothDevice) = connect(device, TransportHint.AUTO)

    /** Connect with explicit transport hint. */
    fun connect(device: BluetoothDevice, hint: TransportHint) {
        scanner.stopScan()
        _isInitialState.value = false
        lastDevice = device
        lastHint = hint
        _hasLastDevice.value = true

        // Tear down any previous transport first
        disconnect()
        _connectionError.value = null

        pollStartJob?.cancel()
        pollStopJob?.cancel()

        val t = try {
            val created = ObdTransportFactory.create(context, device, hint)
            transport = created
            _connectedTransportName.value =
                if (created is com.ioniq.ble.ElmBleManager) "BLE" else "Classic RFCOMM"
            mirrorTransportState(created)
            created
        } catch (e: Throwable) {
            Timber.e(e, "Failed to create transport for ${device.address}")
            _connectionError.value = "Failed to initialize connection: ${e.message}"
            _connectionState.value = ObdTransport.ConnectionState.DISCONNECTED
            return
        }

        try {
            t.connectToDevice(device)
        } catch (e: SecurityException) {
            Timber.e(e, "Permission denied connecting to ${device.address}")
            _connectionError.value = "Bluetooth permission denied"
            _connectionState.value = ObdTransport.ConnectionState.DISCONNECTED
        } catch (e: Throwable) {
            Timber.e(e, "Exception connecting to ${device.address}")
            _connectionError.value = "Connection failed: ${e.message ?: "unknown error"}"
            _connectionState.value = ObdTransport.ConnectionState.DISCONNECTED
        }

        // Start polling whenever the transport transitions into CONNECTED (including after auto-reconnect)
        pollStartJob = connectionState
            .filter { it == ObdTransport.ConnectionState.CONNECTED }
            .onEach { startPolling(t) }
            .launchIn(scope)

        // Stop polling when disconnected
        pollStopJob = connectionState
            .filter { it == ObdTransport.ConnectionState.DISCONNECTED }
            .onEach {
                pollJob?.cancel()
                pollJob = null
            }
            .launchIn(scope)
    }

    private fun mirrorTransportState(t: ObdTransport) {
        transportFlowsMirrorJob?.cancel()
        transportFlowsMirrorJob = scope.launch {
            launch { t.connectionState.collect { _connectionState.value = it } }
            launch { t.isReconnecting.collect { _isReconnecting.value = it } }
            launch { t.reconnectCount.collect { _reconnectAttempts.value = it } }
        }
    }

    fun disconnect() {
        pollStartJob?.cancel()
        pollStartJob = null
        pollStopJob?.cancel()
        pollStopJob = null
        transportFlowsMirrorJob?.cancel()
        transportFlowsMirrorJob = null
        transport?.disconnect()
        transport?.release()
        transport = null
        _connectedTransportName.value = null
        _connectionState.value = ObdTransport.ConnectionState.DISCONNECTED
        _obdLiveTelemetry.value = null
        _isReconnecting.value = false
        _reconnectAttempts.value = 0
        _pollStatus.value = PollStatus.POLLING
        _pollFailCount.value = 0
        pollJob?.cancel()
        pollJob = null
    }

    /**
     * Re-attempt a connection to the last device (used by in-app & notification
     * "Reconnect" actions). No-op if we never connected.
     */
    fun reconnect() {
        val device = lastDevice
        if (device == null) {
            Timber.w("reconnect() called with no last device — ignoring")
            return
        }
        Timber.i("Manual reconnect to ${device.address}")
        val t = transport
        if (t != null) {
            t.connectToDevice(device)
        } else {
            connect(device, lastHint)
        }
    }

    // ---- PID Polling Loop ----

    private suspend fun purgeExpiredTelemetry(nowMs: Long) {
        runCatching {
            telemetryDao.purgeOlderThan(nowMs - TELEMETRY_RETENTION_MS)
        }.onFailure {
            Timber.w(it, "Failed to purge expired telemetry rows")
        }
    }

    private fun startPolling(t: ObdTransport) {
        pollJob?.cancel()
        pollJob = scope.launch {
            Timber.i("Starting OBD-II PID polling loop over ${if (t is com.ioniq.ble.ElmBleManager) "BLE" else "Classic RFCOMM"}")

            initHaClient()
            purgeExpiredTelemetry(Instant.now().toEpochMilli())

            var slowTick = 0
            var consecutiveFailures = 0
            var carriedUds = UdsRead()

            val NORMAL_DELAY_MS = 2000L
            val VEHICLE_OFF_DELAY_MS = 10_000L
            val ECU_UNREACHABLE_DELAY_MS = 30_000L

            while (isActive && t.connectionState.value == ObdTransport.ConnectionState.CONNECTED) {

                if (_pollStatus.value != PollStatus.POLLING) {
                    if (!t.probeBmsAwake()) {
                        consecutiveFailures++
                        _pollFailCount.value = consecutiveFailures
                        Timber.v("Probe still failing (attempt $consecutiveFailures) — waiting for vehicle")
                        delay(
                            if (_pollStatus.value == PollStatus.ECU_UNREACHABLE) ECU_UNREACHABLE_DELAY_MS
                            else VEHICLE_OFF_DELAY_MS
                        )
                        continue
                    }
                    Timber.i("Probe succeeded — vehicle responsive, resuming full poll cycle")
                }

                try {
                    val now = Instant.now().toEpochMilli()

                    // Rapid poll (every 2 s): real IONIQ 5 BMS main (220101) + status (220105) @ 7E4.
                    val rapid = t.readRapidBms()
                    val hasRapidData = rapid.hasAnyData

                    val chargingState = if (hasRapidData) {
                        BmsParsers.deriveChargingState(rapid.main, rapid.status)
                    } else {
                        _vehicleState.value?.chargingState ?: com.ioniq.data.model.ChargingState.NOT_CHARGING
                    }
                    val isCharging = chargingState == com.ioniq.data.model.ChargingState.CHARGING_AC ||
                        chargingState == com.ioniq.data.model.ChargingState.CHARGING_DC

                    var freshCells: List<Int>? = null

                    if (hasRapidData) {
                        val rapidSoc = rapid.main?.socBms ?: rapid.status?.displayedSoc
                        val rapidRem = rapid.status?.remainingEnergyKwh
                        val rapidCap = if (rapidSoc != null && rapidRem != null && vin != null) {
                            CapacityCalibrator.observe(prefs, vin!!, rapidSoc, rapidRem, rapid.status?.soh)
                        } else null

                        carriedUds = carriedUds.mergeWith(
                            UdsRead(
                                bmsMain = rapid.main,
                                bmsStatus = rapid.status,
                                isolationKohm = rapid.main?.insulationResistanceKohm,
                                usableCapacityKwh = rapidCap
                            ),
                            charging = isCharging
                        )

                        // Extended multi-ECU UDS DID block (~every 30 s)
                        if (slowTick % 15 == 0) {
                            val uds = readExtendedBlock(
                                t = t,
                                charging = isCharging,
                                preReadMain = rapid.main,
                                preReadStatus = rapid.status
                            )
                            freshCells = uds.cells
                            carriedUds = carriedUds.mergeWith(uds, charging = isCharging)
                        }

                        // Periodic Room retention sweep (~hourly while actively polling)
                        if (slowTick > 0 && slowTick % 1800 == 0) {
                            purgeExpiredTelemetry(now)
                        }
                    }

                    val allFailed = !hasRapidData
                    if (allFailed) {
                        consecutiveFailures++
                        _pollFailCount.value = consecutiveFailures
                        if (_pollStatus.value == PollStatus.POLLING && consecutiveFailures >= 3) {
                            Timber.i("Poll entered VEHICLE_OFF after $consecutiveFailures null cycles")
                            _pollStatus.value = PollStatus.VEHICLE_OFF
                        }
                        if (consecutiveFailures > 0) {
                            Timber.v("Poll cycle $consecutiveFailures: BMS reads returned null — slow polling")
                        }
                    } else {
                        if (consecutiveFailures > 0) Timber.i("Recovered after $consecutiveFailures null cycles")
                        consecutiveFailures = 0
                        _pollFailCount.value = 0
                        if (_pollStatus.value != PollStatus.POLLING) {
                            Timber.i("Poll recovered into POLLING state")
                        }
                        _pollStatus.value = PollStatus.POLLING

                        val telemetry = buildVehicleTelemetry(
                            timestampMs = now,
                            rapid = rapid,
                            uds = carriedUds,
                            chargingState = chargingState
                        )

                        val rowId = telemetryDao.insert(telemetry)
                        if (!freshCells.isNullOrEmpty()) {
                            cellReadingDao.insertAll(
                                freshCells.mapIndexed { i, mv ->
                                    CellReading(telemetryId = rowId, cellIndex = i, voltage = mv.toFloat())
                                }
                            )
                        }

                        _obdLiveTelemetry.value = telemetry
                        _roomCachedTelemetry.value = telemetry
                        haClient?.pushTelemetry(telemetry)
                        slowTick++
                    }

                } catch (e: TimeoutCancellationException) {
                    consecutiveFailures++
                    _pollFailCount.value = consecutiveFailures
                    if (_pollStatus.value != PollStatus.ECU_UNREACHABLE) {
                        Timber.w("Poll entering ECU_UNREACHABLE after timeout: ${e.message}")
                        _pollStatus.value = PollStatus.ECU_UNREACHABLE
                    }
                } catch (e: kotlinx.coroutines.CancellationException) {
                    throw e
                } catch (e: Exception) {
                    Timber.e(e, "Poll cycle exception: ${e::class.simpleName}: ${e.message}")
                    consecutiveFailures++
                    _pollFailCount.value = consecutiveFailures
                    if (_pollStatus.value != PollStatus.ECU_UNREACHABLE) {
                        Timber.w("Poll entering ECU_UNREACHABLE after exception: ${e::class.simpleName}")
                        _pollStatus.value = PollStatus.ECU_UNREACHABLE
                    }
                }

                val delayMs = when (_pollStatus.value) {
                    PollStatus.POLLING -> NORMAL_DELAY_MS
                    PollStatus.VEHICLE_OFF -> VEHICLE_OFF_DELAY_MS
                    PollStatus.ECU_UNREACHABLE -> ECU_UNREACHABLE_DELAY_MS
                }
                delay(delayMs)
            }

            Timber.i("Polling loop ended")
        }
    }

    // ---- UDS DID block (cells / 12V / TPMS / charging / health) ----

    /** Everything one UDS poll cycle can return; each field null if its read failed. */
    data class UdsRead(
        val cells: List<Int>? = null,
        val aux: ObdParser.AuxBattery? = null,
        val tpms: ObdParser.Tpms? = null,
        val session: ObdParser.ChargeSession? = null,
        val evse: ObdParser.EvseInfo? = null,
        val targets: ObdParser.ChargeTargets? = null,
        val lifetime: ObdParser.LifetimeCharging? = null,
        val isolationKohm: Int? = null,
        val bmsMain: BmsParsers.BmsMain? = null,
        val bmsStatus: BmsParsers.BmsStatus? = null,
        val vcu: VehicleParsers.VcuStatus? = null,
        val motor: VehicleParsers.MotorData? = null,
        val hvac: VehicleParsers.HvacData? = null,
        val cluster: VehicleParsers.ClusterData? = null,
        val clusterTrips: VehicleParsers.ClusterTrips? = null,
        val doors: VehicleParsers.DoorState? = null,
        val esc: VehicleParsers.EscData? = null,
        val usableCapacityKwh: Float? = null
    )

    /**
     * Reads the extended multi-ECU UDS DID block using [EcuConfig] + [withEcu] so
     * non-7Ex ECUs (`7A0`, `7B3`, `7C6`, `770`, `730`, `744`) get explicit `ATCRA`
     * receive filters (and `"1003"` extended sessions where required) with per-ECU
     * fault isolation and guaranteed `ATAR` + `ATSH7DF` restoration in `finally`.
     */
    private suspend fun readExtendedBlock(
        t: ObdTransport,
        charging: Boolean,
        preReadMain: BmsParsers.BmsMain? = null,
        preReadStatus: BmsParsers.BmsStatus? = null
    ): UdsRead {
        var result = UdsRead()
        try {
            // ---- BMS @ 7E4: cells + lifetime (+ main/status if not pre-read) ----
            var bmsMain: BmsParsers.BmsMain? = preReadMain
            var bmsStatus: BmsParsers.BmsStatus? = preReadStatus
            t.withEcu(EcuConfig.BMS) {
                if (bmsMain == null) {
                    bmsMain = readPid(IoniqPids.Bms.MAIN)?.let(BmsParsers::parseMain)
                }
                if (bmsStatus == null) {
                    bmsStatus = readPid(IoniqPids.Bms.STATUS)?.let(BmsParsers::parseStatus)
                }
                val blocks = listOf(
                    IoniqPids.Bms.CELLS_1, IoniqPids.Bms.CELLS_2, IoniqPids.Bms.CELLS_3,
                    IoniqPids.Bms.CELLS_4, IoniqPids.Bms.CELLS_5, IoniqPids.Bms.CELLS_6
                ).mapNotNull { pid -> readPid(pid)?.let(ObdParser::parseCellBlock) }
                val rawCells = if (blocks.sumOf { it.size } >= 90) blocks.flatten() else null
                val cells = rawCells?.let { list ->
                    val expectedCount = bmsMain?.cellCount
                    if (expectedCount != null && expectedCount < list.size) list.take(expectedCount) else list
                }
                val isolation = bmsMain?.insulationResistanceKohm
                    ?: readPid(ObdPids.HV_ISOLATION)?.let(ObdParser::parseIsolationResistance)
                val lifetime = readPid(IoniqPids.Bms.LIFETIME)?.let(ObdParser::parseLifetimeCharging)
                result = result.copy(
                    bmsMain = bmsMain, bmsStatus = bmsStatus,
                    cells = cells, isolationKohm = isolation, lifetime = lifetime
                )
            }

            // ---- VIN detection: once, after the first successful BMS read ----
            if (vin == null && bmsMain != null) {
                t.withEcu(EcuConfig.VCU) {
                    val vinRaw = readPid("22F190")
                    val decoded = VinDecoder.decode(ObdParser.extractVin(vinRaw))
                    if (decoded != null && decoded.valid) {
                        vin = decoded.vin
                        Timber.i("VIN detected: ${decoded.vin}")
                    }
                }
            }

            // ---- ICCU @ 7E5: 12V aux with facelift DID detection ----
            val aux12v = t.withEcu(EcuConfig.ICCU) {
                var parsed: ObdParser.AuxBattery? = null
                for (did in IccuPids.candidates(prefs, vin)) {
                    val raw = readPid(did)
                    if (raw != null) {
                        parsed = ObdParser.parseAuxBattery(raw)
                        if (parsed != null) {
                            IccuPids.noteSuccess(prefs, vin, did)
                            break
                        }
                    }
                }
                parsed
            }
            result = result.copy(aux = aux12v)

            // ---- BCM / TPMS @ 7A0 → 7A8 ----
            val tpms = t.withEcu(EcuConfig.BCM) {
                readPid(ObdPids.TPMS)?.let(ObdParser::parseTpms)
            }
            result = result.copy(tpms = tpms)

            // ---- VCU (7E2) + Motor (7E3) + HVAC (7B3 → 7BB) ----
            val driveClimate = t.readDriveClimate()
            result = result.copy(vcu = driveClimate.vcu, motor = driveClimate.motor, hvac = driveClimate.hvac)

            // ---- Cluster @ 7C6 → 7CE ----
            t.withEcu(EcuConfig.CLUSTER) {
                result = result.copy(
                    cluster = readPid(IoniqPids.Cluster.MAIN)?.let(VehicleParsers::parseCluster),
                    clusterTrips = readPid(IoniqPids.Cluster.TRIPS)?.let(VehicleParsers::parseClusterTrips)
                )
            }

            // ---- Body @ 770 → 778 (extended session 1003 handled by withEcu) ----
            val doors = t.withEcu(EcuConfig.BODY) {
                readPid(IoniqPids.Body.DOORS)?.let(VehicleParsers::parseDoors)
            }
            result = result.copy(doors = doors)

            // ---- ESC @ 730 → 738 ----
            val esc = t.withEcu(EcuConfig.ESC) {
                readPid(IoniqPids.Esc.DYNAMICS)?.let(VehicleParsers::parseEsc)
            }
            result = result.copy(esc = esc)

            // ---- VCMS / CCS @ 744 → 74C (extended session 1003, only while charging) ----
            if (charging) {
                t.withEcu(EcuConfig.VCMS) {
                    result = result.copy(
                        session = readPid(ObdPids.CHARGE_CONTROLLER)?.let(ObdParser::parseChargeController),
                        evse = readPid(ObdPids.EVSE_INFO)?.let(ObdParser::parseEvseInfo),
                        targets = readPid(ObdPids.CHARGE_TARGETS)?.let(ObdParser::parseChargeTargets)
                    )
                }
            }

            // ---- Capacity calibrator: feed SOC + remaining energy (+ SOH) ----
            val soc = bmsMain?.socBms ?: bmsStatus?.displayedSoc
            val remaining = bmsStatus?.remainingEnergyKwh
            val soh = bmsStatus?.soh
            val currentVin = vin
            if (soc != null && remaining != null && currentVin != null) {
                val cap = CapacityCalibrator.observe(prefs, currentVin, soc, remaining, soh)
                result = result.copy(usableCapacityKwh = cap)
            }
        } catch (e: TimeoutCancellationException) {
            Timber.w("Extended block timed out: ${e.message}")
        } catch (e: kotlinx.coroutines.CancellationException) {
            throw e
        } catch (e: Exception) {
            Timber.w(e, "Extended block read failed")
        } finally {
            runCatching {
                t.sendCommand(ObdPids.FILTER_AUTO, timeoutMs = 2000)
                t.sendCommand(ObdPids.HDR_DEFAULT, timeoutMs = 2000)
            }
        }
        return result
    }

    // ---- Home Assistant Integration ----

    private val haPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "ha_config_encrypted",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private fun migrateLegacyHaConfig() {
        val legacy = context.getSharedPreferences("ha_config", Context.MODE_PRIVATE)
        val url = legacy.getString("ha_ws_url", null)
        val token = legacy.getString("ha_token", null)
        if (url == null && token == null) return
        val enc = haPrefs
        if (enc.contains("ha_ws_url") || enc.contains("ha_token")) {
            legacy.edit().clear().apply()
            return
        }
        enc.edit()
            .putString("ha_ws_url", url)
            .putString("ha_token", token)
            .apply()
        legacy.edit().clear().apply()
        Timber.i("Migrated legacy HA config to encrypted storage")
    }

    private fun initHaClient() {
        migrateLegacyHaConfig()
        val prefs = haPrefs
        val url = prefs.getString("ha_ws_url", null)?.takeIf { it.isNotBlank() } ?: return
        val token = prefs.getString("ha_token", null)?.takeIf { it.isNotBlank() } ?: return
        _haConfiguredUrl.value = url

        if (haClient != null) return

        haClient = HomeAssistantClient(url, token, _haEntityPrefix.value).also { client ->
            haCollectorJob?.cancel()
            haCollectorJob = scope.launch {
                launch {
                    client.state.collect { st ->
                        _haState.value = st
                        Timber.d("HA state: $st")
                    }
                }
                launch {
                    client.remoteSnapshot.collect { snap ->
                        _haRemoteSnapshot.value = snap
                    }
                }
                launch {
                    client.incomingCommands.collect { cmd ->
                        Timber.i("HA command received: ${cmd.action}")
                        when (cmd.action.lowercase()) {
                            "disconnect" -> disconnect()
                            "reconnect" -> reconnect()
                            "start_scan" -> startScan()
                            "stop_scan" -> stopScan()
                        }
                    }
                }
            }
            client.connect()
        }
    }

    /**
     * Configure Home Assistant connection (called from Settings screen).
     */
    fun configureHomeAssistant(wsUrl: String, token: String, entityPrefix: String = _haEntityPrefix.value) {
        val normalizedUrl = HomeAssistantClient.normalizeWsUrl(wsUrl)
        val trimmedToken = token.trim()
        // If user edited only the URL and left token blank while a token is already stored, reuse stored token.
        val effectiveToken = trimmedToken.ifBlank { haPrefs.getString("ha_token", "") ?: "" }

        haPrefs.edit()
            .putString("ha_ws_url", normalizedUrl)
            .putString("ha_token", effectiveToken)
            .putString("ha_entity_prefix", entityPrefix)
            .apply()
        _haConfiguredUrl.value = normalizedUrl.ifBlank { null }
        _haEntityPrefix.value = entityPrefix

        haCollectorJob?.cancel()
        haCollectorJob = null
        haClient?.release()
        haClient = null
        _haState.value = HomeAssistantClient.HaState.DISCONNECTED
        initHaClient()
    }

    fun disconnectHomeAssistant() {
        haCollectorJob?.cancel()
        haCollectorJob = null
        haClient?.release()
        haClient = null
        haPrefs.edit().clear().apply()
        _haConfiguredUrl.value = null
        _haState.value = HomeAssistantClient.HaState.DISCONNECTED
        _haRemoteSnapshot.value = null
    }

    // ---- Remote telemetry & command actions (Bluelink / Home Assistant) ----

    /** True when a remote snapshot carries no meaningful telemetry fields (skip caching it). */
    private fun isAllNullTelemetry(t: VehicleTelemetry): Boolean =
        t.soc == null && t.soh == null && t.batteryVoltage == null &&
            t.batteryCurrent == null && t.odometer == null &&
            t.auxBatteryVoltage == null && t.auxBatterySoc == null &&
            t.cellVoltageMin == null && t.cellVoltageMax == null &&
            t.bmsSoc == null && t.clusterRange == null

    fun evaluateWakeCooldown(): WakeCooldownGuard.Decision {
        val current = _vehicleState.value
        return bluelinkClient.evaluateWakeGuard(current?.auxBatterySoc, current?.auxBatteryVoltage)
    }

    fun syncRemoteStatus(forceWake: Boolean) {
        if (_connectionState.value == ObdTransport.ConnectionState.CONNECTED) return
        scope.launch {
            _isRemoteSyncing.value = true
            try {
                if (forceWake) {
                    when (val decision = evaluateWakeCooldown()) {
                        is WakeCooldownGuard.Decision.CooldownActive -> {
                            _remoteCommandStatus.value = RemoteCommandStatus(
                                lastMessage = "Wake cooldown active (${decision.remainingSeconds}s remaining)",
                                isError = true,
                                timestampMs = System.currentTimeMillis()
                            )
                            return@launch
                        }
                        is WakeCooldownGuard.Decision.LowAuxBattery -> {
                            _remoteCommandStatus.value = RemoteCommandStatus(
                                lastMessage = decision.reason,
                                isError = true,
                                timestampMs = System.currentTimeMillis()
                            )
                            return@launch
                        }
                        WakeCooldownGuard.Decision.Allowed -> Unit
                    }
                }

                val ha = haClient
                if (_haState.value == HomeAssistantClient.HaState.AUTHENTICATED &&
                    ha != null && _haRemoteSnapshot.value != null
                ) {
                    if (forceWake) bluelinkClient.recordExternalForceWake()
                    val ok = ha.requestKiaUvoRefresh(forceWake)
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        lastMessage = if (ok) {
                            if (forceWake) "Vehicle wake requested via Home Assistant" else "Synced cached state from Home Assistant"
                        } else "Home Assistant refresh failed",
                        isError = !ok,
                        timestampMs = System.currentTimeMillis()
                    )
                    return@launch
                }

                val cur = _vehicleState.value
                bluelinkClient.syncStatus(forceWake, cur?.auxBatterySoc, cur?.auxBatteryVoltage)
                    .onSuccess { snap ->
                        if (!isAllNullTelemetry(snap.telemetry)) {
                            telemetryDao.insert(snap.telemetry)
                            _roomCachedTelemetry.value = snap.telemetry
                        }
                        _remoteCommandStatus.value = RemoteCommandStatus(
                            lastMessage = if (forceWake) "Vehicle awake — Bluelink refreshed" else "Synced cached Bluelink status",
                            isError = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    }
                    .onFailure { err ->
                        _remoteCommandStatus.value = RemoteCommandStatus(
                            lastMessage = err.message ?: "Bluelink sync failed",
                            isError = true,
                            timestampMs = System.currentTimeMillis()
                        )
                    }
            } finally {
                _isRemoteSyncing.value = false
            }
        }
    }

    fun executeRemoteCommand(command: RemoteCommand) {
        scope.launch {
            _remoteCommandStatus.value = RemoteCommandStatus(inFlight = command)
            val ha = haClient
            if (_haState.value == HomeAssistantClient.HaState.AUTHENTICATED &&
                ha != null && _haRemoteSnapshot.value != null
            ) {
                val ok = ha.executeRemoteCommand(command)
                _remoteCommandStatus.value = RemoteCommandStatus(
                    inFlight = null,
                    lastMessage = if (ok) "${command.label} sent via Home Assistant" else "${command.label} failed on Home Assistant",
                    isError = !ok,
                    timestampMs = System.currentTimeMillis()
                )
                if (ok) ha.requestKiaUvoRefresh(forceWake = false)
                return@launch
            }

            bluelinkClient.executeCommand(command)
                .onSuccess { msg ->
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        inFlight = null,
                        lastMessage = msg,
                        isError = false,
                        timestampMs = System.currentTimeMillis()
                    )
                }
                .onFailure { err ->
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        inFlight = null,
                        lastMessage = err.message ?: "${command.label} failed",
                        isError = true,
                        timestampMs = System.currentTimeMillis()
                    )
                }
        }
    }

    fun signOutBluelink() {
        bluelinkClient.signOut()
    }

    // ---- Classic (paired) Bluetooth devices & in-app pairing ----

    val pairedClassicDevices: StateFlow<List<BluetoothDevice>>
        get() = classicProvider.pairedDevices

    fun refreshPairedDevices() {
        classicProvider.refresh()
    }

    fun pair(device: BluetoothDevice): Boolean {
        classicProvider.startListening()
        return classicProvider.pair(device).also {
            if (it) Timber.i("Bonding started for ${device.address}")
        }
    }

    // ---- Lifecycle ----

    fun destroy() {
        pollJob?.cancel()
        pollStartJob?.cancel()
        pollStopJob?.cancel()
        scanner.stopScan()
        classicProvider.stopListening()
        transport?.release()
        transport = null
        transportFlowsMirrorJob?.cancel()
        haCollectorJob?.cancel()
        haClient?.release()
        combineCollectorJob?.cancel()
        scope.cancel()
    }
}
