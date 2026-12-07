package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.format.track.TrackDefinition
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.hypot

/**
 * Where a point is *on the track*, rather than where it is on the Earth.
 *
 * [sM] is distance along the centreline from the start/finish line, and [nM] is how far
 * to the side of it. Together they are stage 8 of the pipeline
 * (handbook/11-engineering.html §4) and the frame every later stage works in, because they
 * are the only coordinates in which two laps are comparable: east and north say where
 * the motorcycle was, and `(s, n)` says where it was *on the lap*.
 */
public data class TrackPosition(
    /** Metres along the centreline from the start/finish line, in the direction of travel. */
    val sM: Double,
    /**
     * Signed metres to the side of the centreline. **Positive is left** of the
     * direction of travel.
     *
     * Left-positive follows the right-handed convention the ENU frame already uses, so
     * a positive cross product means a positive `n` and nothing has to be negated. The
     * alternative — positive to the right, because riders think about the right-hand
     * side of the track — would read better in one report and be wrong in every
     * rotation downstream.
     */
    val nM: Double,
    /** Centreline heading at [sM], degrees clockwise from north. */
    val headingDeg: Double,
    /** Index of the centreline segment the point fell on. */
    val segmentIndex: Int,
) {
    /** How far off the centreline, unsigned. Large values mean the point is not on this track. */
    public val offsetM: Double get() = abs(nM)
}

/**
 * A track centreline, as the thing you measure positions against.
 *
 * Built once per track and reused for every lap and every session at that venue. The
 * centreline is resampled to an even step at construction, because the one that comes
 * out of OpenStreetMap has vertices wherever a mapper happened to click — fifty metres
 * apart on a straight and two metres apart in a hairpin — and curvature computed over
 * uneven spacing is a measure of the mapper, not the corner.
 *
 * **`s = 0` is the start/finish line**, not the first point of the stored centreline.
 * Everything downstream counts a lap from the line, so doing the rotation once here is
 * cheaper than remembering to do it in five places.
 */
public class TrackFrame private constructor(
    /** Resampled centreline in session ENU, evenly spaced, first point at the line. */
    public val points: List<Vec3>,
    public val lengthM: Double,
    public val stepM: Double,
    /** True when the centreline closes on itself, which a circuit does and a loop may not. */
    public val isClosed: Boolean,
) {

    /** Cumulative distance along [points], same indexing. */
    private val cumulative: DoubleArray = DoubleArray(points.size).also { acc ->
        for (i in 1 until points.size) {
            acc[i] = acc[i - 1] + (points[i] - points[i - 1]).horizontalNorm
        }
    }

    /**
     * The nearest point on the centreline, as `(s, n)`.
     *
     * Every segment is tested rather than searching outward from a guess. A hairpin
     * brings two stretches of track within a few metres of each other, and a search
     * that stops at the first close segment will put the exit of a corner at the
     * entry's `s` — which reads as the rider teleporting backwards mid-lap, and is the
     * kind of fault that only shows up on the one track that has a hairpin.
     */
    public fun project(point: Vec3): TrackPosition {
        var bestIndex = 0
        var bestT = 0.0
        var bestDistanceSq = Double.MAX_VALUE

        for (i in 0 until points.size - 1) {
            val a = points[i]
            val b = points[i + 1]
            val vx = b.x - a.x
            val vy = b.y - a.y
            val lenSq = vx * vx + vy * vy
            if (lenSq <= 0.0) continue
            val t = (((point.x - a.x) * vx + (point.y - a.y) * vy) / lenSq).coerceIn(0.0, 1.0)
            val dx = point.x - (a.x + vx * t)
            val dy = point.y - (a.y + vy * t)
            val distanceSq = dx * dx + dy * dy
            // Strictly less than, so an exact tie keeps the earlier segment and the
            // answer does not depend on iteration order.
            if (distanceSq < bestDistanceSq) {
                bestDistanceSq = distanceSq
                bestIndex = i
                bestT = t
            }
        }

        val a = points[bestIndex]
        val b = points[bestIndex + 1]
        val vx = b.x - a.x
        val vy = b.y - a.y
        val segmentLength = hypot(vx, vy)
        val s = cumulative[bestIndex] + segmentLength * bestT

        // Left of travel is a positive cross product of the tangent with the offset.
        val ox = point.x - (a.x + vx * bestT)
        val oy = point.y - (a.y + vy * bestT)
        val cross = if (segmentLength > 0.0) (vx * oy - vy * ox) / segmentLength else 0.0

        return TrackPosition(
            sM = s,
            nM = cross,
            headingDeg = headingOf(vx, vy),
            segmentIndex = bestIndex,
        )
    }

    /** The centreline point at [sM], wrapping on a closed track. */
    public fun pointAt(sM: Double): Vec3 {
        val s = normalise(sM)
        val i = indexAt(s)
        val span = cumulative[i + 1] - cumulative[i]
        val f = if (span <= 0.0) 0.0 else (s - cumulative[i]) / span
        return points[i] + (points[i + 1] - points[i]) * f
    }

    /** Centreline heading at [sM], degrees clockwise from north. */
    public fun headingAt(sM: Double): Double {
        val i = indexAt(normalise(sM))
        return headingOf(points[i + 1].x - points[i].x, points[i + 1].y - points[i].y)
    }

    /**
     * Index of the segment containing [s].
     *
     * The points are evenly spaced by construction, so this is arithmetic rather than a
     * search. The walk afterwards covers the one segment that is not — the short
     * remainder that closes the lap.
     */
    private fun indexAt(s: Double): Int {
        var i = (s / stepM).toInt().coerceIn(0, points.size - 2)
        while (i > 0 && cumulative[i] > s) i--
        while (i < points.size - 2 && cumulative[i + 1] < s) i++
        return i
    }

    /**
     * Signed curvature at [sM] in radians per metre, positive turning left.
     *
     * Measured over [CURVATURE_WINDOW_M] of arc either side rather than between
     * neighbouring samples. Three adjacent points a few metres apart on a GNSS-derived
     * centreline describe the noise, not the corner; the window is the shortest arc a
     * motorcycle corner actually occupies, so it is a property of the vehicle and not
     * something the track could tell us.
     */
    public fun curvatureAt(sM: Double): Double {
        if (lengthM <= 2 * CURVATURE_WINDOW_M) return 0.0
        val before = headingAt(sM - CURVATURE_WINDOW_M)
        val after = headingAt(sM + CURVATURE_WINDOW_M)
        val turnRad = Math.toRadians(signedHeadingDelta(before, after))
        // Left is positive n, and a heading that decreases clockwise-from-north is a
        // left turn, so the delta is negated to agree with the sign of n.
        return -turnRad / (2 * CURVATURE_WINDOW_M)
    }

    /** Wraps [sM] into `[0, lengthM)` on a closed track, clamps it on an open one. */
    public fun normalise(sM: Double): Double = when {
        !isClosed -> sM.coerceIn(0.0, lengthM)
        lengthM <= 0.0 -> 0.0
        else -> ((sM % lengthM) + lengthM) % lengthM
    }

    /**
     * Shortest signed distance from [fromS] to [toS] along the track.
     *
     * On a closed track the way round matters: 10 m before the line and 10 m after it
     * are 20 m apart, not a lap minus 20.
     */
    public fun deltaS(fromS: Double, toS: Double): Double {
        if (!isClosed) return toS - fromS
        var d = normalise(toS) - normalise(fromS)
        if (d > lengthM / 2) d -= lengthM
        if (d < -lengthM / 2) d += lengthM
        return d
    }

    public companion object {

        /**
         * Arc over which curvature is measured, either side of the point.
         *
         * Not a track parameter — a hairpin on a kart track and a hairpin on a circuit
         * are both ridden in about the same number of metres, because both are limited
         * by the same motorcycle. Widening this would smooth a chicane into a straight;
         * narrowing it would turn centreline noise into corners.
         */
        public const val CURVATURE_WINDOW_M: Double = 15.0

        /** Target resampling steps around the lap, before the clamp below. */
        public const val TARGET_SAMPLES: Int = 400

        public const val MIN_STEP_M: Double = 2.0
        public const val MAX_STEP_M: Double = 10.0

        /** A centreline that does not come back within this far of its start is open. */
        public const val CLOSURE_TOLERANCE_M: Double = 25.0

        /**
         * Builds a frame from a track file, in a session's ENU frame.
         *
         * Returns null when the track has no centreline — a lap can still be timed
         * against a start/finish line alone, and refusing the whole session because
         * nobody has drawn a centreline yet would be the wrong trade.
         */
        public fun of(track: TrackDefinition, frame: EnuFrame): TrackFrame? {
            if (track.centerline.size < 2) return null
            val enu = track.centerline.map {
                frame.toEnu(GeoPoint(it.latDeg, it.lonDeg))
            }
            val startFinish = track.startFinish?.let {
                frame.toEnu(GeoPoint(it.centerLatDeg, it.centerLonDeg))
            }
            return of(enu, startFinish)
        }

        /**
         * Builds a frame from a polyline already in ENU.
         *
         * [startFinish] rotates the centreline so `s = 0` is the line. Without one,
         * `s = 0` is the first stored point, which is arbitrary but consistent — and
         * the report says so rather than implying a lap starts there.
         */
        public fun of(centreline: List<Vec3>, startFinish: Vec3? = null): TrackFrame? {
            if (centreline.size < 2) return null

            val closed = (centreline.last() - centreline.first()).horizontalNorm <= CLOSURE_TOLERANCE_M
            val working = if (closed && centreline.last() != centreline.first()) {
                centreline + centreline.first()
            } else {
                centreline
            }

            val rawLength = (1 until working.size).sumOf {
                (working[it] - working[it - 1]).horizontalNorm
            }
            if (rawLength <= 0.0) return null

            val step = (rawLength / TARGET_SAMPLES).coerceIn(MIN_STEP_M, MAX_STEP_M)
            val resampled = resample(working, rawLength, step)
            val frame = TrackFrame(resampled, rawLength, step, closed)

            if (startFinish == null || !closed) return frame

            // Rotate so the line is s = 0. Done by rebuilding rather than by carrying an
            // offset, so that every consumer of `points` sees the same origin as every
            // consumer of `s` — an offset held on the side is a thing to forget.
            val at = frame.project(startFinish)
            if (at.sM <= 0.0) return frame
            val shift = at.sM
            val rotated = buildList {
                var d = 0.0
                while (d < rawLength) {
                    add(frame.pointAt(shift + d))
                    d += step
                }
                add(frame.pointAt(shift))
            }
            return TrackFrame(rotated, rawLength, step, true)
        }

        /** Even-step resampling of a polyline, keeping its endpoints and total length. */
        private fun resample(points: List<Vec3>, totalLength: Double, step: Double): List<Vec3> {
            val cum = DoubleArray(points.size)
            for (i in 1 until points.size) {
                cum[i] = cum[i - 1] + (points[i] - points[i - 1]).horizontalNorm
            }
            val out = mutableListOf<Vec3>()
            var segment = 0
            var target = 0.0
            while (target < totalLength) {
                while (segment < points.size - 2 && cum[segment + 1] < target) segment++
                val span = cum[segment + 1] - cum[segment]
                val f = if (span <= 0.0) 0.0 else (target - cum[segment]) / span
                out += points[segment] + (points[segment + 1] - points[segment]) * f
                target += step
            }
            out += points.last()
            return out
        }

        private fun headingOf(east: Double, north: Double): Double {
            val deg = Math.toDegrees(atan2(east, north))
            return if (deg < 0) deg + 360.0 else deg
        }

        /** Heading difference in `(-180, 180]`, so a turn past north does not read as 350°. */
        public fun signedHeadingDelta(fromDeg: Double, toDeg: Double): Double {
            var d = (toDeg - fromDeg) % 360.0
            if (d > 180.0) d -= 360.0
            if (d <= -180.0) d += 360.0
            return d
        }
    }
}
