package com.ioniq.data.repository

import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.data.model.VehicleTelemetry
import org.junit.Assert.*
import org.junit.Test

class SourcePriorityResolverTest {

    private val obdTel = VehicleTelemetry(soc = 81f)
    private val haSnap = RemoteVehicleSnapshot(VehicleTelemetry(soc = 75f), isLocked = true)
    private val blSnap = RemoteVehicleSnapshot(VehicleTelemetry(soc = 74f), isLocked = false)
    private val roomTel = VehicleTelemetry(soc = 60f)

    @Test
    fun enforcesStrictPriorityCascadeObdOverHaOverBluelinkOverRoomCache() {
        val r1 = SourcePriorityResolver.resolve(
            isObdConnected = true,
            obdTelemetry = obdTel,
            isHaAuthenticated = true,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.OBD_LIVE, r1.source)
        assertEquals(81f, r1.telemetry?.soc)

        val r2 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = obdTel,
            isHaAuthenticated = true,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.HOME_ASSISTANT, r2.source)
        assertEquals(75f, r2.telemetry?.soc)

        val r3 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = null,
            isHaAuthenticated = false,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.BLUELINK_CLOUD, r3.source)
        assertEquals(74f, r3.telemetry?.soc)

        val r4 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = null,
            isHaAuthenticated = false,
            haSnapshot = null,
            bluelinkSnapshot = null,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.LOCAL_CACHE, r4.source)
        assertEquals(60f, r4.telemetry?.soc)

        val r5 = SourcePriorityResolver.resolve(false, null, false, null, null, null)
        assertEquals(TelemetrySource.NONE, r5.source)
        assertNull(r5.telemetry)
    }
}