package com.trackdaybuddy.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.content.SharedPreferences
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.lap.MicroSectors
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionSummarizer
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File

/**
 * Phase 0's throwaway capture screen.
 *
 * Deliberately crude: plain framework views, no androidx, no design. Its only jobs are
 * to run the capability probe and to record a log we can pull off the phone and replay
 * on the desktop. The real UI is phase 9 (docs/11-engineering.md §7), and building it
 * now would mean designing against capabilities we have not measured yet.
 */
public class MainActivity : Activity() {

    private lateinit var output: TextView
    private lateinit var mountField: EditText
    private var lastPreflightWarningMs = 0L
    private lateinit var probeButton: Button
    private lateinit var startButton: Button
    private lateinit var stopButton: Button

    private var capturing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        requestPermissionsIfNeeded()
        showStoredProfile()
    }

    private fun buildLayout(): ViewGroup {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 48, 32, 32)
            setBackgroundColor(Color.BLACK)
        }

        root.addView(
            TextView(this).apply {
                text = "trackday-buddy · phase 0"
                setTextColor(Color.WHITE)
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                gravity = Gravity.CENTER
            },
        )

        // Which build this is, readable without a laptop. Installing a new APK over an
        // old one gives no feedback at all, so "did that actually install?" was a
        // question nothing on the phone could answer.
        root.addView(
            TextView(this).apply {
                text = BuildConfig.VERSION_NAME
                setTextColor(Color.GRAY)
                setTypeface(Typeface.MONOSPACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                gravity = Gravity.CENTER
            },
        )

        // How the phone was held is not a label, it is the difference between a session
        // whose attitude data means something and one whose does not. Two rides carried
        // on the body showed the gravity vector moving 1-15 degrees per second while the
        // bike was stopped, so a session that does not say how it was mounted cannot be
        // compared with any other.
        mountField = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            hint = "how is the phone mounted? e.g. tank bag, bar mount, thigh bag"
            setSingleLine()
            setText(prefs().getString(PREF_MOUNT, "").orEmpty())
        }
        root.addView(mountField)

        probeButton = button("Run capability probe - go outside first") { runProbe() }
        startButton = button("Start capture") { startCapture() }
        stopButton = button("Stop capture") { stopCapture() }.also { it.isEnabled = false }

        root.addView(probeButton)
        root.addView(startButton)
        root.addView(stopButton)
        root.addView(button("Pre-flight check") { preflight() })
        root.addView(button("List recorded sessions") { listSessions() })
        root.addView(button("Check last session") { checkLastSession() })
        root.addView(button("Lap times for last session") { lapsForLastSession() })

        output = TextView(this).apply {
            setTextColor(Color.GREEN)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(0, 24, 0, 0)
        }
        root.addView(ScrollView(this).apply { addView(output) })
        return root
    }

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    private fun runProbe() {
        if (!hasLocationPermission()) {
            log("Location permission is required before the probe can see GNSS.")
            requestPermissionsIfNeeded()
            return
        }
        probeButton.isEnabled = false
        log("Probing. Stand outside with a clear view of the sky.")
        log("It waits for GNSS to acquire, then measures for ${PROBE_SECONDS}s.\n")

        CapabilityProbe(this).run(
            observationSeconds = PROBE_SECONDS,
            firstFixTimeoutSeconds = PROBE_FIX_TIMEOUT_SECONDS,
            listener = object : CapabilityProbe.Listener {
                override fun onProgress(message: String) = runOnUiThread { log(message) }

                override fun onComplete(profile: DeviceProfile) = runOnUiThread {
                    profileFile().writeText(
                        DeviceProfile.json.encodeToString(DeviceProfile.serializer(), profile),
                    )
                    probeButton.isEnabled = true
                    log("\n" + describe(profile))
                    log("\nSaved to ${profileFile().absolutePath}")
                }
            },
        )
    }

    /**
     * The probe's findings in the terms that actually decide things. Everything here
     * maps to a question in docs/11-engineering.md §3.1.
     */
    private fun describe(profile: DeviceProfile): String = buildString {
        val d = profile.device
        appendLine("DEVICE  ${d.manufacturer} ${d.model}  Android ${d.androidRelease} (API ${d.sdkInt})")
        appendLine()
        appendLine("SENSORS")
        if (!profile.highSamplingRateSensorsGranted) {
            appendLine("  ** rates clamped to 200 Hz: HIGH_SAMPLING_RATE_SENSORS not granted **")
        }
        for (s in profile.sensors) {
            appendLine(
                "  %-28s %6.0f Hz  fifo %5d  direct %s".format(
                    s.stringType.removePrefix("android.sensor."),
                    s.maxRateHz,
                    s.fifoMaxEventCount,
                    if (s.supportsDirectChannel) "yes" else "no",
                ),
            )
        }
        appendLine()
        val g = profile.gnss
        appendLine("GNSS")
        if (g.timeToFirstFixSeconds == null) {
            // Distinguish "we could not measure" from "the phone is slow". Treating the
            // first as the second is how a capable phone gets written off.
            appendLine("  ** NEVER ACQUIRED - every rate below is unmeasured, not low **")
        } else {
            appendLine("  time to first fix  %.1f s".format(g.timeToFirstFixSeconds))
        }
        appendLine("  raw measurements   ${if (g.hasRawMeasurementSupport) "YES" else "NO"}")
        appendLine("  full tracking      ${if (g.fullTrackingRequested) "requested" else "unavailable"}")
        appendLine("  measurement rate   ${g.measuredMeasurementRateHz?.let { "%.2f Hz".format(it) } ?: "-"}")
        appendLine("  fix rate           ${g.measuredFixRateHz?.let { "%.2f Hz".format(it) } ?: "-"}")
        appendLine("  constellations     ${g.constellationsSeen.joinToString().ifEmpty { "-" }}")
        appendLine("  bands              ${g.carrierFrequenciesHz.joinToString { "%.0f MHz".format(it / 1e6) }.ifEmpty { "-" }}")
        appendLine("  dual frequency     ${if (g.dualFrequency) "YES (L1+L5)" else "no"}")
        appendLine("  carrier phase      ${if (g.accumulatedDeltaRangeAvailable) "YES" else "no"}")
        appendLine("  satellites         ${g.satellitesSeen}   max C/N0 ${g.maxCn0DbHz?.let { "%.1f".format(it) } ?: "-"}")
        appendLine("  window             %.1f s".format(g.observationWindowSeconds))
        profile.thermal?.let {
            appendLine()
            appendLine("THERMAL  status ${it.statusAtStart} -> ${it.statusAtEnd}")
        }
        if (profile.notes.isNotBlank()) {
            appendLine()
            appendLine("NOTES  ${profile.notes}")
        }
    }

    private fun startCapture() {
        if (!hasLocationPermission()) {
            log("Location permission is required to capture.")
            return
        }
        val profile = profileFile().takeIf { it.isFile }?.readText()
        if (profile == null) {
            // Without a profile we would be logging data we cannot interpret later.
            log("Run the capability probe first — a session without a device profile is not replayable.")
            return
        }

        val report = preflight()
        if (!report.isGo) {
            // Not a refusal: a rider who wants the session anyway gets it, with the
            // warning on record. But they are told before, not after.
            log("Pre-flight found problems. Tap Start again within 10 s to record anyway.")
            if (System.currentTimeMillis() - lastPreflightWarningMs > PREFLIGHT_OVERRIDE_MS) {
                lastPreflightWarningMs = System.currentTimeMillis()
                return
            }
        }

        val mount = mountField.text.toString().trim()
        if (mount.isEmpty()) {
            log("Say how the phone is mounted first — without it the session cannot be compared with any other.")
            return
        }
        prefs().edit().putString(PREF_MOUNT, mount).apply()

        val intent = Intent(this, CaptureService::class.java).apply {
            putExtra(CaptureService.EXTRA_DEVICE_PROFILE, profile)
            putExtra(CaptureService.EXTRA_MOUNT_NOTE, mount)
        }
        startForegroundService(intent)
        capturing = true
        startButton.isEnabled = false
        stopButton.isEnabled = true
        log("\nCapturing. Screen can go off. Stop from here when you come in.")
    }

    private fun stopCapture() {
        startService(
            Intent(this, CaptureService::class.java).apply { action = CaptureService.ACTION_STOP },
        )
        capturing = false
        startButton.isEnabled = true
        stopButton.isEnabled = false
        log("\nStopped.")
        listSessions()
    }

    private fun sessionsDir() = File(getExternalFilesDir(null), "sessions")

    /**
     * What would stop this session recording, said before it matters.
     *
     * Run from the button, and again automatically when arming. The twenty minutes you
     * lose to a full disk or a flat battery are not recoverable, and nothing about the
     * phone's outside tells you either is coming.
     */
    private fun preflight(): PreflightCheck.Report {
        val report = PreflightCheck.run(this, sessionsDir(), hasLocationPermission())
        log("\nPRE-FLIGHT")
        log(report.render())
        return report
    }

    /**
     * Summarise the most recent session on the phone.
     *
     * The question in the paddock is "did that just record properly", and the answer has
     * to arrive without a laptop. Runs the same `:core` summariser the desktop harness
     * runs, so the two cannot disagree.
     */
    private fun checkLastSession() {
        val latest = sessionsDir().listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.maxByOrNull { it.lastModified() }
        if (latest == null) {
            log("\nNo sessions recorded yet.")
            return
        }
        log("\nChecking ${latest.name} (${latest.length() / 1_048_576} MB)...")
        Thread {
            val text = runCatching { summarise(latest) }
                .getOrElse { "could not read it: ${it.message}" }
            runOnUiThread { log(text) }
        }.start()
    }

    /**
     * Lap times for the most recent session, computed on the phone.
     *
     * The same `:core` detector the harness runs, against the track files bundled with
     * the app. Which track is chosen by proximity to the session's own first fix — not
     * by asking, because between runs a rider has gloves on and better things to do.
     */
    private fun lapsForLastSession() {
        val latest = sessionsDir().listFiles()
            ?.filter { it.isFile && it.length() > 0 }
            ?.maxByOrNull { it.lastModified() }
        if (latest == null) {
            log("\nNo sessions recorded yet.")
            return
        }
        log("\nTiming ${latest.name}...")
        Thread {
            val text = runCatching { timeLaps(latest) }
                .getOrElse { "could not time it: ${it.message}" }
            runOnUiThread { log(text) }
        }.start()
    }

    private fun timeLaps(file: File): String {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull()
            ?: return "  no usable GNSS fixes — nothing to time"

        val track = bundledTracks()
            .filter { it.startFinish != null }
            .minByOrNull { t ->
                val sf = t.startFinish!!
                val dLat = (sf.centerLatDeg - first.geo.latDeg) * 111_320
                val dLon = (sf.centerLonDeg - first.geo.lonDeg) * 111_320 *
                    kotlin.math.cos(Math.toRadians(first.geo.latDeg))
                dLat * dLat + dLon * dLon
            }
            ?: return "  no bundled track has a start/finish line"

        // Proximity picks the nearest, which is wrong if you are nowhere near any of
        // them — so say which was chosen and how far away it was, rather than quietly
        // timing a session against a circuit in another city.
        val sf = track.startFinish!!
        val dLat = (sf.centerLatDeg - first.geo.latDeg) * 111_320
        val dLon = (sf.centerLonDeg - first.geo.lonDeg) * 111_320 *
            kotlin.math.cos(Math.toRadians(first.geo.latDeg))
        val distanceKm = kotlin.math.sqrt(dLat * dLat + dLon * dLon) / 1000

        return buildString {
            appendLine("  track: ${track.name} (%.1f km from your first fix)".format(distanceKm))
            if (distanceKm > NEAREST_TRACK_WARN_KM) {
                appendLine("  That is a long way off — this session is probably not at that track.")
            }
            val result = LapDetector.detect(session, sf)
            if (result.laps.isEmpty()) {
                appendLine("  no laps: ${result.note.ifBlank { "never crossed the line" }}")
                appendLine("  %.2f km ridden".format(result.sessionDistanceM / 1000))
                return@buildString
            }
            for (lap in result.laps) {
                val flag = when {
                    lap.validity != LapValidity.CLEAN -> "  <- ${lap.validity.riderFacing}"
                    lap.spansGap -> "  <- GPS dropped out"
                    else -> ""
                }
                appendLine("  %2d  %8.3f s%s".format(lap.index, lap.durationSeconds, flag))
            }
            val best = result.best
            appendLine("  ${result.cleanLaps.size} clean of ${result.laps.size}")
            best?.let { appendLine("  best %.3f s".format(it.durationSeconds)) }

            // Where the time went, not just how much. This is the thing a rider can act
            // on in the next session, and it is why the app exists rather than another
            // lap timer.
            MicroSectors.analyse(session, result)?.let { a ->
                appendLine()
                appendLine("  vs your lap ${a.referenceLapIndex}:")
                for (split in a.splits.sortedBy { it.lapIndex }) {
                    if (split.lapIndex == a.referenceLapIndex) continue
                    val losses = a.worstLosses(split.lapIndex, limit = 1)
                    val where = losses.firstOrNull()
                        ?.let { "%+.2f s at %s".format(it.secondsLost, it.description) }
                        ?: "nothing stands out"
                    appendLine("   %2d  %+6.2f s  %s".format(
                        split.lapIndex, split.totalSeconds - a.reference.totalSeconds, where,
                    ))
                }
                appendLine("  theoretical best %.3f s".format(a.theoreticalBestSeconds))
            }
        }
    }

    private fun bundledTracks(): List<TrackDefinition> =
        runCatching {
            assets.list("tracks").orEmpty().mapNotNull { name ->
                runCatching {
                    TrackDefinition.fromJson(
                        assets.open("tracks/$name").bufferedReader().use { it.readText() },
                    )
                }.getOrNull()
            }
        }.getOrDefault(emptyList())

    private fun summarise(file: File): String {
        val summary = LogReader.open(file).use { reader ->
            val s = SessionSummarizer()
            reader.records().forEach(s::accept)
            s.summarize(reader.truncated)
        }
        return buildString {
            val i = summary.integrity
            appendLine(if (i.isClean) "  CLEAN — ${i.totalRecords} records" else "  NOT CLEAN")
            if (i.truncated) appendLine("  truncated: capture was interrupted")
            if (i.captureErrors.isNotEmpty()) {
                for (e in i.captureErrors) appendLine("  ERROR ${e.kind}: ${e.count}")
            }
            appendLine("  %.1f minutes".format(summary.durationSeconds / 60))
            for (c in summary.channels) {
                appendLine("  %-12s %7d  %6.1f Hz".format(c.channel, c.count, c.medianRateHz))
            }
            val g = summary.gnss
            appendLine("  fixes ${g.fixCount}, raw ${g.measurementCount}, max sats ${g.maxSatellitesUsed}")
            val r = summary.rawProcessing
            appendLine(if (r.isReady) "  raw GNSS: READY for later processing" else "  raw GNSS: missing ${r.missing.joinToString(", ")}")
            summary.minThermalHeadroom?.let {
                appendLine("  thermal headroom fell to %.2f".format(it))
            }
            val worstThermal = summary.thermalStatusCounts.keys.maxOrNull() ?: 0
            if (worstThermal >= 2) appendLine("  THROTTLED during this session — rates above are not the hardware's best")
        }
    }

    private fun listSessions() {
        val dir = File(getExternalFilesDir(null), "sessions")
        val files = dir.listFiles()?.sortedByDescending { it.lastModified() }.orEmpty()
        if (files.isEmpty()) {
            log("\nNo sessions yet. Files land in ${dir.absolutePath}")
            return
        }
        log("\nSESSIONS (pull with adb and run: tdb inspect <file>)")
        for (f in files) {
            log("  %-24s %8.1f MB".format(f.name, f.length() / 1_048_576.0))
        }
        log("  ${dir.absolutePath}")
    }

    private fun showStoredProfile() {
        val file = profileFile()
        if (!file.isFile) {
            log("No device profile yet. Run the capability probe before capturing.")
            return
        }
        runCatching {
            DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), file.readText())
        }
            .onSuccess { log(describe(it)) }
            .onFailure { log("Stored profile is unreadable: ${it.message}") }
    }

    private fun profileFile() = File(getExternalFilesDir(null), "device-profile.json")

    private fun hasLocationPermission() =
        checkSelfPermission(Manifest.permission.ACCESS_FINE_LOCATION) ==
            PackageManager.PERMISSION_GRANTED

    private fun requestPermissionsIfNeeded() {
        val wanted = mutableListOf<String>()
        if (!hasLocationPermission()) {
            // Both, together. Asking for FINE alone lets the system grant only the
            // approximate variant, which would quietly produce useless lap times.
            wanted += Manifest.permission.ACCESS_FINE_LOCATION
            wanted += Manifest.permission.ACCESS_COARSE_LOCATION
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
            checkSelfPermission(Manifest.permission.POST_NOTIFICATIONS) !=
            PackageManager.PERMISSION_GRANTED
        ) {
            wanted += Manifest.permission.POST_NOTIFICATIONS
        }
        if (wanted.isNotEmpty()) requestPermissions(wanted.toTypedArray(), REQUEST_PERMISSIONS)
    }

    private fun log(message: String) {
        output.append(message + "\n")
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1

        /** Measurement window, started at the first fix rather than at launch. */
        const val PROBE_SECONDS = 30

        /** A cold GNSS start outdoors can take a minute. Give it two. */
        const val PROBE_FIX_TIMEOUT_SECONDS = 120

        /** Beyond this, the nearest bundled track is probably not where you rode. */
        const val NEAREST_TRACK_WARN_KM = 5.0

        /** How long a pre-flight warning stays overridable by tapping Start again. */
        const val PREFLIGHT_OVERRIDE_MS = 10_000L

        const val PREFS = "trackday-buddy"
        const val PREF_MOUNT = "mountNote"
    }

    private fun prefs(): SharedPreferences = getSharedPreferences(PREFS, MODE_PRIVATE)
}
