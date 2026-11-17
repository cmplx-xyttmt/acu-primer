plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin 2.2.10), so there is no separate kotlin-android plugin.
    id("com.android.application") version "9.5.1"
    // The Compose compiler is a Kotlin compiler plugin; its version must match the Kotlin version AGP uses.
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
}

android {
    namespace = "xyz.cmplx.recall"
    compileSdk {
        version = release(37) { minorApiLevel = 2 }
    }

    defaultConfig {
        applicationId = "xyz.cmplx.recall"
        minSdk = 31
        targetSdk = 37
        versionCode = 2
        versionName = "0.2"
    }

    buildFeatures { compose = true }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }

    buildTypes {
        release { isMinifyEnabled = false }
    }

    testOptions { unitTests.isReturnDefaultValues = true }
}

dependencies {
    // The BOM (bill of materials) pins every Compose library to versions that work together,
    // so the Compose lines below need no version of their own.
    val composeBom = platform("androidx.compose:compose-bom:2026.09.00")
    implementation(composeBom)
    implementation("androidx.compose.ui:ui")
    implementation("androidx.compose.foundation:foundation")
    implementation("androidx.compose.material3:material3")
    implementation("androidx.activity:activity-compose:1.13.0")
    implementation("androidx.lifecycle:lifecycle-viewmodel-compose:2.11.0")
    implementation("androidx.lifecycle:lifecycle-runtime-compose:2.11.0")

    testImplementation("junit:junit:4.13.2")
}
