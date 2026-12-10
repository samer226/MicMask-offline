import java.util.Properties
import java.io.FileInputStream

// Audio injection diagnostic package: separate package name, does not affect the release build, not built by CI (build.yml only runs :app:assembleRelease).
// Batch-tests the various combinations of AudioPolicy injection tracks inside the Shizuku shell process and produces a shareable report.
plugins {
    id("com.android.application")
}

android {
    namespace = "com.taocrypt.micmask.audiodiag"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.taocrypt.micmask.audiodiag"
        minSdk = 29
        targetSdk = 34
        versionCode = 2
        versionName = "audiodiag-2"
    }
    val signingProps = (project.findProperty("signingProps") as String?)?.let { path ->
        Properties().apply { FileInputStream(path).use { load(it) } }
    }
    signingConfigs {
        if (signingProps != null) create("taocrypt") {
            storeFile = file(signingProps.getProperty("storeFile"))
            storePassword = signingProps.getProperty("storePassword")
            keyAlias = signingProps.getProperty("keyAlias")
            keyPassword = signingProps.getProperty("keyPassword")
            storeType = "pkcs12"
        }
    }
    buildTypes {
        if (signingProps != null) {
            getByName("debug") { signingConfig = signingConfigs.getByName("taocrypt") }
            getByName("release") { signingConfig = signingConfigs.getByName("taocrypt") }
        }
        // Heavy use of reflection on hidden APIs, no obfuscation
        getByName("release") { isMinifyEnabled = false }
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
