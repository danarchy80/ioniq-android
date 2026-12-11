package com.ioniq.data.repository

import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.data.model.VehicleTelemetry

object SourcePriorityResolver {

    data class ResolvedState(
        val source: TelemetrySource,
        val telemetry: VehicleTelemetry?,
        val remoteSnapshot: RemoteVehicleSnapshot?
    )

    fun resolve(
        isObdConnected: Boolean,
        obdTelemetry: VehicleTelemetry?,
        isHaAuthenticated: Boolean,
        haSnapshot: RemoteVehicleSnapshot?,
        bluelinkSnapshot: RemoteVehicleSnapshot?,
        roomCachedTelemetry: VehicleTelemetry?
    ): ResolvedState {
        if (isObdConnected) {
            return ResolvedState(
                source = TelemetrySource.OBD_LIVE,
                telemetry = obdTelemetry,
                remoteSnapshot = null
            )
        }
        if (isHaAuthenticated && haSnapshot != null) {
            return ResolvedState(
                source = TelemetrySource.HOME_ASSISTANT,
                telemetry = haSnapshot.telemetry,
                remoteSnapshot = haSnapshot
            )
        }
        if (bluelinkSnapshot != null) {
            return ResolvedState(
                source = TelemetrySource.BLUELINK_CLOUD,
                telemetry = bluelinkSnapshot.telemetry,
                remoteSnapshot = bluelinkSnapshot
            )
        }
        if (roomCachedTelemetry != null) {
            return ResolvedState(
                source = TelemetrySource.LOCAL_CACHE,
                telemetry = roomCachedTelemetry,
                remoteSnapshot = null
            )
        }
        return ResolvedState(TelemetrySource.NONE, null, null)
    }
}