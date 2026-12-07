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

    // Session-scale observations. Everything above describes how a corner was ridden
    // and needs the same corner ridden repeatedly; everything below describes what a
    // single pass contained and needs no laps at all. They are listed in
    // [MetricValidation.OBSERVATIONS], which is where the difference is argued.
    DISTANCE_RIDDEN("distance ridden"),
    MOVING_TIME("time moving"),
    SESSION_TOP_SPEED("top speed"),
    MEAN_MOVING_SPEED("average speed while moving"),
    PEAK_DECELERATION("hardest braking"),
    PEAK_ACCELERATION("hardest acceleration"),
    PEAK_LATERAL_ACCELERATION("hardest change of direction"),
}

/**
 * How much of what was computed may reach a rider.
 *
 * A parameter, not a global, and that is the whole design. The strict rule has to stay
 * testable — every test of "this is suppressed because nobody has checked it" needs to
 * be able to ask for the strict behaviour — and a switch read from deep inside
 * [MetricValidation.gate] cannot be turned off for one test without turning it off for
 * the process. So the setting is passed down from the caller, defaults to
 * [VALIDATED_ONLY] everywhere, and is decided in exactly one place: [IN_USE].
 *
 * **Neither value says anything is validated.** [MetricValidation.VALIDATED] is what
 * records that, and this does not touch it.
 */
public enum class MetricExposure {
    /** The rule: only validated metrics and the observations in [MetricValidation.OBSERVATIONS]. */
    VALIDATED_ONLY,

    /**
     * Also show what is computed but has never been checked against a reference.
     *
     * Exists because the one person using this app asked for it ("show all figures, for
     * now I am the only one using it"), and not because anything was validated. A figure
     * shown this way is still [MetricValidation.isUnvalidated], and every surface that
     * prints one is expected to say so.
     *
     * It opens exactly one door: [SuppressionReason.NOT_VALIDATED]. A metric suppressed
     * for any other reason — too few laps, a poor signal, a GPS gap, an
     * above-physical-limit figure, a corner that could not be segmented — stays
     * suppressed with that reason, because those are statements about *this ride*, not
     * about whether anyone has checked the method.
     */
    SHOW_UNVALIDATED,
    ;

    public companion object {
        /**
         * **The one place this is decided.** What `:app` and `:replay` pass to the pipeline.
         *
         * Set to [SHOW_UNVALIDATED] on 2026-12-05 at Parth's request while he is the only
         * rider using the build. **Reverting is this line, and only this line**: set it to
         * [VALIDATED_ONLY] and the strict rule is back everywhere, with every test still
         * passing, because no test reads this constant — they pass the setting they mean.
         * Do it before anyone else gets a build.
         *
         * Read these first, because what is shown while this is open is less trustworthy
         * than it looks:
         * - **Laps are missing.** On 2026-12-05 at Aruani this found 2, 5 and 9 laps where
         *   RaceChrono found 6, 6 and 13. Anything per lap or compared across laps —
         *   sector times, time lost at a corner, every consistency figure, the asymmetry —
         *   is computed over an incomplete set, and nothing on screen says so.
         * - **Only lap time has evidence.** Against RaceChrono on the same phone, lap
         *   times agreed to a mean of 26 ms over eight laps. The corner, braking and
         *   consistency figures have never been compared with anything.
         * - **The IMU is the rider, not the motorcycle** (P5). `PEAK_LATERAL_ACCELERATION`
         *   comes from a phone in a breast pocket, which measures a torso.
         */
        public val IN_USE: MetricExposure = SHOW_UNVALIDATED
    }
}

/**
 * The gate between "we computed a number" and "we show a rider a number".
 *
 * Every metric is built before it is validated, and validated whenever track data
 * arrives — the two happen on separate tracks and at different speeds
 * (handbook/decisions/0008-build-and-validation-are-separate-tracks.html). The consequence
 * is that most of the metric table exists and none of it is shown, which is the
 * correct state and has to be enforced rather than remembered.
 *
 * Validating a metric is adding its id to [VALIDATED] together with a fixture and a
 * gate that proves the uncertainty it claims. That is a deliberately small change, so
 * that a trackday turns metrics on rather than starting work on them.
 *
 * Showing the unvalidated ones anyway is a separate, visible switch
 * ([MetricExposure.IN_USE]) and is not validation: [VALIDATED] stays empty, [gate]
 * defaults to the strict rule, and [isUnvalidated] keeps saying what a shown figure is.
 */
public object MetricValidation {

    /**
     * Metrics whose accuracy has been measured against a reference at a track.
     *
     * **Empty, and correctly so.** No session has been recorded at a circuit with a
     * second timing system running. Adding an id here without the fixture and the gate
     * behind it would make every number this project prints a claim nobody checked —
     * which is the one thing handbook/00-principles.html P4 forbids outright.
     */
    public val VALIDATED: Set<MetricId> = emptySet()

    /**
     * Figures that restate what the receiver reported, rather than claiming anything
     * about how the motorcycle was ridden.
     *
     * These pass [gate] without a track fixture, and the reasoning matters because it
     * is the one hole deliberately left in P4's wall.
     *
     * A gated metric is an *inference*: "you carry 4 km/h less through your lefts" is
     * a claim about the rider, assembled from a segmentation, a corner model and a
     * comparison across laps, and every one of those steps can be wrong in a way no
     * amount of internal consistency reveals. Only a second timing system at a circuit
     * can catch it, so it waits for one.
     *
     * An observation is not assembled. "You rode 23.4 km" is the receiver's own
     * Doppler channel integrated over time, carrying the receiver's own stated
     * accuracy as its uncertainty, and a rider can check it against an odometer on the
     * way home. Holding it back buys no safety and costs the thing the project most
     * needs: **the frequent ride is the instrument the rare one gets validated with**
     * (ADR 0010). A trackday comes round once a week. A commute comes round twice a
     * day. If the app refuses to show what it measured on the road, nobody can tell
     * whether what it measures is right, and the suppressed table never drains.
     *
     * The line is therefore drawn at claims about technique, not at numbers in
     * general. Nothing here is ranked, compared across laps, or turned into advice.
     *
     * **The test every entry has to pass** (ADR 0013): every input is a channel the log
     * records directly and the receiver states an accuracy for. Distance, moving time,
     * top speed and mean speed are the Doppler speed channel, integrated or
     * thresholded. Peak acceleration and deceleration are its first derivative along
     * the direction of travel, where the receiver's own speed accuracy still bounds the
     * answer.
     *
     * `PEAK_LATERAL_ACCELERATION` was on this list and should never have been. It
     * combines **two** channels, one of them bearing, which the receiver frequently
     * does not supply at all and which capture logs as `0°` when it is absent
     * (17 F4) — and it is a derivative of a derivative. That category error is how
     * **2.65 g** reached a rider at Aruani on 2026-11-01 (17 F5), a figure twice what a
     * motorcycle tyre can produce. It is suppressed until a fixture validates it, like
     * every other inference, and [com.trackdaybuddy.core.session.SessionDigest] now
     * also refuses any acceleration above a physical ceiling, whatever its validation
     * status.
     */
    public val OBSERVATIONS: Set<MetricId> = setOf(
        MetricId.DISTANCE_RIDDEN,
        MetricId.MOVING_TIME,
        MetricId.SESSION_TOP_SPEED,
        MetricId.MEAN_MOVING_SPEED,
        MetricId.PEAK_DECELERATION,
        MetricId.PEAK_ACCELERATION,
    )

    /** Checked against a reference at a track. Observations are not, and never claim to be. */
    public fun isValidated(id: MetricId): Boolean = id in VALIDATED

    /**
     * True when showing [id] is a courtesy and not a finding: it is neither validated
     * nor one of the [OBSERVATIONS] that pass without a fixture.
     *
     * Independent of [MetricExposure] on purpose. It says what the metric *is*, so a
     * surface can label a figure that reached it without asking how it got there, and
     * so nobody can forget to label one by forgetting to pass a flag. When this is true
     * for something on screen, the only reason it is on screen is [MetricExposure].
     */
    public fun isUnvalidated(id: MetricId): Boolean = id !in VALIDATED && id !in OBSERVATIONS

    /**
     * Returns [computed] when [id] has been validated, and a suppression naming the
     * reason when it has not.
     *
     * An already-suppressed metric passes through unchanged, whatever [exposure] says:
     * "not enough clean laps" is more specific and more useful to a rider than "not
     * validated", and it is also *true of the ride* where "not validated" is only true
     * of the method. [MetricExposure.SHOW_UNVALIDATED] waives the second and never the
     * first.
     *
     * @param exposure defaults to the strict rule, so a caller that does not mention it
     *   cannot show more than a validated metric by accident.
     */
    public fun gate(
        id: MetricId,
        computed: Metric,
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): Metric = when {
        computed is Metric.Suppressed -> computed
        isValidated(id) -> computed
        id in OBSERVATIONS -> computed
        exposure == MetricExposure.SHOW_UNVALIDATED -> computed
        else -> Metric.Suppressed(
            SuppressionReason.NOT_VALIDATED,
            "${id.riderFacing} is computed but has never been checked against a " +
                "reference at a track",
        )
    }
}
