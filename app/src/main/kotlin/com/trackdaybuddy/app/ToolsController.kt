package com.trackdaybuddy.app

import androidx.activity.ComponentActivity
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import com.trackdaybuddy.core.map.BackdropFrame
import java.io.File
import kotlin.concurrent.thread

/**
 * What Settings does that is not a switch: download the satellite pictures for the
 * tracks we hold, run the pre-flight on demand, and read a log. All ported from the old
 * activity's "Rider tools" section; none of it is on a rider's path any more.
 */
internal class ToolsController(
    private val activity: ComponentActivity,
    private val home: HomeController,
) {

    class Status(val text: String, val ok: Boolean)

    var preflight: Status? by mutableStateOf(null)
        private set
    var maps: Status? by mutableStateOf(null)
        private set
    var mapsRunning: Boolean by mutableStateOf(false)
        private set

    private var mapsWorker: Thread? = null

    fun runPreflight() {
        val report = home.runPreflight()
        fun lines(level: PreflightCheck.Level) =
            report.items.filter { it.level == level }.joinToString("\n") { "${it.label}: ${it.detail}" }
        preflight = when {
            !report.isGo -> Status(activity.getString(R.string.tools_preflight_stop, lines(PreflightCheck.Level.STOP)), false)
            report.worst == PreflightCheck.Level.WARN ->
                Status(activity.getString(R.string.tools_preflight_warn, lines(PreflightCheck.Level.WARN)), false)
            else -> Status(activity.getString(R.string.tools_preflight_go), true)
        }
    }

    fun downloadTrackMaps() {
        if (mapsWorker?.isAlive == true) return
        if (!Backdrop.hasToken()) {
            maps = Status(activity.getString(R.string.tools_maps_no_token), false)
            return
        }
        val tracks = TrackStore(activity).all()
            .mapNotNull { track -> BackdropFrame.trackBounds(track)?.let { track to it } }
        if (tracks.isEmpty()) {
            maps = Status(activity.getString(R.string.tools_maps_no_tracks), false)
            return
        }
        maps = Status(activity.getString(R.string.tools_maps_running), true)
        mapsRunning = true
        mapsWorker = thread(name = "track-maps") {
            val done = mutableListOf<String>()
            val failed = mutableListOf<String>()
            for ((track, bounds) in tracks) {
                Backdrop.fetch(activity, bounds)
                    .onSuccess { done += track.name }
                    .onFailure { failed += "${track.name}: ${it.message}" }
            }
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                mapsRunning = false
                maps = if (failed.isEmpty()) {
                    Status(activity.getString(R.string.tools_maps_done, done.size, done.joinToString(", ")), true)
                } else {
                    Status(failed.joinToString("\n"), false)
                }
            }
        }
    }

    /** Summarise the raw log and time its laps, into the technical log. */
    fun inspect(file: File, name: String) {
        home.appendLog("\n=== $name ===")
        thread(name = "open-session") {
            val readouts = DeveloperReadouts(activity)
            val summary = runCatching { readouts.summarise(file) }.getOrElse { "could not read: ${it.message}" }
            val laps = runCatching { readouts.timeLaps(file) }.getOrElse { "could not time: ${it.message}" }
            activity.runOnUiThread { home.appendLog("SUMMARY\n$summary\nLAPS\n$laps") }
        }
    }
}
