// cli: runs the same core pipeline on a PC (JVM), used for stage-by-stage alignment verification against the Python baseline.
plugins {
    id("org.jetbrains.kotlin.jvm")
    application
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

application {
    mainClass.set("micmask.cli.MainKt")
}

dependencies {
    implementation(project(":core"))
    implementation("com.microsoft.onnxruntime:onnxruntime:1.19.2")
}

tasks.named<JavaExec>("run") {
    // large model + large heap
    jvmArgs("-Xmx4g")
}

tasks.register<JavaExec>("checkHubertV1") {
    group = "verification"
    description = "Compare feat9 from the original and pruned graphs (-PhubertModel=/path/to/hubert_dyn8.onnx)"
    classpath = sourceSets.main.get().runtimeClasspath
    mainClass.set("micmask.cli.HubertV1CheckKt")
    val source = providers.gradleProperty("hubertModel")
    val scratch = layout.buildDirectory.dir("hubert-check")
    doFirst {
        require(source.isPresent) { "Set -PhubertModel to the dual-output hubert_dyn8.onnx file" }
        args(rootProject.file(source.get()).absolutePath, scratch.get().asFile.absolutePath)
    }
}
