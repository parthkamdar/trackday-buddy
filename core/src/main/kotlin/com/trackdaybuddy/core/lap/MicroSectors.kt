package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.session.Session
import kotlin.math.roundToInt

/**
 * Splits each lap into equal slices of distance and says where the time went.
 *
 * "You were 1.4 s off your best" is a fact a rider already knows from the lap board.
 * "You lost 0.9 s of it between 380 and 450 metres" is the one that changes the next
 * session, and it is the whole reason this project exists rather than another lap timer
 * (handbook/10-product-spec.html §1 group A).
 *
 * Slices are **equal distance, not equal time**, because the question is about a place
 * on the track. A slow slice is slow precisely because it took longer, so slicing by
 * time would smear the thing being measured across its neighbours.
 *
 * This needs no track map and no centreline — only lap boundaries and distance along the
 * lap, both of which lap detection already produced. A real centreline makes the slices
 * line up better between laps that took different lines; it is not required to start.
 */
public object MicroSectors {

    /**
     * Target slice count per lap.
     *
     * The spec asks for roughly 200 comparable slices whatever the track's size, so a
     * kart track and a full circuit produce reports of the same shape
     * (handbook/10-product-spec.html §2.5.1).
     */
    public const val TARGET_SLICES: Int = 200

    /** Below this, slices are shorter than the position noise and compare nothing. */
    public const val MIN_SLICE_M: Double = 5.0

    /** Above this, a slice is long enough to hide where inside it the time went. */
    public const val MAX_SLICE_M: Double = 15.0

    /**
     * A stretch has to cost at least this much before it is worth a rider's attention.
     *
     * Not a tuning knob: it is the lap-to-lap accuracy target in
     * handbook/10-product-spec.html §1. Below it we cannot distinguish a slower stretch from
     * where the interpolation happened to put a slice boundary, and reporting it anyway
     * would send a rider to work on a corner that was never the problem — which is
     * exactly the failure the three-findings rule exists to prevent.
     */
    public const val MIN_REPORTABLE_LOSS_SECONDS: Double = 0.02

    public fun analyse(session: Session, laps: LapSet): SectorAnalysis? {
        val clean = laps.cleanLaps
        if (clean.size < 2) return null
        val fixes = session.usableFixes
        val distances = laps.cumulativeDistanceM
        if (fixes.size != distances.size || fixes.isEmpty()) return null

        // Slice length derived from the track the rider just rode, never assumed.
        val lapLength = clean.map { it.distanceM }.sorted()[clean.size / 2]
        val sliceM = (lapLength / TARGET_SLICES).coerceIn(MIN_SLICE_M, MAX_SLICE_M)
        val sliceCount = (lapLength / sliceM).toInt().coerceAtLeast(2)

        val splits = clean.mapNotNull { lap -> split(lap, fixes, distances, sliceCount, lapLength) }
        if (splits.size < 2) return null

        // Reference is the rider's own best lap. Never a prescribed ideal — this project
        // reports what you did against what you have already done (P5).
        val reference = splits.minByOrNull { it.totalSeconds } ?: return null

        val sliceBests = DoubleArray(sliceCount) { i ->
            splits.minOf { it.sliceSeconds[i] }
        }

        return SectorAnalysis(
            sliceCount = sliceCount,
            sliceLengthM = lapLength / sliceCount,
            lapLengthM = lapLength,
            referenceLapIndex = reference.lapIndex,
            splits = splits,
            theoreticalBestSeconds = sliceBests.sum(),
        )
    }

    /**
     * Time spent in each slice of one lap.
     *
     * The boundaries fall between fixes, so each boundary time is interpolated the same
     * way a line crossing is. At 1 Hz a fix every 18 m against a 5 m slice means most
     * boundaries are interpolated rather than observed — which is honest, and is why the
     * uncertainty on a single slice is wider than on a whole lap.
     */
    private fun split(
        lap: Lap,
        fixes: List<com.trackdaybuddy.core.session.FixSample>,
        distances: List<Double>,
        sliceCount: Int,
        lapLength: Double,
    ): LapSplit? {
        val startDistance = distanceAt(lap.startTNanos, fixes, distances) ?: return null
        val boundaries = DoubleArray(sliceCount + 1) { i ->
            startDistance + lapLength * i / sliceCount
        }
        val times = DoubleArray(sliceCount + 1)
        for (i in boundaries.indices) {
            times[i] = timeAtDistance(boundaries[i], fixes, distances) ?: return null
        }
        val sliceSeconds = DoubleArray(sliceCount) { i -> times[i + 1] - times[i] }
        if (sliceSeconds.any { it < 0.0 }) return null
        return LapSplit(
            lapIndex = lap.index,
            sliceSeconds = sliceSeconds.toList(),
            totalSeconds = times.last() - times.first(),
        )
    }

    private fun distanceAt(
        tNanos: Long,
        fixes: List<com.trackdaybuddy.core.session.FixSample>,
        distances: List<Double>,
    ): Double? {
        val i = fixes.indexOfFirst { it.tNanos >= tNanos }
        if (i < 0) return null
        if (i == 0) return distances[0]
        val before = fixes[i - 1]
        val after = fixes[i]
        val span = (after.tNanos - before.tNanos).toDouble()
        if (span <= 0.0) return distances[i]
        val f = (tNanos - before.tNanos) / span
        return distances[i - 1] + (distances[i] - distances[i - 1]) * f
    }

    private fun timeAtDistance(
        distance: Double,
        fixes: List<com.trackdaybuddy.core.session.FixSample>,
        distances: List<Double>,
    ): Double? {
        val i = distances.indexOfFirst { it >= distance }
        if (i < 0) return null
        if (i == 0) return fixes[0].tNanos / 1e9
        val d0 = distances[i - 1]
        val d1 = distances[i]
        val span = d1 - d0
        val f = if (span <= 0.0) 0.0 else (distance - d0) / span
        val t0 = fixes[i - 1].tNanos / 1e9
        val t1 = fixes[i].tNanos / 1e9
        return t0 + (t1 - t0) * f
    }
}

public data class LapSplit(
    val lapIndex: Int,
    /** Seconds spent in each slice, in order from the start/finish line. */
    val sliceSeconds: List<Double>,
    val totalSeconds: Double,
)

public data class SectorAnalysis(
    val sliceCount: Int,
    val sliceLengthM: Double,
    val lapLengthM: Double,
    val referenceLapIndex: Int,
    val splits: List<LapSplit>,
    /**
     * The sum of the rider's best time in every slice.
     *
     * Not a lap anyone rode. It is the lap available to them if they put together what
     * they have already each done once, which is a far more useful target than someone
     * else's record.
     */
    val theoreticalBestSeconds: Double,
) {
    public val reference: LapSplit get() = splits.first { it.lapIndex == referenceLapIndex }

    /** Cumulative time lost against the reference, slice by slice, for one lap. */
    public fun cumulativeDelta(lapIndex: Int): List<Double> {
        val lap = splits.first { it.lapIndex == lapIndex }
        var running = 0.0
        return lap.sliceSeconds.indices.map { i ->
            running += lap.sliceSeconds[i] - reference.sliceSeconds[i]
            running
        }
    }

    /**
     * Where a lap lost the most time against the reference, as a stretch of track.
     *
     * Adjacent losing slices are merged, because a corner taken badly costs time across
     * several of them and reporting each separately would bury the finding in noise —
     * which is the failure mode the three-findings rule exists to prevent (P5).
     */
    public fun worstLosses(lapIndex: Int, limit: Int = 3): List<Loss> {
        val lap = splits.first { it.lapIndex == lapIndex }
        if (lapIndex == referenceLapIndex) return emptyList()

        val deltas = lap.sliceSeconds.indices.map { lap.sliceSeconds[it] - reference.sliceSeconds[it] }
        val losses = mutableListOf<Loss>()
        var i = 0
        while (i < sliceCount) {
            if (deltas[i] <= 0.0) { i++; continue }
            val start = i
            while (i < sliceCount && deltas[i] > 0.0) i++
            trim(deltas, start, i)?.let { losses += it }
        }
        return losses
            .filter { it.secondsLost >= MicroSectors.MIN_REPORTABLE_LOSS_SECONDS }
            .sortedByDescending { it.secondsLost }
            .take(limit)
    }

    /**
     * Narrows a run of losing slices to the part that actually cost the time.
     *
     * A slice counts as losing if its delta is positive at all, and on two laps of the
     * same track about half of them are positive by chance. So a genuine loss arrives
     * padded with noise at both ends, and reporting the padded range sends a rider to a
     * corner fifty metres before the one that cost them.
     *
     * Trimming is against the run's own average rather than a fixed number of seconds,
     * so it behaves the same whether the loss is a tenth of a second or three.
     */
    private fun trim(deltas: List<Double>, from: Int, until: Int): Loss? {
        var start = from
        var end = until
        var total = (start until end).sumOf { deltas[it] }
        while (end - start > 1) {
            val fairShare = total / (end - start)
            val headIsNoise = deltas[start] < fairShare * EDGE_SHARE
            val tailIsNoise = deltas[end - 1] < fairShare * EDGE_SHARE
            if (!headIsNoise && !tailIsNoise) break
            if (headIsNoise) { total -= deltas[start]; start++ }
            if (end - start > 1 && tailIsNoise) { total -= deltas[end - 1]; end-- }
        }
        if (end <= start) return null
        return Loss(
            startM = start * sliceLengthM,
            endM = end * sliceLengthM,
            secondsLost = total,
        )
    }

    private companion object {
        /**
         * A slice at the edge of a run is noise if it carries less than this share of
         * what an average slice in that run carries.
         */
        const val EDGE_SHARE = 0.25
    }

    public data class Loss(val startM: Double, val endM: Double, val secondsLost: Double) {
        /** A rider thinks in metres along the lap, not slice indices. */
        public val description: String
            get() = "${startM.roundToInt()}–${endM.roundToInt()} m"
    }
}
