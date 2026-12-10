// Beacon client SDK (MIT, see LICENSE), copied from Taocrypt/beacon sdk/android/beacon (synced to 7c4deba + event coalescing / 5-minute reporting).
// Adjusted to MicMask's AGP 9 (built-in Kotlin) / compileSdk, publishing config removed.
// Changes in this copy (Beacon.kt only): essential-analytics switch setEssentialEnabled (with only essential analytics, device model / OS version are not sent),
// trackSync (writes synchronously to the local queue on crash), notice "don't remind again" markNoticeMuted, feedback errors carrying the HTTP status code.
plugins {
    id("com.android.library")
}

android {
    namespace = "com.taocrypt.beacon"
    compileSdk = 37
    defaultConfig {
        minSdk = 21
        consumerProguardFiles("consumer-rules.pro")
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}

// Zero third-party dependencies: uses only Android's built-in HttpURLConnection, org.json, SharedPreferences
dependencies {}
