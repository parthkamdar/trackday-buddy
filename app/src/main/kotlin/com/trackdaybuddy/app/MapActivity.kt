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
import android.widget.TextView
import android.widget.Button
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.app.ui.PlacementSummary
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapLine
import com.trackdaybuddy.core.map.GeoBounds
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.StartFinishPlacement
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackSource
import com.trackdaybuddy.format.LogReader
import java.io.File
import kotlin.concurrent.thread

/**
 * The map, on the phone.
 *
 * The reason it is a v1 requirement rather than a nicety: every mistake this project
 * has made so far was invisible in a table of numbers and obvious in a picture
 * (docs/10-product-spec.html §2.6). A start/finish in the wrong place gives entirely
 * plausible lap times measured from the wrong spot, and only a human looking at a map
 * can catch it.
 *
 * What it draws is a [MapScene] built in `:core`, the same one `tdb map` renders to
 * SVG. A satellite backdrop is fetched behind it when one can be had, and cached, so
 * the second look needs no signal. ADR 0006's rule holds structurally: the scene, the
 * timing lines and the placement all come from the log, the backdrop arrives
 * afterwards and only ever changes the picture, and the map is complete without it.
 */
public class MapActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var caption: TextView
    private lateinit var styleButton: Button
    private lateinit var zoomInButton: Button
    private lateinit var zoomOutButton: Button

    /** The whole ride, for the camera's first framing and the "Whole ride" button. */
    private var rideBounds: GeoBounds? = null
    private lateinit var notes: TextView
    private lateinit var placeButton: Button
    private lateinit var saveButton: Button
    private lateinit var downloadButton: Button
    private var worker: Thread? = null

    /** The footnotes the scene requires, kept so placement text can be put back. */
    private var baseNotes: String = ""

    /** Kept so a tap can be turned into a placement without re-reading the log. */
    private var session: Session? = null
    private var matchedTrack: TrackDefinition? = null
    private var pending: StartFinishPlacement.Placement? = null
    private var placing = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)

        mapView = MapView(this)
        caption = label(16f, Color.WHITE, Typeface.BOLD)
        notes = label(11f, Color.GRAY)

        setContentView(
            LinearLayout(this).apply {
                orientation = LinearLayout.VERTICAL
                setBackgroundColor(BACKGROUND)
                setPadding(24, 32, 24, 24)
                addView(caption)
                // The map takes everything left over: on a phone held in a paddock,
                // the picture is the point and the text is the footnote.
                addView(
                    mapView,
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f),
                )
                addView(notes)
                // Shown only when a fetch is waiting on the rider's say-so: on mobile
                // data, an image of up to a couple of megabytes is their call.
                addView(
                    Button(this@MapActivity).apply {
                        text = "Download satellite image"
                        visibility = android.view.View.GONE
                        downloadButton = this
                    },
                    LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT,
                        ViewGroup.LayoutParams.WRAP_CONTENT,
                    ),
                )
                // Zoom and style. A map a rider cannot zoom is a picture, and at
                // 3.7 m per pixel over a city ride there was nothing to look at.
                addView(
                    LinearLayout(this@MapActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(
                            Button(this@MapActivity).apply {
                                text = "\u2212"
                                contentDescription = "Zoom out"
                                setOnClickListener { mapView.zoomBy(-1) }
                                zoomOutButton = this
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(
                            Button(this@MapActivity).apply {
                                text = "+"
                                contentDescription = "Zoom in"
                                setOnClickListener { mapView.zoomBy(1) }
                                zoomInButton = this
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(
                            Button(this@MapActivity).apply {
                                setOnClickListener { toggleStyle() }
                                styleButton = this
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f),
                        )
                        addView(
                            Button(this@MapActivity).apply {
                                text = "Whole ride"
                                setOnClickListener { rideBounds?.let { mapView.resetCamera(it) } }
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 2f),
                        )
                    },
                )
                addView(
                    LinearLayout(this@MapActivity).apply {
                        orientation = LinearLayout.HORIZONTAL
                        addView(
                            Button(this@MapActivity).apply {
                                text = PLACE
                                setOnClickListener { togglePlacing() }
                                placeButton = this
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                        addView(
                            Button(this@MapActivity).apply {
                                text = "Save line"
                                isEnabled = false
                                setOnClickListener { save() }
                                saveButton = this
                            },
                            LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f),
                        )
                    },
                )
            },
        )

        mapView.onTap = { ground -> if (placing) place(ground) }

        val path = intent.getStringExtra(EXTRA_SESSION_PATH)
        if (path == null) {
            caption.text = "No session was passed to this screen."
            return
        }

        val file = File(path)
        caption.text = "Reading ${file.name}…"
        worker = thread(name = "map") {
            val built = runCatching { build(file) }
            runOnUiThread {
                if (isFinishing) return@runOnUiThread
                built
                    .onSuccess { show(it) }
                    .onFailure {
                        // Same reasoning as DebriefActivity: a message on screen is
                        // not evidence anyone can pull off the phone.
                        Log.e(TAG, "map failed for ${file.name}", it)
                        caption.text = "Could not draw ${file.name}"
                        notes.text = "${it::class.simpleName}: ${it.message ?: "no message"}\n" +
                            "Pull the detail with: adb logcat -s $TAG"
                        notes.setTextColor(FAILED)
                    }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker?.interrupt()
    }

    private class Drawn(
        val scene: MapScene,
        val caption: String,
        val session: Session,
        val track: TrackDefinition?,
    )

    private fun build(file: File): Drawn {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val usable = session.usableFixes
        require(usable.isNotEmpty()) {
            "No usable GNSS fixes in this session, so there is nothing to draw."
        }

        // The nearest bundled track, with the distance stated: a map drawn against a
        // circuit in another city is worse than no map.
        val match = TrackMatch.nearest(TrackStore(this).all(), usable.first().geo)
        val scene = MapScene.of(
            usable.first().tNanos.let { t0 ->
                usable.map {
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
            // The session's own frame. Building a new one here would shift every
            // timing line by the distance between the two origins.
            session.frame,
        )

        // The headline names the track only when the picture draws it. A city ride
        // used to open under "Aruani Grid" with "That is 16 km away" beneath it — true,
        // and it reads as the map being about the wrong place. The scene's own note
        // says how far the nearest track is when it was dropped.
        val caption = buildString {
            append(scene.trackName ?: "No track here")
            append("  ·  %d fixes  ·  top %.0f km/h".format(usable.size, scene.topSpeedMps * 3.6))
            if (scene.trackName != null && match != null && match.warning.isNotBlank()) {
                append("\n${match.warning}")
            }
        }
        return Drawn(scene, caption, session, match?.track)
    }

    private fun show(drawn: Drawn) {
        mapView.scene = drawn.scene
        session = drawn.session
        matchedTrack = drawn.track
        caption.text = drawn.caption
        baseNotes = buildString {
            append(drawn.scene.notes.joinToString("\n"))
            if (drawn.scene.attribution.isNotBlank()) append("\n${drawn.scene.attribution}")
        }
        notes.text = baseNotes
        requestBackdrop(drawn)
    }

    // ── the satellite backdrop ────────────────────────────────────────────────────────

    /**
     * Frame the camera on the ride and turn the tiled backdrop on.
     *
     * This used to fetch one static image for the whole ride. That answers exactly one
     * framing and cannot be zoomed into: a 6.75 km city ride resolved at 3.7 m per
     * pixel, measured 2026-11-13, and pinching it only magnified those pixels. The
     * imagery now follows the rider's own framing ([TileBackdrop]).
     *
     * ADR 0006's rule is unchanged and still structural: every tile may fail, and the
     * map then draws the geometry on its own ENU bounds exactly as before.
     */
    private fun requestBackdrop(drawn: Drawn) {
        val frame = drawn.session.frame
        // Bound exactly what the scene draws: a track dropped for being too far away
        // (MapScene.TRACK_TOO_FAR_M) is absent from the picture and from the imagery.
        val geo = drawn.scene.trajectory.map { frame.toGeo(it.enu) } +
            drawn.scene.centreline.map { frame.toGeo(it) }
        if (geo.isEmpty()) return
        val bounds = GeoBounds.of(geo, padFraction = 0.08)
        rideBounds = bounds

        // Satellite where there is a track to see the tarmac of; streets where there
        // is not. A city ride from 500 m up is an undifferentiated grey mat, and what
        // the rider wants to know is which roads they took.
        val style = if (drawn.scene.centreline.isEmpty()) {
            TileBackdrop.Style.STREETS
        } else {
            TileBackdrop.Style.SATELLITE
        }
        showStyle(style)

        if (!Backdrop.hasToken()) {
            appendNote("No map imagery in this build, so the map draws the line alone.")
            return
        }
        // Satellite stops at zoom 18 because 19 is upsampled; the vector street style
        // runs to 20. So the ceiling moves with the style, and a button at it is
        // disabled rather than left to do nothing when pressed.
        mapView.onCameraMoved = {
            zoomInButton.isEnabled = mapView.canZoom(1)
            zoomOutButton.isEnabled = mapView.canZoom(-1)
        }

        // Asked before their data is spent, as on the single-image path. Tiles make
        // this sharper, not softer: panning and zooming keeps fetching, so a rider on
        // a metered connection has to be the one who says yes.
        when (Backdrop.network(this)) {
            Backdrop.Network.UNMETERED, Backdrop.Network.NONE ->
                mapView.enableTiles(frame, bounds, style)
            Backdrop.Network.METERED -> {
                appendNote("Map imagery is off on mobile data until you say so.")
                downloadButton.text = "Load map imagery"
                downloadButton.visibility = android.view.View.VISIBLE
                downloadButton.setOnClickListener {
                    downloadButton.visibility = android.view.View.GONE
                    mapView.enableTiles(frame, bounds, style)
                }
            }
        }
    }

    private fun toggleStyle() {
        val next = if (mapView.currentTileStyle == TileBackdrop.Style.SATELLITE) {
            TileBackdrop.Style.STREETS
        } else {
            TileBackdrop.Style.SATELLITE
        }
        mapView.setTileStyle(next)
        showStyle(next)
    }

    /** The button says what it will switch *to*, which is what a rider reads it as. */
    private fun showStyle(current: TileBackdrop.Style) {
        styleButton.text = if (current == TileBackdrop.Style.SATELLITE) "Roads" else "Satellite"
    }

    /** Adds a footnote without losing the ones the scene insisted on. */
    private fun appendNote(line: String) {
        baseNotes = if (baseNotes.isBlank()) line else "$baseNotes\n$line"
        if (!placing) notes.text = baseNotes
    }


    // ── placing a start/finish ────────────────────────────────────────────────────────

    private fun togglePlacing() {
        placing = !placing
        placeButton.text = if (placing) "Cancel" else PLACE
        if (!placing) {
            pending = null
            mapView.proposed = null
            saveButton.isEnabled = false
            notes.text = baseNotes
            notes.setTextColor(Color.GRAY)
        } else {
            notes.text = "Touch the map where the line goes. We will face it and size it for you."
            notes.setTextColor(Color.WHITE)
        }
    }

    /**
     * A tap became a line. Place it, time the ride with it, and say what happened.
     *
     * All three happen before the rider is asked to keep it, because the only question
     * that matters about a line is whether it times the ride it came from, and
     * answering it costs milliseconds.
     */
    private fun place(ground: com.trackdaybuddy.core.geo.Vec3) {
        val session = session ?: return
        val placement = StartFinishPlacement.at(session, session.frame.toGeo(ground))
        if (placement == null) {
            notes.text = "You were not moving anywhere near there. Pick a spot on the loop."
            notes.setTextColor(FAILED)
            return
        }

        val check = StartFinishPlacement.verify(session, placement.line)
        val panel = PlacementSummary.of(placement, check)

        pending = placement
        mapView.proposed = MapLine(
            TrackMap.lineGeometry(placement.line, session.frame),
            isStartFinish = true,
        )
        caption.text = panel.headline
        notes.text = (listOf(panel.detail) + panel.warnings).joinToString("\n")
        notes.setTextColor(if (panel.warnings.isEmpty()) Color.GRAY else WARNING)
        saveButton.isEnabled = panel.worthSaving
    }

    /**
     * Keeps the line, on the matched track where there is one and a new track where
     * there is not.
     *
     * A rider at a venue we have never heard of is the primary track-creation path
     * (P6), so "no track matched" has to produce a track rather than an error.
     */
    private fun save() {
        val placement = pending ?: return
        val base = matchedTrack ?: TrackDefinition(
            id = "ride-%d".format(System.currentTimeMillis() / 1000),
            name = "Loop from this ride",
            source = TrackSource.MANUAL,
            notes = "Placed by hand on the phone. Not a surveyed circuit.",
        )
        val track = base.copy(
            startFinish = placement.line,
            sourceDetail = "start/finish placed by hand on the phone",
        )
        val file = TrackStore(this).save(track)

        placing = false
        placeButton.text = PLACE
        saveButton.isEnabled = false
        mapView.proposed = null
        pending = null
        caption.text = "Saved to ${track.name}"
        notes.text = "${file.name} — this track now times your sessions here."
        notes.setTextColor(Color.GRAY)
    }

    private fun label(sizeSp: Float, colour: Int, style: Int = Typeface.NORMAL) =
        TextView(this).apply {
            setTextColor(colour)
            setTypeface(Typeface.MONOSPACE, style)
            setTextSize(TypedValue.COMPLEX_UNIT_SP, sizeSp)
            gravity = Gravity.START
            setPadding(0, 6, 0, 6)
        }

    public companion object {
        public const val EXTRA_SESSION_PATH: String = "session_path"

        private const val TAG = "tdb.map"

        private const val PLACE = "Place start/finish"
        private const val BACKGROUND = 0xff111318.toInt()
        private val FAILED = Color.rgb(255, 120, 120)
        private val WARNING = Color.rgb(255, 190, 90)
    }
}
