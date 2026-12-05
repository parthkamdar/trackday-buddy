package com.trackdaybuddy.app

import android.content.Context
import com.trackdaybuddy.app.ui.DebriefScreen
import com.trackdaybuddy.app.ui.LapDetailScreen
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import java.io.File

/**
 * Reads a log and runs the debrief, off the main thread, for the screens that show a
 * ride. These are the old `DebriefActivity` and `LapDetailActivity` loaders, moved out
 * unchanged in what they compute: the screens decide nothing and neither do these.
 *
 * The last result is kept in [SessionCache], so opening a lap from the debrief does not
 * read the log a second time.
 */
internal object RideLoader {

    class Debrief(val screen: DebriefScreen, val scene: MapScene?)

    class Lap(val screen: LapDetailScreen, val scene: MapScene?, val session: Session?, val match: TrackMatch.Match?)

    fun loadDebrief(context: Context, file: File): Debrief = runCatching { buildDebrief(context, file) }
        .getOrElse {
            android.util.Log.e(TAG, "debrief failed for ${file.name}", it)
            Debrief(
                DebriefScreen.Failed(
                    file.name,
                    "That session could not be read.",
                    "${it::class.simpleName}: ${it.message ?: "no message"}\n" +
                        "Pull the detail with: adb logcat -s $TAG",
                ),
                null,
            )
        }

    private fun buildDebrief(context: Context, file: File): Debrief {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull()
            ?: return Debrief(
                DebriefScreen.Failed(
                    file.name,
                    "No usable GNSS fixes in this session, so there is nothing to time.",
                    "Check it recorded under open sky, and that the phone had a fix before you set off.",
                ),
                null,
            )
        val match = TrackMatch.nearest(TrackStore(context).all(), first.geo)
        val result = DebriefPipeline.run(session, match?.track, MetricExposure.IN_USE)
        SessionCache.put(SessionCache.Entry(file.path, session, match, result))
        return Debrief(DebriefScreen.of(file.name, match, result, session), sceneOf(session, match, null))
    }

    fun loadLap(context: Context, file: File, lapIndex: Int, position: Int, total: Int): Lap =
        runCatching { buildLap(context, file, lapIndex, position, total) }.getOrElse {
            android.util.Log.e(LAP_TAG, "lap $position failed", it)
            Lap(
                LapDetailScreen.Failed(
                    "Lap $position",
                    "That lap could not be read.",
                    "${it::class.simpleName}: ${it.message ?: "no message"}\n" +
                        "Pull the detail with: adb logcat -s $LAP_TAG",
                ),
                null, null, null,
            )
        }

    private fun buildLap(context: Context, file: File, lapIndex: Int, position: Int, total: Int): Lap {
        val cached = SessionCache.get(file.path)
        val session = cached?.session
            ?: LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val match = cached?.match
            ?: session.usableFixes.firstOrNull()
                ?.let { TrackMatch.nearest(TrackStore(context).all(), it.geo) }
        val result = cached?.result ?: DebriefPipeline.run(session, match?.track, MetricExposure.IN_USE)
        if (cached == null) SessionCache.put(SessionCache.Entry(file.path, session, match, result))

        val lap = result.laps.laps.firstOrNull { it.index == lapIndex }
            ?: return Lap(
                LapDetailScreen.Failed("Lap $position", "That lap is not in this session any more."),
                null, null, null,
            )
        val card = result.debrief.card
        val ordinal = card.laps.indexOfFirst { it.index == lapIndex }
        val line = card.laps.getOrNull(ordinal)
            ?: return Lap(LapDetailScreen.Failed("Lap $position", "That lap has no time."), null, null, null)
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
        val fixes = session.usableFixes.filter { it.tNanos in lap.startTNanos..lap.endTNanos }
        val scene = if (fixes.isEmpty()) null else sceneOf(session, match, fixes)
        return Lap(screen, scene, if (scene == null) null else session, match)
    }

    /** The ride, or just [only] of it, as a scene the map can draw. */
    fun sceneOf(
        session: Session,
        match: TrackMatch.Match?,
        only: List<com.trackdaybuddy.core.session.FixSample>?,
    ): MapScene? {
        val fixes = only ?: session.usableFixes
        if (fixes.isEmpty()) return null
        val t0 = fixes.first().tNanos
        return MapScene.of(
            fixes.map {
                MapFix(it.geo.latDeg, it.geo.lonDeg, it.speedMps, (it.tNanos - t0) / 1e9, it.speedAccuracyMps)
            },
            match?.track,
            session.frame,
        )
    }

    private const val TAG = "tdb.debrief"
    private const val LAP_TAG = "tdb.lap"
}
