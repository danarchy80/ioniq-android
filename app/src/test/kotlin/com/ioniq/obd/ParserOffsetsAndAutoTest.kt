package com.ioniq.obd

import com.ioniq.auto.AutoDashboardModel
import com.ioniq.auto.AutomotiveContentFormatter
import com.ioniq.ble.ObdTransport
import com.ioniq.bluelink.TelemetrySource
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

    @Test
    fun parsesRealVehicle43ByteBmsStatus220105Frame() {
        // Verbatim 43-byte payload frame logged from real IONIQ 5 over RFCOMM (`0x02E` = 46 bytes total):
        val raw = "02E 0:6201051FFB74 1:0F14289F02150C " +
            "2:0C0C0D0D0D0C5B 3:B66C340000500F 4:0003E80163A900 " +
            "5:83000000000000 6:000C0D0D0D0DAAAA"

        val status = BmsParsers.parseStatus(raw)
        assertNotNull("43-byte real IONIQ 5 BMS 220105 response must parse", status)
        assertEquals(100.0f, status!!.soh!!, 0.01f)
        assertEquals(51.026f, status.remainingEnergyKwh!!, 0.01f)
        assertEquals(65.5f, status.displayedSoc!!, 0.01f)
        assertEquals(234.78f, status.maxChargePowerKw!!, 0.01f)
        assertEquals(277.00f, status.maxDischargePowerKw!!, 0.01f)
        assertEquals(15f, status.heaterTempC!!, 0.01f)
    }

    @Test
    fun parsesTpmsAux12vLifetimeAndCellsAtExactObdbPayloadOffsets() {
        // 1. TPMS (`22C00B` @ 7A0): FL sleeping (0x00), FR=34.6 psi / 20°C (rawT=70), RL=34.8 psi / 21°C (rawT=71), RR=35.0 psi / 20°C
        val tpmsPayload = MutableList(21) { 0 }
        tpmsPayload[4] = 0x00; tpmsPayload[5] = 0x00   // FL sleeping -> null (not 0.0 psi / -40°C!)
        tpmsPayload[9] = 173;  tpmsPayload[10] = 70    // FR 34.6 psi, 20°C (70 - 50)
        tpmsPayload[14] = 174; tpmsPayload[15] = 71    // RL 34.8 psi, 21°C (71 - 50)
        tpmsPayload[19] = 175; tpmsPayload[20] = 70    // RR 35.0 psi, 20°C
        val tpms = ObdParser.parseTpms("62C00B" + tpmsPayload.joinToString("") { "%02X".format(it) })!!
        assertNull(tpms.flPsi)
        assertNull(tpms.flTemp)
        assertEquals(34.6f, tpms.frPsi!!, 0.01f)
        assertEquals(20.0f, tpms.frTemp!!, 0.01f)
        assertEquals(34.8f, tpms.rlPsi!!, 0.01f)
        assertEquals(21.0f, tpms.rlTemp!!, 0.01f)
        assertEquals(35.0f, tpms.rrPsi!!, 0.01f)

        // 2. 12V Aux (`22E011` @ 7E5): current @18..19 = 33040 (+3.40 A), soc @20 = 0x54 (84%),
        //    volt @21..22 = 7800 (13.80 V), temp @23..24 = 124 (22.0°C)
        val auxPayload = MutableList(25) { 0 }
        auxPayload[18] = (33040 shr 8) and 0xFF; auxPayload[19] = 33040 and 0xFF
        auxPayload[20] = 0x54
        auxPayload[21] = (7800 shr 8) and 0xFF; auxPayload[22] = 7800 and 0xFF
        auxPayload[23] = 0x00; auxPayload[24] = 124
        val aux = ObdParser.parseAuxBattery("62E011" + auxPayload.joinToString("") { "%02X".format(it) })!!
        assertEquals(3.40f, aux.current!!, 0.01f)
        assertEquals(84.0f, aux.soc!!, 0.01f)
        assertEquals(13.80f, aux.voltage!!, 0.01f)
        assertEquals(22.0f, aux.temp!!, 0.01f)

        // 3. Lifetime charging (`220111` @ 7E4): 4-byte bitmask `FF 9F FF FF`, then u32(167), u32(4), u32(1157), u32(280)
        val lifePayload = listOf(
            0xFF, 0x9F, 0xFF, 0xFF,
            0x00, 0x00, 0x00, 0xA7, // 167 AC sessions
            0x00, 0x00, 0x00, 0x04, // 4 DC sessions
            0x00, 0x00, 0x04, 0x85, // 1,157 kWh AC
            0x00, 0x00, 0x01, 0x18  // 280 kWh DC
        )
        val life = ObdParser.parseLifetimeCharging("620111" + lifePayload.joinToString("") { "%02X".format(it) })!!
        assertEquals(167L, life.acCount)
        assertEquals(4L, life.dcCount)
        assertEquals(1157L, life.acEnergyKwh)
        assertEquals(280L, life.dcEnergyKwh)

        // 4. Cell block (`220102` @ 7E4): 4-byte `FF FF FF FF` presence bitmask must NOT create fake 5100 mV cells!
        val cellPayload = listOf(0xFF, 0xFF, 0xFF, 0xFF) + List(30) { 193 } + listOf(0xFF, 0x00)
        val cells = ObdParser.parseCellBlock("620102" + cellPayload.joinToString("") { "%02X".format(it) })
        assertEquals(30, cells.size)
        assertTrue("All parsed cells must be 3860 mV (no 5100 mV bitmask/sentinel leak)", cells.all { it == 3860 })
    }

    @Test
    fun autoDashboardModelBuildsVisualWidgetGridAndDrillDownDetails() {
        val t = VehicleTelemetry(
            soc = 65.5f,
            bmsSoc = 65.0f,
            soh = 100.0f,
            remainingEnergyKwh = 51.0f,
            batteryVoltage = 742.3f,
            batteryCurrent = 2.6f,
            chargePower = -1.9f,
            cellVoltageMin = 3860,
            cellVoltageMax = 3880,
            isolationResistanceKohm = 1670,
            batteryTempMin = 13f,
            batteryTempMax = 14f,
            hvacCabinTemp = 21.5f,
            auxBatteryVoltage = 13.80f,
            auxBatterySoc = 84f,
            auxBatteryCurrent = 3.4f,
            tpmsFrPsi = 34.6f,
            tpmsRlPsi = 34.8f,
            acChargeCount = 167L,
            dcChargeCount = 4L,
            acChargeEnergyKwh = 1157L
        )

        val tiles = AutoDashboardModel.buildOverviewTiles(
            t,
            ObdTransport.ConnectionState.CONNECTED,
            TelemetrySource.OBD_LIVE
        )
        assertEquals(8, tiles.size)
        assertEquals("66", tiles.first { it.id == AutoDashboardModel.TILE_SOC }.heroValue)
        assertEquals("20", tiles.first { it.id == AutoDashboardModel.TILE_CELLS }.heroValue)
        assertEquals(4, tiles.first { it.id == AutoDashboardModel.TILE_TIRES }.corners.size)

        val tireDetail = AutoDashboardModel.buildDetailSpec(
            AutoDashboardModel.TILE_TIRES,
            t,
            ObdTransport.ConnectionState.CONNECTED,
            TelemetrySource.OBD_LIVE
        )
        assertEquals(4, tireDetail.rows.size)
        assertTrue(tireDetail.rows[1].line1.contains("34.6 psi"))
    }
}
