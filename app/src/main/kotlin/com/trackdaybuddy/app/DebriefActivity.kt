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
import android.widget.ScrollView
import android.widget.TextView
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.core.debrief.DebriefPipeline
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
    private var worker: Thread? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PAD, PAD, PAD, PAD)
        }
        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    content,
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )

        val path = intent.getStringExtra(EXTRA_SESSION_PATH)
        if (path == null) {
            render(DebriefScreen.Failed("", "No session was passed to this screen."))
            return
        }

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
        val result = DebriefPipeline.run(session, match?.track)

        return DebriefScreen.of(file.name, match, result, session)
    }


    // ── the views ─────────────────────────────────────────────────────────────────────

    private fun render(screen: DebriefScreen) {
        content.removeAllViews()
        when (screen) {
            is DebriefScreen.Loading -> {
                content.addView(title(screen.sessionName))
                content.addView(body("Reading the session…"))
            }
            is DebriefScreen.Failed -> {
                content.addView(title(screen.sessionName))
                content.addView(body(screen.reason, Color.rgb(255, 120, 120)))
                if (screen.suggestion.isNotBlank()) content.addView(body(screen.suggestion, Color.GRAY))
            }
            is DebriefScreen.Ready -> renderReady(screen)
        }
    }

    private fun renderReady(screen: DebriefScreen.Ready) {
        content.addView(title(screen.trackName))
        content.addView(body(screen.sessionName, Color.GRAY, SMALL))
        if (screen.trackWarning.isNotBlank()) {
            content.addView(body(screen.trackWarning, Color.rgb(255, 190, 90), SMALL))
        }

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

        if (screen.things.isNotEmpty() || screen.nothingToShow.isNotBlank()) {
            content.addView(heading("THREE THINGS"))
            if (screen.things.isEmpty()) {
                content.addView(body(screen.nothingToShow, Color.GRAY))
            }
            for ((i, thing) in screen.things.withIndex()) {
                content.addView(body("${i + 1}.  ${thing.headline}", Color.WHITE, LARGE))
                content.addView(body("      ${thing.detail}", Color.GRAY, SMALL))
            }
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
            content.addView(heading("CORNERS"))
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
        private const val LABEL_WIDTH = 300

        private val GOOD = Color.rgb(120, 230, 150)
        private val FAILED = Color.rgb(255, 120, 120)

        // Readable at arm's length in sunlight, which is where this gets used.
        private const val LARGE = 17f
        private const val BODY = 14f
        private const val SMALL = 12f
    }
}
