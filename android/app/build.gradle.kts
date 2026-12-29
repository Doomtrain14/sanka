import java.net.URI

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.android")
    id("org.jetbrains.kotlin.plugin.compose")
    id("org.jetbrains.kotlin.plugin.serialization")
}

// Apply Google Services only when google-services.json is provided (zero-secret builds work out of the box)
if (file("google-services.json").exists()) {
    apply(plugin = "com.google.gms.google-services")
}

fun readRootVersion(): Triple<Int, Int, Int> {
    val versionFile = rootProject.file("../VERSION")
    val raw = if (versionFile.exists()) versionFile.readText().trim() else "0.1.0"
    val parts = raw.split(".")
    val major = parts.getOrNull(0)?.toIntOrNull() ?: 0
    val minor = parts.getOrNull(1)?.toIntOrNull() ?: 1
    val build = parts.getOrNull(2)?.toIntOrNull() ?: 0
    return Triple(major, minor, build)
}

val (vMajor, vMinor, vBuild) = readRootVersion()
val appVersionName = "$vMajor.$vMinor.$vBuild"
val appVersionCode = (vMajor * 1_000_000) + (vMinor * 1_000) + vBuild

android {
    namespace = "com.sanka.app"
    compileSdk = 35

    defaultConfig {
        applicationId = "com.sanka.app"
        minSdk = 28
        targetSdk = 35
        versionCode = appVersionCode
        versionName = appVersionName
        val cloudUrl = (project.findProperty("SANKA_CLOUD_URL") as? String)
            ?: System.getenv("SANKA_CLOUD_URL")
            ?: "https://api.sanka.app"
        val allowSelfHosted = ((project.findProperty("SANKA_ALLOW_SELF_HOSTED") as? String)
            ?: System.getenv("SANKA_ALLOW_SELF_HOSTED")
            ?: "false").equals("true", ignoreCase = true)
        val cloudHost = runCatching { URI(cloudUrl).host }.getOrNull()?.takeIf { it.isNotBlank() } ?: "api.sanka.app"
        buildConfigField("String", "SANKA_CLOUD_URL", "\"$cloudUrl\"")
        buildConfigField("Boolean", "ALLOW_SELF_HOSTED", allowSelfHosted.toString())
        manifestPlaceholders["sankaCloudHost"] = cloudHost
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        vectorDrawables {
            useSupportLibrary = true
        }
        ndk {
            abiFilters += listOf("arm64-v8a", "armeabi-v7a")
        }
    }

    val keystorePath = System.getenv("ANDROID_KEYSTORE_PATH")
    val keystorePassword = System.getenv("ANDROID_KEYSTORE_PASSWORD")
    val keyAlias = System.getenv("ANDROID_KEY_ALIAS")
    val keyPassword = System.getenv("ANDROID_KEY_PASSWORD")
    val hasReleaseSigning = !keystorePath.isNullOrBlank() &&
        !keystorePassword.isNullOrBlank() &&
        !keyAlias.isNullOrBlank() &&
        !keyPassword.isNullOrBlank() &&
        file(keystorePath).exists()

    signingConfigs {
        if (hasReleaseSigning) {
            create("release") {
                storeFile = file(keystorePath!!)
                storePassword = keystorePassword
                this.keyAlias = keyAlias
                this.keyPassword = keyPassword
                enableV1Signing = true
                enableV2Signing = true
            }
        }
    }

    buildTypes {
        debug {
            applicationIdSuffix = ".debug"
            versionNameSuffix = "-debug"
        }
        release {
            isMinifyEnabled = true
            isShrinkResources = true
            proguardFiles(
                getDefaultProguardFile("proguard-android-optimize.txt"),
                "proguard-rules.pro"
            )
            if (hasReleaseSigning) {
                signingConfig = signingConfigs.getByName("release")
            }
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    kotlinOptions {
        jvmTarget = "17"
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
    val composeBom = platform("androidx.compose:compose-bom:2024.12.01")
    implementation(composeBom)
    androidTestImplementation(composeBom)

    implementation("androidx.core:core-ktx:1.15.0")
    implementation("androidx.lifecycle:lifecycle-runtime-ktx:2.8.7")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.8.7")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.8.7")
    implementation("androidx.activity:activity-compose:1.9.3")

    // Compose UI, Material 3 & Tablet Adaptive WindowSizeClass
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.animation:animation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.compose.material3:material3-window-size-class")
    implementation("androidx.compose.material:material-icons-extended")
    implementation("androidx.navigation:navigation-compose:2.8.5")

    // MapLibre Native (OpenFreeMap / OpenStreetMap vector maps)
    implementation("org.maplibre.gl:android-sdk:11.6.1")
    // Backdrop blur ("glass") for floating chrome over the map and lists
    implementation("dev.chrisbanes.haze:haze:1.1.1")

    // Networking & Serialization
    implementation("com.squareup.okhttp3:okhttp:4.12.0")
    implementation("com.squareup.retrofit2:retrofit:2.11.0")
    implementation("com.squareup.retrofit2:converter-kotlinx-serialization:2.11.0")
    implementation("org.jetbrains.kotlinx:kotlinx-serialization-json:1.7.3")
    implementation("org.jetbrains.kotlinx:kotlinx-coroutines-android:1.9.0")

    // Native Background Location & Hardware Activity Recognition
    implementation("com.google.android.gms:play-services-location:21.3.0")

    // QR Code generation for Admin invite links & private group join codes
    implementation("com.google.zxing:core:3.5.3")

    // In-app QR scanning to join groups (Google code scanner UI; no camera permission needed)
    implementation("com.google.android.gms:play-services-code-scanner:16.1.0")

    // Sign in with Google via Jetpack Credential Manager
    implementation("androidx.credentials:credentials:1.3.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.3.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Google Play Billing for Sanka Plus & Sanka Pro subscriptions
    implementation("com.android.billingclient:billing-ktx:7.1.1")

    // Unit testing
    testImplementation("junit:junit:4.13.2")
    testImplementation("org.jetbrains.kotlinx:kotlinx-coroutines-test:1.9.0")
    debugImplementation("androidx.compose.ui:ui-tooling")
}
