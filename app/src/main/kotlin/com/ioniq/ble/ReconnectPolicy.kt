package com.ioniq.ble

internal object ReconnectPolicy {
    data class Attempt(val number: Int, val delayMs: Long)

    // Shared schedule, not shared progress: each reconnect loop starts at attempt 1.
    val attempts = (1..ObdTransport.MAX_RECONNECT_ATTEMPTS).map { number ->
        val delayMs = (2000L shl (number - 1).coerceAtMost(5)).coerceAtMost(30_000L)
        Attempt(number, delayMs)
    }
}
