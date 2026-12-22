// core: pure-Kotlin DSP + RVC pipeline, shared by Android and PC (JVM).
// ONNX Runtime is compileOnly -- the concrete implementation is provided by the host module:
//   app -> onnxruntime-android (AAR)   cli -> onnxruntime (desktop jar)
// The ai.onnxruntime.* Java API exposed on both sides is consistent.
plugins {
    id("org.jetbrains.kotlin.jvm")
}

java {
    sourceCompatibility = JavaVersion.VERSION_17
    targetCompatibility = JavaVersion.VERSION_17
}

kotlin {
    compilerOptions {
        jvmTarget.set(org.jetbrains.kotlin.gradle.dsl.JvmTarget.JVM_17)
    }
}

dependencies {
    compileOnly("com.microsoft.onnxruntime:onnxruntime:1.19.2")
    // Pure JVM unit test (FormantEnvShifterTest): ./gradlew :core:test
    testImplementation("junit:junit:4.13.2")
    // PthImportTest loads PthImport (which refers to ai.onnxruntime.*), so the unit tests need the ORT classes at run time
    testImplementation("com.microsoft.onnxruntime:onnxruntime:1.19.2")
}
