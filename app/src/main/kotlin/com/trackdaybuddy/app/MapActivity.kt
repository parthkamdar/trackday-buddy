package com.trackdaybuddy.app

import android.app.Activity
import android.graphics.Color
import android.graphics.Typeface
import android.os.Bundle
import android.util.TypedValue
import android.view.Gravity
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.TextView
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import kotlin.concurrent.thread

/**
 * The map, on the phone.
 *
 * The reason it is a v1 requirement rather than a nicety: every mistake this project
 * has made so far was invisible in a table of numbers and obvious in a picture
 * (docs/10-product-spec.md §2.6). A start/finish in the wrong place gives entirely
 * plausible lap times measured from the wrong spot, and only a human looking at a map
 * can catch it.
 *
 * What it draws is a [MapScene] built in `:core`, the same one `tdb map` renders to
 * SVG. No tiles and no network: ADR 0006 permits a satellite backdrop later and
 * requires that no value a rider is shown depends on one.
 */
public class MapActivity : Activity() {

    private lateinit var mapView: MapView
    private lateinit var caption: TextView
    private lateinit var notes: TextView
    private var worker: Thread? = null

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
            },
        )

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
                        caption.text = "Could not draw ${file.name}"
                        notes.text = it.message ?: it::class.simpleName
                        notes.setTextColor(FAILED)
                    }
            }
        }
    }

    override fun onDestroy() {
        super.onDestroy()
        worker?.interrupt()
    }

    private class Drawn(val scene: MapScene, val caption: String)

    private fun build(file: File): Drawn {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val usable = session.usableFixes
        require(usable.isNotEmpty()) {
            "No usable GNSS fixes in this session, so there is nothing to draw."
        }

        // The nearest bundled track, with the distance stated: a map drawn against a
        // circuit in another city is worse than no map.
        val match = TrackMatch.nearest(bundledTracks(), usable.first().geo)
        val scene = MapScene.of(
            usable.map { MapFix(it.geo.latDeg, it.geo.lonDeg, it.speedMps) },
            match?.track,
            // The session's own frame. Building a new one here would shift every
            // timing line by the distance between the two origins.
            session.frame,
        )

        val caption = buildString {
            append(match?.track?.name ?: "No track matched")
            append("  ·  %d fixes  ·  top %.0f km/h".format(usable.size, scene.topSpeedMps * 3.6))
            if (match != null && match.warning.isNotBlank()) append("\n${match.warning}")
        }
        return Drawn(scene, caption)
    }

    private fun show(drawn: Drawn) {
        mapView.scene = drawn.scene
        caption.text = drawn.caption
        notes.text = buildString {
            append(drawn.scene.notes.joinToString("\n"))
            if (drawn.scene.attribution.isNotBlank()) append("\n${drawn.scene.attribution}")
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

        private const val BACKGROUND = 0xff111318.toInt()
        private val FAILED = Color.rgb(255, 120, 120)
    }
}
