import org.jetbrains.kotlin.gradle.dsl.JvmTarget

plugins {
    // AGP 9 provides built-in Kotlin (KGP is applied automatically); the standalone
    // `org.jetbrains.kotlin.android` plugin is neither needed nor compatible with
    // AGP 9's new DSL. Wire (de)serialization uses the kotlinx-serialization-json
    // DOM (runtime only), so the serialization compiler plugin is not required here.
    alias(libs.plugins.android.library)
}

// The Android-specific device-auth TokenProvider: a Play Integrity classic verdict
// plus a hardware-backed Android Keystore EC key, exchanged at the gateway's
// `/v1/device/android/*` routes for a roadie-core client token. The Keystore, Play
// Integrity, EncryptedSharedPreferences, and device-HTTP collaborators are all
// behind interfaces so the derivation + mint flow are unit-tested on the JVM.
android {
    namespace = "ai.paroaria.roadie.playintegrity"
    compileSdk = 36

    defaultConfig {
        minSdk = 24
        testInstrumentationRunner = "androidx.test.runner.AndroidJUnitRunner"
        consumerProguardFiles("consumer-rules.pro")
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
        // java.time on the API-24 baseline (used to parse the mint `expires_at`).
        isCoreLibraryDesugaringEnabled = true
    }

    testOptions {
        unitTests.isReturnDefaultValues = true
        unitTests.all { it.useJUnitPlatform() }
    }

    buildFeatures {
        buildConfig = false
    }
}

kotlin {
    compilerOptions {
        jvmTarget.set(JvmTarget.JVM_17)
    }
}

dependencies {
    api(project(":roadie-core"))
    implementation(libs.kotlinx.coroutines.core)
    implementation(libs.kotlinx.serialization.json)
    implementation(libs.okhttp)
    implementation(libs.okio)
    implementation(libs.play.integrity)
    implementation(libs.androidx.security.crypto)
    coreLibraryDesugaring(libs.desugar.jdk.libs)

    testImplementation(libs.kotlinx.coroutines.test)
    testImplementation(libs.okhttp.mockwebserver)
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)

    androidTestImplementation(libs.androidx.test.runner)
    androidTestImplementation(libs.androidx.test.ext.junit)
}
