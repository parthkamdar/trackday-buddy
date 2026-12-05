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
 *
 * Corrected 2026-12-05: those 5, 7 and 3 were counted *after* the moving test, which was
 * itself refusing real crossings — see [isMoving]. The geometry alone gives 6, 11 and 3
 * on those sessions, and on the Pixel 10 at the same track it misses nothing: all 28
 * crossings RaceChrono counted from the identical fixes (`AruaniPixelLapDetectionTest`).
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
     * A span holding at least this many laps means a crossing was missed.
     *
     * 1.6 rather than 2.0 on purpose. A missed crossing produces a span of about two
     * laps, but our measured distance runs short — 30-40 % low at Aruani
     * (docs/17-first-trackday-rca.html §4) — so two real laps can measure 1.6. Setting
     * it at 2.0 would under-report exactly the sessions where the gate fails worst,
     * which is the wrong direction for a warning to err in. Above a long lap by any
     * reading: a rider who goes off and rejoins does not ride 1.6 laps between
     * crossings.
     */
    private const val MISSED_GATE_LAPS: Double = 1.6

    /**
     * For the note only: [RadiusGate.MAX_GATE_LAP_FRACTION] as the denominator a reader
     * would say out loud, so "a 16th of this 809 m circuit" stays true if the fraction
     * ever changes.
     */
    private val MAX_GATE_LAP_DENOMINATOR: Int =
        Math.round(1.0 / RadiusGate.MAX_GATE_LAP_FRACTION).toInt()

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
    public fun detect(
        session: Session,
        startFinish: TrackLine,
        track: TrackFrame? = null,
        mode: GateMode = GateMode.LINE,
    ): LapSet {
        val gate = TrackMap.lineGeometry(startFinish, session.frame)
        val fixes = session.usableFixes
        if (fixes.size < 2) {
            return LapSet(emptyList(), emptyList(), 0.0, "fewer than two usable fixes")
        }

        // Distance along the ridden path at each usable fix. Kept rather than discarded
        // because everything downstream that asks "where in the lap" — sectors, brake
        // points, corner phases — must measure it the same way the crossings did, or the
        // two quietly disagree about where the lap starts.
        //
        // Computed in a pass of its own, ahead of the gate test, because the radius gate
        // needs the whole array before it can place a crossing. Both gates then measure
        // the crossing's distance against the same numbers.
        val cumulative = DoubleArray(fixes.size)
        var travelled = 0.0
        for (i in 0 until fixes.size - 1) {
            travelled += pathLength(fixes[i], fixes[i + 1])
            cumulative[i + 1] = travelled
        }

        val circuitLapM = track?.takeIf { it.isClosed && it.lengthM > 0.0 }?.lengthM

        var gateNote = ""
        val candidates: List<Crossing> = when (mode) {
            GateMode.LINE -> lineCrossings(fixes, gate, startFinish.uniDirectional, cumulative)
            GateMode.RADIUS -> {
                val radiusM = RadiusGate.radiusFor(fixes, circuitLapM)
                if (radiusM == null) {
                    // Nothing measured to derive a radius from, so no radius is
                    // substituted. Said out loud rather than silently falling back to
                    // the line gate, which would report a different gate's answer under
                    // this one's name.
                    gateNote = "radius gate suppressed: the session never moved far " +
                        "enough between fixes to derive a radius"
                    emptyList()
                } else {
                    gateNote = "radius gate at ${radiusM.toInt()} m, derived from this " +
                        "session's fix spacing" +
                        if (circuitLapM != null) {
                            " and capped at a ${MAX_GATE_LAP_DENOMINATOR}th of this " +
                                "${circuitLapM.toInt()} m circuit"
                        } else {
                            " (no centreline, so nothing caps it)"
                        }
                    RadiusGate.crossings(
                        fixes = fixes,
                        gate = gate,
                        uniDirectional = startFinish.uniDirectional,
                        radiusM = radiusM,
                        cumulativeDistanceM = cumulative,
                        medianFixIntervalSeconds = medianFixIntervalSeconds(fixes),
                    )
                }
            }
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
            return LapSet(
                emptyList(),
                merged,
                travelled,
                note(gateNote, "only ${merged.size} crossing(s) found"),
                cumulativeDistanceM = cumulative.toList(),
                missedGatesUnknown = circuitLapM == null,
            )
        }
        val candidatesDeduped = merged.toList()

        // The re-trigger floor. A lap of this circuit is a fact about the circuit, so it
        // comes from the centreline and not from the crossings found — see the class
        // KDoc for what the alternative cost us.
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

        // The gate that was missed must be missed loudly. A lap longer than about one
        // lap of the circuit means the rider went past the line and we did not see it,
        // and absorbing that into a single long lap is the quiet failure P4 exists to
        // prevent: the lap time would be the sum of two laps and nothing would say so.
        val missed = missedGates(kept, circuitLapM)

        val retriggerNote = if (candidatesDeduped.size > kept.size) {
            "${candidatesDeduped.size - kept.size} re-trigger(s) rejected below " +
                "${minLapM.toInt()} m" +
                if (circuitLapM != null) {
                    " (half a lap of this ${circuitLapM.toInt()} m circuit)"
                } else {
                    " (half the median gap between the crossings found — no centreline, " +
                        "so a missed crossing raises this floor)"
                }
        } else {
            ""
        }
        val missedNote = if (missed.isEmpty()) {
            ""
        } else {
            "${missed.sumOf { it.gatesMissed }} gate crossing(s) MISSED across " +
                "${missed.size} span(s) — " +
                missed.joinToString("; ") {
                    "${it.spanM.toInt()} m span holds about ${"%.1f".format(it.laps)} laps"
                }
        }

        return LapSet(
            laps = laps,
            crossings = kept,
            sessionDistanceM = travelled,
            note = note(gateNote, retriggerNote, missedNote),
            cumulativeDistanceM = cumulative.toList(),
            missedGates = missed,
            missedGatesUnknown = circuitLapM == null,
        )
    }

    /**
     * Where the rider must have passed the line without the gate seeing it.
     *
     * Only answerable with a centreline: it is the circuit's lap length that says a
     * 1,700 m span cannot be one lap. Without one this returns nothing, which is "we
     * cannot tell" rather than "none" — and [LapSet.missedGatesUnknown] is what says so,
     * because an empty list that means two different things is how a silent failure gets
     * in.
     *
     * The test is deliberately conservative. A span is only called a miss when it holds
     * at least [MISSED_GATE_LAPS] laps, so an ordinary long lap — a rider going off and
     * rejoining — is not reported as a missed gate. At Aruani the spans this flags run
     * to 3,038 m on an 809 m circuit, which is not a long lap by any reading.
     */
    private fun missedGates(kept: List<Crossing>, circuitLapM: Double?): List<MissedGate> {
        if (circuitLapM == null || circuitLapM <= 0.0) return emptyList()
        return kept.zipWithNext { start, end ->
            val span = end.distanceM - start.distanceM
            val laps = span / circuitLapM
            if (laps >= MISSED_GATE_LAPS) {
                MissedGate(
                    afterTNanos = start.tNanos,
                    beforeTNanos = end.tNanos,
                    spanM = span,
                    laps = laps,
                    // Round rather than truncate: a 1.9-lap span is far likelier to be
                    // two laps with one crossing lost than one lap ridden 90 % long.
                    gatesMissed = Math.round(laps).toInt() - 1,
                )
            } else {
                null
            }
        }.filterNotNull().filter { it.gatesMissed > 0 }
    }

    /** Joins the note fragments that are non-empty, so an absent one leaves no debris. */
    private fun note(vararg parts: String): String =
        parts.filter { it.isNotBlank() }.joinToString(". ")

    /**
     * Median seconds between consecutive usable fixes.
     *
     * Measured rather than assumed: the Aruani sessions ran at 0.97, 0.87 and 0.76 Hz
     * on a receiver asked for 10 Hz, so a nominal rate would be wrong by a third.
     */
    private fun medianFixIntervalSeconds(fixes: List<FixSample>): Double {
        val intervals = ArrayList<Double>(fixes.size)
        for (i in 0 until fixes.size - 1) {
            val dt = (fixes[i + 1].tNanos - fixes[i].tNanos) / 1e9
            if (dt > 0.0) intervals += dt
        }
        if (intervals.isEmpty()) return 1.0
        intervals.sort()
        return intervals[intervals.size / 2]
    }

    /**
     * The line gate: a segment between two fixes intersected with the gate line.
     *
     * Kept alongside [GateMode.RADIUS] rather than replaced, so the two can be measured
     * against each other on the committed fixtures instead of one being swapped for the
     * other on an argument.
     */
    private fun lineCrossings(
        fixes: List<FixSample>,
        gate: LineGeometry,
        uniDirectional: Boolean,
        cumulative: DoubleArray,
    ): List<Crossing> {
        val candidates = mutableListOf<Crossing>()
        for (i in 0 until fixes.size - 1) {
            val a = fixes[i]
            val b = fixes[i + 1]
            val hit = intersect(a.enu, b.enu, gate, uniDirectional) ?: continue
            if (!isMoving(a, b)) continue
            candidates += Crossing(
                tNanos = interpolateTime(a, b, hit),
                distanceM = cumulative[i] + (cumulative[i + 1] - cumulative[i]) * hit,
                fixIndex = i,
            )
        }
        return candidates
    }

    /**
     * Was the motorcycle actually moving through the gate?
     *
     * The guard is against one failure: a bike parked beside the line, position noise
     * walking it back and forth across it — RaceChrono's 32-second "best lap" over five
     * metres at Aruani. A parked receiver reports a speed under walking pace, so a pair of
     * fixes [PathLength.isStandstill] calls stationary is not a crossing. It is the same
     * rule, with the same number, that decides whether the pair counts as distance, so a
     * refused crossing is exactly one that would have added no ground to the debounce.
     *
     * **What this replaced, and why.** Until 2026-12-05 the test was "the speed at the
     * crossing exceeds three times the worse of the two fixes' reported speed accuracy".
     * That tests "is the speed above zero" with the uncertainty of a *moving* fix, and a
     * moving fix's accuracy is wide: the Pixel 10 reported 1.5–3.3 m/s at Aruani's line,
     * which sits at a hairpin exit where riders pass at 6–14 m/s. Three sigma of that is
     * an implicit 4.6–10 m/s speed threshold at the gate — one nobody chose, and one that
     * bites hardest where a line sits at a slow corner exit. On the three 2026-12-05 Pixel sessions it refused
     * 9 of the 28 crossings RaceChrono counted from the identical fixes, and those 9 were
     * every lap we missed. A parked receiver reports 0.03–0.16 m/s accuracy and under
     * 0.8 m/s of speed on the same sessions, so the parked failure never needed a
     * moving fix's sigma to catch it. `AruaniPixelLapDetectionTest` pins all of it.
     */
    private fun isMoving(a: FixSample, b: FixSample): Boolean = !PathLength.isStandstill(a, b)

    /**
     * Metres between two fixes.
     *
     * Delegates to [PathLength], which is where the method and the measurements behind
     * it live. It moved there when the session digest needed the same answer: lap
     * debounce and "how far did you ride" measuring distance differently would be two
     * parts of this app disagreeing about one ride.
     *
     * **This changed meaning on 2026-11-06** and it changes the debounce with it. It
     * used to integrate Doppler speed; it now sums chords between positions, because
     * the phone contradicted the simulation that justified the old choice — see
     * [PathLength]. Every distance the floor is compared against moved as a result, and
     * `AruaniLapDebounceTest` records by how much. The floor itself did not move: it
     * comes from the circuit's centreline, which no distance method can touch.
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

        // The speeds give the *shape* of the interval — when in it the ground was covered —
        // and the chord gives where the line is along it. So the target is the same
        // fraction of the distance the speeds integrate to, not that fraction of the chord.
        // Until 2026-12-05 it was the chord's metres solved against the speeds' ramp, which
        // only lands on the far fix at fraction 1 when the two agree exactly. Out of
        // Aruani's hairpin they disagreed by up to 1.6x, inside the agreement window above,
        // and the crossing moved by up to 0.3 s on a 1 s interval
        // (AruaniPixelLapDetectionTest). An interpolation must reach its own endpoints.
        val distance = predicted * fraction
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

/**
 * Which geometry the start/finish gate is tested with.
 *
 * Both are kept, and that is the point: the line gate found 5, 7 and 3 candidate
 * crossings for 28 ridden laps at Aruani (6, 11 and 3 once its moving test stopped
 * refusing slow crossings, 2026-12-05), so a different geometry is worth a
 * measurement on the committed fixtures before anything is swapped
 * (docs/18-what-the-competitors-do.html §8.2). A swap defended by an argument is how
 * this project gets the defect it is organised against.
 */
public enum class GateMode {
    /**
     * A line of zero depth along the track, crossed by the segment between two fixes.
     *
     * The default, because it is what every committed result and every reported lap
     * count was produced with, and changing that under them would make the comparison
     * unreadable.
     */
    LINE,

    /** A point with a radius derived from the track, tested per fix. See [RadiusGate]. */
    RADIUS,
}

/**
 * A stretch of riding in which the rider passed the start/finish line unseen.
 *
 * **Never silently absorbed.** Without this, a missed crossing becomes one long lap
 * whose time is the sum of two, and the only hint is a `LONG` validity that reads like
 * a rider going off. P4 requires that a number we cannot stand behind says so, and a
 * lap built over an unseen crossing is such a number.
 */
public data class MissedGate(
    /** The crossing this span starts at. */
    val afterTNanos: Long,
    /** The crossing it ends at. */
    val beforeTNanos: Long,
    val spanM: Double,
    /** The span in laps of the circuit, as measured — which runs short. */
    val laps: Double,
    /** How many crossings the span implies were missed. At least one. */
    val gatesMissed: Int,
)

public data class LapSet(
    val laps: List<Lap>,
    val crossings: List<Crossing>,
    val sessionDistanceM: Double,
    val note: String,
    /** Distance along the path at each usable fix, same indexing as `session.usableFixes`. */
    val cumulativeDistanceM: List<Double> = emptyList(),
    /**
     * Spans where a crossing was missed. Empty either because none was, or because
     * there is no centreline to tell — [missedGatesUnknown] distinguishes the two.
     */
    val missedGates: List<MissedGate> = emptyList(),
    /**
     * True when no centreline was supplied, so whether a gate was missed cannot be
     * answered at all.
     *
     * Separate from an empty [missedGates] because "none were missed" and "we cannot
     * tell" are different answers, and presenting the second as the first is the
     * failure this field exists to prevent.
     */
    val missedGatesUnknown: Boolean = false,
) {
    /** Comparable laps: the right length, and fully observed. */
    public val cleanLaps: List<Lap>
        get() = laps.filter { it.validity == LapValidity.CLEAN && !it.spansGap }
    public val best: Lap? get() = cleanLaps.minByOrNull { it.durationSeconds }
}
