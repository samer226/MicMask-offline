import java.util.Properties
import java.io.FileInputStream

// MicMask's speed test app perftest (formerly qnntest, renamed on 2026-12-12; folder testapps/perftest, module :perftest, package com.taocrypt.micmask.perftest): a package of its own, doesn't touch the real app.
// Began as a feasibility test of QNN (Snapdragon NPU/GPU); qnntest-N in the comments below are past test rounds, the -P parameters are now called perftest*.
// Runs CPU / QNN-GPU / QNN-HTP (NPU) in the app process and in the Shizuku shell process and measures loading and the time per step.
plugins {
    id("com.android.application")
}

// qnntest-4: ORT 1.22.0 by default (as in qnntest-3); -PperftestOrt=1.29.0 builds a package for comparison (the version mobile-rvc uses)
val perftestOrt = (project.findProperty("perftestOrt") as String?) ?: "1.29.0"
// qnntest-6: libQnn*.so not packed by default (imported/downloaded when needed); -PperftestBundled=true packs them again
// qnntest-7: -PperftestWebgpu=true uses the general onnxruntime-android 1.32.0 (with the WebGPU EP, without QNN)
val perftestWebgpu = (project.findProperty("perftestWebgpu") as String?) == "true"
val perftestBundled = (project.findProperty("perftestBundled") as String?) == "true"
// qnntest-9: -PperftestLitert=true adds LiteRT CompiledModel + MediaTek NeuroPilot (Dimensity NPU), with the general onnxruntime-android 1.32.0 as ORT (as in 7c)
//   Includes litert-npu-runtime-mediatek from Google Maven (libLiteRtCompilerPlugin_MediaTek / libLiteRtDispatch_MediaTek):
//   the license to redistribute it isn't confirmed, so such packages are only for private tests and not attached to public releases
val perftestLitert = (project.findProperty("perftestLitert") as String?) == "true"
val litertVersion = "2.4.2"
// perftest-1.3 (versionCode 4): the screen keeps responding when a test hangs + the last log can be exported; 1.2 (vc3): Stop + a time limit for each check of 12; 1.1 (vc2): status bar + notice when finished. Version numbers start again at perftest-1.0 (= the old qnntest-9c-litert / versionCode 13); name of the CI artifact MicMask-perftest-<perftestVersion>
val perftestVersion = "1.3"

android {
    namespace = "com.taocrypt.micmask.perftest"
    compileSdk = 37
    defaultConfig {
        applicationId = "com.taocrypt.micmask.perftest"
        minSdk = 26
        targetSdk = 34
        versionCode = 4
        versionName = "perftest-$perftestVersion" + (if (perftestLitert) "" else "-nolitert") + (if (perftestWebgpu) "-webgpu" else "") + (if (perftestOrt != "1.29.0") "-ort$perftestOrt" else "") + (if (perftestBundled) "-bundled" else "")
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
        // QNN's skel libraries have to exist as separate files (the DSP loads them by path), so they must be unpacked to the lib folder
        jniLibs { useLegacyPackaging = true; if (!perftestBundled) excludes += "**/libQnn*.so" }
    }
    lint { checkReleaseBuilds = false; abortOnError = false }
    // qnntest-9's LiteRT code is compiled only in builds with LiteRT; the default build uses the empty version in src/nolitert
    sourceSets["main"].kotlin.srcDir(if (perftestLitert) "src/litert/kotlin" else "src/nolitert/kotlin")
}

dependencies {
    if (perftestWebgpu || perftestLitert) implementation("com.microsoft.onnxruntime:onnxruntime-android:1.32.0")
    else implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:$perftestOrt")
    if (perftestLitert) {
        implementation("com.google.ai.edge.litert:litert:$litertVersion")
        implementation("com.google.ai.edge.litert:litert-npu-runtime-mediatek:$litertVersion")
    }
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")
}
