package com.trackdaybuddy.core.map

import kotlin.math.abs
import kotlin.math.max
import kotlin.math.sqrt

/**
 * What the rider was doing to the throttle and the brakes, as far as the data can say.
 *
 * [UNKNOWN] is not a failure and it is not "steady". It is the honest answer when the
 * receiver's own speed uncertainty is as large as the acceleration being asked about,
 * and the renderer falls back to the plain [SpeedScale] gradient for those segments
 * rather than drawing a colour nobody measured.
 */
public enum class RidePhase {
    ACCELERATING,
    BRAKING,
    STEADY,

    /** Not enough data, or too much noise in it, to say. */
    UNKNOWN,
}

/**
 * Longitudinal acceleration from GNSS speed, and the rule for when not to claim it.
 *
 * **Why this is not `(v2 - v1) / dt` between neighbours.** The Note 10's median
 * reported speed accuracy on the committed fixtures is 1.5 m/s. Differencing two
 * neighbouring 1 Hz fixes turns that into about ±2.1 m/s² of noise on the answer —
 * larger than the deceleration of ordinary braking. Every segment would get a
 * confident green or red, half of them wrong, and a rider would be coached on it. The
 * Pixel 10 reports 0.45 m/s and does much better, which is exactly why the threshold
 * is derived from the receiver's own figure per fix rather than fixed in code.
 *
 * So: difference over a window rather than between neighbours, and only call it when
 * the result clears both the noise and a floor of physical meaning.
 *
 * Nothing here is hard-coded that the data can provide. [MIN_MEANINGFUL_MPS2] is the
 * one judgement — below it, a correct answer is not worth a colour.
 */
public object RideDynamics {

    /**
     * One fix, as this calculation needs it.
     *
     * Seconds rather than nanoseconds because the arithmetic is all in SI and a
     * `Long` of nanoseconds differenced as a `Double` loses nothing at ride length.
     */
    public data class Sample(
        public val tSeconds: Double,
        public val speedMps: Double,
        /** The receiver's own 1-sigma speed uncertainty, or NaN if it reported none. */
        public val speedAccuracyMps: Double,
    )

    /**
     * How far either side of a fix to reach for the difference.
     *
     * Two seconds, so the window spans about four fixes at 1 Hz. Longer averages away
     * the brake point a rider opened the map to find; shorter puts the noise back.
     */
    public const val HALF_WINDOW_SECONDS: Double = 1.0

    /**
     * A gap longer than this breaks the window.
     *
     * The Note 10 dropped fixes for up to 7.78 s on 2026-11-08. Differencing across
     * that is not an acceleration, it is two unrelated speeds divided by a long time,
     * and it would read as a gentle, confident, entirely invented coast.
     */
    public const val MAX_GAP_SECONDS: Double = 2.5

    /**
     * Below this, a correct answer is not worth a colour.
     *
     * 0.6 m/s² is about 2 km/h per second. The judgement is that a rider cannot act on
     * anything smaller, so drawing it as "accelerating" adds noise to the picture even
     * when it is true.
     */
    public const val MIN_MEANINGFUL_MPS2: Double = 0.6

    /** How many sigma the answer must clear before it is called. Two: about 95%. */
    public const val SIGMA_MULTIPLE: Double = 2.0

    /**
     * A phase per sample, in the same order.
     *
     * [samples] must be in time order; out-of-order input yields [RidePhase.UNKNOWN]
     * for the affected window rather than a negative interval.
     */
    public fun classify(samples: List<Sample>): List<RidePhase> {
        if (samples.size < 2) return List(samples.size) { RidePhase.UNKNOWN }
        return samples.indices.map { i -> phaseAt(samples, i) }
    }

    /**
     * The smallest acceleration this data could have called, in m/s².
     *
     * The median of the per-fix thresholds, or NaN when none could be computed. Worth
     * saying out loud on the map: with a receiver reporting 1.5 m/s of speed accuracy
     * the threshold is about 2.1 m/s², so anything gentler than firm braking reads as
     * steady — and a rider looking at a blue line deserves to know that is a limit of
     * the measurement rather than a description of their riding.
     */
    public fun resolutionMps2(samples: List<Sample>): Double {
        if (samples.size < 2) return Double.NaN
        val thresholds = samples.indices
            .mapNotNull { windowAt(samples, it)?.threshold }
            .sorted()
        if (thresholds.isEmpty()) return Double.NaN
        return thresholds[thresholds.size / 2]
    }

    /** The difference a fix is judged on, and the bar it has to clear. */
    private class Window(val accelMps2: Double, val threshold: Double)

    private fun windowAt(s: List<Sample>, i: Int): Window? {
        if (!s[i].tSeconds.isFinite()) return null

        val lo = reach(s, i, forward = false) ?: return null
        val hi = reach(s, i, forward = true) ?: return null
        if (lo == hi) return null

        val dt = s[hi].tSeconds - s[lo].tSeconds
        if (!dt.isFinite() || dt <= 0.0) return null

        val dv = s[hi].speedMps - s[lo].speedMps
        if (!dv.isFinite()) return null

        // The receiver's own uncertainty, propagated. Without it there is no threshold
        // to set, and a guessed one would be the fabrication this whole object exists
        // to avoid.
        val sLo = s[lo].speedAccuracyMps
        val sHi = s[hi].speedAccuracyMps
        if (!sLo.isFinite() || !sHi.isFinite()) return null
        val sigmaA = sqrt(sLo * sLo + sHi * sHi) / dt

        val threshold = max(MIN_MEANINGFUL_MPS2, SIGMA_MULTIPLE * sigmaA)
        if (!threshold.isFinite()) return null
        return Window(dv / dt, threshold)
    }

    private fun phaseAt(s: List<Sample>, i: Int): RidePhase {
        val w = windowAt(s, i) ?: return RidePhase.UNKNOWN
        return when {
            w.accelMps2 > w.threshold -> RidePhase.ACCELERATING
            w.accelMps2 < -w.threshold -> RidePhase.BRAKING
            abs(w.accelMps2) <= w.threshold -> RidePhase.STEADY
            else -> RidePhase.UNKNOWN
        }
    }

    /**
     * The furthest usable sample on one side of `i`: always the immediate neighbour,
     * then as far as [HALF_WINDOW_SECONDS] reaches.
     *
     * **The first neighbour is taken whatever the window says**, and that is not a
     * detail. With a plain `> HALF_WINDOW` test, a receiver delivering at exactly
     * 1.000 s lands precisely on the boundary and floating-point rounding decides
     * whether it is inside — so a perfectly regular 1 Hz stream got no window at all
     * and every segment came back [RidePhase.UNKNOWN], while a jittery one was fine.
     * Measured 2026-11-13: the Pixel 10 walk, whose fix channel runs at 1.00 Hz with
     * zero jitter, classified 0% of its segments; the Note 10's irregular 0.87 Hz
     * classified 17%. The better receiver scored worse, which is how this was found.
     *
     * Null when the walk cannot move at all — at the very first and last fix, and on
     * either side of a dropout longer than [MAX_GAP_SECONDS]. Those segments are
     * [RidePhase.UNKNOWN], which is the truth about them.
     */
    private fun reach(s: List<Sample>, i: Int, forward: Boolean): Int? {
        val step = if (forward) 1 else -1
        var at = i
        var moved = false
        while (true) {
            val next = at + step
            if (next < 0 || next >= s.size) break
            val tAt = s[at].tSeconds
            val tNext = s[next].tSeconds
            if (!tNext.isFinite()) break
            // A dropout is never bridged, however few samples that leaves.
            if (abs(tNext - tAt) > MAX_GAP_SECONDS) break
            if (moved && abs(tNext - s[i].tSeconds) > HALF_WINDOW_SECONDS) break
            at = next
            moved = true
        }
        return if (moved) at else null
    }
}

/**
 * Phase as colour: green on the throttle, red on the brakes, blue in between.
 *
 * Packed 0xRRGGBB like [SpeedScale], so the phone and `tdb map` share one ramp.
 *
 * [RidePhase.UNKNOWN] deliberately has no colour of its own: it falls back to the
 * speed gradient, so a segment the data cannot describe looks like the map always
 * looked rather than like a fourth kind of riding.
 */
public object PhaseScale {

    public const val ACCELERATING_RGB: Int = 0x33d17a
    public const val BRAKING_RGB: Int = 0xff4d4d
    public const val STEADY_RGB: Int = 0x4d9bff

    /** The colour for [phase], falling back to [SpeedScale] when it is unknown. */
    public fun rgb(phase: RidePhase, speedFraction: Double): Int = when (phase) {
        RidePhase.ACCELERATING -> ACCELERATING_RGB
        RidePhase.BRAKING -> BRAKING_RGB
        RidePhase.STEADY -> STEADY_RGB
        RidePhase.UNKNOWN -> SpeedScale.rgb(speedFraction)
    }

    /** The same colour as `#rrggbb`, for SVG. */
    public fun hex(phase: RidePhase, speedFraction: Double): String =
        "#%06x".format(rgb(phase, speedFraction))
}
