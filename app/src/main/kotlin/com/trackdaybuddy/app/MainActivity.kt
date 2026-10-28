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
import com.trackdaybuddy.format.DeviceProfile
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
        root.addView(button("List recorded sessions") { listSessions() })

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

        const val PREFS = "trackday-buddy"
        const val PREF_MOUNT = "mountNote"
    }

    private fun prefs(): SharedPreferences = getSharedPreferences(PREFS, MODE_PRIVATE)
}
