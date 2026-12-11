package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HyundaiCanadaDriverTest {

    private lateinit var server: MockWebServer
    private lateinit var driver: HyundaiCanadaDriver

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        driver = HyundaiCanadaDriver(
            apiUrl = server.url("/tods/api/").toString(),
            httpClient = OkHttpClient()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loginHandles7110OtpChallengeAndCompletesVerification() = runTest {
        // 1. v2/login -> 7110 OTP required
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                  "responseHeader": {"responseCode": 1},
                  "error": {"errorCode": "7110", "errorDesc": "MFA required"},
                  "result": {"otpKey": "OTP-KEY-1", "hasEmail": true, "hasSms": true, "email": "d***@example.com", "sms": "***-1234"}
                }"""
            )
        )
        // 2. mfa/verify
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"responseHeader": {"responseCode": 0}}""")
        )

        val step1 = driver.login("dan@example.ca", "pw", "1234", "dev-ca-1")
        assertTrue(step1 is BluelinkAuthResult.OtpRequired)
        val challenge = (step1 as BluelinkAuthResult.OtpRequired).challenge
        assertEquals("OTP-KEY-1", challenge.otpKey)
        assertTrue(challenge.hasEmail)

        // 3. mfa/sendotp
        server.enqueue(
            MockResponse().setResponseCode(200).setBody("""{"responseHeader": {"responseCode": 0}}""")
        )
        driver.requestOtp("dan@example.ca", challenge, "EMAIL", "dev-ca-1")

        // 4. mfa/validateotp -> otpValidationKey
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"responseHeader": {"responseCode": 0}, "result": {"verifiedOtp": true, "otpValidationKey": "VAL-KEY-1"}}"""
            )
        )
        // 5. mfa/genmfatkn -> accessToken + refreshToken
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"responseHeader": {"responseCode": 0}, "result": {"token": {"accessToken": "ca-acc", "refreshToken": "ca-ref", "expireIn": "1800"}}}"""
            )
        )
        // 6. vhcllst -> vehicles
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"responseHeader": {"responseCode": 0}, "result": {"vehicles": [{"vehicleId": "CA-V1", "vin": "KM8CA001", "nickName": "CA IONIQ 5", "modelName": "IONIQ 5", "genType": "G3"}]}}"""
            )
        )

        val auth = driver.verifyOtp("dan@example.ca", "pw", "1234", challenge, "654321", "dev-ca-1")
        assertEquals("ca-acc", auth.tokens.accessToken)
        assertEquals("CA-V1", auth.vehicles.single().id)
    }

    @Test
    fun cachedStatusAndPinAuthenticatedLockCommand() = runTest {
        // lstvhclsts
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                  "responseHeader": {"responseCode": 0},
                  "result": {
                    "status": {
                      "lastStatusDate": "20261210190000",
                      "doorLock": true,
                      "airCtrlOn": false,
                      "hoodOpen": false,
                      "trunkOpen": false,
                      "battery": {"batSoc": 91},
                      "evStatus": {
                        "batteryStatus": 80,
                        "batteryCharge": false,
                        "batteryPlugin": 0,
                        "drvDistance": [{"rangeByFuel": {"evModeRange": {"value": 410, "unit": 1}}}]
                      }
                    }
                  }
                }"""
            )
        )
        val tokens = BluelinkTokens("ca-acc", "ca-ref", Long.MAX_VALUE, "dev-ca-1")
        val vehicle = BluelinkVehicle("CA-V1", "KM8CA001", "CA IONIQ 5", "IONIQ 5", "G3")

        val snap = driver.fetchVehicleStatus("dan@example.ca", "1234", tokens, vehicle, forceRefresh = false)
        assertEquals("/tods/api/lstvhclsts", server.takeRequest().path)
        assertEquals(80f, snap.telemetry.soc ?: 0f, 0.1f)
        assertEquals(410, snap.telemetry.clusterRange)
        assertEquals(91f, snap.telemetry.auxBatterySoc ?: 0f, 0.1f)

        // vrfypin -> pAuth, then drlck
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"responseHeader": {"responseCode": 0}, "result": {"pAuth": "PAUTH-XYZ"}}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200)
                .addHeader("transactionId", "TX-1")
                .setBody("""{"responseHeader": {"responseCode": 0}}""")
        )

        driver.executeCommand("dan@example.ca", "1234", tokens, vehicle, RemoteCommand.Lock)
        val pinReq = server.takeRequest()
        assertEquals("/tods/api/vrfypin", pinReq.path)
        val lockReq = server.takeRequest()
        assertEquals("/tods/api/drlck", lockReq.path)
        assertEquals("PAUTH-XYZ", lockReq.getHeader("pAuth"))
    }
}