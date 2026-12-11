package com.ioniq.bluelink.driver

import com.ioniq.bluelink.*
import com.ioniq.data.model.ChargingState
import kotlinx.coroutines.test.runTest
import okhttp3.OkHttpClient
import okhttp3.mockwebserver.MockResponse
import okhttp3.mockwebserver.MockWebServer
import org.junit.After
import org.junit.Assert.*
import org.junit.Before
import org.junit.Test

class HyundaiUsaDriverTest {

    private lateinit var server: MockWebServer
    private lateinit var driver: HyundaiUsaDriver

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        driver = HyundaiUsaDriver(
            baseUrl = server.url("/").toString().trimEnd('/'),
            httpClient = OkHttpClient()
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun loginFetchesOAuthTokensAndEnrolledVehicles() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"access_token":"usa-acc-1","refresh_token":"usa-ref-1","expires_in":"1800"}"""
            )
        )
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                  "enrolledVehicleDetails": [{
                    "vehicleDetails": {
                      "regid": "REG-99",
                      "vin": "KM8KRDAF1PU123456",
                      "nickName": "My IONIQ 5",
                      "modelCode": "IONIQ 5",
                      "vehicleGeneration": "3",
                      "evStatus": "E"
                    }
                  }]
                }"""
            )
        )

        val res = driver.login("dan@example.com", "pw", "1234", "dev-1")
        assertTrue(res is BluelinkAuthResult.Authenticated)
        val auth = res as BluelinkAuthResult.Authenticated
        assertEquals("usa-acc-1", auth.tokens.accessToken)
        assertEquals(1, auth.vehicles.size)
        assertEquals("REG-99", auth.vehicles[0].id)
        assertEquals("KM8KRDAF1PU123456", auth.vehicles[0].vin)
    }

    @Test
    fun loginFlagsInvalidCredentialsForLockoutProtection() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(401).setBody(
                """{"systemName":"IDM","functionName":"customerLogin","errorSubCode":"IDM_401","errorMessage":"Invalid username or password"}"""
            )
        )

        try {
            driver.login("dan@example.com", "wrong", "1234", "dev-1")
            fail("Expected BluelinkException")
        } catch (e: BluelinkException) {
            assertTrue("Should mark invalid credentials to halt retries", e.isInvalidCredentials)
        }
    }

    @Test
    fun fetchVehicleStatusMapsUsaPayloadAndRespectsRefreshHeader() = runTest {
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                  "vehicleStatus": {
                    "dateTime": "2026-12-10T18:30:00Z",
                    "doorLock": true,
                    "airCtrlOn": false,
                    "doorOpen": {"frontLeft": 0, "frontRight": 0, "backLeft": 0, "backRight": 1},
                    "hoodOpen": false,
                    "trunkOpen": false,
                    "battery": {"batSoc": 88},
                    "evStatus": {
                      "batteryStatus": 74,
                      "batteryCharge": true,
                      "batteryPlugin": 2,
                      "remainTime2": {"atc": {"value": 45, "unit": 1}},
                      "drvDistance": [{
                        "rangeByFuel": {
                          "evModeRange": {"value": 220, "unit": 3}
                        }
                      }],
                      "reservChargeInfos": {
                        "targetSOClist": [
                          {"plugType": 0, "targetSOClevel": 80},
                          {"plugType": 1, "targetSOClevel": 90}
                        ]
                      }
                    }
                  }
                }"""
            )
        )

        val tokens = BluelinkTokens("usa-acc-1", "usa-ref-1", Long.MAX_VALUE, "dev-1")
        val vehicle = BluelinkVehicle("REG-99", "KM8KRDAF1PU123456", "IONIQ 5", "IONIQ 5", "3")
        val snap = driver.fetchVehicleStatus("dan@example.com", "1234", tokens, vehicle, forceRefresh = false)

        val recorded = server.takeRequest()
        assertEquals("false", recorded.getHeader("REFRESH"))
        assertEquals(74f, snap.telemetry.soc ?: 0f, 0.1f)
        assertEquals(88f, snap.telemetry.auxBatterySoc ?: 0f, 0.1f)
        assertEquals(ChargingState.CHARGING_AC, snap.telemetry.chargingState)
        assertEquals(45, snap.telemetry.chargeTimeRemainingMin)
        // 220 miles -> ~354 km
        assertEquals(354, snap.telemetry.clusterRange)
        assertEquals(true, snap.isLocked)
        assertEquals(true, snap.isPluggedIn)
        assertEquals(true, snap.telemetry.doorRearRightOpen)
        assertEquals(false, snap.telemetry.doorDriverOpen)
        assertEquals(90, snap.acChargeLimitPct)
        assertEquals(80, snap.dcChargeLimitPct)
    }

    @Test
    fun executeCommandPostsExpectedUsaEndpoints() = runTest {
        server.enqueue(MockResponse().setResponseCode(200).setBody("""{"status":"ok"}"""))
        val tokens = BluelinkTokens("usa-acc-1", "usa-ref-1", Long.MAX_VALUE, "dev-1")
        val vehicle = BluelinkVehicle("REG-99", "KM8KRDAF1PU123456", "IONIQ 5", "IONIQ 5", "3")

        driver.executeCommand("dan@example.com", "1234", tokens, vehicle, RemoteCommand.Lock)
        val req = server.takeRequest()
        assertEquals("/ac/v2/rcs/rdo/off", req.path)
        assertEquals("1234", req.getHeader("blueLinkServicePin"))
    }
}