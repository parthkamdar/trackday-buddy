package com.trackdaybuddy.core.gnss

/**
 * How much a single GNSS fix can be trusted.
 *
 * The thresholds here are **not** a judgement about metres. The Note 10's receiver
 * reports horizontal accuracy as a coarse ladder — measured on 2026-10-28, it emits
 * only 3, 4, 6, 8, 12, 16, 24, 32, 48 and 96, roughly 1.5x steps — so the number is a
 * quality bucket the chipset has chosen, not an error estimate
 * (handbook/13-metrics-feasibility.html). Treating it as a variance would be reading precision
 * into a label. Treating it as a three-level gate is reading it for what it is.
 */
public enum class FixQuality {
    /** Good enough for timing and speed. */
    GOOD,

    /** Usable, but the uncertainty it feeds downstream must be widened. */
    MARGINAL,

    /** Not usable. Kept in the session so nothing vanishes, excluded from every metric. */
    REJECTED,

    ;

    public val isUsable: Boolean get() = this != REJECTED
}

/**
 * Classifies fixes without pretending to more precision than the receiver offers.
 *
 * Every threshold is a *rung of the reported ladder*, not a round number we liked. That
 * matters: picking "10 m" would silently behave as 8 m on this chipset and as something
 * else on the next one, which is the kind of hidden device dependence
 * handbook/00-principles.html warns about.
 */
public object FixClassifier {

    /**
     * Above this rung the position is too coarse to time a lap with. 24 m is two rungs
     * above the 8 m typical of a moving fix here, and a kart track is 7 m wide.
     */
    public const val MAX_GOOD_HORIZONTAL_ACCURACY_M: Double = 16.0

    /** Beyond this the fix says little more than "somewhere near here". */
    public const val MAX_USABLE_HORIZONTAL_ACCURACY_M: Double = 32.0

    /**
     * A fix solved from too few satellites is unreliable regardless of what accuracy it
     * claims. Four is the mathematical minimum for a 3D fix, so below five there is no
     * redundancy at all and no way for the receiver to detect its own bad measurement.
     */
    public const val MIN_GOOD_SATELLITES: Int = 5

    /**
     * Doppler speed is the channel we actually depend on, so its own accuracy gates
     * separately. 2 m/s is 7.2 km/h — beyond that a speed trace is not worth plotting.
     */
    public const val MAX_GOOD_SPEED_ACCURACY_MPS: Double = 2.0

    /**
     * @param speedMps the receiver's reported speed, or a non-finite value when it
     *   reported none. From log v3 the capture side writes `NaN` rather than `0`,
     *   because Android returns `0.0f` from `getSpeed()` when `hasSpeed()` is false and
     *   a zero that means "unknown" is the exact failure P4 exists to prevent
     *   (handbook/17 §F4). Such a fix is rejected here rather than guarded at each of the
     *   fifteen places speed is consumed: every number this project prints is derived
     *   from speed, so a fix without it is not a usable fix.
     */
    public fun classify(
        horizontalAccuracyM: Double,
        satellitesUsed: Int,
        speedAccuracyMps: Double,
        speedMps: Double = 0.0,
    ): FixQuality {
        if (!horizontalAccuracyM.isFinite() || horizontalAccuracyM <= 0.0) return FixQuality.REJECTED
        if (!speedMps.isFinite()) return FixQuality.REJECTED
        if (horizontalAccuracyM > MAX_USABLE_HORIZONTAL_ACCURACY_M) return FixQuality.REJECTED
        if (satellitesUsed in 1 until MIN_GOOD_SATELLITES) return FixQuality.REJECTED

        val coarse = horizontalAccuracyM > MAX_GOOD_HORIZONTAL_ACCURACY_M
        val speedPoor = speedAccuracyMps.isFinite() &&
            speedAccuracyMps > MAX_GOOD_SPEED_ACCURACY_MPS
        return if (coarse || speedPoor) FixQuality.MARGINAL else FixQuality.GOOD
    }

    /** Why a fix was rejected, in words a report can print. */
    public fun rejectionReason(
        horizontalAccuracyM: Double,
        satellitesUsed: Int,
        speedMps: Double = 0.0,
    ): String = when {
        !speedMps.isFinite() -> "the receiver reported no speed for this fix"
        !horizontalAccuracyM.isFinite() || horizontalAccuracyM <= 0.0 -> "no accuracy reported"
        horizontalAccuracyM > MAX_USABLE_HORIZONTAL_ACCURACY_M ->
            "position accuracy worse than ${MAX_USABLE_HORIZONTAL_ACCURACY_M.toInt()} m"
        satellitesUsed in 1 until MIN_GOOD_SATELLITES -> "fewer than $MIN_GOOD_SATELLITES satellites"
        else -> "usable"
    }
}
