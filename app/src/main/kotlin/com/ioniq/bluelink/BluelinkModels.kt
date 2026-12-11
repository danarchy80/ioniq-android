package com.ioniq.bluelink

import com.ioniq.data.model.VehicleTelemetry

enum class BluelinkRegion(val displayName: String) {
    USA("USA"),
    CANADA("Canada"),
    EUROPE("Europe");

    companion object {
        fun fromStorage(raw: String?): BluelinkRegion =
            entries.firstOrNull { it.name.equals(raw, ignoreCase = true) } ?: USA
    }
}

enum class TelemetrySource(val badgeLabel: String) {
    NONE("DISCONNECTED"),
    OBD_LIVE("LIVE OBD-II"),
    HOME_ASSISTANT("HOME ASSISTANT"),
    BLUELINK_CLOUD("BLUELINK CLOUD"),
    LOCAL_CACHE("OFFLINE CACHE")
}

data class BluelinkVehicle(
    val id: String,
    val vin: String,
    val nickname: String,
    val model: String? = null,
    val generation: String = "3",
    val ccs2ProtocolSupport: Int = 0
)

data class BluelinkTokens(
    val accessToken: String,
    val refreshToken: String,
    val expiresAtEpochMs: Long,
    val deviceId: String,
    val cciAccessToken: String? = null,
    val nonCcsToken: String? = null,
    val exchangeableToken: String? = null,
    val exchangeableRefreshToken: String? = null,
    val nonCcsRefreshToken: String? = null
) {
    fun isExpired(nowEpochMs: Long, safetyMarginMs: Long = 60_000L): Boolean =
        nowEpochMs + safetyMarginMs >= expiresAtEpochMs
}

data class BluelinkOtpChallenge(
    val otpKey: String,
    val hasEmail: Boolean,
    val hasSms: Boolean,
    val email: String? = null,
    val phone: String? = null,
    val deliverySentTo: String? = null
)

sealed interface BluelinkAuthResult {
    data class Authenticated(
        val tokens: BluelinkTokens,
        val vehicles: List<BluelinkVehicle>
    ) : BluelinkAuthResult

    data class OtpRequired(val challenge: BluelinkOtpChallenge) : BluelinkAuthResult
}

open class BluelinkException(
    message: String,
    val isInvalidCredentials: Boolean = false,
    val isRateLimited: Boolean = false,
    cause: Throwable? = null
) : Exception(message, cause)

sealed interface RemoteCommand {
    val label: String

    data object Lock : RemoteCommand { override val label = "Lock Doors" }
    data object Unlock : RemoteCommand { override val label = "Unlock Doors" }
    data class StartClimate(
        val targetTempCelsius: Float = 21.0f,
        val defrost: Boolean = false
    ) : RemoteCommand { override val label = "Start Climate" }
    data object StopClimate : RemoteCommand { override val label = "Stop Climate" }
    data object StartCharge : RemoteCommand { override val label = "Start Charge" }
    data object StopCharge : RemoteCommand { override val label = "Stop Charge" }
}

data class RemoteVehicleSnapshot(
    val telemetry: VehicleTelemetry,
    val isLocked: Boolean? = null,
    val isPluggedIn: Boolean? = null,
    val isClimateOn: Boolean? = null,
    val acChargeLimitPct: Int? = null,
    val dcChargeLimitPct: Int? = null,
    val vehicleUpdatedEpochMs: Long = telemetry.timestamp
)

data class RemoteCommandStatus(
    val inFlight: RemoteCommand? = null,
    val lastMessage: String? = null,
    val isError: Boolean = false,
    val timestampMs: Long = 0L
)