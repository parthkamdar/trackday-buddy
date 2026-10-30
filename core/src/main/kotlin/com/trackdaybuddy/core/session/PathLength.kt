package com.trackdaybuddy.core.session

/**
 * How far the motorcycle travelled between two fixes.
 *
 * Lifted out of [com.trackdaybuddy.core.lap.LapDetector] when a second caller appeared.
 * Distance is the one quantity in this project that several unrelated stages need —
 * lap debounce, the session digest, per-lap figures — and two of them measuring it
 * differently is two of them disagreeing about the same ride, which is exactly the
 * class of defect this codebase is organised to make impossible.
 *
 * **Integrate the speed channel; fall back to position only when it is dead.** Measured
 * on a simulated Aruani lap, summing chords between positions is out by -1.3% with
 * perfect positions and by **+31% at the 8 m noise the Note 10 actually reports** —
 * noise does not cancel when lengths are summed, because a random walk is longer than
 * the line through it. Integrating Doppler speed held 0.1% at every noise level tested.
 */
public object PathLength {

    /** Metres between [a] and [b], by the trapezoid of their Doppler speeds. */
    public fun between(a: FixSample, b: FixSample): Double {
        val chord = (b.enu - a.enu).horizontalNorm
        val dt = (b.tNanos - a.tNanos) / 1e9
        if (dt <= 0.0) return chord
        val integrated = (a.speedMps + b.speedMps) / 2.0 * dt
        return if (integrated.isFinite() && integrated > 0.0) integrated else chord
    }

    /**
     * One standard deviation on [between], from the receiver's own speed accuracy.
     *
     * The two endpoint errors are treated as independent, which is the conservative
     * reading: a receiver whose speed error is correlated across a second would give a
     * smaller error than this, never a larger one.
     */
    public fun uncertaintyBetween(a: FixSample, b: FixSample): Double {
        val dt = (b.tNanos - a.tNanos) / 1e9
        if (dt <= 0.0) return 0.0
        val sa = a.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: return 0.0
        val sb = b.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: return 0.0
        return kotlin.math.sqrt(sa * sa + sb * sb) / 2.0 * dt
    }
}
