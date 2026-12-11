package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.ConnectionSpec
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.net.URLEncoder
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class HyundaiUsaDriver(
    private val baseUrl: String = "https://api.telematics.hyundaiusa.com",
    private val httpClient: OkHttpClient = defaultHttpClient()
) : BluelinkRegionDriver {

    override val region: BluelinkRegion = BluelinkRegion.USA

    companion object {
        private val JSON_MEDIA = "application/json;charset=UTF-8".toMediaType()
        private const val CLIENT_ID = "m66129Bb-em93-SPAHYN-bZ91-am4540zp19920"
        private const val CLIENT_SECRET = "v558o935-6nne-423i-baa8"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectionSpecs(listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS))
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private fun baseHeaders(
        accessToken: String? = null,
        email: String? = null,
        pin: String? = null,
        vehicle: BluelinkVehicle? = null,
        forceRefresh: Boolean = false
    ): Map<String, String> {
        val tzOffsetHours = (TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000).toString()
        val map = linkedMapOf(
            "content-type" to "application/json;charset=UTF-8",
            "accept" to "application/json, text/plain, */*",
            "accept-language" to "en-US,en;q=0.9",
            "Host" to baseUrl.substringAfter("://").substringBefore('/'),
            "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Mobile Safari/537.36",
            "client_id" to CLIENT_ID,
            "clientSecret" to CLIENT_SECRET,
            "from" to "SPA",
            "to" to "ISS",
            "brandIndicator" to "H",
            "language" to "0",
            "offset" to tzOffsetHours,
            "encryptFlag" to "false",
            "refresh" to "false",
            "REFRESH" to if (forceRefresh) "true" else "false"
        )
        if (!accessToken.isNullOrBlank()) map["accessToken"] = accessToken
        if (!email.isNullOrBlank()) map["username"] = email
        if (!pin.isNullOrBlank()) map["blueLinkServicePin"] = pin
        if (vehicle != null) {
            map["registrationId"] = vehicle.id
            map["vin"] = vehicle.vin
            map["gen"] = vehicle.generation
        }
        return map
    }

    override suspend fun login(
        email: String,
        password: String,
        pin: String,
        deviceId: String
    ): BluelinkAuthResult = withContext(Dispatchers.IO) {
        val tokens = requestToken(
            body = JSONObject().put("username", email).put("password", password),
            deviceId = deviceId
        )
        val vehicles = listVehicles(email, tokens)
        BluelinkAuthResult.Authenticated(tokens, vehicles)
    }

    override suspend fun refreshTokens(
        email: String,
        password: String,
        pin: String,
        current: BluelinkTokens
    ): BluelinkTokens = withContext(Dispatchers.IO) {
        val body = JSONObject()
            .put("username", email)
            .put("password", password)
            .put("grant_type", "refresh_token")
            .put("refresh_token", current.refreshToken)
        runCatching { requestToken(body, current.deviceId) }.getOrElse { err ->
            if (err is BluelinkException && err.isInvalidCredentials) throw err
            requestToken(
                JSONObject().put("username", email).put("password", password),
                current.deviceId
            )
        }
    }

    private fun requestToken(body: JSONObject, deviceId: String): BluelinkTokens {
        val reqBuilder = Request.Builder()
            .url("$baseUrl/v2/ac/oauth/token")
            .post(body.toString().toRequestBody(JSON_MEDIA))
        baseHeaders().forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful || json == null || !json.has("access_token")) {
                throw classifyError(resp.code, json, "MyHyundai USA login failed (HTTP ${resp.code})")
            }
            val expiresSec = json.optString("expires_in", "1800").toLongOrNull() ?: 1800L
            return BluelinkTokens(
                accessToken = json.getString("access_token"),
                refreshToken = json.optString("refresh_token", ""),
                expiresAtEpochMs = System.currentTimeMillis() + expiresSec * 1000L,
                deviceId = deviceId
            )
        }
    }

    override suspend fun listVehicles(
        email: String,
        tokens: BluelinkTokens
    ): List<BluelinkVehicle> = withContext(Dispatchers.IO) {
        val encodedUser = URLEncoder.encode(email, "UTF-8")
        val reqBuilder = Request.Builder()
            .url("$baseUrl/ac/v2/enrollment/details/$encodedUser")
            .get()
        baseHeaders(accessToken = tokens.accessToken, email = email).forEach { (k, v) ->
            reqBuilder.header(k, v)
        }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                throw classifyError(resp.code, json, "Failed to load enrolled Hyundai USA vehicles")
            }
            val arr = json.optJSONArray("enrolledVehicleDetails")
                ?: return@use emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val vd = arr.optJSONObject(i)?.optJSONObject("vehicleDetails") ?: continue
                    val regId = vd.optString("regid", "")
                    val vin = vd.optString("vin", "")
                    if (regId.isBlank() && vin.isBlank()) continue
                    add(
                        BluelinkVehicle(
                            id = regId.ifBlank { vin },
                            vin = vin,
                            nickname = vd.optString("nickName", "IONIQ 5").ifBlank { "IONIQ 5" },
                            model = vd.optString("modelCode", "").ifBlank { null },
                            generation = vd.optString("vehicleGeneration", "3").ifBlank { "3" }
                        )
                    )
                }
            }
        }
    }

    override suspend fun fetchVehicleStatus(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        forceRefresh: Boolean
    ): RemoteVehicleSnapshot = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder()
            .url("$baseUrl/ac/v2/rcs/rvs/vehicleStatus")
            .get()
        baseHeaders(
            accessToken = tokens.accessToken,
            email = email,
            pin = pin,
            vehicle = vehicle,
            forceRefresh = forceRefresh
        ).forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                throw classifyError(resp.code, json, "MyHyundai USA vehicleStatus failed (HTTP ${resp.code})")
            }
            val vs = json.optJSONObject("vehicleStatus")
                ?: throw classifyError(resp.code, json, "MyHyundai USA response missing vehicleStatus")
            parseUsaStatus(vs)
        }
    }

    private fun parseUsaStatus(vs: JSONObject): RemoteVehicleSnapshot {
        val updatedMs = BluelinkParseUtils.parseTimestampMs(vs.optString("dateTime", null))
        val ev = vs.optJSONObject("evStatus")
        val soc = ev?.optDouble("batteryStatus", Double.NaN)?.takeIf { !it.isNaN() && it <= 100.0 }?.toFloat()
        val plugCode = ev?.optInt("batteryPlugin", 0) ?: 0
        val isPlugged = plugCode > 0
        val isCharging = ev?.optBoolean("batteryCharge", false) == true
        val chargingState = when {
            isCharging && plugCode == 1 -> ChargingState.CHARGING_DC
            isCharging -> ChargingState.CHARGING_AC
            else -> ChargingState.NOT_CHARGING
        }
        val remainMin = BluelinkParseUtils.optNestedObject(ev, "remainTime2", "atc")
            ?.optInt("value", -1)?.takeIf { it > 0 }

        var rangeKm: Int? = null
        val drvArr = ev?.optJSONArray("drvDistance")
        val evRangeObj = drvArr?.optJSONObject(0)
            ?.optJSONObject("rangeByFuel")
            ?.optJSONObject("evModeRange")
        if (evRangeObj != null) {
            val rawVal = evRangeObj.optDouble("value", Double.NaN)
            val unit = if (evRangeObj.has("unit")) evRangeObj.optInt("unit") else null
            rangeKm = BluelinkParseUtils.distanceToKm(rawVal, unit)?.roundToInt()
        }

        var acLimit: Int? = null
        var dcLimit: Int? = null
        val socList = ev?.optJSONObject("reservChargeInfos")?.optJSONArray("targetSOClist")
        if (socList != null) {
            for (i in 0 until socList.length()) {
                val item = socList.optJSONObject(i) ?: continue
                val level = item.optInt("targetSOClevel", -1).takeIf { it in 1..100 } ?: continue
                when (item.optInt("plugType", -1)) {
                    0 -> dcLimit = level
                    1 -> acLimit = level
                }
            }
        }

        val auxSoc = vs.optJSONObject("battery")?.optDouble("batSoc", Double.NaN)
            ?.takeIf { !it.isNaN() && it in 0.0..100.0 }?.toFloat()

        val doors = vs.optJSONObject("doorOpen")
        fun doorBool(key: String): Boolean? =
            if (doors != null && doors.has(key)) doors.optInt(key, 0) != 0 else null

        val telemetry = VehicleTelemetry(
            timestamp = updatedMs,
            soc = soc,
            chargingState = chargingState,
            chargeTimeRemainingMin = remainMin,
            auxBatterySoc = auxSoc,
            clusterRange = rangeKm,
            doorDriverOpen = doorBool("frontLeft"),
            doorPassengerOpen = doorBool("frontRight"),
            doorRearLeftOpen = doorBool("backLeft"),
            doorRearRightOpen = doorBool("backRight"),
            hoodOpen = if (vs.has("hoodOpen")) vs.optBoolean("hoodOpen") else null,
            tailgateOpen = if (vs.has("trunkOpen")) vs.optBoolean("trunkOpen") else null
        )

        return RemoteVehicleSnapshot(
            telemetry = telemetry,
            isLocked = if (vs.has("doorLock")) vs.optBoolean("doorLock") else null,
            isPluggedIn = isPlugged,
            isClimateOn = if (vs.has("airCtrlOn")) vs.optBoolean("airCtrlOn") else null,
            acChargeLimitPct = acLimit,
            dcChargeLimitPct = dcLimit,
            vehicleUpdatedEpochMs = updatedMs
        )
    }

    override suspend fun executeCommand(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        command: RemoteCommand
    ): String = withContext(Dispatchers.IO) {
        val (path, payload) = when (command) {
            RemoteCommand.Lock -> "/ac/v2/rcs/rdo/off" to JSONObject()
                .put("userName", email).put("vin", vehicle.vin)
            RemoteCommand.Unlock -> "/ac/v2/rcs/rdo/on" to JSONObject()
                .put("userName", email).put("vin", vehicle.vin)
            is RemoteCommand.StartClimate -> {
                val tempF = BluelinkParseUtils.celsiusToFahrenheitInt(command.targetTempCelsius)
                "/ac/v2/evc/fatc/start" to JSONObject()
                    .put("airCtrl", 1)
                    .put("airTemp", JSONObject().put("value", tempF.toString()).put("unit", 1).put("hvacTempType", 1))
                    .put("defrost", command.defrost)
                    .put("heating1", if (command.defrost) 1 else 0)
            }
            RemoteCommand.StopClimate -> "/ac/v2/evc/fatc/stop" to JSONObject()
            RemoteCommand.StartCharge -> "/ac/v2/evc/charge/start" to JSONObject()
                .put("chargeRatio", 100)
            RemoteCommand.StopCharge -> "/ac/v2/evc/charge/stop" to JSONObject()
        }

        val reqBuilder = Request.Builder()
            .url("$baseUrl$path")
            .post(payload.toString().toRequestBody(JSON_MEDIA))
        baseHeaders(
            accessToken = tokens.accessToken,
            email = email,
            pin = pin,
            vehicle = vehicle
        ).forEach { (k, v) -> reqBuilder.header(k, v) }

        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful) {
                throw classifyError(resp.code, json, "${command.label} failed (HTTP ${resp.code})")
            }
            "${command.label} sent to ${vehicle.nickname}"
        }
    }

    private fun classifyError(httpCode: Int, json: JSONObject?, fallbackMsg: String): BluelinkException {
        val msg = json?.optString("errorMessage")?.takeIf { it.isNotBlank() } ?: fallbackMsg
        val subCode = json?.optString("errorSubCode").orEmpty()
        val isCredErr = subCode == "IDM_401" ||
            (json?.optString("systemName") == "IDM" && json.optString("functionName") == "customerLogin") ||
            msg.contains("invalid username or password", ignoreCase = true)
        val isRateLimit = httpCode == 429 || msg.contains("exceed", ignoreCase = true)
        return BluelinkException(msg, isInvalidCredentials = isCredErr, isRateLimited = isRateLimit)
    }
}