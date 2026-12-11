package com.ioniq.obd

import com.ioniq.ble.ObdTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.mock

class EcuConfigTest {

    @Test
    fun classifiesStandard7ExVsExplicitRxFilterEcus() {
        assertFalse(EcuConfig.BMS.requiresExplicitRxFilter)
        assertFalse(EcuConfig.VCU.requiresExplicitRxFilter)
        assertFalse(EcuConfig.MOTOR.requiresExplicitRxFilter)
        assertFalse(EcuConfig.ICCU.requiresExplicitRxFilter)

        assertTrue(EcuConfig.HVAC.requiresExplicitRxFilter)
        assertTrue(EcuConfig.BCM.requiresExplicitRxFilter)
        assertTrue(EcuConfig.CLUSTER.requiresExplicitRxFilter)
        assertTrue(EcuConfig.BODY.requiresExplicitRxFilter)
        assertTrue(EcuConfig.ESC.requiresExplicitRxFilter)
        assertTrue(EcuConfig.VCMS.requiresExplicitRxFilter)
    }

    @Test
    fun withEcuSetsAtcraAndExtendedSessionForVcmsAndRestoresAtar() = runBlocking {
        val commands = mutableListOf<Pair<String, Long>>()
        val transport = object : ObdTransport by mock<ObdTransport>() {
            override suspend fun readPid(pid: String) = sendCommand(pid)
            override suspend fun sendCommand(command: String, timeoutMs: Long): String? {
                commands += command to timeoutMs
                return "OK"
            }
        }

        val res = transport.withEcu(EcuConfig.VCMS) {
            readPid("22E001")
        }

        assertEquals("OK", res)
        assertEquals(
            listOf(
                "ATSH744" to 2000L,
                "ATCRA74C" to 2000L,
                "1003" to 2000L,
                "22E001" to 5000L,
                "ATAR" to 2000L
            ),
            commands
        )
    }

    @Test
    fun withEcuRestoresAtarOnTimeoutAndRethrowsCancellation() = runBlocking {
        val commands = mutableListOf<String>()
        val transport = object : ObdTransport by mock<ObdTransport>() {
            override suspend fun sendCommand(command: String, timeoutMs: Long): String? {
                commands += command
                return "OK"
            }
        }

        val timedOut = transport.withEcu(EcuConfig.BCM) {
            withTimeout(0L) { "never" }
        }
        assertNull(timedOut)
        assertEquals(listOf("ATSH7A0", "ATCRA7A8", "ATAR"), commands)

        commands.clear()
        val cancelled = CancellationException("cancelled")
        try {
            transport.withEcu(EcuConfig.CLUSTER) {
                throw cancelled
            }
            fail("Expected CancellationException")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
        assertEquals(listOf("ATSH7C6", "ATCRA7CE", "ATAR"), commands)
    }
}
