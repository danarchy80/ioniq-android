package com.ioniq.ble

import android.bluetooth.BluetoothGattCharacteristic
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.async
import kotlinx.coroutines.runBlocking
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.mock

class ElmBleNotificationRoutingTest {

    private fun injectField(target: Any, name: String, value: Any?) {
        target.javaClass.getDeclaredField(name).apply { isAccessible = true }.set(target, value)
    }

    @Test
    fun routesNotificationsFromFff1WhenAdapterUsesFff1AsNotify() = runBlocking {
        // Veepeak and most BLE ELM327 clones expose FFF1 (TX_CHAR_UUID) as NOTIFY
        // and FFF2 (RX_CHAR_UUID) as WRITE. Ensure notifications arriving on FFF1
        // complete the pending command instead of being dropped.
        val manager = ElmBleManager(mock())
        try {
            val fff1Rx = mock<BluetoothGattCharacteristic>()
            `when`(fff1Rx.uuid).thenReturn(ElmBleManager.TX_CHAR_UUID)
            injectField(manager, "rxChar", fff1Rx)

            val waiter = CompletableDeferred<String?>()
            injectField(manager, "pendingResponse", waiter)

            // Unrelated characteristic notification must be ignored
            manager.onNotificationBytes(ElmBleManager.RX_CHAR_UUID, "GARBAGE>".toByteArray())
            assertFalse(waiter.isCompleted)

            // Multi-chunk BLE notification arriving on FFF1
            manager.onNotificationBytes(ElmBleManager.TX_CHAR_UUID, "03E\r0:620101".toByteArray())
            assertFalse(waiter.isCompleted)
            manager.onNotificationBytes(ElmBleManager.TX_CHAR_UUID, "AABB\r>".toByteArray())

            assertTrue(waiter.isCompleted)
            assertEquals("03E 0:620101AABB", waiter.await())
        } finally {
            manager.release()
        }
    }

    @Test
    fun disconnectCompletesPendingBleCommandImmediately() = runBlocking {
        val manager = ElmBleManager(mock())
        try {
            val waiter = CompletableDeferred<String?>()
            injectField(manager, "pendingResponse", waiter)
            val awaiting = async { awaitRfcommResponse(waiter, timeoutMs = 5_000) }

            manager.disconnect()

            assertNull(awaiting.await())
        } finally {
            manager.release()
        }
    }
}
