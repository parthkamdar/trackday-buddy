plugins {
    // AGP 9 compiles Kotlin itself; the separate kotlin-android plugin is gone.
    // https://kotl.in/gradle/agp-built-in-kotlin
    alias(libs.plugins.android.application)
}

/**
 * The commit this APK was built from, so a build on a phone can be identified.
 *
 * Two installs with the same `versionName` are indistinguishable once they are on the
 * device — `dumpsys` reports the same string for both — so "is the new build actually
 * installed?" had no answer. It does now, and since CaptureService stamps the version
 * into every session manifest, a log recorded months from now still names the source it
 * came from. A commit rather than a timestamp, so the same source always builds the
 * same string and Gradle's cache is not invalidated on every build.
 */
val gitStamp: String = providers.exec {
    commandLine("git", "describe", "--always", "--dirty", "--abbrev=7")
}.standardOutput.asText.map { it.trim() }.orElse("nogit").get()

/**
 * The Mapbox token, for the satellite backdrop behind the map.
 *
 * Never committed and never passed on a command line. It comes from `MAPBOX_TOKEN` in
 * the environment or from the gitignored `.mapbox-token` at the repository root — the
 * same two places `tdb map --satellite` looks, so there is one token to manage.
 *
 * An empty string is a supported build. ADR 0006 requires that no value a rider is
 * shown depends on a tile, so a build with no token draws the width ribbon and
 * everything still works; the backdrop is the part that is missing, and the map says so.
 */
val mapboxToken: String = (
    System.getenv("MAPBOX_TOKEN")
        ?: rootProject.file(".mapbox-token").takeIf { it.isFile }?.readText()
        ?: ""
    ).trim()

android {
    namespace = "com.trackdaybuddy.app"
    compileSdk = libs.versions.compileSdk.get().toInt()

    defaultConfig {
        applicationId = "com.trackdaybuddy.app"
        minSdk = libs.versions.minSdk.get().toInt()
        targetSdk = libs.versions.targetSdk.get().toInt()
        versionCode = 1
        versionName = "0.1.0-phase0+$gitStamp"

        // Quoted, because buildConfigField writes the literal into generated Java.
        buildConfigField("String", "MAPBOX_TOKEN", "\"$mapboxToken\"")
    }

    lint {
        // Lint failures fail the build. It caught a NoSuchMethodError on the primary
        // capture device that no test here would have: setIntervalMillis is API 33
        // while the Galaxy Note 10 ends at API 31.
        abortOnError = true
        checkDependencies = true

        disable += setOf(
            // Capture genuinely requires real GNSS and a gyro. A device without them
            // cannot record a usable session, so excluding it from install is correct.
            "UnnecessaryRequiredFeature",
            // Phase 0's capture screen is a developer tool and is never localised.
            // Revisit when the real UI lands (phase 9).
            "SetTextI18n",
            // allowBackup=false is deliberate: session data stays on the device
            // (docs/00-principles.html derived rule 4). The replacement attribute only
            // narrows what is backed up, which is not what we want.
            "DataExtractionRules",
        )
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

if (mapboxToken.isEmpty()) {
    logger.lifecycle(
        "No Mapbox token: the map will draw without a satellite backdrop. " +
            "Put one in .mapbox-token or MAPBOX_TOKEN to enable it.",
    )
}

dependencies {
    // Deliberately the only dependency. Phase 0's capture activity uses plain framework
    // views, so there is no androidx surface to keep in sync yet. The real UI arrives in
    // phase 9 (docs/11-engineering.html §7) and brings Compose with it.
    implementation(project(":core"))

    // Plain JVM unit tests, no emulator and no Robolectric. What they cover is the
    // screen's logic held apart from its views — step states, elapsed time, what the
    // session list says — which is the part worth pinning and the part a screenshot
    // cannot check. Anything needing a real Android framework class does not belong
    // here; it belongs behind a type that does not.
    testImplementation(libs.junit.jupiter)
    testRuntimeOnly(libs.junit.platform.launcher)
}

tasks.withType<Test>().configureEach { useJUnitPlatform() }
