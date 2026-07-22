pluginManagement {
    repositories {
        google()
        gradlePluginPortal()
        mavenCentral()
    }
}

plugins {
    // Lets the Java/Kotlin toolchain (JDK 17) be auto-provisioned on any machine
    // that lacks it, so `./gradlew build` works without a manual JDK install.
    id("org.gradle.toolchains.foojay-resolver-convention") version "0.9.0"
}

dependencyResolutionManagement {
    repositoriesMode.set(RepositoriesMode.FAIL_ON_PROJECT_REPOS)
    repositories {
        google()
        mavenCentral()
    }
}

rootProject.name = "roadie-android"

include(":roadie-core")
include(":roadie-playintegrity")
