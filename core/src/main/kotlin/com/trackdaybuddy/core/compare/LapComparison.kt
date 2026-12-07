package com.trackdaybuddy.core.compare

import com.trackdaybuddy.core.lap.Lap
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.format.compare.ReferenceLap
import kotlin.math.abs
import kotlin.math.sqrt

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
    /** The handbook/11-engineering.html §5 competitive-baseline gate. */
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

    /** handbook/11-engineering.html §5, competitive baseline. */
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
    public fun compare(ours: List<Lap>, reference: List<ReferenceLap>): LapComparison {
        if (ours.isEmpty() || reference.isEmpty()) {
            val note = when {
                ours.isEmpty() && reference.isEmpty() -> "both lap lists are empty"
                ours.isEmpty() -> "our lap list is empty"
                else -> "the reference lap list is empty"
            }
            return LapComparison(
                pairs = emptyList(),
                shift = 0,
                offsetMs = 0.0,
                sigmaMs = 0.0,
                ourUnmatched = ours.size,
                referenceUnmatched = reference.size,
                note = note,
            )
        }

        // A shift of s means: our lap i is paired with reference lap i+s.
        // Positive shift: reference has extra laps at the front.
        // Negative shift: we have extra laps at the front.
        //
        // The overlap at shift s is:
        //   our indices   : max(0, -s) .. min(ours.size, reference.size - s) - 1
        //   ref indices   : max(0,  s) .. min(reference.size, ours.size + s) - 1
        //
        // Score each shift with enough overlap by median absolute delta. Pick the best.
        data class Candidate(val shift: Int, val overlap: Int, val medianAbsDeltaMs: Double)

        val candidates = mutableListOf<Candidate>()
        val minShift = -(ours.size - 1)
        val maxShift = reference.size - 1

        for (s in minShift..maxShift) {
            val ourStart = maxOf(0, -s)
            val refStart = maxOf(0, s)
            val overlap = minOf(ours.size - ourStart, reference.size - refStart)
            if (overlap < MIN_OVERLAP_LAPS) continue

            val absDeltas = (0 until overlap).map { k ->
                abs((ours[ourStart + k].durationSeconds - reference[refStart + k].durationSeconds) * 1000.0)
            }
            candidates.add(Candidate(s, overlap, median(absDeltas)))
        }

        if (candidates.isEmpty()) {
            return LapComparison(
                pairs = emptyList(),
                shift = 0,
                offsetMs = 0.0,
                sigmaMs = 0.0,
                ourUnmatched = ours.size,
                referenceUnmatched = reference.size,
                note = "only ${minOf(ours.size, reference.size)} lap(s) overlap; " +
                    "$MIN_OVERLAP_LAPS are needed before a deviation means anything",
            )
        }

        // Tie-breaking: lower median wins; ties broken by larger overlap, then shift
        // nearest zero, then smaller (more negative) shift.
        val best = candidates.minWith(
            compareBy(
                { it.medianAbsDeltaMs },
                { -it.overlap },
                { abs(it.shift) },
                { it.shift },
            ),
        )

        val shift = best.shift
        val ourStart = maxOf(0, -shift)
        val refStart = maxOf(0, shift)
        val overlap = minOf(ours.size - ourStart, reference.size - refStart)

        val pairs = (0 until overlap).map { k ->
            val ourLap = ours[ourStart + k]
            val refLap = reference[refStart + k]
            LapPair(
                ourIndex = ourLap.index,
                referenceNumber = refLap.number,
                ourSeconds = ourLap.durationSeconds,
                referenceSeconds = refLap.durationSeconds,
                ourLapWasClean = ourLap.validity == LapValidity.CLEAN,
            )
        }

        val deltas = pairs.map { it.deltaMs }
        val offsetMs = median(deltas)
        val sigmaMs = sampleStdDev(deltas)

        val ourUnmatched = ours.size - overlap
        val referenceUnmatched = reference.size - overlap

        return LapComparison(
            pairs = pairs,
            shift = shift,
            offsetMs = offsetMs,
            sigmaMs = sigmaMs,
            ourUnmatched = ourUnmatched,
            referenceUnmatched = referenceUnmatched,
            note = "",
        )
    }

    /**
     * Median of a list of doubles, averaging the two middle values on an even count.
     *
     * The even case matters: `offsetMs` is a median, and a session has whatever number
     * of laps it has. Taking one of the two middle values instead biases the reported
     * line-placement offset towards that side by half the gap between them — small,
     * but it is a systematic error in a number whose entire job is to be subtracted
     * out before the scatter is judged.
     */
    private fun median(values: List<Double>): Double {
        val sorted = values.sorted()
        val mid = sorted.size / 2
        return if (sorted.size % 2 == 1) sorted[mid] else (sorted[mid - 1] + sorted[mid]) / 2.0
    }

    /** Sample standard deviation (n−1) about the mean. */
    private fun sampleStdDev(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        return sqrt(variance)
    }
}
