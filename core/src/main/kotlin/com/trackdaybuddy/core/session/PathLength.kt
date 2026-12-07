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
 * (handbook/18-what-the-competitors-do.html §1.2 and §8.3). At Aruani the speed channel
 * collapses while riding (handbook/17-first-trackday-rca.html §F5), and a distance built on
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
     * (handbook/18-what-the-competitors-do.html §8.3, answer 6).
     *
     * Not a track-scale parameter, so it needs no deriving — it is the claim that a
     * motorcycle under walking pace is not travelling, which is true of every circuit.
     * The start/finish gate makes the same claim with the same number: since 2026-12-05
     * a crossing is only refused on a pair [isStandstill] calls stationary.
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
    public fun dopplerBetween(a: FixSample, b: FixSample): Double =
        dopplerBetween(a, b, STANDSTILL_SPEED_MPS)

    /**
     * [dopplerBetween] with the standstill gate stated rather than assumed. A gate of
     * `0.0` turns it off — no speed is below zero — which is what a raw, ungated
     * integration means.
     */
    public fun dopplerBetween(a: FixSample, b: FixSample, standstillSpeedMps: Double): Double {
        if (isStandstill(a, b, standstillSpeedMps)) return 0.0
        val dt = (b.tNanos - a.tNanos) / 1e9
        if (dt <= 0.0) return 0.0
        val integrated = (a.speedMps + b.speedMps) / 2.0 * dt
        return if (integrated.isFinite() && integrated > 0.0) integrated else 0.0
    }

    /**
     * The Doppler distance over a run of fixes: **the one place it is summed.**
     *
     * Until 2026-11-13 three callers summed [dopplerBetween] themselves and a fourth,
     * `tdb map`, integrated raw records with no gate at all, and the project had four
     * values for one quantity on one ride. On `road-bangalore-pocket-r3-20261106`
     * (GNSS stream), measured 2026-11-13:
     *
     * | population | gate | km |
     * |---|---|---|
     * | every fix record | none | 6.749 — what `tdb map` printed |
     * | every fix record | 1.0 m/s | 6.705 |
     * | `Session.usableFixes` | none | 6.728 |
     * | `Session.usableFixes` | 1.0 m/s | 6.684 — what `tdb ride` prints |
     *
     * So two choices make the difference, about 44 m from the gate and 21 m from the
     * population, and both are now the caller's to state: the population by which
     * fixes it passes, the gate by [standstillSpeedMps]. Neither choice is known to be
     * the more accurate one. The default is the pipeline's — usable fixes, gated at
     * [STANDSTILL_SPEED_MPS] — so a caller that wants to agree with `tdb ride` passes
     * `session.usableFixes` and nothing else.
     *
     * **One thing the population choice does that is easy to miss.** Dropping a fix
     * does not drop its time: the trapezoid between the fixes either side of it spans
     * the hole. On the 2026-11-08 Pixel walk the usable population integrates *further*
     * than every record does (0.734 against 0.689 km ungated), for that reason. Nothing
     * here caps the interval, because nothing measured says where a cap belongs.
     *
     * The uncertainty is the receiver's own speed accuracy, propagated the same way
     * `tdb ride` always has: each counted step is `(v_a + v_b) / 2 * dt`, so its sigma
     * is `dt / 2 * sqrt(σ_a² + σ_b²)`, summed in quadrature. Conservative — adjacent
     * steps share an endpoint speed, so the quadrature total overstates the spread —
     * and, like [uncertaintyBetween], silent about bias. A step the gate zeroes
     * contributes no sigma either: asking for error on distance not counted would
     * overstate it on a ride that spent half its time at traffic lights.
     *
     * @param fixes in time order. The caller's population, stated by what it passes.
     * @param standstillSpeedMps pairs with both speeds below this contribute nothing.
     *   `0.0` disables the gate.
     */
    public fun dopplerDistance(
        fixes: List<FixSample>,
        standstillSpeedMps: Double = STANDSTILL_SPEED_MPS,
    ): DopplerDistance {
        var distance = 0.0
        var variance = 0.0
        var gated = 0
        var unusable = 0
        for (i in 0 until fixes.size - 1) {
            val a = fixes[i]
            val b = fixes[i + 1]
            if (isStandstill(a, b, standstillSpeedMps)) {
                gated++
                continue
            }
            val step = dopplerBetween(a, b, standstillSpeedMps)
            if (step <= 0.0) {
                // Not a standstill, so a speed was non-finite, the time did not advance,
                // or the receiver reported a negative speed. Counted, not hidden.
                if (!(a.speedMps.isFinite() && b.speedMps.isFinite())) unusable++
                continue
            }
            distance += step
            val dt = (b.tNanos - a.tNanos) / 1e9
            val sa = a.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val sb = b.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val ss = dt / 2.0 * kotlin.math.sqrt(sa * sa + sb * sb)
            variance += ss * ss
        }
        return DopplerDistance(
            distanceM = distance,
            sigmaM = kotlin.math.sqrt(variance),
            standstillSpeedMps = standstillSpeedMps,
            pairs = maxOf(fixes.size - 1, 0),
            standstillPairs = gated,
            nonFiniteSpeedPairs = unusable,
        )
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
     *
     * Public because it is also the start/finish gate's test of whether the bike was
     * moving through the line ([com.trackdaybuddy.core.lap.LapDetector]). A crossing on a
     * pair this calls a standstill would sit at exactly the same path distance as the
     * pair before it — so the lap debounce and the distance would disagree about whether
     * the bike went anywhere. One definition of "moving" keeps them agreeing.
     */
    public fun isStandstill(
        a: FixSample,
        b: FixSample,
        thresholdMps: Double = STANDSTILL_SPEED_MPS,
    ): Boolean {
        if (!a.speedMps.isFinite() || !b.speedMps.isFinite()) return false
        return a.speedMps < thresholdMps && b.speedMps < thresholdMps
    }
}

/**
 * How a distance figure was produced. Exposed so a caller can say the true thing in its
 * own words, instead of `:core` carrying prose about its own method that can go stale —
 * which is exactly what happened: [SessionDigest] told every rider for a week that its
 * distance came from the Doppler channel while it was the chord sum.
 *
 * Neither is known to be the more accurate; see [PathLength].
 */
public enum class DistanceMethod {
    /** Horizontal distances between successive positions, added up ([PathLength.between]). */
    CHORD_SUM,

    /** The receiver's reported speed integrated over time ([PathLength.dopplerDistance]). */
    DOPPLER_INTEGRAL,
}

/**
 * [PathLength.dopplerDistance]'s answer, with the choices that produced it.
 *
 * @property standstillSpeedMps the gate it was summed with; `0.0` means none.
 * @property pairs consecutive fix pairs considered.
 * @property standstillPairs pairs the gate zeroed.
 * @property nonFiniteSpeedPairs pairs that could not be integrated because a speed was
 *   missing. Non-zero means the figure is short by an unknown amount; a caller printing
 *   it should say so, as `tdb map` does.
 */
public data class DopplerDistance(
    val distanceM: Double,
    val sigmaM: Double,
    val standstillSpeedMps: Double,
    val pairs: Int,
    val standstillPairs: Int,
    val nonFiniteSpeedPairs: Int,
) {
    val method: DistanceMethod get() = DistanceMethod.DOPPLER_INTEGRAL
}
