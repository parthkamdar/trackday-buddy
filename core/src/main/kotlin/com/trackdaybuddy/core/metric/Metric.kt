package com.trackdaybuddy.core.metric

/**
 * A scalar the product may show a rider.
 *
 * There are exactly two states and no third one: either we know the value and how well
 * we know it, or we do not and we say why. There is no nullable double meaning "unknown"
 * and no silent fallback to a degraded estimate.
 *
 * This is handbook/00-principles.html P4 expressed as a type — "if the pipeline cannot assign
 * a confidence to a value, the value does not ship".
 */
public sealed interface Metric {

    /**
     * @param value in the channel's SI unit. Rider-facing units are applied at the UI
     *   edge only (handbook/11-engineering.html §6).
     * @param uncertainty one standard deviation, same unit. Never negative; zero means
     *   exact, which in practice only applies to counts.
     */
    public data class Known(
        val value: Double,
        val uncertainty: Double,
    ) : Metric {
        init {
            require(value.isFinite()) { "metric value must be finite, was $value" }
            require(uncertainty.isFinite() && uncertainty >= 0.0) {
                "uncertainty must be finite and non-negative, was $uncertainty"
            }
        }
    }

    public data class Suppressed(
        val reason: SuppressionReason,
        val detail: String = "",
    ) : Metric

    public companion object {
        public fun known(value: Double, uncertainty: Double): Metric =
            Known(value, uncertainty)

        /**
         * A value, unless its uncertainty has swallowed it.
         *
         * The honest constructor for anything differentiated from a noisy channel.
         * [SuppressionReason.UNCERTAIN] carries the reasoning; the short version is
         * that a rider skims the number and not the tolerance, so a figure we do not
         * actually know must not be printed in the shape of one we do.
         *
         * @param detail what was being measured, for the sentence the rider reads.
         */
        public fun meaningful(value: Double, uncertainty: Double, detail: String = ""): Metric =
            if (!value.isFinite() || !uncertainty.isFinite() || uncertainty >= kotlin.math.abs(value)) {
                Suppressed(SuppressionReason.UNCERTAIN, detail)
            } else {
                Known(value, uncertainty)
            }

        public fun suppressed(reason: SuppressionReason, detail: String = ""): Metric =
            Suppressed(reason, detail)
    }
}

/**
 * Why a metric is not being shown. Each value must map to a sentence a rider can read —
 * "not enough clean laps yet", not "assertion failed".
 */
public enum class SuppressionReason(public val riderFacing: String) {
    INSUFFICIENT_LAPS("not enough clean laps yet"),
    POOR_SIGNAL_QUALITY("GPS signal was too poor here"),
    GNSS_GAP("GPS dropped out through this section"),
    FILTER_NOT_CONVERGED("the motion estimate had not settled yet"),
    MAP_NOT_CONVERGED("still learning the track layout"),
    SENSOR_UNAVAILABLE("this phone does not have the sensor for it"),
    CORNER_NOT_SEGMENTED("could not identify the corner phases on this lap"),

    /**
     * Computed, but never checked against a reference at a track.
     *
     * The default for every metric until a fixture validates it
     * (handbook/decisions/0008-build-and-validation-are-separate-tracks.html). A number
     * whose accuracy nobody has measured is not a number this project shows a rider,
     * and the honest way to say that is to suppress it rather than to caveat it.
     */
    NOT_VALIDATED("not checked against a reference at a track yet"),
    NOT_YET_IMPLEMENTED("not built yet"),

    /**
     * The ride does not contain enough of itself to answer this.
     *
     * Distinct from [POOR_SIGNAL_QUALITY], which says the fixes were bad, and from
     * [INSUFFICIENT_LAPS], which says the ride was fine and there was not enough of
     * it to compare. This one says the question cannot be put to these samples at
     * all — two fixes cannot show a rate of change, and a bike that never moved has
     * no average speed.
     */
    NOT_ENOUGH_DATA("not enough of the ride was recorded to work this out"),

    /**
     * Computed, and the error bar came out wider than the number.
     *
     * "0.23 g ±1.55" is not a measurement of anything. It is the receiver saying it
     * does not know, written in a format that looks like it does — and a rider
     * reading the page quickly sees 0.23 g. P4 says a value ships with its
     * uncertainty; the corollary nobody had written down is that when the
     * uncertainty swallows the value there is nothing left to ship.
     *
     * Hit first by the lateral-acceleration figure on a commute: at 1 Hz, a bearing
     * accurate to a few degrees differentiates into a turn rate that is mostly noise.
     */
    UNCERTAIN("measured, but the error bar came out wider than the number"),

    /**
     * Computed, and the answer is not physically possible.
     *
     * The app told a rider at Aruani his hardest change of direction was **2.65 g**
     * (handbook/17-first-trackday-rca.html F5). A sports tyre gives about 1.3 g, so the
     * figure was not a remarkable lap, it was a broken bearing channel — absent for
     * 210 fixes and logged as `0°` — differentiated into nonsense.
     *
     * Distinct from [UNCERTAIN], which says the error bar swallowed the value, and from
     * [NOT_VALIDATED], which says nobody has checked it. This one says the value
     * contradicts the physics of a motorcycle, so no amount of validation could rescue
     * it: something upstream is wrong. It is guard 2 of
     * handbook/decisions/0013-an-observation-is-a-channel-the-receiver-reports.html.
     */
    ABOVE_PHYSICAL_LIMIT("higher than a motorcycle can physically do, so something upstream is wrong"),
}

/** Folds a metric to a value, or to a fallback when suppressed. Keeps call sites honest. */
public inline fun Metric.getOrElse(fallback: (Metric.Suppressed) -> Double): Double =
    when (this) {
        is Metric.Known -> value
        is Metric.Suppressed -> fallback(this)
    }

public fun Metric.valueOrNull(): Double? = (this as? Metric.Known)?.value
