package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.LineGeometry
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.track.TrackLine
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Finds where the rider crossed the start/finish line, and turns that into laps.
 *
 * This is the whole product resting on one geometric test, so it is worth saying what
 * goes wrong when it is done casually. A real RaceChrono session at Aruani Grid on
 * 2026-10-17 rode about 11.4 laps of an 812 m circuit and reported **three**, with a
 * "best lap" of 32.07 s covering five metres of travel — the bike standing still beside
 * a 50 m wide bidirectional trap, tripping it over and over. Every headline number on
 * that session was wrong, and nothing in the app said so.
 *
 * Three things here exist because of that failure:
 *
 *  - **Direction.** A one-way gate only counts a crossing travelled the right way.
 *  - **Distance, not time, debounces.** A rider stopped on the line covers no ground, so
 *    a distance rule rejects what a time rule would wave through. The threshold comes
 *    from the *circuit's own length*, so it holds on a 1 km kart track and a 5.5 km
 *    circuit without being told which it is (docs/10-product-spec.html §2.5.1).
 *  - **Crossings are solved, not snapped.** At 1 Hz and 100 km/h, fixes are 28 m apart,
 *    so rounding to the nearest fix would cost up to half a second. The crossing time is
 *    interpolated inside the interval using the speed at both ends.
 *
 * A fourth was added after 2026-11-01, when this code found 3, 4 and 1 laps at Aruani
 * against RaceChrono's 6, 13 and 9 on the same phone:
 *
 *  - **The threshold is never derived from the crossings this detector found.** It used
 *    to be the median gap between them, which makes a missed crossing self-reinforcing:
 *    miss one, the median gap becomes two laps, the floor becomes a whole lap, and the
 *    next genuine crossing is below it. Across the three Aruani sessions that floor came
 *    out at 857 m, 395 m and 1069 m on one 809 m circuit — two of them above a lap, a
 *    state no genuine crossing could be admitted from. The circuit's length was in the
 *    track file the whole time.
 *
 * On the Aruani data that loop had not actually cost a lap yet: every crossing the floor
 * rejected was 357 m or less, nowhere near a lap, and the counts after the change are
 * still 3, 4 and 1. What lost those laps is the gate test, which produced only 5, 7 and 3
 * candidate crossings for 28 ridden laps (docs/17-first-trackday-rca.html F2, and ADR 0015
 * for the correction to F3). `AruaniLapDebounceTest` pins all of it.
 */
public object LapDetector {

    /**
     * A candidate crossing closer than this fraction of a lap of the circuit is a
     * re-trigger, not a lap.
     *
     * Half is deliberately generous, for two reasons. A genuine short lap — a cut track,
     * a missed corner — should still appear and be flagged, because hiding it would be
     * the same failure in the other direction. And the distance we measure along the
     * ridden path can be well short of the ground truth when the receiver's solution
     * collapses: on 2026-11-01 it was 30-40 % low (docs/17-first-trackday-rca.html §4), so
     * a real 809 m lap measured about 500 m. Half of the circuit leaves room for that
     * and still rejects a bike wobbling across the line.
     *
     * It is a fraction of the **track's** length, never of anything this detector
     * measured. See the class KDoc.
     */
    public const val MIN_LAP_DISTANCE_FRACTION: Double = 0.5

    /**
     * Two detections closer than this along the path are one crossing.
     *
     * Not a track-scale parameter, so it does not need deriving: it is the statement
     * that a lap is longer than a metre, which is true of every circuit there is.
     */
    public const val SAME_CROSSING_M: Double = 1.0

    /** Rounding slack on the dimensionless intersection parameters. 1e-9 of a 20 m segment is 20 nm. */
    private const val PARAMETER_EPSILON: Double = 1e-9

    /**
     * A crossing only counts if the bike was demonstrably moving: speed must exceed this
     * many standard deviations of the receiver's own speed accuracy.
     *
     * This is the rule that kills the failure we found in RaceChrono's Aruani session —
     * a bike parked beside the gate, position noise walking it back and forth across the
     * line, producing a 32-second "best lap" over five metres. Three sigma says the
     * movement is real and not the receiver guessing.
     */
    public const val MOVING_SIGMAS: Double = 3.0

    /**
     * Fallback when the receiver reports no speed accuracy: walking pace.
     *
     * Not a track-scale parameter, so it needs no deriving. It is the claim that nobody
     * completes a lap slower than a stroll.
     */
    public const val MIN_CROSSING_SPEED_MPS: Double = 0.5

    /**
     * How far the distance implied by the speeds may differ from the distance actually
     * covered before the speed model is discarded.
     *
     * Wide on purpose. Normal riding at 1 Hz sits around 0.99 — the straight chord is a
     * shade shorter than the ridden arc — and even hard braking stays well inside. What
     * this catches is the gross disagreement that means something is broken.
     */
    public val SPEED_GEOMETRY_AGREEMENT: ClosedFloatingPointRange<Double> = 0.5..2.0

    /**
     * @param track the circuit's centreline, when we hold one. Used for one thing only:
     *   the length of a lap, which is what the re-trigger floor is a fraction of. Null is
     *   an ordinary case — the primary track-creation path is a rider arriving somewhere
     *   we have never heard of (P6), and `StartFinishPlacement` runs this detector
     *   precisely in order to *find* the loop. Without it the floor falls back to the
     *   median gap between crossings, which is the rule F3 condemned, so the fallback
     *   says so out loud in [LapSet.note] rather than reading like a measurement.
     */
    public fun detect(session: Session, startFinish: TrackLine, track: TrackFrame? = null): LapSet {
        val gate = TrackMap.lineGeometry(startFinish, session.frame)
        val fixes = session.usableFixes
        if (fixes.size < 2) {
            return LapSet(emptyList(), emptyList(), 0.0, "fewer than two usable fixes")
        }

        val candidates = mutableListOf<Crossing>()
        // Distance along the ridden path at each usable fix. Kept rather than discarded
        // because everything downstream that asks "where in the lap" — sectors, brake
        // points, corner phases — must measure it the same way the crossings did, or the
        // two quietly disagree about where the lap starts.
        val cumulative = DoubleArray(fixes.size)
        var travelled = 0.0
        for (i in 0 until fixes.size - 1) {
            val a = fixes[i]
            val b = fixes[i + 1]
            val segment = pathLength(a, b)
            val hit = intersect(a.enu, b.enu, gate, startFinish.uniDirectional)
            if (hit != null && isMoving(a, b, hit)) {
                candidates += Crossing(
                    tNanos = interpolateTime(a, b, hit),
                    distanceM = travelled + segment * hit,
                    fixIndex = i,
                )
            }
            travelled += segment
            cumulative[i + 1] = travelled
        }

        // A fix that lands on the gate is found twice — once closing the segment before
        // it and once opening the segment after. That is one crossing seen from both
        // sides, not two, and left in it would poison the median below with zero-length
        // spans. Collapsing it here also covers a path that wobbles across the line
        // within a metre, which is well inside the position noise.
        val merged = mutableListOf<Crossing>()
        for (c in candidates) {
            val last = merged.lastOrNull()
            if (last == null || c.distanceM - last.distanceM > SAME_CROSSING_M) merged += c
        }

        if (merged.size < 2) {
            return LapSet(emptyList(), merged, travelled, "only ${merged.size} crossing(s) found",
                cumulativeDistanceM = cumulative.toList())
        }
        val candidatesDeduped = merged.toList()

        // The re-trigger floor. A lap of this circuit is a fact about the circuit, so it
        // comes from the centreline and not from the crossings found — see the class
        // KDoc for what the alternative cost us.
        val circuitLapM = track?.takeIf { it.isClosed && it.lengthM > 0.0 }?.lengthM
        val floorBasisM = circuitLapM ?: run {
            // No centreline, so there is nothing to ask. Median, not mean: one spurious
            // crossing should not move it.
            val spans = candidatesDeduped.zipWithNext { x, y -> y.distanceM - x.distanceM }.sorted()
            spans[spans.size / 2]
        }
        val minLapM = floorBasisM * MIN_LAP_DISTANCE_FRACTION

        val kept = mutableListOf(candidatesDeduped.first())
        for (c in candidatesDeduped.drop(1)) {
            if (c.distanceM - kept.last().distanceM >= minLapM) kept += c
        }

        // What a lap of *this session* measured, for judging one lap against the others.
        // A separate question from the floor above, and it has to stay separate: the
        // floor asks "could this be a lap of this circuit at all", which only the track
        // can answer, while comparability asks "is this lap like your others", which only
        // the session can. Conflating them is how an 809 m circuit got a 1069 m floor.
        val typicalLapM = kept
            .zipWithNext { x, y -> y.distanceM - x.distanceM }
            .sorted()
            .let { if (it.isEmpty()) 0.0 else it[it.size / 2] }

        val gaps = session.ingest.gaps
        val laps = kept.zipWithNext { start, end ->
            val distance = end.distanceM - start.distanceM
            Lap(
                index = 0,
                startTNanos = start.tNanos,
                endTNanos = end.tNanos,
                distanceM = distance,
                validity = validity(distance, typicalLapM),
                spansGap = gaps.any { it.afterTNanos in start.tNanos until end.tNanos },
            )
        }.mapIndexed { i, lap -> lap.copy(index = i + 1) }

        return LapSet(
            laps = laps,
            crossings = kept,
            sessionDistanceM = travelled,
            note = buildString {
                if (candidatesDeduped.size > kept.size) {
                    append(
                        "${candidatesDeduped.size - kept.size} re-trigger(s) rejected below " +
                            "${minLapM.toInt()} m",
                    )
                    append(
                        if (circuitLapM != null) {
                            " (half a lap of this ${circuitLapM.toInt()} m circuit)"
                        } else {
                            " (half the median gap between the crossings found — no centreline, " +
                                "so a missed crossing raises this floor)"
                        },
                    )
                }
            },
            cumulativeDistanceM = cumulative.toList(),
        )
    }

    /**
     * Was the motorcycle actually moving through the gate?
     *
     * Speed is interpolated to the crossing and compared against the receiver's own
     * reported accuracy, so the test is "this is not noise" rather than a guess at what
     * counts as slow. A stationary bike has a speed indistinguishable from zero, and
     * every crossing it appears to make is the position wandering.
     */
    private fun isMoving(a: FixSample, b: FixSample, fraction: Double): Boolean {
        val speed = a.speedMps + (b.speedMps - a.speedMps) * fraction
        val accuracy = listOf(a.speedAccuracyMps, b.speedAccuracyMps)
            .filter { it.isFinite() && it > 0.0 }
            .maxOrNull()
        val floor = if (accuracy != null) accuracy * MOVING_SIGMAS else MIN_CROSSING_SPEED_MPS
        return speed > floor
    }

    /**
     * How far the motorcycle actually travelled between two fixes.
     *
     * **Not the straight line between them.** At 1 Hz a rider covers 16-22 m between
     * fixes, and on a kart-track corner the chord through that arc is measurably shorter
     * than the road. Measured on an 809 m simulated lap of Aruani, chords lose 13 m —
     * 1.6% — and worse, they lose a *different* amount each lap depending on where the
     * samples happen to land, which turns into lap-time scatter that has nothing to do
     * with the riding.
     *
     * Integrating the speed removes it. Doppler speed is the channel this project trusts
     * over position (docs/03-accuracy-playbook.html §1), and the distance it implies is
     * the path, not the chord.
     *
     * Falls back to the chord when the two disagree badly, which is what a GNSS glitch
     * looks like — the same guard the crossing interpolation uses, for the same reason.
     */
    /**
     * Metres between two fixes.
     *
     * Delegates to [PathLength], which is where the method and the measurements behind
     * it live. It moved there when the session digest needed the same answer: lap
     * debounce and "how far did you ride" measuring distance differently would be two
     * parts of this app disagreeing about one ride.
     */
    private fun pathLength(a: FixSample, b: FixSample): Double = PathLength.between(a, b)

    /**
     * Where, as a fraction along a→b, the path crosses the gate. Null if it does not.
     *
     * Standard segment intersection. The direction test uses the *path's* heading rather
     * than the receiver's reported bearing, which is only accurate to about 10 degrees
     * while moving and worse when slow.
     */
    private fun intersect(a: Vec3, b: Vec3, gate: LineGeometry, uniDirectional: Boolean): Double? {
        val rx = b.x - a.x
        val ry = b.y - a.y
        val sx = gate.b.x - gate.a.x
        val sy = gate.b.y - gate.a.y
        val denominator = rx * sy - ry * sx
        if (abs(denominator) < 1e-12) return null // parallel, or no movement at all

        val qpx = gate.a.x - a.x
        val qpy = gate.a.y - a.y
        val t = (qpx * sy - qpy * sx) / denominator
        val u = (qpx * ry - qpy * rx) / denominator
        // Inclusive of the endpoints, with room for rounding. A fix that lands exactly on
        // the gate is a crossing, and whether the arithmetic puts it at +1e-18 or -1e-18
        // must not decide whether a lap exists.
        if (t < -PARAMETER_EPSILON || t > 1.0 + PARAMETER_EPSILON) return null
        if (u < -PARAMETER_EPSILON || u > 1.0 + PARAMETER_EPSILON) return null

        if (uniDirectional) {
            val along = rx * gate.travelEast + ry * gate.travelNorth
            if (along <= 0.0) return null
        }
        return t
    }

    /**
     * The crossing's timestamp, solved inside the interval.
     *
     * Speed is known at both ends and is the channel we trust, so the distance covered
     * is integrated under a linear speed ramp rather than assumed constant. Over a 1 s
     * interval while braking hard from 160 km/h, constant-speed interpolation is out by
     * several metres; this is out by centimetres.
     */
    private fun interpolateTime(a: FixSample, b: FixSample, fraction: Double): Long {
        val dtSeconds = (b.tNanos - a.tNanos) / 1e9
        if (dtSeconds <= 0.0) return a.tNanos
        val segment = (b.enu - a.enu).horizontalNorm
        val distance = segment * fraction
        val v0 = a.speedMps
        val v1 = b.speedMps

        // Only trust the speed model where it agrees with the ground the bike covered.
        // A GNSS glitch that jumps the position, or a gap stitched across, leaves the two
        // describing different journeys — and the solve below would then place the
        // crossing confidently in the wrong place. When they disagree, fall back to
        // spreading the interval evenly, which is wrong by at most the interval itself
        // rather than wrong by an unbounded amount.
        val predicted = (v0 + v1) / 2.0 * dtSeconds
        val consistent = predicted > 1e-6 && segment > 1e-6 &&
            segment / predicted in SPEED_GEOMETRY_AGREEMENT
        if (!consistent) return a.tNanos + (dtSeconds * fraction * 1e9).toLong()

        val acceleration = (v1 - v0) / dtSeconds

        // Solve v0*t + a*t^2/2 = distance for t in [0, dt]; fall back to the geometric
        // fraction when the speeds cannot explain the distance (a gap, or a bad fix).
        val t = if (abs(acceleration) < 1e-6) {
            if (v0 > 1e-6) distance / v0 else dtSeconds * fraction
        } else {
            val discriminant = v0 * v0 + 2.0 * acceleration * distance
            if (discriminant < 0.0) {
                dtSeconds * fraction
            } else {
                val root = (-v0 + sqrt(discriminant)) / acceleration
                if (root.isFinite() && root >= 0.0) root else dtSeconds * fraction
            }
        }
        val clamped = t.coerceIn(0.0, dtSeconds)
        return a.tNanos + (clamped * 1e9).toLong()
    }

    private fun validity(distanceM: Double, typicalLapM: Double): LapValidity = when {
        typicalLapM <= 0.0 -> LapValidity.UNKNOWN
        distanceM < typicalLapM * 0.9 -> LapValidity.SHORT
        distanceM > typicalLapM * 1.1 -> LapValidity.LONG
        else -> LapValidity.CLEAN
    }
}

public data class Crossing(
    val tNanos: Long,
    /** Distance along the ridden path at the crossing, from the session's first usable fix. */
    val distanceM: Double,
    /** Index into the usable fixes of the sample before the crossing. */
    val fixIndex: Int,
)

public data class Lap(
    val index: Int,
    val startTNanos: Long,
    val endTNanos: Long,
    val distanceM: Double,
    val validity: LapValidity,
    /**
     * True when a GNSS dropout falls inside this lap.
     *
     * The lap time can still be right — the crossings either side may both be clean —
     * but part of the lap was not observed, so anything derived from *within* it is
     * missing a piece. Shown rather than used to discard: the rider decides.
     */
    val spansGap: Boolean = false,
) {
    public val durationSeconds: Double get() = (endTNanos - startTNanos) / 1e9
}

/**
 * Whether a lap is comparable with the others.
 *
 * A lap that is not clean is still shown, with its reason. Hiding an odd lap is how a
 * session summary ends up confidently describing something that did not happen.
 */
public enum class LapValidity(public val riderFacing: String) {
    CLEAN("clean"),
    SHORT("shorter than your other laps — cut the track, or a missed crossing"),
    LONG("longer than your other laps — went off, or a missed crossing"),
    UNKNOWN("not enough laps to judge"),
}

public data class LapSet(
    val laps: List<Lap>,
    val crossings: List<Crossing>,
    val sessionDistanceM: Double,
    val note: String,
    /** Distance along the path at each usable fix, same indexing as `session.usableFixes`. */
    val cumulativeDistanceM: List<Double> = emptyList(),
) {
    /** Comparable laps: the right length, and fully observed. */
    public val cleanLaps: List<Lap>
        get() = laps.filter { it.validity == LapValidity.CLEAN && !it.spansGap }
    public val best: Lap? get() = cleanLaps.minByOrNull { it.durationSeconds }
}
