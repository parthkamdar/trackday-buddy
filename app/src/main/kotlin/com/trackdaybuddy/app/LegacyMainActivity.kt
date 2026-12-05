package com.trackdaybuddy.app

import android.Manifest
import android.annotation.SuppressLint
import android.app.Activity
import android.content.ActivityNotFoundException
import android.content.Context
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.location.LocationManager
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.PowerManager
import android.os.SystemClock
import android.provider.Settings
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.WindowInsets
import android.view.WindowManager
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.app.ui.AttemptText
import com.trackdaybuddy.app.ui.MountChoice
import com.trackdaybuddy.app.ui.Readiness
import com.trackdaybuddy.app.ui.RecordAction
import com.trackdaybuddy.app.ui.Readiness.Step
import com.trackdaybuddy.app.ui.Readiness.StepStatus
import com.trackdaybuddy.app.ui.StepState
import com.trackdaybuddy.app.ui.elapsedLabel
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.lap.MicroSectors
import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.core.session.AttemptFailure
import com.trackdaybuddy.core.session.AttemptStage
import com.trackdaybuddy.core.session.CaptureAttempts
import com.trackdaybuddy.core.session.SessionCatalog
import com.trackdaybuddy.core.session.SessionEntry
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionSummarizer
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.text.SimpleDateFormat
import java.time.ZoneId
import java.util.Locale
import kotlin.concurrent.thread

/**
 * The one screen a stranger uses: set the phone up, press Start, press Stop, send the file.
 *
 * Until 2026-11-13 this was a tester's screen — three tabs, numbered steps, a terminal —
 * which worked for the person who wrote it and failed everyone else: on 2026-11-08 three
 * of four installs had never run the capability probe, and pressing Record did nothing
 * with no explanation. It is now written for someone the rider hands the phone to and
 * tells "press start", and has to answer four questions on sight:
 *
 *  - **What state am I in?** One banner at the top, always one of six states
 *    ([Readiness.Banner]), each with its own colour, its own symbol and its own words, so
 *    no two can be mistaken at a glance. Recording is a full-width red block with a
 *    running clock, because the next thing that happens is the phone going into a pocket.
 *  - **What do I do next?** Until the phone is set up, the setup steps come first and
 *    exactly one of them has a live button ([Readiness.steps]). Each says why, in a line.
 *    A refusal says what will not work rather than asking again in a loop.
 *  - **Start and Stop.** One big button that is either START (green), ■ STOP (red), or
 *    disabled with the reason printed under it — never a button that takes a press and
 *    silently does nothing.
 *  - **How do I get the file back?** Every recording has a SEND button, and several can
 *    go as one file ([SessionShare]).
 *
 * **There is no live data here, on purpose.** No speed, no lap, no map while riding —
 * principle P5. The phone records and the rider looks afterwards.
 *
 * The rider's own tools (pre-flight, track maps, checklist, debrief, map, the technical
 * log) are under *Rider tools*, closed by default, unchanged in what they do.
 *
 * Plain framework views, built in code; every word on screen is in `strings.xml`. The
 * technical log is engineering output and is not.
 */
public class LegacyMainActivity : Activity(), PhoneCheck.Observer {

    // ── Banner ────────────────────────────────────────────────────────────────────────
    private lateinit var bannerView: LinearLayout
    private lateinit var bannerTitle: TextView
    private lateinit var bannerBody: TextView
    private lateinit var timerLabel: TextView

    // ── Sections, reordered by [render] ───────────────────────────────────────────────
    private lateinit var content: LinearLayout
    private lateinit var setupSection: LinearLayout
    private lateinit var setupHeading: TextView
    private lateinit var recordSection: LinearLayout
    private lateinit var sessionsSection: LinearLayout
    private lateinit var toolsSection: LinearLayout
    private var sectionOrderSetUp: Boolean? = null

    // ── Setup ─────────────────────────────────────────────────────────────────────────
    private class StepViews(
        val container: LinearLayout,
        val title: TextView,
        val body: TextView,
        val primary: Button,
        val secondary: Button,
        /** Only the rider step has one. */
        val input: EditText?,
    )

    /** The rider step is open for editing although a label is already saved. */
    private var editingRider = false

    private val stepViews = mutableMapOf<Step, StepViews>()

    // ── Record ────────────────────────────────────────────────────────────────────────

    /**
     * Where the phone is, this session. Never pre-filled and never restored — see
     * [MountChoice] for what pre-filling it cost on 2026-11-01.
     */
    private lateinit var mountGroup: RadioGroup
    private lateinit var mountPrompt: TextView
    private lateinit var mountField: EditText
    private lateinit var mountHintView: TextView
    private var mountSelection: MountChoice.Selection = MountChoice.unanswered()
    private lateinit var recordButton: Button
    private lateinit var recordStatus: TextView
    private var recordState: StepState = StepState.Idle

    /** The prepared copy waiting for the file picker's answer; see [save]. */
    private var pendingSave: File? = null

    /** A capture ended cleanly since the screen last started one — the SAVED banner. */
    private var justStopped = false

    /** The last automatic pre-flight; null until the first one lands. */
    private var preflightReport: PreflightCheck.Report? = null
    private var preflightRunning = false
    private var preflightAgain = false

    /** The pre-flight has outlasted [PREFLIGHT_SHOW_WAIT_MS]; say so. */
    private var preflightSlow = false

    // ── Sessions ──────────────────────────────────────────────────────────────────────
    private lateinit var sendAllButton: Button
    private lateinit var sessionsStatus: TextView
    private lateinit var sessionsList: LinearLayout

    /** One line on what MAP costs in data, shown once under the list, not per row. */
    private lateinit var sessionsMapNote: TextView
    private var sharing = false

    // ── Rider tools ───────────────────────────────────────────────────────────────────
    private lateinit var toolsToggle: Button
    private lateinit var toolsBody: LinearLayout
    private var toolsOpen = false
    private lateinit var preflightStatus: TextView
    private lateinit var mapsButton: Button
    private lateinit var mapsStatus: TextView
    private var mapsWorker: Thread? = null
    private lateinit var logView: TextView
    private var loggedResult: DeviceProfile? = null

    private lateinit var setup: SetupMemory
    private val handler = Handler(Looper.getMainLooper())

    /**
     * When START was pressed and the service has not yet said it started, or 0.
     *
     * Without this the screen called a start that never happened a success: the timer
     * tick below sees no capture running, finds no failure recorded — because nothing
     * failed, nothing ran — and reports a clean stop. The banner then said ✓ SAVED over
     * a recording that did not exist. [watchForAStartThatNeverHappens] is what ends the
     * wait, in one direction or the other.
     */
    private var startRequestedAtMs = 0L

    private fun awaitingStart(): Boolean =
        startRequestedAtMs != 0L &&
            SystemClock.elapsedRealtime() - startRequestedAtMs < START_WATCHDOG_MS

    private val timerTick = object : Runnable {
        override fun run() {
            val startNanos = CaptureService.captureStartElapsedNanos
            if (startNanos != 0L) {
                startRequestedAtMs = 0L
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000L
                timerLabel.text = elapsedLabel(elapsedMs)
                handler.postDelayed(this, 500L)
            } else if (awaitingStart()) {
                // The service is still coming up. Saying anything about this session
                // now would be a guess, and both guesses are wrong.
                handler.postDelayed(this, 200L)
            } else {
                handler.removeCallbacks(this)
                // The service can end a capture without being asked — the writer dies,
                // the session is over. The screen must follow it rather than keep
                // offering a Stop button for something that already stopped.
                if (recordState.isRunning) reconcileWithService()
                render()
            }
        }
    }

    // ── Lifecycle ─────────────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setup = SetupMemory(this)
        // The banner is the title. A window title bar on top of it hid the state line
        // on the Pixel 10, where targetSdk 35+ draws the app edge-to-edge.
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        setContentView(buildLayout())
        PhoneCheck.observe(this)
        showStoredProfile()
        if (CaptureService.captureStartElapsedNanos != 0L) {
            recordState = StepState.Running()
            startTimer()
        } else if (CaptureService.lastCaptureFailure != null) {
            // The capture died while this screen did not exist. Say so on sight.
            reconcileWithService()
        }
        render()
    }

    override fun onResume() {
        super.onResume()
        if (setup.batteryPending) {
            // Back from the system's battery dialog. Whatever it said is now in
            // PowerManager; a "no" is remembered so it is not asked again as a wall.
            setup.batteryPending = false
            setup.batteryDeclined = !ignoringBatteryOptimisations()
        }
        render()
        refreshSessions()
        refreshPreflight()
    }

    override fun onDestroy() {
        handler.removeCallbacksAndMessages(null)
        PhoneCheck.observe(null)
        super.onDestroy()
    }

    override fun onRequestPermissionsResult(
        requestCode: Int,
        permissions: Array<out String>,
        grantResults: IntArray,
    ) {
        super.onRequestPermissionsResult(requestCode, permissions, grantResults)
        // An empty result is a dialog dismissed without an answer, which is not a "no".
        if (grantResults.isNotEmpty()) {
            when (requestCode) {
                REQUEST_LOCATION -> setup.locationAsked = true
                REQUEST_NOTIFICATIONS -> setup.notificationsAsked = true
            }
        }
        render()
        refreshPreflight()
    }

    // ── State ─────────────────────────────────────────────────────────────────────────

    private fun inputs(): Readiness.Inputs {
        val fine = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        val coarse = granted(Manifest.permission.ACCESS_COARSE_LOCATION)
        val location = when {
            fine -> Readiness.LocationAccess.PRECISE
            coarse -> Readiness.LocationAccess.APPROXIMATE_ONLY
            else -> Readiness.LocationAccess.NONE
        }
        // Android stops showing the dialog after the second refusal, and then the only
        // way back is Settings. "Asked before, and no rationale offered" is how an app
        // can tell; before the first ask the rationale is also false, hence the flag.
        val askBlocked = location != Readiness.LocationAccess.PRECISE &&
            setup.locationAsked &&
            !shouldShowRequestPermissionRationale(Manifest.permission.ACCESS_FINE_LOCATION)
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
            phoneCheck = PhoneCheck.status(this),
            battery = battery,
            rider = when {
                setup.riderLabel != null -> Readiness.Rider.GIVEN
                setup.riderSkipped -> Readiness.Rider.SKIPPED
                else -> Readiness.Rider.NOT_ASKED
            },
        )
    }

    private val recording: Boolean get() = CaptureService.captureStartElapsedNanos != 0L

    /** Everything on screen follows from [inputs] and the capture service. */
    private fun render() {
        val i = inputs()
        renderBanner(i)
        renderSetup(i)
        renderRecord(i)
        renderSectionOrder(Readiness.isSetUp(i))
        sendAllButton.isEnabled = !recording && !sharing

        // The probe needs GNSS in the foreground, which needs the screen on. A stranger
        // will otherwise let it lock at thirty seconds and the check will see nothing.
        if (PhoneCheck.isRunning) {
            window.addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        } else {
            window.clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON)
        }
    }

    private fun renderBanner(i: Readiness.Inputs) {
        val failure = CaptureService.lastCaptureFailure
        val banner = Readiness.banner(i, recording, failure != null, justStopped)
        val (colour, title, body) = when (banner) {
            Readiness.Banner.SETUP -> Triple(
                COLOUR_SETUP, getString(R.string.banner_setup_title), getString(R.string.banner_setup_body),
            )
            Readiness.Banner.CHECK_AGAIN -> Triple(
                COLOUR_SETUP,
                getString(R.string.banner_check_again_title),
                getString(R.string.banner_check_again_body),
            )
            Readiness.Banner.CHECKING_PHONE -> Triple(
                COLOUR_CHECKING,
                getString(R.string.banner_checking_title),
                getString(R.string.banner_checking_body, checkProgressText()),
            )
            Readiness.Banner.READY -> Triple(
                COLOUR_READY, getString(R.string.banner_ready_title), getString(R.string.banner_ready_body),
            )
            Readiness.Banner.RECORDING -> Triple(
                COLOUR_RECORDING,
                getString(R.string.banner_recording_title),
                getString(R.string.banner_recording_body),
            )
            Readiness.Banner.SAVED -> Triple(
                COLOUR_READY, getString(R.string.banner_saved_title), getString(R.string.banner_saved_body),
            )
            Readiness.Banner.FAILED -> Triple(
                COLOUR_FAILED,
                getString(R.string.banner_failed_title),
                getString(R.string.banner_failed_body, failure.orEmpty()),
            )
        }
        bannerView.setBackgroundColor(colour)
        bannerTitle.text = title
        bannerBody.text = body
        timerLabel.visibility = if (banner == Readiness.Banner.RECORDING) View.VISIBLE else View.GONE
    }

    private fun checkProgressText(): String {
        val p = PhoneCheck.progress ?: return ""
        return when (p.phase) {
            CapabilityProbe.Phase.ACQUIRING ->
                getString(R.string.check_progress_acquiring, p.elapsedSeconds, p.satellitesVisible)
            CapabilityProbe.Phase.MEASURING ->
                getString(R.string.check_progress_measuring, p.elapsedSeconds)
        }
    }

    /**
     * Set up first, until it is; then Record and the recordings first, with setup below
     * them in its finished, one-line-per-step form. Only reorders when that changes, so
     * the screen does not jump under a finger.
     */
    private fun renderSectionOrder(setUp: Boolean) {
        if (sectionOrderSetUp == setUp) return
        sectionOrderSetUp = setUp
        content.removeAllViews()
        val order = if (setUp) {
            listOf(recordSection, sessionsSection, setupSection, toolsSection)
        } else {
            listOf(setupSection, recordSection, sessionsSection, toolsSection)
        }
        order.forEach { content.addView(it) }
        setupHeading.setText(if (setUp) R.string.setup_heading_done else R.string.setup_heading)
    }

    // ── Layout ────────────────────────────────────────────────────────────────────────

    private fun buildLayout(): View {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
            // Edge-to-edge is enforced from API 35 for targetSdk 35+: without this the
            // header sits under the status bar and the last button under the gesture bar.
            setOnApplyWindowInsetsListener { v, insets ->
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
                    val bars = insets.getInsets(WindowInsets.Type.systemBars() or WindowInsets.Type.displayCutout())
                    v.setPadding(bars.left, bars.top, bars.right, bars.bottom)
                } else {
                    @Suppress("DEPRECATION")
                    v.setPadding(
                        insets.systemWindowInsetLeft, insets.systemWindowInsetTop,
                        insets.systemWindowInsetRight, insets.systemWindowInsetBottom,
                    )
                }
                insets
            }
        }

        // Header: the app, the build, and this install's id — which the rider writes
        // down against a name when he hands the phone over, because it is in the
        // filename of everything this phone sends (ShareName).
        root.addView(
            text(
                getString(R.string.app_name) + "  ·  " +
                    getString(R.string.header_phone_id, InstallId.get(this)) + "\n" +
                    BuildConfig.VERSION_NAME,
                sizeSp = 11f,
                colour = COLOUR_SECONDARY_TEXT,
            ).apply {
                gravity = Gravity.CENTER
                setPadding(dp(16), dp(20), dp(16), dp(6))
            },
        )

        bannerTitle = text("", sizeSp = 26f, colour = Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
        }
        timerLabel = text("", sizeSp = 40f, colour = Color.WHITE, bold = true).apply {
            gravity = Gravity.CENTER
            typeface = Typeface.MONOSPACE
            visibility = View.GONE
        }
        bannerBody = text("", sizeSp = 15f, colour = Color.WHITE).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(4), 0, 0)
        }
        bannerView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(18), dp(16), dp(18))
            addView(bannerTitle)
            addView(timerLabel)
            addView(bannerBody)
        }
        root.addView(bannerView)

        setupSection = buildSetupSection()
        recordSection = buildRecordSection()
        sessionsSection = buildSessionsSection()
        toolsSection = buildToolsSection()
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(dp(16), dp(4), dp(16), dp(32))
        }
        root.addView(
            ScrollView(this).apply { addView(content) },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
        )
        return root
    }

    private fun section(heading: TextView? = null): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, dp(16), 0, dp(8))
        heading?.let { addView(it) }
    }

    private fun heading(textRes: Int) =
        text(getString(textRes), sizeSp = 18f, colour = Color.WHITE, bold = true).apply {
            setPadding(0, 0, 0, dp(6))
        }

    // ── Setup section ─────────────────────────────────────────────────────────────────

    private fun buildSetupSection(): LinearLayout {
        setupHeading = heading(R.string.setup_heading)
        val s = section(setupHeading)
        for (step in Step.entries) {
            val title = text("", sizeSp = 15f, colour = Color.WHITE, bold = true)
            val body = text("", sizeSp = 13f, colour = COLOUR_SECONDARY_TEXT).apply { setPadding(0, dp(2), 0, dp(4)) }
            val primary = button("") { onStepPrimary(step) }
            val secondary = button("") { onStepSecondary(step) }
            val input = if (step != Step.RIDER) null else EditText(this).apply {
                setTextColor(Color.WHITE)
                setHintTextColor(COLOUR_HINT_TEXT)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
                typeface = Typeface.MONOSPACE
                hint = getString(R.string.step_rider_hint)
                setSingleLine()
                filters = arrayOf(android.text.InputFilter.LengthFilter(SetupMemory.RIDER_LABEL_MAX))
                minHeight = dp(48)
            }
            val buttons = LinearLayout(this).apply {
                orientation = LinearLayout.HORIZONTAL
                addView(primary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                addView(secondary, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            }
            val container = LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(0, dp(6), 0, dp(6))
                addView(title)
                addView(body)
                input?.let { addView(it) }
                addView(buttons)
            }
            stepViews[step] = StepViews(container, title, body, primary, secondary, input)
            s.addView(container)
        }
        return s
    }

    private fun renderSetup(i: Readiness.Inputs) {
        for ((step, statusRaw) in Readiness.steps(i)) {
            val v = stepViews.getValue(step)
            // "Change" on a saved rider label reopens the step as if it were next.
            val status = if (step == Step.RIDER && editingRider) StepStatus.NEXT else statusRaw
            // REDO says the same things NEXT does — it is the same step, still offered.
            // It differs only in emphasis: its button is never the screen's primary one,
            // because the primary one belongs to whatever step is actually next.
            val content = if (status == StepStatus.REDO) StepStatus.NEXT else status
            var titleColour = when (status) {
                StepStatus.DONE, StepStatus.NOT_NEEDED -> COLOUR_DONE_TEXT
                StepStatus.NEXT -> Color.WHITE
                StepStatus.DECLINED, StepStatus.REDO -> COLOUR_WARN_TEXT
                StepStatus.WAITING -> COLOUR_SECONDARY_TEXT
            }
            var title = when (content) {
                StepStatus.DONE -> if (step == Step.RIDER) {
                    getString(R.string.step_rider_done, setup.riderLabel.orEmpty())
                } else {
                    getString(doneText(step))
                }
                StepStatus.NOT_NEEDED -> getString(notNeededText(step))
                StepStatus.DECLINED -> if (step == Step.RIDER) {
                    getString(R.string.step_rider_skipped)
                } else {
                    getString(titleText(step))
                }
                else -> getString(titleText(step))
            }
            var body: String? = null
            var primary: String? = null
            var secondary: String? = null
            var primaryEnabled = true
            var showInput = false
            when (content) {
                StepStatus.WAITING -> body = getString(R.string.step_waiting)
                StepStatus.DONE -> if (step == Step.RIDER) primary = getString(R.string.step_rider_change)
                StepStatus.NOT_NEEDED, StepStatus.REDO -> Unit
                StepStatus.DECLINED -> when (step) {
                    Step.NOTIFICATIONS -> {
                        body = getString(R.string.step_notifications_refused)
                        primary = getString(R.string.open_settings)
                    }
                    Step.RIDER -> primary = getString(R.string.step_rider_change)
                    Step.BATTERY -> {
                        body = getString(R.string.step_battery_declined)
                        primary = getString(R.string.step_battery_ask_again)
                    }
                    else -> Unit
                }
                StepStatus.NEXT -> when (step) {
                    Step.LOCATION -> {
                        body = when {
                            i.locationAskBlocked -> getString(R.string.step_location_refused)
                            i.location == Readiness.LocationAccess.APPROXIMATE_ONLY ->
                                getString(R.string.step_location_approximate)
                            else -> getString(R.string.step_location_why)
                        }
                        primary = getString(
                            if (i.locationAskBlocked) R.string.open_settings else R.string.step_location_button,
                        )
                    }
                    Step.LOCATION_SERVICES -> {
                        body = getString(R.string.step_services_why)
                        primary = getString(R.string.step_services_button)
                    }
                    Step.NOTIFICATIONS -> {
                        body = getString(R.string.step_notifications_why)
                        primary = getString(R.string.step_notifications_button)
                    }
                    Step.PHONE_CHECK -> when {
                        PhoneCheck.isRunning -> {
                            body = getString(R.string.step_check_running, checkProgressText())
                            primary = getString(R.string.step_check_button)
                            primaryEnabled = false
                        }
                        // Lead with what to do: the verdict is the reason, not the headline.
                        i.phoneCheck == Readiness.PhoneCheck.NO_FIX -> {
                            body = getString(R.string.step_check_no_fix)
                            primary = getString(R.string.step_check_again)
                            titleColour = COLOUR_WARN_TEXT
                        }
                        i.phoneCheck == Readiness.PhoneCheck.NO_MEASUREMENTS -> {
                            body = getString(R.string.step_check_no_measurements)
                            primary = getString(R.string.step_check_again)
                            titleColour = COLOUR_WARN_TEXT
                        }
                        else -> {
                            body = getString(R.string.step_check_why)
                            primary = getString(R.string.step_check_button)
                        }
                    }
                    Step.RIDER -> {
                        body = getString(R.string.step_rider_why)
                        primary = getString(R.string.step_rider_save)
                        secondary = getString(R.string.step_rider_skip)
                        showInput = true
                    }
                    Step.BATTERY -> {
                        body = getString(R.string.step_battery_why)
                        primary = getString(R.string.step_battery_button)
                        secondary = getString(R.string.step_battery_decline)
                    }
                }
            }
            v.title.text = title
            v.title.setTextColor(titleColour)
            v.body.text = body.orEmpty()
            v.body.visibility = if (body == null) View.GONE else View.VISIBLE
            v.input?.let { field ->
                if (showInput && field.visibility != View.VISIBLE && field.text.isEmpty()) {
                    field.setText(setup.riderLabel.orEmpty())
                }
                field.visibility = if (showInput) View.VISIBLE else View.GONE
            }
            v.primary.text = primary.orEmpty()
            v.primary.visibility = if (primary == null) View.GONE else View.VISIBLE
            v.secondary.text = secondary.orEmpty()
            v.secondary.visibility = if (secondary == null) View.GONE else View.VISIBLE
            // While recording, setup is not the moment: nothing in it can change a
            // capture that is already running, and a mis-tap could start a probe.
            v.primary.isEnabled = primaryEnabled && !recording
            v.secondary.isEnabled = !recording
            // The one thing to do next is the one dominant button on the screen.
            styleButton(v.primary, primary = status == StepStatus.NEXT)
        }
    }

    private fun titleText(step: Step) = when (step) {
        Step.LOCATION -> R.string.step_location_title
        Step.LOCATION_SERVICES -> R.string.step_services_title
        Step.NOTIFICATIONS -> R.string.step_notifications_title
        Step.PHONE_CHECK -> R.string.step_check_title
        Step.RIDER -> R.string.step_rider_title
        Step.BATTERY -> R.string.step_battery_title
    }

    private fun doneText(step: Step) = when (step) {
        Step.LOCATION -> R.string.step_location_done
        Step.LOCATION_SERVICES -> R.string.step_services_done
        Step.NOTIFICATIONS -> R.string.step_notifications_done
        Step.PHONE_CHECK -> R.string.step_check_done
        Step.RIDER -> R.string.step_rider_title
        Step.BATTERY -> R.string.step_battery_done
    }

    private fun notNeededText(step: Step) = when (step) {
        Step.BATTERY -> R.string.step_battery_unavailable
        else -> R.string.step_notifications_not_needed
    }

    private fun onStepPrimary(step: Step) {
        val i = inputs()
        when (step) {
            Step.LOCATION ->
                if (i.locationAskBlocked) openAppSettings() else requestLocation()
            Step.LOCATION_SERVICES -> launch(Intent(Settings.ACTION_LOCATION_SOURCE_SETTINGS))
            Step.NOTIFICATIONS ->
                if (i.notifications == Readiness.Notifications.REFUSED) {
                    openNotificationSettings()
                } else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                    requestPermissions(arrayOf(Manifest.permission.POST_NOTIFICATIONS), REQUEST_NOTIFICATIONS)
                }
            Step.PHONE_CHECK -> runPhoneCheck()
            Step.RIDER -> if (stepViews.getValue(Step.RIDER).input?.visibility == View.VISIBLE) {
                saveRider()
            } else {
                editingRider = true
                render()
            }
            Step.BATTERY -> askBatteryExemption()
        }
    }

    private fun onStepSecondary(step: Step) {
        when (step) {
            Step.RIDER -> {
                setup.riderSkipped = true
                editingRider = false
                render()
            }
            Step.BATTERY -> {
                setup.batteryDeclined = true
                render()
            }
            else -> Unit
        }
    }

    /** An empty answer is a skip, not a blank label. */
    private fun saveRider() {
        val typed = stepViews.getValue(Step.RIDER).input?.text?.toString().orEmpty().trim()
        setup.riderLabel = typed
        setup.riderSkipped = typed.isEmpty()
        editingRider = false
        render()
    }

    /**
     * Fine and coarse together. Since Android 12 the dialog offers precise or
     * approximate, and asking for fine alone can come back approximate — which this
     * app cannot use, and which the setup step then says plainly.
     */
    private fun requestLocation() {
        requestPermissions(
            arrayOf(Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION),
            REQUEST_LOCATION,
        )
    }

    /**
     * Asks Android to leave this app alone with the screen off.
     *
     * A ride is 20–60 minutes in a pocket. The capture service is a foreground service
     * with a partial wake lock, which is the right thing and is usually enough — but
     * some OEMs' battery managers stop foreground services anyway, and a friend's first
     * ride dying at minute twelve would look exactly like the GNSS faults this project
     * is chasing. `ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS` is the standard,
     * one-dialog way to ask, and the user can say no.
     *
     * **It is Play-policy sensitive**, which is why lint flags it: Play allows it only
     * for a short list of app types. This APK is side-loaded to a handful of riders and
     * never goes near Play, and the request is a suggestion with a *Not now* beside it,
     * never a gate. If this app is ever published, revisit. Falls back to the settings
     * list when a phone does not offer the dialog, and gives up quietly when neither
     * exists — that phone simply has nothing to allow.
     */
    @SuppressLint("BatteryLife")
    private fun askBatteryExemption() {
        val attempts = listOf(
            Intent(Settings.ACTION_REQUEST_IGNORE_BATTERY_OPTIMIZATIONS, Uri.parse("package:$packageName")),
            Intent(Settings.ACTION_IGNORE_BATTERY_OPTIMIZATION_SETTINGS),
        )
        for (intent in attempts) {
            try {
                setup.batteryPending = true
                startActivity(intent)
                return
            } catch (_: ActivityNotFoundException) {
                setup.batteryPending = false
            }
        }
        setup.batteryUnavailable = true
        render()
    }

    private fun runPhoneCheck() {
        if (!granted(Manifest.permission.ACCESS_FINE_LOCATION)) {
            stepViews.getValue(Step.PHONE_CHECK).body.text = getString(R.string.step_check_needs_location)
            return
        }
        if (recording) return
        PhoneCheck.start(this)
        render()
    }

    override fun onPhoneCheckChanged() {
        val result = PhoneCheck.lastResult
        if (!PhoneCheck.isRunning && result != null && result !== loggedResult) {
            loggedResult = result
            log("\n" + describe(result))
            refreshPreflight()
        }
        render()
    }

    override fun onPhoneCheckLog(line: String) = log(line)

    // ── Record section ────────────────────────────────────────────────────────────────

    private fun buildRecordSection(): LinearLayout {
        val s = section(heading(R.string.record_heading))
        mountPrompt = text(getString(R.string.record_where), sizeSp = 14f, colour = COLOUR_SECONDARY_TEXT)
        mountGroup = RadioGroup(this).apply { orientation = RadioGroup.VERTICAL }
        MountChoice.PRESETS.forEachIndexed { index, preset ->
            mountGroup.addView(mountRadio(index, preset.label))
        }
        mountGroup.addView(mountRadio(MountChoice.OTHER_INDEX, MountChoice.OTHER_LABEL))
        mountField = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(COLOUR_SECONDARY_TEXT)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
            hint = getString(R.string.record_mount_hint)
            setSingleLine()
            // Never pre-filled, and nothing is restored into it. See MountChoice.
            visibility = View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    mountSelection = mountSelection.copy(freeText = s?.toString().orEmpty())
                    render()
                }

                override fun beforeTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
                override fun onTextChanged(s: CharSequence?, a: Int, b: Int, c: Int) = Unit
            })
        }
        mountGroup.setOnCheckedChangeListener { _, checkedId ->
            mountSelection = MountChoice.Selection(
                index = indexOfRadioId(checkedId),
                freeText = mountField.text.toString(),
            )
            render()
        }
        mountHintView = text("", sizeSp = 13f, colour = COLOUR_WARN_TEXT)
        recordButton = Button(this).apply {
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 28f)
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(Color.WHITE)
            minHeight = dp(96)
            setOnClickListener { if (recording) stopCapture() else startCapture() }
        }
        recordStatus = text("", sizeSp = 14f, colour = COLOUR_SECONDARY_TEXT).apply {
            setPadding(0, dp(6), 0, 0)
        }
        s.addView(mountPrompt)
        s.addView(mountGroup)
        s.addView(mountField)
        s.addView(mountHintView)
        s.addView(
            recordButton,
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
                .apply { topMargin = dp(8) },
        )
        s.addView(recordStatus)
        return s
    }

    /**
     * START, ■ STOP, START ANYWAY, or a disabled START with the reason under it.
     *
     * - Everything passes → START, green, the one dominant thing on screen.
     * - The phone check is distrusted → START stays usable but secondary; the check is
     *   the primary action ([Readiness.startIsPrimary]).
     * - Pre-flight found a problem (storage, battery, heat) → the one thing to fix, and
     *   START ANYWAY. The pre-flight has always promised it "warns, never stops you":
     *   a recording with a caveat beats a refusal.
     * - Setup is unfinished (no precise location, Location off, never checked) →
     *   disabled, with the step to do. These are not overridable: capture's foreground
     *   service cannot start without location, and CaptureService refuses a session with
     *   no device profile.
     *
     * While a capture runs the placement question is hidden: the answer is already in
     * the manifest, so changing it here would only make the screen disagree with the log.
     */
    private fun renderRecord(i: Readiness.Inputs) {
        val capturing = recording
        val canRecord = Readiness.canRecord(i) && !PhoneCheck.isRunning
        val showMount = !capturing && canRecord
        for (view in listOf(mountPrompt, mountGroup)) {
            view.visibility = if (showMount) View.VISIBLE else View.GONE
        }
        mountField.visibility = if (showMount && mountSelection.isOther) View.VISIBLE else View.GONE

        val blockedByMount = MountChoice.whyBlocked(mountSelection)
        mountHintView.text = blockedByMount.orEmpty()
        mountHintView.visibility = if (showMount && blockedByMount != null) View.VISIBLE else View.GONE

        val action = RecordAction.resolve(
            i = i,
            recording = capturing,
            phoneCheckRunning = PhoneCheck.isRunning,
            preflightProblems = preflightReport?.stops?.map { it.detail },
            preflightSlow = preflightSlow,
            mountAnswered = blockedByMount == null,
        )
        var status = ""
        var statusColour = COLOUR_SECONDARY_TEXT
        recordButton.isEnabled = action.enabled
        when (action.kind) {
            RecordAction.Kind.STOP -> {
                recordButton.text = getString(R.string.record_stop)
                recordButton.setBackgroundColor(COLOUR_RECORDING)
            }
            RecordAction.Kind.BLOCKED -> {
                recordButton.text = getString(R.string.record_start)
                recordButton.setBackgroundColor(COLOUR_DISABLED)
                action.blockingStep?.let {
                    status = getString(R.string.record_blocked_setup, getString(titleText(it)))
                }
            }
            RecordAction.Kind.WAITING_FOR_PREFLIGHT -> {
                // The checks are milliseconds of work; the "checking" words appear only
                // if they actually outlast PREFLIGHT_SHOW_WAIT_MS, so they never flicker.
                recordButton.text = getString(
                    if (action.sayChecking) R.string.record_checking else R.string.record_start,
                )
                recordButton.setBackgroundColor(COLOUR_DISABLED)
            }
            RecordAction.Kind.START_ANYWAY -> {
                recordButton.text = getString(R.string.record_start_anyway)
                recordButton.setBackgroundColor(if (action.enabled) COLOUR_SETUP else COLOUR_DISABLED)
                status = if (action.problem != null) {
                    getString(R.string.record_problem, action.problem) + "\n" +
                        getString(R.string.record_problem_anyway)
                } else {
                    getString(R.string.record_suspect)
                }
                statusColour = COLOUR_WARN_TEXT
            }
            RecordAction.Kind.START -> {
                recordButton.text = getString(R.string.record_start)
                recordButton.setBackgroundColor(if (action.enabled) COLOUR_READY else COLOUR_DISABLED)
            }
        }
        // A start the record step itself reported as failed wins over everything else.
        (recordState as? StepState.Failed)?.let {
            status = it.message
            statusColour = COLOUR_WARN_TEXT
        }
        recordStatus.text = status
        recordStatus.setTextColor(statusColour)
        recordStatus.visibility = if (status.isEmpty() || capturing) View.GONE else View.VISIBLE
    }

    /**
     * Runs the pre-flight off the main thread and re-renders when it lands.
     *
     * Never blocks the first frame: the screen draws at once with START disabled, and
     * resolves to START, START ANYWAY or the blocking step when the report arrives. On
     * the Pixel 10 that is a few milliseconds — battery, free space, thermal, a provider
     * flag and a 7 kB JSON file — so the "checking" words are only shown if the work
     * outlasts [PREFLIGHT_SHOW_WAIT_MS]. Re-run on every resume, because the rider
     * leaves to turn Location on and the screen must be right when they come back.
     */
    private fun refreshPreflight() {
        if (preflightRunning) {
            preflightAgain = true
            return
        }
        preflightRunning = true
        val showWait = Runnable {
            preflightSlow = true
            render()
        }
        handler.postDelayed(showWait, PREFLIGHT_SHOW_WAIT_MS)
        val hasLocation = granted(Manifest.permission.ACCESS_FINE_LOCATION)
        thread(name = "preflight") {
            val report = runCatching { PreflightCheck.run(this, sessionsDir(), hasLocation) }.getOrNull()
            runOnUiThread {
                handler.removeCallbacks(showWait)
                preflightRunning = false
                preflightSlow = false
                if (isFinishing || isDestroyed) return@runOnUiThread
                // A report that could not be made at all must not block a recording: the
                // pre-flight is advice, so its absence is an empty report.
                preflightReport = report ?: PreflightCheck.Report(emptyList())
                render()
                if (preflightAgain) {
                    preflightAgain = false
                    refreshPreflight()
                }
            }
        }
    }

    private fun mountRadio(index: Int, label: String) = RadioButton(this).apply {
        id = index + MOUNT_RADIO_ID_BASE
        text = label
        setTextColor(Color.WHITE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.MONOSPACE
        // Gloves. The default radio is a 20 dp target in a 48 dp row; this is the row.
        minHeight = dp(56)
    }

    /**
     * A `RadioGroup` with nothing checked reports -1, which is also
     * [MountChoice.NOTHING_PICKED]. The ids are offset off zero so that no real choice
     * can ever collide with it.
     */
    private fun indexOfRadioId(checkedId: Int): Int =
        if (checkedId == View.NO_ID) MountChoice.NOTHING_PICKED else checkedId - MOUNT_RADIO_ID_BASE

    /** Back to unanswered, so the next session is asked as freshly as this one. */
    private fun resetMountChoice() {
        // Both of these fire their listeners, which write to mountSelection. Clear the
        // views first and set the state afterwards, so the result does not depend on
        // what order the framework delivers those callbacks in.
        mountGroup.clearCheck()
        mountField.setText("")
        mountSelection = MountChoice.afterCaptureStarted()
    }

    /**
     * Starts a recording, and leaves a record of having tried either way.
     *
     * **The attempt is written before anything that can fail.** On 2026-11-13 the owner
     * pressed START twice, rode, and found nothing afterwards — no file, no row, no
     * error, and `dumpsys` later showed no capture service had ever run. The absence
     * was the finding and it did not survive the day. So the marker is written here, at
     * the tap, and every path out of this method either hands it to the service or says
     * on it why there is nothing to hand over.
     */
    private fun startCapture() {
        val i = inputs()
        val attemptId = beginAttempt()

        if (!Readiness.canRecord(i) || PhoneCheck.isRunning) {
            abandonAttempt(attemptId, AttemptText.refusal(i), "button pressed while not ready")
            render()
            refreshSessions()
            return
        }
        // Decoded here rather than only checked for, because CaptureService refuses a
        // profile it cannot decode — and when it does, its "capturing" flag is left set
        // (see RESULT.md), so the screen would claim a recording that is not happening.
        val profileFile = PhoneCheck.profileFile(this)
        if (PhoneCheck.storedProfile(this) == null) {
            abandonAttempt(attemptId, AttemptFailure.NO_DEVICE_PROFILE, "no stored device profile")
            recordState = StepState.Failed(getString(R.string.record_no_profile))
            render()
            refreshSessions()
            return
        }
        val profile = profileFile.readText()

        // The button is disabled until this is answered, so reaching here unanswered
        // would be a bug in the gate rather than a rider mistake. Checked anyway: the
        // one thing worse than blocking a session is recording one that lies about
        // where the phone was.
        val mount = MountChoice.mountNote(mountSelection) ?: run {
            abandonAttempt(attemptId, AttemptFailure.NOT_READY, "phone placement unanswered")
            render()
            refreshSessions()
            return
        }

        // Pre-flight is advice, already on screen as START ANYWAY when it found
        // something; it is re-run here only so the technical log records what was true
        // at the moment of starting.
        preflight()

        try {
            startForegroundService(
                Intent(this, CaptureService::class.java).apply {
                    putExtra(CaptureService.EXTRA_ATTEMPT_ID, attemptId)
                    putExtra(CaptureService.EXTRA_DEVICE_PROFILE, profile)
                    putExtra(CaptureService.EXTRA_MOUNT_NOTE, mount)
                    // Who rode, on what — the only manifest field the phone can set besides
                    // the mount. Absent when the rider skipped the question.
                    setup.riderLabel?.let { putExtra(CaptureService.EXTRA_VEHICLE_ID, it) }
                },
            )
        } catch (e: Exception) {
            // Android 12+ refuses a foreground service started from the background, and
            // throws rather than failing quietly. Before this, the screen went on to say
            // RECORDING and the rider rode.
            abandonAttempt(
                attemptId, AttemptFailure.SERVICE_NOT_STARTED,
                "${e.javaClass.simpleName}: ${e.message ?: "no detail"}",
            )
            recordState = StepState.Failed(getString(R.string.start_failed_status))
            log("\nCOULD NOT START: ${e.javaClass.simpleName}: ${e.message}")
            render()
            refreshSessions()
            return
        }
        recordState = StepState.Running()
        justStopped = false
        startRequestedAtMs = SystemClock.elapsedRealtime()
        watchForAStartThatNeverHappens(attemptId)
        // Echo the placement back, so a wrong answer is visible in the log now rather
        // than in a manifest three weeks later.
        log("\nCapturing. Phone: $mount. Rider: ${setup.riderLabel ?: "(not given)"}")
        // The next session gets asked where the phone is, even ten minutes later in the
        // same suit. That is the whole point of A5.
        resetMountChoice()
        // The service sets its start time on the main thread after this message; give
        // it a moment before the banner reads it.
        handler.postDelayed({ render(); startTimer(); refreshSessions() }, 300L)
        render()
    }

    /**
     * Writes the marker that says a recording was asked for, and returns its id.
     *
     * The id is also the name the session log will take, so the marker and the log it
     * becomes are one row in the list rather than two. Returned even if the write
     * failed: the service must still name its log something, and a phone whose storage
     * will not take 80 bytes has a pre-flight problem that is already on screen.
     */
    private fun beginAttempt(): String {
        val now = System.currentTimeMillis()
        val id = SimpleDateFormat(SessionCatalog.NAME_PATTERN, Locale.ROOT).format(now)
        if (CaptureAttempts.begin(sessionsDir(), id, now) == null) {
            log("\nCould not write the attempt marker for $id.")
        }
        return id
    }

    /** Says on the marker why this tap produced no recording. */
    private fun abandonAttempt(id: String, failure: AttemptFailure, detail: String) {
        CaptureAttempts.update(sessionsDir(), id, AttemptStage.FAILED, failure, detail)
        log("\nNOT RECORDING: $failure ($detail)")
    }

    /**
     * Catches the failure that has no error at all: the service that never comes up.
     *
     * Everything else announces itself — a thrown exception, a dead writer, a refused
     * sensor. A service that is simply never started by the platform announces nothing,
     * and that is what 2026-11-13 looks like from the app's side: START pressed, screen
     * says RECORDING, and `dumpsys` shows no foreground service ever ran. Three seconds
     * is far longer than the service takes to set its start time (300 ms is enough for
     * the banner) and far shorter than a session.
     */
    private fun watchForAStartThatNeverHappens(attemptId: String) {
        handler.postDelayed(
            {
                val neverStarted = CaptureService.captureStartElapsedNanos == 0L &&
                    CaptureService.lastCaptureFailure == null &&
                    recordState is StepState.Running
                startRequestedAtMs = 0L
                if (neverStarted) {
                    abandonAttempt(
                        attemptId, AttemptFailure.SERVICE_NOT_STARTED,
                        "no capture service ${START_WATCHDOG_MS / 1000} s after START",
                    )
                    recordState = StepState.Failed(getString(R.string.start_failed_status))
                    handler.removeCallbacks(timerTick)
                    // Three seconds is long enough for the phone to be in a pocket, so
                    // the screen is not where this is found out.
                    CaptureService.notifyCaptureFailed(
                        this@LegacyMainActivity,
                        getString(R.string.attempt_service_not_started),
                    )
                    render()
                    refreshSessions()
                }
            },
            START_WATCHDOG_MS,
        )
    }

    private fun stopCapture() {
        startRequestedAtMs = 0L
        startService(Intent(this, CaptureService::class.java).apply { action = CaptureService.ACTION_STOP })
        recordState = StepState.Done("")
        justStopped = true
        handler.removeCallbacks(timerTick)
        log("\nStopped.")
        // The writer closes the file on its own thread; list again once it has.
        handler.postDelayed({ render(); refreshSessions(); refreshPreflight() }, 400L)
        handler.postDelayed({ refreshSessions() }, 2_000L)
        render()
        refreshSessions()
    }

    /**
     * Makes the record step say what the service is actually doing, when the activity
     * notices the capture is no longer running but the screen still thinks it is. A
     * capture that died is reported as a failure, with the reason, because a green
     * "Saved" over an empty log is how an afternoon gets thrown away unnoticed.
     */
    private fun reconcileWithService() {
        val failure = CaptureService.lastCaptureFailure
        if (failure != null) {
            recordState = StepState.Idle
            justStopped = false
            log("\nCAPTURE FAILED\n  $failure\n  The session file holds nothing usable.")
        } else {
            recordState = StepState.Done("")
            justStopped = true
        }
        resetMountChoice()
        refreshSessions()
    }

    private fun startTimer() {
        handler.removeCallbacks(timerTick)
        handler.post(timerTick)
    }

    // ── Sessions section ──────────────────────────────────────────────────────────────

    private fun buildSessionsSection(): LinearLayout {
        val s = section(heading(R.string.sessions_heading))
        sendAllButton = button("") { sendAll() }.apply { visibility = View.GONE }
        styleButton(sendAllButton, primary = false)
        sessionsStatus = text("", sizeSp = 13f, colour = COLOUR_WARN_TEXT).apply { visibility = View.GONE }
        sessionsList = LinearLayout(this).apply { orientation = LinearLayout.VERTICAL }
        sessionsMapNote = text(getString(R.string.sessions_map_note), sizeSp = 14f, colour = COLOUR_SECONDARY_TEXT)
        s.addView(sendAllButton)
        s.addView(sessionsStatus)
        s.addView(sessionsList)
        s.addView(sessionsMapNote)
        return s
    }

    private fun refreshSessions() {
        sessionsList.removeAllViews()
        val catalog = SessionCatalog.ofDirectory(sessionsDir(), ZoneId.systemDefault())
        // A marker whose recording holds data has done its job. Never while a capture
        // is running: that marker is the only thing that would survive the phone being
        // killed mid-ride, which is precisely when it is needed.
        if (!recording) {
            for (name in catalog.staleAttempts) File(sessionsDir(), name).delete()
        }
        val sendable = catalog.entries.filter { !it.isEmpty }

        sendAllButton.visibility = if (sendable.size >= 2) View.VISIBLE else View.GONE
        sendAllButton.text = getString(R.string.sessions_send_all, sendable.size)
        sendAllButton.isEnabled = !recording && !sharing

        sessionsMapNote.visibility = if (sendable.isEmpty()) View.GONE else View.VISIBLE
        if (catalog.entries.isEmpty() && catalog.unreadable.isEmpty()) {
            sessionsList.addView(text(getString(R.string.sessions_empty), sizeSp = 16f, colour = COLOUR_SECONDARY_TEXT))
            return
        }
        if (recording) {
            sessionsList.addView(text(getString(R.string.sessions_stop_to_send), sizeSp = 13f, colour = COLOUR_SECONDARY_TEXT))
        }
        for (entry in catalog.entries) {
            sessionsList.addView(buildSessionRow(entry))
            sessionsList.addView(divider())
        }
        for (name in catalog.unreadable) {
            sessionsList.addView(
                text(getString(R.string.session_unreadable, name), sizeSp = 13f, colour = COLOUR_WARN_TEXT),
            )
        }
    }

    private fun buildSessionRow(entry: SessionEntry): LinearLayout {
        val zone = ZoneId.systemDefault()
        val file = File(sessionsDir(), entry.fileName)
        val sizeText = sizeLabel(entry.sizeBytes)
        val durationText = if (entry.durationSeconds > 0L) {
            "%d min %02d s".format(entry.durationSeconds / 60, entry.durationSeconds % 60)
        } else {
            getString(R.string.session_duration_unknown)
        }

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, dp(10), 0, dp(10))
        }
        row.addView(text(entry.label(zone), sizeSp = 16f, colour = Color.WHITE, bold = true))
        val attempt = entry.attempt
        row.addView(
            text(
                when {
                    // A recording the rider started that saved nothing. It says so in
                    // its own words, with the reason when anything managed to record
                    // one — a row with no explanation is still better than no row.
                    attempt != null ->
                        getString(R.string.session_no_data, getString(AttemptText.reason(attempt)))
                    // Empty sessions from a crash must be visibly different, in words as
                    // well as colour. They are listed, never hidden.
                    entry.isEmpty -> getString(R.string.session_empty)
                    else -> getString(R.string.session_details, durationText, sizeText)
                },
                sizeSp = 14f,
                colour = if (entry.isEmpty) COLOUR_WARN_TEXT else COLOUR_SECONDARY_TEXT,
            ),
        )
        // The technical half, behind Rider tools: an exception or a provider name helps
        // whoever is debugging it and means nothing to the rider.
        if (toolsOpen) {
            AttemptText.detail(attempt)?.let {
                row.addView(text(it, sizeSp = 12f, colour = COLOUR_SECONDARY_TEXT))
            }
        }

        // SEND is the reason this list exists, so it is the dominant button. MAP is the
        // one thing a stranger would want to look at afterwards. Delete is last, smaller
        // in effect than it looks: it always asks first. All three are disabled while a
        // capture runs, because the newest file is the one being written.
        val idle = !recording && !sharing
        val actions = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(6), 0, 0)
        }
        fun add(button: Button, weight: Float) = actions.addView(
            button,
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight).apply {
                marginEnd = dp(8)
            },
        )
        if (!entry.isEmpty) {
            val send = button(getString(R.string.session_send)) {}.apply { isEnabled = idle }
            send.setOnClickListener { send(listOf(file), entry.label(zone), send) }
            styleButton(send, primary = true)
            add(send, 1.4f)
            val save = button(getString(R.string.session_save)) {}.apply { isEnabled = idle }
            save.setOnClickListener { save(file, entry.label(zone), save) }
            add(save, 1f)
            add(button(getString(R.string.session_map)) { openMap(entry) }.apply { isEnabled = idle }, 1f)
        }
        add(button(getString(R.string.session_delete)) { confirmDelete(entry) }.apply { isEnabled = idle }, 1f)
        row.addView(actions)

        // The rider's own view of a session. Behind Rider tools because a city ride
        // opened in a track debrief reads as nonsense to the friend who rode it.
        if (toolsOpen && !entry.isEmpty) {
            val status = text("", sizeSp = 14f, colour = COLOUR_LIVE).apply { visibility = View.GONE }
            row.addView(button(getString(R.string.tools_debrief)) { openDebrief(entry) })
            row.addView(status)
            // Tapping the row dumps the summary and laps into the technical log.
            row.setOnClickListener { openSession(entry, status) }
        }
        return row
    }

    private fun sizeLabel(bytes: Long) = "%.1f MB".format(bytes / 1_048_576.0)

    /**
     * Deletes one recording, after saying exactly which and that it cannot be undone.
     *
     * Exists because a full phone was otherwise a dead end: pre-flight stops below
     * ~512 MB free, and without delete the only way out for a non-technical rider was to
     * uninstall, which destroys every recording. Send, then delete, is the loop that keeps
     * the app usable on someone else's phone. One at a time, always confirmed — there is
     * deliberately no delete-all for one mis-tap to fire.
     */
    private fun confirmDelete(entry: SessionEntry) {
        if (recording) return
        val zone = ZoneId.systemDefault()
        val file = File(sessionsDir(), entry.fileName)
        android.app.AlertDialog.Builder(this)
            .setTitle(if (entry.isAttemptOnly) R.string.delete_attempt_title else R.string.delete_title)
            .setMessage(
                if (entry.isAttemptOnly) {
                    // "Send it first" would be nonsense here: there is nothing to send.
                    getString(R.string.delete_attempt_body, entry.label(zone))
                } else {
                    getString(R.string.delete_body, entry.label(zone), sizeLabel(entry.sizeBytes))
                },
            )
            .setPositiveButton(R.string.delete_confirm) { _, _ ->
                if (recording) return@setPositiveButton
                val deleted = file.delete() || !file.exists()
                SessionCache.forget(file.absolutePath)
                log("\nDeleted ${file.name}: $deleted")
                if (!deleted) showSessionsStatus(getString(R.string.delete_failed, entry.label(zone)))
                refreshSessions()
                refreshPreflight()
            }
            .setNegativeButton(R.string.delete_keep, null)
            .show()
    }

    private fun sendAll() {
        val zone = ZoneId.systemDefault()
        val sendable = SessionCatalog.ofDirectory(sessionsDir(), zone).entries.filter { !it.isEmpty }
        if (sendable.isEmpty()) return
        val label = if (sendable.size == 1) {
            sendable.first().label(zone)
        } else {
            "${sendable.size} × " + sendable.last().label(zone) + " … " + sendable.first().label(zone)
        }
        send(sendable.map { File(sessionsDir(), it.fileName) }, label, sendAllButton)
    }

    /**
     * Copies [files] (newest first) for sending and opens the system share sheet.
     *
     * The copy runs off the main thread: a 40 MB log, or a zip of several, is a second
     * or two of disk work. The rider picks the destination; nothing here names one.
     */
    private fun send(files: List<File>, label: String, button: Button) {
        if (sharing || recording) return
        sharing = true
        val oldText = button.text
        button.text = getString(R.string.session_preparing)
        button.isEnabled = false
        sessionsStatus.visibility = View.GONE
        val who = listOfNotNull(setup.riderLabel, "${Build.MANUFACTURER} ${Build.MODEL}").joinToString(", ")
        val subject = getString(R.string.share_subject, who, label)
        thread(name = "share-prepare") {
            val prepared = runCatching { SessionShare.prepare(this, files, subject) }
            runOnUiThread {
                sharing = false
                button.text = oldText
                if (isFinishing || isDestroyed) return@runOnUiThread
                prepared
                    .onSuccess { p ->
                        log("\nSending ${p.file.name} (${p.file.length()} bytes)")
                        try {
                            startActivity(SessionShare.chooser(this, p, getString(R.string.share_chooser_title)))
                        } catch (_: ActivityNotFoundException) {
                            showSessionsStatus(getString(R.string.share_no_app))
                        }
                    }
                    .onFailure { showSessionsStatus(getString(R.string.share_failed, it.message ?: it.javaClass.simpleName)) }
                refreshSessions()
                render()
            }
        }
    }

    /**
     * Writes one recording wherever the rider picks, through the system file picker.
     *
     * SEND cannot do this. Measured on a Pixel 10 on 2026-11-13: **no file manager
     * registers for `ACTION_SEND` with `application/octet-stream`** — `pm
     * query-activities` returns messaging, mail and cloud apps only, with Files by
     * Google and DocumentsUI both installed and neither offering itself. So the share
     * sheet has no "save to this phone" entry at all, and a rider who wants the file on
     * their own storage rather than through someone else's app had no route. `SAVE` is
     * that route: `ACTION_CREATE_DOCUMENT` is answered by the picker, not by share
     * targets, so it does not depend on what is installed.
     *
     * The copy [SessionShare.prepare] makes is reused, so the saved file carries the
     * same [ui.ShareName] a sent one does and the two are the same bytes.
     */
    private fun save(file: File, label: String, button: Button) {
        if (sharing || recording) return
        sharing = true
        val oldText = button.text
        button.text = getString(R.string.session_preparing)
        button.isEnabled = false
        sessionsStatus.visibility = View.GONE
        val who = listOfNotNull(setup.riderLabel, "${Build.MANUFACTURER} ${Build.MODEL}").joinToString(", ")
        val subject = getString(R.string.share_subject, who, label)
        thread(name = "save-prepare") {
            val prepared = runCatching { SessionShare.prepare(this, listOf(file), subject) }
            runOnUiThread {
                sharing = false
                button.text = oldText
                if (isFinishing || isDestroyed) return@runOnUiThread
                prepared
                    .onSuccess { p ->
                        pendingSave = p.file
                        try {
                            startActivityForResult(
                                Intent(Intent.ACTION_CREATE_DOCUMENT)
                                    .addCategory(Intent.CATEGORY_OPENABLE)
                                    .setType(p.mimeType)
                                    .putExtra(Intent.EXTRA_TITLE, p.file.name),
                                REQUEST_SAVE,
                            )
                        } catch (_: ActivityNotFoundException) {
                            pendingSave = null
                            showSessionsStatus(getString(R.string.save_chooser_unavailable))
                        }
                    }
                    .onFailure { showSessionsStatus(getString(R.string.share_failed, it.message ?: it.javaClass.simpleName)) }
                refreshSessions()
                render()
            }
        }
    }

    /**
     * The file picker's answer. The copy is streamed on a background thread: these are
     * one to forty megabytes, and the main thread is the one drawing the screen.
     */
    override fun onActivityResult(requestCode: Int, resultCode: Int, data: Intent?) {
        super.onActivityResult(requestCode, resultCode, data)
        if (requestCode != REQUEST_SAVE) return
        val source = pendingSave
        pendingSave = null
        val target = data?.data
        // A cancelled picker is not a failure and says nothing.
        if (resultCode != Activity.RESULT_OK || target == null) return
        if (source == null || !source.isFile) {
            showSessionsStatus(getString(R.string.save_failed, "the prepared copy is gone"))
            return
        }
        thread(name = "save-write") {
            val result = runCatching {
                contentResolver.openOutputStream(target)?.use { out ->
                    source.inputStream().use { it.copyTo(out) }
                } ?: error("the picker gave nothing to write to")
            }
            runOnUiThread {
                if (isFinishing || isDestroyed) return@runOnUiThread
                result
                    .onSuccess {
                        log("\nSaved ${source.name} (${source.length()} bytes)")
                        showSessionsStatus(getString(R.string.save_done, source.name))
                    }
                    .onFailure {
                        showSessionsStatus(
                            getString(R.string.save_failed, it.message ?: it.javaClass.simpleName),
                        )
                    }
            }
        }
    }

    private fun showSessionsStatus(message: String) {
        sessionsStatus.text = message
        sessionsStatus.visibility = View.VISIBLE
    }

    // ── Rider tools ───────────────────────────────────────────────────────────────────

    private fun buildToolsSection(): LinearLayout {
        val s = section()
        toolsToggle = button(getString(R.string.tools_show)) {
            toolsOpen = !toolsOpen
            toolsBody.visibility = if (toolsOpen) View.VISIBLE else View.GONE
            toolsToggle.text = getString(if (toolsOpen) R.string.tools_hide else R.string.tools_show)
            refreshSessions()
        }
        s.addView(toolsToggle)

        toolsBody = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            visibility = View.GONE
        }
        preflightStatus = text("", sizeSp = 13f, colour = COLOUR_SECONDARY_TEXT).apply { visibility = View.GONE }
        toolsBody.addView(button(getString(R.string.tools_preflight)) { runPreflight() })
        toolsBody.addView(preflightStatus)

        mapsButton = button(getString(R.string.tools_maps)) { downloadTrackMaps() }
        mapsStatus = text("", sizeSp = 13f, colour = COLOUR_SECONDARY_TEXT).apply { visibility = View.GONE }
        toolsBody.addView(mapsButton)
        toolsBody.addView(text(getString(R.string.tools_maps_why), sizeSp = 12f, colour = COLOUR_SECONDARY_TEXT))
        toolsBody.addView(mapsStatus)

        toolsBody.addView(
            button(getString(R.string.tools_checklist)) {
                startActivity(Intent(this, ChecklistActivity::class.java))
            },
        )
        toolsBody.addView(button(getString(R.string.step_check_again)) { runPhoneCheck() })

        toolsBody.addView(
            text(getString(R.string.tools_log_heading), sizeSp = 14f, colour = Color.WHITE, bold = true).apply {
                setPadding(0, dp(12), 0, dp(4))
            },
        )
        logView = TextView(this).apply {
            setTextColor(Color.GREEN)
            typeface = Typeface.MONOSPACE
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setTextIsSelectable(true)
        }
        toolsBody.addView(logView)
        s.addView(toolsBody)
        return s
    }

    private fun runPreflight() {
        val report = preflight()
        val lines = { level: PreflightCheck.Level ->
            report.items.filter { it.level == level }.joinToString("\n") { "${it.label}: ${it.detail}" }
        }
        preflightStatus.text = when {
            !report.isGo -> getString(R.string.tools_preflight_stop, lines(PreflightCheck.Level.STOP))
            report.worst == PreflightCheck.Level.WARN ->
                getString(R.string.tools_preflight_warn, lines(PreflightCheck.Level.WARN))
            else -> getString(R.string.tools_preflight_go)
        }
        preflightStatus.setTextColor(if (report.worst == PreflightCheck.Level.OK) COLOUR_DONE_TEXT else COLOUR_WARN_TEXT)
        preflightStatus.visibility = View.VISIBLE
    }

    /**
     * Fetch and cache the satellite imagery for every track this phone holds.
     *
     * The one thing that has to happen *before* a trackday rather than at one: the
     * backdrop comes over the network and the circuits this app is for have a bar of
     * signal at best. Framed on the track rather than on a session, so one fetch covers
     * every session of the day ([BackdropFrame]). A build with no token
     * says so and does nothing.
     */
    private fun downloadTrackMaps() {
        if (mapsWorker?.isAlive == true) return
        fun show(message: String, ok: Boolean) {
            mapsStatus.text = message
            mapsStatus.setTextColor(if (ok) COLOUR_DONE_TEXT else COLOUR_WARN_TEXT)
            mapsStatus.visibility = View.VISIBLE
        }
        if (!Backdrop.hasToken()) {
            show(getString(R.string.tools_maps_no_token), false)
            return
        }
        val tracks = TrackStore(this).all()
            .mapNotNull { track -> BackdropFrame.trackBounds(track)?.let { track to it } }
        if (tracks.isEmpty()) {
            show(getString(R.string.tools_maps_no_tracks), false)
            return
        }
        show(getString(R.string.tools_maps_running), true)
        mapsButton.isEnabled = false
        mapsWorker = thread(name = "track-maps") {
            val done = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for ((track, bounds) in tracks) {
                Backdrop.fetch(this, bounds)
                    .onSuccess { done += track.name }
                    .onFailure { failed += "${track.name}: ${it.message}" }
            }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                mapsButton.isEnabled = true
                if (failed.isEmpty()) {
                    show(getString(R.string.tools_maps_done, done.size, done.joinToString(", ")), true)
                } else {
                    show(failed.joinToString("\n"), false)
                }
            }
        }
    }

    /**
     * Opens a session into the technical log: summarises it and times its laps against
     * the nearest bundled track. Off the main thread because a session can be tens of
     * megabytes and lap detection is not instant.
     */
    private fun openSession(entry: SessionEntry, statusView: TextView) {
        val file = File(sessionsDir(), entry.fileName)
        statusView.text = getString(R.string.opening)
        statusView.visibility = View.VISIBLE
        thread(name = "open-session") {
            val summary = runCatching { summarise(file) }.getOrElse { "could not read: ${it.message}" }
            val laps = runCatching { timeLaps(file) }.getOrElse { "could not time: ${it.message}" }
            runOnUiThread {
                statusView.visibility = View.GONE
                log("\n=== ${entry.fileName} ===")
                log("SUMMARY\n$summary\nLAPS\n$laps")
            }
        }
    }

    private fun openDebrief(entry: SessionEntry) {
        startActivity(
            Intent(this, DebriefActivity::class.java).putExtra(
                DebriefActivity.EXTRA_SESSION_PATH,
                File(sessionsDir(), entry.fileName).absolutePath,
            ),
        )
    }

    private fun openMap(entry: SessionEntry) {
        startActivity(
            Intent(this, MapActivity::class.java).putExtra(
                MapActivity.EXTRA_SESSION_PATH,
                File(sessionsDir(), entry.fileName).absolutePath,
            ),
        )
    }

    // ── Checks and reports (technical log) ────────────────────────────────────────────

    /**
     * What would stop this session recording, said before it matters. Run from the
     * tools button and again automatically on Start.
     */
    private fun preflight(): PreflightCheck.Report {
        val report = PreflightCheck.run(this, sessionsDir(), granted(Manifest.permission.ACCESS_FINE_LOCATION))
        log("\nPRE-FLIGHT")
        log(report.render())
        return report
    }

    private fun sessionsDir() = File(getExternalFilesDir(null), "sessions")

    /**
     * The probe's findings in the terms that actually decide things. Everything here
     * maps to a question in docs/11-engineering.html §3.1.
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

    private fun timeLaps(file: File): String {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull()
            ?: return "  no usable GNSS fixes — nothing to time"

        // Proximity picks the nearest, which is wrong if you are nowhere near any of
        // them — so say which was chosen and how far away it was, rather than quietly
        // timing a session against a circuit in another city. The choosing lives in
        // :core, because the phone and the replay harness have to agree about it.
        val match = TrackMatch.nearest(TrackStore(this).all(), first.geo)
            ?: return "  no bundled track has a start/finish line"
        val track = match.track

        return buildString {
            appendLine("  track: ${track.name} (%.1f km from your first fix)".format(match.distanceKm))
            if (match.warning.isNotBlank()) appendLine("  ${match.warning}")
            // The frame carries the circuit's length, which is the floor on what can
            // count as a lap (ADR 0015).
            val result = LapDetector.detect(
                session,
                track.startFinish!!,
                TrackFrame.of(track, session.frame),
            )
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

    private fun showStoredProfile() {
        val profile = PhoneCheck.storedProfile(this)
        if (profile == null) {
            log("No device profile yet. Run the phone check before capturing.")
            return
        }
        loggedResult = PhoneCheck.lastResult
        log(describe(profile))
    }

    // ── Small helpers ─────────────────────────────────────────────────────────────────

    private fun granted(permission: String) = checkSelfPermission(permission) == PackageManager.PERMISSION_GRANTED

    private fun locationServicesOn(): Boolean =
        runCatching { (getSystemService(Context.LOCATION_SERVICE) as LocationManager).isLocationEnabled }
            .getOrDefault(true)

    private fun ignoringBatteryOptimisations(): Boolean =
        runCatching { (getSystemService(Context.POWER_SERVICE) as PowerManager).isIgnoringBatteryOptimizations(packageName) }
            .getOrDefault(false)

    private fun openAppSettings() =
        launch(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))

    private fun openNotificationSettings() =
        launch(Intent(Settings.ACTION_APP_NOTIFICATION_SETTINGS).putExtra(Settings.EXTRA_APP_PACKAGE, packageName))
            .also { if (!it) openAppSettings() }

    /** Starts a settings screen; false if this phone does not have that one. */
    private fun launch(intent: Intent): Boolean = try {
        startActivity(intent)
        true
    } catch (_: ActivityNotFoundException) {
        false
    }

    private fun log(message: String) {
        logView.append(message + "\n")
    }

    private fun dp(value: Int): Int = (value * resources.displayMetrics.density).toInt()

    /**
     * Every piece of text on this screen. Monospace, as this app has always been: a
     * utility read in Indian daylight. Never smaller than [MIN_TEXT_SP], in `sp` so the
     * system font size still applies — 13 sp monospace was a developer's size.
     */
    private fun text(value: String, sizeSp: Float, colour: Int, bold: Boolean = false) = TextView(this).apply {
        text = value
        setTextColor(colour)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, maxOf(sizeSp, MIN_TEXT_SP))
        setTypeface(Typeface.MONOSPACE, if (bold) Typeface.BOLD else Typeface.NORMAL)
        setLineSpacing(0f, 1.1f)
    }

    /** At least 52 dp tall — gloves, sunlight, a hurry — and spaced from its neighbours. */
    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        isAllCaps = false
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 16f)
        typeface = Typeface.MONOSPACE
        minHeight = dp(52)
        layoutParams = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT,
        ).apply { topMargin = dp(4); bottomMargin = dp(4) }
        setOnClickListener { onClick() }
    }

    /**
     * One primary action per screen. The primary is filled and bold; everything else is
     * the outlined default. Called again whenever which button is primary changes.
     */
    private fun styleButton(button: Button, primary: Boolean) {
        if (primary) {
            button.setBackgroundColor(if (button.isEnabled) COLOUR_PRIMARY else COLOUR_DISABLED)
            button.setTextColor(Color.WHITE)
            button.setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        } else {
            button.setBackgroundColor(COLOUR_SECONDARY_BUTTON)
            button.setTextColor(Color.WHITE)
            button.setTypeface(Typeface.MONOSPACE, Typeface.NORMAL)
        }
    }

    private fun divider() = View(this).apply {
        setBackgroundColor(Color.DKGRAY)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1)
    }

    private companion object {
        const val REQUEST_LOCATION = 1
        const val REQUEST_NOTIFICATIONS = 2
        const val REQUEST_SAVE = 3

        /**
         * Below this a progress indicator reads as a flicker rather than as feedback, so
         * the "checking" state is only shown once the pre-flight has outlasted it.
         */
        const val PREFLIGHT_SHOW_WAIT_MS = 200L

        /**
         * How long after START to decide the capture service is never coming.
         *
         * Long enough that a loaded phone is not called a failure — the service sets
         * its start time in milliseconds, and the banner already waits 300 ms for it —
         * and short enough that the rider finds out before they put the phone away.
         */
        const val START_WATCHDOG_MS = 3_000L

        /**
         * Offsets the mount radios' view ids off zero and off `View.NO_ID`, since
         * `RadioGroup` reports -1 for "nothing checked", which is also
         * [MountChoice.NOTHING_PICKED].
         */
        const val MOUNT_RADIO_ID_BASE = 0x7D0

        // Six banner states, six looks. Colour is never the only difference — each has
        // its own symbol and words — but at arm's length in sunlight it is the first.
        val COLOUR_SETUP = Color.rgb(0x8A, 0x5A, 0x00)
        val COLOUR_CHECKING = Color.rgb(0x0D, 0x47, 0xA1)
        val COLOUR_READY = Color.rgb(0x1B, 0x5E, 0x20)
        val COLOUR_RECORDING = Color.rgb(0xC6, 0x28, 0x28)
        val COLOUR_FAILED = Color.rgb(0x5A, 0x00, 0x00)
        val COLOUR_DISABLED = Color.rgb(0x42, 0x42, 0x42)
        val COLOUR_PRIMARY = Color.rgb(0x15, 0x65, 0xC0)
        val COLOUR_SECONDARY_BUTTON = Color.rgb(0x30, 0x30, 0x30)

        // Text on black, each at 4.5:1 or better: secondary #B0B0B0 is ~10:1, the hint
        // #9E9E9E ~8:1, green and amber well above. COLOUR_SECONDARY_TEXT was replaced everywhere.
        val COLOUR_DONE_TEXT = Color.rgb(0x81, 0xC7, 0x84)
        val COLOUR_WARN_TEXT = Color.rgb(0xFF, 0xD5, 0x4F)
        val COLOUR_SECONDARY_TEXT = Color.rgb(0xB0, 0xB0, 0xB0)
        val COLOUR_HINT_TEXT = Color.rgb(0x9E, 0x9E, 0x9E)

        /** Cyan for values that change while you look: the recording clock. */
        val COLOUR_LIVE = Color.rgb(0x80, 0xDE, 0xEA)

        const val MIN_TEXT_SP = 14f
    }
}
