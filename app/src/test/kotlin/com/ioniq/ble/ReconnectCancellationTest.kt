package com.ioniq.ble

import android.bluetooth.BluetoothDevice
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.Job
import kotlinx.coroutines.test.advanceTimeBy
import kotlinx.coroutines.test.runCurrent
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test
import org.mockito.Mockito.verifyNoInteractions
import org.mockito.kotlin.mock

@OptIn(ExperimentalCoroutinesApi::class)
class ReconnectCancellationTest {
    @Test fun bleCancelsWhileWaitingForFirstRetry() = checkCancellation(ElmBleManager(mock()))

    @Test fun classicCancelsWhileWaitingForFirstRetry() = checkCancellation(ElmClassicManager(mock()))

    private fun checkCancellation(manager: ObdTransport) = runTest {
        val device = mock<BluetoothDevice>()
        // Enter the real retry loop without triggering a platform disconnect callback.
        val type = manager.javaClass
        fun field(name: String) = type.getDeclaredField(name).apply { isAccessible = true }
        field("managerScope").set(manager, backgroundScope)
        field("targetDevice").set(manager, device)
        try {
            manager.enableAutoReconnect()
            type.getDeclaredMethod("startAutoReconnect").apply { isAccessible = true }.invoke(manager)
            runCurrent()
            advanceTimeBy(1000) // halfway through the first two-second backoff
            val retry = field("reconnectJob").get(manager) as Job
            assertTrue(retry.isActive)
            assertTrue(manager.isReconnecting.value)
            assertEquals(1, manager.reconnectCount.value)

            manager.disableAutoReconnect()
            runCurrent()
            assertTrue(retry.isCancelled)
            assertTrue(retry.isCompleted)
            assertFalse(manager.isReconnecting.value)

            advanceTimeBy(120_000) // beyond the entire retry schedule
            runCurrent()
            assertEquals(1, manager.reconnectCount.value)
            assertEquals(ConnectionState.DISCONNECTED, manager.connectionState.value)
            verifyNoInteractions(device)
        } finally {
            manager.release()
        }
    }
}
