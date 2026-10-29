package com.trackdaybuddy.core.metric

/**
 * A scalar the product may show a rider.
 *
 * There are exactly two states and no third one: either we know the value and how well
 * we know it, or we do not and we say why. There is no nullable double meaning "unknown"
 * and no silent fallback to a degraded estimate.
 *
 * This is docs/00-principles.md P4 expressed as a type — "if the pipeline cannot assign
 * a confidence to a value, the value does not ship".
 */
public sealed interface Metric {

    /**
     * @param value in the channel's SI unit. Rider-facing units are applied at the UI
     *   edge only (docs/11-engineering.md §6).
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
     * (docs/decisions/0008-build-and-validation-are-separate-tracks.md). A number
     * whose accuracy nobody has measured is not a number this project shows a rider,
     * and the honest way to say that is to suppress it rather than to caveat it.
     */
    NOT_VALIDATED("not checked against a reference at a track yet"),
    NOT_YET_IMPLEMENTED("not built yet"),
}

/** Folds a metric to a value, or to a fallback when suppressed. Keeps call sites honest. */
public inline fun Metric.getOrElse(fallback: (Metric.Suppressed) -> Double): Double =
    when (this) {
        is Metric.Known -> value
        is Metric.Suppressed -> fallback(this)
    }

public fun Metric.valueOrNull(): Double? = (this as? Metric.Known)?.value
