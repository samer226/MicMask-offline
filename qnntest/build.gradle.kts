import java.util.Properties
import java.io.FileInputStream

// QNN (Snapdragon NPU/GPU) feasibility test package: separate package name, does not affect the release build.
// Runs the CPU / QNN-GPU / QNN-HTP (NPU) tiers in both the app process and the Shizuku shell process, measuring load time and per-step time.
plugins {
    id("com.android.application")
}

// qnntest-4: default ORT 1.22.0 (same as qnntest-3); -PqnntestOrt=1.29.0 builds a comparison package (the version mobile-rvc uses)
val qnntestOrt = (project.findProperty("qnntestOrt") as String?) ?: "1.29.0"
// qnntest-6: libQnn*.so is not bundled by default (imported/downloaded on demand); -PqnntestBundled=true restores bundling
// qnntest-7: -PqnntestWebgpu=true switches to the generic onnxruntime-android 1.32.0 (with the WebGPU EP, without QNN)
val qnntestWebgpu = (project.findProperty("qnntestWebgpu") as String?) == "true"
val qnntestBundled = (project.findProperty("qnntestBundled") as String?) == "true"

android {
    namespace = "com.taocrypt.micmask.qnntest"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.taocrypt.micmask.qnntest"
        minSdk = 26
        targetSdk = 34
        versionCode = 10
        versionName = "qnntest-8" + (if (qnntestWebgpu) "-webgpu" else "") + (if (qnntestOrt != "1.29.0") "-ort$qnntestOrt" else "") + (if (qnntestBundled) "-bundled" else "")
        ndk { abiFilters += listOf("arm64-v8a") }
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
    }
    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
    packaging {
        // The QNN skel libraries must exist as separate files (the DSP side loads them by path), so they must be extracted into the lib directory
        jniLibs { useLegacyPackaging = true; if (!qnntestBundled) excludes += "**/libQnn*.so" }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
}

dependencies {
    if (qnntestWebgpu) implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    else implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:$qnntestOrt")
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
