package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.map.LineGeometry
import com.trackdaybuddy.core.session.FixSample
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * A start/finish gate as a point with a radius, rather than a line.
 *
 * **Why this exists.** Our gate is a line, which has zero depth along the track and so
 * needs two fixes on opposite sides of it. Across three Aruani sessions holding 28
 * ridden laps it produced **5, 7 and 3 candidate crossings in total**
 * (handbook/17-first-trackday-rca.html §F2). The gate is not being crossed, which is why
 * ADR 0015 fixed a real defect in the debounce and did not fix lap detection: the
 * debounce had nothing to discard.
 *
 * TrackAddict uses a circle — a per-fix radius test, 20/35/50 m from a three-level code,
 * 35 m the default and the choice of 786 of its 1,270 tracks
 * (handbook/18-what-the-competitors-do.html §8.2). A 35 m radius is a zone 70 m deep; a
 * line is a zone 0 m deep. Aruani's own median spacing between consecutive moving fixes
 * measures 10.6-11.5 m, so their zone holds about six fixes and ours holds none.
 *
 * **We borrow the shape of the test, not the number.** Their tolerance is stored per
 * gate by whoever drew it, which is the weakness this project's rules exist to avoid;
 * ours is derived from the track and from the session's own sampling, and nothing is
 * stored on the gate. See [radiusFor].
 *
 * The other half of the borrow is the crossing-time extrapolation, and it is what makes
 * a single fix useful rather than merely suggestive: the distance from the fix to the
 * gate point along the fix's **own bearing**, divided by its speed, gives a time offset,
 * and the crossing is that fix's time plus the offset. It needs only speed and bearing,
 * which every fix already carries.
 */
public object RadiusGate {

    /**
     * How many fixes the gate zone should hold.
     *
     * The zone is two radii deep along the track, so the radius is half this many fix
     * spacings. Four is not a borrowed constant: it is the smallest number that leaves
     * the test working when one fix of a pass is dropped and a second is rejected on
     * quality, both of which Aruani did routinely (13 % and 24 % fix loss on S2 and S3).
     * At the spacing Aruani measured it lands on a zone about 64 m deep, which is where
     * TrackAddict's 35 m default also lands — arrived at from our own numbers rather
     * than copied.
     */
    public const val GATE_DEPTH_FIXES: Double = 4.0

    /**
     * The radius may never exceed this fraction of a lap of the circuit.
     *
     * A statement about geometry, not about any track: a zone an eighth of a lap deep
     * (two radii) can still not reach around to meet itself, so a single lap can never
     * put the rider inside the gate for its whole length. It binds on a very short
     * circuit or a very slow fix rate, and on nothing else — at Aruani the cap is 50.6 m
     * against a derived 32 m.
     */
    public const val MAX_GATE_LAP_FRACTION: Double = 1.0 / 16.0

    /**
     * How far the crossing time may be extrapolated from a fix, in fix intervals.
     *
     * Two, because an extrapolation reaching further than the sampling can corroborate
     * is a guess: beyond one interval there is another fix that should have been used
     * instead, and beyond two there is a gap
     * ([com.trackdaybuddy.core.session.SessionIngest.GAP_THRESHOLD_SECONDS] calls two
     * intervals a dropout for the same reason). At the 0.85–1.0 Hz this phone gives us
     * that works out at 2.0–2.4 s, which is where TrackAddict's flat ±2 s sits.
     */
    public const val MAX_EXTRAPOLATION_INTERVALS: Double = 2.0

    /**
     * The gate radius for this session on this track, in metres.
     *
     * Derived from two measured things and no stored one:
     *  - how far the motorcycle moves between fixes **while it is riding**, which is
     *    what decides whether a zone can hold a fix at all;
     *  - a lap of the circuit, which caps it.
     *
     * Standing-still intervals are excluded from the spacing, or a session with a long
     * stop in the pits would derive a radius from the pits.
     *
     * @param lapLengthM a lap of the circuit, when a centreline is held. Null is an
     *   ordinary case — the primary track-creation path is a rider arriving somewhere we
     *   have never heard of (P6) — and then there is nothing to cap against, so the
     *   spacing stands alone.
     * @return the radius, or null when the session never moved far enough between fixes
     *   to derive one. Null means "cannot say", and the caller must report that rather
     *   than substitute a number.
     */
    public fun radiusFor(fixes: List<FixSample>, lapLengthM: Double?): Double? {
        val spacings = ArrayList<Double>(fixes.size)
        for (i in 0 until fixes.size - 1) {
            val a = fixes[i]
            val b = fixes[i + 1]
            if (!a.speedMps.isFinite() || !b.speedMps.isFinite()) continue
            if (a.speedMps < MOVING_FLOOR_MPS || b.speedMps < MOVING_FLOOR_MPS) continue
            val d = (b.enu - a.enu).horizontalNorm
            if (d.isFinite() && d > 0.0) spacings += d
        }
        if (spacings.isEmpty()) return null
        spacings.sort()
        val medianSpacing = spacings[spacings.size / 2]
        if (medianSpacing <= 0.0) return null

        val derived = medianSpacing * GATE_DEPTH_FIXES / 2.0
        val cap = lapLengthM?.takeIf { it > 0.0 }?.times(MAX_GATE_LAP_FRACTION)
        return if (cap != null) minOf(derived, cap) else derived
    }

    /**
     * Candidate crossings of a point-with-radius gate.
     *
     * One candidate per contiguous run of fixes inside the circle, not one per fix: a
     * pass puts several fixes in the zone and they are one crossing seen several times.
     * The run's best fix wins, and "best" is the smallest extrapolation — the fix whose
     * own time is nearest the crossing, so its speed and bearing have least distance to
     * carry.
     *
     * @param cumulativeDistanceM distance along the ridden path at each fix, same
     *   indexing as [fixes]. The crossing's path distance is that plus the signed
     *   along-bearing offset to the gate, so it is measured the same way every other
     *   stage measures distance.
     * @param medianFixIntervalSeconds used only to bound the extrapolation; see
     *   [MAX_EXTRAPOLATION_INTERVALS].
     */
    public fun crossings(
        fixes: List<FixSample>,
        gate: LineGeometry,
        uniDirectional: Boolean,
        radiusM: Double,
        cumulativeDistanceM: DoubleArray,
        medianFixIntervalSeconds: Double,
    ): List<Crossing> {
        val maxExtrapolationSeconds = medianFixIntervalSeconds * MAX_EXTRAPOLATION_INTERVALS
        val out = mutableListOf<Crossing>()

        var runBest: Crossing? = null
        var runBestDt = Double.MAX_VALUE
        var inRun = false

        for (i in fixes.indices) {
            val fix = fixes[i]
            val toGateEast = gate.centre.x - fix.enu.x
            val toGateNorth = gate.centre.y - fix.enu.y
            val inside = kotlin.math.hypot(toGateEast, toGateNorth) <= radiusM

            if (!inside) {
                if (inRun) {
                    runBest?.let { out += it }
                    runBest = null
                    runBestDt = Double.MAX_VALUE
                    inRun = false
                }
                continue
            }
            inRun = true

            // Speed and bearing are what the extrapolation is made of, so a fix missing
            // either cannot contribute one. Both arrive as NaN when the receiver did not
            // report them, which is the point of logging NaN rather than zero.
            val speed = fix.speedMps
            val bearing = fix.bearingDeg
            if (!speed.isFinite() || !bearing.isFinite()) continue
            if (speed <= MOVING_FLOOR_MPS) continue

            // Degrees clockwise from north, so east is the sine and north the cosine.
            val headingRad = Math.toRadians(bearing)
            val headEast = sin(headingRad)
            val headNorth = cos(headingRad)

            if (uniDirectional) {
                // The same direction test the line gate uses — the travel component
                // must be positive. Deliberately not TrackAddict's 30 degrees: a
                // heading tolerance is a claim about how straight the track is at the
                // line, we have measured nothing that would justify a number, and 30 is
                // theirs rather than ours.
                val along = headEast * gate.travelEast + headNorth * gate.travelNorth
                if (along <= 0.0) continue
            }

            // Signed distance from the fix to the gate point along the fix's own
            // heading. Positive means the gate is still ahead.
            val alongTrackM = toGateEast * headEast + toGateNorth * headNorth
            val dtSeconds = alongTrackM / speed
            if (!dtSeconds.isFinite() || abs(dtSeconds) > maxExtrapolationSeconds) continue

            if (abs(dtSeconds) < runBestDt) {
                runBestDt = abs(dtSeconds)
                runBest = Crossing(
                    tNanos = fix.tNanos + (dtSeconds * 1e9).toLong(),
                    distanceM = cumulativeDistanceM[i] + alongTrackM,
                    fixIndex = i,
                    // How much riding around this fix went unobserved. The line gate
                    // gets this from the pair it interpolated between; here there is no
                    // pair, so it is the wider of the two neighbouring intervals, which
                    // is the same question asked of an extrapolated crossing. Without it
                    // a radius crossing would read as perfectly placed no matter what
                    // the receiver was doing. See Crossing.spanNanos.
                    spanNanos = maxOf(
                        if (i > 0) fix.tNanos - fixes[i - 1].tNanos else 0L,
                        if (i + 1 < fixes.size) fixes[i + 1].tNanos - fix.tNanos else 0L,
                    ),
                )
            }
        }
        if (inRun) runBest?.let { out += it }

        // A run that straddles the end of the session, and runs in general, are emitted
        // in fix order, so the list is already sorted by time. Sorting by distance
        // rather than trusting that would hide a bug in the loop above instead of
        // letting it fail a test.
        return out
    }

    /**
     * Below this a fix is not demonstrably moving, so it carries no usable bearing.
     *
     * The same claim [com.trackdaybuddy.core.session.PathLength.STANDSTILL_SPEED_MPS]
     * makes, and for a stronger reason here: a receiver's reported bearing is
     * meaningless at a standstill, and the extrapolation is built entirely out of the
     * bearing.
     */
    private const val MOVING_FLOOR_MPS = 1.0
}
