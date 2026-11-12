import java.security.MessageDigest

plugins {
    // AGP 9 compiles Kotlin itself; the separate kotlin-android plugin is gone.
    // https://kotl.in/gradle/agp-built-in-kotlin
    alias(libs.plugins.android.application)
}

/**
 * The source this APK was built from, so a build on a phone can be identified.
 *
 * Two installs with the same `versionName` are indistinguishable once they are on the
 * device — `dumpsys` reports the same string for both — so "is the new build actually
 * installed?" had no answer. It does now, and since CaptureService stamps the version
 * into every session manifest, a log recorded months from now still names the source it
 * came from.
 *
 * **Why there is a content hash and not just a commit.** Three sessions on 2026-11-06
 * stamped `206beab-dirty`, and the APK that wrote them cannot have been built from
 * `206beab`: the logs are log format v3, while `FORMAT_VERSION` is 2 at that commit and
 * the per-fix provider byte arrives two commits later. docs/15 recorded the suspected
 * cause as Gradle's configuration cache serving a stale `git describe`, flagged as
 * inference rather than reproduction.
 *
 * **That inference does not hold.** Tested on Gradle 9.8.2, 2026-11-06: both a new
 * commit and a newly dirtied working tree invalidate the entry, and Gradle says why —
 * *"configuration cache cannot be reused because output of the external process 'git'
 * has changed"*. `providers.exec` is tracked as a build input and re-run every build.
 *
 * What was actually wrong is simpler and was hiding in plain sight: **`-dirty` names no
 * content.** The build was from `206beab` plus uncommitted changes, and those changes
 * were the v3 work before it was committed — so the stamp was telling the truth and the
 * truth was useless, because every different dirty tree on that commit shares one
 * string. [treeHash] fixes that: a dirty build now carries a short hash of exactly what
 * was uncommitted, so two builds differ in the stamp whenever they differ in source. A
 * clean build is unchanged and still stamps the bare commit.
 */
val gitStamp: String = providers.exec {
    commandLine("git", "describe", "--always", "--dirty", "--abbrev=7")
}.standardOutput.asText.map { it.trim() }.orElse("nogit").get()

/**
 * A short hash of everything uncommitted, or empty when the tree is clean.
 *
 * `git status --porcelain` names every changed, added, deleted and untracked path, and
 * `git diff HEAD` holds the content of the tracked changes. Hashing the two together
 * gives a string that differs whenever the uncommitted state differs, which is the one
 * property `-dirty` does not have. Untracked files contribute their names but not their
 * contents — enough to tell two trees apart, and it keeps a huge pulled fixture out of
 * the hash.
 *
 * Only read when [gitStamp] already says the tree is dirty, so a clean build pays
 * nothing and its stamp is exactly the commit it was before.
 */
val treeHash: String = if (!gitStamp.endsWith("-dirty")) {
    ""
} else {
    val status = providers.exec {
        commandLine("git", "status", "--porcelain")
    }.standardOutput.asText.map { it }.orElse("").get()
    val diff = providers.exec {
        commandLine("git", "diff", "HEAD")
    }.standardOutput.asText.map { it }.orElse("").get()
    val digest = MessageDigest.getInstance("SHA-256")
        .digest((status + diff).toByteArray(Charsets.UTF_8))
    "." + digest.take(4).joinToString("") { byte -> "%02x".format(byte) }
}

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
        // "0.1.0-phase0+<commit>" clean, "0.1.0-phase0+<commit>-dirty.<hash>" otherwise.
        // The hash is what makes a dirty build identifiable; see treeHash.
        versionName = "0.1.0-phase0+$gitStamp$treeHash"

        // Quoted, because buildConfigField writes the literal into generated Java.
        buildConfigField("String", "MAPBOX_TOKEN", "\"$mapboxToken\"")

        // The launcher label, substituted into the manifest's android:label. It is a
        // placeholder rather than a fixed resource reference so the `probe` build type
        // below can carry a different one without a second source set; see that block
        // for why a second installable copy of this app exists at all.
        manifestPlaceholders["appLabel"] = "@string/app_name"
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

        /**
         * A second installable copy of this app, for the GNSS interference test.
         *
         * **Why a copy of ourselves and not a third-party app.** The open question is
         * whether two apps consuming GNSS at once degrade each other's fixes: Parth
         * once ran RaceChrono and LapTrophy together on a Pixel and both produced
         * garbage, while LapTrophy alone was correct. Testing that with RaceChrono as
         * the second consumer answers a different question, because RaceChrono asks the
         * subsystem for whatever RaceChrono asks for. This build asks for *exactly*
         * what we ask for — same `CaptureService`, same location request, same raw
         * measurement and navigation-message registrations — because it is the same
         * code. The only difference between the two installs is the package id and the
         * label.
         *
         * It is also the only second consumer that can be toggled on a road. Both
         * third-party apps require selecting a nearby track before they will record,
         * which is why the obvious version of this test was blocked.
         *
         * `applicationIdSuffix` is what makes it install *alongside* the normal build
         * rather than replacing it, so one phone can run both at once. The label is
         * visibly different because the two are started with gloves on and a screenshot
         * has to say which one wrote a session.
         *
         * A diagnostic, not a product surface: no icon of its own, no settings, nothing
         * else. Delete it when the interference question is answered.
         *
         * Built with `./gradlew :app:assembleProbe`, and it installs over adb beside
         * `assembleDebug`'s APK.
         */
        create("probe") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".probe"
            // So a session manifest written by this build names it. CaptureService
            // stamps BuildConfig.VERSION_NAME into every log, and a probe log that
            // claimed to come from the normal build would be worse than no stamp.
            versionNameSuffix = "-probe"
            manifestPlaceholders["appLabel"] = "tdb probe"
            // Debug-signed on purpose: this never leaves a development phone, and a
            // release key would make it one more thing to have configured before a
            // ride. initWith copies the signing config, but it is set explicitly
            // because "the APK would not install" is a bad thing to discover in a
            // car park.
            signingConfig = signingConfigs.getByName("debug")
            // :core is a plain Kotlin/JVM module and has no build types to match, but
            // this keeps the variant resolvable if an Android library is ever added.
            matchingFallbacks += listOf("debug")
        }
    }

    /**
     * The APK to hand to other riders: everything the debug build has, and **no Mapbox
     * token**.
     *
     * The token is compiled into `BuildConfig`, and anything inside an APK given to
     * someone else is extractable and billable to the rider. This build blanks it. That
     * costs nothing the friends need: the satellite backdrop already degrades silently
     * and completely when the token is empty (`Backdrop.hasToken()`, ADR 0006), the map
     * still draws its geometry, and the rider reads their logs on his desktop, where
     * `tdb map --satellite` uses his own token.
     *
     * - `applicationIdSuffix ".share"` so it installs beside the rider's own builds
     *   rather than over them, which also means it can be tried on his own phone exactly
     *   as a friend would meet it: no permissions, no device profile, nothing.
     * - `versionNameSuffix "-share"`, because CaptureService stamps `VERSION_NAME` into
     *   every session manifest and the shared filename carries it (`ShareName`). A log
     *   from a friend's phone says so inside and out.
     * - Debug-signed and debuggable, like `probe`: these go to a handful of riders by
     *   hand, not through a store, and a release key would be one more thing to have
     *   set up before tomorrow morning. Debuggable keeps `adb run-as` working when one of
     *   those phones comes back with a problem. It also keeps capture behaving exactly
     *   as the builds that recorded every fixture so far.
     *
     * Built with `./gradlew :app:assembleShare`; the APK is
     * `app/build/outputs/apk/share/app-share.apk`.
     */
    buildTypes {
        create("share") {
            initWith(getByName("debug"))
            applicationIdSuffix = ".share"
            versionNameSuffix = "-share"
            manifestPlaceholders["appLabel"] = "@string/app_name"
            // Overrides defaultConfig's field: a build type's field wins.
            buildConfigField("String", "MAPBOX_TOKEN", "\"\"")
            signingConfig = signingConfigs.getByName("debug")
            matchingFallbacks += listOf("debug")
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
