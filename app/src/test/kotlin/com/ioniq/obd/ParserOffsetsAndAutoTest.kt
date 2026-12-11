package com.ioniq.obd

import com.ioniq.auto.AutomotiveContentFormatter
import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import org.junit.Assert.*
import org.junit.Test

class ParserOffsetsAndAutoTest {

    @Test
    fun isolationResistanceOffsetMatchesBmsMainParser() {
        val d = MutableList(59) { 0 }
        d[53] = 0x05; d[54] = 0xDC // rpmRear = 1500
        d[55] = 0x00; d[56] = 0x00 // rpmFront = 0
        d[57] = 0x04; d[58] = 0x4C // insulation = 1100 kΩ
        val hex = "620101" + d.joinToString("") { "%02X".format(it) }

        val main = BmsParsers.parseMain(hex)
        val isoStandalone = ObdParser.parseIsolationResistance(hex)

        assertEquals(1100, main?.insulationResistanceKohm)
        assertEquals(1100, isoStandalone)
    }

    @Test
    fun bmsStatusDoesNotStraddleMaxChargeAndDischargePowerOffsets() {
        val d = MutableList(45) { 0 }
        // bytes 16-17: maxChargePower = 23500 -> 235.00 kW (0x5B, 0xCC)
        d[16] = 0x5B; d[17] = 0xCC
        // bytes 18-19: maxDischargePower = 28000 -> 280.00 kW (0x6D, 0x60)
        d[18] = 0x6D; d[19] = 0x60
        // bytes 20-21: highTempMinutes = 42 (0x00, 0x2A)
        d[20] = 0x00; d[21] = 0x2A
        val hex = "620105" + d.joinToString("") { "%02X".format(it) }

        val status = BmsParsers.parseStatus(hex)!!
        assertEquals(235.0f, status.maxChargePowerKw!!, 0.01f)
        assertEquals(280.0f, status.maxDischargePowerKw!!, 0.01f)
        assertEquals(42, status.highTempMinutes)
    }

    @Test
    fun clusterParserConvertsImperialMilesWithoutCorruptingRange() {
        // US-market cluster: bytes 6-8 (km) = 0, bytes 9-11 (miles) = 18500 (0x004844)
        val d = MutableList(12) { 0 }
        d[5] = 160 // 80.0% SOC
        d[9] = 0x00; d[10] = 0x48; d[11] = 0x44 // 18,500 miles
        val hex = "62B002" + d.joinToString("") { "%02X".format(it) }

        val cluster = VehicleParsers.parseCluster(hex)!!
        assertEquals(18500L, cluster.odometerMiles)
        assertEquals(29773L, cluster.odometerKm)
        assertNull("Odometer miles low 16 bits must not be misreported as rangeKm", cluster.rangeKm)
    }

    @Test
    fun lightsParserDistinguishesHeadlampAndFogBits() {
        val d = MutableList(8) { 0 }
        d[6] = 1 shl 5 // headlamp bit 5 ON, fog bit 2 OFF
        val hex = "62BC06" + d.joinToString("") { "%02X".format(it) }

        val lights = VehicleParsers.parseLights(hex)!!
        assertTrue(lights.headlampOn)
        assertFalse(lights.fogOn)
    }

    @Test
    fun automotiveServiceValidatesCallersAndFormatsLiveTelemetry() {
        assertTrue(
            AutomotiveContentFormatter.isCallerAllowed(
                clientPackageName = "com.google.android.projection.gearhead",
                clientUid = 10234,
                ownPackageName = "com.ioniq.android",
                ownUid = 10111
            )
        )
        assertFalse(
            AutomotiveContentFormatter.isCallerAllowed(
                clientPackageName = "com.untrusted.randomapp",
                clientUid = 10999,
                ownPackageName = "com.ioniq.android",
                ownUid = 10111
            )
        )

        val t = VehicleTelemetry(
            soc = 80.0f,
            bmsSoc = 77.5f,
            soh = 99.8f,
            batteryVoltage = 752.4f,
            chargePower = 148.6f,
            chargingState = ChargingState.CHARGING_DC,
            chargeTimeRemainingMin = 16,
            cellVoltageMin = 4010,
            cellVoltageMax = 4030,
            isolationResistanceKohm = 1050
        )

        val dash = AutomotiveContentFormatter.buildDashboardEntries(t, ObdTransport.ConnectionState.CONNECTED)
        assertTrue(dash.first().subtitle.contains("SOC 80.0%"))
        assertTrue(dash.first().subtitle.contains("SOH 99.8%"))

        val charging = AutomotiveContentFormatter.buildChargingEntries(t)
        assertTrue(charging[0].subtitle.contains("DC Fast Charge"))
        assertTrue(charging[0].subtitle.contains("148.6 kW"))
        assertTrue(charging[1].subtitle.contains("4010–4030 mV (Δ 20 mV)"))
    }
}
