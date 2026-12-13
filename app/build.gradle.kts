plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
    id("com.google.devtools.ksp")
}

ksp {
    arg("room.schemaLocation", "$projectDir/schemas")
}

android {
    namespace = "com.ioniq"
    compileSdk = 37
    compileSdkMinor = 1

    // Load support config from local.properties (gitignored — not in source control)
    val localPropsFile = rootProject.file("local.properties")
    val supportEmail = if (localPropsFile.exists()) {
        localPropsFile.readText()
            .lines()
            .map { it.trim() }
            .find { it.startsWith("supportEmail=") }
            ?.substringAfter("=")?.trim()
            ?: ""
    } else ""

    defaultConfig {
        applicationId = "com.ioniq.android"
        minSdk = 26
        targetSdk = 34
        versionCode = 24
        versionName = "1.0.0-beta.24"

        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"

        // Support email destination — read from local.properties at build time.
        // Falls back to empty string if not configured.
        buildConfigField("String", "SUPPORT_EMAIL", "\"${supportEmail.ifBlank { "" }}\"")
    }

    buildTypes {
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(getDefaultProguardFile("proguard-android-optimize.txt"), "proguard-rules.pro")
        }
        debug {
            isDebuggable = true
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
        }
    }
}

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

    // Android Auto (Android for Cars App Library — visual IOT telemetry templates)
    implementation("androidx.car.app:app:1.7.0")
    implementation("androidx.car.app:app-projected:1.7.0")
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
    testImplementation("androidx.car.app:app-testing:1.7.0")
    androidTestImplementation("androidx.test.ext:junit:1.3.0")
    androidTestImplementation("androidx.test.espresso:espresso-core:3.6.1")
    androidTestImplementation(composeBom)
    androidTestImplementation("androidx.compose.ui:ui-test-junit4")
}
