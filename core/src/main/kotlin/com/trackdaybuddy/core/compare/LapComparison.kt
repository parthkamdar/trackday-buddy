package com.trackdaybuddy.core.compare

import com.trackdaybuddy.core.lap.Lap
import com.trackdaybuddy.format.compare.ReferenceLap

/**
 * One of our laps set against the reference lap we believe is the same lap.
 */
public data class LapPair(
    /** [Lap.index] of our lap. */
    val ourIndex: Int,
    /** [ReferenceLap.number] as the reference numbered it. */
    val referenceNumber: Int,
    val ourSeconds: Double,
    val referenceSeconds: Double,
    /** Whether our lap was clean. An unclean lap is still paired, and still shown. */
    val ourLapWasClean: Boolean,
) {
    public val deltaMs: Double get() = (ourSeconds - referenceSeconds) * 1000.0
}

/**
 * How our lap times compare with another system's over the same ride.
 *
 * [offsetMs] is expected to be non-zero and is not a fault: two systems put their
 * start/finish line in different places, and every lap is then measured from a
 * different point. What matters is [sigmaMs], the scatter around that offset, because
 * a system that is consistently 120 ms different is usable and one that is randomly
 * ±120 ms different is not.
 */
public data class LapComparison(
    val pairs: List<LapPair>,
    /** Our lap *i* was paired with reference lap *i + shift*. */
    val shift: Int,
    /** Median of the per-lap deltas. A line-placement difference, not an error. */
    val offsetMs: Double,
    /** Sample standard deviation of the per-lap deltas. This is what the gate is on. */
    val sigmaMs: Double,
    /** Our laps that no reference lap lined up with. */
    val ourUnmatched: Int,
    /** Reference laps that none of ours lined up with. */
    val referenceUnmatched: Int,
    /**
     * Why the comparison is the shape it is — a refused alignment, laps dropped off
     * either end. Never empty when [pairs] is empty.
     */
    val note: String,
) {
    /** The docs/11-engineering.md §5 competitive-baseline gate. */
    public val gatePasses: Boolean
        get() = pairs.size >= LapComparator.MIN_OVERLAP_LAPS &&
            sigmaMs < LapComparator.COMPETITIVE_BASELINE_SIGMA_MS
}

/**
 * Lines our laps up against a reference system's and measures the disagreement.
 *
 * **Alignment is by sequence, never by clock.** Both systems rode the same laps in the
 * same order, but one may have started recording a lap earlier or stopped a lap later,
 * so the two lists can be offset by a lap or two at either end. Matching on wall-clock
 * time instead would mean trusting two phones' clocks to agree, which they do not have
 * to, and a 400 ms clock skew would be indistinguishable from a 400 ms timing error —
 * exactly the thing being measured.
 */
public object LapComparator {

    /**
     * Below this many paired laps there is no statistic worth printing.
     *
     * Three is not a good sample. It is the point below which a standard deviation is
     * arithmetic rather than evidence, and the report says so rather than pretending.
     */
    public const val MIN_OVERLAP_LAPS: Int = 3

    /** docs/11-engineering.md §5, competitive baseline. */
    public const val COMPETITIVE_BASELINE_SIGMA_MS: Double = 50.0

    /**
     * Chooses the shift that lines the two sequences up, then measures what is left.
     *
     * Every shift giving at least [MIN_OVERLAP_LAPS] overlapping laps is scored by the
     * median absolute delta over that overlap, and the lowest score wins. The median
     * rather than the mean so that one wrong lap — a missed crossing on either side —
     * cannot drag the alignment onto a worse shift.
     *
     * Ties break towards the larger overlap, then towards the shift nearest zero, then
     * towards the smaller shift. Deterministic down to the last case, because a
     * comparison that picks a different answer on a re-run cannot be a CI gate.
     */
    public fun compare(ours: List<Lap>, reference: List<ReferenceLap>): LapComparison =
        TODO("packet 0002")
}
