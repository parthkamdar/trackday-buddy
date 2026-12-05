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
import com.trackdaybuddy.app.ui.Backdrops
import com.trackdaybuddy.app.ui.LapDetailScreen
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import java.io.File
import kotlin.concurrent.thread

/**
 * One lap: where it went, and what was in it.
 *
 * The map is on top and the figures underneath, because a lap time means nothing until
 * you can see which lap it was — the one where you ran wide at the hairpin reads as an
 * ordinary slow lap in a table and is obvious in a picture
 * (docs/10-product-spec.html §2.6).
 *
 * Only this lap's trajectory is drawn, and that is the point of the screen rather than
 * a detail of it. The session map shows every lap on top of every other, which at a
 * kart circuit is a single thick smear; one lap at a time is the only way to see a line
 * at all.
 *
 * Everything shown is decided in [LapDetailScreen], which has no Android types.
 */
public class LapDetailActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var content: LinearLayout
    private var worker: Thread? = null
    private var backdropWorker: Thread? = null
    private var notes: TextView? = null
    private var baseNotes: String = ""

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        mapView = MapView(this)
        content = LinearLayout(this).apply {
            orientation = LinearLayout.VERTICAL
            setPadding(PAD, 0, PAD, PAD)
        }

        setContentView(
            ScrollView(this).apply {
                setBackgroundColor(Color.BLACK)
                addView(
                    LinearLayout(this@LapDetailActivity).apply {
                        orientation = LinearLayout.VERTICAL
                        // A fixed slice of the page, not a weight: this is inside a
                        // ScrollView, where a weighted child collapses to nothing.
                        addView(
                            mapView,
                            LinearLayout.LayoutParams(
                                ViewGroup.LayoutParams.MATCH_PARENT,
                                MAP_HEIGHT,
                            ),
                        )
                        addView(content)
                    },
                    ViewGroup.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
            },
        )

        val path = intent.getStringExtra(EXTRA_SESSION_PATH)
        val lapIndex = intent.getIntExtra(EXTRA_LAP_INDEX, -1)
        val position = intent.getIntExtra(EXTRA_LAP_POSITION, 0)
        val total = intent.getIntExtra(EXTRA_LAP_TOTAL, 0)
        if (path == null || lapIndex < 0) {
            render(LapDetailScreen.Failed("", "No lap was passed to this screen."))
            return
        }

        render(LapDetailScreen.Loading("Lap $position"))
        worker = thread(name = "lap") {
            val built = runCatching { build(File(path), lapIndex, position, total) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                built
                    .onSuccess { (screen, drawn) ->
                        render(screen)
                        drawn?.let { draw(it) }
                    }
                    .onFailure {
                        Log.e(TAG, "lap $position failed", it)
                        render(
                            LapDetailScreen.Failed(
                                "Lap $position",
                                "That lap could not be read.",
                                "${it::class.simpleName}: ${it.message ?: "no message"}\n" +
                                    "Pull the detail with: adb logcat -s $TAG",
                            ),
                        )
                    }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker?.interrupt()
        backdropWorker?.interrupt()
    }

    // ── the work ──────────────────────────────────────────────────────────────────────

    private class Drawn(val scene: MapScene, val session: Session, val match: TrackMatch.Match?)

    private fun build(
        file: File,
        lapIndex: Int,
        position: Int,
        total: Int,
    ): Pair<LapDetailScreen, Drawn?> {
        // The debrief that opened this screen left the session here. A miss is ordinary
        // — Android may have restarted the process between the two — so it is paid for
        // rather than treated as an error.
        val cached = SessionCache.get(file.path)
        val session = cached?.session
            ?: LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val match = cached?.match
            ?: session.usableFixes.firstOrNull()
                ?.let { TrackMatch.nearest(TrackStore(this).all(), it.geo) }
        val result = cached?.result ?: DebriefPipeline.run(session, match?.track, MetricExposure.IN_USE)
        if (cached == null) {
            SessionCache.put(SessionCache.Entry(file.path, session, match, result))
        }

        val lap = result.laps.laps.firstOrNull { it.index == lapIndex }
            ?: return LapDetailScreen.Failed(
                "Lap $position",
                "That lap is not in this session any more.",
            ) to null

        val card = result.debrief.card
        val ordinal = card.laps.indexOfFirst { it.index == lapIndex }
        val line = card.laps.getOrNull(ordinal)
            ?: return LapDetailScreen.Failed("Lap $position", "That lap has no time.") to null

        val screen = LapDetailScreen.of(
            trackName = match?.track?.name ?: "This ride",
            sessionName = file.name,
            position = if (position > 0) position else ordinal + 1,
            total = if (total > 0) total else card.laps.size,
            lap = line,
            digest = result.lapDigests[lapIndex],
            bestSeconds = card.bestLapSeconds,
            previousSeconds = card.laps.getOrNull(ordinal - 1)?.seconds,
        )

        // Only this lap's fixes. Inclusive of both crossings, as the digest is.
        val fixes = session.usableFixes.filter { it.tNanos in lap.startTNanos..lap.endTNanos }
        val drawn = if (fixes.isEmpty()) {
            null
        } else {
            Drawn(
                MapScene.of(
                    fixes.first().tNanos.let { t0 ->
                        fixes.map {
                            MapFix(
                                it.geo.latDeg,
                                it.geo.lonDeg,
                                it.speedMps,
                                (it.tNanos - t0) / 1e9,
                                it.speedAccuracyMps,
                            )
                        }
                    },
                    match?.track,
                    session.frame,
                ),
                session,
                match,
            )
        }
        return screen to drawn
    }

    private fun draw(drawn: Drawn) {
        mapView.scene = drawn.scene
        val frame = drawn.session.frame
        val geo = drawn.scene.trajectory.map { frame.toGeo(it.enu) } +
            drawn.scene.centreline.map { frame.toGeo(it) }
        backdropWorker = Backdrops.bind(
            activity = this,
            mapView = mapView,
            ride = geo,
            // The lap is one loop of the circuit, so the circuit is the right frame —
            // and the cached file is the same one the session map uses.
            track = if (drawn.scene.centreline.isEmpty()) null else drawn.match?.track,
            frame = frame,
            note = ::appendNote,
        )
    }

    private fun appendNote(line: String) {
        baseNotes = if (baseNotes.isBlank()) line else "$baseNotes\n$line"
        notes?.text = baseNotes
    }

    // ── the views ─────────────────────────────────────────────────────────────────────

    private fun render(screen: LapDetailScreen) {
        content.removeAllViews()
        when (screen) {
            is LapDetailScreen.Loading -> content.addView(body("Reading ${screen.label}…"))
            is LapDetailScreen.Failed -> {
                content.addView(title(screen.label))
                content.addView(body(screen.reason, FAILED))
                if (screen.suggestion.isNotBlank()) {
                    content.addView(body(screen.suggestion, Color.GRAY, SMALL))
                }
            }
            is LapDetailScreen.Ready -> renderReady(screen)
        }
    }

    private fun renderReady(screen: LapDetailScreen.Ready) {
        content.addView(
            TextView(this).apply {
                text = screen.time
                setTextColor(Color.WHITE)
                setTypeface(Typeface.MONOSPACE, Typeface.BOLD)
                setTextSize(TypedValue.COMPLEX_UNIT_SP, 34f)
                gravity = Gravity.CENTER
                setPadding(0, 10, 0, 0)
            },
        )
        content.addView(
            body("${screen.headline}  ·  ${screen.trackName}", Color.GRAY, SMALL).apply {
                gravity = Gravity.CENTER
            },
        )
        if (screen.standing.isNotBlank()) {
            content.addView(
                body(screen.standing, Color.rgb(120, 200, 255), BODY).apply {
                    gravity = Gravity.CENTER
                },
            )
        }
        if (screen.warning.isNotBlank()) {
            content.addView(body(screen.warning, WARNING, SMALL).apply { gravity = Gravity.CENTER })
        }

        for (section in screen.sections) {
            content.addView(heading(section.title))
            for (line in section.lines) content.addView(row(line.label, line.value))
        }

        if (screen.notes.isNotEmpty()) {
            content.addView(heading("READ THESE WITH THE FIGURES"))
            for (note in screen.notes) content.addView(body("·  $note", Color.GRAY, SMALL))
        }

        content.addView(heading("THE PICTURE ABOVE"))
        notes = body(baseNotes, Color.GRAY, SMALL)
        content.addView(notes)
        appendNote(MapScene.SAMPLING_NOTE)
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
        setPadding(0, 34, 0, 10)
    }

    private fun body(text: String, colour: Int = Color.WHITE, size: Float = BODY) =
        TextView(this).apply {
            this.text = text
            setTextColor(colour)
            setTypeface(Typeface.MONOSPACE)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, size)
            setPadding(0, 4, 0, 4)
        }

    private fun row(label: String, value: String) = LinearLayout(this).apply {
        orientation = LinearLayout.HORIZONTAL
        addView(body(label, Color.GRAY).apply { width = LABEL_WIDTH })
        addView(body(value))
    }

    public companion object {
        public const val EXTRA_SESSION_PATH: String = "session_path"
        public const val EXTRA_LAP_INDEX: String = "lap_index"
        public const val EXTRA_LAP_POSITION: String = "lap_position"
        public const val EXTRA_LAP_TOTAL: String = "lap_total"

        private const val TAG = "tdb.lap"

        private const val PAD = 32
        private const val LABEL_WIDTH = 430

        /** Enough of a kart circuit to see a line in, without pushing the time off screen. */
        private const val MAP_HEIGHT = 900

        private const val BODY = 14f
        private const val SMALL = 12f

        private val FAILED = Color.rgb(255, 120, 120)
        private val WARNING = Color.rgb(255, 190, 90)
    }
}
