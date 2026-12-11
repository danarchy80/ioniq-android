package com.ioniq.data.repository

import com.ioniq.ble.ObdTransport
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeout
import org.junit.Assert.*
import org.junit.Test
import org.mockito.kotlin.mock

class DriveClimateReadsTest {
    private val expected = listOf(
        "ATSH7E2" to 2000L, "220101" to 5000L,
        "ATSH7E3" to 2000L, "220101" to 5000L,
        "ATSH7B3" to 2000L, "ATCRA7BB" to 2000L, "220100" to 5000L, "ATAR" to 2000L
    )

    private class Script(
        val motor: suspend () -> String? = { "62010104D2" + "00".repeat(10) },
        val hvac: suspend () -> String? = { "6201000000000123" + "00".repeat(25) }
    ) : ObdTransport by mock<ObdTransport>() {
        val commands = mutableListOf<Pair<String, Long>>()
        private var header = ""

        override suspend fun readPid(pid: String) = sendCommand(pid)

        override suspend fun sendCommand(command: String, timeoutMs: Long): String? {
            if (command.startsWith("ATSH")) header = command
            commands += command to timeoutMs
            if (command.startsWith("AT")) return "OK"
            return when (header) {
                "ATSH7E2" -> "6201010301" + "00".repeat(14)
                "ATSH7E3" -> motor()
                "ATSH7B3" -> hvac()
                else -> null
            }
        }
    }

    @Test fun readsInOrderWithRxFilterForNonStandardHvacEcu() = runBlocking {
        val t = Script()
        val result = t.readDriveClimate()
        assertEquals(expected, t.commands)
        assertEquals(3, result.vcu?.gear)
        assertEquals(1234, result.motor?.rpm)
        assertEquals(291, result.hvac?.compressorRpm)
    }

    @Test fun motorTimeoutKeepsVcuAndContinuesToHvac() = runBlocking {
        val t = Script(motor = { withTimeout(0L) { error("unreachable") } })
        val result = t.readDriveClimate()
        assertEquals(expected, t.commands)
        assertEquals(3, result.vcu?.gear)
        assertNull(result.motor)
        assertEquals(291, result.hvac?.compressorRpm)
    }

    @Test fun hvacTimeoutStillRestoresAutoRxFilter() = runBlocking {
        val t = Script(hvac = { withTimeout(0L) { error("hvac timeout") } })
        val result = t.readDriveClimate()
        assertEquals(expected, t.commands)
        assertNull(result.hvac)
        assertEquals("ATAR" to 2000L, t.commands.last())
    }

    @Test fun motorCancellationPropagatesWithoutStartingHvac() = runBlocking {
        val cancelled = CancellationException("poll stopped")
        val t = Script(motor = { throw cancelled })
        try {
            t.readDriveClimate()
            fail("Expected cancellation")
        } catch (e: CancellationException) {
            assertSame(cancelled, e)
        }
        assertEquals(expected.take(4), t.commands)
    }
}
