package com.trackdaybuddy.core.track

import kotlin.math.abs
import kotlin.math.roundToInt

public enum class SegmentKind { STRAIGHT, CORNER }

/**
 * A stretch of track that is all one thing: a corner, or the road between corners.
 */
public data class TrackSegment(
    val index: Int,
    val kind: SegmentKind,
    val startSM: Double,
    val endSM: Double,
    /** Total heading change across the segment, degrees. **Positive is left.** */
    val turnDeg: Double,
    /** Tightest radius inside the segment. Infinite on a straight. */
    val minRadiusM: Double,
) {
    public val lengthM: Double get() = endSM - startSM
    public val midSM: Double get() = (startSM + endSM) / 2
    public val isLeft: Boolean get() = turnDeg > 0

    /** What a rider would call it: "left, 42 m radius" rather than "segment 7". */
    public val description: String
        get() = when (kind) {
            SegmentKind.STRAIGHT -> "straight, ${lengthM.roundToInt()} m"
            SegmentKind.CORNER ->
                "${if (isLeft) "left" else "right"} ${abs(turnDeg).roundToInt()}°, " +
                    "min radius ${minRadiusM.roundToInt()} m"
        }
}

public data class TrackSegmentation(
    val segments: List<TrackSegment>,
    val lapLengthM: Double,
    /** The curvature a corner has to beat, derived from this track's own size. */
    val curvatureThresholdPerM: Double,
    val note: String,
) {
    public val corners: List<TrackSegment> get() = segments.filter { it.kind == SegmentKind.CORNER }
    public val straights: List<TrackSegment> get() = segments.filter { it.kind == SegmentKind.STRAIGHT }
}

/** Where a sector begins, and why there. */
public data class SectorBoundary(val sM: Double, val reason: String)

/**
 * Cuts a lap into corners and straights from the shape of the track, and nothing else.
 *
 * **Curvature-driven, never speed-thresholded.** A speed threshold says a corner is
 * wherever the rider slowed down, which makes the segmentation a function of how badly
 * the lap was ridden — the corner moves when the rider improves, and two laps stop
 * being comparable. The track does not change between laps, so the geometry is what
 * defines the corner and the speed is what gets measured inside it.
 *
 * The threshold is derived from the track's own size, so a kart track and a Grand Prix
 * circuit both produce a sane answer with nothing tuned per venue
 * (handbook/10-product-spec.html §2.5.1).
 */
public object AutoSectors {

    /**
     * Below this much total turn, a bend is a kink in a straight rather than a corner.
     *
     * A vehicle constant, not a track one. Twenty degrees is about where a motorcycle
     * stops going straight and starts cornering — below it there is no meaningful entry,
     * apex or exit to measure, and calling it a corner would put a finding on a piece
     * of track the rider does not think about.
     */
    public const val MIN_CORNER_TURN_DEG: Double = 20.0

    /** Three, because every circuit in the world numbers its sectors 1 to 3. */
    public const val TARGET_SECTORS: Int = 3

    /**
     * Segments [frame]'s centreline.
     *
     * The curvature threshold is `2π / lapLength`: the curvature of a circle with this
     * lap's circumference. A track that *is* a circle sits exactly on the threshold
     * everywhere, and anything turning tighter than "the whole lap as one bend" is a
     * corner. It falls out of the track's own length, which is what makes it work
     * unchanged on a 1 km kart track and a 5.5 km circuit.
     */
    public fun segment(frame: TrackFrame): TrackSegmentation {
        val length = frame.lengthM
        val threshold = if (length > 0) 2 * Math.PI / length else 0.0
        if (length <= 4 * TrackFrame.CURVATURE_WINDOW_M) {
            return TrackSegmentation(
                segments = emptyList(),
                lapLengthM = length,
                curvatureThresholdPerM = threshold,
                note = "the centreline is ${length.roundToInt()} m, too short to measure " +
                    "curvature over a ${TrackFrame.CURVATURE_WINDOW_M.roundToInt()} m window",
            )
        }

        val step = frame.stepM
        val sampleCount = (length / step).toInt().coerceAtLeast(2)
        val s = DoubleArray(sampleCount) { it * step }
        val curvature = DoubleArray(sampleCount) { frame.curvatureAt(s[it]) }

        val runs = corneringRuns(curvature, threshold)
        val confirmed = runs
            .map { it to turnOver(curvature, it, step) }
            .filter { (_, turn) -> abs(turn) >= MIN_CORNER_TURN_DEG }

        val segments = mutableListOf<TrackSegment>()
        var cursor = 0.0
        for ((run, turn) in confirmed) {
            val startS = s[run.first]
            val endS = s[run.last] + step
            if (startS > cursor) {
                segments += straight(segments.size, cursor, startS)
            }
            val peak = (run.first..run.last).maxOf { abs(curvature[it]) }
            segments += TrackSegment(
                index = segments.size,
                kind = SegmentKind.CORNER,
                startSM = startS,
                endSM = endS,
                turnDeg = turn,
                minRadiusM = if (peak > 0) 1 / peak else Double.POSITIVE_INFINITY,
            )
            cursor = endS
        }
        if (cursor < length) segments += straight(segments.size, cursor, length)

        return TrackSegmentation(
            segments = segments,
            lapLengthM = length,
            curvatureThresholdPerM = threshold,
            note = if (segments.none { it.kind == SegmentKind.CORNER }) {
                "no corner turned more than ${MIN_CORNER_TURN_DEG.roundToInt()}°; " +
                    "this centreline is a straight or a very large radius"
            } else {
                ""
            },
        )
    }

    /**
     * Sector boundaries, start/finish first.
     *
     * Boundaries go in the **middle of the longest straights**, because a timing line
     * inside a corner makes the sector time depend on which line the rider took through
     * it: the same lap, ridden wide, crosses the boundary at a different moment without
     * being any slower. On a straight everyone crosses in the same place.
     *
     * The straight containing the start/finish line is never a candidate — its midpoint
     * is already the boundary at `s = 0`.
     */
    public fun sectors(
        segmentation: TrackSegmentation,
        count: Int = TARGET_SECTORS,
    ): List<SectorBoundary> {
        val startLine = SectorBoundary(0.0, "start/finish")
        if (count <= 1 || segmentation.segments.isEmpty()) return listOf(startLine)

        val length = segmentation.lapLengthM
        // No sector may be shorter than half its fair share, or a 3-sector lap can come
        // back as one long sector and two slivers that tell a rider nothing.
        val minSector = length / (2.0 * count)

        val wrapsStartFinish = setOfNotNull(
            segmentation.segments.firstOrNull()?.takeIf { it.kind == SegmentKind.STRAIGHT },
            segmentation.segments.lastOrNull()?.takeIf { it.kind == SegmentKind.STRAIGHT },
        )

        val usable = segmentation.straights.filter { it !in wrapsStartFinish }
        // Only straights in the same class as the longest. Without this, a track whose
        // long straights are all taken can put its last boundary on a thirty-metre
        // link between two corners, which is a line nobody crosses twice the same way.
        val longest = usable.maxOfOrNull { it.lengthM } ?: 0.0
        val candidates = usable
            .filter { it.lengthM >= longest / 2 }
            .sortedByDescending { it.lengthM }

        val chosen = mutableListOf(startLine)
        for (straight in candidates) {
            if (chosen.size >= count) break
            val at = straight.midSM
            if (chosen.all { abs(it.sM - at) >= minSector && abs(length - abs(it.sM - at)) >= minSector }) {
                chosen += SectorBoundary(
                    at,
                    "middle of a ${straight.lengthM.roundToInt()} m straight",
                )
            }
        }
        return chosen.sortedBy { it.sM }
    }

    private fun straight(index: Int, startS: Double, endS: Double) = TrackSegment(
        index = index,
        kind = SegmentKind.STRAIGHT,
        startSM = startS,
        endSM = endS,
        turnDeg = 0.0,
        minRadiusM = Double.POSITIVE_INFINITY,
    )

    /**
     * Maximal runs of above-threshold curvature of one sign.
     *
     * Same-sign runs separated by a short dip below the threshold are joined: the dip
     * is usually the curvature window straddling an apex, not two corners. A sign
     * change is never joined, because that is a chicane and the two halves are ridden
     * as separate corners.
     */
    private fun corneringRuns(curvature: DoubleArray, threshold: Double): List<IntRange> {
        val runs = mutableListOf<IntRange>()
        var start = -1
        var sign = 0
        for (i in curvature.indices) {
            val k = curvature[i]
            val above = abs(k) >= threshold
            val thisSign = if (k > 0) 1 else -1
            if (above && start < 0) {
                start = i
                sign = thisSign
            } else if (above && thisSign != sign) {
                runs += start until i
                start = i
                sign = thisSign
            } else if (!above && start >= 0) {
                runs += start until i
                start = -1
            }
        }
        if (start >= 0) runs += start until curvature.size
        return runs.map { it.first..it.last }
    }

    /** Total heading change across a run, in degrees, signed left-positive. */
    private fun turnOver(curvature: DoubleArray, run: IntRange, step: Double): Double =
        Math.toDegrees(run.sumOf { curvature[it] } * step)
}
