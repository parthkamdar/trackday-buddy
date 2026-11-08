package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.format.FixProvider
import kotlin.math.sqrt

/**
 * How far a run of fixes went, measured both ways, each with its own uncertainty.
 *
 * **Two measurements of one ride, not a figure and a check on it.** Summing the chords
 * between positions and integrating the receiver's Doppler speed are independent
 * answers to the same question, and on the 2026-11-06 road fixtures they differ by
 * around 9 % — which is larger than either one's stated uncertainty, so at least one of
 * them is wrong in a way its sigma does not express. [PathLength] records why the chord
 * is currently the primary figure and how soft that evidence is. Nothing here decides;
 * both are reported and labelled, and a measured distance is what discriminates.
 *
 * Both sums go through [PathLength], so neither is a second definition of a number the
 * pipeline already computes. The chord sum reproduces
 * [com.trackdaybuddy.core.session.SessionDigest.distanceM] exactly over the same fixes,
 * and `RideReportTest` pins that — if the digest ever changes method, this stops
 * agreeing with it and the test says so rather than the report quietly disagreeing with
 * itself.
 */
internal data class Distances(
    val chordM: Double,
    val chordSigmaM: Double,
    val dopplerM: Double,
    val dopplerSigmaM: Double,
) {

    /** How much longer the chord sum reads than the Doppler one, or null if Doppler is zero. */
    val chordOverDoppler: Double? get() = if (dopplerM > 0.0) chordM / dopplerM else null

    companion object {

        /**
         * @param fixes usable fixes in time order — the same population the digest uses.
         */
        fun of(fixes: List<FixSample>): Distances {
            var chord = 0.0
            var chordVariance = 0.0
            var doppler = 0.0
            var dopplerVariance = 0.0

            for (i in 0 until fixes.size - 1) {
                val a = fixes[i]
                val b = fixes[i + 1]

                chord += PathLength.between(a, b)
                val cs = PathLength.uncertaintyBetween(a, b)
                chordVariance += cs * cs

                val step = PathLength.dopplerBetween(a, b)
                doppler += step
                // Zero means the pair was a standstill or had no forward time, and
                // PathLength contributed nothing for it. Asking the sigma to be
                // non-zero where the value is not counted would overstate the error on
                // a ride that spent half its time at traffic lights.
                if (step > 0.0) {
                    val dt = (b.tNanos - a.tNanos) / 1e9
                    val sa = a.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                    val sb = b.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
                    // The segment is (v_a + v_b)/2 * dt, so its error is the two speed
                    // errors halved and added in quadrature, times the interval. Same
                    // independence assumption as PathLength.uncertaintyBetween, and
                    // conservative for the same reason: adjacent intervals share an
                    // endpoint speed, so the quadrature total overstates the spread.
                    val ss = dt / 2.0 * sqrt(sa * sa + sb * sb)
                    dopplerVariance += ss * ss
                }
            }

            return Distances(
                chordM = chord,
                chordSigmaM = sqrt(chordVariance),
                dopplerM = doppler,
                dopplerSigmaM = sqrt(dopplerVariance),
            )
        }
    }
}

/**
 * What a provider is called in a report.
 *
 * One spelling, because `tdb providers`, `tdb ride` and `tdb versus` all name the
 * stream their figures came from and two of them using different words for
 * `FixProvider.GNSS` is two reports that look like they measured different things.
 */
internal object ProviderLabel {

    fun of(provider: FixProvider): String = when (provider) {
        FixProvider.GNSS -> "gps/LocReq"
        FixProvider.FUSED -> "FUSED_PROVIDER"
        FixProvider.GNSS_LEGACY_REQUEST -> "gps/legacy"
        FixProvider.UNKNOWN -> "unknown"
    }

    /** The name a `--provider` option takes, so the CLI and the report agree. */
    fun parse(name: String): FixProvider? = when (name.lowercase()) {
        "gps", "gnss" -> FixProvider.GNSS
        "fused" -> FixProvider.FUSED
        "gps-legacy", "legacy" -> FixProvider.GNSS_LEGACY_REQUEST
        else -> null
    }

    val OPTION_NAMES: String = "gps|fused|gps-legacy"
}
