package com.trackdaybuddy.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.content.Intent
import android.widget.Button
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import java.io.File
import kotlin.concurrent.thread

/**
 * The debrief, on the phone, after the session.
 *
 * The first screen in this app a rider reads rather than operates. Everything on it is
 * decided in [DebriefScreen], which has no Android types and is tested on the JVM; this
 * class turns that into views and does nothing else.
 *
 * The pipeline runs on a background thread. A twenty-minute session is 1.5 million
 * records and several seconds of work, and an ANR on the one screen a rider opens in
 * the paddock would be the worst possible place for one.
 */
public class DebriefActivity : Activity() {

    private lateinit var content: LinearLayout
    private lateinit var tabRow: LinearLayout
    private lateinit var lapTabButton: Button
    private lateinit var rawTabButton: Button
    private var worker: Thread? = null

    /**
     * Which tab is showing.
     *
     * Two, and the split is not cosmetic. **Lap data is what a rider reads**: times,
     * gaps, and one lap at a time. **Raw data is what an engineer reads**: the capture
     * report, the suppressed metric table, the limitations. Both were one page, which
     * meant the lap times a rider came for sat four screens below a paragraph about
     * what the pipeline could not do.
     */
    private enum class Tab { LAPS, RAW }

    private var tab = Tab.LAPS

    /** Kept so switching tabs re-renders instead of re-reading thirteen megabytes. */
    private var screen: DebriefScreen? = null

    private var sessionPath: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PAD, PAD, PAD, PAD)
        }
        lapTabButton = tabButton("Lap data") { show(Tab.LAPS) }
        rawTabButton = tabButton("Raw data") { show(Tab.RAW) }
        tabRow = LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(PAD, PAD, PAD, 0)
            visibility = android.view.View.GONE
            addView(lapTabButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            addView(rawTabButton, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        }
        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(Color.BLACK)
                addView(tabRow)
                addView(
                    ScrollView(this@DebriefActivity).apply {
                        addView(
                            content,
                            ViewGroup.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                ViewGroup.LayoutParams.WRAP_CONTENT,
                            ),
                        )
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
            },
        )

        val path = intent.getStringExtra(EXTRA_SESSION_PATH)
        if (path == null) {
            render(DebriefScreen.Failed("", "No session was passed to this screen."))
            return
        }

        sessionPath = path
        val file = File(path)
        render(DebriefScreen.Loading(file.name))
        worker = thread(name = "debrief") {
            val screen = runCatching { buildScreen(file) }.getOrElse {
                // Logged, not just shown. A message in a TextView cannot be pulled off
                // the phone, and the one time this fired the stack trace was gone —
                // the whole lesson of ADR 0007 applied to a screen instead of a
                // capture: a failure that cannot be diagnosed is a failure that
                // repeats.
                Log.e(TAG, "debrief failed for ${file.name}", it)
                DebriefScreen.Failed(
                    file.name,
                    "That session could not be read.",
                    "${it::class.simpleName}: ${it.message ?: "no message"}\n" +
                        "Pull the detail with: adb logcat -s $TAG",
                )
            }
            runOnUiThread { if (!isFinishing) render(screen) }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker?.interrupt()
    }

    // ── the work ──────────────────────────────────────────────────────────────────────

    private fun buildScreen(file: File): DebriefScreen {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull()
            ?: return DebriefScreen.Failed(
                file.name,
                "No usable GNSS fixes in this session, so there is nothing to time.",
                "Check it recorded under open sky, and that the phone had a fix before you set off.",
            )

        // A missing track is not a failure. It used to be — no track, or a track with
        // no start/finish, short-circuited to an error screen, so two commutes holding
        // 700,000 good records each read as if the capture had failed. Both are now
        // ordinary: the pipeline describes the ride and says what it could not time.
        val match = TrackMatch.nearest(TrackStore(this).all(), first.geo)
        val result = DebriefPipeline.run(session, match?.track, MetricExposure.IN_USE)

        // Kept so tapping a lap opens its page immediately. A rider between sessions
        // should not wait out an ingest per lap.
        SessionCache.put(SessionCache.Entry(file.path, session, match, result))

        return DebriefScreen.of(file.name, match, result, session)
    }


    // ── the views ─────────────────────────────────────────────────────────────────────

    private fun show(which: Tab) {
        tab = which
        screen?.let { render(it) }
    }

    private fun render(screen: DebriefScreen) {
        this.screen = screen
        content.removeAllViews()
        when (screen) {
            is DebriefScreen.Loading -> {
                tabRow.visibility = android.view.View.GONE
                content.addView(title(screen.sessionName))
                content.addView(body("Reading the session…"))
            }
            is DebriefScreen.Failed -> {
                tabRow.visibility = android.view.View.GONE
                content.addView(title(screen.sessionName))
                content.addView(body(screen.reason, Color.rgb(255, 120, 120)))
                if (screen.suggestion.isNotBlank()) content.addView(body(screen.suggestion, Color.GRAY))
            }
            is DebriefScreen.Ready -> {
                tabRow.visibility = android.view.View.VISIBLE
                lapTabButton.alpha = if (tab == Tab.LAPS) 1f else 0.45f
                rawTabButton.alpha = if (tab == Tab.RAW) 1f else 0.45f
                if (tab == Tab.LAPS) renderLaps(screen) else renderReady(screen)
            }
        }
    }

    // ── the lap tab ───────────────────────────────────────────────────────────────────

    /**
     * Times, gaps, and a way into one lap.
     *
     * The ordering is the rider's: what they did, then each lap, then the one sentence
     * that explains an empty table. Everything about *why* a number is missing lives on
     * the other tab, because at a trackday the answer to "why is this blank" is almost
     * always "you have not ridden enough yet" and it does not need four paragraphs.
     */
    private fun renderLaps(screen: DebriefScreen.Ready) {
        content.addView(title(screen.trackName))
        content.addView(body(screen.sessionName, Color.GRAY, SMALL))

        renderTrust(screen)

        if (screen.tiles.isNotEmpty()) content.addView(tileRow(screen.tiles))

        renderThings(screen)

        if (screen.lapTable.isEmpty()) {
            content.addView(heading("NO LAPS HERE"))
            content.addView(
                body(
                    // In order of how much each one knows. The trust verdict is the
                    // most specific thing that can be said when it has fired, and it
                    // replaces the guess this screen used to make — "you never crossed
                    // the start/finish line" — about a session nothing ever timed.
                    screen.noTrackHere.ifBlank {
                        screen.trust.headline.ifBlank { "Nothing timed this ride into laps." }
                    },
                    Color.rgb(255, 190, 90),
                ),
            )
            content.addView(heading("WHAT YOU RODE ANYWAY"))
            for (line in screen.ride) content.addView(row(line.label, line.value))
            return
        }

        content.addView(heading("LAPS  ·  TAP ONE"))
        content.addView(lapHeader())
        for (lap in screen.lapTable) {
            content.addView(lapRow(lap, screen.lapTable.size))
            if (lap.note.isNotBlank()) {
                content.addView(body("        ${lap.note}", Color.rgb(255, 190, 90), SMALL))
            }
        }

        content.addView(heading("THE WHOLE SESSION"))
        for (line in screen.ride) content.addView(row(line.label, line.value))
    }

    private fun tileRow(tiles: List<DebriefScreen.Tile>) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 24, 0, 8)
        for (tile in tiles) {
            addView(
                LinearLayout(this@DebriefActivity).apply {
                    orientation = LinearLayout.VERTICAL
                    gravity = Gravity.CENTER
                    addView(
                        TextView(this@DebriefActivity).apply {
                            text = tile.value
                            setTextColor(Color.WHITE)
                            setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 19f)
                            gravity = Gravity.CENTER
                        },
                    )
                    addView(
                        TextView(this@DebriefActivity).apply {
                            text = tile.label
                            setTextColor(Color.GRAY)
                            setTypeface(Typeface.MONOSPACE)
                            setTextSize(TypedValue.COMPLEX_UNIT_SP, 10f)
                            gravity = Gravity.CENTER
                        },
                    )
                },
                LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
            )
        }
    }

    private fun lapHeader() = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        setPadding(0, 0, 0, 6)
        addCell("LAP", 0.7f, Color.GRAY, SMALL)
        addCell("TIME", 1.5f, Color.GRAY, SMALL)
        addCell("Δ BEST", 1.2f, Color.GRAY, SMALL)
        addCell("TOP", 0.8f, Color.GRAY, SMALL)
        addCell("DIST", 1.2f, Color.GRAY, SMALL)
    }

    private fun lapRow(lap: DebriefScreen.LapRow, total: Int) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        // A tap target a gloved hand can hit. The rows are read standing up.
        setPadding(0, 14, 0, 14)
        val colour = when {
            lap.isBest -> GOOD
            !lap.isClean -> Color.rgb(255, 190, 90)
            else -> Color.WHITE
        }
        addCell("${lap.number}", 0.7f, Color.GRAY, BODY)
        addCell(lap.time, 1.5f, colour, LARGE, Typeface.BOLD)
        addCell(lap.deltaToBest.ifBlank { "best" }, 1.2f, if (lap.isBest) GOOD else Color.GRAY, BODY)
        addCell(lap.topSpeed, 0.8f, Color.WHITE, BODY)
        addCell(lap.distance, 1.2f, Color.WHITE, BODY)
        isClickable = true
        setOnClickListener { openLap(lap, total) }
    }

    private fun LinearLayout.addCell(
        text: String,
        weight: Float,
        colour: Int,
        size: Float,
        style: Int = Typeface.NORMAL,
    ) {
        addView(
            TextView(this@DebriefActivity).apply {
                this.text = text
                setTextColor(colour)
                setTypeface(Typeface.MONOSPACE, style)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            },
            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, weight),
        )
    }

    private fun openLap(lap: DebriefScreen.LapRow, total: Int) {
        startActivity(
            Intent(this, LapDetailActivity::class.java)
                .putExtra(LapDetailActivity.EXTRA_SESSION_PATH, sessionPath)
                .putExtra(LapDetailActivity.EXTRA_LAP_INDEX, lap.lapIndex)
                .putExtra(LapDetailActivity.EXTRA_LAP_POSITION, lap.number)
                .putExtra(LapDetailActivity.EXTRA_LAP_TOTAL, total),
        )
    }

    private fun tabButton(label: String, onClick: () -> Unit) = Button(this).apply {
        text = label
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setOnClickListener { onClick() }
    }

    /**
     * The trust verdict, above everything, or nothing at all.
     *
     * It goes before "THIS SESSION RECORDED" deliberately. A rider's first question is
     * whether the phone worked, and on 2026-11-01 the answer to that question was yes
     * — it recorded 706 fixes — while the lap times underneath were fiction. So when
     * the receiver's own numbers say the session cannot be timed, that is the first
     * thing on the page, in red, with the measured reasons under it
     * (docs/17-first-trackday-rca.html F6).
     */
    private fun renderTrust(screen: DebriefScreen.Ready) {
        if (screen.trust.headline.isBlank()) return
        content.addView(
            heading(
                if (screen.trust.canTimeLaps) "READ THIS FIRST" else "THIS SESSION CANNOT BE TIMED",
            ),
        )
        content.addView(
            body(
                screen.trust.headline,
                if (screen.trust.canTimeLaps) Color.rgb(255, 190, 90) else FAILED,
                LARGE,
            ),
        )
        for (reason in screen.trust.reasons) {
            content.addView(body("·  $reason", Color.GRAY, SMALL))
        }
    }

    /**
     * The three findings — the product, and the whole reason for the app.
     *
     * On the **Lap data** tab, because that is the one a rider reads. Until 2026-12-05
     * this block lived in [renderReady], which draws the *Raw data* tab: the capture
     * report, the suppressed metric table, the limitations. So the coaching was behind
     * the engineer's tab and nobody riding would ever have found it. `tdb debrief`
     * printed all three for the same session while the phone showed none, which is how
     * it was caught — and there is no test that could have caught it, because both tabs
     * render the same correct [DebriefScreen.Ready].
     *
     * Above the lap table on purpose: P5 is three findings beating forty charts, and a
     * finding below a six-row table is a chart.
     */
    private fun renderThings(screen: DebriefScreen.Ready) {
        if (screen.things.isEmpty() && screen.nothingToShow.isBlank()) return
        content.addView(heading("THREE THINGS"))
        if (screen.things.isEmpty()) {
            content.addView(body(screen.nothingToShow, Color.GRAY))
        }
        for ((i, thing) in screen.things.withIndex()) {
            content.addView(body("${i + 1}.  ${thing.headline}", Color.WHITE, LARGE))
            content.addView(body("      ${thing.detail}", Color.GRAY, SMALL))
            if (thing.isUnvalidated) {
                content.addView(body("      " + UNVALIDATED_NOTE, Color.rgb(255, 190, 90), SMALL))
            }
        }
    }

    private fun renderReady(screen: DebriefScreen.Ready) {
        content.addView(title(screen.trackName))
        content.addView(body(screen.sessionName, Color.GRAY, SMALL))
        if (screen.trackWarning.isNotBlank()) {
            content.addView(body(screen.trackWarning, Color.rgb(255, 190, 90), SMALL))
        }

        renderTrust(screen)

        // Did it record? First, before anything else, and in green when it did. A
        // rider who has just come off a session wants this answered before they are
        // told about corners.
        content.addView(heading("THIS SESSION RECORDED"))
        content.addView(
            body(
                screen.capture.headline,
                if (screen.capture.isGood) GOOD else FAILED,
                LARGE,
            ),
        )
        if (screen.capture.detail.isNotBlank()) {
            content.addView(body(screen.capture.detail, Color.GRAY, SMALL))
        }

        // What the ride contained, before any mention of laps. On a road ride this is
        // the whole screen; at a circuit it is the context the lap times sit in.
        content.addView(heading("WHAT YOU RODE"))
        for (line in screen.ride) content.addView(row(line.label, line.value))
        for (note in screen.rideNotes) {
            content.addView(body("·  $note", Color.GRAY, SMALL))
        }

        if (screen.noTrackHere.isNotBlank()) {
            content.addView(heading("NO LAP TIMES, AND WHY"))
            content.addView(body(screen.noTrackHere, Color.rgb(255, 190, 90)))
        }

        if (screen.laps.isNotEmpty()) {
            content.addView(heading("SESSION"))
            for (line in screen.card) content.addView(row(line.label, line.value))
        }

        if (screen.laps.isNotEmpty()) {
            content.addView(heading("LAPS"))
            for (lap in screen.laps) {
                content.addView(
                    row(
                        "%2d".format(lap.number),
                        lap.time,
                        if (lap.isClean) Color.WHITE else Color.rgb(255, 190, 90),
                    ),
                )
                // Each lap's own absolutes, under its time. A lap time says whether
                // you improved; these say what you actually did, and they are there
                // from lap one rather than lap three.
                content.addView(
                    body(
                        "     top ${lap.topSpeed}   ${lap.distance}" +
                            if (lap.note.isBlank()) "" else "   ${lap.note}",
                        Color.GRAY,
                        SMALL,
                    ),
                )
            }
        }

        if (screen.corners.isNotEmpty()) {
            content.addView(heading(if (screen.cornersUnvalidated) "CORNERS (NOT VALIDATED)" else "CORNERS"))
            if (screen.cornersUnvalidated) {
                content.addView(body(UNVALIDATED_NOTE, Color.rgb(255, 190, 90), SMALL))
            }
            for (corner in screen.corners) {
                content.addView(row("T%d".format(corner.number), corner.geometry))
                content.addView(
                    body(
                        "     min ${corner.minSpeed}   exit ${corner.exitSpeed}   " +
                            "brake ${corner.brakePoint}",
                        Color.GRAY,
                        SMALL,
                    ),
                )
            }
        }

        if (screen.limitations.isNotEmpty()) {
            content.addView(heading("WHAT THIS CANNOT TELL YOU YET"))
            for (note in screen.limitations) content.addView(body("·  $note", Color.GRAY, SMALL))
        }
    }

    private fun title(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.WHITE)
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 20f)
        gravity = Gravity.CENTER
        setPadding(0, 24, 0, 8)
    }

    private fun heading(text: String) = TextView(this).apply {
        this.text = text
        setTextColor(Color.rgb(120, 200, 255))
        setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
        setTextSize(TypedValue.COMPLEX_UNIT_SP, 13f)
        setPadding(0, 40, 0, 10)
    }

    private fun body(text: String, colour: Int = Color.WHITE, size: Float = BODY) =
        TextView(this).apply {
            this.text = text
            setTextColor(colour)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setPadding(0, 4, 0, 4)
        }

    private fun row(label: String, value: String, colour: Int = Color.WHITE) =
        LinearLayout(this).apply {
            orientation = LinearLayout.HORIZONTAL
            addView(
                body(label, Color.GRAY).apply { width = LABEL_WIDTH },
            )
            addView(body(value, colour))
        }

    public companion object {
        public const val EXTRA_SESSION_PATH: String = "session_path"

        private const val TAG = "tdb.debrief"

        private const val PAD = 32
        private const val LABEL_WIDTH = 420

        private val GOOD = Color.rgb(120, 230, 150)
        private val FAILED = Color.rgb(255, 120, 120)

        // Readable at arm's length in sunlight, which is where this gets used.
        private const val LARGE = 17f
        private const val BODY = 14f
        private const val SMALL = 12f

        /**
         * Said beside every figure that is on screen only because
         * [MetricExposure.IN_USE] is open. It is the screen's half of the promise that
         * showing a number never reads as validating it.
         */
        private const val UNVALIDATED_NOTE =
            "Not validated: never checked against a reference at a track."
    }
}
