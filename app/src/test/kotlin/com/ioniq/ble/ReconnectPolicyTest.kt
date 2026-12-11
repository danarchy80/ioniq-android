package com.ioniq.ble

import org.junit.Assert.assertEquals
import org.junit.Test

class ReconnectPolicyTest {
    @Test fun attemptsAreOneBasedAndStopAfterFive() {
        assertEquals(listOf(1, 2, 3, 4, 5), ReconnectPolicy.attempts.map { it.number })
    }

    @Test fun delaysDoubleUntilTheThirtySecondCap() {
        assertEquals(listOf(2000L, 4000L, 8000L, 16000L, 30000L), ReconnectPolicy.attempts.map { it.delayMs })
    }
}
