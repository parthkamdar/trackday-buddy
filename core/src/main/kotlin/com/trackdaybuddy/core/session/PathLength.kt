package com.trackdaybuddy.core.session

/**
 * How far the motorcycle travelled between two fixes.
 *
 * Distance is the one quantity in this project that several unrelated stages need — lap
 * debounce, the session digest, per-lap figures — and two of them measuring it
 * differently is two of them disagreeing about the same ride, which is the class of
 * defect this codebase is organised to make impossible. So it is computed here, once.
 *
 * **Sum the chords between positions. Keep Doppler as the cross-check.** That is the
 * reverse of what this file said until 2026-11-06, and the reversal is worth recording
 * because of how the original was justified.
 *
 * What the old KDoc claimed: summing chords is "out by +31 % at the 8 m noise the Note
 * 10 actually reports", and `DistanceMeasurementTest` asserted it. That number came
 * from a simulation in that same test, which drew its position error independently per
 * fix — white noise. This receiver's error is strongly time-correlated, and a
 * correlated error does not accumulate the way an independent one does: a random walk
 * is longer than the line through it, but a slowly wandering bias is not.
 *
 * What the phone says, measured on the 2026-11-06 road ride, three trips, same device,
 * same 8.00 m reported accuracy, against an external reference:
 *
 * | | chord | Doppler |
 * |---|---|---|
 * | trip 1 | -6.4 % | -16.8 % |
 * | trip 2 | -5.9 % | -10.5 % |
 * | trip 3 | +5.0 % |  -5.4 % |
 *
 * Chord-summing beat Doppler integration on all three, and Doppler was short every
 * time. Both competitor products sum chords and neither integrates speed
 * (docs/18-what-the-competitors-do.html §1.2 and §8.3). At Aruani the speed channel
 * collapses while riding (docs/17-first-trackday-rca.html §F5), and a distance built on
 * speed inherits the collapse while one built on positions does not.
 *
 * The reference was Parth's own route estimates at a stated ±200–300 m, which on 3.4 km
 * is ±8.8 % — soft enough that the per-trip percentages above are indicative and the
 * ordering is the finding. Chord beat Doppler on all three regardless of where inside
 * that band the truth sits, because the two were measured against the same reference.
 */
public object PathLength {

    /**
     * Below this, on both fixes, a pair contributes nothing.
     *
     * Borrowed from TrackAddict, which adds a step only when one of the two fixes is at
     * or above 1.0 m/s. RaceChrono has no such gate and it costs it: in its own shipped
     * example the steps where both speeds were under 0.5 m/s contribute 52 m, 0.18 % of
     * the total, which is pure position noise counted as travel
     * (docs/18-what-the-competitors-do.html §8.3, answer 6).
     *
     * Not a track-scale parameter, so it needs no deriving — it is the claim that a
     * motorcycle under walking pace is not travelling, which is true of every circuit.
     * The same claim [com.trackdaybuddy.core.lap.LapDetector.MIN_CROSSING_SPEED_MPS]
     * makes about a gate crossing.
     */
    public const val STANDSTILL_SPEED_MPS: Double = 1.0

    /**
     * Metres between [a] and [b]: the horizontal chord, or zero at a standstill.
     *
     * Horizontal only. Altitude is deliberately left out — TrackAddict adds the
     * vertical difference in quadrature, and on GPS altitude that is a cost rather than
     * a benefit, because altitude noise can only ever add distance.
     */
    public fun between(a: FixSample, b: FixSample): Double {
        if (isStandstill(a, b)) return 0.0
        return (b.enu - a.enu).horizontalNorm
    }

    /**
     * The same distance from the speed channel, as the cross-check it now is.
     *
     * Kept rather than deleted: the two disagreeing is itself a measurement. Where
     * Doppler reads far short of the chords, the receiver's speed solution has
     * collapsed — which is what Aruani showed, with chord ÷ Doppler at 1.127, 1.137 and
     * 1.001 across the three sessions. `tdb providers` prints both next to each other.
     */
    public fun dopplerBetween(a: FixSample, b: FixSample): Double {
        if (isStandstill(a, b)) return 0.0
        val dt = (b.tNanos - a.tNanos) / 1e9
        if (dt <= 0.0) return 0.0
        val integrated = (a.speedMps + b.speedMps) / 2.0 * dt
        return if (integrated.isFinite() && integrated > 0.0) integrated else 0.0
    }

    /**
     * One standard deviation on [between], from the receiver's own position accuracy.
     *
     * The chord's error is the error in its two endpoints, so this is the position
     * channel's accuracy and not the speed channel's — which is what it was until the
     * chord became the primary figure, and it would have been reporting the uncertainty
     * of a quantity no longer being returned.
     *
     * **Three things it does not say, because this number is easy to over-read.**
     *
     * The two endpoint errors are treated as independent, which for one chord is the
     * conservative reading.
     *
     * Summed in quadrature across a session it stays conservative, and for a reason
     * worth stating rather than assuming: adjacent chords **share an endpoint**, and
     * that shared error enters the two of them with opposite signs along the direction
     * of travel, so their errors anti-correlate and the sum's spread is smaller than
     * the quadrature total. A session figure built this way overstates the random part.
     *
     * What it does not capture at all is the **bias**. Position noise does not only
     * scatter a summed path length, it inflates it — a random walk is longer than the
     * line through it — and that is a systematic error, not an uncertainty, so no sigma
     * here expresses it. Its size is exactly what the white-versus-correlated question
     * decides, and it is why the +31 % this file used to assert was wrong: see the
     * measurements above and `DistanceMeasurementTest`.
     *
     * And the accuracy the Note 10 reports is a coarse ladder of quality buckets, not a
     * variance (see [com.trackdaybuddy.core.gnss.FixClassifier]), so this is a scale
     * rather than a sigma in the first place.
     */
    public fun uncertaintyBetween(a: FixSample, b: FixSample): Double {
        if (isStandstill(a, b)) return 0.0
        val ha = a.horizontalAccuracyM.takeIf { it.isFinite() && it >= 0.0 } ?: return 0.0
        val hb = b.horizontalAccuracyM.takeIf { it.isFinite() && it >= 0.0 } ?: return 0.0
        return kotlin.math.sqrt(ha * ha + hb * hb)
    }

    /**
     * True when neither fix was demonstrably moving.
     *
     * A fix whose speed the receiver never reported arrives as NaN and is rejected at
     * ingest, so a non-finite speed here means the pair cannot be judged — in which
     * case it is not treated as a standstill, and the chord stands. Guessing
     * "stationary" from a missing value is the failure P4 exists to prevent.
     */
    private fun isStandstill(a: FixSample, b: FixSample): Boolean {
        if (!a.speedMps.isFinite() || !b.speedMps.isFinite()) return false
        return a.speedMps < STANDSTILL_SPEED_MPS && b.speedMps < STANDSTILL_SPEED_MPS
    }
}
