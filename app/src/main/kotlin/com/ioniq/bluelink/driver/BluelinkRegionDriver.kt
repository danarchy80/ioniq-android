package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import org.json.JSONObject
import java.time.Instant
import java.time.LocalDateTime
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import kotlin.math.roundToInt

interface BluelinkRegionDriver {
    val region: BluelinkRegion

    suspend fun login(
        email: String,
        password: String,
        pin: String,
        deviceId: String
    ): BluelinkAuthResult

    suspend fun requestOtp(
        email: String,
        challenge: BluelinkOtpChallenge,
        notifyType: String,
        deviceId: String
    ) {
        throw BluelinkException("OTP not used for ${region.displayName}")
    }

    suspend fun verifyOtp(
        email: String,
        password: String,
        pin: String,
        challenge: BluelinkOtpChallenge,
        otpCode: String,
        deviceId: String
    ): BluelinkAuthResult.Authenticated {
        throw BluelinkException("OTP not used for ${region.displayName}")
    }

    suspend fun refreshTokens(
        email: String,
        password: String,
        pin: String,
        current: BluelinkTokens
    ): BluelinkTokens

    suspend fun listVehicles(
        email: String,
        tokens: BluelinkTokens
    ): List<BluelinkVehicle>

    suspend fun fetchVehicleStatus(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        forceRefresh: Boolean
    ): RemoteVehicleSnapshot

    suspend fun executeCommand(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        command: RemoteCommand
    ): String
}

internal object BluelinkParseUtils {
    private const val KM_PER_MILE = 1.60934f

    /**
     * Hyundai/Kia distance unit codes across Type1/USA/CA:
     * 0 = feet, 1 = km, 2 = meter, 3 = miles.
     */
    fun distanceToKm(value: Double, unitCode: Int?): Float? {
        if (value <= 0.0 || value.isNaN()) return null
        return when (unitCode) {
            3 -> (value * KM_PER_MILE).toFloat()
            1, null -> value.toFloat()
            2 -> (value / 1000.0).toFloat()
            else -> value.toFloat()
        }
    }

    fun celsiusToFahrenheitInt(tempC: Float): Int =
        ((tempC * 9f / 5f) + 32f).roundToInt().coerceIn(62, 82)

    /**
     * Type1 / CA hex temperature encoding (`14.0°C` -> `"00H"`, `0.5°C` steps; `21.0°C` -> `"0EH"`).
     */
    fun celsiusToHexCode(tempC: Float, minTempC: Float = 14.0f): String {
        val clamped = tempC.coerceIn(minTempC, 30.0f)
        val idx = ((clamped - minTempC) * 2f).roundToInt().coerceAtLeast(0)
        return "%02XH".format(idx)
    }

    fun parseTimestampMs(raw: String?, fallbackMs: Long = System.currentTimeMillis()): Long {
        if (raw.isNullOrBlank()) return fallbackMs
        val trimmed = raw.trim()
        runCatching { return Instant.parse(trimmed).toEpochMilli() }
        if (trimmed.length >= 14 && trimmed.take(14).all { it.isDigit() }) {
            runCatching {
                val fmt = DateTimeFormatter.ofPattern("yyyyMMddHHmmss")
                return LocalDateTime.parse(trimmed.take(14), fmt).toInstant(ZoneOffset.UTC).toEpochMilli()
            }
        }
        return fallbackMs
    }

    fun optNestedObject(root: JSONObject?, vararg keys: String): JSONObject? {
        var cur = root ?: return null
        for (k in keys) {
            cur = cur.optJSONObject(k) ?: return null
        }
        return cur
    }
}