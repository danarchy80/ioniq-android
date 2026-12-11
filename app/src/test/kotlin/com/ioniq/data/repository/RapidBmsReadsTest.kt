package com.ioniq.data.repository

import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.ChargingState
import com.ioniq.obd.ObdParser
import com.ioniq.obd.VehicleParsers
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.mock

class RapidBmsReadsTest {

    private fun buildMainHex(
        socHalfPct: Int = 150,          // 75.0%
        statusFlags: Int = 0x00,
        currentTenthsA: Int = 200,      // +20.0 A discharging
        voltageTenthsV: Int = 7400      // 740.0 V
    ): String {
        val d = MutableList(59) { 0 }
        d[4] = socHalfPct
        d[9] = statusFlags
        val curUnsigned = if (currentTenthsA < 0) currentTenthsA + 65536 else currentTenthsA
        d[10] = (curUnsigned shr 8) and 0xFF
        d[11] = curUnsigned and 0xFF
        d[12] = (voltageTenthsV shr 8) and 0xFF
        d[13] = voltageTenthsV and 0xFF
        d[14] = 29 // max temp
        d[15] = 26 // min temp
        d[23] = 200 // 4.00 V max cell
        d[25] = 199 // 3.98 V min cell
        d[57] = 0x04; d[58] = 0xB0 // 1200 kΩ isolation
        return "620101" + d.joinToString("") { "%02X".format(it) }
    }

    private fun buildStatusHex(
        displayedSocHalfPct: Int = 154, // 77.0%
        sohTenthsPct: Int = 995         // 99.5%
    ): String {
        val d = MutableList(45) { 0 }
        d[23] = 25 // heater/inlet temp °C
        d[25] = (sohTenthsPct shr 8) and 0xFF
        d[26] = sohTenthsPct and 0xFF
        d[31] = displayedSocHalfPct
        return "620105" + d.joinToString("") { "%02X".format(it) }
    }

    private class FakeTransport(
        private val mainResp: suspend () -> String? = { null },
        private val statusResp: suspend () -> String? = { null }
    ) : ObdTransport by mock<ObdTransport>() {
        val commands = mutableListOf<Pair<String, Long>>()

        override suspend fun readPid(pid: String) = sendCommand(pid)

        override suspend fun sendCommand(command: String, timeoutMs: Long): String? {
            commands += command to timeoutMs
            return when (command) {
                "ATSH7E4", "ATSH7DF" -> "OK"
                "220101" -> mainResp()
                "220105" -> statusResp()
                else -> null
            }
        }
    }

    @Test
    fun readsBmsMainAndStatusAndRestoresDefaultHeader() = runBlocking {
        val t = FakeTransport(
            mainResp = { buildMainHex(statusFlags = 0xA0, currentTenthsA = -150, voltageTenthsV = 7400) },
            statusResp = { buildStatusHex(displayedSocHalfPct = 156, sohTenthsPct = 1000) }
        )

        val rapid = t.readRapidBms()
        assertEquals(
            listOf("ATSH7E4" to 2000L, "220101" to 5000L, "220105" to 5000L, "ATSH7DF" to 2000L),
            t.commands
        )
        assertTrue(rapid.hasAnyData)
        assertEquals(78.0f, rapid.status?.displayedSoc!!, 0.01f)
        assertEquals(100.0f, rapid.status?.soh!!, 0.01f)

        val chargingState = com.ioniq.obd.BmsParsers.deriveChargingState(rapid.main, rapid.status)
        assertEquals(ChargingState.CHARGING_AC, chargingState)

        val telemetry = buildVehicleTelemetry(1000L, rapid, VehicleRepository.UdsRead(), chargingState)
        assertEquals(78.0f, telemetry.soc!!, 0.01f)
        assertEquals(11.1f, telemetry.chargePower!!, 0.05f)
        assertEquals(3980, telemetry.cellVoltageMin)
        assertEquals(4000, telemetry.cellVoltageMax)
        assertEquals(1200, telemetry.isolationResistanceKohm)
    }

    @Test
    fun mainTimeoutStillReadsStatusAndRestoresHeader() = runBlocking {
        val t = FakeTransport(
            mainResp = { withTimeout(0L) { error("timeout") } },
            statusResp = { buildStatusHex(displayedSocHalfPct = 120) }
        )

        val rapid = t.readRapidBms()
        assertNull(rapid.main)
        assertEquals(60.0f, rapid.status?.displayedSoc!!, 0.01f)
        assertEquals("ATSH7DF" to 2000L, t.commands.last())
    }

    @Test
    fun cancellationPropagatesAndStillRestoresDefaultHeader() = runBlocking {
        val cancelled = CancellationException("stopped")
        val t = FakeTransport(mainResp = { throw cancelled })

        try {
            t.readRapidBms()
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
        assertEquals(listOf("ATSH7E4" to 2000L, "220101" to 5000L, "ATSH7DF" to 2000L), t.commands)
    }

    @Test
    fun carryForwardPreservesExtendedFieldsAcrossRapidTicksAndClearsEvseWhenUnplugged() {
        val extended = VehicleRepository.UdsRead(
            cells = List(192) { 3950 },
            tpms = ObdParser.Tpms(36f, 36f, 35f, 35f, 22f, 22f, 21f, 21f),
            evse = ObdParser.EvseInfo(240f, 48f, 11.5f, 18.2f),
            doors = VehicleParsers.DoorState(false, false, false, false, false, false)
        )

        // Rapid tick while still charging: TPMS, cells, doors, and EVSE all carry forward
        val rapidUpdate = VehicleRepository.UdsRead()
        val whileCharging = extended.mergeWith(rapidUpdate, charging = true)
        assertEquals(192, whileCharging.cells?.size)
        assertEquals(36f, whileCharging.tpms?.flPsi)
        assertEquals(11.5f, whileCharging.evse?.maxPowerKw)

        // Unplugged on next rapid tick: EVSE session clears while TPMS/cells/doors stay visible
        val afterUnplug = whileCharging.mergeWith(rapidUpdate, charging = false)
        assertNull(afterUnplug.evse)
        assertEquals(36f, afterUnplug.tpms?.flPsi)
        assertEquals(192, afterUnplug.cells?.size)
        assertNotNull(afterUnplug.doors)
    }
}
