package com.trackdaybuddy.app

import android.Manifest
import android.annotation.SuppressLint
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableLongStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackdaybuddy.app.ui.AttemptText
import com.trackdaybuddy.app.ui.MountChoice
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.app.ui.RecordAction
import com.trackdaybuddy.core.session.AttemptFailure
import com.trackdaybuddy.core.session.AttemptStage
import com.trackdaybuddy.core.session.CaptureAttempts
import com.trackdaybuddy.core.session.SessionCatalog
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import kotlin.concurrent.thread

/**
 * Everything the Record screen does that touches Android: permissions, the phone check,
 * the pre-flight, starting and stopping the capture service.
 *
 * It is the old `MainActivity`'s behaviour with the views taken out, and it keeps every
 * rule that activity learned the hard way — a durable attempt marker before anything that
 * can fail, a 3 s watchdog for a start that never happens, no resume of an OEM-killed
 * capture. What to *show* is decided by `ui/` (`Readiness`, `RecordAction`, `HomeLayout`,
 * `SetupSteps`) and drawn by the screens; this class holds state and performs actions,
 * and decides nothing a unit test could pin.
 *
 * State is Compose state, so a screen reading it redraws when it changes. The capture
 * service's own state is a pair of plain statics, so [poll] re-reads them on a short
 * tick while the screen is visible.
 */
internal class HomeController(private val activity: ComponentActivity) : PhoneCheck.Observer {

    val setup = SetupMemory(activity)
    private val handler = Handler(Looper.getMainLooper())

    // ---- What the screen reads ----------------------------------------------------

    var inputs: Readiness.Inputs by mutableStateOf(readInputs())
        private set

    /** The capture service is running, or was just asked to and has three seconds to prove it. */
    var recording: Boolean by mutableStateOf(false)
        private set

    var elapsedMs: Long by mutableLongStateOf(0L)
        private set

    /** The rider's answer to "where is the phone?". Never stored anywhere: see MountChoice. */
    var mount: MountChoice.Selection by mutableStateOf(MountChoice.unanswered())
        private set

    var justStopped: Boolean by mutableStateOf(false)
        private set

    /** Set when pressing START left nothing recording; cleared by the next START. */
    var startFailure: String? by mutableStateOf(null)
        private set

    /** The capture service's own last failure, in words. */
    var captureFailure: String? by mutableStateOf(null)
        private set

    var preflight: PreflightCheck.Report? by mutableStateOf(null)
        private set

    var preflightSlow: Boolean by mutableStateOf(false)
        private set

    var editingRider: Boolean by mutableStateOf(false)
        private set

    var phoneCheckRunning: Boolean by mutableStateOf(false)
        private set

    var phoneCheckProgress: PhoneCheck.Progress? by mutableStateOf(null)
        private set

    /** The technical log: engineering output, shown only in Settings. */
    var log: String by mutableStateOf("")
        private set

    /** A start the user asked for, not yet confirmed by the service. 0 when none. */
    private var startRequestedAtMs = 0L

    /** A stop the user asked for, while the service winds down. 0 when none. */
    private var stopRequestedAtMs = 0L
    private var preflightRunning = false
    private var preflightAgain = false
    private var loggedResult: com.trackdaybuddy.format.DeviceProfile? = null

    private val locationLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) { result ->
        if (result.isNotEmpty()) setup.locationAsked = true
        refresh()
        refreshPreflight()
    }

    private val notificationLauncher = activity.registerForActivityResult(
        ActivityResultContracts.RequestPermission(),
    ) {
        setup.notificationsAsked = true
        refresh()
        refreshPreflight()
    }

    init {
        PhoneCheck.observe(this)
        showStoredProfile()
        if (CaptureService.captureStartElapsedNanos != 0L) {
            recording = true
        } else if (CaptureService.lastCaptureFailure != null) {
            reconcileWithService()
        }
        poll()
    }

    // ---- Lifecycle, called by the activity ---------------------------------------

    fun onResume() {
        if (setup.batteryPending) {
            setup.batteryPending = false
            setup.batteryDeclined = !ignoringBatteryOptimisations()
        }
        refresh()
        refreshPreflight()
    }

    fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        PhoneCheck.observe(null)
    }

    /** Re-read everything that lives outside Compose state. Cheap; called on a tick. */
    fun poll() {
        val startNanos = CaptureService.captureStartElapsedNanos
        val stopping = stopRequestedAtMs != 0L
        if (stopping && (startNanos == 0L || SystemClock.elapsedRealtime() - stopRequestedAtMs > STOP_GRACE_MS)) {
            stopRequestedAtMs = 0L
        }
        if (startNanos != 0L && stopRequestedAtMs == 0L) {
            startRequestedAtMs = 0L
            recording = true
            elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000L
        } else {
            // A start still inside its watchdog window is not an ended recording; the
            // watchdog itself decides whether it ever began. Without this a failed start
            // would be reported as a saved ride.
            if (recording && startRequestedAtMs == 0L && stopRequestedAtMs == 0L) {
                recording = false
                reconcileWithService()
            }
            if (!recording) elapsedMs = 0L
        }
        captureFailure = CaptureService.lastCaptureFailure
        refresh()
    }

    private fun refresh() {
        val next = readInputs()
        if (next != inputs) inputs = next
        phoneCheckRunning = PhoneCheck.isRunning
        phoneCheckProgress = PhoneCheck.progress
        if (editingRider && setup.riderLabel == null && !setup.riderSkipped) editingRider = false
    }

    private fun readInputs(): Readiness.Inputs {
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val location = when {
            fine -> Readiness.LocationAccess.PRECISE
            coarse -> Readiness.LocationAccess.APPROXIMATE_ONLY
            else -> Readiness.LocationAccess.NONE
        }
        // Android stops showing the dialog after two refusals; after that only Settings
        // can grant it, and pressing the button would do nothing.
        val askBlocked = location != Readiness.LocationAccess.PRECISE &&
            setup.locationAsked &&
            !activity.shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
        val notifications = when {
            Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU -> Readiness.Notifications.NOT_NEEDED
            granted(Manifest.permission.POST_NOTIFICATIONS) -> Readiness.Notifications.GRANTED
            setup.notificationsAsked -> Readiness.Notifications.REFUSED
            else -> Readiness.Notifications.NOT_ASKED
        }
        val battery = when {
            ignoringBatteryOptimisations() -> Readiness.Battery.UNRESTRICTED
            setup.batteryUnavailable -> Readiness.Battery.UNAVAILABLE
            setup.batteryDeclined -> Readiness.Battery.DECLINED
            else -> Readiness.Battery.NOT_ASKED
        }
        return Readiness.Inputs(
            location = location,
            locationAskBlocked = askBlocked,
            locationServicesOn = locationServicesOn(),
            notifications = notifications,
            phoneCheck = PhoneCheck.status(activity),
            battery = battery,
            rider = when {
                setup.riderLabel != null -> Readiness.Rider.GIVEN
                setup.riderSkipped -> Readiness.Rider.SKIPPED
                else -> Readiness.Rider.NOT_ASKED
            },
        )
    }

    // ---- The record action --------------------------------------------------------

    fun resolveAction(): RecordAction.Resolved = RecordAction.resolve(
        i = inputs,
        recording = recording,
        phoneCheckRunning = phoneCheckRunning,
        preflightProblems = preflight?.stops?.map { it.detail },
        preflightSlow = preflightSlow,
        mountAnswered = MountChoice.whyBlocked(mount) == null,
    )

    fun pickMount(index: Int) {
        mount = MountChoice.Selection(index = index, freeText = mount.freeText)
    }

    fun typeMount(text: String) {
        mount = mount.copy(freeText = text)
    }

    fun startCapture() {
        val i = readInputs()
        val attemptId = beginAttempt()
        if (!Readiness.canRecord(i) || PhoneCheck.isRunning) {
            abandonAttempt(attemptId, AttemptText.refusal(i), "button pressed while not ready")
            refresh()
            return
        }
        val profileFile = PhoneCheck.profileFile(activity)
        if (PhoneCheck.storedProfile(activity) == null) {
            abandonAttempt(attemptId, AttemptFailure.NO_DEVICE_PROFILE, "no stored device profile")
            startFailure = activity.getString(R.string.record_no_profile)
            refresh()
            return
        }
        val profile = profileFile.readText()
        val note = MountChoice.mountNote(mount) ?: run {
            abandonAttempt(attemptId, AttemptFailure.NOT_READY, "phone placement unanswered")
            refresh()
            return
        }
        runPreflight()
        try {
            activity.startForegroundService(
                Intent(activity, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_ATTEMPT_ID, attemptId)
                    putExtra(CaptureService.EXTRA_DEVICE_PROFILE, profile)
                    putExtra(CaptureService.EXTRA_MOUNT_NOTE, note)
                    setup.riderLabel?.let { putExtra(CaptureService.EXTRA_VEHICLE_ID, it) }
                },
            )
        } catch (e: Exception) {
            abandonAttempt(
                attemptId, AttemptFailure.SERVICE_NOT_STARTED,
                "${e.javaClass.simpleName}: ${e.message ?: "no detail"}",
            )
            startFailure = activity.getString(R.string.start_failed_status)
            appendLog("\nCOULD NOT START: ${e.javaClass.simpleName}: ${e.message}")
            refresh()
            return
        }
        startFailure = null
        justStopped = false
        recording = true
        elapsedMs = 0L
        startRequestedAtMs = SystemClock.elapsedRealtime()
        watchForAStartThatNeverHappens(attemptId)
        appendLog("\nCapturing. Phone: $note. Rider: ${setup.riderLabel ?: "(not given)"}")
        resetMountChoice()
    }

    fun stopCapture() {
        startRequestedAtMs = 0L
        stopRequestedAtMs = SystemClock.elapsedRealtime()
        activity.startService(
            Intent(activity, CaptureService::class.java).apply { action = CaptureService.ACTION_STOP },
        )
        recording = false
        justStopped = true
        appendLog("\nStopped.")
        handler.postDelayed({ poll(); refreshPreflight() }, 400L)
    }

    /**
     * A START that Android never acted on. The phone is about to go into a breast pocket
     * with the rider believing it is recording, so silence is the one wrong answer:
     * mark the attempt failed, raise a notification, and put the failure on screen.
     */
    private fun watchForAStartThatNeverHappens(attemptId: String) {
        handler.postDelayed(
            {
                val neverStarted = CaptureService.captureStartElapsedNanos == 0L &&
                    CaptureService.lastCaptureFailure == null && recording
                startRequestedAtMs = 0L
                if (neverStarted) {
                    abandonAttempt(
                        attemptId, AttemptFailure.SERVICE_NOT_STARTED,
                        "no capture service ${START_WATCHDOG_MS / 1000} s after START",
                    )
                    recording = false
                    startFailure = activity.getString(R.string.start_failed_status)
                    CaptureService.notifyCaptureFailed(
                        activity, activity.getString(R.string.attempt_service_not_started),
                    )
                    refresh()
                }
            },
            START_WATCHDOG_MS,
        )
    }

    private fun reconcileWithService() {
        if (CaptureService.lastCaptureFailure != null) {
            justStopped = false
            appendLog("\nCAPTURE FAILED\n  ${CaptureService.lastCaptureFailure}\n  The session file holds nothing usable.")
        } else {
            justStopped = true
        }
        resetMountChoice()
    }

    private fun resetMountChoice() {
        mount = MountChoice.afterCaptureStarted()
    }

    private fun beginAttempt(): String {
        val now = System.currentTimeMillis()
        val id = SimpleDateFormat(SessionCatalog.NAME_PATTERN, Locale.ROOT).format(now)
        if (CaptureAttempts.begin(sessionsDir(), id, now) == null) {
            appendLog("\nCould not write the attempt marker for $id.")
        }
        return id
    }

    private fun abandonAttempt(id: String, failure: AttemptFailure, detail: String) {
        CaptureAttempts.update(sessionsDir(), id, AttemptStage.FAILED, failure, detail)
        appendLog("\nNOT RECORDING: $failure ($detail)")
    }

    fun dismissOutcome() {
        justStopped = false
        startFailure = null
    }

    // ---- Setup steps --------------------------------------------------------------

    fun onStepPrimary(step: Readiness.Step, riderText: String) {
        val i = readInputs()
        when (step) {
            Readiness.Step.LOCATION ->
                if (i.locationAskBlocked) openAppSettings() else requestLocation()
            Readiness.Step.LOCATION_SERVICES -> launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            Readiness.Step.NOTIFICATIONS ->
                if (i.notifications == Readiness.Notifications.REFUSED) {
                    openNotificationSettings()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    notificationLauncher.launch(Manifest.permission.POST_NOTIFICATIONS)
                }
            Readiness.Step.PHONE_CHECK -> runPhoneCheck()
            Readiness.Step.RIDER ->
                if (editingRider || i.rider == Readiness.Rider.NOT_ASKED) saveRider(riderText)
                else editingRider = true
            Readiness.Step.BATTERY -> askBatteryExemption()
        }
        refresh()
    }

    fun onStepSecondary(step: Readiness.Step) {
        when (step) {
            Readiness.Step.RIDER -> {
                setup.riderSkipped = true
                editingRider = false
            }
            Readiness.Step.BATTERY -> setup.batteryDeclined = true
            Readiness.Step.NOTIFICATIONS -> setup.notificationsAsked = true
            else -> Unit
        }
        refresh()
    }

    private fun saveRider(typed: String) {
        val clean = typed.trim()
        setup.riderLabel = clean
        setup.riderSkipped = clean.isEmpty()
        editingRider = false
    }

    fun beginEditingRider() {
        editingRider = true
    }

    private fun requestLocation() {
        locationLauncher.launch(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
        )
    }

    /**
     * Asks Android to let the app run with the screen off. Worth asking: a ride is 20 to
     * 60 minutes in a pocket, and some OEMs stop apps to save battery. Play policy
     * restricts the permission, and this APK is side-loaded and never on Play.
     */
    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        val attempts = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:${activity.packageName}")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )
        for (intent in attempts) {
            try {
                setup.batteryPending = true
                activity.startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                setup.batteryPending = false
            }
        }
        setup.batteryUnavailable = true
    }

    fun runPhoneCheck() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) return
        if (recording) return
        PhoneCheck.start(activity)
        refresh()
    }

    override fun onPhoneCheckChanged() {
        val result = PhoneCheck.lastResult
        if (!PhoneCheck.isRunning && result != null && result !== loggedResult) {
            loggedResult = result
            appendLog("\n" + DeviceDescription.of(result))
            refreshPreflight()
        }
        refresh()
    }

    override fun onPhoneCheckLog(line: String) = appendLog(line)

    private fun showStoredProfile() {
        val profile = PhoneCheck.storedProfile(activity)
        if (profile == null) {
            appendLog("No device profile yet. Run the phone check before capturing.")
            return
        }
        loggedResult = PhoneCheck.lastResult
        appendLog(DeviceDescription.of(profile))
    }

    // ---- Pre-flight ---------------------------------------------------------------

    /** Re-run the pre-flight off the main thread. Pre-flight problems gate START. */
    fun refreshPreflight() {
        if (preflightRunning) {
            preflightAgain = true
            return
        }
        preflightRunning = true
        val showWait = Runnable { preflightSlow = true }
        handler.postDelayed(showWait, PREFLIGHT_SHOW_WAIT_MS)
        val hasLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        thread(name = "preflight") {
            val report = runCatching { PreflightCheck.run(activity, sessionsDir(), hasLocation) }.getOrNull()
            activity.runOnUiThread {
                handler.removeCallbacks(showWait)
                preflightRunning = false
                preflightSlow = false
                if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
                preflight = report ?: PreflightCheck.Report(emptyList())
                if (preflightAgain) {
                    preflightAgain = false
                    refreshPreflight()
                }
            }
        }
    }

    /** Run the pre-flight now, on the caller's thread, and log it. */
    fun runPreflight(): PreflightCheck.Report {
        val report = PreflightCheck.run(activity, sessionsDir(), granted(Manifest.permission.ACCESS_FINE_LOCATION))
        appendLog("\nPRE-FLIGHT")
        appendLog(report.render())
        return report
    }

    // ---- Helpers ------------------------------------------------------------------

    fun sessionsDir() = File(activity.getExternalFilesDir(null), "sessions")

    fun appendLog(message: String) {
        log += message + "\n"
    }

    private fun granted(permission: String) =
        activity.checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun locationServicesOn(): Boolean =
        runCatching { (activity.getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled }
            .getOrDefault(true)

    private fun ignoringBatteryOptimisations(): Boolean =
        runCatching {
            (activity.getSystemService(Context.POWER_SERVICE) as PowerManager)
                .isIgnoringBatteryOptimizations(activity.packageName)
        }.getOrDefault(false)

    fun openAppSettings() = launch(
        Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", activity.packageName, null)),
    )

    private fun openNotificationSettings() {
        val opened = launch(
            Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, activity.packageName),
        )
        if (!opened) openAppSettings()
    }

    private fun launch(intent: Intent): Boolean = try {
        activity.startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private companion object {
        const val PREFLIGHT_SHOW_WAIT_MS = 200L
        const val START_WATCHDOG_MS = 3_000L
        const val STOP_GRACE_MS = 5_000L
    }
}
