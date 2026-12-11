package com.ioniq.ha

import com.ioniq.bluelink.RemoteCommand
import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.*
import kotlinx.coroutines.flow.*
import okhttp3.*
import org.json.JSONObject
import timber.log.Timber
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicInteger
import kotlin.math.roundToInt

/**
 * Home Assistant WebSocket client for:
 * 1. Streaming vehicle telemetry TO Home Assistant as `ioniq_telemetry` events
 * 2. Receiving commands FROM Home Assistant (`ioniq_command` events)
 *
 * Protocol: HA WebSocket API (https://developers.home-assistant.io/docs/api/websocket)
 */
class HomeAssistantClient(
    rawUrl: String,                     // e.g. "ws://homeassistant.local:8123/api/websocket" or "http://192.168.50.69:8123"
    private val longLivedToken: String, // HA long-lived access token
    kiaUvoEntityPrefix: String = ""
) {
    enum class HaState { DISCONNECTED, CONNECTING, AUTHENTICATED, ERROR }

    val baseUrl: String = normalizeWsUrl(rawUrl)

    private val _state = MutableStateFlow(HaState.DISCONNECTED)
    val state: StateFlow<HaState> = _state.asStateFlow()

    private val clientScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private var webSocket: WebSocket? = null
    private var reconnectJob: Job? = null
    private val messageId = AtomicInteger(1)

    private val httpClient = OkHttpClient.Builder()
        .pingInterval(java.time.Duration.ofSeconds(30))
        .build()

    private val _incomingCommands = MutableSharedFlow<HaCommand>(replay = 0)
    val incomingCommands: SharedFlow<HaCommand> = _incomingCommands.asSharedFlow()

    private val kiaUvoMapper = HaKiaUvoMapper(kiaUvoEntityPrefix)
    private val _remoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val remoteSnapshot: StateFlow<RemoteVehicleSnapshot?> = _remoteSnapshot.asStateFlow()

    @Volatile private var getStatesRequestId: Int = -1
    private val pendingServiceCalls = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()

    private var reconnectAttempts = 0
    private val maxReconnectAttempts = 15
    @Volatile private var authRejected = false

    data class HaCommand(val action: String, val payload: Map<String, Any?>)

    companion object {
        /**
         * Normalize user-entered HA URLs (`http://`, `https://`, bare `host:8123`, or `ws(s)://`)
         * into a canonical `ws(s)://<host>/api/websocket` endpoint.
         */
        fun normalizeWsUrl(rawUrl: String): String {
            val trimmed = rawUrl.trim().trimEnd('/')
            if (trimmed.isEmpty()) return ""

            val withScheme = when {
                trimmed.startsWith("ws://", ignoreCase = true) -> "ws://" + trimmed.substring(5)
                trimmed.startsWith("wss://", ignoreCase = true) -> "wss://" + trimmed.substring(6)
                trimmed.startsWith("http://", ignoreCase = true) -> "ws://" + trimmed.substring(7)
                trimmed.startsWith("https://", ignoreCase = true) -> "wss://" + trimmed.substring(8)
                else -> "ws://$trimmed"
            }

            val schemeEnd = withScheme.indexOf("://") + 3
            val pathStart = withScheme.indexOf('/', schemeEnd)
            return if (pathStart < 0) {
                "$withScheme/api/websocket"
            } else {
                val path = withScheme.substring(pathStart)
                if (path.isEmpty() || path == "/") {
                    "${withScheme.substring(0, pathStart)}/api/websocket"
                } else {
                    withScheme
                }
            }
        }

        private fun round2(v: Float): Double = (v * 100.0).roundToInt() / 100.0
        private fun round1(v: Float): Double = (v * 10.0).roundToInt() / 10.0

        /**
         * Build a clean, non-null, float-rounded telemetry map for Home Assistant's
         * `ioniq_telemetry` event payload (pure Kotlin map for deterministic unit testing).
         */
        internal fun buildTelemetryPayloadMap(telemetry: VehicleTelemetry): Map<String, Any> = buildMap {
            fun putF1(key: String, v: Float?) { if (v != null) put(key, round1(v)) }
            fun putF2(key: String, v: Float?) { if (v != null) put(key, round2(v)) }
            fun putInt(key: String, v: Int?) { if (v != null) put(key, v) }
            fun putLong(key: String, v: Long?) { if (v != null) put(key, v) }
            fun putBool(key: String, v: Boolean?) { if (v != null) put(key, v) }

            // Core HV pack vitals
            putF1("soc", telemetry.soc)
            putF1("bms_soc", telemetry.bmsSoc)
            putF1("soh", telemetry.soh)
            putF2("usable_capacity_kwh", telemetry.usableCapacityKwh)
            putF2("remaining_energy_kwh", telemetry.remainingEnergyKwh)
            putF1("battery_voltage", telemetry.batteryVoltage)
            putF1("battery_current", telemetry.batteryCurrent)
            put("charging_state", telemetry.chargingState.name)
            putF2("charge_power_kw", telemetry.chargePower)
            putF2("max_charge_power_kw", telemetry.maxChargePowerKw)
            putF2("max_discharge_power_kw", telemetry.maxDischargePowerKw)

            // Thermal
            putF1("battery_temp_c", telemetry.batteryTempMax)
            putF1("battery_temp_min_c", telemetry.batteryTempMin)
            putF1("inlet_temp_c", telemetry.inletTemp)
            putF1("ambient_temp_c", telemetry.ambientTemp)
            putInt("heater_status", telemetry.heaterStatus)
            putF2("heater_power_kw", telemetry.heaterPowerKw)

            // Cells & HV isolation
            putInt("cell_voltage_min_mv", telemetry.cellVoltageMin)
            putInt("cell_voltage_max_mv", telemetry.cellVoltageMax)
            if (telemetry.cellVoltageMin != null && telemetry.cellVoltageMax != null) {
                put("cell_voltage_delta_mv", telemetry.cellVoltageMax - telemetry.cellVoltageMin)
            }
            putInt("isolation_resistance_kohm", telemetry.isolationResistanceKohm)

            // 12V auxiliary battery
            putF2("aux_12v_voltage", telemetry.auxBatteryVoltage)
            putF2("aux_12v_current", telemetry.auxBatteryCurrent)
            putF1("aux_12v_soc", telemetry.auxBatterySoc)
            putF1("aux_12v_temp_c", telemetry.auxBatteryTemp)

            // TPMS
            putF1("tpms_fl_psi", telemetry.tpmsFlPsi)
            putF1("tpms_fr_psi", telemetry.tpmsFrPsi)
            putF1("tpms_rl_psi", telemetry.tpmsRlPsi)
            putF1("tpms_rr_psi", telemetry.tpmsRrPsi)
            putF1("tpms_fl_temp_c", telemetry.tpmsFlTemp)
            putF1("tpms_fr_temp_c", telemetry.tpmsFrTemp)
            putF1("tpms_rl_temp_c", telemetry.tpmsRlTemp)
            putF1("tpms_rr_temp_c", telemetry.tpmsRrTemp)

            // Drive, motor, cluster & HVAC
            putF1("odometer_km", telemetry.odometer)
            putInt("range_km", telemetry.clusterRange)
            putF1("speed_kmh", telemetry.vcuSpeed ?: telemetry.clusterDisplaySpeed)
            putInt("gear", telemetry.vcuGear)
            putBool("ready", telemetry.vcuReady)
            putF1("motor_stator_temp_c", telemetry.motorStatorTemp)
            putF1("motor_inverter_temp_c", telemetry.motorInverterTemp)
            putF1("hvac_cabin_temp_c", telemetry.hvacCabinTemp)

            // Doors / closures
            putBool("door_driver_open", telemetry.doorDriverOpen)
            putBool("door_passenger_open", telemetry.doorPassengerOpen)
            putBool("door_rear_left_open", telemetry.doorRearLeftOpen)
            putBool("door_rear_right_open", telemetry.doorRearRightOpen)
            putBool("hood_open", telemetry.hoodOpen)
            putBool("tailgate_open", telemetry.tailgateOpen)

            // Active charging session & cumulative / lifetime counters
            putF2("evse_max_power_kw", telemetry.evseMaxPowerKw)
            putF2("evse_session_energy_kwh", telemetry.evseSessionEnergyKwh)
            putInt("charge_time_remaining_min", telemetry.chargeTimeRemainingMin)
            putF1("cumulative_charge_kwh", telemetry.cumulativeEnergyCharged)
            putF1("cumulative_discharge_kwh", telemetry.cumulativeEnergyDischarged)
            putLong("ac_charge_count", telemetry.acChargeCount)
            putLong("dc_charge_count", telemetry.dcChargeCount)
            putLong("ac_charge_energy_kwh", telemetry.acChargeEnergyKwh)
            putLong("dc_charge_energy_kwh", telemetry.dcChargeEnergyKwh)

            put("timestamp", telemetry.timestamp)
        }
    }

    /**
     * Connect to Home Assistant WebSocket API.
     */
    fun connect() {
        reconnectJob?.cancel()
        authRejected = false
        clientScope.launch {
            if (baseUrl.isBlank() || longLivedToken.isBlank()) {
                Timber.w("HA WebSocket URL or token is blank — skipping connect")
                _state.value = HaState.ERROR
                return@launch
            }

            val request = try {
                Request.Builder().url(baseUrl).build()
            } catch (e: IllegalArgumentException) {
                Timber.e(e, "Invalid HA WebSocket URL: $baseUrl")
                _state.value = HaState.ERROR
                return@launch
            }

            _state.value = HaState.CONNECTING
            Timber.i("Connecting to HA WebSocket: $baseUrl")
            runCatching { webSocket?.cancel() }

            webSocket = httpClient.newWebSocket(request, object : WebSocketListener() {

                override fun onOpen(webSocket: WebSocket, response: Response) {
                    Timber.i("HA WebSocket opened — waiting for auth_required")
                    reconnectAttempts = 0
                }

                override fun onMessage(webSocket: WebSocket, text: String) {
                    try {
                        handleMessage(JSONObject(text))
                    } catch (e: Exception) {
                        Timber.e(e, "Error parsing HA message")
                    }
                }

                override fun onClosing(webSocket: WebSocket, code: Int, reason: String) {
                    Timber.i("HA WebSocket closing: $code $reason")
                    if (!authRejected) _state.value = HaState.DISCONNECTED
                }

                override fun onClosed(webSocket: WebSocket, code: Int, reason: String) {
                    Timber.i("HA WebSocket closed: $code $reason")
                    if (authRejected) {
                        _state.value = HaState.ERROR
                        return
                    }
                    _state.value = HaState.DISCONNECTED
                    if (code != 1000) scheduleReconnect()
                }

                override fun onFailure(webSocket: WebSocket, t: Throwable, response: Response?) {
                    Timber.e(t, "HA WebSocket failure")
                    _state.value = HaState.ERROR
                    if (!authRejected) scheduleReconnect()
                }
            })
        }
    }

    private fun handleMessage(json: JSONObject) {
        when (json.optString("type")) {
            "auth_required" -> {
                sendJson(JSONObject().apply {
                    put("type", "auth")
                    put("access_token", longLivedToken)
                })
            }
            "auth_ok" -> {
                _state.value = HaState.AUTHENTICATED
                Timber.i("HA WebSocket authenticated")
                subscribeToEvents()
                requestAllStates()
            }
            "auth_invalid" -> {
                authRejected = true
                Timber.e("HA auth invalid: ${json.optString("message")}")
                _state.value = HaState.ERROR
                webSocket?.close(1008, "Auth invalid")
            }
            "event" -> parseEvent(json)
            "result" -> {
                val id = json.optInt("id", -1)
                val success = json.optBoolean("success", false)
                if (id == getStatesRequestId && success) {
                    json.optJSONArray("result")?.let { arr ->
                        kiaUvoMapper.applyFullStates(arr)?.let { _remoteSnapshot.value = it }
                    }
                }
                pendingServiceCalls.remove(id)?.complete(success)
            }
        }
    }

    private fun subscribeToEvents() {
        sendJson(JSONObject().apply {
            put("id", messageId.getAndIncrement())
            put("type", "subscribe_events")
            put("event_type", "ioniq_command")
        })
        sendJson(JSONObject().apply {
            put("id", messageId.getAndIncrement())
            put("type", "subscribe_events")
            put("event_type", "state_changed")
        })
    }

    fun requestAllStates() {
        if (_state.value != HaState.AUTHENTICATED) return
        val id = messageId.getAndIncrement()
        getStatesRequestId = id
        sendJson(JSONObject().apply {
            put("id", id)
            put("type", "get_states")
        })
    }

    private fun parseEvent(json: JSONObject) {
        val event = json.optJSONObject("event") ?: return
        val eventType = event.optString("event_type", "")
        val eventdata = event.optJSONObject("data") ?: return
        if (eventType == "state_changed") {
            kiaUvoMapper.applyStateChanged(eventdata)?.let { _remoteSnapshot.value = it }
            return
        }
        val action = eventdata.optString("action", "")
        val payload = mutableMapOf<String, Any?>()
        eventdata.keys().forEach { key ->
            if (key != "action") payload[key] = eventdata.opt(key)
        }
        if (action.isNotEmpty()) {
            clientScope.launch {
                _incomingCommands.emit(HaCommand(action, payload))
            }
        }
    }

    /**
     * Push vehicle telemetry to Home Assistant as an `ioniq_telemetry` event.
     */
    fun pushTelemetry(telemetry: VehicleTelemetry) {
        if (_state.value != HaState.AUTHENTICATED) return

        val msgId = messageId.getAndIncrement()
        val payloadMap = buildTelemetryPayloadMap(telemetry)

        sendJson(JSONObject().apply {
            put("id", msgId)
            put("type", "fire_event")
            put("event_type", "ioniq_telemetry")
            put("event_data", JSONObject(payloadMap))
        })
    }

    suspend fun callHaService(
        domain: String,
        service: String,
        serviceData: JSONObject = JSONObject(),
        timeoutMs: Long = 20_000L
    ): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        val id = messageId.getAndIncrement()
        val deferred = CompletableDeferred<Boolean>()
        pendingServiceCalls[id] = deferred
        sendJson(JSONObject().apply {
            put("id", id)
            put("type", "call_service")
            put("domain", domain)
            put("service", service)
            put("service_data", serviceData)
        })
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (_: Exception) {
            pendingServiceCalls.remove(id)
            false
        }
    }

    suspend fun requestKiaUvoRefresh(forceWake: Boolean): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        if (!forceWake) {
            requestAllStates()
            val entityId = kiaUvoMapper.batteryLevelEntityId ?: return true
            callHaService("homeassistant", "update_entity", JSONObject().put("entity_id", entityId))
            delay(1500)
            requestAllStates()
            return true
        }
        val ok = callHaService("kia_uvo", "force_update", JSONObject())
        if (ok) {
            delay(2000)
            requestAllStates()
        }
        return ok
    }

    suspend fun executeRemoteCommand(command: RemoteCommand): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        return when (command) {
            RemoteCommand.Lock -> {
                val lockId = kiaUvoMapper.lockEntityId
                if (lockId != null) callHaService("lock", "lock", JSONObject().put("entity_id", lockId))
                else callHaService("kia_uvo", "lock")
            }
            RemoteCommand.Unlock -> {
                val lockId = kiaUvoMapper.lockEntityId
                if (lockId != null) callHaService("lock", "unlock", JSONObject().put("entity_id", lockId))
                else callHaService("kia_uvo", "unlock")
            }
            is RemoteCommand.StartClimate -> callHaService(
                "kia_uvo",
                "start_climate",
                JSONObject()
                    .put("climate", true)
                    .put("temperature", command.targetTempCelsius.toDouble())
                    .put("defrost", command.defrost)
            )
            RemoteCommand.StopClimate -> callHaService("kia_uvo", "stop_climate")
            RemoteCommand.StartCharge -> callHaService("kia_uvo", "start_charge")
            RemoteCommand.StopCharge -> callHaService("kia_uvo", "stop_charge")
        }
    }

    private fun sendJson(json: JSONObject) {
        webSocket?.send(json.toString())
        Timber.v("HA → ${json.optString("type")}")
    }

    private fun scheduleReconnect() {
        if (authRejected) return
        if (reconnectAttempts >= maxReconnectAttempts) {
            Timber.w("HA reconnect giving up after $maxReconnectAttempts attempts")
            _state.value = HaState.ERROR
            return
        }
        reconnectAttempts++
        val delayMs = (5000L * (1L shl (reconnectAttempts - 1).coerceAtMost(5))).coerceAtMost(30000L)
        Timber.i("HA reconnect attempt $reconnectAttempts/$maxReconnectAttempts in ${delayMs}ms")
        reconnectJob?.cancel()
        reconnectJob = clientScope.launch {
            delay(delayMs)
            if (_state.value != HaState.AUTHENTICATED && !authRejected) {
                connect()
            }
        }
    }

    fun disconnect() {
        reconnectJob?.cancel()
        reconnectJob = null
        webSocket?.close(1000, "User disconnect")
        webSocket = null
        _state.value = HaState.DISCONNECTED
    }

    fun release() {
        disconnect()
        httpClient.dispatcher.executorService.shutdown()
        clientScope.cancel()
    }
}
