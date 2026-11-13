package com.trackdaybuddy.app

import android.content.Context
import android.os.Handler
import android.os.Looper
import com.trackdaybuddy.app.ui.ProfileQuality
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.format.DeviceProfile
import java.io.File

/**
 * One run of the capability probe, owned by the process rather than by a screen.
 *
 * The probe takes up to two and a half minutes outdoors, and in that time a stranger
 * will rotate the phone, lock it, or switch away and back. If the run belonged to the
 * activity, any of those would orphan it: the result would arrive at a screen that no
 * longer exists and the new screen would say the check had never run. So the run lives
 * here, the profile is written here with the application context, and whichever screen
 * is showing subscribes to it.
 *
 * This is the only place outside [CapabilityProbe] that writes the profile, and it
 * writes exactly what the probe returned — `device-profile.json` in the app's external
 * files directory, where `CaptureService` and `PreflightCheck` read it.
 *
 * Main thread only, apart from the probe's callbacks, which are posted here.
 */
internal object PhoneCheck {

    /** Measurement window, started at the first fix rather than at launch. */
    const val OBSERVATION_SECONDS = 30

    /** A cold GNSS start outdoors can take a minute. Give it two. */
    const val FIX_TIMEOUT_SECONDS = 120

    interface Observer {
        /** Something about the run changed; re-read [progress] and [status]. */
        fun onPhoneCheckChanged()

        /** A line for the technical log. */
        fun onPhoneCheckLog(line: String)
    }

    data class Progress(
        val phase: CapabilityProbe.Phase,
        val elapsedSeconds: Long,
        val satellitesVisible: Int,
    )

    private val main = Handler(Looper.getMainLooper())
    private var observer: Observer? = null
    private var running = false

    /** Null when not running. */
    var progress: Progress? = null
        private set

    /** The last finished run's profile, kept so the screen can summarise it. */
    var lastResult: DeviceProfile? = null
        private set

    fun observe(o: Observer?) {
        observer = o
    }

    val isRunning: Boolean get() = running

    fun profileFile(context: Context): File =
        File(context.getExternalFilesDir(null), "device-profile.json")

    /**
     * What is on disk now. A profile that cannot be decoded counts as not run, because
     * `CaptureService` would refuse it too.
     */
    fun status(context: Context): Readiness.PhoneCheck {
        if (running) return Readiness.PhoneCheck.RUNNING
        val profile = storedProfile(context) ?: return Readiness.PhoneCheck.NOT_RUN
        return when (ProfileQuality.assess(profile)) {
            ProfileQuality.Verdict.GOOD -> Readiness.PhoneCheck.PASSED
            ProfileQuality.Verdict.NO_FIX -> Readiness.PhoneCheck.NO_FIX
            ProfileQuality.Verdict.NO_MEASUREMENTS -> Readiness.PhoneCheck.NO_MEASUREMENTS
        }
    }

    fun storedProfile(context: Context): DeviceProfile? {
        val file = profileFile(context)
        if (!file.isFile) return null
        return runCatching {
            DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), file.readText())
        }.getOrNull()
    }

    /** Starts a run. Does nothing if one is already going. The caller checks permission. */
    fun start(context: Context) {
        if (running) return
        val app = context.applicationContext
        running = true
        progress = Progress(CapabilityProbe.Phase.ACQUIRING, 0L, 0)
        observer?.onPhoneCheckChanged()
        log("Probing. Stand outside with a clear view of the sky.")
        log("It waits for GNSS to acquire, then measures for ${OBSERVATION_SECONDS}s.\n")

        CapabilityProbe(app).run(
            observationSeconds = OBSERVATION_SECONDS,
            firstFixTimeoutSeconds = FIX_TIMEOUT_SECONDS,
            listener = object : CapabilityProbe.Listener {
                override fun onProgress(message: String) {
                    main.post { log(message) }
                }

                override fun onPhase(
                    phase: CapabilityProbe.Phase,
                    elapsedSeconds: Long,
                    satellitesVisible: Int,
                ) {
                    main.post {
                        if (!running) return@post
                        progress = Progress(phase, elapsedSeconds, satellitesVisible)
                        observer?.onPhoneCheckChanged()
                    }
                }

                override fun onComplete(profile: DeviceProfile) {
                    main.post { finish(app, profile) }
                }
            },
        )
    }

    private fun finish(context: Context, profile: DeviceProfile) {
        val file = profileFile(context)
        runCatching {
            file.writeText(DeviceProfile.json.encodeToString(DeviceProfile.serializer(), profile))
        }.onFailure { log("Could not save the profile: ${it.message}") }
            .onSuccess { log("\nSaved to ${file.absolutePath}") }
        lastResult = profile
        running = false
        progress = null
        observer?.onPhoneCheckChanged()
    }

    private fun log(line: String) {
        observer?.onPhoneCheckLog(line)
    }
}
