package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.format.track.TrackLine
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Putting a start/finish line where a rider points, and telling them whether it works.
 *
 * **It does not guess where the line goes.** A rider says where, which is P6 and
 * handbook/10-product-spec.html §2.5 unchanged — an inferred start/finish produces lap times
 * that look entirely reasonable and are measured from the wrong place, and nothing
 * downstream can detect it. What is derived is the two things a rider has no way to
 * judge: **which way the line faces**, and **how wide it has to be**.
 *
 * And then it checks itself. The only question worth asking of a line somebody just
 * placed is whether it times the ride it was placed from, and answering that costs
 * milliseconds. Writing a track file and leaving the rider to find out later would
 * make this a worse tool than no tool.
 *
 * This lives in `:core` because the phone and `tdb make-track` must place a line
 * identically. A line placed on the phone and a line placed at the desk that disagree
 * would be two different circuits wearing one name.
 */
public object StartFinishPlacement {

    /**
     * Gate half-width as a multiple of the receiver's own reported position accuracy.
     *
     * From the measurement in handbook/16-what-we-measured.html: at the 8 m accuracy the Note 10 reports
     * while moving, gates below ~30 m start missing crossings and merging laps. Five
     * sigmas of the session's own median puts 8 m at 40 m wide, the middle of the
     * window that detected 7 of 7 laps at every noise level tested.
     */
    public const val GATE_SIGMAS: Double = 5.0

    /** Narrower than this and the line is inside the noise whatever the track is like. */
    public const val MIN_GATE_M: Double = 25.0

    /** Wider than this and a gate starts catching the loop somewhere else. */
    public const val MAX_GATE_M: Double = 60.0

    /**
     * How far either side of the anchor the direction of travel is measured over.
     *
     * Not one fix's reported bearing: heading accuracy was a 10 deg median on this
     * receiver, and a gate 10 deg out is a gate that misses. A chord over several
     * seconds averages that down, at the cost of cutting a corner if the anchor sits
     * in one — which is why the disagreement is reported rather than hidden.
     */
    public const val BEARING_WINDOW_SECONDS: Double = 2.5

    /** Lap distances varying by more than this suggest the gate catches two places. */
    public const val DISTANCE_SPREAD_WARN: Double = 0.10

    /**
     * Further than this from the ridden path and the tap was not on the loop.
     *
     * The line is snapped to the nearest fix regardless — a rider pointing at a map is
     * not placing a surveyed marker — but a tap in the infield means they meant
     * somewhere else, and silently snapping it 80 m is how a line ends up on the wrong
     * straight.
     */
    public const val FAR_FROM_PATH_M: Double = 30.0

    private const val SWEEP_FROM_M = 20
    private const val SWEEP_TO_M = 120
    private const val SWEEP_STEP_M = 5

    // ---- placing ----------------------------------------------------------------------

    public data class Placement(
        public val line: TrackLine,
        /** Index into [Session.usableFixes] that the line was placed on. */
        public val anchorIndex: Int,
        /** How far the rider's point was from the path, metres. */
        public val snappedByM: Double,
        public val medianAccuracyM: Double,
        /**
         * Worst gap between the travel chord and a reported heading nearby, degrees.
         *
         * Large means the anchor sits in a corner and the chord is cutting it. Null
         * when the receiver reported no usable heading in the window.
         */
        public val worstHeadingDisagreementDeg: Double?,
        /** What the rider has to be told about this placement. Empty when there is nothing. */
        public val warnings: List<String>,
    )

    /**
     * Place a line at the point on the ride nearest [point].
     *
     * @param widthM overrides the derived width. Null derives it from the receiver.
     * @return null when the bike was not moving near there, so there is no direction
     *   of travel to face the gate along.
     */
    public fun at(
        session: Session,
        point: GeoPoint,
        widthM: Double? = null,
        name: String = "start/finish",
    ): Placement? {
        val fixes = session.usableFixes
        if (fixes.size < MIN_FIXES) return null
        val target = session.frame.toEnu(point)
        val anchor = fixes.indices.minByOrNull { (fixes[it].enu - target).horizontalNorm }
            ?: return null
        val snapped = (fixes[anchor].enu - target).horizontalNorm
        return place(session, fixes, anchor, snapped, widthM, name)
    }

    /** Place a line at the fix nearest [seconds] into the session. */
    public fun atSeconds(
        session: Session,
        seconds: Double,
        widthM: Double? = null,
        name: String = "start/finish",
    ): Placement? {
        val fixes = session.usableFixes
        if (fixes.size < MIN_FIXES) return null
        val t = fixes.first().tNanos + (seconds * 1e9).toLong()
        val anchor = fixes.indices.minByOrNull { abs(fixes[it].tNanos - t) } ?: return null
        return place(session, fixes, anchor, 0.0, widthM, name)
    }

    private fun place(
        session: Session,
        fixes: List<FixSample>,
        anchor: Int,
        snappedByM: Double,
        widthM: Double?,
        name: String,
    ): Placement? {
        val bearing = travelDirection(fixes, anchor) ?: return null
        val medianAccuracy = fixes.map { it.horizontalAccuracyM }.sorted()[fixes.size / 2]
        val width = widthM ?: (medianAccuracy * GATE_SIGMAS).coerceIn(MIN_GATE_M, MAX_GATE_M)
        val anchorFix = fixes[anchor]

        val warnings = buildList {
            if (snappedByM > FAR_FROM_PATH_M) {
                add(
                    ("That point is %.0f m from anywhere you rode, so the line was moved onto " +
                        "the nearest part of your path. Check it is the right part.")
                        .format(snappedByM),
                )
            }
            bearing.worstDisagreementDeg?.let {
                if (it > CORNER_DISAGREEMENT_DEG) {
                    add(
                        ("Your heading swings %.0f deg around here, so this spot is in a corner. " +
                            "A gate on a straight is a gate that does not miss.").format(it),
                    )
                }
            }
            if (widthM == null && width >= MAX_GATE_M) {
                add(
                    ("GPS accuracy this session is %.0f m, so the gate is at its %.0f m limit. " +
                        "Crossings may still be missed.").format(medianAccuracy, MAX_GATE_M),
                )
            }
        }

        return Placement(
            line = TrackLine(
                name = name,
                centerLatDeg = anchorFix.geo.latDeg,
                centerLonDeg = anchorFix.geo.lonDeg,
                bearingDeg = bearing.degrees,
                widthM = width,
                uniDirectional = true,
            ),
            anchorIndex = anchor,
            snappedByM = snappedByM,
            medianAccuracyM = medianAccuracy,
            worstHeadingDisagreementDeg = bearing.worstDisagreementDeg,
            warnings = warnings,
        )
    }

    /**
     * Direction of travel at the anchor, from the ground covered rather than the
     * receiver's heading.
     */
    private fun travelDirection(fixes: List<FixSample>, anchor: Int): Bearing? {
        val t = fixes[anchor].tNanos
        val window = (BEARING_WINDOW_SECONDS * 1e9).toLong()
        val before = fixes.lastOrNull { it.tNanos <= t - window } ?: fixes.first()
        val after = fixes.firstOrNull { it.tNanos >= t + window } ?: fixes.last()
        val delta = after.enu - before.enu
        if (delta.horizontalNorm < MIN_TRAVEL_M) return null

        val chord = (Math.toDegrees(atan2(delta.x, delta.y)) + 360.0) % 360.0

        // The receiver's own heading over the same stretch, as a second opinion. A big
        // disagreement means the anchor sits in a corner and the chord is cutting it.
        val reported = fixes
            .filter { it.tNanos in (t - window)..(t + window) && it.bearingAccuracyDeg >= 0 }
            .map { it.bearingDeg }
        val disagreement = reported
            .map { abs(((it - chord + 540.0) % 360.0) - 180.0) }
            .maxOrNull()

        return Bearing(chord, disagreement)
    }

    private data class Bearing(val degrees: Double, val worstDisagreementDeg: Double?)

    // ---- checking itself ----------------------------------------------------------------

    /**
     * Why a set of lap distances disagree.
     *
     * The two failures look identical in the spread and need opposite fixes, so the
     * verdict names one rather than listing both and leaving the rider to guess.
     */
    public enum class Verdict(public val riderFacing: String) {
        /** Consistent laps. The line works on the ride it was placed from. */
        WORKS("this line times your ride consistently"),
        NO_LAPS("no laps: either you rode the loop once, or the line is not where you meant it"),
        MISSED_CROSSING(
            "some laps came out roughly double, so a crossing was missed and two laps " +
                "counted as one — the gate is too narrow for the GPS noise here",
        ),
        DOUBLE_COUNTED(
            "some laps came out roughly half, so the gate is crossed twice a lap — it is " +
                "wide enough to catch the loop somewhere else as well",
        ),
        RIDE_VARIED(
            "the lap distances disagree but none is near double or half, so this is the " +
                "ride rather than the line — a different route on one lap will do it",
        ),

        /**
         * Consistent laps, and still wrong.
         *
         * A gate that misses every second crossing reports laps of exactly double
         * length, consistently, and every spread check passes. The only way to know is
         * to try other widths and see whether one finds more laps — which is cheap, and
         * is why it is done every time rather than only when something already looks
         * off.
         */
        MISSES_LAPS(
            "these laps are consistent, but a different gate width finds more of them — " +
                "this one is missing crossings, and each miss merges two laps into one",
        ),
    }

    public data class Verification(
        public val verdict: Verdict,
        public val lapCount: Int,
        public val cleanLapCount: Int,
        public val medianDistanceM: Double,
        /** Worst deviation from the median lap distance, as a fraction. */
        public val distanceSpread: Double,
        /** Standard deviation of the clean lap times, or null below two of them. */
        public val lapTimeSigmaSeconds: Double?,
        /** A width that works better than this one, when there is one. */
        public val betterWidth: WidthSuggestion? = null,
    ) {
        public val isGood: Boolean get() = verdict == Verdict.WORKS
    }

    /**
     * Time the ride this line came from. The only check that matters.
     *
     * Two questions, not one: are the laps consistent, and are they all there. The
     * second needs other widths tried, because a gate missing every second crossing is
     * perfectly consistent about it.
     */
    public fun verify(session: Session, line: TrackLine): Verification {
        val measured = measure(session, line)
        if (measured.verdict != Verdict.WORKS) return measured

        val better = suggestWidth(session, line)?.takeIf { it.laps > measured.lapCount }
            ?: return measured
        return measured.copy(verdict = Verdict.MISSES_LAPS, betterWidth = better)
    }

    /** One width, timed. Consistency only — see [verify] for the other half. */
    private fun measure(session: Session, line: TrackLine): Verification {
        val result = LapDetector.detect(session, line)
        if (result.laps.isEmpty()) {
            return Verification(Verdict.NO_LAPS, 0, 0, 0.0, 0.0, null)
        }

        val distances = result.laps.map { it.distanceM }
        val median = distances.sorted()[distances.size / 2]
        val spread = if (median > 0) distances.maxOf { abs(it - median) } / median else 0.0
        val times = result.cleanLaps.map { it.durationSeconds }
        val sigma = if (times.size >= 2) {
            val mean = times.average()
            sqrt(times.sumOf { (it - mean) * (it - mean) } / (times.size - 1))
        } else {
            null
        }

        val verdict = when {
            spread <= DISTANCE_SPREAD_WARN -> Verdict.WORKS
            distances.any { it > median * 1.5 } -> Verdict.MISSED_CROSSING
            distances.any { it < median * 0.7 } -> Verdict.DOUBLE_COUNTED
            else -> Verdict.RIDE_VARIED
        }

        return Verification(verdict, result.laps.size, result.cleanLaps.size, median, spread, sigma)
    }

    // ---- finding a width that works ------------------------------------------------------

    public data class WidthSuggestion(
        public val widthM: Double,
        /** The unbroken run of widths that all work, metres. */
        public val fromM: Double,
        public val toM: Double,
        public val laps: Int,
    )

    /**
     * Finds a gate width that times this loop consistently, by trying them.
     *
     * The derived width is the right default, because a width fitted to one ride is a
     * width that works on one ride. But when the derived one fails, the rider needs a
     * number rather than "try wider" — and the session in hand can be re-timed at each
     * candidate for milliseconds, which beats any formula.
     *
     * @return null when nothing in the range works, which means the line is in the
     *   wrong place and no width will rescue it.
     */
    public fun suggestWidth(session: Session, line: TrackLine): WidthSuggestion? {
        // Consistency alone is not enough to judge a width by: a gate so narrow it sees
        // two crossings all session reports two beautifully consistent laps and has lost
        // most of the ride. A candidate has to find the most laps anyone found *and*
        // keep them consistent.
        val tried = (SWEEP_FROM_M..SWEEP_TO_M step SWEEP_STEP_M).map { candidate ->
            val v = measure(session, line.copy(widthM = candidate.toDouble()))
            Triple(candidate.toDouble(), v.lapCount, v.lapCount >= 2 && v.isGood)
        }
        val mostLaps = tried.filter { it.third }.maxOfOrNull { it.second } ?: return null

        // The unbroken run of widths that all work, not every width that happens to: a
        // width is only trustworthy if its neighbours work too, or it is a coincidence
        // of this one ride.
        val works = tried.map { it.third && it.second == mostLaps }
        var from = works.indexOfFirst { it }
        var to = from
        while (from > 0 && works[from - 1]) from--
        while (to < works.size - 1 && works[to + 1]) to++

        return WidthSuggestion(
            widthM = tried[(from + to) / 2].first,
            fromM = tried[from].first,
            toM = tried[to].first,
            laps = mostLaps,
        )
    }

    /** Below this there is no loop to place a line on. */
    private const val MIN_FIXES = 10

    /** Less ground than this over the window and the bike was not moving. */
    private const val MIN_TRAVEL_M = 1.0

    /** Heading swinging more than this means the anchor is in a corner. */
    private const val CORNER_DISAGREEMENT_DEG = 25.0
}
