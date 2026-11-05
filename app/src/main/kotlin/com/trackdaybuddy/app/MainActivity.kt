package com.trackdaybuddy.app

import android.Manifest
import android.app.Activity
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.graphics.Typeface
import android.os.Build
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.SystemClock
import android.text.Editable
import android.text.TextWatcher
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.RadioButton
import android.widget.RadioGroup
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.app.ui.MountChoice
import com.trackdaybuddy.app.ui.StepState
import com.trackdaybuddy.app.ui.elapsedLabel
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.lap.MicroSectors
import com.trackdaybuddy.core.session.SessionCatalog
import com.trackdaybuddy.core.session.SessionEntry
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionSummarizer
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.time.ZoneId
import kotlin.concurrent.thread

/**
 * Phase 0's throwaway capture screen.
 *
 * Deliberately crude: plain framework views, no androidx, no design. Its only jobs are
 * to run the capability probe and to record a log we can pull off the phone and replay
 * on the desktop. The real UI is phase 9 (docs/11-engineering.html §7), and building it
 * now would mean designing against capabilities we have not measured yet.
 *
 * Three tabs replace the original pile of buttons:
 *  - Actions: numbered steps in the order a tester uses them, with per-step state.
 *  - Logs: the existing terminal-style text area, unchanged.
 *  - Sessions: every recorded session, newest first, each openable.
 */
public class MainActivity : Activity() {

    // ── Output log (shared across tabs; Logs tab shows it directly) ──────────────────

    private lateinit var logView: TextView

    // ── Actions tab widgets ───────────────────────────────────────────────────────────
    private lateinit var mapsButtonView: Button
    private lateinit var mapsStatusView: TextView
    private var mapsWorker: Thread? = null

    /**
     * Where the phone is, this session. One tap for the usual answers.
     *
     * Never pre-filled and never restored — see [MountChoice] for what pre-filling it
     * cost on 2026-11-01.
     */
    private lateinit var mountGroup: RadioGroup

    /** Only for [MountChoice.OTHER_LABEL]; hidden otherwise. */
    private lateinit var mountField: EditText

    /** Why Record is disabled, when it is. */
    private lateinit var mountHintView: TextView

    /** The answer so far. Starts, and returns to, unanswered. */
    private var mountSelection: MountChoice.Selection = MountChoice.unanswered()

    /** Shown under the Record button while a capture is running, e.g. "00:04:12". */
    private lateinit var timerLabel: TextView

    private lateinit var probeButtonView: Button
    private lateinit var probeStatusView: TextView

    private lateinit var preflightButtonView: Button
    private lateinit var preflightStatusView: TextView

    private lateinit var recordButtonView: Button
    private lateinit var recordStatusView: TextView

    // ── Tab containers ────────────────────────────────────────────────────────────────

    /**
     * Scrollable, which it was not until step 4 pushed it past the bottom of a Note 10.
     *
     * The tab is four steps and two buttons now, and a button a rider cannot reach is
     * a feature that does not exist — the status line under *Download track maps* was
     * off screen, so there was no way to tell whether it had worked.
     */
    private lateinit var actionsContainer: ScrollView
    private lateinit var logsContainer: ScrollView
    private lateinit var sessionsContainer: LinearLayout
    private lateinit var sessionsListView: LinearLayout

    // ── Step state ────────────────────────────────────────────────────────────────────

    private var probeState: StepState = StepState.Idle
    private var preflightState: StepState = StepState.Idle
    private var recordState: StepState = StepState.Idle

    // ── Timer ─────────────────────────────────────────────────────────────────────────

    private val timerHandler = Handler(Looper.getMainLooper())
    private val timerTick = object : Runnable {
        override fun run() {
            val startNanos = CaptureService.captureStartElapsedNanos
            if (startNanos != 0L) {
                val elapsedMs = (SystemClock.elapsedRealtimeNanos() - startNanos) / 1_000_000L
                timerLabel.text = elapsedLabel(elapsedMs)
                timerLabel.visibility = android.view.View.VISIBLE
                timerHandler.postDelayed(this, 500L)
            } else {
                timerLabel.visibility = android.view.View.GONE
                timerHandler.removeCallbacks(this)
                // The service can end a capture without being asked — the writer dies,
                // the session is over. The screen must follow it rather than keep
                // offering a Stop button for something that already stopped.
                if (recordState.isRunning) reconcileWithService()
            }
        }
    }

    /**
     * Makes the record step say what the service is actually doing.
     *
     * Called whenever the activity notices the capture is no longer running but the
     * screen still thinks it is. A capture that died is reported as a failure, with the
     * reason, because a green "Stopped" over an empty log is how an afternoon gets
     * thrown away without anyone noticing.
     */
    private fun reconcileWithService() {
        val failure = CaptureService.lastWriterFailure
        if (failure != null) {
            applyRecordState(StepState.Failed("Capture failed — nothing recorded"))
            log("\nCAPTURE FAILED\n  $failure\n  The session file holds nothing usable.")
        } else {
            applyRecordState(StepState.Done("Stopped — see Sessions tab"))
        }
        // However this capture ended, the next one is a new session and gets asked
        // where the phone is again.
        resetMountChoice()
        refreshSessions()
    }

    // ── Preflight state ───────────────────────────────────────────────────────────────

    private var lastPreflightWarningMs = 0L

    // ── Activity lifecycle ────────────────────────────────────────────────────────────

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setContentView(buildLayout())
        requestPermissionsIfNeeded()
        showStoredProfile()
        // If a capture was already running when the activity was (re)created, restore UI.
        if (CaptureService.captureStartElapsedNanos != 0L) {
            applyRecordState(StepState.Running("Capturing…"))
            startTimer()
        } else if (CaptureService.lastWriterFailure != null) {
            // The capture died while this screen did not exist. Say so on sight.
            reconcileWithService()
        }
    }

    override fun onResume() {
        super.onResume()
        // The Sessions tab is cheap to refresh; it only touches the directory listing.
        refreshSessions()
    }

    override fun onDestroy() {
        timerHandler.removeCallbacks(timerTick)
        super.onDestroy()
    }

    // ── Layout ────────────────────────────────────────────────────────────────────────

    private fun buildLayout(): ViewGroup {
        val root = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setBackgroundColor(Color.BLACK)
        }

        // Header: title + build version
        root.addView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setPadding(32, 48, 32, 8)
                addView(
                    TextView(this@MainActivity).apply {
                        text = "trackday-buddy · phase 0"
                        setTextColor(Color.WHITE)
                        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 18f)
                        gravity = Gravity.CENTER
                    },
                )
                addView(
                    TextView(this@MainActivity).apply {
                        text = BuildConfig.VERSION_NAME
                        setTextColor(Color.GRAY)
                        setTypeface(Typeface.MONOSPACE)
                        setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
                        gravity = Gravity.CENTER
                    },
                )
            },
        )

        // Tab row
        val tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(32, 8, 32, 0)
        }
        val tabActions = tabButton("Actions") { showTab(0) }
        val tabLogs = tabButton("Logs") { showTab(1) }
        val tabSessions = tabButton("Sessions") { showTab(2) }
        tabRow.addView(tabActions, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tabRow.addView(tabLogs, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        tabRow.addView(tabSessions, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        root.addView(tabRow)

        // Tab content
        actionsContainer = ScrollView(this).apply { addView(buildActionsTab()) }
        logsContainer = buildLogsTab()
        sessionsContainer = buildSessionsTab()

        root.addView(actionsContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        root.addView(logsContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))
        root.addView(sessionsContainer, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f,
        ))

        showTab(0)
        return root
    }

    private fun tabButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setTypeface(Typeface.MONOSPACE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setOnClickListener { onClick() }
    }

    private fun showTab(index: Int) {
        actionsContainer.visibility = if (index == 0) android.view.View.VISIBLE else android.view.View.GONE
        logsContainer.visibility = if (index == 1) android.view.View.VISIBLE else android.view.View.GONE
        sessionsContainer.visibility = if (index == 2) android.view.View.VISIBLE else android.view.View.GONE
    }

    // ── Actions tab ───────────────────────────────────────────────────────────────────

    private fun buildActionsTab(): LinearLayout {
        val tab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }

        // Step 1 — Probe
        probeButtonView = button("Run capability probe") { runProbe() }
        probeStatusView = statusLabel()
        tab.addView(buildStepLayout(
            "1", "Check this phone",
            "Once per phone, outdoors with a clear view of the sky. " +
                "Takes up to two and a half minutes. Nothing else works until this has run.",
            probeButtonView, probeStatusView,
        ))

        tab.addView(divider())

        // Step 2 — Pre-flight
        preflightButtonView = button("Pre-flight check") { runPreflight() }
        preflightStatusView = statusLabel()
        tab.addView(buildStepLayout(
            "2", "Before you ride",
            "Checks permissions, GPS, storage, battery and heat. Warns about problems; never stops you.",
            preflightButtonView, preflightStatusView,
        ))

        tab.addView(divider())

        // Step 3 — Record (mount choice + button + timer)
        mountGroup = RadioGroup(this).apply {
            orientation = RadioGroup.VERTICAL
        }
        MountChoice.PRESETS.forEachIndexed { index, preset ->
            mountGroup.addView(mountRadio(index, preset.label))
        }
        mountGroup.addView(mountRadio(MountChoice.OTHER_INDEX, MountChoice.OTHER_LABEL))
        mountField = EditText(this).apply {
            setTextColor(Color.WHITE)
            setHintTextColor(Color.GRAY)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
            hint = "where is it? e.g. jacket inside pocket, backpack"
            setSingleLine()
            // Never pre-filled, and nothing is restored into it. See MountChoice.
            visibility = android.view.View.GONE
            addTextChangedListener(object : TextWatcher {
                override fun afterTextChanged(s: Editable?) {
                    mountSelection = mountSelection.copy(freeText = s?.toString().orEmpty())
                    renderMountChoice()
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
            renderMountChoice()
        }
        timerLabel = TextView(this).apply {
            setTextColor(Color.CYAN)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 24f)
            gravity = Gravity.CENTER
            visibility = android.view.View.GONE
        }
        recordButtonView = button("Start capture") { handleRecordButton() }
        recordStatusView = statusLabel()

        // Assemble step 3 manually so we can splice in mount + timer above the button.
        val step3 = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }
        step3.addView(stepNumberedHeading("3", "Record"))
        step3.addView(stepSubtext(
            "Where is the phone, this session? Asked every time and never remembered — " +
                "a session that does not honestly say how the phone was carried cannot " +
                "be compared with any other, and placement is the biggest thing we get " +
                "wrong.",
        ))
        mountHintView = TextView(this).apply {
            setTextColor(Color.YELLOW)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
            setPadding(0, 2, 0, 4)
        }
        step3.addView(mountGroup)
        step3.addView(mountField)
        step3.addView(mountHintView)
        step3.addView(recordButtonView)
        step3.addView(timerLabel)
        step3.addView(recordStatusView)
        tab.addView(step3)
        renderMountChoice()

        tab.addView(divider())

        // Step 4 — Download the imagery, at home, where there is signal.
        mapsButtonView = button("Download track maps") { downloadTrackMaps() }
        mapsStatusView = statusLabel()
        tab.addView(buildStepLayout(
            "4", "Before you leave the house",
            "Downloads the satellite picture behind each track's map. A paddock has no " +
                "signal; once this has run the map works there anyway. Do it on wi-fi.",
            mapsButtonView, mapsStatusView,
        ))

        tab.addView(
            button("Trackday checklist") {
                startActivity(Intent(this, ChecklistActivity::class.java))
            },
        )
        tab.addView(
            TextView(this).apply {
                text = "What to do at the track, in order. Tick as you go."
                setTextColor(Color.GRAY)
                setTypeface(Typeface.MONOSPACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, 0, 0, 8)
            },
        )

        tab.addView(divider())

        // Footer pointing at Sessions tab — not a button.
        tab.addView(
            TextView(this).apply {
                text = "Results are in the Sessions tab \u2192"
                setTextColor(Color.GRAY)
                setTypeface(Typeface.MONOSPACE)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                setPadding(0, 8, 0, 0)
            },
        )

        return tab
    }


    /**
     * Fetch and cache the satellite imagery for every track this phone holds.
     *
     * This is the one thing that has to happen *before* a trackday rather than at one.
     * The backdrop comes over the network, and the circuits this app is for have a bar
     * of signal at best — so the picture is only ever going to be there if it was
     * downloaded somewhere else. Framing it on the track rather than on a session is
     * what makes that possible at all: the file does not depend on which session is
     * being looked at, so one fetch here covers every session of the day
     * ([com.trackdaybuddy.core.map.BackdropFrame]).
     */
    private fun showMapsState(state: StepState) {
        renderStepState(mapsButtonView, mapsStatusView, "Download track maps", state)
    }

    private fun downloadTrackMaps() {
        if (mapsWorker?.isAlive == true) return
        if (!Backdrop.hasToken()) {
            showMapsState(StepState.Failed("This build has no Mapbox token."))
            return
        }
        val tracks = TrackStore(this).all()
            .mapNotNull { track -> BackdropFrame.trackBounds(track)?.let { track to it } }
        if (tracks.isEmpty()) {
            showMapsState(StepState.Failed("No track on this phone has a shape to draw yet."))
            return
        }

        showMapsState(StepState.Running("Downloading"))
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
                showMapsState(
                    if (failed.isEmpty()) {
                        StepState.Done("${done.size} on this phone: ${done.joinToString(", ")}")
                    } else {
                        StepState.Failed(failed.joinToString("\n"))
                    },
                )
            }
        }
    }

    /**
     * Creates a status label for a step. Initially hidden; shown when the step is done or failed.
     * Separate from [buildStepLayout] so callers can reference the view independently.
     */
    private fun statusLabel() = TextView(this).apply {
        setTypeface(Typeface.MONOSPACE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, 4, 0, 0)
        visibility = android.view.View.GONE
    }



    /** Assembles a standard step block (for steps 1 and 2 which need no extras). */
    private fun buildStepLayout(
        number: String,
        heading: String,
        subtext: String,
        btn: Button,
        status: TextView,
    ): LinearLayout = LinearLayout(this).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(0, 8, 0, 8)
        addView(stepNumberedHeading(number, heading))
        addView(stepSubtext(subtext))
        addView(btn)
        addView(status)
    }

    private fun stepNumberedHeading(number: String, heading: String) = TextView(this).apply {
        text = "$number.  $heading"
        setTextColor(Color.WHITE)
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 15f)
    }

    private fun stepSubtext(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.LTGRAY)
        setTypeface(Typeface.MONOSPACE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        setPadding(0, 2, 0, 6)
    }

    private fun divider() = TextView(this).apply {
        setBackgroundColor(Color.DKGRAY)
        val lp = LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 1,
        ).apply { setMargins(0, 8, 0, 8) }
        layoutParams = lp
    }

    // ── Mount choice ──────────────────────────────────────────────────────────────────

    private fun mountRadio(index: Int, label: String) = RadioButton(this).apply {
        id = index + MOUNT_RADIO_ID_BASE
        text = label
        setTextColor(Color.WHITE)
        setTypeface(Typeface.MONOSPACE)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        // Gloves. The default radio is a 20 dp target in a 48 dp row; this is the row.
        minHeight = (56 * resources.displayMetrics.density).toInt()
    }

    /**
     * A `RadioGroup` with nothing checked reports -1, which is also
     * [MountChoice.NOTHING_PICKED]. The ids are offset off zero so that no real choice
     * can ever collide with it.
     */
    private fun indexOfRadioId(checkedId: Int): Int =
        if (checkedId == android.view.View.NO_ID) {
            MountChoice.NOTHING_PICKED
        } else {
            checkedId - MOUNT_RADIO_ID_BASE
        }

    /**
     * Makes the Record button match the answer.
     *
     * The button is **disabled** until the question is answered, rather than being
     * tappable and then refusing. A button that takes a press and complains is one a
     * rider learns to press twice; a button that is plainly not ready is a button that
     * says what to do next. The reason is spelled out beside it either way, because a
     * disabled control with no explanation is just a broken one.
     *
     * While a capture runs the choice is locked: the note is already in the manifest,
     * so changing it here would only make the screen disagree with the log.
     */
    private fun renderMountChoice() {
        val capturing = recordState.isRunning
        mountField.visibility =
            if (mountSelection.isOther) android.view.View.VISIBLE else android.view.View.GONE
        for (i in 0 until mountGroup.childCount) {
            mountGroup.getChildAt(i).isEnabled = !capturing
        }
        mountField.isEnabled = !capturing

        if (capturing) {
            mountHintView.visibility = android.view.View.GONE
            return
        }
        val blocked = MountChoice.whyBlocked(mountSelection)
        recordButtonView.isEnabled = blocked == null && recordState.isActionable
        mountHintView.text = blocked.orEmpty()
        mountHintView.visibility =
            if (blocked == null) android.view.View.GONE else android.view.View.VISIBLE
    }

    /** Back to unanswered, so the next session is asked as freshly as this one. */
    private fun resetMountChoice() {
        // Both of these fire their listeners, which write to mountSelection. Clear the
        // views first and set the state afterwards, so the result does not depend on
        // what order the framework delivers those callbacks in.
        mountGroup.clearCheck()
        mountField.setText("")
        mountSelection = MountChoice.afterCaptureStarted()
        renderMountChoice()
    }

    // ── Step state rendering ──────────────────────────────────────────────────────────

    private fun applyProbeState(state: StepState) {
        probeState = state
        renderStepState(probeButtonView, probeStatusView, "Run capability probe", state)
    }

    private fun applyPreflightState(state: StepState) {
        preflightState = state
        renderStepState(preflightButtonView, preflightStatusView, "Pre-flight check", state)
    }

    /**
     * Capture is the one step whose Running state is not "wait".
     *
     * Every other step runs for seconds and finishes by itself, so disabling its button
     * while it works is right. A capture runs until a rider ends it, which makes the
     * moment it is running the only moment its button matters. On 2026-10-29 it was
     * rendered like all the others — greyed out, labelled "⟳ Capturing…" — and a
     * session recorded for sixty-eight minutes with no way to stop it from the app.
     */
    private fun applyRecordState(state: StepState) {
        recordState = state
        renderStepState(
            recordButtonView,
            recordStatusView,
            idleLabel = "Start capture",
            state = state,
            runningLabel = "■  Stop capture",
        )
        // renderStepState re-enables the button for every non-Running state, so the
        // mount gate has to be re-applied after it or an unanswered session becomes
        // recordable again the moment any other step reports.
        renderMountChoice()
    }

    /**
     * Applies [state] to a button + status label pair.
     *
     * [Done] and [Failed] are deliberately shaped differently: Done is green with a
     * "✓" prefix; Failed is red with a "✗" prefix. Colour alone is not enough to
     * distinguish them at arm's length in sunlight, so shape (the symbol) and text
     * (the label) differ too — as the brief requires.
     *
     * [runningLabel] is for a step that is stopped rather than waited for: given one,
     * Running keeps the button enabled and shows that label instead of a spinner.
     */
    private fun renderStepState(
        btn: Button,
        statusView: TextView,
        idleLabel: String,
        state: StepState,
        runningLabel: String? = null,
    ) {
        when (state) {
            is StepState.Idle -> {
                btn.text = idleLabel
                btn.isEnabled = true
                statusView.visibility = android.view.View.GONE
            }
            is StepState.Running -> {
                btn.text = when {
                    runningLabel != null -> runningLabel
                    state.note.isNotEmpty() -> "⟳  ${state.note}"
                    else -> "⟳  Working…"
                }
                btn.isEnabled = runningLabel != null
                statusView.visibility = android.view.View.GONE
            }
            is StepState.Done -> {
                btn.text = idleLabel
                btn.isEnabled = true
                statusView.text = "✓  ${state.message}"
                statusView.setTextColor(Color.GREEN)
                statusView.visibility = android.view.View.VISIBLE
            }
            is StepState.Failed -> {
                btn.text = "↺  Retry"
                btn.isEnabled = true
                statusView.text = "✗  ${state.message}"
                statusView.setTextColor(Color.RED)
                statusView.visibility = android.view.View.VISIBLE
            }
        }
    }

    // ── Logs tab ──────────────────────────────────────────────────────────────────────

    private fun buildLogsTab(): ScrollView {
        logView = TextView(this).apply {
            setTextColor(Color.GREEN)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            setPadding(32, 16, 32, 16)
        }
        return ScrollView(this).apply {
            setBackgroundColor(Color.BLACK)
            addView(logView)
        }
    }

    // ── Sessions tab ──────────────────────────────────────────────────────────────────

    private fun buildSessionsTab(): LinearLayout {
        val tab = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
        }
        sessionsListView = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(32, 16, 32, 16)
        }
        tab.addView(ScrollView(this).apply {
            addView(sessionsListView)
        }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.MATCH_PARENT,
        ))
        return tab
    }

    private fun refreshSessions() {
        sessionsListView.removeAllViews()
        val catalog = SessionCatalog.ofDirectory(sessionsDir(), ZoneId.systemDefault())

        if (catalog.entries.isEmpty() && catalog.unreadable.isEmpty()) {
            sessionsListView.addView(
                TextView(this).apply {
                    text = "No sessions yet.\nFiles land in ${sessionsDir().absolutePath}"
                    setTextColor(Color.GRAY)
                    setTypeface(Typeface.MONOSPACE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                },
            )
            return
        }

        for (entry in catalog.entries) {
            sessionsListView.addView(buildSessionRow(entry))
            sessionsListView.addView(divider())
        }

        for (name in catalog.unreadable) {
            sessionsListView.addView(
                TextView(this).apply {
                    text = "? $name"
                    setTextColor(Color.YELLOW)
                    setTypeface(Typeface.MONOSPACE)
                    setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                    setPadding(0, 4, 0, 4)
                },
            )
        }
    }

    private fun buildSessionRow(entry: SessionEntry): LinearLayout {
        val zone = ZoneId.systemDefault()
        val labelText = entry.label(zone)
        val sizeText = "%.1f MB".format(entry.sizeBytes / 1_048_576.0)
        val durationText = if (entry.durationSeconds > 0L) {
            "%dm %02ds".format(entry.durationSeconds / 60, entry.durationSeconds % 60)
        } else {
            "--:--"
        }
        // Empty sessions from the SecurityException crash must be visibly different.
        // Colour alone is not enough; the label is also "(empty)" in text.
        val emptyMarker = if (entry.isEmpty) "  (empty)" else ""

        val row = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(0, 8, 0, 8)
        }

        val mainLine = TextView(this).apply {
            text = "$labelText$emptyMarker"
            setTextColor(if (entry.isEmpty) Color.YELLOW else Color.WHITE)
            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 14f)
        }
        val detailLine = TextView(this).apply {
            text = "$durationText  ·  $sizeText"
            setTextColor(Color.GRAY)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
        }

        // Status shown while a session is being opened (lap detection is not instant).
        val rowStatus = TextView(this).apply {
            setTextColor(Color.CYAN)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, 11f)
            visibility = android.view.View.GONE
        }

        row.addView(mainLine)
        row.addView(detailLine)
        row.addView(rowStatus)

        // Empty sessions cannot be opened; marking them is what they exist to do.
        if (!entry.isEmpty) {
            row.setOnClickListener {
                openSession(entry, rowStatus)
            }
            // Tapping the row dumps raw output into the Logs tab, which is a developer
            // tool. The debrief is the screen a rider reads, so it gets a button of its
            // own rather than being something you discover.
            row.addView(
                LinearLayout(this).apply {
                    orientation = LinearLayout.HORIZONTAL
                    addView(
                        button("Debrief") { openDebrief(entry) }.apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                    // The map answers a different question from the debrief: not "how
                    // did I ride" but "is this track file right". It is the only way
                    // to catch a start/finish in the wrong place.
                    addView(
                        button("Map") { openMap(entry) }.apply {
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 12f)
                        },
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                    )
                },
            )
        }

        return row
    }

    /**
     * Opens a session: summarises it and times its laps against the nearest bundled
     * track. Runs off the main thread because a session can be tens of megabytes and
     * lap detection is not instant.
     */
    private fun openSession(entry: SessionEntry, statusView: TextView) {
        val file = File(sessionsDir(), entry.fileName)
        statusView.text = "Opening…"
        statusView.visibility = android.view.View.VISIBLE

        Thread {
            val summary = runCatching { summarise(file) }
                .getOrElse { "could not read: ${it.message}" }
            val laps = runCatching { timeLaps(file) }
                .getOrElse { "could not time: ${it.message}" }
            val combined = "SUMMARY\n$summary\nLAPS\n$laps"
            runOnUiThread {
                statusView.visibility = android.view.View.GONE
                log("\n=== ${entry.fileName} ===")
                log(combined)
                showTab(1) // Switch to Logs so the output is visible
            }
        }.start()
    }

    /** Opens the rider-facing debrief for a session. The work happens in there. */
    private fun openDebrief(entry: SessionEntry) {
        startActivity(
            Intent(this, DebriefActivity::class.java).putExtra(
                DebriefActivity.EXTRA_SESSION_PATH,
                File(sessionsDir(), entry.fileName).absolutePath,
            ),
        )
    }

    /** Opens the map for a session: the track, the ride on it, and the timing gates. */
    private fun openMap(entry: SessionEntry) {
        startActivity(
            Intent(this, MapActivity::class.java).putExtra(
                MapActivity.EXTRA_SESSION_PATH,
                File(sessionsDir(), entry.fileName).absolutePath,
            ),
        )
    }

    // ── Button helpers ────────────────────────────────────────────────────────────────

    private fun button(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setOnClickListener { onClick() }
    }

    // ── Step actions ──────────────────────────────────────────────────────────────────

    private fun runProbe() {
        if (!hasLocationPermission()) {
            log("Location permission is required before the probe can see GNSS.")
            requestPermissionsIfNeeded()
            applyProbeState(StepState.Failed("No location permission"))
            return
        }
        applyProbeState(StepState.Running("Stand outside with a clear view of the sky"))
        log("Probing. Stand outside with a clear view of the sky.")
        log("It waits for GNSS to acquire, then measures for ${PROBE_SECONDS}s.\n")

        CapabilityProbe(this).run(
            observationSeconds = PROBE_SECONDS,
            firstFixTimeoutSeconds = PROBE_FIX_TIMEOUT_SECONDS,
            listener = object : CapabilityProbe.Listener {
                override fun onProgress(message: String) = runOnUiThread {
                    log(message)
                    applyProbeState(StepState.Running(message))
                }

                override fun onComplete(profile: DeviceProfile) = runOnUiThread {
                    profileFile().writeText(
                        DeviceProfile.json.encodeToString(DeviceProfile.serializer(), profile),
                    )
                    val summary = describe(profile)
                    log("\n$summary")
                    log("\nSaved to ${profileFile().absolutePath}")
                    applyProbeState(StepState.Done("Profile saved — see Logs for details"))
                }
            },
        )
    }

    private fun runPreflight() {
        val report = preflight()
        if (report.isGo) {
            applyPreflightState(StepState.Done("All clear"))
        } else {
            applyPreflightState(StepState.Failed("Problems found — see Logs"))
        }
    }

    private fun handleRecordButton() {
        if (recordState is StepState.Running) {
            stopCapture()
        } else {
            startCapture()
        }
    }

    private fun startCapture() {
        if (!hasLocationPermission()) {
            log("Location permission is required to capture.")
            applyRecordState(StepState.Failed("No location permission"))
            return
        }
        val profile = profileFile().takeIf { it.isFile }?.readText()
        if (profile == null) {
            log("Run the capability probe first — a session without a device profile is not replayable.")
            applyRecordState(StepState.Failed("No device profile — run step 1 first"))
            return
        }

        val report = preflight()
        if (!report.isGo) {
            // Not a refusal: a rider who wants the session anyway gets it, with the
            // warning on record. But they are told before, not after.
            log("Pre-flight found problems. Tap Record again within 10 s to record anyway.")
            if (System.currentTimeMillis() - lastPreflightWarningMs > PREFLIGHT_OVERRIDE_MS) {
                lastPreflightWarningMs = System.currentTimeMillis()
                applyRecordState(StepState.Failed("Pre-flight problems — tap again within 10 s to override"))
                return
            }
        }

        // The button is disabled until this is answered, so reaching here unanswered
        // would be a bug in the gate rather than a rider mistake. Checked anyway: the
        // one thing worse than blocking a session is recording one that lies about
        // where the phone was.
        val mount = MountChoice.mountNote(mountSelection)
        if (mount == null) {
            log("Say where the phone is first — without it the session cannot be compared with any other.")
            applyRecordState(StepState.Failed(MountChoice.whyBlocked(mountSelection).orEmpty()))
            return
        }

        val intent = Intent(this, CaptureService::class.java).apply {
            putExtra(CaptureService.EXTRA_DEVICE_PROFILE, profile)
            putExtra(CaptureService.EXTRA_MOUNT_NOTE, mount)
        }
        startForegroundService(intent)
        applyRecordState(StepState.Running("Capturing…"))
        // Echo the placement back, so a wrong answer is visible now rather than in a
        // manifest three weeks later.
        log("\nCapturing. Phone: $mount")
        log("Screen can go off. Stop from here when you come in.")
        startTimer()
    }

    private fun stopCapture() {
        startService(
            Intent(this, CaptureService::class.java).apply { action = CaptureService.ACTION_STOP },
        )
        applyRecordState(StepState.Done("Stopped — see Sessions tab"))
        // The next session gets asked where the phone is, even if it is the same
        // paddock, the same suit and ten minutes later. That is the whole point of A5.
        resetMountChoice()
        timerHandler.removeCallbacks(timerTick)
        timerLabel.visibility = android.view.View.GONE
        log("\nStopped.")
        refreshSessions()
    }

    private fun startTimer() {
        timerHandler.removeCallbacks(timerTick)
        timerHandler.post(timerTick)
    }

    // ── Existing checks and reports ───────────────────────────────────────────────────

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
            // count as a lap (ADR 0015). Without it the detector derives that floor
            // from its own crossings and a missed one raises the bar for the next.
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

    // ── Misc ──────────────────────────────────────────────────────────────────────────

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
        logView.append(message + "\n")
    }

    private companion object {
        const val REQUEST_PERMISSIONS = 1

        /** Measurement window, started at the first fix rather than at launch. */
        const val PROBE_SECONDS = 30

        /** A cold GNSS start outdoors can take a minute. Give it two. */
        const val PROBE_FIX_TIMEOUT_SECONDS = 120

        /** How long a pre-flight warning stays overridable by tapping Record again. */
        const val PREFLIGHT_OVERRIDE_MS = 10_000L

        /**
         * Offsets the mount radios' view ids off zero and off `View.NO_ID`.
         *
         * `RadioGroup` reports -1 for "nothing checked", which is also
         * [MountChoice.NOTHING_PICKED], so a real choice must never be able to produce
         * either value.
         */
        const val MOUNT_RADIO_ID_BASE = 0x7D0
    }
}
