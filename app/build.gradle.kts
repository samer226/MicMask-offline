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
        versionCode = 197
        versionName = "2.1.4-alpha.5"
        // Beacon backend (announcements / anonymous stats / feedback): always empty in this offline build → SDK stays off,
        // even if CI provides secrets
        buildConfigField("String", "BEACON_URL", "\"\"")
        buildConfigField("String", "BEACON_APP_ID", "\"\"")
        buildConfigField("String", "BEACON_KEY", "\"\"")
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
    // Remote connection (Tailscale, experimental, round 5): the plugin's Kotlin loader + the adapter layer to the Link protocol (plugins/tailscale/kotlin, sharing the same source with the PC version);
    // the plugin library itself (.so) is downloaded online and not packaged into the APK
    // AGP built-in Kotlin does not compile .kt in java source directories: it must be added to the kotlin source directory (in round 5 the files were only copied into app/src in the bt copy to compile, and CI exposed it)
    sourceSets["main"].kotlin.srcDir("${rootProject.projectDir}/plugins/tailscale/kotlin")
}

dependencies {
    implementation(project(":core"))
    implementation(project(":beacon"))
    // Speech mode: sherpa-onnx 2.0.4 Kotlin API (Apache-2.0), vendored by tools/sherpa_vendor.py together with its JNI library
    implementation(files("libs/sherpa-onnx-2.0.4-classes.jar"))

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
    // The recording / synthesis pages need icons such as Mic, Stop, GraphicEq that are not in icons-core
    implementation("androidx.compose.material:material-icons-extended")

    // Shizuku: run the "microphone injection" service with shell identity (AudioPolicy MIX_ROLE_INJECTOR)
    implementation("dev.rikka.shizuku:api:13.1.5")
    implementation("dev.rikka.shizuku:provider:13.1.5")

    // ONNX Runtime Android (the version with the QNN EP, arm64-v8a only).
    // The Qualcomm QNN runtime (com.qualcomm.qti:qnn-runtime) is not distributed with the app: its license does not allow separate distribution and conflicts with GPL combined distribution;
    // when the user needs the NPU, it is downloaded on demand from the official Maven repository after they accept the license in the app (QnnPack.kt).
    implementation("com.microsoft.onnxruntime:onnxruntime-android-qnn:1.29.0") { exclude(group = "com.qualcomm.qti") }

    // Software echo cancellation (WebRTC AEC3, optional feature, off by default): Kotlin/JNI binding, pinned to a non-rolling version.
    // Note that the coordinate cn.enaium.webrtc:webrtc-aec3-kmp written in the README does not exist; the AAR carries .so for 4 ABIs, the abiFilters above keep only arm64-v8a,
    // the published .so carries debug sections (about 12 MB), and with the NDK installed in CI the AGP strip brings it down to about 1.5 MB. See NOTICE.md for the license
    implementation("cn.enaium.webrtc.aec3:webrtc-aec3-kmp-android:1.0.3")
    // Opus codec for Link, MicMask's own protocol: Concentus (a pure Java port of libopus, BSD-3-Clause), shared with the PC version
    implementation("io.github.jaredmdobson:concentus:1.0.2")

    // Voiceprint focus (Alkove Focus, optional feature, off by default, Apache-2.0): pinned to 0.5.0. The AAR carries two .so for arm64-v8a / x86_64, abiFilters keep only arm64-v8a.
    // The model (.alk) is not bundled; at runtime it is downloaded by the revision pinned in AlkoveStore; when upgrading the SDK, update AlkoveStore.MODELS in sync. See NOTICE.md for the license
    implementation("ai.alkove:alkove:0.5.0")

    // Link QR-code pairing (Apache-2.0): zxing core generates / decodes QR codes; zxing-android-embedded provides the scan UI (Camera1 preview, small size, does not pull in CameraX).
    // embedded 4.3.0 depends on core 3.4.1 by default; 3.5.3 is pinned explicitly here (same API, fixes several decoding problems). See NOTICE.md for the license
    implementation("com.google.zxing:core:3.5.3")
    implementation("com.journeyapps:zxing-android-embedded:4.3.0") { isTransitive = false }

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
