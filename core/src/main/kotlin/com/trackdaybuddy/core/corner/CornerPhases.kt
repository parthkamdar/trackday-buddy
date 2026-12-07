package com.trackdaybuddy.core.corner

import com.trackdaybuddy.core.track.LapTrace
import com.trackdaybuddy.core.track.SegmentKind
import com.trackdaybuddy.core.track.TrackSegment
import com.trackdaybuddy.core.track.TrackSegmentation
import kotlin.math.abs

/**
 * One corner, on one lap, as it was actually ridden.
 *
 * The corner's *extent* comes from the track and is the same on every lap
 * (`AutoSectors`). What happens inside it — where the braking started, where the speed
 * bottomed out, how fast the exit was — comes from this lap's own speed trace. Keeping
 * those two apart is the point: if the corner moved when the rider improved, no two
 * laps would be comparable.
 */
public data class CornerPass(
    val lapIndex: Int,
    val cornerIndex: Int,
    /** Where the track says the corner begins. */
    val turnInSM: Double,
    val exitSM: Double,
    /**
     * Where sustained braking began, in metres along the lap. Null when no braking
     * was found before this corner — a flat-out kink, or a lap where the rider was
     * already slow.
     */
    val brakePointSM: Double?,
    /** Speed at [brakePointSM], which is the fastest the rider was before the corner. */
    val entrySpeedMps: Double?,
    val minSpeedSM: Double,
    val minSpeedMps: Double,
    val exitSpeedMps: Double,
    val brakeSeconds: Double?,
    /**
     * Seconds from turn-in to the exit of the corner.
     *
     * The corner's own time and nothing else. A bad exit also costs time down the
     * straight that follows, and that cost is not in here — it belongs to the straight,
     * and attributing it to the corner would double-count it against whatever finding
     * the straight produces.
     */
    val throughSeconds: Double?,
    /** The receiver's own one-sigma on the speeds above, at the slowest point. */
    val speedAccuracyMps: Double,
    /**
     * Distance between the two fixes either side of the brake point.
     *
     * This is the resolution of every distance in this pass. At 1 Hz and 100 km/h it
     * is 28 m, which is why `handbook/10-product-spec.html` §1 group C targets the brake
     * point to ±10 m but its *scatter* to ±5 m — scatter is computed from laps that
     * share the same quantisation and survives it.
     */
    val fixSpacingM: Double,
) {
    /** How far before turn-in the braking started. The number a rider can act on. */
    public val brakeBeforeTurnInM: Double?
        get() = brakePointSM?.let { turnInSM - it }

    /** Metres from the brake point to the slowest point. */
    public val brakeDistanceM: Double?
        get() = brakePointSM?.let { minSpeedSM - it }

    /**
     * Mean deceleration over the braking zone, in m/s².
     *
     * Over the zone, not a peak. Peak deceleration needed longitudinal g from the
     * accelerometer, which needs the phone's orientation, which a pocket does not give
     * (handbook/10-product-spec.html §1 group C). This is the honest remainder.
     */
    public val meanDecelerationMps2: Double?
        get() {
            val entry = entrySpeedMps ?: return null
            val seconds = brakeSeconds ?: return null
            if (seconds <= 0.0) return null
            return (entry - minSpeedMps) / seconds
        }
}

/**
 * Finds the phases of each corner on each lap, from the speed trace alone.
 *
 * No thresholds in km/h anywhere. "Did the speed really change" is asked against the
 * receiver's own reported speed accuracy, which varies with the sky and the device, so
 * the same code behaves correctly on a phone that is twice as good and on a lap where
 * the signal was half as good.
 */
public object CornerPhases {

    /**
     * A speed change smaller than this many sigma of the receiver's own speed accuracy
     * is noise, not braking.
     *
     * Three sigma is the same bar `LapDetector` uses to decide a bike is moving. One
     * threshold, one justification, used twice.
     */
    public const val BRAKING_SIGMAS: Double = 3.0

    /**
     * How far before a corner to look for its brake point, as a multiple of the
     * corner's own length.
     *
     * Derived rather than fixed: a long fast corner is braked for from further back
     * than a hairpin, in proportion. Capped by the preceding straight, because braking
     * cannot have begun before the last corner ended.
     */
    public const val APPROACH_MULTIPLE: Double = 3.0

    public fun analyse(lap: LapTrace, segmentation: TrackSegmentation): List<CornerPass> {
        if (lap.points.size < 3) return emptyList()
        return segmentation.segments
            .filter { it.kind == SegmentKind.CORNER }
            .mapNotNull { corner -> pass(lap, corner, approachLimit(segmentation, corner)) }
    }

    /**
     * How far back from turn-in the search may run: the proportional window, or the
     * end of the previous corner, whichever is nearer.
     */
    private fun approachLimit(segmentation: TrackSegmentation, corner: TrackSegment): Double {
        val proportional = corner.startSM - APPROACH_MULTIPLE * corner.lengthM
        val previousCornerEnd = segmentation.segments
            .filter { it.kind == SegmentKind.CORNER && it.endSM <= corner.startSM }
            .maxOfOrNull { it.endSM }
            ?: 0.0
        return maxOf(proportional, previousCornerEnd, 0.0)
    }

    private fun pass(lap: LapTrace, corner: TrackSegment, approachFromSM: Double): CornerPass? {
        val inside = lap.points.filter { it.sM >= corner.startSM && it.sM <= corner.endSM }
        if (inside.size < 2) return null

        val slowest = inside.minBy { it.speedMps }
        val exitSpeed = lap.speedAt(corner.endSM) ?: inside.last().speedMps

        // Walk back from the slowest point. While speed is still rising as we go
        // backwards, we are inside the braking zone; the point where it stops rising
        // is where braking began. Rising is judged against the receiver's own sigma,
        // so a flat stretch with noisy speed does not read as the start of braking.
        val approach = lap.points
            .filter { it.sM in approachFromSM..slowest.sM }
            .sortedByDescending { it.sM }
        if (approach.isEmpty()) return null

        // Walk back from the apex as long as the rider was not meaningfully *slower*
        // earlier. That bounds the search at the last place they were going slowly
        // for some other reason, without assuming anything about the shape of the
        // deceleration.
        val region = mutableListOf(approach.first())
        for ((later, earlier) in approach.zipWithNext()) {
            val sigma = maxOf(later.speedAccuracyMps, earlier.speedAccuracyMps)
            if (earlier.speedMps < later.speedMps - BRAKING_SIGMAS * sigma) break
            region += earlier
        }

        // Braking began at the *last* moment the rider was still at their fastest in
        // that region — "within noise of the maximum", not "the maximum", because
        // picking the single fastest sample would put the brake point wherever the
        // speed channel happened to peak on a flat straight.
        val fastest = region.maxOf { it.speedMps }
        val brakePoint = region
            .filter { it.speedMps >= fastest - BRAKING_SIGMAS * it.speedAccuracyMps }
            .maxBy { it.sM }

        // And the whole zone has to have shed more speed than noise can explain,
        // otherwise a flat-out kink reads as a braking corner.
        val braked = brakePoint.speedMps - slowest.speedMps >
            BRAKING_SIGMAS * maxOf(brakePoint.speedAccuracyMps, slowest.speedAccuracyMps)

        val brakeStartTime = if (braked) lap.timeAt(brakePoint.sM) else null
        val slowestTime = lap.timeAt(slowest.sM)

        return CornerPass(
            lapIndex = lap.lapIndex,
            cornerIndex = corner.index,
            turnInSM = corner.startSM,
            exitSM = corner.endSM,
            brakePointSM = if (braked) brakePoint.sM else null,
            entrySpeedMps = if (braked) brakePoint.speedMps else null,
            minSpeedSM = slowest.sM,
            minSpeedMps = slowest.speedMps,
            exitSpeedMps = exitSpeed,
            throughSeconds = run {
                val inAt = lap.timeAt(corner.startSM)
                val outAt = lap.timeAt(corner.endSM)
                if (inAt != null && outAt != null) outAt - inAt else null
            },
            speedAccuracyMps = slowest.speedAccuracyMps,
            fixSpacingM = spacingAround(lap, brakePoint.sM),
            brakeSeconds = if (braked && brakeStartTime != null && slowestTime != null) {
                (slowestTime - brakeStartTime).takeIf { it > 0.0 }
            } else {
                null
            },
        )
    }

    /** Gap between the fixes either side of [sM]; the resolution of any distance there. */
    private fun spacingAround(lap: LapTrace, sM: Double): Double {
        val after = lap.points.firstOrNull { it.sM >= sM } ?: return 0.0
        val before = lap.points.lastOrNull { it.sM <= sM } ?: return 0.0
        return abs(after.sM - before.sM).takeIf { it > 0.0 }
            ?: lap.points.zipWithNext { a, b -> b.sM - a.sM }.average()
    }

    /** True when two speeds differ by more than the receiver can explain as noise. */
    public fun differsMeaningfully(a: Double, b: Double, sigma: Double): Boolean =
        abs(a - b) > BRAKING_SIGMAS * sigma
}
