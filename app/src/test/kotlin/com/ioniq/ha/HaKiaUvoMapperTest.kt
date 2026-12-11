package com.ioniq.ha

import com.ioniq.data.model.ChargingState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HaKiaUvoMapperTest {

    @Test
    fun discoversKiaUvoSlugConvertsUnitsAndAppliesStateChangedUpdates() {
        val mapper = HaKiaUvoMapper(preferredPrefix = "")
        val initialStates = JSONArray(
            """[
              {"entity_id":"sensor.ioniq_5_ev_battery_level","state":"76","attributes":{"unit_of_measurement":"%"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"sensor.ioniq_5_ev_range","state":"240","attributes":{"unit_of_measurement":"mi"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"sensor.ioniq_5_odometer","state":"15000","attributes":{"unit_of_measurement":"mi"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"binary_sensor.ioniq_5_ev_battery_charge","state":"on","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_ev_battery_plug","state":"on","attributes":{}},
              {"entity_id":"sensor.ioniq_5_ev_charging_power","state":"9.6","attributes":{"unit_of_measurement":"kW"}},
              {"entity_id":"sensor.ioniq_5_ev_estimated_current_charge_duration","state":"42","attributes":{"unit_of_measurement":"min"}},
              {"entity_id":"sensor.ioniq_5_car_battery_level","state":"89","attributes":{"unit_of_measurement":"%"}},
              {"entity_id":"lock.ioniq_5_door_lock","state":"locked","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_front_left_door","state":"off","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_trunk","state":"on","attributes":{}}
            ]"""
        )

        val snap = mapper.applyFullStates(initialStates)
        assertNotNull(snap)
        assertEquals("ioniq_5", mapper.vehicleSlug)
        assertEquals("lock.ioniq_5_door_lock", mapper.lockEntityId)
        assertEquals(76f, snap!!.telemetry.soc ?: 0f, 0.1f)
        // 240 mi -> 386 km
        assertEquals(386, snap.telemetry.clusterRange)
        // 15000 mi -> 24140.1 km
        assertEquals(24140.1f, snap.telemetry.odometer ?: 0f, 1.0f)
        assertEquals(ChargingState.CHARGING_AC, snap.telemetry.chargingState)
        assertEquals(9.6f, snap.telemetry.chargePower ?: 0f, 0.1f)
        assertEquals(42, snap.telemetry.chargeTimeRemainingMin)
        assertEquals(89f, snap.telemetry.auxBatterySoc ?: 0f, 0.1f)
        assertEquals(true, snap.isLocked)
        assertEquals(false, snap.telemetry.doorDriverOpen)
        assertEquals(true, snap.telemetry.tailgateOpen)

        // Incremental state_changed event updates SOC and lock state
        val updated = mapper.applyStateChanged(
            JSONObject("""{"entity_id":"lock.ioniq_5_door_lock","new_state":{"entity_id":"lock.ioniq_5_door_lock","state":"unlocked","attributes":{}}}""")
        )
        assertEquals(false, updated?.isLocked)
    }
}