package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.util.TimeZone
import java.util.concurrent.TimeUnit
import kotlin.math.roundToInt

class HyundaiCanadaDriver(
    private val apiUrl: String = "https://mybluelink.ca/tods/api/",
    private val httpClient: OkHttpClient = defaultHttpClient()
) : BluelinkRegionDriver {

    override val region: BluelinkRegion = BluelinkRegion.CANADA

    companion object {
        private val JSON_MEDIA = "application/json;charset=UTF-8".toMediaType()

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()
    }

    private fun headers(
        deviceId: String,
        accessToken: String? = null,
        vehicleId: String? = null,
        pAuth: String? = null
    ): Map<String, String> {
        val tzOffsetHours = (TimeZone.getDefault().getOffset(System.currentTimeMillis()) / 3_600_000).toString()
        val map = linkedMapOf(
            "content-type" to "application/json;charset=UTF-8",
            "accept" to "application/json, text/plain, */*",
            "from" to "SPA",
            "language" to "0",
            "offset" to tzOffsetHours,
            "Origin" to "https://mybluelink.ca",
            "Referer" to "https://mybluelink.ca/login",
            "User-Agent" to "Mozilla/5.0 (Linux; Android 14) AppleWebKit/537.36 Chrome/131.0.0.0 Mobile Safari/537.36",
            "Deviceid" to deviceId
        )
        if (!accessToken.isNullOrBlank()) map["accessToken"] = accessToken
        if (!vehicleId.isNullOrBlank()) map["vehicleId"] = vehicleId
        if (!pAuth.isNullOrBlank()) map["pAuth"] = pAuth
        return map
    }

    private fun postJson(
        endpoint: String,
        body: JSONObject,
        hdrs: Map<String, String>
    ): Pair<okhttp3.Headers, JSONObject> {
        val reqBuilder = Request.Builder()
            .url(apiUrl + endpoint)
            .post(body.toString().toRequestBody(JSON_MEDIA))
        hdrs.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrElse {
                throw BluelinkException("Canada Bluelink returned non-JSON (HTTP ${resp.code})")
            }
            return resp.headers to json
        }
    }

    private fun ensureSuccess(json: JSONObject, fallbackMessage: String) {
        val code = json.optJSONObject("responseHeader")?.optInt("responseCode", -1) ?: -1
        if (code == 0) return
        val err = json.optJSONObject("error")
        val errCode = err?.optString("errorCode").orEmpty()
        val errDesc = err?.optString("errorDesc")?.takeIf { it.isNotBlank() } ?: fallbackMessage
        val isInvalidCreds = errCode in setOf("7101", "7102", "7103") ||
            errDesc.contains("invalid", ignoreCase = true) && errDesc.contains("password", ignoreCase = true)
        throw BluelinkException("$errDesc ($errCode)".trim(), isInvalidCredentials = isInvalidCreds)
    }

    override suspend fun login(
        email: String,
        password: String,
        pin: String,
        deviceId: String
    ): BluelinkAuthResult = withContext(Dispatchers.IO) {
        val (_, json) = postJson(
            endpoint = "v2/login",
            body = JSONObject().put("loginId", email).put("password", password),
            hdrs = headers(deviceId)
        )
        val respCode = json.optJSONObject("responseHeader")?.optInt("responseCode", -1) ?: -1
        if (respCode == 1 && json.optJSONObject("error")?.optString("errorCode") == "7110") {
            val result = json.optJSONObject("result") ?: JSONObject()
            val otpKey = result.getString("otpKey")
            // Acknowledge MFA session
            val (_, verifyJson) = postJson(
                endpoint = "mfa/verify",
                body = JSONObject()
                    .put("otpKey", otpKey)
                    .put("userAccount", email)
                    .put("mfaApiCode", "0107"),
                hdrs = headers(deviceId)
            )
            ensureSuccess(verifyJson, "Canada MFA initialization failed")
            return@withContext BluelinkAuthResult.OtpRequired(
                BluelinkOtpChallenge(
                    otpKey = otpKey,
                    hasEmail = result.optBoolean("hasEmail", true),
                    hasSms = result.optBoolean("hasSms", false),
                    email = result.optString("email", "").takeIf { it.isNotBlank() },
                    phone = result.optString("sms", "").takeIf { it.isNotBlank() }
                )
            )
        }
        ensureSuccess(json, "MyBluelink Canada login failed")
        val tokenObj = json.getJSONObject("result").getJSONObject("token")
        val tokens = parseTokenObj(tokenObj, deviceId)
        val vehicles = listVehicles(email, tokens)
        BluelinkAuthResult.Authenticated(tokens, vehicles)
    }

    override suspend fun requestOtp(
        email: String,
        challenge: BluelinkOtpChallenge,
        notifyType: String,
        deviceId: String
    ): Unit = withContext(Dispatchers.IO) {
        val (_, json) = postJson(
            endpoint = "mfa/sendotp",
            body = JSONObject()
                .put("otpKey", challenge.otpKey)
                .put("notifyType", notifyType)
                .put("userAccount", email),
            hdrs = headers(deviceId)
        )
        ensureSuccess(json, "Failed to send Bluelink Canada OTP")
    }

    override suspend fun verifyOtp(
        email: String,
        password: String,
        pin: String,
        challenge: BluelinkOtpChallenge,
        otpCode: String,
        deviceId: String
    ): BluelinkAuthResult.Authenticated = withContext(Dispatchers.IO) {
        val (_, valJson) = postJson(
            endpoint = "mfa/validateotp",
            body = JSONObject()
                .put("otpNo", otpCode.trim())
                .put("userAccount", email)
                .put("otpKey", challenge.otpKey)
                .put("mfaApiCode", "0107"),
            hdrs = headers(deviceId)
        )
        ensureSuccess(valJson, "Invalid OTP code")
        val result = valJson.getJSONObject("result")
        if (!result.optBoolean("verifiedOtp", false)) {
            throw BluelinkException("OTP code was not verified")
        }
        val validationKey = result.getString("otpValidationKey")

        val (_, tknJson) = postJson(
            endpoint = "mfa/genmfatkn",
            body = JSONObject()
                .put("userAccount", email)
                .put("otpEmail", challenge.email ?: email)
                .put("mfaApiCode", "0107")
                .put("otpValidationKey", validationKey)
                .put("mfaYn", "Y"),
            hdrs = headers(deviceId)
        )
        ensureSuccess(tknJson, "Failed to issue MFA token")
        val tokens = parseTokenObj(tknJson.getJSONObject("result").getJSONObject("token"), deviceId)
        val vehicles = listVehicles(email, tokens)
        BluelinkAuthResult.Authenticated(tokens, vehicles)
    }

    private fun parseTokenObj(tokenObj: JSONObject, deviceId: String): BluelinkTokens {
        val expireSec = (tokenObj.optString("expireIn", "1800").toLongOrNull() ?: 1800L)
            .coerceAtLeast(120L)
        return BluelinkTokens(
            accessToken = tokenObj.getString("accessToken"),
            refreshToken = tokenObj.optString("refreshToken", ""),
            expiresAtEpochMs = System.currentTimeMillis() + (expireSec - 60L) * 1000L,
            deviceId = deviceId
        )
    }

    override suspend fun refreshTokens(
        email: String,
        password: String,
        pin: String,
        current: BluelinkTokens
    ): BluelinkTokens = withContext(Dispatchers.IO) {
        // Canada tokens stay alive if vhcllst succeeds; otherwise re-login (if deviceId is trusted, no OTP)
        val (_, testJson) = postJson("vhcllst", JSONObject(), headers(current.deviceId, current.accessToken))
        val respCode = testJson.optJSONObject("responseHeader")?.optInt("responseCode", -1) ?: -1
        if (respCode == 0) {
            return@withContext current.copy(expiresAtEpochMs = System.currentTimeMillis() + 20 * 60_000L)
        }
        when (val relogin = login(email, password, pin, current.deviceId)) {
            is BluelinkAuthResult.Authenticated -> relogin.tokens
            is BluelinkAuthResult.OtpRequired -> throw BluelinkException(
                "MyBluelink Canada requires a new OTP verification in Settings"
            )
        }
    }

    override suspend fun listVehicles(
        email: String,
        tokens: BluelinkTokens
    ): List<BluelinkVehicle> = withContext(Dispatchers.IO) {
        val (_, json) = postJson("vhcllst", JSONObject(), headers(tokens.deviceId, tokens.accessToken))
        ensureSuccess(json, "Failed to list Canada vehicles")
        val arr = json.optJSONObject("result")?.optJSONArray("vehicles") ?: return@withContext emptyList()
        buildList {
            for (i in 0 until arr.length()) {
                val o = arr.optJSONObject(i) ?: continue
                add(
                    BluelinkVehicle(
                        id = o.getString("vehicleId"),
                        vin = o.optString("vin", ""),
                        nickname = o.optString("nickName", "IONIQ 5").ifBlank { "IONIQ 5" },
                        model = o.optString("modelName", "").ifBlank { null },
                        generation = o.optString("genType", "G3").ifBlank { "G3" }
                    )
                )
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
        val endpoint = if (forceRefresh) "rltmvhclsts" else "lstvhclsts"
        val (_, json) = postJson(
            endpoint = endpoint,
            body = JSONObject(),
            hdrs = headers(tokens.deviceId, tokens.accessToken, vehicle.id)
        )
        ensureSuccess(json, "Failed to read Canada vehicle status")
        val st = json.getJSONObject("result").getJSONObject("status")
        val updatedMs = BluelinkParseUtils.parseTimestampMs(st.optString("lastStatusDate", "").ifBlank { null })

        val ev = st.optJSONObject("evStatus")
        val soc = ev?.optDouble("batteryStatus", Double.NaN)?.takeIf { !it.isNaN() && it <= 100.0 }?.toFloat()
        val plugCode = ev?.optInt("batteryPlugin", 0) ?: 0
        val isCharging = ev?.optBoolean("batteryCharge", false) == true
        val chargingState = when {
            isCharging && plugCode == 1 -> ChargingState.CHARGING_DC
            isCharging -> ChargingState.CHARGING_AC
            else -> ChargingState.NOT_CHARGING
        }
        val remainMin = BluelinkParseUtils.optNestedObject(ev, "remainTime2", "atc")
            ?.optInt("value", -1)?.takeIf { it > 0 }

        val evRangeObj = ev?.optJSONArray("drvDistance")?.optJSONObject(0)
            ?.optJSONObject("rangeByFuel")?.optJSONObject("evModeRange")
        val rangeKm = if (evRangeObj != null) {
            BluelinkParseUtils.distanceToKm(
                evRangeObj.optDouble("value", Double.NaN),
                if (evRangeObj.has("unit")) evRangeObj.optInt("unit") else 1
            )?.roundToInt()
        } else null

        val auxSoc = st.optJSONObject("battery")?.optDouble("batSoc", Double.NaN)
            ?.takeIf { !it.isNaN() && it in 0.0..100.0 }?.toFloat()
        val doors = st.optJSONObject("doorOpen")
        fun doorBool(key: String): Boolean? =
            if (doors != null && doors.has(key)) doors.optInt(key, 0) != 0 else null

        RemoteVehicleSnapshot(
            telemetry = VehicleTelemetry(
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
                hoodOpen = if (st.has("hoodOpen")) st.optBoolean("hoodOpen") else null,
                tailgateOpen = if (st.has("trunkOpen")) st.optBoolean("trunkOpen") else null
            ),
            isLocked = if (st.has("doorLock")) st.optBoolean("doorLock") else null,
            isPluggedIn = plugCode > 0,
            isClimateOn = if (st.has("airCtrlOn")) st.optBoolean("airCtrlOn") else null,
            vehicleUpdatedEpochMs = updatedMs
        )
    }

    private fun verifyPinToken(pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle): String {
        if (pin.isBlank()) throw BluelinkException("Bluelink PIN is required for remote commands")
        val (_, json) = postJson(
            endpoint = "vrfypin",
            body = JSONObject().put("pin", pin),
            hdrs = headers(tokens.deviceId, tokens.accessToken, vehicle.id)
        )
        ensureSuccess(json, "Canada Bluelink PIN verification failed")
        return json.getJSONObject("result").getString("pAuth")
    }

    override suspend fun executeCommand(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        command: RemoteCommand
    ): String = withContext(Dispatchers.IO) {
        val pAuth = verifyPinToken(pin, tokens, vehicle)
        val (endpoint, payload) = when (command) {
            RemoteCommand.Lock -> "drlck" to JSONObject().put("pin", pin)
            RemoteCommand.Unlock -> "drulck" to JSONObject().put("pin", pin)
            is RemoteCommand.StartClimate -> {
                val hexTemp = BluelinkParseUtils.celsiusToHexCode(command.targetTempCelsius, minTempC = 16.0f)
                val hvacBody = JSONObject()
                    .put("airCtrl", 1)
                    .put("defrost", command.defrost)
                    .put("heating1", if (command.defrost) 1 else 0)
                    .put("airTemp", JSONObject().put("value", hexTemp).put("unit", 0).put("hvacTempType", 1))
                    .put("igniOnDuration", 10)
                "evc/rfon" to JSONObject().put("pin", pin).put("remoteControl", hvacBody)
            }
            RemoteCommand.StopClimate -> "evc/rfoff" to JSONObject().put("pin", pin)
            RemoteCommand.StartCharge -> "evc/rcstrt" to JSONObject().put("pin", pin)
            RemoteCommand.StopCharge -> "evc/rcstp" to JSONObject().put("pin", pin)
        }
        val (_, json) = postJson(
            endpoint = endpoint,
            body = payload,
            hdrs = headers(tokens.deviceId, tokens.accessToken, vehicle.id, pAuth = pAuth)
        )
        ensureSuccess(json, "${command.label} failed")
        "${command.label} sent to ${vehicle.nickname}"
    }
}