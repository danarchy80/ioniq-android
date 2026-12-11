package com.ioniq.service

import com.ioniq.ble.ObdTransport
import com.ioniq.data.model.VehicleTelemetry
import com.ioniq.data.repository.VehicleRepository.PollStatus
import org.junit.Assert.assertEquals
import org.junit.Test

class VehicleMonitorServiceTest {

    @Test
    fun formatsOngoingNotificationAcrossLifecycleAndSleepStates() {
        assertEquals(
            "Live · 78% SOC · 11.2 kW",
            VehicleMonitorService.formatNotificationText(
                state = ObdTransport.ConnectionState.CONNECTED,
                isReconnecting = false,
                reconnectAttempt = 0,
                pollStatus = PollStatus.POLLING,
                telemetry = VehicleTelemetry(soc = 78.4f, chargePower = 11.2f)
            )
        )

        assertEquals(
            "Vehicle asleep · Last 78% SOC",
            VehicleMonitorService.formatNotificationText(
                state = ObdTransport.ConnectionState.CONNECTED,
                isReconnecting = false,
                reconnectAttempt = 0,
                pollStatus = PollStatus.VEHICLE_OFF,
                telemetry = VehicleTelemetry(soc = 78.4f)
            )
        )

        assertEquals(
            "Reconnecting (2/5)…",
            VehicleMonitorService.formatNotificationText(
                state = ObdTransport.ConnectionState.DISCONNECTED,
                isReconnecting = true,
                reconnectAttempt = 2,
                pollStatus = PollStatus.POLLING,
                telemetry = null
            )
        )
    }
}
