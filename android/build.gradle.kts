import java.util.Properties

// The Google *Web* OAuth client id lives in local.properties (git-ignored), as
// googleWebClientId=<id>.apps.googleusercontent.com, so it stays out of the public repo.
val localProps = Properties().apply {
    val f = rootProject.file("local.properties")
    if (f.exists()) f.inputStream().use { load(it) }
}

plugins {
    // AGP 9 compiles Kotlin itself (built-in Kotlin 2.2.10), so there is no separate kotlin-android plugin.
    id("com.android.application") version "9.5.1"
    // The Compose compiler is a Kotlin compiler plugin; its version must match the Kotlin version AGP uses.
    id("org.jetbrains.kotlin.plugin.compose") version "2.2.10"
    // Reads google-services.json (Firebase project acu-recall, kept out of git) for push notifications.
    id("com.google.gms.google-services") version "4.4.4"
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
        versionCode = 3
        versionName = "0.3"
        buildConfigField("String", "GOOGLE_WEB_CLIENT_ID", "\"${localProps.getProperty("googleWebClientId", "")}\"")
    }

    buildFeatures {
        compose = true
        buildConfig = true
    }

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

    // Sign in with Google (Hacksgiving): Credential Manager, its Play services backend, and the
    // Google ID token type. The ID token goes to the Worker as `Authorization: Bearer`.
    implementation("androidx.credentials:credentials:1.5.0")
    implementation("androidx.credentials:credentials-play-services-auth:1.5.0")
    implementation("com.google.android.libraries.identity.googleid:googleid:1.1.1")

    // Push notifications (Hacksgiving piece 4): the job agent's "scan finished" message.
    implementation(platform("com.google.firebase:firebase-bom:34.0.0"))
    implementation("com.google.firebase:firebase-messaging")

    testImplementation("junit:junit:4.13.2")
}
