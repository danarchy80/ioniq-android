# Material 3 Expressive Interface Rework Implementation Plan

> **For agentic workers:** REQUIRED SUB-SKILL: Use superpowers:subagent-driven-development (recommended) or superpowers:executing-plans to implement this plan task-by-task. Steps use checkbox (`- [ ]`) syntax for tracking.

**Goal:** Rework the `ioniq-android` Compose UI into Material 3 Expressive styling (`androidx.compose.material3:material3:1.5.0`, `MaterialExpressiveTheme`, `MotionScheme.expressive()`, `MediumFlexibleTopAppBar`, `HorizontalFloatingToolbar`, asymmetric hero with `LinearWavyProgressIndicator`, `ContainedLoadingIndicator`, `MaterialShapes` badges, shape-morphing `ButtonGroup` / `ToggleButton` controls, and Android 16 segmented card groups).

**Architecture:** Upgrade the Android Gradle toolchain to Gradle `9.6.0` + AGP `9.5.0` (`compileSdk = 37`, `compileSdkMinor = 0`, keeping `minSdk = 26` and `targetSdk = 34`) with `compose-bom:2026.11.01` (`material3:1.5.0`). Layer `MaterialExpressiveTheme` + `MotionScheme.expressive()` + edge-to-edge system bar handling at the root, encapsulate expressive shape/loading/segmented/button-group primitives in `IoniqShapes.kt` and `IoniqComponents.kt`, and upgrade the app shell (`HomeScreen.kt`), Telemetry (`HomeTelemetry.kt`, `RemoteControlsCard.kt`), Devices (`HomeBluetooth.kt`, `HomeOnboarding.kt`), and Settings (`HomeSettingsOverlay.kt`, `BluelinkSettingsSection.kt`) while preserving Material You wallpaper dynamic color and all safety guardrails.

**Tech Stack:** Gradle 9.6.0, AGP 9.5.0, Kotlin 2.4.21 (Compose plugin 2.4.21), KSP 2.3.15, Room 2.8.5, Compose BOM 2026.11.01 (`androidx.compose.material3:material3:1.5.0`, `androidx.graphics:graphics-shapes`), Activity Compose 1.13.0, Lifecycle Compose 2.11.0, JUnit 4 + Mockito-Kotlin.

**Spec:** `docs/superpowers/specs/2026-12-11-m3-expressive-ui-design.md`

## Global Constraints

- `compileSdk = 37`, `compileSdkMinor = 0`, `minSdk = 26`, `targetSdk = 34`, `JavaVersion.VERSION_17`.
- Preserve `ThemeMode` (`SYSTEM`, `DARK`, `LIGHT`), `dynamicColor` (`dynamicDarkColorScheme` / `dynamicLightColorScheme` on Android 12+), `CyanKineticDarkColorScheme` dark fallback, Cyan-accented `expressiveLightColorScheme()` light fallback, and `LocalIoniqSemanticColors` (`ChipGood`, `ChipWarn`, `ChipBad`, `ChipAccent`, `ChipValue`, `ChipLabel`). Zero hardcoded dark-only hex colors in screens.
- Keep the 3-destination structure (`Telemetry`, `Devices`, `Settings` — no 4th tab) and preserve all safety mechanisms (`RemoteControlsCard` default-off `"Unlock"` switch with 60s auto-relock, 15-min `WakeCooldownGuard` + `< 40%` / `< 12.0V` 12V floor, and guarded credential removal in Settings).
- Scope `@OptIn(ExperimentalMaterial3ExpressiveApi::class)` (`ContainedLoadingIndicator`, `LoadingIndicator`, `MaterialShapes`, `RoundedPolygon.toShape()`) inside reusable helpers in `IoniqComponents.kt` rather than scattering experimental opt-ins across screen files.
- Ensure all scrollable screens include `bottom = 112.dp` content padding so the bottom cards and buttons clear the floating `HorizontalFloatingToolbar` + navigation bar insets.
- Never nest a `LazyColumn` inside another `LazyColumn` or `verticalScroll` container.
- Build and verify with `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease` and confirm `app/build/test-results/testDebugUnitTest/TEST-*.xml` reports `failures="0"` and `errors="0"`.

---

## Planned File Map

- **Modify:** `gradle/wrapper/gradle-wrapper.properties` — upgrade wrapper to cached `gradle-9.6.0-bin.zip`.
- **Modify:** `gradle.properties` — remove obsolete `android.nonTransitiveRClass=true` flag for AGP 9 compatibility.
- **Modify:** `build.gradle.kts` — upgrade to AGP `9.5.0`, `org.jetbrains.kotlin.plugin.compose` `2.4.21`, and KSP `2.3.15` (removing standalone `org.jetbrains.kotlin.android` plugin, which is built into AGP 9.5).
- **Modify:** `app/build.gradle.kts` — `compileSdk = 37`, `compileSdkMinor = 0`, `compose-bom:2026.11.01` (`material3:1.5.0`), `activity-compose:1.13.0`, `lifecycle-*-compose:2.11.0`, `room-*:2.8.5`, `kotlinx-coroutines-test:1.10.2`.
- **Create:** `app/src/main/kotlin/com/ioniq/ui/theme/IoniqShapes.kt` — `IoniqExpressiveShapes`, pure `segmentedCornerRadii(index, count)`, and `@Composable segmentedItemShape(index, count)`.
- **Create:** `app/src/test/kotlin/com/ioniq/ui/theme/IoniqShapesTest.kt` — JVM unit tests for segmented card corner radius geometry.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/theme/Theme.kt` — `MaterialExpressiveTheme` + `MotionScheme.expressive()` + Cyan-branded `expressiveLightColorScheme()` + expressive typography scale.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/MainActivity.kt` — reactive `enableEdgeToEdge` synced with `ThemeMode` dark/light resolution.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/IoniqComponents.kt` — spring-animated `SocRing` / `MetricTile` / `EnergyRow`, `SegmentedCardItem`, `ExpressiveLoadingState`, `ExpressiveShapeBadge` (`SoftBurst` / `Cookie9Sided` / `Sunny` / `Pill`), `ExpressiveConnectedToggleRow`, and `ExpressiveActionPair`.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/HomeScreen.kt` — `MediumFlexibleTopAppBar` with `exitUntilCollapsedScrollBehavior` + floating `HorizontalFloatingToolbar` dock with contextual quick-action FAB.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/HomeTelemetry.kt` — `ExpressiveHeroCard` (asymmetric `64.sp` SOC + range + spring arc + `MaterialShapes` emblem + `LinearWavyProgressIndicator` when charging), wavy reconnect progress, `ExpressiveLoadingState`, and `SegmentedCardItem` telemetry groups.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt` — `ExpressiveActionPair` (`ButtonGroup` press-squish & shape morphing) for Lock/Unlock, Climate, and Charge, plus `ButtonDefaults.shapes()` on Wake Car and `ExpressiveLoadingState` / compact morphing sync indicator on `TelemetrySourceBanner`.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/HomeBluetooth.kt` & `HomeOnboarding.kt` — `LinearWavyProgressIndicator` scan bar, `SegmentedCardItem` adapter lists & onboarding steps, `ExpressiveShapeBadge` adapter icons, and `ButtonDefaults.shapes()`.
- **Modify:** `app/src/main/kotlin/com/ioniq/ui/screens/HomeSettingsOverlay.kt` & `BluelinkSettingsSection.kt` — `ExpressiveConnectedToggleRow` for Appearance (`System / Dark / Light`) and Bluelink Region (`USA / Canada / Europe`), reactive `haEntityPrefix.collectAsState()`, `ButtonDefaults.shapes()`, and `112.dp` floating-dock clearance.

---

### Task 1: Build Toolchain Upgrade for Compose Material 3 Expressive (`material3:1.5.0`)

**Files:**
- Modify: `gradle/wrapper/gradle-wrapper.properties`
- Modify: `gradle.properties`
- Modify: `build.gradle.kts`
- Modify: `app/build.gradle.kts`

**Interfaces:**
- Consumes: Host-installed `/home/danarchy/android-sdk/platforms/android-37.0` and `~/.gradle/wrapper/dists/gradle-9.6.0-bin`
- Produces: Clean compile & test baseline with `androidx.compose:compose-bom:2026.11.01` (`androidx.compose.material3:material3:1.5.0`)

- [ ] **Step 1: Update `gradle/wrapper/gradle-wrapper.properties` and `gradle.properties`**

Replace `gradle/wrapper/gradle-wrapper.properties` with:

```properties
distributionBase=GRADLE_USER_HOME
distributionPath=wrapper/dists
distributionSha256Sum=bbaeb2fef8710818cf0e261201dab964c572f92b942812df0c3620d62a529a01
distributionUrl=https\://services.gradle.org/distributions/gradle-9.6.0-bin.zip
networkTimeout=10000
validateDistributionUrl=true
zipStoreBase=GRADLE_USER_HOME
zipStorePath=wrapper/dists
```

Replace `gradle.properties` with:

```properties
org.gradle.jvmargs=-Xmx4g -XX:MaxMetaspaceSize=1g -XX:+HeapDumpOnOutOfMemoryError -Dfile.encoding=UTF-8
android.useAndroidX=true
kotlin.code.style=official
```

- [ ] **Step 2: Update root `build.gradle.kts` and `app/build.gradle.kts`**

Replace root `build.gradle.kts` with:

```kotlin
plugins {
    id("com.android.application") version "9.5.0" apply false
    id("org.jetbrains.kotlin.plugin.compose") version "2.4.21" apply false
    id("com.google.devtools.ksp") version "2.3.15" apply false
}
```

Update `app/build.gradle.kts` so:
1. `plugins` removes `id("org.jetbrains.kotlin.android")` (built into `com.android.application` 9.5.0):
   ```kotlin
   plugins {
       id("com.android.application")
       id("org.jetbrains.kotlin.plugin.compose")
       id("com.google.devtools.ksp")
   }
   ```
2. `compileSdk = 37` and `compileSdkMinor = 0` replace `compileSdk = 34` (keep `minSdk = 26`, `targetSdk = 34`, `versionCode = 22`, `versionName = "1.0.0-beta.22"`).
3. Remove the `kotlinOptions { jvmTarget = "17" }` block (`compileOptions` `JavaVersion.VERSION_17` configures Kotlin target automatically in AGP 9.5).
4. Update `dependencies` to:
   ```kotlin
   dependencies {
       // Compose BOM 2026.11.01 maps androidx.compose.material3:material3 to 1.5.0 (M3 Expressive)
       val composeBom = platform("androidx.compose:compose-bom:2026.11.01")
       implementation(composeBom)
       implementation("androidx.compose.ui:ui")
       implementation("androidx.compose.ui:ui-graphics")
       implementation("androidx.compose.ui:ui-tooling-preview")
       implementation("androidx.compose.material3:material3")
       implementation("androidx.compose.material:material-icons-extended")
       implementation("androidx.activity:activity-compose:1.13.0")
       implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")
       implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")

       // Room DB (local telemetry storage)
       implementation("androidx.room:room-runtime:2.8.5")
       implementation("androidx.room:room-ktx:2.8.5")
       ksp("androidx.room:room-compiler:2.8.5")

       // Networking (Home Assistant WebSocket & Bluelink REST via OkHttp)
       implementation("com.squareup.okhttp3:okhttp:4.12.0")

       // Security (encrypted HA & Bluelink credential storage)
       implementation("androidx.security:security-crypto:1.1.0-alpha06")

       // Android Auto / MediaBrowserServiceCompat
       implementation("androidx.media:media:1.7.0")
       implementation("androidx.core:core:1.13.1")

       // Logging
       implementation("com.jakewharton.timber:timber:5.0.1")

       // Testing
       testImplementation("junit:junit:4.13.2")
       testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.10.2")
       testImplementation("org.mockito.kotlin:mockito-kotlin:5.3.1")
       testImplementation("app.cash.turbine:turbine:1.1.0")
       testImplementation("org.json:json:20240303")
       testImplementation("com.squareup.okhttp3:mockwebserver:4.12.0")
       androidTestImplementation("androidx.test.ext:junit:1.3.0")
       androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
       androidTestImplementation(composeBom)
       androidTestImplementation("androidx.compose.ui:ui-test-junit4")
   }
   ```
   *(If any existing file uses an overload or deprecation turned error under Compose 1.13 / Material3 1.5.0, fix the minimal call site so the existing app compiles cleanly.)*

- [ ] **Step 3: Verify existing unit tests and debug APK build on the upgraded toolchain**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, all 21 existing test suites (`56/56` tests) passing with 0 failures.

---

### Task 2: `MaterialExpressiveTheme`, Motion Physics, Expressive Shapes & Edge-to-Edge Foundation

**Files:**
- Create: `app/src/main/kotlin/com/ioniq/ui/theme/IoniqShapes.kt`
- Create: `app/src/test/kotlin/com/ioniq/ui/theme/IoniqShapesTest.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/theme/Theme.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/MainActivity.kt`

**Interfaces:**
- Consumes: `androidx.compose.material3.MaterialExpressiveTheme`, `MotionScheme.expressive()`, `expressiveLightColorScheme()`, `androidx.activity.enableEdgeToEdge`, `SystemBarStyle`
- Produces: `IoniqExpressiveShapes`, `SegmentedRadii`, `segmentedCornerRadii(index, count, outerDp, innerDp)`, `@Composable segmentedItemShape(index, count, outerDp, innerDp)`, `resolveIsDarkTheme(themeMode, systemDark)`, updated `IoniqTheme`

- [ ] **Step 1: Write the failing unit test `IoniqShapesTest.kt`**

Create `app/src/test/kotlin/com/ioniq/ui/theme/IoniqShapesTest.kt`:

```kotlin
package com.ioniq.ui.theme

import org.junit.Assert.assertEquals
import org.junit.Test

class IoniqShapesTest {

    @Test
    fun singleItemGetsFullOuterCornersOnAllSides() {
        assertEquals(
            SegmentedRadii(topStart = 28, topEnd = 28, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 0, count = 1)
        )
    }

    @Test
    fun twoItemStackGetsOuterTopAndOuterBottomWithTightInnerSeam() {
        assertEquals(
            SegmentedRadii(topStart = 28, topEnd = 28, bottomEnd = 8, bottomStart = 8),
            segmentedCornerRadii(index = 0, count = 2)
        )
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 1, count = 2)
        )
    }

    @Test
    fun threePlusItemsGiveMiddleItemsInnerCornersOnAllSides() {
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 8, bottomStart = 8),
            segmentedCornerRadii(index = 1, count = 3)
        )
        assertEquals(
            SegmentedRadii(topStart = 8, topEnd = 8, bottomEnd = 28, bottomStart = 28),
            segmentedCornerRadii(index = 2, count = 3)
        )
    }
}
```

- [ ] **Step 2: Run test to verify it fails**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.ui.theme.IoniqShapesTest"`
Expected: FAIL with compilation error (`Unresolved reference: SegmentedRadii`, `segmentedCornerRadii`).

- [ ] **Step 3: Implement `IoniqShapes.kt`, update `Theme.kt` to `MaterialExpressiveTheme`, and wire `enableEdgeToEdge` in `MainActivity.kt`**

Create `app/src/main/kotlin/com/ioniq/ui/theme/IoniqShapes.kt`:

```kotlin
package com.ioniq.ui.theme

import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material3.Shapes
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.unit.dp

data class SegmentedRadii(
    val topStart: Int,
    val topEnd: Int,
    val bottomEnd: Int,
    val bottomStart: Int
)

fun segmentedCornerRadii(
    index: Int,
    count: Int,
    outerDp: Int = 28,
    innerDp: Int = 8
): SegmentedRadii {
    if (count <= 1) return SegmentedRadii(outerDp, outerDp, outerDp, outerDp)
    val clamped = index.coerceIn(0, count - 1)
    return when (clamped) {
        0 -> SegmentedRadii(topStart = outerDp, topEnd = outerDp, bottomEnd = innerDp, bottomStart = innerDp)
        count - 1 -> SegmentedRadii(topStart = innerDp, topEnd = innerDp, bottomEnd = outerDp, bottomStart = outerDp)
        else -> SegmentedRadii(innerDp, innerDp, innerDp, innerDp)
    }
}

@Composable
fun segmentedItemShape(
    index: Int,
    count: Int,
    outerDp: Int = 28,
    innerDp: Int = 8
): RoundedCornerShape = remember(index, count, outerDp, innerDp) {
    val r = segmentedCornerRadii(index, count, outerDp, innerDp)
    RoundedCornerShape(
        topStart = r.topStart.dp,
        topEnd = r.topEnd.dp,
        bottomEnd = r.bottomEnd.dp,
        bottomStart = r.bottomStart.dp
    )
}

val IoniqExpressiveShapes = Shapes(
    extraSmall = RoundedCornerShape(8.dp),
    small = RoundedCornerShape(14.dp),
    medium = RoundedCornerShape(20.dp),
    large = RoundedCornerShape(28.dp),
    extraLarge = RoundedCornerShape(32.dp)
)
```

Update `app/src/main/kotlin/com/ioniq/ui/theme/Theme.kt`:
1. Add helper `fun resolveIsDarkTheme(themeMode: ThemeMode, systemDark: Boolean): Boolean` (`SYSTEM -> systemDark`, `DARK -> true`, `LIGHT -> false`).
2. Build the light fallback scheme from `expressiveLightColorScheme().copy(...)` accented with Cyan Kinetic primary/secondary/tertiary tokens (`primary = Color(0xFF006874)`, `onPrimary = Color(0xFFFFFFFF)`, `primaryContainer = Color(0xFF9EEFFD)`, `onPrimaryContainer = Color(0xFF001F24)`, `secondary = Color(0xFF4A6267)`, `secondaryContainer = Color(0xFFCDE7EC)`, `onSecondaryContainer = Color(0xFF051F23)`, `tertiary = Color(0xFF006D43)`, `tertiaryContainer = Color(0xFF92F7BC)`, `onTertiaryContainer = Color(0xFF002111)`).
3. Tune `IoniqTypography` for M3 Expressive hierarchy (`displayLarge` `64.sp` / `lineHeight = 68.sp` `JetBrainsMono` Bold; `displayMedium` `44.sp` `JetBrainsMono` Bold; `headlineLarge` `30.sp` `SpaceGrotesk` Bold; `headlineMedium` `24.sp` `SpaceGrotesk` Bold; `titleLarge` `22.sp` `SpaceGrotesk` Bold).
4. Replace `MaterialTheme(...)` with:
   ```kotlin
   CompositionLocalProvider(LocalIoniqSemanticColors provides semanticColors) {
       MaterialExpressiveTheme(
           colorScheme = colorScheme,
           motionScheme = MotionScheme.expressive(),
           shapes = IoniqExpressiveShapes,
           typography = IoniqTypography,
           content = content
       )
   }
   ```
5. Remove the deprecated `window.statusBarColor` / `window.navigationBarColor` assignments (keep `WindowCompat.getInsetsController(window, view)` light/dark bar icon appearance sync as backup alongside `MainActivity.enableEdgeToEdge`).

Update `app/src/main/kotlin/com/ioniq/ui/MainActivity.kt`:
- Add `enableEdgeToEdge()` at the top of `onCreate`, and inside `setContent` add a `DisposableEffect(isDark)` updating `enableEdgeToEdge(statusBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT), navigationBarStyle = if (isDark) SystemBarStyle.dark(android.graphics.Color.TRANSPARENT) else SystemBarStyle.light(android.graphics.Color.TRANSPARENT, android.graphics.Color.TRANSPARENT))` using `resolveIsDarkTheme(themeMode, isSystemInDarkTheme())`.

- [ ] **Step 4: Run tests and assemble debug APK**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest --tests "com.ioniq.ui.theme.*" :app:assembleDebug`
Expected: PASS (`IoniqShapesTest` 3/3 + `ThemePreferencesAndSemanticColorsTest` 3/3 passing) and `BUILD SUCCESSFUL`.

---

### Task 3: Shared M3 Expressive Component Primitives (`IoniqComponents.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/IoniqComponents.kt`

**Interfaces:**
- Consumes: `segmentedItemShape`, `MaterialTheme.motionScheme`, `ContainedLoadingIndicator`, `MaterialShapes`, `RoundedPolygon.toShape()`, `ButtonGroup`, `ButtonGroupDefaults`, `ToggleButton`, `ButtonDefaults.shapes()`
- Produces (while keeping all existing `IoniqCard`, `StatusPill`, `SectionHeader`, `MetricTile`, `SocRing`, `CellBalanceBar`, `RadarSweep`, `EnergyRow`, `TireTile`, `CellHeatmap`, `IconPillButton` signatures intact):
  - `enum class ExpressiveBadgeShape { SOFT_BURST, COOKIE_9, SUNNY, PILL }`
  - `@Composable fun ExpressiveShapeBadge(icon: ImageVector, tint: Color, badgeShape: ExpressiveBadgeShape = ExpressiveBadgeShape.COOKIE_9, size: Dp = 44.dp, modifier: Modifier = Modifier)`
  - `@Composable fun ExpressiveLoadingState(message: String, modifier: Modifier = Modifier)`
  - `@Composable fun SegmentedCardItem(index: Int, count: Int, modifier: Modifier = Modifier, containerColor: Color = MaterialTheme.colorScheme.surfaceContainer, borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f), contentPadding: PaddingValues = PaddingValues(16.dp), onClick: (() -> Unit)? = null, content: @Composable () -> Unit)`
  - `@Composable fun <T> ExpressiveConnectedToggleRow(options: List<T>, selected: T, labelFor: (T) -> String, onSelect: (T) -> Unit, modifier: Modifier = Modifier, enabled: Boolean = true)`
  - `@Composable fun ExpressiveActionPair(primaryLabel: String, onPrimary: () -> Unit, secondaryLabel: String, onSecondary: () -> Unit, modifier: Modifier = Modifier, primaryIcon: ImageVector? = null, secondaryIcon: ImageVector? = null, enabled: Boolean = true)`

- [ ] **Step 1: Upgrade existing primitives in `IoniqComponents.kt` to M3 Expressive motion specs**

1. `IoniqCard`: default `cornerSize = 24.dp`, `borderColor = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)`, optional `shape: Shape = RoundedCornerShape(cornerSize)`.
2. `StatusPill`: animate pill tint smoothly with `val animatedColor by animateColorAsState(color, animationSpec = MaterialTheme.motionScheme.defaultEffectsSpec(), label = "pillColor")`.
3. `MetricTile`: default corner radius `20.dp`, animate progress bar fill fraction with `animateFloatAsState(targetValue = (fraction ?: 0.35f).coerceIn(0.02f, 1f), animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(), label = "metricBar")` and `animateColorAsState` on `tint`.
4. `SocRing`: add optional `showCenterLabel: Boolean = true` and `centerContent: (@Composable () -> Unit)? = null` parameters (defaulting to the existing SOC% + `"STATE OF CHARGE"` column so existing callers stay compatible!), and animate `fraction` via `animateFloatAsState(targetValue = ((soc ?: 0f) / 100f).coerceIn(0f, 1f), animationSpec = MaterialTheme.motionScheme.slowSpatialSpec(), label = "socArc")`.
5. `EnergyRow`: animate bar fill via `animateFloatAsState(targetValue = fraction.coerceIn(0.02f, 1f), animationSpec = MaterialTheme.motionScheme.defaultSpatialSpec(), label = "energyRow")`.

- [ ] **Step 2: Add `SegmentedCardItem`, `ExpressiveLoadingState`, `ExpressiveShapeBadge`, `ExpressiveConnectedToggleRow`, and `ExpressiveActionPair` to `IoniqComponents.kt`**

Add these 5 expressive primitives to `IoniqComponents.kt`:

```kotlin
enum class ExpressiveBadgeShape { SOFT_BURST, COOKIE_9, SUNNY, PILL }

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveShapeBadge(
    icon: ImageVector,
    tint: Color,
    badgeShape: ExpressiveBadgeShape = ExpressiveBadgeShape.COOKIE_9,
    size: Dp = 44.dp,
    modifier: Modifier = Modifier
) {
    val polygon = when (badgeShape) {
        ExpressiveBadgeShape.SOFT_BURST -> MaterialShapes.SoftBurst
        ExpressiveBadgeShape.COOKIE_9 -> MaterialShapes.Cookie9Sided
        ExpressiveBadgeShape.SUNNY -> MaterialShapes.Sunny
        ExpressiveBadgeShape.PILL -> MaterialShapes.Pill
    }
    val shape = polygon.toShape()
    Box(
        modifier = modifier
            .size(size)
            .clip(shape)
            .background(tint.copy(alpha = 0.18f)),
        contentAlignment = Alignment.Center
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = tint,
            modifier = Modifier.size(size * 0.48f)
        )
    }
}

@OptIn(ExperimentalMaterial3ExpressiveApi::class)
@Composable
fun ExpressiveLoadingState(
    message: String,
    modifier: Modifier = Modifier
) {
    Column(
        modifier = modifier,
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.Center
    ) {
        ContainedLoadingIndicator(
            modifier = Modifier.size(56.dp),
            containerColor = MaterialTheme.colorScheme.primaryContainer,
            indicatorColor = MaterialTheme.colorScheme.onPrimaryContainer
        )
        Spacer(Modifier.height(14.dp))
        Text(
            text = message,
            style = MaterialTheme.typography.bodyMedium,
            color = ChipLabel
        )
    }
}

@Composable
fun SegmentedCardItem(
    index: Int,
    count: Int,
    modifier: Modifier = Modifier,
    containerColor: Color = MaterialTheme.colorScheme.surfaceContainer,
    borderColor: Color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
    contentPadding: PaddingValues = PaddingValues(16.dp),
    onClick: (() -> Unit)? = null,
    content: @Composable () -> Unit
) {
    val shape = segmentedItemShape(index = index, count = count)
    Box(
        modifier = modifier
            .fillMaxWidth()
            .clip(shape)
            .background(containerColor)
            .border(1.dp, borderColor, shape)
            .then(if (onClick != null) Modifier.clickable(onClick = onClick) else Modifier)
            .padding(contentPadding)
    ) {
        content()
    }
}

@Composable
fun <T> ExpressiveConnectedToggleRow(
    options: List<T>,
    selected: T,
    labelFor: (T) -> String,
    onSelect: (T) -> Unit,
    modifier: Modifier = Modifier,
    enabled: Boolean = true
) {
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween)
    ) {
        options.forEachIndexed { index, option ->
            val interactionSource = remember { MutableInteractionSource() }
            customItem(
                buttonGroupContent = {
                    val shapes = when {
                        options.size == 1 -> ToggleButtonDefaults.shapes()
                        index == 0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                        index == options.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                        else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
                    }
                    ToggleButton(
                        checked = option == selected,
                        onCheckedChange = { onSelect(option) },
                        enabled = enabled,
                        shapes = shapes,
                        interactionSource = interactionSource,
                        modifier = Modifier
                            .weight(1f)
                            .animateWidth(interactionSource)
                    ) {
                        Text(
                            text = labelFor(option),
                            maxLines = 1,
                            fontWeight = if (option == selected) FontWeight.Bold else FontWeight.Medium
                        )
                    }
                },
                menuContent = {}
            )
        }
    }
}

@Composable
fun ExpressiveActionPair(
    primaryLabel: String,
    onPrimary: () -> Unit,
    secondaryLabel: String,
    onSecondary: () -> Unit,
    modifier: Modifier = Modifier,
    primaryIcon: ImageVector? = null,
    secondaryIcon: ImageVector? = null,
    enabled: Boolean = true
) {
    ButtonGroup(
        overflowIndicator = {},
        modifier = modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(10.dp)
    ) {
        val primaryInteraction = remember { MutableInteractionSource() }
        val secondaryInteraction = remember { MutableInteractionSource() }
        customItem(
            buttonGroupContent = {
                FilledTonalButton(
                    onClick = onPrimary,
                    enabled = enabled,
                    shapes = ButtonDefaults.shapes(),
                    interactionSource = primaryInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(primaryInteraction)
                ) {
                    if (primaryIcon != null) {
                        Icon(primaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(primaryLabel, maxLines = 1)
                }
            },
            menuContent = {}
        )
        customItem(
            buttonGroupContent = {
                OutlinedButton(
                    onClick = onSecondary,
                    enabled = enabled,
                    shapes = ButtonDefaults.shapes(),
                    interactionSource = secondaryInteraction,
                    modifier = Modifier
                        .weight(1f)
                        .animateWidth(secondaryInteraction)
                ) {
                    if (secondaryIcon != null) {
                        Icon(secondaryIcon, contentDescription = null, modifier = Modifier.size(16.dp))
                        Spacer(Modifier.width(6.dp))
                    }
                    Text(secondaryLabel, maxLines = 1)
                }
            },
            menuContent = {}
        )
    }
}
```

- [ ] **Step 3: Compile and run unit tests**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, all unit tests green.

---

### Task 4: App Shell — `MediumFlexibleTopAppBar` and Floating `HorizontalFloatingToolbar` (`HomeScreen.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeScreen.kt`

**Interfaces:**
- Consumes: `MediumFlexibleTopAppBar`, `TopAppBarDefaults.exitUntilCollapsedScrollBehavior`, `HorizontalFloatingToolbar`, `FloatingToolbarDefaults.vibrantFloatingToolbarColors`, `FloatingToolbarDefaults.VibrantFloatingActionButton`, `ExpressiveLoadingState`
- Produces: Edge-to-edge collapsing top bar + floating capsule toolbar shell across `TAB_TELEMETRY`, `TAB_DEVICES`, and `TAB_SETTINGS`

- [ ] **Step 1: Replace the static top/bottom chrome in `HomeScreen.kt` with `MediumFlexibleTopAppBar` + floating `HorizontalFloatingToolbar`**

Update `HomeScreen.kt`:
1. Create `val scrollBehavior = TopAppBarDefaults.exitUntilCollapsedScrollBehavior()` and attach `Modifier.nestedScroll(scrollBehavior.nestedScrollConnection)` to `Scaffold`.
2. In `Scaffold(topBar = ...)`, render `MediumFlexibleTopAppBar`:
   - `title = { Text("IONIQ 5", fontFamily = SpaceGrotesk, fontWeight = FontWeight.Bold) }`
   - `subtitle = { Text("E-GMP 800V · ${telemetrySource.badgeLabel}", style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.onSurfaceVariant) }`
   - `actions` showing the live connection/source `StatusPill` (`padding(end = 12.dp)`).
   - `colors = TopAppBarDefaults.topAppBarColors(containerColor = MaterialTheme.colorScheme.background, scrolledContainerColor = MaterialTheme.colorScheme.surfaceContainer)`
   - `scrollBehavior = scrollBehavior`.
3. Omit `bottomBar` on `Scaffold` and overlay `ExpressiveFloatingNavDock` inside the `Scaffold` content `Box` aligned to `Alignment.BottomCenter` with `Modifier.windowInsetsPadding(WindowInsets.navigationBars).padding(horizontal = 16.dp, vertical = 12.dp)`:
   - Inside `ExpressiveFloatingNavDock`, determine if a contextual FAB applies:
     - On `TAB_TELEMETRY` when `!isConnected && canUseRemote`: FAB triggers `viewModel.syncRemoteStatus(forceWake = false)` (`Icons.Default.Refresh`, `"Sync cached status"`).
     - On `TAB_DEVICES` when `btReady`: FAB triggers `if (isScanning) viewModel.stopScan() else viewModel.startScan()` (`Icons.Default.Stop` when scanning else `Icons.Default.BluetoothSearching`).
     - Otherwise: render `HorizontalFloatingToolbar(expanded = true, colors = FloatingToolbarDefaults.vibrantFloatingToolbarColors()) { ... }` without FAB.
   - Inside the toolbar `RowScope` content, render 3 expressive pill items (`Telemetry` / `Icons.Default.Speed`, `Devices` / `Icons.Default.Bluetooth`, `Settings` / `Icons.Default.Tune`) using spring-animated capsule backgrounds (`MaterialTheme.colorScheme.primary` / `onPrimary` when selected, transparent when unselected, expanding to show icon + label when selected and icon-only or compact label when unselected so it fits every phone width cleanly).
4. In `TelemetryTab`:
   - Replace the `"Connecting to adapter…"` `CircularProgressIndicator` with `ExpressiveLoadingState("Connecting to OBD-II adapter…")`.
   - Upgrade the `"NO ADAPTER CONNECTED"` empty-state action button to `Button(..., shapes = ButtonDefaults.shapes())`.
   - Ensure `DevicesTab` `LazyColumn` has `contentPadding = PaddingValues(top = 8.dp, bottom = 112.dp)` so the floating toolbar never covers the bottom cards.

- [ ] **Step 2: Compile and verify**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, 0 errors.

---

### Task 5: Asymmetric Expressive Hero, Wavy Charging Progress & Segmented Telemetry (`HomeTelemetry.kt`)

**Files:**
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeTelemetry.kt`

**Interfaces:**
- Consumes: `LinearWavyProgressIndicator`, `ExpressiveShapeBadge`, `ExpressiveBadgeShape`, `ExpressiveLoadingState`, `SegmentedCardItem`, `SocRing`, `ButtonDefaults.shapes()`
- Produces: Redesigned M3 Expressive `TelemetryDashboard` and `ConnectionBanner`

- [ ] **Step 1: Upgrade `ConnectionBanner` and `TelemetryDashboard` empty/loading states in `HomeTelemetry.kt`**

1. In `ConnectionBanner`:
   - Replace `LinearProgressIndicator` during `isReconnecting` with indeterminate `LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth(), color = ChipWarn, trackColor = MaterialTheme.colorScheme.outlineVariant)`.
   - Add `shapes = ButtonDefaults.shapes()` to Disconnect / Reconnect buttons.
2. In `TelemetryDashboard`:
   - Set `LazyColumn` `contentPadding = PaddingValues(top = 4.dp, bottom = 112.dp)` and `verticalArrangement = Arrangement.spacedBy(14.dp)`.
   - Replace both `"Waiting for first reading…"` `CircularProgressIndicator` blocks with `ExpressiveLoadingState("Waiting for first vehicle reading…", modifier = Modifier.fillMaxWidth().padding(vertical = 48.dp))`.

- [ ] **Step 2: Build `ExpressiveHeroCard` and group multi-row telemetry clusters with `SegmentedCardItem`**

1. Create `@Composable private fun ExpressiveHeroCard(telemetry: VehicleTelemetry, source: TelemetrySource)` inside `HomeTelemetry.kt` and render it as the Hero item in `TelemetryDashboard`:
   - Outer `IoniqCard` with `cornerSize = 32.dp`, `containerColor` set to `MaterialTheme.colorScheme.surfaceContainerHigh` (or blended with `MaterialTheme.colorScheme.primaryContainer.copy(alpha = 0.32f)` when actively charging), `borderColor = socColor(telemetry.soc).copy(alpha = 0.45f)`, `contentPadding = PaddingValues(22.dp)`.
   - Top asymmetric `Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.SpaceBetween)`:
     - **Left column (`Modifier.weight(1f)`):**
       - Charging `StatusPill` (`chargingChip(telemetry.chargingState)`).
       - Oversized SOC readout: `Text("${telemetry.soc?.toInt() ?: "—"}%", style = MaterialTheme.typography.displayLarge, color = socColor(telemetry.soc))`.
       - Range + power subtitle row: prominent pill/text showing `${telemetry.clusterRange?.let { "$it km range" } ?: "Range —"}` plus, when `telemetry.chargePower != null && (telemetry.chargePower != 0f)`, ` · ${"%.1f kW".format(telemetry.chargePower)}`.
     - **Right column:**
       - `SocRing(soc = telemetry.soc, ringColor = socColor(telemetry.soc), size = 126, showCenterLabel = false, centerContent = { ... })` containing an `ExpressiveShapeBadge` (`ExpressiveBadgeShape.SOFT_BURST` when charging, `COOKIE_9` when `telemetry.vcuReady == true`, `SUNNY` otherwise; `size = 54.dp`).
   - Bottom progress strip (`Spacer(Modifier.height(18.dp))`):
     - `val socProgress = ((telemetry.soc ?: 0f) / 100f).coerceIn(0f, 1f)`
     - If `telemetry.chargingState == ChargingState.CHARGING_AC || telemetry.chargingState == ChargingState.CHARGING_DC`:
       Render `LinearWavyProgressIndicator(progress = { socProgress }, modifier = Modifier.fillMaxWidth(), color = ChipGood, trackColor = MaterialTheme.colorScheme.surfaceContainerHighest)` plus remaining minutes caption if `telemetry.chargeTimeRemainingMin != null`.
     - Else:
       Render `EnergyRow(label = "Pack Charge", value = telemetry.remainingEnergyKwh?.let { "%.1f kWh".format(it) } ?: "Updated ${SimpleDateFormat("HH:mm:ss", Locale.getDefault()).format(Date(telemetry.timestamp))}", tint = socColor(telemetry.soc), fraction = socProgress)`.
2. Convert multi-part cards in `TelemetryDashboard` (such as Battery Health & Capacity + Power Limits, or Charging Session + Lifetime Totals when both are present) to clean `Column(verticalArrangement = Arrangement.spacedBy(3.dp))` stacks of `SegmentedCardItem(index = ..., count = ...)` so the dashboard showcases Android 16 / M3 Expressive segmented card grouping while keeping all telemetry metrics intact.

- [ ] **Step 3: Compile and run unit tests**

Run: `JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug`
Expected: `BUILD SUCCESSFUL`, all unit tests green.

---

### Task 6: Expressive `ButtonGroup` Controls, Devices & Settings + Full Release Verification

**Files:**
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeBluetooth.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeOnboarding.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/HomeSettingsOverlay.kt`
- Modify: `app/src/main/kotlin/com/ioniq/ui/screens/BluelinkSettingsSection.kt`

**Interfaces:**
- Consumes: `ExpressiveActionPair`, `ExpressiveConnectedToggleRow`, `SegmentedCardItem`, `ExpressiveShapeBadge`, `LinearWavyProgressIndicator`, `ButtonDefaults.shapes()`
- Produces: Complete M3 Expressive UI across Remote Controls, Bluetooth Devices, Onboarding, and Settings

- [ ] **Step 1: Upgrade `RemoteControlsCard.kt` to `ExpressiveActionPair` and `ButtonDefaults.shapes()`**

In `app/src/main/kotlin/com/ioniq/ui/screens/RemoteControlsCard.kt`:
1. In `TelemetrySourceBanner`: add `ExpressiveShapeBadge` (`SUNNY` for cloud/HA, `COOKIE_9` for live OBD) leading the source title, and keep 1-tap cached sync + `"Connect OBD"` chip.
2. In `RemoteControlsCard` (preserving `unlocked = false` default, 60s auto-relock `LaunchedEffect`, and 15-min `WakeCooldownGuard` untouched):
   - Replace the `Lock` / `Unlock` button pair with `ExpressiveActionPair(primaryLabel = "Lock", onPrimary = { onCommand(RemoteCommand.Lock) }, secondaryLabel = "Unlock", onSecondary = { onCommand(RemoteCommand.Unlock) }, primaryIcon = Icons.Default.Lock, secondaryIcon = Icons.Default.LockOpen, enabled = controlsEnabled, modifier = Modifier.weight(1f))`.
   - Replace the `Start Climate` / `Stop Climate` button pair with `ExpressiveActionPair(primaryLabel = "Start Climate", onPrimary = { onCommand(RemoteCommand.StartClimate(targetTempC, defrost)) }, secondaryLabel = "Stop Climate", onSecondary = { onCommand(RemoteCommand.StopClimate) }, enabled = controlsEnabled)`.
   - Replace the `Start Charge` / `Stop Charge` button pair with `ExpressiveActionPair(primaryLabel = "Start Charge", onPrimary = { onCommand(RemoteCommand.StartCharge) }, secondaryLabel = "Stop Charge", onSecondary = { onCommand(RemoteCommand.StopCharge) }, enabled = controlsEnabled)`.
   - Update the `"Wake Car & Force Refresh"` `OutlinedButton` to use `shapes = ButtonDefaults.shapes()` (remove fixed `shape = RoundedCornerShape(14.dp)` so it morphs on press).

- [ ] **Step 2: Upgrade `HomeBluetooth.kt` and `HomeOnboarding.kt` to segmented rows, expressive badges, and wavy scan progress**

1. In `HomeBluetooth.kt`:
   - Switch primary/secondary `Button` and `OutlinedButton` calls from fixed `shape = RoundedCornerShape(...)` to `shapes = ButtonDefaults.shapes()`.
   - When `isScanning == true`, show an indeterminate `LinearWavyProgressIndicator(modifier = Modifier.fillMaxWidth(), color = MaterialTheme.colorScheme.primary)` under the scan header/radar.
   - Render paired adapters (`PairedDevicesSection`) and discovered BLE adapters as `Column(verticalArrangement = Arrangement.spacedBy(3.dp))` stacks of `SegmentedCardItem(index = idx, count = list.size, onClick = ...)` with an `ExpressiveShapeBadge(icon = Icons.Default.Bluetooth, tint = ChipAccent, badgeShape = ExpressiveBadgeShape.COOKIE_9, size = 40.dp)`.
2. In `HomeOnboarding.kt`:
   - Render the 5 onboarding steps inside `GettingStartedCard` as a 5-item `Column(verticalArrangement = Arrangement.spacedBy(3.dp))` of `SegmentedCardItem(index = step - 1, count = 5, containerColor = MaterialTheme.colorScheme.surfaceContainer, contentPadding = PaddingValues(14.dp))`.

- [ ] **Step 3: Upgrade `HomeSettingsOverlay.kt` and `BluelinkSettingsSection.kt` to `ExpressiveConnectedToggleRow` and floating-dock clearance**

1. In `HomeSettingsOverlay.kt`:
   - Fix `haPrefixInput` state sync: `val savedHaPrefix by viewModel.haEntityPrefix.collectAsState()` and `var haPrefixInput by remember(savedHaPrefix) { mutableStateOf(savedHaPrefix) }`.
   - Set `LazyColumn` `contentPadding = PaddingValues(top = 16.dp, bottom = 112.dp)` so the floating toolbar never overlaps the bottom diagnostics/Bluelink buttons.
   - In the **Appearance** card, replace the 3 `FilterChip` / pill buttons for `ThemeMode` (`System`, `Dark`, `Light`) with:
     ```kotlin
     ExpressiveConnectedToggleRow(
         options = ThemeMode.entries,
         selected = themeMode,
         labelFor = { mode ->
             when (mode) {
                 ThemeMode.SYSTEM -> "System"
                 ThemeMode.DARK -> "Dark"
                 ThemeMode.LIGHT -> "Light"
             }
         },
         onSelect = { viewModel.setThemeMode(it) }
     )
     ```
   - Switch Settings `Button` and `OutlinedButton` calls to `shapes = ButtonDefaults.shapes()`.
2. In `BluelinkSettingsSection.kt`:
   - Replace the 3 `FilterChip` region buttons with:
     ```kotlin
     ExpressiveConnectedToggleRow(
         options = BluelinkRegion.entries,
         selected = region,
         labelFor = { it.displayName },
         onSelect = { region = it }
     )
     ```
   - Switch `Button`, `FilledTonalButton`, and `OutlinedButton` calls to `shapes = ButtonDefaults.shapes()`, and use `cornerSize = 28.dp` on the outer `IoniqCard`.

- [ ] **Step 4: Full Verification — All Unit Tests, Debug APK, and R8 Release APK**

Run:
```bash
JAVA_HOME=$HOME/dev-tools/jdk-17.0.12 ./gradlew :app:testDebugUnitTest :app:assembleDebug :app:assembleRelease --rerun-tasks && python3 -c '
import glob, xml.etree.ElementTree as ET
total = fails = errs = suites = 0
for p in sorted(glob.glob("app/build/test-results/testDebugUnitTest/TEST-*.xml")):
    r = ET.parse(p).getroot()
    t, f, e = int(r.attrib["tests"]), int(r.attrib["failures"]), int(r.attrib["errors"])
    name = r.attrib["name"]
    suites += 1; total += t; fails += f; errs += e
    print(f"{name}: tests={t} failures={f} errors={e}")
print(f"SUITES={suites} TOTAL={total} FAILURES={fails} ERRORS={errs}")
assert fails == 0 and errs == 0 and total >= 59
'
```
Expected: `BUILD SUCCESSFUL`, all 22 unit test suites (`59/59` tests, `failures=0`, `errors=0`) passing, and both `app-debug.apk` and R8-minified `app-release-unsigned.apk` assembled cleanly.
