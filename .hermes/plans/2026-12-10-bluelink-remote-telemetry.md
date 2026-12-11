# Bluelink Out-of-Car Telemetry & Guarded Remote Controls Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Add out-of-car telemetry and default-guarded remote vehicle controls (Lock/Unlock, Climate, Start/Stop Charge, and 12V-protected Wake Refresh) to the unified `TelemetryDashboard` via a priority cascade (`OBD_LIVE` → `HOME_ASSISTANT` `kia_uvo` → Direct `BLUELINK_CLOUD` [USA, Canada, Europe] → `LOCAL_CACHE`).

**Architecture:** Introduce a `com.ioniq.bluelink` package with `EncryptedSharedPreferences`-backed credential storage, a 15-minute/12V-floor `WakeCooldownGuard`, and pluggable `BluelinkRegionDriver` implementations (`HyundaiUsaDriver`, `HyundaiCanadaDriver`, `HyundaiEuropeDriver`), paired with a `HaKiaUvoMapper` extension on `HomeAssistantClient`. `VehicleRepository` coordinates source priority so live OBD-II always wins in-car, Home Assistant `kia_uvo` entities/services take over when HA is authenticated out-of-car, direct Bluelink REST handles cellular away-from-LAN use, and Room provides offline fallback — all rendered on the existing Material You `TelemetryDashboard`.

**Tech Stack:** Kotlin 2.0, Jetpack Compose Material 3 (Material You), Coroutines/StateFlow, OkHttp 4.12 (`MockWebServer` in JVM tests), `EncryptedSharedPreferences`, `org.json`, JDK `javax.crypto` (`RSA/ECB/PKCS1Padding`, `HmacSHA256`), Room, JUnit 4 + Mockito-Kotlin.

**Spec:** `docs/superpowers/specs/2026-12-10-bluelink-remote-telemetry-design.md`

## Global Constraints

- `compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`, `JavaVersion.VERSION_17`.
- Zero new runtime APK dependencies in `app/build.gradle.kts`; only `testImplementation("org.json:json:20240303")` and `testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")` may be added.
- Store Bluelink credentials, PIN, tokens, and `deviceId` exclusively in `EncryptedSharedPreferences` (`"bluelink_config_encrypted"`); never log `password`, `pin`, or raw tokens to `Timber` or `LogBuffer`.
- Halt automatic retries immediately when `BluelinkException.isInvalidCredentials == true` to prevent Hyundai account lockouts.
- Default all remote syncs to **cached** reads; gate force-wake (`Wake Car & Refresh`) behind a 15-minute (`900_000L` ms) persisted cooldown and refuse force-wake if `auxBatterySoc < 40f` or `auxBatteryVoltage < 12.0f`.
- Keep one unified Telemetry screen (no 4th bottom-nav tab) and guard remote actions + force-wake behind a default-off `"Unlock Remote Commands"` switch that auto-relocks after 60 seconds.
- Use `MaterialTheme.colorScheme.*` and `HomeColorTokens.kt` semantic tokens (`ChipGood`, `ChipWarn`, `ChipBad`, `ChipAccent`, `ChipValue`, `ChipLabel`) across all new UI; no hardcoded dark-only hex colors.
- Run builds and tests with `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug` and verify `app/build/test-results/testDebugUnitTest/TEST-*.xml` reports `failures="0"` and `errors="0"`.

---

## Planned File Map

- **Modify:** `app/build.gradle.kts` — add JVM test-only `org.json:json:20240303` and `com.squareup.okhttp3:mockwebserver:4.12.0`.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/BluelinkModels.kt` — domain enums, snapshots, auth results, exceptions, and remote commands.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/WakeCooldownGuard.kt` — pure 15-minute cooldown & 12V low-battery guard.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/BluelinkCredentialStore.kt` — `SharedPreferences`-backed encrypted credential/token/vehicle/cooldown store.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/driver/BluelinkRegionDriver.kt` — regional Bluelink API interface + common JSON/unit helpers.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiUsaDriver.kt` — MyHyundai USA OAuth, enrollment, cached/forced status, and EV remote controls.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiCanadaDriver.kt` — MyBluelink Canada login, `7110` Email/SMS OTP flow, cached/forced status, and `vrfypin` `pAuth` remote controls.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiEuropeDriver.kt` — Hyundai Europe OneApp/CCI RSA-JWK + `X-Fingerprint` HMAC login, XOR `Stamp`, `/ccs2/carstatus/latest`, and remote controls.
- **Create:** `app/src/main/kotlin/com/ioniq/bluelink/BluelinkClient.kt` — coroutine-safe client managing token refresh, lockout latch, wake guard, and driver dispatch.
- **Create:** `app/src/main/kotlin/com/ioniq/ha/HaKiaUvoMapper.kt` — pure mapper/aggregator turning HA `get_states` & `state_changed` `kia_uvo` entities into `RemoteVehicleSnapshot`.
- **Modify:** `app/src/main/kotlin/com/ioniq/ha/HomeAssistantClient.kt` — subscribe to `kia_uvo` states on `auth_ok` and dispatch HA `call_service` remote actions.
- **Create:** `app/src/main/kotlin/com/ioniq/data/repository/SourcePriorityResolver.kt` — pure priority state machine (`OBD_LIVE > HOME_ASSISTANT > BLUELINK_CLOUD > LOCAL_CACHE > NONE`).
- **Modify:** `app/src/main/kotlin/com/ioniq/data/repository/VehicleRepository.kt` — wire `BluelinkClient`, HA `remoteSnapshot`, Room startup cache, and remote command methods.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/VehicleViewModel.kt` — expose remote source, Bluelink auth/OTP/vehicle state, cooldown, and remote command actions.
- **Create:** `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt` — `TelemetrySourceBanner` and default-locked 60s auto-relock `RemoteControlsCard`.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/HomeScreen.kt` & `HomeTelemetry.kt` — render `TelemetryDashboard` out-of-car with source banner and guarded remote controls card.
- **Create:** `app/src/main/kotlin/com/ioniq/ui/screens/BluelinkSettingsSection.kt` & **Modify:** `HomeSettingsOverlay.kt` — Bluelink region/account/OTP/vehicle settings card + HA `kia_uvo` prefix field.

---

### Task 1: Test Dependencies, Bluelink Models, 12V Wake Cooldown Guard, and Credential Store

**Files:**
- Modify: `app/build.gradle.kts:104-113`
- Create: `app/src/main/kotlin/com/ioniq/bluelink/BluelinkModels.kt`
- Create: `app/src/main/kotlin/com/ioniq/bluelink/WakeCooldownGuard.kt`
- Create: `app/src/main/kotlin/com/ioniq/bluelink/BluelinkCredentialStore.kt`
- Test: `app/src/test/kotlin/com/ioniq/bluelink/WakeCooldownAndStoreTest.kt`

**Interfaces:**
- Consumes: `com.ioniq.data.model.VehicleTelemetry`, `android.content.SharedPreferences`
- Produces: `BluelinkRegion`, `TelemetrySource`, `BluelinkVehicle`, `BluelinkTokens`, `BluelinkOtpChallenge`, `BluelinkAuthResult`, `BluelinkException`, `RemoteCommand`, `RemoteVehicleSnapshot`, `RemoteCommandStatus`, `WakeCooldownGuard`, `BluelinkCredentialStore`

- [ ] **Step 1: Add JVM test dependencies for `org.json` and `MockWebServer` in `app/build.gradle.kts`**

Update the `// Testing` block in `app/build.gradle.kts`:

```kotlin
    // Testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.8.0")
    testImplementation("org.mockito.kotlin:mockito-kotlin:5.3.1")
    testImplementation("app.cash.turbine:turbine:1.1.0")
    testImplementation("org.json:json:20240303")
    testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
```

- [ ] **Step 2: Write the failing unit test `WakeCooldownAndStoreTest.kt`**

Create `app/src/test/kotlin/com/ioniq/bluelink/WakeCooldownAndStoreTest.kt`:

```kotlin
package com.ioniq.bluelink

import android.content.SharedPreferences
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock

class WakeCooldownAndStoreTest {

    private fun inMemoryPrefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val prefs = mock<SharedPreferences>()
        val editor = mock<SharedPreferences.Editor>()

        `when`(prefs.getString(any(), anyOrNull())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? String) ?: inv.getArgument(1)
        }
        `when`(prefs.getLong(any(), any())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? Long) ?: inv.getArgument(1)
        }
        `when`(prefs.getInt(any(), any())).thenAnswer { inv ->
            (store[inv.getArgument<String>(0)] as? Int) ?: inv.getArgument(1)
        }
        `when`(prefs.edit()).thenReturn(editor)
        `when`(editor.putString(any(), anyOrNull())).thenAnswer { inv ->
            val key = inv.getArgument<String>(0)
            val value = inv.getArgument<String?>(1)
            if (value == null) store.remove(key) else store[key] = value
            editor
        }
        `when`(editor.putLong(any(), any())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<Long>(1)
            editor
        }
        `when`(editor.putInt(any(), any())).thenAnswer { inv ->
            store[inv.getArgument(0)] = inv.getArgument<Int>(1)
            editor
        }
        `when`(editor.clear()).thenAnswer {
            store.clear()
            editor
        }
        `when`(editor.apply()).thenAnswer { }
        return prefs
    }

    @Test
    fun wakeGuardEnforces15MinuteCooldownAnd12vFloor() {
        val t0 = 1_700_000_000_000L
        assertEquals(
            WakeCooldownGuard.Decision.Allowed,
            WakeCooldownGuard.evaluate(nowMs = t0, lastWakeMs = 0L, auxSoc = 85f, auxVoltage = 12.6f)
        )

        val midCooldown = WakeCooldownGuard.evaluate(
            nowMs = t0 + 5 * 60_000L,
            lastWakeMs = t0,
            auxSoc = 85f,
            auxVoltage = 12.6f
        )
        assertTrue(midCooldown is WakeCooldownGuard.Decision.CooldownActive)
        assertEquals(600, (midCooldown as WakeCooldownGuard.Decision.CooldownActive).remainingSeconds)

        val lowSoc = WakeCooldownGuard.evaluate(
            nowMs = t0 + 20 * 60_000L,
            lastWakeMs = t0,
            auxSoc = 35f,
            auxVoltage = 12.4f
        )
        assertTrue(lowSoc is WakeCooldownGuard.Decision.LowAuxBattery)

        val lowVolt = WakeCooldownGuard.evaluate(
            nowMs = t0 + 20 * 60_000L,
            lastWakeMs = t0,
            auxSoc = null,
            auxVoltage = 11.8f
        )
        assertTrue(lowVolt is WakeCooldownGuard.Decision.LowAuxBattery)
    }

    @Test
    fun credentialStorePersistsStableDeviceIdCredentialsTokensAndVehicles() {
        val prefs = inMemoryPrefs()
        val store = BluelinkCredentialStore(prefs)
        val firstDeviceId = store.getOrCreateDeviceId()
        assertTrue(firstDeviceId.isNotBlank())
        assertEquals(firstDeviceId, store.getOrCreateDeviceId())

        store.saveCredentials(BluelinkRegion.CANADA, "driver@example.com", "s3cret", "1234")
        assertTrue(store.isConfigured())
        assertEquals(BluelinkRegion.CANADA, store.loadRegion())
        assertEquals("driver@example.com", store.loadEmail())
        assertEquals("s3cret", store.loadPassword())
        assertEquals("1234", store.loadPin())

        val tokens = BluelinkTokens(
            accessToken = "Bearer abc",
            refreshToken = "ref-1",
            expiresAtEpochMs = 1_800_000_000_000L,
            deviceId = firstDeviceId,
            cciAccessToken = "cci-tok"
        )
        store.saveTokens(tokens)
        assertEquals(tokens, store.loadTokens())

        val v1 = BluelinkVehicle("veh-1", "KM8KRDAF1PU000001", "IONIQ 5", "IONIQ 5", "3", 1)
        val v2 = BluelinkVehicle("veh-2", "KM8KRDAF1PU000002", "Kona EV", "Kona", "2", 0)
        store.saveVehicles(listOf(v1, v2))
        assertEquals(v1, store.loadSelectedVehicle())
        store.selectVehicle("veh-2")
        assertEquals(v2, store.loadSelectedVehicle())

        store.clearAll()
        assertFalse(store.isConfigured())
        assertNull(store.loadTokens())
    }
}
```

- [ ] **Step 3: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.WakeCooldownAndStoreTest"`
Expected: FAIL with compilation error (`Unresolved reference: WakeCooldownGuard`, `BluelinkCredentialStore`).

- [ ] **Step 4: Implement `BluelinkModels.kt`, `WakeCooldownGuard.kt`, and `BluelinkCredentialStore.kt`**

Create `app/src/main/kotlin/com/ioniq/bluelink/BluelinkModels.kt`:

```kotlin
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
```

Create `app/src/main/kotlin/com/ioniq/bluelink/WakeCooldownGuard.kt`:

```kotlin
package com.ioniq.bluelink

object WakeCooldownGuard {
    const val COOLDOWN_MS: Long = 15L * 60L * 1000L
    const val MIN_AUX_SOC_PCT: Float = 40.0f
    const val MIN_AUX_VOLTAGE_V: Float = 12.0f

    sealed interface Decision {
        data object Allowed : Decision
        data class CooldownActive(val remainingSeconds: Int) : Decision
        data class LowAuxBattery(val reason: String) : Decision
    }

    fun evaluate(
        nowMs: Long,
        lastWakeMs: Long,
        auxSoc: Float?,
        auxVoltage: Float?
    ): Decision {
        if (auxSoc != null && auxSoc < MIN_AUX_SOC_PCT) {
            return Decision.LowAuxBattery("12V battery low (${auxSoc.toInt()}% < 40%) — car wake blocked")
        }
        if (auxVoltage != null && auxVoltage < MIN_AUX_VOLTAGE_V) {
            return Decision.LowAuxBattery("12V voltage low (${"%.1f".format(auxVoltage)}V < 12.0V) — car wake blocked")
        }
        if (lastWakeMs > 0L) {
            val elapsed = nowMs - lastWakeMs
            if (elapsed in 0 until COOLDOWN_MS) {
                val remSec = ((COOLDOWN_MS - elapsed + 999L) / 1000L).toInt()
                return Decision.CooldownActive(remSec)
            }
        }
        return Decision.Allowed
    }
}
```

Create `app/src/main/kotlin/com/ioniq/bluelink/BluelinkCredentialStore.kt`:

```kotlin
package com.ioniq.bluelink

import android.content.SharedPreferences
import org.json.JSONArray
import org.json.JSONObject
import java.util.UUID

class BluelinkCredentialStore(
    private val prefs: SharedPreferences
) {
    companion object {
        private const val KEY_REGION = "bl_region"
        private const val KEY_EMAIL = "bl_email"
        private const val KEY_PASSWORD = "bl_password"
        private const val KEY_PIN = "bl_pin"
        private const val KEY_DEVICE_ID = "bl_device_id"
        private const val KEY_TOKENS_JSON = "bl_tokens_json"
        private const val KEY_VEHICLES_JSON = "bl_vehicles_json"
        private const val KEY_SELECTED_VEHICLE_ID = "bl_selected_vehicle_id"
        private const val KEY_LAST_FORCE_WAKE_MS = "bl_last_force_wake_ms"
    }

    fun getOrCreateDeviceId(): String {
        val existing = prefs.getString(KEY_DEVICE_ID, null)?.takeIf { it.isNotBlank() }
        if (existing != null) return existing
        val created = UUID.randomUUID().toString()
        prefs.edit().putString(KEY_DEVICE_ID, created).apply()
        return created
    }

    fun saveCredentials(region: BluelinkRegion, email: String, password: String, pin: String) {
        val trimmedEmail = email.trim()
        val effectivePassword = password.ifBlank { loadPassword() ?: "" }
        val effectivePin = pin.trim().ifBlank { loadPin() ?: "" }
        prefs.edit()
            .putString(KEY_REGION, region.name)
            .putString(KEY_EMAIL, trimmedEmail)
            .putString(KEY_PASSWORD, effectivePassword)
            .putString(KEY_PIN, effectivePin)
            .apply()
    }

    fun isConfigured(): Boolean =
        !loadEmail().isNullOrBlank() && !loadPassword().isNullOrBlank()

    fun loadRegion(): BluelinkRegion =
        BluelinkRegion.fromStorage(prefs.getString(KEY_REGION, null))

    fun loadEmail(): String? = prefs.getString(KEY_EMAIL, null)?.takeIf { it.isNotBlank() }
    fun loadPassword(): String? = prefs.getString(KEY_PASSWORD, null)?.takeIf { it.isNotBlank() }
    fun loadPin(): String? = prefs.getString(KEY_PIN, null)?.takeIf { it.isNotBlank() }

    fun saveTokens(tokens: BluelinkTokens) {
        val obj = JSONObject().apply {
            put("accessToken", tokens.accessToken)
            put("refreshToken", tokens.refreshToken)
            put("expiresAtEpochMs", tokens.expiresAtEpochMs)
            put("deviceId", tokens.deviceId)
            if (tokens.cciAccessToken != null) put("cciAccessToken", tokens.cciAccessToken)
            if (tokens.nonCcsToken != null) put("nonCcsToken", tokens.nonCcsToken)
            if (tokens.exchangeableToken != null) put("exchangeableToken", tokens.exchangeableToken)
            if (tokens.exchangeableRefreshToken != null) put("exchangeableRefreshToken", tokens.exchangeableRefreshToken)
            if (tokens.nonCcsRefreshToken != null) put("nonCcsRefreshToken", tokens.nonCcsRefreshToken)
        }
        prefs.edit().putString(KEY_TOKENS_JSON, obj.toString()).apply()
    }

    fun loadTokens(): BluelinkTokens? {
        val raw = prefs.getString(KEY_TOKENS_JSON, null) ?: return null
        return runCatching {
            val obj = JSONObject(raw)
            BluelinkTokens(
                accessToken = obj.getString("accessToken"),
                refreshToken = obj.optString("refreshToken", ""),
                expiresAtEpochMs = obj.getLong("expiresAtEpochMs"),
                deviceId = obj.optString("deviceId", getOrCreateDeviceId()),
                cciAccessToken = obj.optString("cciAccessToken", "").ifBlank { null },
                nonCcsToken = obj.optString("nonCcsToken", "").ifBlank { null },
                exchangeableToken = obj.optString("exchangeableToken", "").ifBlank { null },
                exchangeableRefreshToken = obj.optString("exchangeableRefreshToken", "").ifBlank { null },
                nonCcsRefreshToken = obj.optString("nonCcsRefreshToken", "").ifBlank { null }
            )
        }.getOrNull()
    }

    fun clearTokens() {
        prefs.edit().putString(KEY_TOKENS_JSON, null).apply()
    }

    fun saveVehicles(vehicles: List<BluelinkVehicle>) {
        val arr = JSONArray()
        vehicles.forEach { v ->
            arr.put(JSONObject().apply {
                put("id", v.id)
                put("vin", v.vin)
                put("nickname", v.nickname)
                if (v.model != null) put("model", v.model)
                put("generation", v.generation)
                put("ccs2ProtocolSupport", v.ccs2ProtocolSupport)
            })
        }
        val currentSelected = prefs.getString(KEY_SELECTED_VEHICLE_ID, null)
        val nextSelected = vehicles.firstOrNull { it.id == currentSelected }?.id
            ?: vehicles.firstOrNull()?.id
        prefs.edit()
            .putString(KEY_VEHICLES_JSON, arr.toString())
            .putString(KEY_SELECTED_VEHICLE_ID, nextSelected)
            .apply()
    }

    fun loadVehicles(): List<BluelinkVehicle> {
        val raw = prefs.getString(KEY_VEHICLES_JSON, null) ?: return emptyList()
        return runCatching {
            val arr = JSONArray(raw)
            buildList {
                for (i in 0 until arr.length()) {
                    val o = arr.getJSONObject(i)
                    add(
                        BluelinkVehicle(
                            id = o.getString("id"),
                            vin = o.optString("vin", ""),
                            nickname = o.optString("nickname", "Vehicle"),
                            model = o.optString("model", "").ifBlank { null },
                            generation = o.optString("generation", "3"),
                            ccs2ProtocolSupport = o.optInt("ccs2ProtocolSupport", 0)
                        )
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    fun selectVehicle(vehicleId: String) {
        prefs.edit().putString(KEY_SELECTED_VEHICLE_ID, vehicleId).apply()
    }

    fun loadSelectedVehicle(): BluelinkVehicle? {
        val list = loadVehicles()
        val selectedId = prefs.getString(KEY_SELECTED_VEHICLE_ID, null)
        return list.firstOrNull { it.id == selectedId } ?: list.firstOrNull()
    }

    fun loadLastForceWakeMs(): Long = prefs.getLong(KEY_LAST_FORCE_WAKE_MS, 0L)

    fun recordForceWake(epochMs: Long) {
        prefs.edit().putLong(KEY_LAST_FORCE_WAKE_MS, epochMs).apply()
    }

    fun clearAll() {
        val preservedWake = loadLastForceWakeMs()
        prefs.edit().clear().putLong(KEY_LAST_FORCE_WAKE_MS, preservedWake).apply()
    }
}
```

- [ ] **Step 5: Run test to verify it passes**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.WakeCooldownAndStoreTest"`
Expected: PASS (2 tests, 0 failures).

---

### Task 2: `BluelinkRegionDriver` Interface and `HyundaiUsaDriver` (MyHyundai USA)

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/bluelink/driver/BluelinkRegionDriver.kt`
- Create: `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiUsaDriver.kt`
- Test: `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiUsaDriverTest.kt`

**Interfaces:**
- Consumes: `BluelinkModels.kt`, `VehicleTelemetry`, `ChargingState`, `OkHttpClient`
- Produces: `BluelinkRegionDriver`, `BluelinkParseUtils`, `HyundaiUsaDriver`

- [ ] **Step 1: Write the failing `MockWebServer` test `HyundaiUsaDriverTest.kt`**

Create `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiUsaDriverTest.kt`:

```kotlin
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiUsaDriverTest"`
Expected: FAIL with compilation error (`Unresolved reference: HyundaiUsaDriver`).

- [ ] **Step 3: Implement `BluelinkRegionDriver.kt` and `HyundaiUsaDriver.kt`**

Create `app/src/main/kotlin/com/ioniq/bluelink/driver/BluelinkRegionDriver.kt`:

```kotlin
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
```

Create `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiUsaDriver.kt`:

```kotlin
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
```

- [ ] **Step 4: Run test to verify it passes**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiUsaDriverTest"`
Expected: PASS (4 tests, 0 failures).

---

### Task 3: `HyundaiCanadaDriver` (MyBluelink Canada + MFA OTP + `pAuth` Control)

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiCanadaDriver.kt`
- Test: `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiCanadaDriverTest.kt`

**Interfaces:**
- Consumes: `BluelinkRegionDriver`, `BluelinkParseUtils`, `BluelinkModels.kt`, `OkHttpClient`
- Produces: `HyundaiCanadaDriver`

- [ ] **Step 1: Write the failing `MockWebServer` test `HyundaiCanadaDriverTest.kt`**

Create `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiCanadaDriverTest.kt`:

```kotlin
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiCanadaDriverTest"`
Expected: FAIL with compilation error (`Unresolved reference: HyundaiCanadaDriver`).

- [ ] **Step 3: Implement `HyundaiCanadaDriver.kt`**

Create `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiCanadaDriver.kt`:

```kotlin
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
                    email = result.optString("email", "").ifBlank { null },
                    phone = result.optString("sms", "").ifBlank { null }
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
        val updatedMs = BluelinkParseUtils.parseTimestampMs(st.optString("lastStatusDate", null))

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
```

- [ ] **Step 4: Run test to verify it passes**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiCanadaDriverTest"`
Expected: PASS (2 tests, 0 failures).

---

### Task 4: `HyundaiEuropeDriver` (OneApp/CCI RSA-JWK + `X-Fingerprint` HMAC + XOR `Stamp` + CCS2 Status)

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiEuropeDriver.kt`
- Test: `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiEuropeDriverTest.kt`

**Interfaces:**
- Consumes: `BluelinkRegionDriver`, `BluelinkParseUtils`, `BluelinkModels.kt`, `javax.crypto.Cipher`, `javax.crypto.Mac`
- Produces: `HyundaiEuropeDriver`

- [ ] **Step 1: Write the failing unit test `HyundaiEuropeDriverTest.kt`**

Create `app/src/test/kotlin/com/ioniq/bluelink/driver/HyundaiEuropeDriverTest.kt`:

```kotlin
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
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiEuropeDriverTest"`
Expected: FAIL with compilation error (`Unresolved reference: HyundaiEuropeDriver`).

- [ ] **Step 3: Implement `HyundaiEuropeDriver.kt`**

Create `app/src/main/kotlin/com/ioniq/bluelink/driver/HyundaiEuropeDriver.kt`:

```kotlin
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
            val strippedBody = body.replace(Regex("[ \\t\\n\\x0B\\f\\r]+"), "")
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
                            model = o.optString("vehicleName", "").ifBlank { null },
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
        val updatedMs = BluelinkParseUtils.parseTimestampMs(v.optString("Date", null))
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
```

- [ ] **Step 4: Run test to verify it passes**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.driver.HyundaiEuropeDriverTest"`
Expected: PASS (2 tests, 0 failures).

---

### Task 5: `BluelinkClient` Coordinator (Token Refresh, Lockout Latch, and Wake Cooldown Enforcement)

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/bluelink/BluelinkClient.kt`
- Test: `app/src/test/kotlin/com/ioniq/bluelink/BluelinkClientTest.kt`

**Interfaces:**
- Consumes: `BluelinkCredentialStore`, `WakeCooldownGuard`, `BluelinkRegionDriver`
- Produces: `BluelinkClient` (`signIn`, `sendOtp`, `verifyOtp`, `syncStatus`, `executeCommand`, `selectVehicle`, `signOut`, `latestSnapshot`, `authError`, `otpChallenge`, `vehicles`, `selectedVehicle`)

- [ ] **Step 1: Write the failing unit test `BluelinkClientTest.kt`**

Create `app/src/test/kotlin/com/ioniq/bluelink/BluelinkClientTest.kt`:

```kotlin
package com.ioniq.bluelink

import android.content.SharedPreferences
import com.ioniq.bluelink.driver.BluelinkRegionDriver
import com.ioniq.data.model.VehicleTelemetry
import kotlinx.coroutines.test.runTest
import org.junit.Assert.*
import org.junit.Test
import org.mockito.Mockito.`when`
import org.mockito.kotlin.any
import org.mockito.kotlin.anyOrNull
import org.mockito.kotlin.mock

class BluelinkClientTest {

    private fun prefs(): SharedPreferences {
        val store = mutableMapOf<String, Any?>()
        val p = mock<SharedPreferences>()
        val e = mock<SharedPreferences.Editor>()
        `when`(p.getString(any(), anyOrNull())).thenAnswer { (store[it.getArgument<String>(0)] as? String) ?: it.getArgument(1) }
        `when`(p.getLong(any(), any())).thenAnswer { (store[it.getArgument<String>(0)] as? Long) ?: it.getArgument(1) }
        `when`(p.edit()).thenReturn(e)
        `when`(e.putString(any(), anyOrNull())).thenAnswer {
            val k = it.getArgument<String>(0); val v = it.getArgument<String?>(1)
            if (v == null) store.remove(k) else store[k] = v; e
        }
        `when`(e.putLong(any(), any())).thenAnswer { store[it.getArgument(0)] = it.getArgument<Long>(1); e }
        `when`(e.clear()).thenAnswer { store.clear(); e }
        `when`(e.apply()).thenAnswer { }
        return p
    }

    @Test
    fun latchesAuthErrorOnInvalidCredentialsAndBlocksSubsequentCalls() = runTest {
        var loginCalls = 0
        val fakeDriver = object : BluelinkRegionDriver {
            override val region = BluelinkRegion.USA
            override suspend fun login(email: String, password: String, pin: String, deviceId: String): BluelinkAuthResult {
                loginCalls++
                throw BluelinkException("Invalid password", isInvalidCredentials = true)
            }
            override suspend fun refreshTokens(email: String, password: String, pin: String, current: BluelinkTokens) = current
            override suspend fun listVehicles(email: String, tokens: BluelinkTokens) = emptyList<BluelinkVehicle>()
            override suspend fun fetchVehicleStatus(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, forceRefresh: Boolean) =
                RemoteVehicleSnapshot(VehicleTelemetry(soc = 50f))
            override suspend fun executeCommand(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, command: RemoteCommand) = "ok"
        }

        val client = BluelinkClient(
            store = BluelinkCredentialStore(prefs()),
            drivers = mapOf(BluelinkRegion.USA to fakeDriver)
        )

        val res = client.signIn(BluelinkRegion.USA, "u@example.com", "badpw", "1234")
        assertTrue(res.isFailure)
        assertNotNull(client.authError.value)
        assertEquals(1, loginCalls)

        // Subsequent background sync must NOT hit the server while authError is latched
        val syncRes = client.syncStatus(forceWake = false, auxSoc = 80f, auxVoltage = 12.5f)
        assertTrue(syncRes.isFailure)
        assertEquals(1, loginCalls)
    }

    @Test
    fun enforces15MinCooldownOnForceWakeWhileAllowingCachedSync() = runTest {
        var forceCount = 0
        var cachedCount = 0
        val vehicle = BluelinkVehicle("V1", "VIN1", "IONIQ 5")
        val fakeDriver = object : BluelinkRegionDriver {
            override val region = BluelinkRegion.USA
            override suspend fun login(email: String, password: String, pin: String, deviceId: String) =
                BluelinkAuthResult.Authenticated(
                    BluelinkTokens("tok", "ref", Long.MAX_VALUE, deviceId),
                    listOf(vehicle)
                )
            override suspend fun refreshTokens(email: String, password: String, pin: String, current: BluelinkTokens) = current
            override suspend fun listVehicles(email: String, tokens: BluelinkTokens) = listOf(vehicle)
            override suspend fun fetchVehicleStatus(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, forceRefresh: Boolean): RemoteVehicleSnapshot {
                if (forceRefresh) forceCount++ else cachedCount++
                return RemoteVehicleSnapshot(VehicleTelemetry(soc = if (forceRefresh) 82f else 80f))
            }
            override suspend fun executeCommand(email: String, pin: String, tokens: BluelinkTokens, vehicle: BluelinkVehicle, command: RemoteCommand) = "ok"
        }

        var clockMs = 1_700_000_000_000L
        val client = BluelinkClient(
            store = BluelinkCredentialStore(prefs()),
            drivers = mapOf(BluelinkRegion.USA to fakeDriver),
            clock = { clockMs }
        )

        assertTrue(client.signIn(BluelinkRegion.USA, "u@example.com", "good", "1234").isSuccess)
        assertTrue(client.syncStatus(forceWake = false, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(1, cachedCount)

        // First force wake allowed
        assertTrue(client.syncStatus(forceWake = true, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(1, forceCount)

        // 2 minutes later -> blocked by cooldown
        clockMs += 2 * 60_000L
        val blocked = client.syncStatus(forceWake = true, auxSoc = 85f, auxVoltage = 12.6f)
        assertTrue(blocked.isFailure)
        assertEquals(1, forceCount)

        // Cached sync still allowed during wake cooldown
        assertTrue(client.syncStatus(forceWake = false, auxSoc = 85f, auxVoltage = 12.6f).isSuccess)
        assertEquals(2, cachedCount)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.BluelinkClientTest"`
Expected: FAIL with compilation error (`Unresolved reference: BluelinkClient`).

- [ ] **Step 3: Implement `BluelinkClient.kt`**

Create `app/src/main/kotlin/com/ioniq/bluelink/BluelinkClient.kt`:

```kotlin
package com.ioniq.bluelink

import com.ioniq.bluelink.driver.BluelinkRegionDriver
import com.ioniq.bluelink.driver.HyundaiCanadaDriver
import com.ioniq.bluelink.driver.HyundaiEuropeDriver
import com.ioniq.bluelink.driver.HyundaiUsaDriver
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock

class BluelinkClient(
    private val store: BluelinkCredentialStore,
    private val drivers: Map<BluelinkRegion, BluelinkRegionDriver> = mapOf(
        BluelinkRegion.USA to HyundaiUsaDriver(),
        BluelinkRegion.CANADA to HyundaiCanadaDriver(),
        BluelinkRegion.EUROPE to HyundaiEuropeDriver()
    ),
    private val clock: () -> Long = { System.currentTimeMillis() }
) {
    private val mutex = Mutex()

    private val _isConfigured = MutableStateFlow(store.isConfigured())
    val isConfigured: StateFlow<Boolean> = _isConfigured.asStateFlow()

    private val _region = MutableStateFlow(store.loadRegion())
    val region: StateFlow<BluelinkRegion> = _region.asStateFlow()

    private val _configuredEmail = MutableStateFlow(store.loadEmail())
    val configuredEmail: StateFlow<String?> = _configuredEmail.asStateFlow()

    private val _vehicles = MutableStateFlow(store.loadVehicles())
    val vehicles: StateFlow<List<BluelinkVehicle>> = _vehicles.asStateFlow()

    private val _selectedVehicle = MutableStateFlow(store.loadSelectedVehicle())
    val selectedVehicle: StateFlow<BluelinkVehicle?> = _selectedVehicle.asStateFlow()

    private val _otpChallenge = MutableStateFlow<BluelinkOtpChallenge?>(null)
    val otpChallenge: StateFlow<BluelinkOtpChallenge?> = _otpChallenge.asStateFlow()

    private val _authError = MutableStateFlow<String?>(null)
    val authError: StateFlow<String?> = _authError.asStateFlow()

    private val _latestSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val latestSnapshot: StateFlow<RemoteVehicleSnapshot?> = _latestSnapshot.asStateFlow()

    private fun driverFor(r: BluelinkRegion): BluelinkRegionDriver =
        drivers[r] ?: error("No Bluelink driver registered for $r")

    suspend fun signIn(
        region: BluelinkRegion,
        email: String,
        password: String,
        pin: String
    ): Result<BluelinkAuthResult> = mutex.withLock {
        store.saveCredentials(region, email, password, pin)
        _region.value = region
        _configuredEmail.value = store.loadEmail()
        _isConfigured.value = store.isConfigured()
        _authError.value = null
        _otpChallenge.value = null

        val effectiveEmail = store.loadEmail()
            ?: return@withLock Result.failure(BluelinkException("Email is required"))
        val effectivePw = store.loadPassword()
            ?: return@withLock Result.failure(BluelinkException("Password is required"))
        val effectivePin = store.loadPin().orEmpty()
        val deviceId = store.getOrCreateDeviceId()

        return@withLock runCatching {
            when (val res = driverFor(region).login(effectiveEmail, effectivePw, effectivePin, deviceId)) {
                is BluelinkAuthResult.Authenticated -> {
                    onAuthenticated(res)
                    res
                }
                is BluelinkAuthResult.OtpRequired -> {
                    _otpChallenge.value = res.challenge
                    res
                }
            }
        }.onFailure { handleException(it) }
    }

    suspend fun sendOtp(notifyType: String): Result<Unit> = mutex.withLock {
        val challenge = _otpChallenge.value
            ?: return@withLock Result.failure(BluelinkException("No active OTP challenge"))
        val email = store.loadEmail()
            ?: return@withLock Result.failure(BluelinkException("Missing email"))
        val deviceId = store.getOrCreateDeviceId()
        return@withLock runCatching {
            driverFor(store.loadRegion()).requestOtp(email, challenge, notifyType, deviceId)
            _otpChallenge.value = challenge.copy(deliverySentTo = notifyType)
        }.onFailure { handleException(it) }
    }

    suspend fun verifyOtp(otpCode: String): Result<BluelinkAuthResult.Authenticated> = mutex.withLock {
        val challenge = _otpChallenge.value
            ?: return@withLock Result.failure(BluelinkException("No active OTP challenge"))
        val email = store.loadEmail().orEmpty()
        val pw = store.loadPassword().orEmpty()
        val pin = store.loadPin().orEmpty()
        val deviceId = store.getOrCreateDeviceId()
        return@withLock runCatching {
            val auth = driverFor(store.loadRegion())
                .verifyOtp(email, pw, pin, challenge, otpCode, deviceId)
            _otpChallenge.value = null
            _authError.value = null
            onAuthenticated(auth)
            auth
        }.onFailure { handleException(it) }
    }

    private fun onAuthenticated(auth: BluelinkAuthResult.Authenticated) {
        store.saveTokens(auth.tokens)
        store.saveVehicles(auth.vehicles)
        _vehicles.value = store.loadVehicles()
        _selectedVehicle.value = store.loadSelectedVehicle()
    }

    fun selectVehicle(vehicleId: String) {
        store.selectVehicle(vehicleId)
        _selectedVehicle.value = store.loadSelectedVehicle()
    }

    fun evaluateWakeGuard(auxSoc: Float?, auxVoltage: Float?): WakeCooldownGuard.Decision =
        WakeCooldownGuard.evaluate(
            nowMs = clock(),
            lastWakeMs = store.loadLastForceWakeMs(),
            auxSoc = auxSoc,
            auxVoltage = auxVoltage
        )

    fun recordExternalForceWake() {
        store.recordForceWake(clock())
    }

    suspend fun syncStatus(
        forceWake: Boolean,
        auxSoc: Float?,
        auxVoltage: Float?
    ): Result<RemoteVehicleSnapshot> = mutex.withLock {
        if (_authError.value != null) {
            return@withLock Result.failure(BluelinkException(_authError.value!!, isInvalidCredentials = true))
        }
        if (!store.isConfigured()) {
            return@withLock Result.failure(BluelinkException("Bluelink account not configured"))
        }
        if (forceWake) {
            when (val decision = evaluateWakeGuard(auxSoc, auxVoltage)) {
                is WakeCooldownGuard.Decision.CooldownActive ->
                    return@withLock Result.failure(BluelinkException("Wake cooldown active (${decision.remainingSeconds}s left)"))
                is WakeCooldownGuard.Decision.LowAuxBattery ->
                    return@withLock Result.failure(BluelinkException(decision.reason))
                WakeCooldownGuard.Decision.Allowed -> Unit
            }
        }

        return@withLock runCatching {
            val (tokens, vehicle) = ensureValidSessionLocked()
            val email = store.loadEmail().orEmpty()
            val pin = store.loadPin().orEmpty()
            if (forceWake) store.recordForceWake(clock())
            val snap = driverFor(store.loadRegion())
                .fetchVehicleStatus(email, pin, tokens, vehicle, forceRefresh = forceWake)
            _latestSnapshot.value = snap
            snap
        }.onFailure { handleException(it) }
    }

    suspend fun executeCommand(command: RemoteCommand): Result<String> = mutex.withLock {
        if (_authError.value != null) {
            return@withLock Result.failure(BluelinkException(_authError.value!!, isInvalidCredentials = true))
        }
        if (!store.isConfigured()) {
            return@withLock Result.failure(BluelinkException("Bluelink account not configured"))
        }
        return@withLock runCatching {
            val (tokens, vehicle) = ensureValidSessionLocked()
            val email = store.loadEmail().orEmpty()
            val pin = store.loadPin().orEmpty()
            driverFor(store.loadRegion()).executeCommand(email, pin, tokens, vehicle, command)
        }.onFailure { handleException(it) }
    }

    private suspend fun ensureValidSessionLocked(): Pair<BluelinkTokens, BluelinkVehicle> {
        val email = store.loadEmail() ?: throw BluelinkException("Missing Bluelink email")
        val pw = store.loadPassword() ?: throw BluelinkException("Missing Bluelink password")
        val pin = store.loadPin().orEmpty()
        val region = store.loadRegion()
        val driver = driverFor(region)
        val now = clock()

        var tokens = store.loadTokens()
        if (tokens == null) {
            when (val loginRes = driver.login(email, pw, pin, store.getOrCreateDeviceId())) {
                is BluelinkAuthResult.Authenticated -> {
                    onAuthenticated(loginRes)
                    tokens = loginRes.tokens
                }
                is BluelinkAuthResult.OtpRequired -> {
                    _otpChallenge.value = loginRes.challenge
                    throw BluelinkException("Bluelink OTP verification required in Settings")
                }
            }
        } else if (tokens.isExpired(now)) {
            tokens = driver.refreshTokens(email, pw, pin, tokens)
            store.saveTokens(tokens)
        }

        var vehicle = store.loadSelectedVehicle()
        if (vehicle == null) {
            val list = driver.listVehicles(email, tokens)
            store.saveVehicles(list)
            _vehicles.value = store.loadVehicles()
            vehicle = store.loadSelectedVehicle()
                ?: throw BluelinkException("No vehicles found on Bluelink account")
            _selectedVehicle.value = vehicle
        }
        return tokens to vehicle
    }

    private fun handleException(t: Throwable) {
        if (t is BluelinkException && t.isInvalidCredentials) {
            store.clearTokens()
            _authError.value = t.message ?: "Invalid Bluelink credentials — automatic retries paused"
        }
    }

    fun signOut() {
        store.clearAll()
        _isConfigured.value = false
        _configuredEmail.value = null
        _vehicles.value = emptyList()
        _selectedVehicle.value = null
        _otpChallenge.value = null
        _authError.value = null
        _latestSnapshot.value = null
    }
}
```

- [ ] **Step 4: Run test to verify it passes**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.bluelink.BluelinkClientTest"`
Expected: PASS (2 tests, 0 failures).

---

### Task 6: Home Assistant `kia_uvo` Bidirectional Bridge (`HaKiaUvoMapper` & `HomeAssistantClient`)

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/ha/HaKiaUvoMapper.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ha/HomeAssistantClient.kt`
- Test: `app/src/test/kotlin/com/ioniq/ha/HaKiaUvoMapperTest.kt`

**Interfaces:**
- Consumes: `RemoteVehicleSnapshot`, `RemoteCommand`, `VehicleTelemetry`, `ChargingState`, `org.json.JSONArray`, `org.json.JSONObject`
- Produces: `HaKiaUvoMapper` (`applyFullStates`, `applyStateChanged`, `buildSnapshot`, `lockEntityId`, `vehicleSlug`), `HomeAssistantClient.remoteSnapshot: StateFlow<RemoteVehicleSnapshot?>`, `HomeAssistantClient.requestKiaUvoRefresh(forceWake: Boolean): Boolean`, `HomeAssistantClient.executeRemoteCommand(command: RemoteCommand): Boolean`

- [ ] **Step 1: Write the failing unit test `HaKiaUvoMapperTest.kt`**

Create `app/src/test/kotlin/com/ioniq/ha/HaKiaUvoMapperTest.kt`:

```kotlin
package com.ioniq.ha

import com.ioniq.data.model.ChargingState
import org.json.JSONArray
import org.json.JSONObject
import org.junit.Assert.*
import org.junit.Test

class HaKiaUvoMapperTest {

    @Test
    fun discoversKiaUvoSlugConvertsUnitsAndAppliesStateChangedUpdates() {
        val mapper = HaKiaUvoMapper(preferredPrefix = "")
        val initialStates = JSONArray(
            """[
              {"entity_id":"sensor.ioniq_5_ev_battery_level","state":"76","attributes":{"unit_of_measurement":"%"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"sensor.ioniq_5_ev_range","state":"240","attributes":{"unit_of_measurement":"mi"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"sensor.ioniq_5_odometer","state":"15000","attributes":{"unit_of_measurement":"mi"},"last_updated":"2026-12-10T20:00:00Z"},
              {"entity_id":"binary_sensor.ioniq_5_ev_battery_charge","state":"on","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_ev_battery_plug","state":"on","attributes":{}},
              {"entity_id":"sensor.ioniq_5_ev_charging_power","state":"9.6","attributes":{"unit_of_measurement":"kW"}},
              {"entity_id":"sensor.ioniq_5_ev_estimated_current_charge_duration","state":"42","attributes":{"unit_of_measurement":"min"}},
              {"entity_id":"sensor.ioniq_5_car_battery_level","state":"89","attributes":{"unit_of_measurement":"%"}},
              {"entity_id":"lock.ioniq_5_door_lock","state":"locked","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_front_left_door","state":"off","attributes":{}},
              {"entity_id":"binary_sensor.ioniq_5_trunk","state":"on","attributes":{}}
            ]"""
        )

        val snap = mapper.applyFullStates(initialStates)
        assertNotNull(snap)
        assertEquals("ioniq_5", mapper.vehicleSlug)
        assertEquals("lock.ioniq_5_door_lock", mapper.lockEntityId)
        assertEquals(76f, snap!!.telemetry.soc ?: 0f, 0.1f)
        // 240 mi -> 386 km
        assertEquals(386, snap.telemetry.clusterRange)
        // 15000 mi -> 24140.1 km
        assertEquals(24140.1f, snap.telemetry.odometer ?: 0f, 1.0f)
        assertEquals(ChargingState.CHARGING_AC, snap.telemetry.chargingState)
        assertEquals(9.6f, snap.telemetry.chargePower ?: 0f, 0.1f)
        assertEquals(42, snap.telemetry.chargeTimeRemainingMin)
        assertEquals(89f, snap.telemetry.auxBatterySoc ?: 0f, 0.1f)
        assertEquals(true, snap.isLocked)
        assertEquals(false, snap.telemetry.doorDriverOpen)
        assertEquals(true, snap.telemetry.tailgateOpen)

        // Incremental state_changed event updates SOC and lock state
        val updated = mapper.applyStateChanged(
            JSONObject("""{"entity_id":"lock.ioniq_5_door_lock","new_state":{"entity_id":"lock.ioniq_5_door_lock","state":"unlocked","attributes":{}}}""")
        )
        assertEquals(false, updated?.isLocked)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.ha.HaKiaUvoMapperTest"`
Expected: FAIL with compilation error (`Unresolved reference: HaKiaUvoMapper`).

- [ ] **Step 3: Implement `HaKiaUvoMapper.kt` and update `HomeAssistantClient.kt`**

Create `app/src/main/kotlin/com/ioniq/ha/HaKiaUvoMapper.kt`:

```kotlin
package com.ioniq.ha

import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.data.model.ChargingState
import com.ioniq.data.model.VehicleTelemetry
import org.json.JSONArray
import org.json.JSONObject
import java.time.Instant
import kotlin.math.roundToInt

/**
 * Stateful aggregator over Home Assistant `kia_uvo` entities (populated via `get_states`
 * and kept live via `state_changed` WebSocket events).
 */
class HaKiaUvoMapper(
    preferredPrefix: String = ""
) {
    private val normalizedPrefix: String = preferredPrefix.trim().lowercase()
        .removePrefix("sensor.")
        .removeSuffix("_")

    private data class EntityRecord(
        val entityId: String,
        val state: String,
        val unit: String?,
        val lastUpdatedMs: Long?
    )

    private val entities = LinkedHashMap<String, EntityRecord>()

    @Volatile
    var vehicleSlug: String? = normalizedPrefix.ifBlank { null }
        private set

    val lockEntityId: String?
        get() = vehicleSlug?.let { slug ->
            listOf("lock.${slug}_door_lock", "lock.${slug}_lock").firstOrNull { entities.containsKey(it) }
        }

    val batteryLevelEntityId: String?
        get() = vehicleSlug?.let { slug -> "sensor.${slug}_ev_battery_level" }

    @Synchronized
    fun applyFullStates(statesArray: JSONArray): RemoteVehicleSnapshot? {
        entities.clear()
        for (i in 0 until statesArray.length()) {
            val obj = statesArray.optJSONObject(i) ?: continue
            upsertEntity(obj)
        }
        resolveSlugIfNeeded()
        return buildSnapshotLocked()
    }

    @Synchronized
    fun applyStateChanged(eventData: JSONObject): RemoteVehicleSnapshot? {
        val newState = eventData.optJSONObject("new_state") ?: return null
        val entityId = newState.optString("entity_id", "")
        val slug = vehicleSlug
        if (slug != null && !entityId.contains(slug)) return null
        upsertEntity(newState)
        if (slug == null) resolveSlugIfNeeded()
        return if (vehicleSlug != null && entityId.contains(vehicleSlug!!)) {
            buildSnapshotLocked()
        } else null
    }

    private fun upsertEntity(stateObj: JSONObject) {
        val id = stateObj.optString("entity_id", "").lowercase()
        if (id.isBlank()) return
        val st = stateObj.optString("state", "")
        val unit = stateObj.optJSONObject("attributes")?.optString("unit_of_measurement", "")?.ifBlank { null }
        val updated = stateObj.optString("last_updated", "").takeIf { it.isNotBlank() }?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        }
        entities[id] = EntityRecord(id, st, unit, updated)
    }

    private fun resolveSlugIfNeeded() {
        if (!vehicleSlug.isNullOrBlank()) return
        val match = entities.keys.firstOrNull { it.startsWith("sensor.") && it.endsWith("_ev_battery_level") }
            ?: return
        vehicleSlug = match.removePrefix("sensor.").removeSuffix("_ev_battery_level")
    }

    private fun buildSnapshotLocked(): RemoteVehicleSnapshot? {
        val slug = vehicleSlug ?: return null
        val socRec = entities["sensor.${slug}_ev_battery_level"] ?: return null
        val soc = socRec.state.toFloatOrNull() ?: return null

        fun floatVal(vararg suffixes: String): Pair<Float, String?>? {
            for (sfx in suffixes) {
                val r = entities["sensor.${slug}_$sfx"] ?: entities["number.${slug}_$sfx"] ?: continue
                val v = r.state.toFloatOrNull() ?: continue
                return v to r.unit
            }
            return null
        }

        fun boolBinary(vararg suffixes: String): Boolean? {
            for (sfx in suffixes) {
                val r = entities["binary_sensor.${slug}_$sfx"] ?: continue
                if (r.state == "on") return true
                if (r.state == "off") return false
            }
            return null
        }

        val soh = floatVal("ev_battery_soh", "soh")?.first
        val rangePair = floatVal("ev_range", "total_driving_range")
        val rangeKm = rangePair?.let { (v, u) ->
            if (u?.lowercase() in listOf("mi", "miles")) (v * 1.60934f).roundToInt() else v.roundToInt()
        }
        val odoPair = floatVal("odometer")
        val odoKm = odoPair?.let { (v, u) ->
            if (u?.lowercase() in listOf("mi", "miles")) v * 1.60934f else v
        }

        val isCharging = boolBinary("ev_battery_charge") == true
        val isPlugged = boolBinary("ev_battery_plug")
        val chargeKw = floatVal("ev_charging_power")?.first
        val remainMin = floatVal("ev_estimated_current_charge_duration")?.first?.roundToInt()?.takeIf { it > 0 }
        val auxSoc = floatVal("car_battery_level")?.first
        val acLimit = floatVal("ac_charging_limit")?.first?.roundToInt()
        val dcLimit = floatVal("dc_charging_limit")?.first?.roundToInt()

        val chargingState = when {
            isCharging && (chargeKw ?: 0f) > 22f -> ChargingState.CHARGING_DC
            isCharging -> ChargingState.CHARGING_AC
            else -> ChargingState.NOT_CHARGING
        }

        val lockState = lockEntityId?.let { entities[it]?.state }
        val isLocked = when (lockState) {
            "locked" -> true
            "unlocked" -> false
            else -> boolBinary("door_lock")?.not()
        }

        val updatedTimestampMs = entities["sensor.${slug}_last_updated_at"]?.state?.let {
            runCatching { Instant.parse(it).toEpochMilli() }.getOrNull()
        } ?: socRec.lastUpdatedMs ?: System.currentTimeMillis()

        return RemoteVehicleSnapshot(
            telemetry = VehicleTelemetry(
                timestamp = updatedTimestampMs,
                soc = soc,
                soh = soh,
                odometer = odoKm,
                chargingState = chargingState,
                chargePower = chargeKw,
                chargeTimeRemainingMin = remainMin,
                auxBatterySoc = auxSoc,
                clusterRange = rangeKm,
                doorDriverOpen = boolBinary("front_left_door"),
                doorPassengerOpen = boolBinary("front_right_door"),
                doorRearLeftOpen = boolBinary("back_left_door", "rear_left_door"),
                doorRearRightOpen = boolBinary("back_right_door", "rear_right_door"),
                hoodOpen = boolBinary("hood"),
                tailgateOpen = boolBinary("trunk", "tailgate")
            ),
            isLocked = isLocked,
            isPluggedIn = isPlugged,
            isClimateOn = boolBinary("air_conditioner", "climate"),
            acChargeLimitPct = acLimit,
            dcChargeLimitPct = dcLimit,
            vehicleUpdatedEpochMs = updatedTimestampMs
        )
    }
}
```

Now update `app/src/main/kotlin/com/ioniq/ha/HomeAssistantClient.kt` to accept `kiaUvoEntityPrefix: String = ""`, query `get_states` + `subscribe_events("state_changed")` upon `auth_ok`, expose `remoteSnapshot: StateFlow<RemoteVehicleSnapshot?>`, and execute remote commands via HA `call_service`:

1. Add imports `com.ioniq.bluelink.RemoteCommand` and `com.ioniq.bluelink.RemoteVehicleSnapshot` and `java.util.concurrent.ConcurrentHashMap` at the top of `HomeAssistantClient.kt`.
2. Update the constructor & add state properties:

```kotlin
class HomeAssistantClient(
    rawUrl: String,
    private val longLivedToken: String,
    kiaUvoEntityPrefix: String = ""
) {
```

Add inside `HomeAssistantClient` right after `incomingCommands`:

```kotlin
    private val kiaUvoMapper = HaKiaUvoMapper(kiaUvoEntityPrefix)
    private val _remoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val remoteSnapshot: StateFlow<RemoteVehicleSnapshot?> = _remoteSnapshot.asStateFlow()

    @Volatile private var getStatesRequestId: Int = -1
    private val pendingServiceCalls = ConcurrentHashMap<Int, CompletableDeferred<Boolean>>()
```

3. Update `handleMessage`, `subscribeToEvents`, and `parseEvent` in `HomeAssistantClient.kt`:

```kotlin
    private fun handleMessage(json: JSONObject) {
        when (json.optString("type")) {
            "auth_required" -> {
                sendJson(JSONObject().apply {
                    put("type", "auth")
                    put("access_token", longLivedToken)
                })
            }
            "auth_ok" -> {
                _state.value = HaState.AUTHENTICATED
                Timber.i("HA WebSocket authenticated")
                subscribeToEvents()
                requestAllStates()
            }
            "auth_invalid" -> {
                authRejected = true
                Timber.e("HA auth invalid: ${json.optString("message")}")
                _state.value = HaState.ERROR
                webSocket?.close(1008, "Auth invalid")
            }
            "event" -> parseEvent(json)
            "result" -> {
                val id = json.optInt("id", -1)
                val success = json.optBoolean("success", false)
                if (id == getStatesRequestId && success) {
                    json.optJSONArray("result")?.let { arr ->
                        kiaUvoMapper.applyFullStates(arr)?.let { _remoteSnapshot.value = it }
                    }
                }
                pendingServiceCalls.remove(id)?.complete(success)
            }
        }
    }

    private fun subscribeToEvents() {
        sendJson(JSONObject().apply {
            put("id", messageId.getAndIncrement())
            put("type", "subscribe_events")
            put("event_type", "ioniq_command")
        })
        sendJson(JSONObject().apply {
            put("id", messageId.getAndIncrement())
            put("type", "subscribe_events")
            put("event_type", "state_changed")
        })
    }

    fun requestAllStates() {
        if (_state.value != HaState.AUTHENTICATED) return
        val id = messageId.getAndIncrement()
        getStatesRequestId = id
        sendJson(JSONObject().apply {
            put("id", id)
            put("type", "get_states")
        })
    }

    private fun parseEvent(json: JSONObject) {
        val event = json.optJSONObject("event") ?: return
        val eventType = event.optString("event_type", "")
        val eventdata = event.optJSONObject("data") ?: return
        if (eventType == "state_changed") {
            kiaUvoMapper.applyStateChanged(eventdata)?.let { _remoteSnapshot.value = it }
            return
        }
        val action = eventdata.optString("action", "")
        val payload = mutableMapOf<String, Any?>()
        eventdata.keys().forEach { key ->
            if (key != "action") payload[key] = eventdata.opt(key)
        }
        if (action.isNotEmpty()) {
            clientScope.launch {
                _incomingCommands.emit(HaCommand(action, payload))
            }
        }
    }

    suspend fun callHaService(
        domain: String,
        service: String,
        serviceData: JSONObject = JSONObject(),
        timeoutMs: Long = 20_000L
    ): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        val id = messageId.getAndIncrement()
        val deferred = CompletableDeferred<Boolean>()
        pendingServiceCalls[id] = deferred
        sendJson(JSONObject().apply {
            put("id", id)
            put("type", "call_service")
            put("domain", domain)
            put("service", service)
            put("service_data", serviceData)
        })
        return try {
            withTimeout(timeoutMs) { deferred.await() }
        } catch (_: Exception) {
            pendingServiceCalls.remove(id)
            false
        }
    }

    suspend fun requestKiaUvoRefresh(forceWake: Boolean): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        if (!forceWake) {
            requestAllStates()
            val entityId = kiaUvoMapper.batteryLevelEntityId ?: return true
            callHaService("homeassistant", "update_entity", JSONObject().put("entity_id", entityId))
            delay(1500)
            requestAllStates()
            return true
        }
        val ok = callHaService("kia_uvo", "force_update", JSONObject())
        if (ok) {
            delay(2000)
            requestAllStates()
        }
        return ok
    }

    suspend fun executeRemoteCommand(command: RemoteCommand): Boolean {
        if (_state.value != HaState.AUTHENTICATED) return false
        return when (command) {
            RemoteCommand.Lock -> {
                val lockId = kiaUvoMapper.lockEntityId
                if (lockId != null) callHaService("lock", "lock", JSONObject().put("entity_id", lockId))
                else callHaService("kia_uvo", "lock")
            }
            RemoteCommand.Unlock -> {
                val lockId = kiaUvoMapper.lockEntityId
                if (lockId != null) callHaService("lock", "unlock", JSONObject().put("entity_id", lockId))
                else callHaService("kia_uvo", "unlock")
            }
            is RemoteCommand.StartClimate -> callHaService(
                "kia_uvo",
                "start_climate",
                JSONObject()
                    .put("climate", true)
                    .put("temperature", command.targetTempCelsius.toDouble())
                    .put("defrost", command.defrost)
            )
            RemoteCommand.StopClimate -> callHaService("kia_uvo", "stop_climate")
            RemoteCommand.StartCharge -> callHaService("kia_uvo", "start_charge")
            RemoteCommand.StopCharge -> callHaService("kia_uvo", "stop_charge")
        }
    }
```

- [ ] **Step 4: Run tests to verify `HaKiaUvoMapperTest` and `HomeAssistantClientTest` pass**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.ha.*"`
Expected: PASS (3 tests across 2 suites, 0 failures).

---

### Task 7: `SourcePriorityResolver` and `VehicleRepository` / `VehicleViewModel` Integration

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/data/repository/SourcePriorityResolver.kt`
- Modify: `app/src/main/kotlin/com/ioniq/data/repository/VehicleRepository.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/VehicleViewModel.kt`
- Test: `app/src/test/kotlin/com/ioniq/data/repository/SourcePriorityResolverTest.kt`

**Interfaces:**
- Consumes: `BluelinkClient`, `BluelinkCredentialStore`, `HomeAssistantClient.remoteSnapshot`, `TelemetryDao.getLatest()`
- Produces: `SourcePriorityResolver.resolve(...)`, `VehicleRepository` & `VehicleViewModel` flows (`telemetrySource`, `remoteSnapshot`, `bluelinkConfigured`, `bluelinkRegion`, `bluelinkEmail`, `bluelinkVehicles`, `bluelinkSelectedVehicle`, `bluelinkOtpChallenge`, `bluelinkAuthError`, `isRemoteSyncing`, `remoteCommandStatus`, `haEntityPrefix`) and actions (`syncRemoteStatus`, `executeRemoteCommand`, `signInBluelink`, `sendBluelinkOtp`, `verifyBluelinkOtp`, `selectBluelinkVehicle`, `signOutBluelink`, `evaluateWakeCooldown`)

- [ ] **Step 1: Write the failing unit test `SourcePriorityResolverTest.kt`**

Create `app/src/test/kotlin/com/ioniq/data/repository/SourcePriorityResolverTest.kt`:

```kotlin
package com.ioniq.data.repository

import com.ioniq.bluelink.RemoteVehicleSnapshot
import com.ioniq.bluelink.TelemetrySource
import com.ioniq.data.model.VehicleTelemetry
import org.junit.Assert.*
import org.junit.Test

class SourcePriorityResolverTest {

    private val obdTel = VehicleTelemetry(soc = 81f)
    private val haSnap = RemoteVehicleSnapshot(VehicleTelemetry(soc = 75f), isLocked = true)
    private val blSnap = RemoteVehicleSnapshot(VehicleTelemetry(soc = 74f), isLocked = false)
    private val roomTel = VehicleTelemetry(soc = 60f)

    @Test
    fun enforcesStrictPriorityCascadeObdOverHaOverBluelinkOverRoomCache() {
        val r1 = SourcePriorityResolver.resolve(
            isObdConnected = true,
            obdTelemetry = obdTel,
            isHaAuthenticated = true,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.OBD_LIVE, r1.source)
        assertEquals(81f, r1.telemetry?.soc)

        val r2 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = obdTel,
            isHaAuthenticated = true,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.HOME_ASSISTANT, r2.source)
        assertEquals(75f, r2.telemetry?.soc)

        val r3 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = null,
            isHaAuthenticated = false,
            haSnapshot = haSnap,
            bluelinkSnapshot = blSnap,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.BLUELINK_CLOUD, r3.source)
        assertEquals(74f, r3.telemetry?.soc)

        val r4 = SourcePriorityResolver.resolve(
            isObdConnected = false,
            obdTelemetry = null,
            isHaAuthenticated = false,
            haSnapshot = null,
            bluelinkSnapshot = null,
            roomCachedTelemetry = roomTel
        )
        assertEquals(TelemetrySource.LOCAL_CACHE, r4.source)
        assertEquals(60f, r4.telemetry?.soc)

        val r5 = SourcePriorityResolver.resolve(false, null, false, null, null, null)
        assertEquals(TelemetrySource.NONE, r5.source)
        assertNull(r5.telemetry)
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.data.repository.SourcePriorityResolverTest"`
Expected: FAIL with compilation error (`Unresolved reference: SourcePriorityResolver`).

- [ ] **Step 3: Implement `SourcePriorityResolver.kt` and wire `VehicleRepository.kt` + `VehicleViewModel.kt`**

Create `app/src/main/kotlin/com/ioniq/data/repository/SourcePriorityResolver.kt`:

```kotlin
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
```

Update `app/src/main/kotlin/com/ioniq/data/repository/VehicleRepository.kt`:
1. Add imports `com.ioniq.bluelink.*`.
2. Add encrypted Bluelink store & `BluelinkClient` plus remote state flows:

```kotlin
    private val bluelinkPrefs: SharedPreferences by lazy {
        val masterKey = MasterKey.Builder(context)
            .setKeyScheme(MasterKey.KeyScheme.AES256_GCM)
            .build()
        EncryptedSharedPreferences.create(
            context,
            "bluelink_config_encrypted",
            masterKey,
            EncryptedSharedPreferences.PrefKeyEncryptionScheme.AES256_SIV,
            EncryptedSharedPreferences.PrefValueEncryptionScheme.AES256_GCM
        )
    }

    private val bluelinkStore: BluelinkCredentialStore by lazy { BluelinkCredentialStore(bluelinkPrefs) }
    val bluelinkClient: BluelinkClient by lazy { BluelinkClient(bluelinkStore) }

    private val _telemetrySource = MutableStateFlow(TelemetrySource.NONE)
    val telemetrySource: StateFlow<TelemetrySource> = _telemetrySource.asStateFlow()

    private val _remoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    val remoteSnapshot: StateFlow<RemoteVehicleSnapshot?> = _remoteSnapshot.asStateFlow()

    private val _haRemoteSnapshot = MutableStateFlow<RemoteVehicleSnapshot?>(null)
    private val _obdLiveTelemetry = MutableStateFlow<VehicleTelemetry?>(null)
    private val _roomCachedTelemetry = MutableStateFlow<VehicleTelemetry?>(null)

    private val _isRemoteSyncing = MutableStateFlow(false)
    val isRemoteSyncing: StateFlow<Boolean> = _isRemoteSyncing.asStateFlow()

    private val _remoteCommandStatus = MutableStateFlow(RemoteCommandStatus())
    val remoteCommandStatus: StateFlow<RemoteCommandStatus> = _remoteCommandStatus.asStateFlow()

    private val _haEntityPrefix = MutableStateFlow<String>("")
    val haEntityPrefix: StateFlow<String> = _haEntityPrefix.asStateFlow()
```

3. In `VehicleRepository.init`:
   - Load `_roomCachedTelemetry.value = telemetryDao.getLatest()` and `_haEntityPrefix.value = haPrefs.getString("ha_entity_prefix", "") ?: ""`.
   - Launch a `combine` collector over `(_connectionState, _obdLiveTelemetry, _haState, _haRemoteSnapshot, bluelinkClient.latestSnapshot, _roomCachedTelemetry)` calling `SourcePriorityResolver.resolve(...)` to update `_telemetrySource.value`, `_remoteSnapshot.value`, and `_vehicleState.value`!
   - When `_connectionState` is NOT `CONNECTED` and `_haRemoteSnapshot.value == null` and `bluelinkClient.isConfigured.value`, trigger a one-shot initial cached sync (`syncRemoteStatus(forceWake = false)`).
   - Where the OBD polling loop previously assigned `_vehicleState.value = telemetry`, assign `_obdLiveTelemetry.value = telemetry` and `_roomCachedTelemetry.value = telemetry` (so `combine` immediately emits `TelemetrySource.OBD_LIVE` while connected, and retains the latest snapshot when OBD disconnects!).
4. In `initHaClient()`: pass `kiaUvoEntityPrefix = haPrefs.getString("ha_entity_prefix", "") ?: ""` to `HomeAssistantClient(url, token, prefix)` and collect `client.remoteSnapshot` into `_haRemoteSnapshot` (and clear `_haRemoteSnapshot.value = null` in `disconnectHomeAssistant()`). Update `configureHomeAssistant(wsUrl: String, token: String, entityPrefix: String = _haEntityPrefix.value)` to persist `"ha_entity_prefix"`.
5. Add repository remote action methods:

```kotlin
    fun evaluateWakeCooldown(): WakeCooldownGuard.Decision {
        val current = _vehicleState.value
        return bluelinkClient.evaluateWakeGuard(current?.auxBatterySoc, current?.auxBatteryVoltage)
    }

    fun syncRemoteStatus(forceWake: Boolean) {
        if (_connectionState.value == ObdTransport.ConnectionState.CONNECTED) return
        scope.launch {
            _isRemoteSyncing.value = true
            try {
                if (forceWake) {
                    when (val decision = evaluateWakeCooldown()) {
                        is WakeCooldownGuard.Decision.CooldownActive -> {
                            _remoteCommandStatus.value = RemoteCommandStatus(
                                lastMessage = "Wake cooldown active (${decision.remainingSeconds}s remaining)",
                                isError = true,
                                timestampMs = System.currentTimeMillis()
                            )
                            return@launch
                        }
                        is WakeCooldownGuard.Decision.LowAuxBattery -> {
                            _remoteCommandStatus.value = RemoteCommandStatus(
                                lastMessage = decision.reason,
                                isError = true,
                                timestampMs = System.currentTimeMillis()
                            )
                            return@launch
                        }
                        WakeCooldownGuard.Decision.Allowed -> Unit
                    }
                }

                val ha = haClient
                if (_haState.value == HomeAssistantClient.HaState.AUTHENTICATED &&
                    ha != null && _haRemoteSnapshot.value != null
                ) {
                    if (forceWake) bluelinkClient.recordExternalForceWake()
                    val ok = ha.requestKiaUvoRefresh(forceWake)
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        lastMessage = if (ok) {
                            if (forceWake) "Vehicle wake requested via Home Assistant" else "Synced cached state from Home Assistant"
                        } else "Home Assistant refresh failed",
                        isError = !ok,
                        timestampMs = System.currentTimeMillis()
                    )
                    return@launch
                }

                val cur = _vehicleState.value
                bluelinkClient.syncStatus(forceWake, cur?.auxBatterySoc, cur?.auxBatteryVoltage)
                    .onSuccess { snap ->
                        if (!isAllNullTelemetry(snap.telemetry)) {
                            telemetryDao.insert(snap.telemetry)
                            _roomCachedTelemetry.value = snap.telemetry
                        }
                        _remoteCommandStatus.value = RemoteCommandStatus(
                            lastMessage = if (forceWake) "Vehicle awake — Bluelink refreshed" else "Synced cached Bluelink status",
                            isError = false,
                            timestampMs = System.currentTimeMillis()
                        )
                    }
                    .onFailure { err ->
                        _remoteCommandStatus.value = RemoteCommandStatus(
                            lastMessage = err.message ?: "Bluelink sync failed",
                            isError = true,
                            timestampMs = System.currentTimeMillis()
                        )
                    }
            } finally {
                _isRemoteSyncing.value = false
            }
        }
    }

    fun executeRemoteCommand(command: RemoteCommand) {
        scope.launch {
            _remoteCommandStatus.value = RemoteCommandStatus(inFlight = command)
            val ha = haClient
            if (_haState.value == HomeAssistantClient.HaState.AUTHENTICATED &&
                ha != null && _haRemoteSnapshot.value != null
            ) {
                val ok = ha.executeRemoteCommand(command)
                _remoteCommandStatus.value = RemoteCommandStatus(
                    inFlight = null,
                    lastMessage = if (ok) "${command.label} sent via Home Assistant" else "${command.label} failed on Home Assistant",
                    isError = !ok,
                    timestampMs = System.currentTimeMillis()
                )
                if (ok) ha.requestKiaUvoRefresh(forceWake = false)
                return@launch
            }

            bluelinkClient.executeCommand(command)
                .onSuccess { msg ->
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        inFlight = null,
                        lastMessage = msg,
                        isError = false,
                        timestampMs = System.currentTimeMillis()
                    )
                }
                .onFailure { err ->
                    _remoteCommandStatus.value = RemoteCommandStatus(
                        inFlight = null,
                        lastMessage = err.message ?: "${command.label} failed",
                        isError = true,
                        timestampMs = System.currentTimeMillis()
                    )
                }
        }
    }
```

Update `app/src/main/kotlin/com/ioniq/ui/VehicleViewModel.kt` to expose these flows and suspend/action wrappers (`viewModelScope.launch`) for Settings and Telemetry UI.

- [ ] **Step 4: Run unit tests to verify all repository and existing suites pass**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest`
Expected: PASS across all suites (`failures=0, errors=0`).

---

### Task 8: Unified Telemetry UI — `TelemetrySourceBanner` and Default-Guarded `RemoteControlsCard`

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeTelemetry.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeScreen.kt`

**Interfaces:**
- Consumes: `TelemetrySource`, `RemoteVehicleSnapshot`, `RemoteCommand`, `RemoteCommandStatus`, `WakeCooldownGuard.Decision`, `MaterialTheme.colorScheme`, `HomeColorTokens.kt`
- Produces: `TelemetrySourceBanner`, `RemoteControlsCard` integrated into `TelemetryDashboard` and `TelemetryTab`

- [ ] **Step 1: Create `RemoteControlsCard.kt` with `TelemetrySourceBanner` and 60s auto-relocking `RemoteControlsCard`**

Create `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt`:

```kotlin
package com.ioniq.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.*
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.ioniq.bluelink.*
import kotlinx.coroutines.delay

@Composable
fun TelemetrySourceBanner(
    source: TelemetrySource,
    updatedEpochMs: Long?,
    isSyncing: Boolean,
    canSyncRemote: Boolean,
    onSyncCached: () -> Unit,
    onConnectObd: () -> Unit
) {
    val accent = when (source) {
        TelemetrySource.OBD_LIVE -> ChipGood
        TelemetrySource.HOME_ASSISTANT, TelemetrySource.BLUELINK_CLOUD -> ChipAccent
        TelemetrySource.LOCAL_CACHE -> ChipWarn
        TelemetrySource.NONE -> ChipLabel
    }
    val ageText = remember(updatedEpochMs, source) {
        if (source == TelemetrySource.OBD_LIVE) "Real-time 2s CAN"
        else if (updatedEpochMs == null || updatedEpochMs <= 0L) "No snapshot yet"
        else {
            val mins = ((System.currentTimeMillis() - updatedEpochMs).coerceAtLeast(0L) / 60_000L)
            when {
                mins < 1L -> "Updated just now"
                mins < 60L -> "Updated ${mins}m ago"
                else -> "Updated ${mins / 60L}h ${mins % 60L}m ago"
            }
        }
    }

    IoniqCard(
        modifier = Modifier.fillMaxWidth(),
        containerColor = MaterialTheme.colorScheme.surfaceContainerHigh,
        borderColor = accent.copy(alpha = 0.35f),
        cornerSize = 24.dp
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                Text(
                    text = source.badgeLabel,
                    style = MaterialTheme.typography.labelMedium,
                    color = accent,
                    fontWeight = FontWeight.Bold,
                    letterSpacing = 1.4.sp
                )
                Text(
                    text = ageText,
                    style = MaterialTheme.typography.bodySmall,
                    color = ChipLabel
                )
            }
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
                if (source != TelemetrySource.OBD_LIVE && canSyncRemote) {
                    FilledTonalIconButton(
                        onClick = onSyncCached,
                        enabled = !isSyncing
                    ) {
                        if (isSyncing) {
                            CircularProgressIndicator(modifier = Modifier.size(18.dp), strokeWidth = 2.dp)
                        } else {
                            Icon(Icons.Default.Refresh, contentDescription = "Sync cached status")
                        }
                    }
                }
                if (source != TelemetrySource.OBD_LIVE) {
                    AssistChip(
                        onClick = onConnectObd,
                        label = { Text("Connect OBD") },
                        leadingIcon = {
                            Icon(Icons.Default.Bluetooth, contentDescription = null, modifier = Modifier.size(16.dp))
                        }
                    )
                }
            }
        }
    }
}

@Composable
fun RemoteControlsCard(
    snapshot: RemoteVehicleSnapshot?,
    commandStatus: RemoteCommandStatus,
    isSyncing: Boolean,
    evaluateWakeGuard: () -> WakeCooldownGuard.Decision,
    onCommand: (RemoteCommand) -> Unit,
    onForceWake: () -> Unit
) {
    var unlocked by remember { mutableStateOf(false) }
    var remainingUnlockSec by remember { mutableIntStateOf(0) }
    var targetTempC by remember { mutableFloatStateOf(21.0f) }
    var defrost by remember { mutableStateOf(false) }
    var wakeDecision by remember { mutableStateOf(evaluateWakeGuard()) }

    // Auto-relock after 60 seconds and tick wake cooldown every second
    LaunchedEffect(unlocked, commandStatus.timestampMs, isSyncing) {
        if (unlocked) remainingUnlockSec = 60
        while (true) {
            wakeDecision = evaluateWakeGuard()
            if (unlocked) {
                delay(1000L)
                remainingUnlockSec -= 1
                if (remainingUnlockSec <= 0) unlocked = false
            } else {
                delay(5000L)
            }
        }
    }

    val busy = commandStatus.inFlight != null || isSyncing
    val controlsEnabled = unlocked && !busy

    IoniqCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Column(Modifier.weight(1f)) {
                SectionHeader("REMOTE CONTROLS")
                Text(
                    text = if (unlocked) "Unlocked · auto-locks in ${remainingUnlockSec}s"
                    else "Guarded — unlock switch to send vehicle commands",
                    style = MaterialTheme.typography.labelSmall,
                    color = if (unlocked) ChipWarn else ChipLabel
                )
            }
            Row(verticalAlignment = Alignment.CenterVertically) {
                Icon(
                    imageVector = if (unlocked) Icons.Default.LockOpen else Icons.Default.Lock,
                    contentDescription = null,
                    tint = if (unlocked) ChipWarn else ChipLabel,
                    modifier = Modifier.size(18.dp)
                )
                Spacer(Modifier.width(6.dp))
                Switch(checked = unlocked, onCheckedChange = { unlocked = it })
            }
        }

        Spacer(Modifier.height(14.dp))

        // Lock / Unlock
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            val lockBadge = when (snapshot?.isLocked) {
                true -> "LOCKED"
                false -> "UNLOCKED"
                null -> "DOORS"
            }
            Text(
                text = lockBadge,
                style = MaterialTheme.typography.labelMedium,
                color = when (snapshot?.isLocked) {
                    true -> ChipGood
                    false -> ChipWarn
                    null -> ChipLabel
                },
                modifier = Modifier.width(84.dp)
            )
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.Lock) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.Lock, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Lock")
            }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.Unlock) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) {
                Icon(Icons.Default.LockOpen, contentDescription = null, modifier = Modifier.size(16.dp))
                Spacer(Modifier.width(6.dp))
                Text("Unlock")
            }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // Climate
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween
        ) {
            Row(verticalAlignment = Alignment.CenterVertically) {
                IconButton(
                    onClick = { targetTempC = (targetTempC - 0.5f).coerceAtLeast(17.0f) },
                    enabled = controlsEnabled
                ) { Icon(Icons.Default.Remove, contentDescription = "Decrease temp") }
                Text(
                    text = "%.1f°C".format(targetTempC),
                    style = MaterialTheme.typography.titleMedium,
                    color = ChipValue,
                    fontWeight = FontWeight.Bold
                )
                IconButton(
                    onClick = { targetTempC = (targetTempC + 0.5f).coerceAtMost(27.0f) },
                    enabled = controlsEnabled
                ) { Icon(Icons.Default.Add, contentDescription = "Increase temp") }
            }
            FilterChip(
                selected = defrost,
                onClick = { defrost = !defrost },
                enabled = controlsEnabled,
                label = { Text("Defrost") }
            )
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.StartClimate(targetTempC, defrost)) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Start Climate") }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.StopClimate) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Stop Climate") }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // Charging
        val limitsLabel = buildList {
            if (snapshot?.isPluggedIn == true) add("Plugged In")
            snapshot?.acChargeLimitPct?.let { add("AC $it%") }
            snapshot?.dcChargeLimitPct?.let { add("DC $it%") }
        }.joinToString(" · ")
        if (limitsLabel.isNotEmpty()) {
            Text(limitsLabel, style = MaterialTheme.typography.labelSmall, color = ChipLabel)
            Spacer(Modifier.height(6.dp))
        }
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(10.dp)
        ) {
            FilledTonalButton(
                onClick = { onCommand(RemoteCommand.StartCharge) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Start Charge") }
            OutlinedButton(
                onClick = { onCommand(RemoteCommand.StopCharge) },
                enabled = controlsEnabled,
                modifier = Modifier.weight(1f),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Stop Charge") }
        }

        Spacer(Modifier.height(12.dp))
        HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
        Spacer(Modifier.height(12.dp))

        // 12V-Guarded Force Wake
        val wakeLabel = when (val d = wakeDecision) {
            WakeCooldownGuard.Decision.Allowed -> "Wake Car & Force Refresh (12V)"
            is WakeCooldownGuard.Decision.CooldownActive ->
                "Wake Cooldown (%02d:%02d)".format(d.remainingSeconds / 60, d.remainingSeconds % 60)
            is WakeCooldownGuard.Decision.LowAuxBattery -> d.reason
        }
        OutlinedButton(
            onClick = onForceWake,
            enabled = controlsEnabled && wakeDecision is WakeCooldownGuard.Decision.Allowed,
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Icon(Icons.Default.Bolt, contentDescription = null, modifier = Modifier.size(16.dp))
            Spacer(Modifier.width(6.dp))
            Text(wakeLabel)
        }

        if (commandStatus.inFlight != null || !commandStatus.lastMessage.isNullOrBlank()) {
            Spacer(Modifier.height(10.dp))
            val statusText = commandStatus.inFlight?.let { "Sending ${it.label}…" }
                ?: commandStatus.lastMessage.orEmpty()
            Text(
                text = statusText,
                style = MaterialTheme.typography.labelSmall,
                color = if (commandStatus.isError) ChipBad else ChipAccent
            )
        }
    }
}
```

- [ ] **Step 2: Integrate `TelemetrySourceBanner` and `RemoteControlsCard` into `HomeTelemetry.kt` and `HomeScreen.kt`**

In `HomeTelemetry.kt`, extend `TelemetryDashboard` parameters (with defaults so any existing callers stay source-compatible):

```kotlin
@Composable
fun TelemetryDashboard(
    telemetry: VehicleTelemetry?,
    pollStatus: VehicleRepository.PollStatus = VehicleRepository.PollStatus.POLLING,
    pollFailCount: Int = 0,
    telemetrySource: com.ioniq.bluelink.TelemetrySource = com.ioniq.bluelink.TelemetrySource.OBD_LIVE,
    remoteSnapshot: com.ioniq.bluelink.RemoteVehicleSnapshot? = null,
    canUseRemoteControls: Boolean = false,
    isRemoteSyncing: Boolean = false,
    remoteCommandStatus: com.ioniq.bluelink.RemoteCommandStatus = com.ioniq.bluelink.RemoteCommandStatus(),
    evaluateWakeGuard: () -> com.ioniq.bluelink.WakeCooldownGuard.Decision = { com.ioniq.bluelink.WakeCooldownGuard.Decision.Allowed },
    onSyncCached: () -> Unit = {},
    onForceWake: () -> Unit = {},
    onRemoteCommand: (com.ioniq.bluelink.RemoteCommand) -> Unit = {},
    onConnectObd: () -> Unit = {},
    modifier: Modifier = Modifier
)
```

Inside `TelemetryDashboard`'s `LazyColumn` (and above the `"Waiting for first reading…"` empty state when `telemetry == null && canUseRemoteControls`):
1. Render `TelemetrySourceBanner(...)` as the top item.
2. Render `PollStatusBanner(...)` only when `telemetrySource == TelemetrySource.OBD_LIVE && pollStatus != PollStatus.POLLING`.
3. Render `RemoteControlsCard(...)` right after the Hero SOC/Range card when `telemetrySource != TelemetrySource.OBD_LIVE && canUseRemoteControls`.

In `HomeScreen.kt`:
- Collect `telemetrySource`, `remoteSnapshot`, `bluelinkConfigured`, `isRemoteSyncing`, `remoteCommandStatus` from `viewModel`.
- Set `canUseRemote = bluelinkConfigured || (haState == HomeAssistantClient.HaState.AUTHENTICATED && remoteSnapshot != null)`.
- In `TelemetryTab`, render `TelemetryDashboard` whenever `isConnected || vehicleState != null || canUseRemote` (only falling back to the `"NO ADAPTER CONNECTED"` onboarding card when OBD is disconnected AND no cached/remote telemetry or Bluelink/HA setup exists!).

- [ ] **Step 3: Compile and run unit tests**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, all unit tests passing.

---

### Task 9: Settings UI (`BluelinkSettingsSection.kt` + `HomeSettingsOverlay.kt`) and Final Release Verification

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/ui/screens/BluelinkSettingsSection.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeSettingsOverlay.kt`

**Interfaces:**
- Consumes: `VehicleViewModel` Bluelink & HA prefix flows/actions
- Produces: `BluelinkSettingsCard` in Settings (Region selector `USA / Canada / Europe`, Email/Password/PIN inputs, Sign-In, inline CA/EU Email/SMS OTP challenge & code verification, multi-vehicle selector, guarded account removal, and optional HA `kia_uvo` entity prefix input)

- [ ] **Step 1: Create `BluelinkSettingsSection.kt`**

Create `app/src/main/kotlin/com/ioniq/ui/screens/BluelinkSettingsSection.kt`:

```kotlin
package com.ioniq.ui.screens

import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material3.*
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.KeyboardType
import androidx.compose.ui.text.input.PasswordVisualTransformation
import androidx.compose.ui.unit.dp
import com.ioniq.bluelink.*

@Composable
fun BluelinkSettingsCard(
    isConfigured: Boolean,
    currentRegion: BluelinkRegion,
    configuredEmail: String?,
    vehicles: List<BluelinkVehicle>,
    selectedVehicle: BluelinkVehicle?,
    otpChallenge: BluelinkOtpChallenge?,
    authError: String?,
    isBusy: Boolean,
    statusMessage: String?,
    onSignIn: (BluelinkRegion, String, String, String) -> Unit,
    onSendOtp: (String) -> Unit,
    onVerifyOtp: (String) -> Unit,
    onSelectVehicle: (String) -> Unit,
    onSignOut: () -> Unit
) {
    var region by remember(currentRegion) { mutableStateOf(currentRegion) }
    var email by remember(configuredEmail) { mutableStateOf(configuredEmail.orEmpty()) }
    var password by remember { mutableStateOf("") }
    var pin by remember { mutableStateOf("") }
    var otpCode by remember { mutableStateOf("") }
    var unlockRemove by remember { mutableStateOf(false) }

    IoniqCard(modifier = Modifier.fillMaxWidth()) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically
        ) {
            SectionHeader("BLUELINK CLOUD")
            val badgeText = when {
                authError != null -> "AUTH ERROR"
                otpChallenge != null -> "OTP REQUIRED"
                isConfigured -> "${currentRegion.displayName} · READY"
                else -> "NOT SET"
            }
            val badgeColor = when {
                authError != null -> ChipBad
                otpChallenge != null -> ChipWarn
                isConfigured -> ChipGood
                else -> ChipLabel
            }
            Text(badgeText, style = MaterialTheme.typography.labelSmall, color = badgeColor, fontWeight = FontWeight.Bold)
        }

        Spacer(Modifier.height(8.dp))
        Text(
            "Out-of-car fallback when Bluetooth OBD-II and Home Assistant are unavailable. Stored encrypted on-device.",
            style = MaterialTheme.typography.bodySmall,
            color = ChipLabel
        )

        Spacer(Modifier.height(12.dp))

        // Region selector
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.spacedBy(8.dp)
        ) {
            BluelinkRegion.entries.forEach { entry ->
                FilterChip(
                    selected = region == entry,
                    onClick = { region = entry },
                    label = { Text(entry.displayName) },
                    modifier = Modifier.weight(1f)
                )
            }
        }

        Spacer(Modifier.height(10.dp))
        OutlinedTextField(
            value = email,
            onValueChange = { email = it },
            label = { Text("Bluelink Email") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Email),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = password,
            onValueChange = { password = it },
            label = { Text(if (isConfigured) "Password (leave blank to keep stored)" else "Password") },
            singleLine = true,
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )
        Spacer(Modifier.height(8.dp))
        OutlinedTextField(
            value = pin,
            onValueChange = { pin = it },
            label = { Text(if (isConfigured) "Service PIN (leave blank to keep stored)" else "4-Digit Service PIN") },
            singleLine = true,
            keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.NumberPassword),
            visualTransformation = PasswordVisualTransformation(),
            modifier = Modifier.fillMaxWidth()
        )

        Spacer(Modifier.height(12.dp))
        Button(
            onClick = {
                onSignIn(region, email, password, pin)
                password = ""
                pin = ""
            },
            enabled = !isBusy && email.isNotBlank() && (password.isNotBlank() || isConfigured),
            modifier = Modifier.fillMaxWidth(),
            shape = RoundedCornerShape(14.dp)
        ) {
            Text(if (isBusy) "Signing In…" else if (isConfigured) "Update & Verify Bluelink" else "Sign In to Bluelink")
        }

        // Inline MFA OTP step (Canada)
        if (otpChallenge != null) {
            Spacer(Modifier.height(14.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(12.dp))
            Text("Two-Factor Verification Required", style = MaterialTheme.typography.titleSmall, color = ChipValue, fontWeight = FontWeight.Bold)
            Spacer(Modifier.height(8.dp))
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                if (otpChallenge.hasEmail) {
                    FilledTonalButton(
                        onClick = { onSendOtp("EMAIL") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Send Email Code") }
                }
                if (otpChallenge.hasSms) {
                    FilledTonalButton(
                        onClick = { onSendOtp("SMS") },
                        enabled = !isBusy,
                        modifier = Modifier.weight(1f)
                    ) { Text("Send SMS Code") }
                }
            }
            Spacer(Modifier.height(8.dp))
            OutlinedTextField(
                value = otpCode,
                onValueChange = { otpCode = it },
                label = { Text("Verification Code") },
                singleLine = true,
                keyboardOptions = KeyboardOptions(keyboardType = KeyboardType.Number),
                modifier = Modifier.fillMaxWidth()
            )
            Spacer(Modifier.height(8.dp))
            Button(
                onClick = {
                    onVerifyOtp(otpCode)
                    otpCode = ""
                },
                enabled = !isBusy && otpCode.length >= 4,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) { Text("Verify Code") }
        }

        // Vehicle selector when enrolled vehicles are loaded
        if (vehicles.isNotEmpty()) {
            Spacer(Modifier.height(12.dp))
            Text("Active Vehicle", style = MaterialTheme.typography.labelMedium, color = ChipLabel)
            Spacer(Modifier.height(6.dp))
            vehicles.forEach { v ->
                FilterChip(
                    selected = selectedVehicle?.id == v.id,
                    onClick = { onSelectVehicle(v.id) },
                    label = { Text("${v.nickname} (${v.vin.takeLast(6)})") },
                    modifier = Modifier.padding(end = 6.dp)
                )
            }
        }

        if (!authError.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(authError, style = MaterialTheme.typography.labelSmall, color = ChipBad)
        } else if (!statusMessage.isNullOrBlank()) {
            Spacer(Modifier.height(8.dp))
            Text(statusMessage, style = MaterialTheme.typography.labelSmall, color = ChipAccent)
        }

        // Guarded Account Removal
        if (isConfigured) {
            Spacer(Modifier.height(12.dp))
            HorizontalDivider(color = MaterialTheme.colorScheme.outlineVariant)
            Spacer(Modifier.height(8.dp))
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween
            ) {
                Text("Unlock account removal", style = MaterialTheme.typography.labelSmall, color = ChipLabel)
                Switch(checked = unlockRemove, onCheckedChange = { unlockRemove = it })
            }
            OutlinedButton(
                onClick = {
                    unlockRemove = false
                    onSignOut()
                },
                enabled = unlockRemove && !isBusy,
                modifier = Modifier.fillMaxWidth(),
                shape = RoundedCornerShape(14.dp)
            ) {
                Text("Remove Bluelink Credentials", color = if (unlockRemove) ChipBad else ChipLabel)
            }
        }
    }
}
```

- [ ] **Step 2: Embed `BluelinkSettingsCard` and HA `kia_uvo` Entity Prefix in `HomeSettingsOverlay.kt`**

In `app/src/main/kotlin/com/ioniq/ui/screens/HomeSettingsOverlay.kt`:
1. Add an optional `OutlinedTextField` in the **Home Assistant** card for `kia_uvo Entity Prefix (optional, e.g. ioniq_5)` bound to `viewModel.haEntityPrefix` and passed into `viewModel.configureHomeAssistant(haUrlInput, haTokenInput, haPrefixInput)`.
2. Insert `BluelinkSettingsCard(...)` right below the Home Assistant card, bound to `viewModel`'s Bluelink flows and actions.

- [ ] **Step 3: Full Verification — Unit Tests, Debug APK, and R8 Release APK**

Run:
```bash
JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --rerun-tasks && python3 -c '
import glob, xml.etree.ElementTree as ET
total = fails = errs = 0
for p in sorted(glob.glob("app/build/test-results/testDebugUnitTest/TEST-*.xml")):
    r = ET.parse(p).getroot()
    t, f, e = int(r.attrib["tests"]), int(r.attrib["failures"]), int(r.attrib["errors"])
    name = r.attrib["name"]
    total += t; fails += f; errs += e
    print(f"{name}: tests={t} failures={f} errors={e}")
print(f"TOTAL: tests={total} failures={fails} errors={errs}")
assert fails == 0 and errs == 0 and total >= 53
'
```
Expected: `BUILD SUCCESSFUL`, all 20 unit test suites passing (`>= 53` tests, `failures=0`, `errors=0`), and minified R8 release APK assembled cleanly.
