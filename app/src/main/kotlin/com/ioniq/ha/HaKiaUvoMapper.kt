package com.ioniq.ha

import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Stateful aggregator over Home Assistant `kia_uvo` entities (populated via `get_states`
 * and kept live via `state_changed` WebSocket events).
 */
class HaKiaUvoMapper(
    preferredPrefix: String = ""
) {
    private val normalizedPrefix: String = preferredPrefix.trim().lowercase()
        .removePrefix("sensor.")
        .removeSuffix("_")

    private data class EntityRecord(
        val entityId: String,
        val state: String,
        val unit: String?,
        val lastUpdatedMs: Long?
    )

    private val entities = LinkedHashMap<String, EntityRecord>()

    @Volatile
    var vehicleSlug: String? = normalizedPrefix.takeIf { it.isNotBlank() }
        private set

    val lockEntityId: String?
        get() = vehicleSlug?.let { slug ->
            listOf("lock.${slug}_door_lock", "lock.${slug}_lock").firstOrNull { entities.containsKey(it) }
        }

    val batteryLevelEntityId: String?
        get() = vehicleSlug?.let { slug -> "sensor.${slug}_ev_battery_level" }

    @Synchronized
    fun applyFullStates(statesArray: JSONArray): RemoteVehicleSnapshot? {
        entities.clear()
        for (i in 0 until statesArray.length()) {
            val obj = statesArray.optJSONObject(i) ?: continue
            upsertEntity(obj)
        }
        resolveSlugIfNeeded()
        return buildSnapshotLocked()
    }

    @Synchronized
    fun applyStateChanged(eventData: JSONObject): RemoteVehicleSnapshot? {
        val newState = eventData.optJSONObject("new_state") ?: return null
        val entityId = newState.optString("entity_id", "")
        val slug = vehicleSlug
        if (slug != null && !entityId.contains(slug)) return null
        upsertEntity(newState)
        if (slug == null) resolveSlugIfNeeded()
        return if (vehicleSlug != null && entityId.contains(vehicleSlug!!)) {
            buildSnapshotLocked()
        } else null
    }

    private fun upsertEntity(stateObj: JSONObject) {
        val id = stateObj.optString("entity_id", "").lowercase()
        if (id.isBlank()) return
        val st = stateObj.optString("state", "")
        val unit = stateObj.optJSONObject("attributes")?.optString("unit_of_measurement", "").takeIf { it?.isNotBlank() == true }
        val updated = stateObj.optString("last_updated", "").takeIf { it.isNotBlank() }?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        }
        entities[id] = EntityRecord(id, st, unit, updated)
    }

    private fun resolveSlugIfNeeded() {
        if (!vehicleSlug.isNullOrBlank()) return
        val match = entities.keys.firstOrNull { it.startsWith("sensor.") && it.endsWith("_ev_battery_level") }
            ?: return
        vehicleSlug = match.removePrefix("sensor.").removeSuffix("_ev_battery_level")
    }

    private fun buildSnapshotLocked(): RemoteVehicleSnapshot? {
        val slug = vehicleSlug ?: return null
        val socRec = entities["sensor.${slug}_ev_battery_level"] ?: return null
        val soc = socRec.state.toFloatOrNull() ?: return null

        fun floatVal(vararg suffixes: String): Pair<Float, String?>? {
            for (sfx in suffixes) {
                val r = entities["sensor.${slug}_$sfx"] ?: entities["number.${slug}_$sfx"] ?: continue
                val v = r.state.toFloatOrNull() ?: continue
                return v to r.unit
            }
            return null
        }

        fun boolBinary(vararg suffixes: String): Boolean? {
            for (sfx in suffixes) {
                val r = entities["binary_sensor.${slug}_$sfx"] ?: continue
                if (r.state == "on") return true
                if (r.state == "off") return false
            }
            return null
        }

        val soh = floatVal("ev_battery_soh", "soh")?.first
        val rangePair = floatVal("ev_range", "total_driving_range")
        val rangeKm = rangePair?.let { (v, u) ->
            if (u?.lowercase() in listOf("mi", "miles")) (v * 1.60934f).roundToInt() else v.roundToInt()
        }
        val odoPair = floatVal("odometer")
        val odoKm = odoPair?.let { (v, u) ->
            if (u?.lowercase() in listOf("mi", "miles")) v * 1.60934f else v
        }

        val isCharging = boolBinary("ev_battery_charge") == true
        val isPlugged = boolBinary("ev_battery_plug")
        val chargeKw = floatVal("ev_charging_power")?.first
        val remainMin = floatVal("ev_estimated_current_charge_duration")?.first?.roundToInt()?.takeIf { it > 0 }
        val auxSoc = floatVal("car_battery_level")?.first
        val acLimit = floatVal("ac_charging_limit")?.first?.roundToInt()
        val dcLimit = floatVal("dc_charging_limit")?.first?.roundToInt()

        val chargingState = when {
            isCharging && (chargeKw ?: 0f) > 22f -> ChargingState.CHARGING_DC
            isCharging -> ChargingState.CHARGING_AC
            else -> ChargingState.NOT_CHARGING
        }

        val lockState = lockEntityId?.let { entities[it]?.state }
        val isLocked = when (lockState) {
            "locked" -> true
            "unlocked" -> false
            else -> boolBinary("door_lock")?.not()
        }

        val updatedTimestampMs = entities["sensor.${slug}_last_updated_at"]?.state?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        } ?: socRec.lastUpdatedMs ?: System.currentTimeMillis()

        return RemoteVehicleSnapshot(
            telemetry = VehicleTelemetry(
                timestamp = updatedTimestampMs,
                soc = soc,
                soh = soh,
                odometer = odoKm,
                chargingState = chargingState,
                chargePower = chargeKw,
                chargeTimeRemainingMin = remainMin,
                auxBatterySoc = auxSoc,
                clusterRange = rangeKm,
                doorDriverOpen = boolBinary("front_left_door"),
                doorPassengerOpen = boolBinary("front_right_door"),
                doorRearLeftOpen = boolBinary("back_left_door", "rear_left_door"),
                doorRearRightOpen = boolBinary("back_right_door", "rear_right_door"),
                hoodOpen = boolBinary("hood"),
                tailgateOpen = boolBinary("trunk", "tailgate")
            ),
            isLocked = isLocked,
            isPluggedIn = isPlugged,
            isClimateOn = boolBinary("air_conditioner", "climate"),
            acChargeLimitPct = acLimit,
            dcChargeLimitPct = dcLimit,
            vehicleUpdatedEpochMs = updatedTimestampMs
        )
    }
}