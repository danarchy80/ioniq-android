# Material 3 Expressive Interface Rework — Design Spec

**Date:** 2026-12-11
**Project:** `ioniq-android` (`com.ioniq`)
**Status:** Approved (Approach 1 — Official `androidx.compose.material3:1.5.0` Balanced Automotive Expressive)

---

## 1. Purpose & Design Goals

Rework the `ioniq-android` Jetpack Compose user interface into **Material 3 Expressive** styling using Google's stable `androidx.compose.material3:material3:1.5.0` (`androidx.compose:compose-bom:2026.11.01`) release while preserving high-density EV telemetry legibility, Material You wallpaper dynamic color, and all existing OBD-II / Home Assistant / Bluelink guardrails.

### Approved Product & Visual Decisions
1. **Expressive Stance — Balanced Automotive Expressive:**
   - Adopt `MaterialExpressiveTheme` + `MotionScheme.expressive()` spring physics, shape-morphing `ButtonGroup` and `ToggleButton` controls, `LinearWavyProgressIndicator` on active charging/scanning/reconnecting, `ContainedLoadingIndicator` for short waits, `MaterialShapes` status emblems, and Android 16-style segmented rounded card groups — while keeping numeric readouts (`JetBrainsMono`), gauges, and cell voltage heatmaps sharp and glanceable.
2. **Navigation Chrome — Collapsing Flexible Top Bar + Floating Pill Dock:**
   - Edge-to-edge layout via `enableEdgeToEdge()` in `MainActivity`.
   - Top app bar: `MediumFlexibleTopAppBar` wired to `TopAppBarDefaults.exitUntilCollapsedScrollBehavior()`, compacting smoothly on scroll.
   - Bottom navigation: Floating capsule `HorizontalFloatingToolbar` (`FloatingToolbarDefaults.vibrantFloatingToolbarColors()`) hovering above system navigation insets with spring-animated selection for **Telemetry**, **Devices**, and **Settings**, plus a contextual quick-action FAB/button (**Sync Cached** when out-of-car on Telemetry; **Start/Stop Scan** on Devices).
3. **Hero Layout — Asymmetric Expressive Hero Card:**
   - `32.dp` outer corner container (`surfaceContainerHigh`, shifting to a subtle `primaryContainer` tonal blend while actively charging) with oversized `64.sp` `JetBrainsMono` Bold SOC% + prominent range pill (`km`) + charging/source chip on the left, spring-animated radial SOC arc + `MaterialShapes` (`SoftBurst` charging / `Cookie9Sided` READY / `Circle` parked) emblem on the right, and a full-width **`LinearWavyProgressIndicator`** at the bottom when `CHARGING_AC` or `CHARGING_DC` is active (calm flat determinate progress bar when idle/driving).

---

## 2. Build Toolchain & Global Constraints

- **Toolchain Upgrade (matching host-cached Android SDK `android-37.0` & Gradle `9.6.0`):**
  - Gradle Wrapper: `gradle-9.6.0-bin.zip` (`sha256: bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01`).
  - Android Gradle Plugin: `com.android.application` `9.5.0` (built-in Kotlin support; removes legacy `org.jetbrains.kotlin.android` plugin declaration).
  - Compose Compiler Plugin: `org.jetbrains.kotlin.plugin.compose` `2.4.21`.
  - KSP & Room: `com.google.devtools.ksp` `2.3.15` + `androidx.room:room-{runtime,ktx,compiler}:2.8.5`.
  - SDK Levels: `compileSdk = 37`, `compileSdkMinor = 0`, `minSdk = 26`, `targetSdk = 34`, `JavaVersion.VERSION_17`.
  - Compose & AndroidX Libraries: `androidx.compose:compose-bom:2026.11.01` (`material3:1.5.0`), `androidx.activity:activity-compose:1.13.0`, `androidx.lifecycle:lifecycle-{runtime,viewmodel}-compose:2.11.0`, `kotlinx-coroutines-test:1.10.2`.
- **Material You & Contrast Continuity:** Preserve `ThemeMode` (`SYSTEM`, `DARK`, `LIGHT`), `dynamicColor` (`dynamicDarkColorScheme` / `dynamicLightColorScheme` on Android 12+), `CyanKineticDarkColorScheme` dark fallback, Cyan-accented `expressiveLightColorScheme()` light fallback, and `LocalIoniqSemanticColors` (`ChipGood`, `ChipWarn`, `ChipBad`, `ChipAccent`, `ChipValue`, `ChipLabel`). Zero hardcoded dark-only hex colors in screens.
- **Single Unified Screen & Safety Guardrails:** Keep the 3-destination structure (Telemetry, Devices, Settings — no 4th tab) and preserve every safety mechanism (`RemoteControlsCard` default-off `"Unlock"` switch with 60s auto-relock, 15-min `WakeCooldownGuard` + `< 40%` / `< 12.0V` 12V floor, and guarded credential removal in Settings).
- **Experimental Opt-Ins Scoped Cleanly:** Only `LoadingIndicator`, `ContainedLoadingIndicator`, and `MaterialShapes` / `RoundedPolygon.toShape()` require `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` in `material3:1.5.0`; encapsulate them inside dedicated helpers in `IoniqComponents.kt` rather than scattering opt-ins across every screen.
- **Verification Gate:** `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` with `TEST-*.xml` verification (`failures=0`, `errors=0`).

---

## 3. Component & Screen Architecture

### 3.1 Theme, Motion & Shape System (`com.ioniq.ui.theme`)
- **`IoniqShapes.kt`:**
  - `IoniqExpressiveShapes`: `Shapes(extraSmall = 8.dp, small = 14.dp, medium = 20.dp, large = 28.dp, extraLarge = 32.dp)`.
  - `segmentedCornerRadii(index: Int, count: Int, outerDp: Int = 28, innerDp: Int = 8)`: Pure JVM-testable helper computing `(topStart, topEnd, bottomStart, bottomEnd)` radii for Android 16 / M3 Expressive grouped cards (`count == 1` → all `28`; `index == 0` → top `28` / bottom `8`; middle → all `8`; last → top `8` / bottom `28`), plus `@Composable fun segmentedItemShape(index: Int, count: Int): RoundedCornerShape`.
- **`Theme.kt`:**
  - Switches root wrapper from `MaterialTheme(...)` to `MaterialExpressiveTheme(colorScheme = colorScheme, motionScheme = MotionScheme.expressive(), shapes = IoniqExpressiveShapes, typography = IoniqTypography, content = content)`.
  - Uses `CyanExpressiveLightColorScheme` (derived from `expressiveLightColorScheme()` overridden with Cyan Kinetic primary/tertiary brand roles) when dynamic color is off in light mode.
  - Removes deprecated `window.statusBarColor` / `window.navigationBarColor` assignments in favor of `enableEdgeToEdge` in `MainActivity.kt`.
- **`MainActivity.kt`:**
  - Calls `enableEdgeToEdge(statusBarStyle = ..., navigationBarStyle = ...)` reactively when `isDark` changes so status and navigation bars stay transparent over the edge-to-edge canvas and floating dock.

### 3.2 Expressive Shared Primitives (`IoniqComponents.kt`)
- **`SegmentedCardGroup` / `SegmentedCardItem`:** Tonal `surfaceContainer` item clipped to `segmentedItemShape(index, count)` with subtle `outlineVariant.copy(alpha = 0.45f)` border and `2.dp` vertical spacing between siblings.
- **`ExpressiveLoadingState(message: String)`:** Encapsulates `@OptIn(ExperimentalMaterial3ExpressiveApi::class) ContainedLoadingIndicator` (`56.dp`) + caption label, replacing bare `CircularProgressIndicator` spinners across Telemetry and Devices.
- **`ExpressiveShapeBadge`:** Encapsulates `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` `MaterialShapes` (`SoftBurst`, `Cookie9Sided`, `Sunny`, `Pill`) clipped via `.toShape()` with tonal container fill and centered icon.
- **`ExpressiveConnectedToggleRow`:** Reusable single-select connected `ButtonGroup` built with `customItem` + `ToggleButton` + `Modifier.weight(1f).animateWidth(interactionSource)` and `ButtonGroupDefaults.connectedLeadingButtonShapes()` / `connectedMiddleButtonShapes()` / `connectedTrailingButtonShapes()` so selected items morph to full pills while neighbors compress smoothly on press.
- **`ExpressiveActionPair`:** Reusable 2-button `ButtonGroup` (`FilledTonalButton` primary + `OutlinedButton` secondary) using `ButtonDefaults.shapes()` and `Modifier.weight(1f).animateWidth(interactionSource)` for paired remote actions (`Lock / Unlock`, `Start / Stop Climate`, `Start / Stop Charge`).
- **Spring-Animated Gauges & Bars:** `SocRing` and `EnergyBarRow` animate progress changes via `animateFloatAsState(..., animationSpec = MaterialTheme.motionScheme.slowSpatialSpec())`; `StatusPill` and `MetricTile` animate color shifts via `animateColorAsState(..., animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec())`.

### 3.3 Edge-to-Edge Shell & Floating Toolbar (`HomeScreen.kt`)
- **`Scaffold` with `MediumFlexibleTopAppBar`:**
  - `scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()` attached via `Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)`.
  - `title = { Text("IONIQ 5", fontWeight = FontWeight.Bold) }`, `subtitle = { Text("E-GMP 800V · ${telemetrySource.badgeLabel}") }`, `actions` hosting the live `StatusPill`.
- **Floating Bottom Dock (`HorizontalFloatingToolbar`):**
  - Overlaid at `Alignment.BottomCenter` with `Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(bottom = 12.dp)`.
  - Uses `HorizontalFloatingToolbar(expanded = true, floatingActionButton = { ... }, colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors())` when a contextual quick action is available (out-of-car **Sync Cached** on Telemetry, or **Scan / Stop Scan** on Devices), or the non-FAB `HorizontalFloatingToolbar` overload on Settings / live OBD Telemetry.
  - All three screen scroll containers add `bottom = 112.dp` content padding so no card or button is obscured behind the floating toolbar.

### 3.4 Telemetry Screen (`HomeTelemetry.kt`)
- **`ExpressiveHeroCard` (`32.dp` radius):**
  - Left column: source/charging `StatusPill`, `64.sp` `JetBrainsMono` Bold SOC% (`78%`) with `"SOC"` superscript unit, and bold estimated range (`388 km`) + charge power/remaining badge when plugged in.
  - Right column: `132.dp` spring-animated `SocRing` wrapping a central `ExpressiveShapeBadge` (`SoftBurst` when charging, `Cookie9Sided` when `vcuReady == true`, `Sunny` when remote-synced).
  - Bottom strip: When `chargingState == CHARGING_AC || CHARGING_DC`, renders `LinearWavyProgressIndicator(progress = { (soc / 100f).coerceIn(0f, 1f) })` with undulating wave motion; otherwise renders a sleek calm determinate energy bar.
- **Segmented Bento Sections:**
  - Multi-card instrument clusters (Battery Health & Capacity + Power Limits; Drive & Motor + Thermal; 12V Aux + Doors/Closures; Charging Session + Lifetime Totals) group logically with `SegmentedCardItem(index, count)` radii and spring-animated `MetricTile` grids.

### 3.5 Guarded Remote Controls, Bluetooth & Settings (`RemoteControlsCard.kt`, `HomeBluetooth.kt`, `HomeOnboarding.kt`, `HomeSettingsOverlay.kt`, `BluelinkSettingsSection.kt`)
- **`RemoteControlsCard.kt`:**
  - Preserves the default-off `"Unlock"` `Switch` + 60s auto-relock timer and 15-min `WakeCooldownGuard`.
  - Upgrades `Lock / Unlock`, `Start Climate / Stop Climate`, and `Start Charge / Stop Charge` to `ExpressiveActionPair` (`ButtonGroup` with press-squish physics and shape morphing), and uses `ButtonDefaults.shapes()` on the `"Wake Car & Force Refresh"` button.
- **`HomeBluetooth.kt` & `HomeOnboarding.kt`:**
  - `ConnectionBanner` reconnecting progress and active BLE scan indicator use indeterminate `LinearWavyProgressIndicator`.
  - Paired and discovered adapters render inside `SegmentedCardItem(index, count)` rows with `ExpressiveShapeBadge` icons; onboarding steps render as a 3-row `SegmentedCardItem` stack.
- **`HomeSettingsOverlay.kt` & `BluelinkSettingsSection.kt`:**
  - Appearance `ThemeMode` (`System / Dark / Light`) and Bluelink `BluelinkRegion` (`USA / Canada / Europe`) use `ExpressiveConnectedToggleRow`.
  - Settings cards adopt `28.dp` expressive outer radii, `ButtonDefaults.shapes()` morphing buttons, and `112.dp` bottom scroll clearance.

---

## 4. Testing & Verification

1. **JVM Unit Tests (`:app:testDebugUnitTest`):**
   - `IoniqShapesTest.kt`: Verifies `segmentedCornerRadii(index, count)` for single-item (`count=1`), 2-item (`first`/`last`), and 3+-item (`first`/`middle`/`last`) groups.
   - All existing 21 unit test suites (`56` tests across OBD/BLE/UDS/HA/Bluelink/ThemePreferences) must pass unchanged under Gradle `9.6.0` + AGP `9.5.0` + Kotlin `2.4.21` + Room `2.8.5`.
2. **Full Debug & Minified R8 Release Builds:**
   - `:app:assembleDebug` and `:app:assembleRelease` (`isMinifyEnabled = true`, `isShrinkResources = true`) must succeed cleanly with `androidx.compose.material3:material3:1.5.0` and `androidx.graphics:graphics-shapes`.
