package com.ioniq.bluelink

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock

class WakeCooldownAndStoreTest {

    private fun inMemoryPrefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()

        `when`(prefs.getString(any(), anyOrNull())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? String) ?: inv.getArgument(1)
        }
        `when`(prefs.getLong(any(), any())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? Long) ?: inv.getArgument(1)
        }
        `when`(prefs.getInt(any(), any())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? Int) ?: inv.getArgument(1)
        }
        `when`(prefs.edit()).thenReturn(editor)
        `when`(editor.putString(any(), anyOrNull())).thenAnswer { inv ->
            val key = inv.getArgument<String>(0)
            val value = inv.getArgument<String?>(1)
            if (value == null) store.remove(key) else store[key] = value
            editor
        }
        `when`(editor.putLong(any(), any())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<Long>(1)
            editor
        }
        `when`(editor.putInt(any(), any())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<Int>(1)
            editor
        }
        `when`(editor.clear()).thenAnswer {
            store.clear()
            editor
        }
        `when`(editor.apply()).thenAnswer { }
        return prefs
    }

    @Test
    fun wakeGuardEnforces15MinuteCooldownAnd12vFloor() {
        val t0 = 1_700_000_000_000L
        assertEquals(
            WakeCooldownGuard.Decision.Allowed,
            WakeCooldownGuard.evaluate(nowMs = t0, lastWakeMs = 0L, auxSoc = 85f, auxVoltage = 12.6f)
        )

        val midCooldown = WakeCooldownGuard.evaluate(
            nowMs = t0 + 5 * 60_000L,
            lastWakeMs = t0,
            auxSoc = 85f,
            auxVoltage = 12.6f
        )
        assertTrue(midCooldown is WakeCooldownGuard.Decision.CooldownActive)
        assertEquals(600, (midCooldown as WakeCooldownGuard.Decision.CooldownActive).remainingSeconds)

        val lowSoc = WakeCooldownGuard.evaluate(
            nowMs = t0 + 20 * 60_000L,
            lastWakeMs = t0,
            auxSoc = 35f,
            auxVoltage = 12.4f
        )
        assertTrue(lowSoc is WakeCooldownGuard.Decision.LowAuxBattery)

        val lowVolt = WakeCooldownGuard.evaluate(
            nowMs = t0 + 20 * 60_000L,
            lastWakeMs = t0,
            auxSoc = null,
            auxVoltage = 11.8f
        )
        assertTrue(lowVolt is WakeCooldownGuard.Decision.LowAuxBattery)
    }

    @Test
    fun credentialStorePersistsStableDeviceIdCredentialsTokensAndVehicles() {
        val prefs = inMemoryPrefs()
        val store = BluelinkCredentialStore(prefs)
        val firstDeviceId = store.getOrCreateDeviceId()
        assertTrue(firstDeviceId.isNotBlank())
        assertEquals(firstDeviceId, store.getOrCreateDeviceId())

        store.saveCredentials(BluelinkRegion.CANADA, "driver@example.com", "s3cret", "1234")
        assertTrue(store.isConfigured())
        assertEquals(BluelinkRegion.CANADA, store.loadRegion())
        assertEquals("driver@example.com", store.loadEmail())
        assertEquals("s3cret", store.loadPassword())
        assertEquals("1234", store.loadPin())

        val tokens = BluelinkTokens(
            accessToken = "Bearer abc",
            refreshToken = "ref-1",
            expiresAtEpochMs = 1_800_000_000_000L,
            deviceId = firstDeviceId,
            cciAccessToken = "cci-tok"
        )
        store.saveTokens(tokens)
        assertEquals(tokens, store.loadTokens())

        val v1 = BluelinkVehicle("veh-1", "KM8KRDAF1PU000001", "IONIQ 5", "IONIQ 5", "3", 1)
        val v2 = BluelinkVehicle("veh-2", "KM8KRDAF1PU000002", "Kona EV", "Kona", "2", 0)
        store.saveVehicles(listOf(v1, v2))
        assertEquals(v1, store.loadSelectedVehicle())
        store.selectVehicle("veh-2")
        assertEquals(v2, store.loadSelectedVehicle())

        store.clearAll()
        assertFalse(store.isConfigured())
        assertNull(store.loadTokens())
    }
}