package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import okhttp3.Cookie
import okhttp3.CookieJar
import okhttp3.FormBody
import okhttp3.HttpUrl
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.math.BigInteger
import java.net.URI
import java.security.KeyFactory
import java.security.spec.RSAPublicKeySpec
import java.time.ZoneId
import java.time.ZonedDateTime
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.crypto.Cipher
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec
import kotlin.math.roundToInt

class HyundaiEuropeDriver(
    private val idpHost: String = "https://idpconnect-eu.hyundai.com",
    private val cciApiUrl: String = "https://cci-api-eu.hyundai.com",
    private val ccapiBaseUrl: String = "https://prd.eu-ccapi.hyundai.com:8080",
    private val httpClient: OkHttpClient = defaultHttpClient(),
    private val forceWakePollDelayMs: Long = 20_000L
) : BluelinkRegionDriver {

    override val region: BluelinkRegion = BluelinkRegion.EUROPE

    companion object {
        private val JSON_MEDIA = "application/json;charset=UTF-8".toMediaType()
        private const val CCSP_SERVICE_ID = "6d477c38-3ca4-4cf3-9557-2a1929a94654"
        private const val APP_ID = "014d2225-8495-4735-812d-2616334fd15d"
        private const val ONEAPP_CLIENT_ID = "4f4953b5-02e1-4dbc-8599-87e983ee1be5"
        private const val ONEAPP_REDIRECT_URI = "https://oneapp.hyundai.com/redirect"
        private const val CCI_PACKAGE_ID = "com.hyundai.oneapp.eu"
        private const val CFB_B64 = "RFtoRq/vDXJmRndoZaZQyfOot7OrIqGVFj96iY2WL3yyH5Z/pUvlUhqmCxD2t+D65SQ="

        // Hyundai EU OneApp 1.4.0 X-Fingerprint signing pieces
        private const val FP_KEY_SUFFIX = "OsZDfDuCyVX" + "yfqjCoA2JbX" + "2MrLpGwNBC"

        fun defaultHttpClient(): OkHttpClient = OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(45, TimeUnit.SECONDS)
            .build()

        fun computeStamp(epochSeconds: Long = System.currentTimeMillis() / 1000L): String {
            val cfb = Base64.getDecoder().decode(CFB_B64)
            val raw = "$APP_ID:$epochSeconds".toByteArray(Charsets.UTF_8)
            val len = minOf(cfb.size, raw.size)
            val xored = ByteArray(len) { i -> (cfb[i].toInt() xor raw[i].toInt()).toByte() }
            return Base64.getEncoder().encodeToString(xored)
        }

        fun computeXFingerprint(headers: Map<String, String>, body: String = ""): String {
            val lower = headers.entries.associate { it.key.lowercase() to it.value }
            val identity = listOf("client-id", "client-name", "client-version", "client-os-code")
                .joinToString("") { lower[it].orEmpty() }
            val strippedBody = body.replace(Regex("[ \\t\\n\\u000B\\u000C\\r]+"), "")
            val msg = identity +
                lower["client-os-version"].orEmpty() +
                lower["x-timestamp"].orEmpty() +
                strippedBody
            val key = identity + FP_KEY_SUFFIX
            val mac = Mac.getInstance("HmacSHA256")
            mac.init(SecretKeySpec(key.toByteArray(Charsets.UTF_8), "HmacSHA256"))
            return mac.doFinal(msg.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }

        private fun encryptRsaPasswordHex(nUrlB64: String, eUrlB64: String, password: String): String {
            fun decodeUrlB64(s: String): ByteArray {
                val padded = s + "=".repeat((4 - s.length % 4) % 4)
                return Base64.getUrlDecoder().decode(padded)
            }
            val modulus = BigInteger(1, decodeUrlB64(nUrlB64))
            val exponent = BigInteger(1, decodeUrlB64(eUrlB64))
            val pubKey = KeyFactory.getInstance("RSA")
                .generatePublic(RSAPublicKeySpec(modulus, exponent))
            val cipher = Cipher.getInstance("RSA/ECB/PKCS1Padding")
            cipher.init(Cipher.ENCRYPT_MODE, pubKey)
            return cipher.doFinal(password.toByteArray(Charsets.UTF_8))
                .joinToString("") { "%02x".format(it) }
        }
    }

    private fun buildFpHeaders(deviceId: String, body: String = ""): MutableMap<String, String> {
        val off = ZonedDateTime.now(ZoneId.systemDefault()).offset.id.let { if (it == "Z") "+00:00" else it }
        val ts = System.currentTimeMillis().toString()
        val reqId = UUID.randomUUID().toString().replace("-", "").take(24).uppercase() +
            "_${deviceId.replace("-", "")}_AOS"
        val map = linkedMapOf(
            "client-id" to CCI_PACKAGE_ID,
            "client-name" to "HyundaiEU",
            "client-version" to "1.4.0",
            "client-os-code" to "android",
            "client-os-version" to "14",
            "client-device-id" to deviceId,
            "client-device-model" to "SM-S918B",
            "client-notification-provider-type" to "FCM",
            "locale" to "EN",
            "timezone" to off,
            "App-Request-Id" to reqId,
            "X-Brand" to "Hyundai",
            "X-Region" to "eu",
            "User-Agent" to "okhttp/4.12.0",
            "Accept" to "*/*",
            "Accept-Language" to "en",
            "X-Timestamp" to ts
        )
        map["X-Fingerprint"] = computeXFingerprint(map, body)
        return map
    }

    private fun spaHeaders(tokens: BluelinkTokens, ccs2Support: Int = 1): Map<String, String> = linkedMapOf(
        "Authorization" to tokens.accessToken,
        "ccsp-service-id" to CCSP_SERVICE_ID,
        "ccsp-application-id" to APP_ID,
        "Stamp" to computeStamp(),
        "ccsp-device-id" to tokens.deviceId,
        "Ccuccs2protocolsupport" to ccs2Support.toString(),
        "User-Agent" to "okhttp/3.12.0"
    )

    override suspend fun login(
        email: String,
        password: String,
        pin: String,
        deviceId: String
    ): BluelinkAuthResult = withContext(Dispatchers.IO) {
        val cookieStore = ConcurrentHashMap<String, List<Cookie>>()
        val sessionClient = httpClient.newBuilder()
            .followRedirects(true)
            .cookieJar(object : CookieJar {
                override fun saveFromResponse(url: HttpUrl, cookies: List<Cookie>) {
                    cookieStore[url.host] = cookies
                }
                override fun loadForRequest(url: HttpUrl): List<Cookie> =
                    cookieStore[url.host].orEmpty()
            })
            .build()
        val mobileUa = "Mozilla/5.0 (Linux; Android 14; K) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36_CCS_APP_AOS"

        // Step 1: authorize
        val authUrl = "$idpHost/auth/api/v2/user/oauth2/authorize" +
            "?response_type=code&client_id=$ONEAPP_CLIENT_ID&redirect_uri=$ONEAPP_REDIRECT_URI&lang=en&state=ccsp&country=de"
        sessionClient.newCall(Request.Builder().url(authUrl).header("User-Agent", mobileUa).get().build())
            .execute().use { resp ->
                val body = resp.body?.string().orEmpty()
                if (body.contains("abusing", ignoreCase = true)) {
                    throw BluelinkException("Hyundai EU IDPConnect WAF blocked authorize request")
                }
            }

        // Step 2: RSA certs
        val jwk = sessionClient.newCall(
            Request.Builder().url("$idpHost/auth/api/v1/accounts/certs").header("User-Agent", mobileUa).get().build()
        ).execute().use { resp ->
            val body = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw BluelinkException("Hyundai EU RSA certs failed (HTTP ${resp.code})")
            JSONObject(body).getJSONObject("retValue")
        }
        val encryptedPw = encryptRsaPasswordHex(jwk.getString("n"), jwk.getString("e"), password)
        val kid = jwk.optString("kid", "")

        // Step 3: signin (no redirect follow so we read Location query)
        val noRedirectClient = sessionClient.newBuilder().followRedirects(false).build()
        val form = FormBody.Builder()
            .add("client_id", ONEAPP_CLIENT_ID)
            .add("encryptedPassword", "true")
            .add("password", encryptedPw)
            .add("redirect_uri", ONEAPP_REDIRECT_URI)
            .add("scope", "")
            .add("nonce", "")
            .add("state", "ccsp")
            .add("username", email)
            .add("connector_session_key", "")
            .add("kid", kid)
            .add("_csrf", "")
            .build()

        val authCode = noRedirectClient.newCall(
            Request.Builder().url("$idpHost/auth/account/signin").header("User-Agent", mobileUa).post(form).build()
        ).execute().use { resp ->
            if (resp.code != 302) {
                throw BluelinkException("Hyundai EU signin failed (HTTP ${resp.code})", isInvalidCredentials = resp.code in listOf(400, 401))
            }
            val loc = resp.header("Location").orEmpty()
            val query = runCatching { URI(loc).rawQuery.orEmpty() }.getOrDefault("")
            val params = query.split("&").mapNotNull {
                val idx = it.indexOf('=')
                if (idx > 0) it.substring(0, idx) to java.net.URLDecoder.decode(it.substring(idx + 1), "UTF-8") else null
            }.toMap()
            if (params["error"] != null) {
                val desc = params["error_description"].orEmpty()
                throw BluelinkException(
                    "Hyundai EU rejected login: $desc",
                    isInvalidCredentials = desc.contains("invalid credentials", ignoreCase = true)
                )
            }
            params["code"] ?: throw BluelinkException("Hyundai EU signin redirect missing auth code")
        }

        // Step 4: Exchange auth code for CCI tokens
        val cciJson = exchangeCodeForCciTokens(deviceId, authCode)
        val cciAccess = cciJson.getString("accessToken")
        val cciRefresh = cciJson.optString("refreshToken", "")
        val nonCcs = cciJson.optString("nonCcsToken", "")
        val exchangeable = cciJson.optString("exchangeableAccessToken", "")
        val exchRefresh = cciJson.optString("exchangeableRefreshToken", "")
        val nonCcsRefresh = cciJson.optString("nonCcsRefreshToken", "")

        // Step 5: Exchange CCI token for CCS token
        val (ccsToken, expiresAtMs) = exchangeCciForCcsToken(deviceId, cciAccess, nonCcs, exchangeable)
        val tokens = BluelinkTokens(
            accessToken = "Bearer $ccsToken",
            refreshToken = cciRefresh,
            expiresAtEpochMs = expiresAtMs,
            deviceId = deviceId,
            cciAccessToken = cciAccess,
            nonCcsToken = nonCcs,
            exchangeableToken = exchangeable,
            exchangeableRefreshToken = exchRefresh,
            nonCcsRefreshToken = nonCcsRefresh
        )
        val vehicles = listVehicles(email, tokens)
        BluelinkAuthResult.Authenticated(tokens, vehicles)
    }

    private fun exchangeCodeForCciTokens(deviceId: String, code: String): JSONObject {
        val reqBuilder = Request.Builder()
            .url("$cciApiUrl/auth/v1/token?code=${java.net.URLEncoder.encode(code, "UTF-8")}")
            .post("".toRequestBody(null))
        buildFpHeaders(deviceId).forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw BluelinkException("EU CCI token exchange failed (HTTP ${resp.code})")
            return JSONObject(text)
        }
    }

    private fun exchangeCciForCcsToken(
        deviceId: String,
        cciAccess: String,
        nonCcs: String,
        exchangeable: String
    ): Pair<String, Long> {
        val hdrs = buildFpHeaders(deviceId).apply {
            put("authorization", "Bearer ${cciAccess.removePrefix("Bearer ").trim()}")
            put("Authentication", nonCcs)
            if (exchangeable.isNotBlank()) {
                put("exchangeable-token", exchangeable)
                put("non-ccs-token", nonCcs)
            }
        }
        val reqBuilder = Request.Builder()
            .url("$cciApiUrl/auth/v1/token-exchange?serviceType=CCS")
            .post("".toRequestBody(null))
        hdrs.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            if (!resp.isSuccessful) throw BluelinkException("EU CCS token exchange failed (HTTP ${resp.code})")
            val json = JSONObject(text)
            val ccs = json.optString("accessToken").ifBlank { json.optString("ccsAccessToken") }
            if (ccs.isBlank()) throw BluelinkException("EU CCS token exchange returned empty token")
            val ttlSec = (json.optLong("expiresTime", 3600L) - 120L).coerceAtLeast(300L)
            return ccs to (System.currentTimeMillis() + ttlSec * 1000L)
        }
    }

    override suspend fun refreshTokens(
        email: String,
        password: String,
        pin: String,
        current: BluelinkTokens
    ): BluelinkTokens = withContext(Dispatchers.IO) {
        when (val relogin = login(email, password, pin, current.deviceId)) {
            is BluelinkAuthResult.Authenticated -> relogin.tokens
            is BluelinkAuthResult.OtpRequired -> throw BluelinkException("Unexpected OTP challenge on EU refresh")
        }
    }

    override suspend fun listVehicles(
        email: String,
        tokens: BluelinkTokens
    ): List<BluelinkVehicle> = withContext(Dispatchers.IO) {
        val reqBuilder = Request.Builder().url("$ccapiBaseUrl/api/v1/spa/vehicles").get()
        spaHeaders(tokens).forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                throw BluelinkException("Failed to fetch Hyundai EU vehicles (HTTP ${resp.code})")
            }
            ensureSpaSuccess(json)
            val arr = json.optJSONObject("resMsg")?.optJSONArray("vehicles") ?: return@use emptyList()
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.optJSONObject(i) ?: continue
                    add(
                        BluelinkVehicle(
                            id = o.getString("vehicleId"),
                            vin = o.optString("vin", ""),
                            nickname = o.optString("nickname", "IONIQ 5").ifBlank { "IONIQ 5" },
                            model = o.optString("vehicleName", "").takeIf { it.isNotBlank() },
                            ccs2ProtocolSupport = o.optInt("ccuCCS2ProtocolSupport", 0)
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
        if (forceRefresh) {
            val wakeReq = Request.Builder()
                .url("$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/ccs2/carstatus")
                .get()
            spaHeaders(tokens, vehicle.ccs2ProtocolSupport).forEach { (k, v) -> wakeReq.header(k, v) }
            httpClient.newCall(wakeReq.build()).execute().use { resp ->
                if (!resp.isSuccessful) throw BluelinkException("EU vehicle wake failed (HTTP ${resp.code})")
            }
            delay(forceWakePollDelayMs)
        }

        val latestReq = Request.Builder()
            .url("$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/ccs2/carstatus/latest")
            .get()
        spaHeaders(tokens, vehicle.ccs2ProtocolSupport).forEach { (k, v) -> latestReq.header(k, v) }

        httpClient.newCall(latestReq.build()).execute().use { resp ->
            val text = resp.body?.string().orEmpty()
            val json = runCatching { JSONObject(text) }.getOrNull()
                ?: throw BluelinkException("EU vehicle status returned invalid JSON")
            ensureSpaSuccess(json)
            val vState = BluelinkParseUtils.optNestedObject(json, "resMsg", "state", "Vehicle")
                ?: throw BluelinkException("EU CCS2 status missing resMsg.state.Vehicle")
            parseEuCcs2Vehicle(vState)
        }
    }

    private fun parseEuCcs2Vehicle(v: JSONObject): RemoteVehicleSnapshot {
        val updatedMs = BluelinkParseUtils.parseTimestampMs(v.optString("Date", ""))
        val green = v.optJSONObject("Green")
        val bm = green?.optJSONObject("BatteryManagement")
        val soc = bm?.optJSONObject("BatteryRemain")?.optDouble("Ratio", Double.NaN)
            ?.takeIf { !it.isNaN() && it in 0.0..100.0 }?.toFloat()
        val soh = bm?.optJSONObject("SoH")?.optDouble("Ratio", Double.NaN)
            ?.takeIf { !it.isNaN() && it in 1.0..100.0 }?.toFloat()
        val chargeInfo = green?.optJSONObject("ChargingInformation")
        val plugged = chargeInfo?.optJSONObject("ConnectorFastening")?.optInt("State", 0) == 1
        val chargingObj = chargeInfo?.optJSONObject("Charging")
        val remainMin = chargingObj?.optInt("RemainTime", -1)?.takeIf { it > 0 }
        val chargingActive = chargingObj?.optInt("State", 0) == 1 || (plugged && (remainMin ?: 0) > 0)
        val realTimeKw = BluelinkParseUtils.optNestedObject(green, "Electric", "SmartGrid")
            ?.optDouble("RealTimePower", Double.NaN)?.takeIf { !it.isNaN() && it > 0.0 }?.toFloat()

        val targetSoc = chargeInfo?.optJSONObject("TargetSoC")
        val acLim = targetSoc?.optInt("Standard", -1)?.takeIf { it in 1..100 }
        val dcLim = targetSoc?.optInt("Quick", -1)?.takeIf { it in 1..100 }

        val dt = v.optJSONObject("Drivetrain")
        val odoKm = dt?.optDouble("Odometer", Double.NaN)?.takeIf { !it.isNaN() && it > 0.0 }?.toFloat()
        val dte = BluelinkParseUtils.optNestedObject(dt, "FuelSystem", "DTE")
        val rangeKm = if (dte != null) {
            BluelinkParseUtils.distanceToKm(dte.optDouble("Total", Double.NaN), dte.optInt("Unit", 1))?.roundToInt()
        } else null

        val auxSoc = BluelinkParseUtils.optNestedObject(v, "Electronics", "Battery")
            ?.optDouble("Level", Double.NaN)?.takeIf { !it.isNaN() && it in 0.0..100.0 }?.toFloat()

        val doorRow1 = BluelinkParseUtils.optNestedObject(v, "Cabin", "Door", "Row1")
        val doorRow2 = BluelinkParseUtils.optNestedObject(v, "Cabin", "Door", "Row2")
        val flOpen = doorRow1?.optJSONObject("Driver")?.let { it.optInt("Open", 0) != 0 }
        val frOpen = doorRow1?.optJSONObject("Passenger")?.let { it.optInt("Open", 0) != 0 }
        val rlOpen = doorRow2?.optJSONObject("Left")?.let { it.optInt("Open", 0) != 0 }
        val rrOpen = doorRow2?.optJSONObject("Right")?.let { it.optInt("Open", 0) != 0 }
        val drvLockNode = doorRow1?.optJSONObject("Driver")
        val isLocked = if (drvLockNode != null && drvLockNode.has("Lock")) {
            drvLockNode.optInt("Lock", 1) == 0
        } else null

        val body = v.optJSONObject("Body")
        val hoodOpen = body?.optJSONObject("Hood")?.let { it.optInt("Open", 0) != 0 }
        val trunkOpen = body?.optJSONObject("Trunk")?.let { it.optInt("Open", 0) != 0 }

        return RemoteVehicleSnapshot(
            telemetry = VehicleTelemetry(
                timestamp = updatedMs,
                soc = soc,
                soh = soh,
                odometer = odoKm,
                chargingState = if (chargingActive) ChargingState.CHARGING_AC else ChargingState.NOT_CHARGING,
                chargePower = realTimeKw,
                chargeTimeRemainingMin = remainMin,
                auxBatterySoc = auxSoc,
                clusterRange = rangeKm,
                doorDriverOpen = flOpen,
                doorPassengerOpen = frOpen,
                doorRearLeftOpen = rlOpen,
                doorRearRightOpen = rrOpen,
                hoodOpen = hoodOpen,
                tailgateOpen = trunkOpen
            ),
            isLocked = isLocked,
            isPluggedIn = plugged,
            acChargeLimitPct = acLim,
            dcChargeLimitPct = dcLim,
            vehicleUpdatedEpochMs = updatedMs
        )
    }

    private fun obtainControlToken(pin: String, tokens: BluelinkTokens): String {
        if (pin.isBlank()) throw BluelinkException("Bluelink PIN is required for EU remote commands")
        val body = JSONObject().put("deviceId", tokens.deviceId).put("pin", pin)
        val req = Request.Builder()
            .url("$ccapiBaseUrl/api/v1/user/pin?token=")
            .header("Authorization", tokens.accessToken)
            .header("Content-Type", "application/json")
            .header("User-Agent", "okhttp/3.12.0")
            .put(body.toString().toRequestBody(JSON_MEDIA))
            .build()
        httpClient.newCall(req).execute().use { resp ->
            val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
            val ctrl = json?.optString("controlToken", "").orEmpty()
            if (!resp.isSuccessful || ctrl.isBlank()) {
                throw BluelinkException("Hyundai EU PIN verification failed")
            }
            return "Bearer $ctrl"
        }
    }

    override suspend fun executeCommand(
        email: String,
        pin: String,
        tokens: BluelinkTokens,
        vehicle: BluelinkVehicle,
        command: RemoteCommand
    ): String = withContext(Dispatchers.IO) {
        val isCcs2 = vehicle.ccs2ProtocolSupport != 0
        val controlToken = if (isCcs2) obtainControlToken(pin, tokens) else null
        val hdrs = spaHeaders(tokens, vehicle.ccs2ProtocolSupport).toMutableMap()
        if (controlToken != null) {
            hdrs["Authorization"] = controlToken
            hdrs["AuthorizationCCSP"] = controlToken
        }

        val (url, payload) = when (command) {
            RemoteCommand.Lock -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/door" to JSONObject().put("command", "close")
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/door" to JSONObject().put("action", "close").put("deviceId", tokens.deviceId)
            }
            RemoteCommand.Unlock -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/door" to JSONObject().put("command", "open")
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/door" to JSONObject().put("action", "open").put("deviceId", tokens.deviceId)
            }
            is RemoteCommand.StartClimate -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/temperature" to JSONObject()
                    .put("command", "start")
                    .put("ignitionDuration", 10)
                    .put("hvacTempType", 1)
                    .put("hvacTemp", command.targetTempCelsius.toDouble())
                    .put("tempUnit", "C")
                    .put("windshieldFrontDefogState", command.defrost)
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/temperature" to JSONObject()
                    .put("action", "start")
                    .put("hvacType", 0)
                    .put("options", JSONObject().put("defrost", command.defrost).put("heating1", if (command.defrost) 1 else 0).put("igniOnDuration", 10))
                    .put("tempCode", BluelinkParseUtils.celsiusToHexCode(command.targetTempCelsius))
                    .put("unit", "C")
            }
            RemoteCommand.StopClimate -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/temperature" to JSONObject().put("command", "stop")
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/temperature" to JSONObject()
                    .put("action", "stop").put("hvacType", 0).put("tempCode", "10H").put("unit", "C")
            }
            RemoteCommand.StartCharge -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/charge" to JSONObject().put("command", "start")
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/charge" to JSONObject().put("action", "start").put("deviceId", tokens.deviceId)
            }
            RemoteCommand.StopCharge -> if (isCcs2) {
                "$ccapiBaseUrl/api/v2/spa/vehicles/${vehicle.id}/ccs2/control/charge" to JSONObject().put("command", "stop")
            } else {
                "$ccapiBaseUrl/api/v1/spa/vehicles/${vehicle.id}/control/charge" to JSONObject().put("action", "stop").put("deviceId", tokens.deviceId)
            }
        }

        val reqBuilder = Request.Builder().url(url).post(payload.toString().toRequestBody(JSON_MEDIA))
        hdrs.forEach { (k, v) -> reqBuilder.header(k, v) }
        httpClient.newCall(reqBuilder.build()).execute().use { resp ->
            val json = runCatching { JSONObject(resp.body?.string().orEmpty()) }.getOrNull()
            if (!resp.isSuccessful || json == null) {
                throw BluelinkException("${command.label} failed (HTTP ${resp.code})")
            }
            ensureSpaSuccess(json)
            "${command.label} sent to ${vehicle.nickname}"
        }
    }

    private fun ensureSpaSuccess(json: JSONObject) {
        if (json.optString("retCode", "S") == "F") {
            val resCode = json.optString("resCode")
            val resMsg = json.optString("resMsg", "Hyundai EU API error")
            throw BluelinkException(
                "$resMsg ($resCode)",
                isRateLimited = resCode == "5091"
            )
        }
    }
}