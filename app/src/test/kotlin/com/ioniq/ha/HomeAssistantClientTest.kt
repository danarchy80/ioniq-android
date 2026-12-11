package com.ioniq.ha

import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import org.junit.Assert.*
import org.junit.Test

class HomeAssistantClientTest {

    @Test
    fun normalizesUserEnteredHomeAssistantUrls() {
        assertEquals(
            "ws://homeassistant.local:8123/api/websocket",
            HomeAssistantClient.normalizeWsUrl("http://homeassistant.local:8123")
        )
        assertEquals(
            "wss://ha.example.com/api/websocket",
            HomeAssistantClient.normalizeWsUrl("https://ha.example.com/")
        )
        assertEquals(
            "ws://192.168.50.69:8123/api/websocket",
            HomeAssistantClient.normalizeWsUrl("192.168.50.69:8123")
        )
        assertEquals(
            "wss://ha.example.com/custom/ws",
            HomeAssistantClient.normalizeWsUrl("wss://ha.example.com/custom/ws/")
        )
        assertEquals("", HomeAssistantClient.normalizeWsUrl("   "))
    }

    @Test
    fun buildsExpandedRoundedTelemetryPayloadOmittingNulls() {
        val telemetry = VehicleTelemetry(
            timestamp = 1700000000000L,
            soc = 78.5f,
            bmsSoc = 76.0f,
            soh = 99.4f,
            usableCapacityKwh = 74.126f,
            batteryVoltage = 742.3f,
            batteryCurrent = -150.2f,
            chargingState = ChargingState.CHARGING_DC,
            chargePower = 111.493f,
            cellVoltageMin = 3980,
            cellVoltageMax = 4000,
            isolationResistanceKohm = 1200,
            auxBatteryVoltage = 14.32f,
            tpmsFlPsi = 36.2f,
            clusterRange = 392,
            doorDriverOpen = false,
            tailgateOpen = true
        )

        val map = HomeAssistantClient.buildTelemetryPayloadMap(telemetry)
        assertEquals(78.5, map["soc"])
        assertEquals(76.0, map["bms_soc"])
        assertEquals(99.4, map["soh"])
        assertEquals(74.13, map["usable_capacity_kwh"])
        assertEquals("CHARGING_DC", map["charging_state"])
        assertEquals(111.49, map["charge_power_kw"])
        assertEquals(20, map["cell_voltage_delta_mv"])
        assertEquals(1200, map["isolation_resistance_kohm"])
        assertEquals(14.32, map["aux_12v_voltage"])
        assertEquals(36.2, map["tpms_fl_psi"])
        assertEquals(392, map["range_km"])
        assertEquals(false, map["door_driver_open"])
        assertEquals(true, map["tailgate_open"])
        assertFalse("Unset fields should be omitted rather than null", map.containsKey("evse_max_power_kw"))
    }
}
