package com.trackdaybuddy.app

import android.app.Activity
import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackdaybuddy.app.ui.MapView
import com.trackdaybuddy.app.ui.PlacementSummary
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.GeoBounds
import com.trackdaybuddy.core.map.MapLine
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.StartFinishPlacement
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackSource
import java.io.File

/**
 * The state behind the map screen: the ride, the camera controls, and placing a
 * start/finish line. It is `MapActivity` with the views taken out; the tile and gesture
 * work stays in [MapView], which this wraps rather than rewrites.
 *
 * What placing a line *says* is decided by `ui/PlacementSummary`; the geometry by
 * `StartFinishPlacement` in :core. This class only sequences them.
 */
internal class MapController(private val context: Context) {

    var scene: MapScene? by mutableStateOf(null)
        private set
    var caption: String by mutableStateOf("")
        private set
    var failed: Boolean by mutableStateOf(false)
        private set
    val notes = mutableStateListOf<String>()

    var styleIsSatellite: Boolean by mutableStateOf(true)
        private set
    var canZoomIn: Boolean by mutableStateOf(true)
        private set
    var canZoomOut: Boolean by mutableStateOf(true)
        private set
    var tilesAvailable: Boolean by mutableStateOf(false)
        private set
    var offerImagery: Boolean by mutableStateOf(false)
        private set

    var placing: Boolean by mutableStateOf(false)
        private set
    var panel: PlacementSummary.Panel? by mutableStateOf(null)
        private set
    var placeProblem: String? by mutableStateOf(null)
        private set
    var savedMessage: Pair<String, String>? by mutableStateOf(null)
        private set

    /** The view, once the screen has made it. Set by the AndroidView factory. */
    var view: MapView? = null
        set(value) {
            field = value
            value?.let { bind(it) }
        }

    private var session: Session? = null
    private var matchedTrack: TrackDefinition? = null
    private var pending: StartFinishPlacement.Placement? = null
    private var rideBounds: GeoBounds? = null
    private var imageryStarted = false

    /** Read the log and build the scene. Off the main thread. */
    fun load(file: File, activity: Activity): Boolean {
        return runCatching {
            val s = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
            val usable = s.usableFixes
            require(usable.isNotEmpty()) { "No usable GNSS fixes in this session, so there is nothing to draw." }
            val match = TrackMatch.nearest(TrackStore(context).all(), usable.first().geo)
            val built = RideLoader.sceneOf(s, match, null)!!
            activity.runOnUiThread {
                session = s
                matchedTrack = match?.track
                scene = built
                caption = activity.getString(
                    R.string.map_caption,
                    built.trackName ?: activity.getString(R.string.map_no_track),
                    usable.size,
                    (built.topSpeedMps * 3.6).toInt(),
                ) + (if (built.trackName != null && match != null && match.warning.isNotBlank()) "\n${match.warning}" else "")
                notes.clear()
                notes.addAll(built.notes)
                if (built.attribution.isNotBlank()) notes.add(built.attribution)
                view?.let { bind(it) }
            }
            true
        }.getOrElse {
            android.util.Log.e("tdb.map", "map failed for ${file.name}", it)
            activity.runOnUiThread {
                failed = true
                caption = "${it::class.simpleName}: ${it.message ?: "no message"}"
            }
            false
        }
    }

    /** Hand the scene to the view and start the imagery, once both exist. */
    private fun bind(v: MapView) {
        val built = scene ?: return
        val s = session ?: return
        if (v.scene === built && imageryStarted) return
        v.scene = built
        v.onTap = { ground -> if (placing) place(ground) }
        v.onCameraMoved = {
            canZoomIn = v.canZoom(1)
            canZoomOut = v.canZoom(-1)
        }
        requestBackdrop(v, built, s)
    }

    private fun requestBackdrop(v: MapView, built: MapScene, s: Session) {
        imageryStarted = true
        val frame = s.frame
        val geo = built.trajectory.map { frame.toGeo(it.enu) } + built.centreline.map { frame.toGeo(it) }
        if (geo.isEmpty()) return
        val bounds = GeoBounds.of(geo, padFraction = 0.08)
        rideBounds = bounds
        val style = if (built.centreline.isEmpty()) TileBackdrop.Style.STREETS else TileBackdrop.Style.SATELLITE
        styleIsSatellite = style == TileBackdrop.Style.SATELLITE
        if (!Backdrop.hasToken()) {
            notes.add(context.getString(R.string.map_no_imagery))
            return
        }
        tilesAvailable = true
        when (Backdrop.network(context)) {
            Backdrop.Network.UNMETERED, Backdrop.Network.NONE -> v.enableTiles(frame, bounds, style)
            Backdrop.Network.METERED -> {
                notes.add(context.getString(R.string.map_metered))
                offerImagery = true
            }
        }
    }

    fun loadImagery() {
        val v = view ?: return
        val s = session ?: return
        val bounds = rideBounds ?: return
        offerImagery = false
        v.enableTiles(s.frame, bounds, if (styleIsSatellite) TileBackdrop.Style.SATELLITE else TileBackdrop.Style.STREETS)
    }

    fun zoom(steps: Int) {
        view?.zoomBy(steps)
    }

    fun wholeRide() {
        rideBounds?.let { view?.resetCamera(it) }
    }

    fun toggleStyle() {
        val v = view ?: return
        val next = if (v.currentTileStyle == TileBackdrop.Style.SATELLITE) TileBackdrop.Style.STREETS else TileBackdrop.Style.SATELLITE
        v.setTileStyle(next)
        styleIsSatellite = next == TileBackdrop.Style.SATELLITE
    }

    fun togglePlacing() {
        placing = !placing
        panel = null
        pending = null
        placeProblem = null
        view?.proposed = null
        savedMessage = null
    }

    private fun place(ground: Vec3) {
        val s = session ?: return
        val placement = StartFinishPlacement.at(s, s.frame.toGeo(ground))
        if (placement == null) {
            placeProblem = context.getString(R.string.map_place_not_moving)
            return
        }
        placeProblem = null
        val check = StartFinishPlacement.verify(s, placement.line)
        pending = placement
        view?.proposed = MapLine(TrackMap.lineGeometry(placement.line, s.frame), isStartFinish = true)
        panel = PlacementSummary.of(placement, check)
    }

    fun save() {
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
        val file = TrackStore(context).save(track)
        placing = false
        pending = null
        panel = null
        view?.proposed = null
        savedMessage = context.getString(R.string.map_place_saved, track.name) to
            context.getString(R.string.map_place_saved_note, file.name)
    }
}
