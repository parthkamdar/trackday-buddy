package com.trackdaybuddy.core.metric

/**
 * Every scalar this project can compute, as an identity.
 *
 * One enum rather than strings, so that a metric cannot be validated under a name
 * nothing produces, and so that adding a metric without deciding its validation
 * status does not compile.
 */
public enum class MetricId(public val riderFacing: String) {
    LAP_TIME("lap time"),
    SECTOR_TIME("sector time"),
    MICRO_SECTOR_DELTA("micro-sector delta"),
    THEORETICAL_BEST("theoretical best lap"),
    LAP_TIME_CONSISTENCY("lap-time consistency"),

    MIN_CORNER_SPEED("minimum corner speed"),
    CORNER_SPEED_CONSISTENCY("corner-speed consistency"),
    EXIT_SPEED("corner exit speed"),
    TOP_SPEED("top speed on a straight"),
    LEFT_RIGHT_ASYMMETRY("left/right asymmetry"),

    BRAKE_POINT("brake point"),
    BRAKE_POINT_CONSISTENCY("brake-point consistency"),
    BRAKE_DISTANCE("braking distance"),
    MEAN_DECELERATION("mean deceleration"),
}

/**
 * The gate between "we computed a number" and "we show a rider a number".
 *
 * Every metric is built before it is validated, and validated whenever track data
 * arrives — the two happen on separate tracks and at different speeds
 * (docs/decisions/0008-build-and-validation-are-separate-tracks.md). The consequence
 * is that most of the metric table exists and none of it is shown, which is the
 * correct state and has to be enforced rather than remembered.
 *
 * Validating a metric is adding its id to [VALIDATED] together with a fixture and a
 * gate that proves the uncertainty it claims. That is a deliberately small change, so
 * that a trackday turns metrics on rather than starting work on them.
 */
public object MetricValidation {

    /**
     * Metrics whose accuracy has been measured against a reference at a track.
     *
     * **Empty, and correctly so.** No session has been recorded at a circuit with a
     * second timing system running. Adding an id here without the fixture and the gate
     * behind it would make every number this project prints a claim nobody checked —
     * which is the one thing docs/00-principles.md P4 forbids outright.
     */
    public val VALIDATED: Set<MetricId> = emptySet()

    public fun isValidated(id: MetricId): Boolean = id in VALIDATED

    /**
     * Returns [computed] when [id] has been validated, and a suppression naming the
     * reason when it has not.
     *
     * An already-suppressed metric passes through unchanged: "not enough clean laps"
     * is more specific and more useful to a rider than "not validated", and the more
     * specific reason should win.
     */
    public fun gate(id: MetricId, computed: Metric): Metric = when {
        computed is Metric.Suppressed -> computed
        isValidated(id) -> computed
        else -> Metric.Suppressed(
            SuppressionReason.NOT_VALIDATED,
            "${id.riderFacing} is computed but has never been checked against a " +
                "reference at a track",
        )
    }
}
