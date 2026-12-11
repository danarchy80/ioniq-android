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
import java.security.KeyPairGenerator
import java.security.interfaces.RSAPublicKey
import java.util.Base64

class HyundaiEuropeDriverTest {

    private lateinit var server: MockWebServer
    private lateinit var driver: HyundaiEuropeDriver

    @Before
    fun setUp() {
        server = MockWebServer()
        server.start()
        val base = server.url("/").toString().trimEnd('/')
        driver = HyundaiEuropeDriver(
            idpHost = base,
            cciApiUrl = base,
            ccapiBaseUrl = base,
            httpClient = OkHttpClient(),
            forceWakePollDelayMs = 10L
        )
    }

    @After
    fun tearDown() {
        server.shutdown()
    }

    @Test
    fun computesDeterministicXorStampAndXFingerprintHmac() {
        val stamp = HyundaiEuropeDriver.computeStamp(epochSeconds = 1_700_000_000L)
        assertTrue("Stamp should be non-empty base64", stamp.length > 40)

        val headers = mapOf(
            "client-id" to "com.hyundai.oneapp.eu",
            "client-name" to "HyundaiEU",
            "client-version" to "1.4.0",
            "client-os-code" to "android",
            "client-os-version" to "14",
            "X-Timestamp" to "1700000000000"
        )
        val fp = HyundaiEuropeDriver.computeXFingerprint(headers, body = "")
        assertEquals(64, fp.length)
        assertTrue(fp.all { it in '0'..'9' || it in 'a'..'f' })
    }

    @Test
    fun loginPerformsOneAppCciExchangeAndFetchesCcs2CachedStatus() = runTest {
        val kpg = KeyPairGenerator.getInstance("RSA").apply { initialize(2048) }
        val pub = kpg.generateKeyPair().public as RSAPublicKey
        val nB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(pub.modulus.toByteArray())
        val eB64 = Base64.getUrlEncoder().withoutPadding().encodeToString(pub.publicExponent.toByteArray())

        // 1. authorize
        server.enqueue(MockResponse().setResponseCode(200).setBody("<html>login</html>"))
        // 2. accounts/certs
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"retValue":{"kid":"k1","n":"$nB64","e":"$eB64"}}"""
            )
        )
        // 3. signin -> 302 with code
        server.enqueue(
            MockResponse().setResponseCode(302)
                .addHeader("Location", "https://oneapp.hyundai.com/redirect?code=AUTH-CODE-99")
        )
        // 4. /auth/v1/token -> CCI tokens
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"accessToken":"cci-acc","refreshToken":"cci-ref","nonCcsToken":"non-ccs","exchangeableAccessToken":"exch-acc","expiresIn":3600}"""
            )
        )
        // 5. /auth/v1/token-exchange?serviceType=CCS -> CCS token
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"accessToken":"ccs-bearer-1","expiresTime":3600}"""
            )
        )
        // 6. /api/v1/spa/vehicles -> vehicle list
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{"retCode":"S","resCode":"0000","resMsg":{"vehicles":[{"vehicleId":"EU-V1","vin":"TMAEU001","nickname":"EU IONIQ 5","vehicleName":"IONIQ 5","ccuCCS2ProtocolSupport":1}]}}"""
            )
        )

        val auth = driver.login("dan@example.eu", "eu-secret", "1234", "dev-eu-1")
            as BluelinkAuthResult.Authenticated
        assertEquals("Bearer ccs-bearer-1", auth.tokens.accessToken)
        assertEquals("EU-V1", auth.vehicles.single().id)
        assertEquals(1, auth.vehicles.single().ccs2ProtocolSupport)

        // 7. Cached CCS2 carstatus/latest
        server.enqueue(
            MockResponse().setResponseCode(200).setBody(
                """{
                  "retCode": "S",
                  "resCode": "0000",
                  "resMsg": {
                    "state": {
                      "Vehicle": {
                        "Date": "20261210193000",
                        "Drivetrain": {
                          "Odometer": 24500.5,
                          "FuelSystem": {"DTE": {"Total": 388, "Unit": 1}}
                        },
                        "Electronics": {"Battery": {"Level": 84}},
                        "Cabin": {
                          "Door": {
                            "Row1": {"Driver": {"Open": 0, "Lock": 0}, "Passenger": {"Open": 0, "Lock": 0}},
                            "Row2": {"Left": {"Open": 0, "Lock": 0}, "Right": {"Open": 0, "Lock": 0}}
                          }
                        },
                        "Body": {"Hood": {"Open": 0}, "Trunk": {"Open": 1}},
                        "Green": {
                          "BatteryManagement": {
                            "BatteryRemain": {"Ratio": 77.0},
                            "SoH": {"Ratio": 99.2}
                          },
                          "ChargingInformation": {
                            "ConnectorFastening": {"State": 1},
                            "Charging": {"RemainTime": 35, "State": 1},
                            "TargetSoC": {"Standard": 80, "Quick": 90}
                          },
                          "Electric": {"SmartGrid": {"RealTimePower": 10.8}}
                        }
                      }
                    }
                  }
                }"""
            )
        )

        val snap = driver.fetchVehicleStatus(
            "dan@example.eu",
            "1234",
            auth.tokens,
            auth.vehicles.single(),
            forceRefresh = false
        )
        assertEquals(77.0f, snap.telemetry.soc ?: 0f, 0.1f)
        assertEquals(99.2f, snap.telemetry.soh ?: 0f, 0.1f)
        assertEquals(24500.5f, snap.telemetry.odometer ?: 0f, 0.1f)
        assertEquals(388, snap.telemetry.clusterRange)
        assertEquals(84f, snap.telemetry.auxBatterySoc ?: 0f, 0.1f)
        assertEquals(10.8f, snap.telemetry.chargePower ?: 0f, 0.1f)
        assertEquals(ChargingState.CHARGING_AC, snap.telemetry.chargingState)
        assertEquals(true, snap.isLocked)
        assertEquals(true, snap.telemetry.tailgateOpen)
    }
}