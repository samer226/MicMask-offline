import java.util.Properties
import java.io.FileInputStream

plugins {
    id("com.android.application")
    id("org.jetbrains.kotlin.plugin.compose")
}

android {
    namespace = "com.taocrypt.micmask"
    compileSdk = 37

    defaultConfig {
        applicationId = "com.taocrypt.micmask"
        minSdk = 26
        targetSdk = 34
        versionCode = 211
        versionName = "3.0.0"
        // Beacon backend (announcements / anonymous stats / feedback): always empty in this offline build → SDK stays off,
        // even if CI provides secrets
        buildConfigField("String", "BEACON_URL", "\"\"")
        buildConfigField("String", "BEACON_APP_ID", "\"\"")
        buildConfigField("String", "BEACON_KEY", "\"\"")
        // Compared with the injection process, so that an older one still running after an update is restarted (local builds carry their build time)
        fun env(k: String) = (System.getenv(k) ?: "").replace("\\", "").replace("\"", "")
        buildConfigField("String", "BUILD_STAMP", "\"${env("GITHUB_SHA").take(12).ifEmpty { "local" + System.currentTimeMillis() / 1000 }}-${env("GITHUB_RUN_ID")}\"")
        ndk {
            // Produce arm64-v8a only (ONNX Runtime and the native vocoder libmicmask_vocoder.so)
            abiFilters += listOf("arm64-v8a")
        }
        externalNativeBuild {
            cmake {
                // libc++ is statically linked into libmicmask_vocoder.so, libc++_shared.so is not bundled separately
                arguments += listOf("-DANDROID_STL=c++_static")
            }
        }
    }

    // Native NEON fp16 vocoder (app/src/main/cpp, kernels ported from nasuiyile/mobile-rvc, MIT)
    ndkVersion = "28.2.13676358"
    externalNativeBuild {
        cmake {
            path = file("src/main/cpp/CMakeLists.txt")
        }
    }

    // Signing: reads -PsigningProps=xxx.properties (storeFile/storePassword/keyAlias/keyPassword)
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

    lint {
        // CI releases are not interrupted by lint
        checkReleaseBuilds = false
        abortOnError = false
        // round5: with -PlintNewApiOnly=true only NewApi is checked (for the CI report: minSdk 26, finds calls of API 28+ on the startup path)
        if (project.hasProperty("lintNewApiOnly")) { checkOnly += "NewApi"; xmlReport = true; textReport = true }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }


    buildFeatures {
        compose = true
        // The debug path (AUTORUN automatic run) depends on BuildConfig.DEBUG
        buildConfig = true
    }

    packaging {
        resources {
            excludes += "/META-INF/{AL2.0,LGPL2.1}"
            excludes += "/META-INF/DEPENDENCIES"
        }
        jniLibs {
            // The full package is already very large, so native libs stay compressed (unpacked into the lib directory, loading is unaffected)
            useLegacyPackaging = true
        }
    }

    // Full package: bundle model_assets/{models,tts} into the APK so the app imports them automatically on first launch after install.
    // -PbundleModels=true   → full package (about 950 MB, one-click for the lazy)
    // no argument           → lite package (about 63 MB, for development and debugging; push models yourself with adb)
    val bundleModels = (project.findProperty("bundleModels") as String?)?.toBoolean() ?: false
    androidResources {
        // Models are already-compressed binaries; compressing again just wastes time and also stops openFd() from getting the length
        noCompress += listOf("onnx", "bin", "data", "refbin")
    }
    if (bundleModels) {
        sourceSets["main"].assets.srcDir("${rootProject.projectDir}/model_assets")
    }
}

dependencies {
    implementation(project(":core"))
    // Speech mode: sherpa-onnx 1.13.8 Kotlin API (Apache-2.0), vendored by tools/sherpa_vendor.py together with its JNI library
    // Stay on 1.x: from 2.0.0 espeak-ng is gone, so Piper voices and Kokoro voices without a lexicon file make no sound
    implementation(files("libs/sherpa-onnx-1.13.8-classes.jar"))

    implementation(platform("androidx.compose:compose-bom:2026.03.01"))
    implementation("androidx.core:core-ktx:1.16.0")
    implementation("androidx.core:core-splashscreen:1.0.1")
    implementation("androidx.activity:activity-compose:1.12.4")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.9.4")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.9.4")

    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.ui:ui-graphics")
    implementation("androidx.compose.ui:ui-tooling-preview")
    implementation("androidx.compose.material3:material3")
    implementation("top.yukonga.miuix.kmp:miuix-ui:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-icons:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-blur:0.9.4")
    implementation("top.yukonga.miuix.kmp:miuix-preference:0.9.4")
    // Background blur of the glass bars and menus (Apache-2.0); needs Android 12, older versions get a half transparent colour
    implementation("dev.chrisbanes.haze:haze:1.7.3")
    // The recording / synthesis pages need icons such as Mic, Stop, GraphicEq that are not in icons-core
    implementation("androidx.compose.material:material-icons-extended")

    // Shizuku: run the "microphone injection" service with shell identity (AudioPolicy MIX_ROLE_INJECTOR)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // ONNX Runtime Android (the version with the QNN EP, arm64-v8a only).
    // The Qualcomm QNN runtime (com.qualcomm.qti:qnn-runtime) is not distributed with the app: its license does not allow separate distribution and conflicts with GPL combined distribution;
    // when the user needs the NPU, they import the official AAR themselves (QnnPack.installFromAar).
    implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0") { exclude(group = "com.qualcomm.qti") }

    // Software echo cancellation (WebRTC AEC3, optional feature, off by default): Kotlin/JNI binding, pinned to a non-rolling version.
    // Note that the coordinate cn.enaium.webrtc:webrtc-aec3-kmp written in the README does not exist; the AAR carries .so for 4 ABIs, the abiFilters above keep only arm64-v8a,
    // the published .so carries debug sections (about 12 MB), and with the NDK installed in CI the AGP strip brings it down to about 1.5 MB. See NOTICE.md for the license
    implementation("cn.enaium.webrtc.aec3:webrtc-aec3-kmp-android:1.0.3")

    // Dimensity NPU: LiteRT CompiledModel + MediaTek's runtime from Google Maven (Apache-2.0; NeuronAdapter is the phone's own). flatbuffers-java writes the .tflite on the phone
    // Without the libraries that only its model downloader needs (Play asset delivery, Play services, WorkManager): this app never goes online
    implementation("com.google.ai.edge.litert:litert:2.4.2") {
        exclude(group = "com.google.android.play"); exclude(group = "com.google.guava")
        exclude(group = "androidx.lifecycle"); exclude(module = "kotlinx-coroutines-guava")
    }
    implementation("com.google.ai.edge.litert:litert-npu-runtime-mediatek:2.4.2")
    implementation("com.google.flatbuffers:flatbuffers-java:24.3.25")

    // Voiceprint focus (Alkove Focus, optional feature, off by default, Apache-2.0): pinned to 0.5.0. The AAR carries two .so for arm64-v8a / x86_64, abiFilters keep only arm64-v8a.
    // The model (.alk) is not bundled; the user imports it (sizes pinned in AlkoveStore.MODELS, update them when upgrading the SDK). See NOTICE.md for the license
    implementation("ai.alkove:alkove:0.5.0")


    testImplementation("junit:junit:4.13.2")
    debugImplementation("androidx.compose.ui:ui-tooling")
}

// User manual: at build time docs/manual.md is copied to the generated assets/manual.md (only one source file, so the in-app copy always matches the repo)
abstract class CopyManual : DefaultTask() {
    @get:InputFile abstract val src: RegularFileProperty
    @get:InputFile abstract val srcEn: RegularFileProperty
    @get:OutputDirectory abstract val outDir: DirectoryProperty
    @TaskAction fun run() {
        val d = outDir.get().asFile
        d.mkdirs()
        src.get().asFile.copyTo(File(d, "manual.md"), overwrite = true)
        srcEn.get().asFile.copyTo(File(d, "manual.en.md"), overwrite = true)
    }
}
val copyManual = tasks.register<CopyManual>("copyManual") {
    src.set(rootProject.layout.projectDirectory.file("docs/manual.md"))
    srcEn.set(rootProject.layout.projectDirectory.file("docs/manual.en.md"))
}
androidComponents {
    onVariants { v -> v.sources.assets?.addGeneratedSourceDirectory(copyManual, CopyManual::outDir) }
}

kotlin {
    compilerOptions { jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17) }
}
