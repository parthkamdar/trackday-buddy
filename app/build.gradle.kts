plugins {
    alias(libs.plugins.android.application)
    alias(libs.plugins.kotlin.android)
}

android {
    namespace = "com.trackdaybuddy.app"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.trackdaybuddy.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-phase0"
    }

    buildFeatures {
        // CaptureService stamps BuildConfig.VERSION_NAME into every session manifest,
        // so a log can always be traced back to the build that wrote it.
        buildConfig = true
    }

    buildTypes {
        release {
            isMinifyEnabled = false
        }
    }

    compileOptions {
        sourceCompatibility = JavaVersion.VERSION_17
        targetCompatibility = JavaVersion.VERSION_17
    }
}

kotlin { jvmToolchain(17) }

dependencies {
    // Deliberately the only dependency. Phase 0's capture activity uses plain framework
    // views, so there is no androidx surface to keep in sync yet. The real UI arrives in
    // phase 9 (docs/11-engineering.md §7) and brings Compose with it.
    implementation(project(":core"))
}
