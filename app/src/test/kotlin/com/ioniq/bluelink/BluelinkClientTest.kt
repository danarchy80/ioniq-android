package com.ioniq.bluelink

import android.content.SharedPreferences
import com.ioniq.bluelink.driver.BluelinkRegionDriver
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock

class BluelinkClientTest {

    private fun prefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val p = mock<SharedPreferences>()
        val e = mock<SharedPreferences.Editor>()
        `when`(p.getString(any(), anyOrNull())).thenAnswer { (store[it.getArgument<String>(0)] as? String) ?: it.getArgument(1) }
        `when`(p.getLong(any(), any())).thenAnswer { (store[it.getArgument<String>(0)] as? Long) ?: it.getArgument(1) }
        `when`(p.edit()).thenReturn(e)
        `when`(e.putString(any(), anyOrNull())).thenAnswer {
            val k = it.getArgument<String>(0); val v = it.getArgument<String?>(1)
            if (v == null) store.remove(k) else store[k] = v; e
        }
        `when`(e.putLong(any(), any())).thenAnswer { store[it.getArgument(0)] = it.getArgument<Long>(1); e }
        `when`(e.clear()).thenAnswer { store.clear(); e }
        `when`(e.apply()).thenAnswer { }
        return p
    }

    @Test
    fun latchesAuthErrorOnInvalidCredentialsAndBlocksSubsequentCalls() = runTest {
        var loginCalls = 0
        val fakeDriver = object : BluelinkRegionDriver {
            override val region = BluelinkRegion.USA
            override suspend fun login(email: String, password: String, pin: String, deviceId: String): BluelinkAuthResult {
                loginCalls++
                throw BluelinkException("Invalid password", isInvalidCredentials = true)
            }
            override suspend fun refreshTokens(email: String, password: String, pin: String, current: BluelinkTokens) = current
            override suspend fun listVehicles(email: String, tokens: BluelinkTokens) = emptyList<BluelinkVehicle>()
            override suspend fun fetchVehicleStatus(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, forceRefresh: Boolean) =
                RemoteVehicleSnapshot(VehicleTelemetry(soc = 50f))
            override suspend fun executeCommand(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, command: RemoteCommand) = "ok"
        }

        val client = BluelinkClient(
            store = BluelinkCredentialStore(prefs()),
            drivers = mapOf(BluelinkRegion.USA to fakeDriver)
        )

        val res = client.signIn(BluelinkRegion.USA, "u@example.com", "badpw", "1234")
        assertTrue(res.isFailure)
        assertNotNull(client.authError.value)
        assertEquals(1, loginCalls)

        // Subsequent background sync must NOT hit the server while authError is latched
        val syncRes = client.syncStatus(forceWake = false, auxSoc = 80f, auxVoltage = 12.5f)
        assertTrue(syncRes.isFailure)
        assertEquals(1, loginCalls)
    }

    @Test
    fun enforces15MinCooldownOnForceWakeWhileAllowingCachedSync() = runTest {
        var forceCount = 0
        var cachedCount = 0
        val vehicle = BluelinkVehicle("V1", "VIN1", "IONIQ 5")
        val fakeDriver = object : BluelinkRegionDriver {
            override val region = BluelinkRegion.USA
            override suspend fun login(email: String, password: String, pin: String, deviceId: String) =
                BluelinkAuthResult.Authenticated(
                    BluelinkTokens("tok", "ref", Long.MAX_VALUE, deviceId),
                    listOf(vehicle)
                )
            override suspend fun refreshTokens(email: String, password: String, pin: String, current: BluelinkTokens) = current
            override suspend fun listVehicles(email: String, tokens: BluelinkTokens) = listOf(vehicle)
            override suspend fun fetchVehicleStatus(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, forceRefresh: Boolean): RemoteVehicleSnapshot {
                if (forceRefresh) forceCount++ else cachedCount++
                return RemoteVehicleSnapshot(VehicleTelemetry(soc = if (forceRefresh) 82f else 80f))
            }
            override suspend fun executeCommand(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, command: RemoteCommand) = "ok"
        }

        var clockMs = 1_700_000_000_000L
        val client = BluelinkClient(
            store = BluelinkCredentialStore(prefs()),
            drivers = mapOf(BluelinkRegion.USA to fakeDriver),
            clock = { clockMs }
        )

        assertTrue(client.signIn(BluelinkRegion.USA, "u@example.com", "good", "1234").isSuccess)
        assertTrue(client.syncStatus(forceWake = false, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(1, cachedCount)

        // First force wake allowed
        assertTrue(client.syncStatus(forceWake = true, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(1, forceCount)

        // 2 minutes later -> blocked by cooldown
        clockMs += 2 * 60_000L
        val blocked = client.syncStatus(forceWake = true, auxSoc = 85f, auxVoltage = 12.6f)
        assertTrue(blocked.isFailure)
        assertEquals(1, forceCount)

        // Cached sync still allowed during wake cooldown
        assertTrue(client.syncStatus(forceWake = false, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(2, cachedCount)
    }

    @Test
    fun failedSignInDoesNotOverwriteStoredLastKnownGoodCredentials() = runTest {
        val vehicle = BluelinkVehicle("V1", "VIN1", "IONIQ 5")
        val fakeDriver = object : BluelinkRegionDriver {
            override val region = BluelinkRegion.USA
            override suspend fun login(email: String, password: String, pin: String, deviceId: String): BluelinkAuthResult {
                if (password == "goodpw") {
                    return BluelinkAuthResult.Authenticated(
                        BluelinkTokens("tok", "ref", Long.MAX_VALUE, deviceId),
                        listOf(vehicle)
                    )
                }
                throw BluelinkException("Invalid password", isInvalidCredentials = true)
            }
            override suspend fun refreshTokens(email: String, password: String, pin: String, current: BluelinkTokens) = current
            override suspend fun listVehicles(email: String, tokens: BluelinkTokens) = listOf(vehicle)
            override suspend fun fetchVehicleStatus(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, forceRefresh: Boolean) =
                RemoteVehicleSnapshot(VehicleTelemetry(soc = 50f))
            override suspend fun executeCommand(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, command: RemoteCommand) = "ok"
        }

        val store = BluelinkCredentialStore(prefs())
        val client = BluelinkClient(
            store = store,
            drivers = mapOf(BluelinkRegion.USA to fakeDriver)
        )

        assertTrue(client.signIn(BluelinkRegion.USA, "u@example.com", "goodpw", "1234").isSuccess)
        assertEquals("goodpw", store.loadPassword())
        assertEquals("u@example.com", store.loadEmail())

        // A failed sign-in (typo'd password) must not clobber the stored last-known-good password.
        val failed = client.signIn(BluelinkRegion.USA, "u@example.com", "typopw", "1234")
        assertTrue(failed.isFailure)
        assertEquals("goodpw", store.loadPassword())
        assertEquals("u@example.com", store.loadEmail())
    }
}