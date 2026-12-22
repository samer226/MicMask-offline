pluginManagement {
    repositories {
        // This machine cannot reach dl.google.com / mavenCentral; everything goes through the Aliyun mirror
        google()
        mavenCentral()
        gradlePluginPortal()
    }
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
        // Alkove on-device voiceprint focus SDK (Apache-2.0): ai.alkove is fetched only from here; other dependencies do not query this repository
        maven("https://maven.alkove.ai") { content { includeGroup("ai.alkove") } }
    }
}

rootProject.name = "MicMask"
include(":core")
include(":cli")
include(":app")
// Test apps live in testapps/ (short module name: :perftest was :qnntest)
include(":perftest")
project(":perftest").projectDir = file("testapps/perftest")
include(":audiodiag")
project(":audiodiag").projectDir = file("testapps/audiodiag")
