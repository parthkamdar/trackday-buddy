package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.Session

/**
 * One fix, placed on the track rather than on the Earth.
 */
public data class TracePoint(
    val tNanos: Long,
    /** Metres along the lap, counted from the start/finish line and never wrapping. */
    val sM: Double,
    /** Metres to the left of the centreline. */
    val nM: Double,
    val speedMps: Double,
    /**
     * The receiver's own one-sigma on [speedMps].
     *
     * Carried through because every threshold downstream that asks "did the speed
     * really change" has to ask it against this, not against a number someone picked.
     */
    val speedAccuracyMps: Double,
)

/** One lap, in track coordinates. */
public data class LapTrace(
    val lapIndex: Int,
    val points: List<TracePoint>,
    /**
     * When the lap began, on the session clock.
     *
     * The line crossing, not the first fix after it. `LapDetector` already solves the
     * crossing inside the 1 Hz interval; taking the first fix instead would lose up to
     * a second a lap, which is twenty times the whole lap-time accuracy target.
     */
    val startSeconds: Double,
    /** When the lap ended: the next line crossing, solved the same way. */
    val endSeconds: Double,
) {
    public val durationSeconds: Double get() = endSeconds - startSeconds

    /**
     * When the rider reached [sM] on this lap, in seconds on the session clock.
     *
     * Interpolated between fixes, because at 1 Hz a fix lands every eighteen metres
     * and a sector boundary almost never coincides with one. Null when the lap does
     * not reach that point — a lap cut short by a dropout has no answer, and
     * extrapolating one would produce a sector time that looks ordinary.
     */
    public fun timeAt(sM: Double): Double? {
        if (points.size < 2) return null
        if (sM < points.first().sM || sM > points.last().sM) return null
        val i = points.indexOfFirst { it.sM >= sM }
        if (i <= 0) return points.first().tNanos / 1e9
        val a = points[i - 1]
        val b = points[i]
        val span = b.sM - a.sM
        val f = if (span <= 0.0) 0.0 else (sM - a.sM) / span
        return (a.tNanos + (b.tNanos - a.tNanos) * f) / 1e9
    }

    /** Speed at [sM], interpolated the same way. Null outside the lap. */
    public fun speedAt(sM: Double): Double? {
        if (points.size < 2) return null
        if (sM < points.first().sM || sM > points.last().sM) return null
        val i = points.indexOfFirst { it.sM >= sM }
        if (i <= 0) return points.first().speedMps
        val a = points[i - 1]
        val b = points[i]
        val span = b.sM - a.sM
        val f = if (span <= 0.0) 0.0 else (sM - a.sM) / span
        return a.speedMps + (b.speedMps - a.speedMps) * f
    }
}

public data class TrackTrace(
    val laps: List<LapTrace>,
    val frame: TrackFrame,
    /** What had to be dropped, and why. Empty when every clean lap made it through. */
    val note: String,
) {
    public fun lap(index: Int): LapTrace? = laps.firstOrNull { it.lapIndex == index }
}

/**
 * Projects a session's fixes onto a track, lap by lap — stage 8 of the pipeline.
 *
 * This is the point at which two laps become comparable. Before it, a lap is a list of
 * positions and the only thing two laps share is a start time; after it, both are
 * functions of distance along the same centreline, and "where did the time go" becomes
 * a subtraction.
 */
public object TrackTraceBuilder {

    /**
     * A fix further off the centreline than this is not on the track.
     *
     * Generous on purpose: it is here to catch a session timed against a circuit in
     * another city, not to judge how wide a rider ran. The real check on whether a
     * session belongs to a track happens before this (`tdb laps` reports the distance
     * to the nearest bundled track); this only stops a wrong pairing producing a
     * confident-looking `s`.
     */
    public const val MAX_OFFSET_M: Double = 60.0

    public fun build(session: Session, laps: LapSet, frame: TrackFrame): TrackTrace {
        val fixes = session.usableFixes
        val dropped = mutableListOf<String>()

        val traces = laps.cleanLaps.mapNotNull { lap ->
            val within = fixes.filter { it.tNanos in lap.startTNanos..lap.endTNanos }
            if (within.size < 2) {
                dropped += "lap ${lap.index}: only ${within.size} usable fixes"
                return@mapNotNull null
            }

            var previous: Double? = null
            var wraps = 0.0
            var offTrack = 0
            val points = within.map { fix ->
                val at = frame.project(fix.enu)
                if (at.offsetM > MAX_OFFSET_M) offTrack++

                // Measured from the line, and unwrapped. `s` is cyclic and a lap is
                // not: without this, the moment the rider passes the line — which is
                // the first and last fix of every lap — s falls from the lap length
                // back to nearly zero and every later interpolation reads backwards.
                // `deltaS` also lets the first fix sit a metre *before* the line and
                // come back as -1 rather than as a whole lap.
                var s = frame.deltaS(0.0, at.sM) + wraps
                previous?.let { last ->
                    if (s < last - frame.lengthM / 2) {
                        wraps += frame.lengthM
                        s += frame.lengthM
                    }
                }
                previous = s

                TracePoint(
                    tNanos = fix.tNanos,
                    sM = s,
                    nM = at.nM,
                    speedMps = fix.speedMps,
                    speedAccuracyMps = fix.speedAccuracyMps,
                )
            }

            if (offTrack > within.size / 2) {
                dropped += "lap ${lap.index}: $offTrack of ${within.size} fixes more than " +
                    "${MAX_OFFSET_M.toInt()} m off the centreline — wrong track?"
                return@mapNotNull null
            }

            LapTrace(
                lapIndex = lap.index,
                points = points,
                startSeconds = lap.startTNanos / 1e9,
                endSeconds = lap.endTNanos / 1e9,
            )
        }

        return TrackTrace(traces, frame, dropped.joinToString("; "))
    }
}
