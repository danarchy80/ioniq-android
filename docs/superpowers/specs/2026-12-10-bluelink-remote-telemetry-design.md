# Sub-Project 2: Bluelink Out-of-Car Telemetry & Guarded Remote Controls — Design Spec

**Date:** 2026-12-10
**Project:** `ioniq-android` (`com.ioniq`)
**Status:** Approved (Approach 1 — Unified Source Cascade + Pluggable Regional Drivers)

---

## 1. Purpose & Goals

Enable checking Hyundai IONIQ 5 telemetry and issuing guarded remote vehicle commands when away from the car (no Bluetooth OBD-II connection), while preserving a **single unified Telemetry screen** and protecting the IONIQ 5's 12V auxiliary battery and Hyundai account from over-polling or lockout.

### Approved Product Requirements
1. **Unified Source Priority Cascade:**
   - `OBD_LIVE` — Real-time 2s CAN/UDS polling when connected to the Bluetooth OBD-II adapter in the car.
   - `HOME_ASSISTANT` — Live/cached `kia_uvo` entities and remote services over the existing authenticated `HomeAssistantClient` WebSocket when OBD-II is disconnected.
   - `BLUELINK_CLOUD` — Direct regional Hyundai Bluelink REST API fallback when away from both the car and Home Assistant.
   - `LOCAL_CACHE` — Most recent `VehicleTelemetry` snapshot persisted in Room (`telemetryDao.getLatest()`) when completely offline.
2. **Multi-Region Direct Bluelink Support:**
   - **USA (`HyundaiUsaDriver`):** MyHyundai USA (`https://api.telematics.hyundaiusa.com`)
   - **Canada (`HyundaiCanadaDriver`):** MyBluelink Canada (`https://mybluelink.ca/tods/api/`) including Email/SMS MFA OTP challenge/verification (`errorCode 7110`)
   - **Europe (`HyundaiEuropeDriver`):** Hyundai Europe OneApp/CCI OAuth2 + RSA-JWK + `X-Fingerprint` HMAC-SHA256 + CCS/CCAPI (`idpconnect-eu.hyundai.com`, `cci-api-eu.hyundai.com`, `prd.eu-ccapi.hyundai.com:8080`)
3. **12V Auxiliary Battery Protection:**
   - All automatic and 1-tap syncs perform **cached** cloud/HA reads (`REFRESH: false`, `lstvhclsts`, `/ccs2/carstatus/latest`, or HA state cache / `kia_uvo.update`) that **never** wake the vehicle modem or contactors.
   - **"Wake Car & Refresh"** (`REFRESH: true`, `rltmvhclsts`, `/ccs2/carstatus`, or `kia_uvo.force_update`) is disabled by default behind an arming switch, enforces a persisted **15-minute cooldown** (`900_000 ms`), and is blocked when the last known 12V battery reading is critically low (`auxBatterySoc < 40%` or `auxBatteryVoltage < 12.0V`).
4. **Guarded Remote Commands:**
   - Supports **Lock**, **Unlock**, **Start Climate** (target temperature `17.0°C–27.0°C` + front defrost option), **Stop Climate**, **Start Charge**, and **Stop Charge**.
   - Guarded by default behind an **"Unlock Remote Commands"** safety toggle that starts locked (`false`) and auto-relocks after **60 seconds** of inactivity or when leaving the screen.

---

## 2. Global Constraints

- **Compile / Min / Target SDK:** `compileSdk = 34`, `minSdk = 26`, `targetSdk = 34`, `JavaVersion.VERSION_17`.
- **Zero New Runtime Dependencies:** Reuse existing `com.squareup.okhttp3:okhttp:4.12.0`, `androidx.security:security-crypto:1.1.0-alpha06`, Android `org.json`, and JDK `javax.crypto` (`RSA/ECB/PKCS1Padding`, `HmacSHA256`). Only JVM test-only dependencies (`testImplementation("org.json:json:20240303")` and `testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")`) may be added.
- **Credential Security:** Bluelink email, password, PIN, OAuth/CCI tokens, and stable `deviceId` are stored exclusively in `EncryptedSharedPreferences` (`"bluelink_config_encrypted"`). Secrets (`password`, `pin`, tokens) must never be written to `Timber` or `LogBuffer`.
- **Account Lockout Prevention:** Any authentication rejection (`isInvalidCredentials = true`, HTTP 401/403 login rejection, USA `IDM_401`, CA bad credentials, EU `invalid credentials`) immediately latches an `authError` state and halts background token refreshes until the user re-submits credentials in Settings.
- **Single Unified Telemetry Surface:** No 4th bottom-navigation tab. `TelemetryTab` (`HomeScreen.kt`) renders `TelemetryDashboard` whenever `isConnected` OR a remote/cached snapshot or remote provider is available, adding a `TelemetrySourceBanner` and (when out-of-car) a `RemoteControlsCard`.
- **Material You Theme Compliance:** All new UI components (`TelemetrySourceBanner`, `RemoteControlsCard`, `BluelinkSettingsSection`) must use `MaterialTheme.colorScheme.*` and adaptive `ChipGood` / `ChipWarn` / `ChipBad` / `ChipAccent` / `ChipValue` / `ChipLabel` tokens from `HomeColorTokens.kt` — zero hardcoded dark-only hex backgrounds.
- **Build & Test Verification Command:** `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` with `TEST-*.xml` verification (`failures=0`, `errors=0`).

---

## 3. Architecture & Component Boundaries

```
┌─────────────────────────────────────────────────────────────────────────┐
│                         TelemetryDashboard (UI)                         │
│   TelemetrySourceBanner  ·  Existing EV Cards  ·  RemoteControlsCard    │
└───────────────────────────────────▲─────────────────────────────────────┘
                                    │ StateFlows
┌───────────────────────────────────┴─────────────────────────────────────┐
│                      VehicleViewModel / VehicleRepository               │
│  Priority: 1. OBD_LIVE  →  2. HOME_ASSISTANT  →  3. BLUELINK_CLOUD      │
│                         →  4. LOCAL_CACHE (Room)                        │
└─────────▲─────────────────────────▲─────────────────────────▲───────────┘
          │ 2s CAN/UDS              │ WebSocket               │ HTTPS REST
┌─────────┴─────────┐   ┌───────────┴───────────┐   ┌─────────┴───────────┐
│   ObdTransport    │   │  HomeAssistantClient  │   │   BluelinkClient    │
│ (BLE / Classic)   │   │  + HaKiaUvoMapper     │   │ + WakeCooldownGuard │
└───────────────────┘   └───────────────────────┘   └─────────▲───────────┘
                                                              │
                                        ┌─────────────────────┼─────────────────────┐
                                        │                     │                     │
                               ┌────────┴────────┐   ┌────────┴────────┐   ┌────────┴────────┐
                               │ HyundaiUsaDriver│   │HyundaiCanadaDrv │   │HyundaiEuropeDrv │
                               └─────────────────┘   └─────────────────┘   └─────────────────┘
```

### 3.1 `com.ioniq.bluelink` Package
- **`BluelinkModels.kt`:** Shared domain types (`BluelinkRegion`, `TelemetrySource`, `BluelinkVehicle`, `BluelinkTokens`, `BluelinkOtpChallenge`, `BluelinkAuthResult`, `BluelinkException`, `RemoteCommand`, `RemoteVehicleSnapshot`, `RemoteCommandStatus`).
- **`WakeCooldownGuard.kt`:** Pure policy helper enforcing the 15-minute (`900_000 ms`) force-wake cooldown and 12V battery floor (`auxBatterySoc >= 40%` and `auxBatteryVoltage >= 12.0V` when present).
- **`BluelinkCredentialStore.kt`:** `SharedPreferences` wrapper (backed by `EncryptedSharedPreferences` in `VehicleRepository`) persisting credentials, stable UUID `deviceId`, selected `BluelinkVehicle`, `BluelinkTokens`, and `lastForceWakeEpochMs`.
- **`BluelinkClient.kt`:** Coroutine-safe (`Mutex`) coordinator over `BluelinkCredentialStore`, `WakeCooldownGuard`, and regional `BluelinkRegionDriver` implementations. Handles token expiry refresh, lockout latching, cached sync, guarded force-wake sync, and remote command execution.

### 3.2 Regional Drivers (`com.ioniq.bluelink.driver`)
- **`BluelinkRegionDriver.kt`:** Common suspend interface for login, optional MFA OTP request/verify, token refresh, vehicle discovery, cached/forced status fetch, and remote commands.
- **`HyundaiUsaDriver.kt`:**
  - `OkHttpClient` configured with `listOf(ConnectionSpec.MODERN_TLS, ConnectionSpec.COMPATIBLE_TLS)` for `api.telematics.hyundaiusa.com` TLS compatibility.
  - Endpoints:
    - `POST /v2/ac/oauth/token` (password login & `refresh_token` grant)
    - `GET /ac/v2/enrollment/details/{username}` (discovers `regid`, `vin`, `nickName`, `modelCode`, `vehicleGeneration`)
    - `GET /ac/v2/rcs/rvs/vehicleStatus` (`REFRESH: false` cached vs `REFRESH: true` wake)
    - `POST /ac/v2/rcs/rdo/off` (lock) / `POST /ac/v2/rcs/rdo/on` (unlock)
    - `POST /ac/v2/evc/fatc/start` / `POST /ac/v2/evc/fatc/stop` (EV climate)
    - `POST /ac/v2/evc/charge/start` / `POST /ac/v2/evc/charge/stop` (EV charge)
- **`HyundaiCanadaDriver.kt`:**
  - Base URL: `https://mybluelink.ca/tods/api/` with persistent `Deviceid` header.
  - Endpoints:
    - `POST v2/login` → either returns `result.token` directly or `error.errorCode == "7110"` (`hasEmail`, `hasSms`, `otpKey`) → `POST mfa/verify` → returns `BluelinkAuthResult.OtpRequired`
    - `POST mfa/sendotp` (`notifyType`: `"EMAIL"` or `"SMS"`) → `POST mfa/validateotp` → `POST mfa/genmfatkn`
    - `POST vhcllst`, `POST lstvhclsts` (cached), `POST rltmvhclsts` (forced wake)
    - `POST vrfypin` → `result.pAuth` header for `drlck`, `drulck`, `evc/rfon`, `evc/rfoff`, `evc/rcstrt`, `evc/rcstp`
- **`HyundaiEuropeDriver.kt`:**
  - OneApp/CCI OAuth2 login:
    1. `GET https://idpconnect-eu.hyundai.com/auth/api/v2/user/oauth2/authorize?...`
    2. `GET /auth/api/v1/accounts/certs` → RSA public key (`n`, `e`, `kid`) → encrypt password with `RSA/ECB/PKCS1Padding` hex
    3. `POST /auth/account/signin` (`allowRedirects = false`) → extract `code` from `Location` header
    4. `POST https://cci-api-eu.hyundai.com/auth/v1/token?code=...` signed with `X-Fingerprint` (`HmacSHA256` with OneApp 1.4.0 Hyundai EU key pieces `OsZDfDuCyVX` + `yfqjCoA2JbX` + `2MrLpGwNBC`, falling back to `/domain/api/v1/auth/token` on gate codes `9035/9036/9037`)
    5. `POST /auth/v1/token-exchange?serviceType=CCS` → CCS Bearer token
  - Vehicle & Status/Control (`https://prd.eu-ccapi.hyundai.com:8080`):
    - XOR `Stamp` header: `Base64(CFB_BYTES xor "$APP_ID:$epochSec")`.
    - `GET /api/v1/spa/vehicles` (fallback to CCI `available-vehicles`)
    - Cached status: `GET /api/v1/spa/vehicles/{id}/ccs2/carstatus/latest` (`resMsg.state.Vehicle`)
    - Forced wake: `GET /api/v1/spa/vehicles/{id}/ccs2/carstatus` followed by delayed `/latest` read (or `/status` when `ccs2ProtocolSupport == 0`)
    - PIN control token: `PUT /api/v1/user/pin?token=` → `controlToken`
    - Remote actions: `/control/door` (or `/api/v2/spa/vehicles/{id}/ccs2/control/door`), `/control/temperature`, `/control/charge`.

### 3.3 Home Assistant `kia_uvo` Bridge (`com.ioniq.ha`)
- **`HaKiaUvoMapper.kt`:**
  - Stateful/pure entity snapshot aggregator over HA entity states (`entity_id`, `state`, `attributes`, `last_updated`).
  - Optional `entityPrefix` filter (e.g., `ioniq_5`); if blank, auto-detects the vehicle slug from any entity ending in `_ev_battery_level`.
  - Maps HV SOC, SOH, EV range (`mi` → `km` via `1.60934f`), plug status, charging state & power, charge time remaining, AC/DC target SOC limits, 12V battery SOC, odometer (`mi` → `km`), tire pressures (`bar`/`kPa` → `psi`), doors/hood/trunk, lock entity (`lock.<slug>_door_lock`), climate state, and `last_updated` timestamp into `RemoteVehicleSnapshot`.
- **`HomeAssistantClient.kt` extensions:**
  - On `auth_ok`: issues `get_states` and `subscribe_events` (`event_type = "state_changed"`), updating `remoteSnapshot: StateFlow<RemoteVehicleSnapshot?>`.
  - Adds `requestEntityRefresh(forceWake: Boolean)` (`homeassistant.update_entity` / `kia_uvo.update` vs `kia_uvo.force_update`) and `executeRemoteCommand(command: RemoteCommand)` via HA WebSocket `call_service` with `CompletableDeferred<Boolean>` result correlation by message `id`.

### 3.4 Repository Source Cascade (`VehicleRepository.kt`)
- Startup hydration loads `telemetryDao.getLatest()` into `_vehicleState` with `_telemetrySource = LOCAL_CACHE` if non-null.
- While `_connectionState == CONNECTED`: `_telemetrySource = OBD_LIVE`, and OBD polling exclusively owns `_vehicleState` (and pushes to HA as before).
- While `_connectionState != CONNECTED`:
  - If `haState == AUTHENTICATED` and `haClient.remoteSnapshot != null`: `_telemetrySource = HOME_ASSISTANT` and `_vehicleState` reflects the HA snapshot.
  - Else if `bluelinkClient.isConfigured`: triggers a one-shot **cached** Bluelink fetch (`syncCachedStatus()`) and sets `_telemetrySource = BLUELINK_CLOUD`.
  - Remote commands (`executeRemoteCommand`) and `refreshRemoteStatus(forceWake)` route through HA when `_telemetrySource == HOME_ASSISTANT`, otherwise through `bluelinkClient` (both gated by `WakeCooldownGuard` when `forceWake == true`).

### 3.5 Unified Compose UI (`com.ioniq.ui.screens`)
- **`TelemetrySourceBanner` (in `RemoteControlsCard.kt` / `HomeTelemetry.kt`):**
  - Displays source badge (`LIVE OBD-II`, `HOME ASSISTANT`, `BLUELINK CLOUD`, `OFFLINE CACHE`), relative age of vehicle data (`"Updated 6m ago"`), **Sync Cached** icon/chip (when out-of-car), and **Connect OBD** action chip (navigates to `TAB_DEVICES`).
- **`RemoteControlsCard.kt`:**
  - Rendered inside `TelemetryDashboard` when `!isObdConnected && (haRemoteAvailable || bluelinkConfigured)`.
  - Header contains `"REMOTE CONTROLS"` + **"Unlock"** `Switch` (defaults `false`; `LaunchedEffect(unlocked)` counts down 60s and resets `unlocked = false`).
  - Controls (enabled only when `unlocked && commandInFlight == null`):
    - **Doors:** `Lock` / `Unlock` buttons + current `LOCKED` / `UNLOCKED` badge.
    - **Climate:** Target temperature `-` / `21.0°C` / `+` stepper (`17°C..27°C`), `Defrost` filter chip, `Start Climate` / `Stop Climate` buttons.
    - **Charging:** Plug/limit summary + `Start Charge` / `Stop Charge` buttons.
    - **Wake Car & Refresh:** Outlined warning button enforcing `WakeCooldownGuard` (displays remaining `MM:SS` cooldown or low-12V block reason).
- **`BluelinkSettingsSection.kt` (embedded in `HomeSettingsOverlay.kt`):**
  - Optional `kia_uvo` Entity Prefix field added to the existing Home Assistant card.
  - New **Bluelink Cloud** card with Region selector (`USA` / `Canada` / `Europe`), Email, Password, PIN, `Sign In` button, inline OTP challenge UI (Email/SMS radio + OTP code + `Verify`), vehicle picker when multiple vehicles exist, and guarded `Remove Account` toggle + button.

---

## 4. Error Handling & Edge Cases

1. **Invalid Bluelink Credentials:** `BluelinkException(isInvalidCredentials = true)` halts automatic token refresh, preserves stored email/region so the user doesn't retype from scratch, and surfaces an explicit error banner in Settings and `RemoteControlsCard`.
2. **Rate Limiting (HTTP 429 / EU `5091` / GSPA `429-003`):** Surfaces `"Bluelink rate limit reached — try again later"` without retrying.
3. **OBD-II Connects Mid-Remote-Sync:** `_connectionState == CONNECTED` immediately switches `_telemetrySource` to `OBD_LIVE`; late cloud responses are ignored while OBD is connected so stale cloud data never overwrites live CAN frames.
4. **Partial Cloud Fields:** Out-of-car cloud responses lack cell-level voltages (`0102–010C`), HV isolation resistance, and motor stator temps; `TelemetryDashboard` already hides optional cards/metrics gracefully when their fields are `null`.

---

## 5. Testing Strategy

- **Pure-JVM Unit Tests (`:app:testDebugUnitTest`):**
  1. `WakeCooldownGuardTest`: 15-min cooldown math, persistence across restarts, and `< 40%` SOC / `< 12.0V` 12V aux refusal.
  2. `BluelinkCredentialStoreTest`: Load/save/clear region, credentials, tokens, stable `deviceId`, and `lastForceWakeEpochMs`.
  3. `HyundaiUsaDriverTest`: `MockWebServer` tests for login, invalid-credential lockout classification, cached vs `REFRESH: true` `vehicleStatus` parsing into `VehicleTelemetry`, and remote lock/climate/charge payloads.
  4. `HyundaiCanadaDriverTest`: `MockWebServer` tests for `7110` OTP challenge flow (`OtpRequired` → `sendotp` → `validateotp` → `genmfatkn`), `lstvhclsts` parsing, and `vrfypin` `pAuth` remote command headers.
  5. `HyundaiEuropeDriverTest`: `X-Fingerprint` HMAC-SHA256 vector verification, XOR `Stamp` verification, RSA-JWK password encryption, and `/ccs2/carstatus/latest` `resMsg.state.Vehicle` parsing.
  6. `HaKiaUvoMapperTest`: Auto-discovery of `kia_uvo` entities, prefix filtering, imperial-to-metric unit conversions (`mi` → `km`), and `state_changed` incremental updates.
  7. `SourcePriorityResolverTest`: Deterministic verification of `OBD_LIVE > HOME_ASSISTANT > BLUELINK_CLOUD > LOCAL_CACHE > NONE` priority switching and stale-cloud-response suppression when OBD connects.
