package com.trackdaybuddy.core.session

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.MetricId
import com.trackdaybuddy.core.metric.MetricValidation
import com.trackdaybuddy.core.metric.SuppressionReason
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * What a ride contained, without needing it to be laps.
 *
 * Everything else in this project is hung off a [com.trackdaybuddy.core.lap.LapSet]:
 * `TrackTraceBuilder.build` takes laps, `CornerPhases.analyse` takes a lap, and the
 * metric table is a table of corners seen repeatedly. That is correct for the metrics
 * it was built for — left/right asymmetry and brake-point scatter are *spreads across
 * repetitions*, and a single pass through a corner has no spread to measure.
 *
 * It was never correct for the rest. How far you rode, how fast you went and how hard
 * you braked need one pass, not ten, and they were unavailable on the phone only
 * because a lap had quietly become the unit of everything. Nobody decided that. This
 * undoes it: a digest is computed from fixes alone, so it works on a commute, on an
 * out lap, and on a session at a circuit nobody has mapped.
 *
 * **These are observations, not coaching claims**, and that distinction is what lets
 * them ship while the metric table stays suppressed — see
 * [com.trackdaybuddy.core.metric.MetricValidation.OBSERVATIONS] and ADR 0010. Each
 * figure restates what the receiver reported, and carries the receiver's own stated
 * accuracy as its uncertainty.
 *
 * **Every figure here leaves through [MetricValidation.gate] and under a physical
 * ceiling**, and neither of those was true until ADR 0013. The argument that these are
 * observations was made in a document while the code shipped whatever it computed, so
 * the day `PEAK_LATERAL_ACCELERATION` stopped being an observation nothing would have
 * changed — it was never the list that let it through, it was the absence of any call
 * to the gate. That is how **2.65 g** reached a rider at Aruani (17 F5). A rider can check every one of them against something
 * they already know, which is the whole point: a trackday comes round once a week and a
 * commute comes round twice a day, so the frequent ride is the instrument the rare one
 * is eventually validated with.
 */
public data class SessionDigest(
    public val fixCount: Int,
    /** First usable fix to last, including however long the bike stood still. */
    public val wallSeconds: Double,
    public val movingSeconds: Metric,
    /**
     * How far, by [distanceMethod] — the chord sum, positions differenced, standstill
     * gated ([PathLength.between]). Not the Doppler integral: that is
     * [PathLength.dopplerDistance], and the two disagree materially on the Note 10.
     */
    public val distanceM: Metric,
    /** The receiver's own reported speed, the highest that survives a 3-sample median. */
    public val topSpeedMps: Metric,
    /** [distanceM]'s chord sum over the moving intervals, divided by [movingSeconds]. */
    public val meanMovingSpeedMps: Metric,
    /** Hardest sustained slowing, as a positive number. */
    public val hardestBrakingMps2: Metric,
    public val hardestAccelerationMps2: Metric,
    /**
     * Hardest change of direction, speed times rate of turn.
     *
     * This is the rider's *path* curving, which GNSS sees directly. It is not lean
     * angle and must never be presented as lean angle: a pocket-carried phone cannot
     * know the motorcycle's attitude (handbook/13-metrics-feasibility.html), and the same
     * lateral acceleration is reached at very different lean angles on different bikes.
     */
    public val peakLateralMps2: Metric,
    public val medianHorizontalAccuracyM: Double?,
    public val medianSpeedAccuracyMps: Double?,
    public val dropouts: Int,
    /**
     * What a rider must be told for these figures not to mislead.
     *
     * Every note is conditional and states a fact about *this* ride. Until 2026-11-13
     * one was neither: "Distance and speed come from the receiver's Doppler channel,
     * not from differencing positions" was appended to every digest, and had been false
     * about [distanceM] since `PathLength` changed method on 2026-11-06 — 7.270 km of
     * chord reported under the name of a method that reads 6.684 km on the same ride.
     * It reached the phone's debrief. It was deleted rather than corrected, because a
     * sentence about method is prose that goes stale silently; [distanceMethod] is the
     * fact, and a caller that wants to name the method says it from that.
     */
    public val notes: List<String>,
) {

    /**
     * Which method [distanceM] (and so [meanMovingSpeedMps]) came from. Read this
     * rather than writing the method into a sentence; `SessionDigestTest` pins it to
     * the arithmetic, so if the method changes this changes with it.
     */
    public val distanceMethod: DistanceMethod get() = DistanceMethod.CHORD_SUM

    public companion object {

        /**
         * Speed must beat this many standard deviations of the receiver's own speed
         * accuracy before the bike counts as moving.
         *
         * The same rule, and the same reason, as [com.trackdaybuddy.core.lap.LapDetector]:
         * a stationary bike whose position noise walks it about is the failure that
         * produced RaceChrono's 32-second "best lap" over five metres of travel.
         */
        public const val MOVING_SIGMAS: Double = 3.0

        /** Floor for the moving test when the receiver reports no speed accuracy. */
        public const val MIN_MOVING_SPEED_MPS: Double = 0.5

        /**
         * Intervals longer than this are not differentiated.
         *
         * A 40-second gap either side of a dropout divided into a speed change is not a
         * braking event, it is two unrelated moments subtracted. Rates are only taken
         * across intervals short enough for the rate to mean something.
         */
        public const val MAX_RATE_INTERVAL_SECONDS: Double = 2.5

        /**
         * Below this, reported bearing is too noisy to differentiate into a turn rate.
         *
         * The receiver's bearing accuracy degrades sharply as speed falls — at walking
         * pace the direction of travel is mostly noise, and dividing noise by a short
         * interval manufactures a cornering figure out of nothing.
         */
        public const val MIN_BEARING_SPEED_MPS: Double = 5.0

        /**
         * Single-sample maxima run high, so the top speed is taken from a 3-sample
         * median.
         *
         * The maximum of a noisy series is biased upward by construction — it selects
         * for the sample whose error was most positive. One spurious fix should not be
         * allowed to become the headline number of a session. A median of three
         * removes an isolated spike and leaves a genuinely sustained speed intact.
         */
        public const val TOP_SPEED_WINDOW: Int = 3

        /**
         * Local gravity, measured rather than assumed.
         *
         * 9.780 m/s² at 12.98°N and 900 m, and the accelerometer agrees to ~0.02 %
         * across settled 100 s blocks (handbook/16 §2). Used only to express the ceiling
         * below in g, which is the unit the rider reads it in.
         */
        public const val GRAVITY_MPS2: Double = 9.780

        /**
         * The hardest acceleration, in any direction, that may reach a rider.
         *
         * **1.5 g, and nothing above it is a measurement** — it is a broken input
         * wearing the shape of one. A sports motorcycle tyre gives about **1.3 g**
         * (17 F5); 1.5 g leaves headroom for a genuinely hard stop on good tarmac and
         * still catches what Aruani produced, which was **2.65 g** from a bearing
         * channel that was absent for 210 fixes and logged as `0°` (17 F4, F5).
         *
         * This is guard 2 of ADR 0013, and it applies to braking, acceleration and
         * cornering alike. It is not a validation gate and does not replace one: it is
         * the floor below the gate, catching the case where the number is not merely
         * unchecked but impossible.
         */
        public const val MAX_RIDER_FACING_ACCELERATION_G: Double = 1.5

        /** [MAX_RIDER_FACING_ACCELERATION_G] in SI, which is what everything here is in. */
        public const val MAX_RIDER_FACING_ACCELERATION_MPS2: Double =
            MAX_RIDER_FACING_ACCELERATION_G * GRAVITY_MPS2

        public fun of(
            session: Session,
            exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
        ): SessionDigest = of(session.usableFixes, session, exposure)

        /**
         * A digest of the fixes between two timestamps — one lap out of a session.
         *
         * Inclusive of both ends. A lap's own absolute figures are as useful as the
         * comparison between laps and are available far sooner: a rider who completes
         * one lap of a circuit has a benchmark to shoot at, and under the old wiring
         * they were shown nothing until they had three.
         */
        public fun forSpan(
            fixes: List<FixSample>,
            startTNanos: Long,
            endTNanos: Long,
            exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
        ): SessionDigest = of(fixes.filter { it.tNanos in startTNanos..endTNanos }, null, exposure)

        /**
         * A digest of any run of fixes — a whole session, or one lap out of it.
         *
         * @param context the session the fixes came from, for the dropout count and
         *   the rejected-fix note. Null when digesting a slice, where those counts
         *   belong to the session and not to the slice.
         * @param exposure whether a figure that is computed but unvalidated may be
         *   returned. Of this digest's seven figures only the lateral one is affected —
         *   the other six are observations and pass either way — and it still goes
         *   through [withinPhysics] first, so no exposure setting can show an
         *   above-physical-limit value.
         */
        public fun of(
            fixes: List<FixSample>,
            context: Session? = null,
            exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
        ): SessionDigest {
            val notes = mutableListOf<String>()
            if (fixes.size < 2) {
                return empty(fixes.size, notes + "Fewer than two usable fixes, so there is nothing to measure.")
            }

            val wall = (fixes.last().tNanos - fixes.first().tNanos) / 1e9

            var distance = 0.0
            var distanceVariance = 0.0
            var moving = 0.0
            var movingDistance = 0.0
            var hardestBraking = 0.0
            var brakingSigma = 0.0
            var hardestAcceleration = 0.0
            var accelerationSigma = 0.0
            var peakLateral = 0.0
            var lateralSigma = 0.0
            var rateIntervals = 0
            var bearingIntervals = 0

            for (i in 0 until fixes.size - 1) {
                val a = fixes[i]
                val b = fixes[i + 1]
                val dt = (b.tNanos - a.tNanos) / 1e9

                val segment = PathLength.between(a, b)
                distance += segment
                val su = PathLength.uncertaintyBetween(a, b)
                distanceVariance += su * su

                val mean = (a.speedMps + b.speedMps) / 2.0
                if (dt > 0.0 && mean > movingThreshold(a, b)) {
                    moving += dt
                    movingDistance += segment
                }

                if (dt <= 0.0 || dt > MAX_RATE_INTERVAL_SECONDS) continue
                rateIntervals++

                val rate = (b.speedMps - a.speedMps) / dt
                val rateSigma = speedSigma(a, b) / dt
                if (rate < -hardestBraking) {
                    hardestBraking = -rate
                    brakingSigma = rateSigma
                }
                if (rate > hardestAcceleration) {
                    hardestAcceleration = rate
                    accelerationSigma = rateSigma
                }

                if (mean < MIN_BEARING_SPEED_MPS) continue
                val turn = bearingChangeDeg(a, b) ?: continue
                bearingIntervals++
                val lateral = abs(Math.toRadians(turn) / dt) * mean
                if (lateral > peakLateral) {
                    peakLateral = lateral
                    lateralSigma = lateralSigma(a, b, dt, mean)
                }
            }

            if (moving <= 0.0) {
                notes += "The bike never demonstrably moved: every fix was within the " +
                    "receiver's own speed noise of a standstill."
            }
            if (rateIntervals == 0) {
                notes += "No two fixes were close enough together in time to measure a " +
                    "rate of change between them."
            }
            if (bearingIntervals == 0) {
                notes += "Nothing was ridden fast enough for the reported direction of " +
                    "travel to be worth differentiating, so there is no cornering figure."
            }
            context?.let {
                val rejected = it.ingest.totalFixes - it.ingest.usableFixes
                if (rejected > 0) {
                    notes += "$rejected fixes were too poor to use and are not counted here."
                }
            }

            val topFix = topSpeedFix(fixes)

            return SessionDigest(
                fixCount = fixes.size,
                wallSeconds = wall,
                movingSeconds = gate(
                    MetricId.MOVING_TIME,
                    if (moving > 0.0) {
                        // The clock is the one thing here with no meaningful error. What
                        // is uncertain is the threshold, not the duration, so the
                        // uncertainty is one sampling interval either side of the
                        // moving/stopped edge.
                        Metric.known(moving, wall / fixes.size)
                    } else {
                        notEnough("the bike was never clearly moving")
                    },
                    exposure,
                ),
                distanceM = gate(
                    MetricId.DISTANCE_RIDDEN,
                    Metric.meaningful(distance, sqrt(distanceVariance), "how far you rode"),
                    exposure,
                ),
                topSpeedMps = gate(
                    MetricId.SESSION_TOP_SPEED,
                    topFix
                        ?.let { Metric.meaningful(it.first, it.second, "your top speed") }
                        ?: notEnough("no fix carried a usable speed"),
                    exposure,
                ),
                meanMovingSpeedMps = gate(
                    MetricId.MEAN_MOVING_SPEED,
                    if (moving > 0.0) {
                        Metric.meaningful(
                            movingDistance / moving,
                            sqrt(distanceVariance) / moving,
                            "your average speed",
                        )
                    } else {
                        notEnough("the bike was never clearly moving")
                    },
                    exposure,
                ),
                hardestBrakingMps2 = gate(
                    MetricId.PEAK_DECELERATION,
                    withinPhysics(
                        if (hardestBraking > 0.0) {
                            Metric.meaningful(hardestBraking, brakingSigma, "your hardest braking")
                        } else {
                            notEnough("no slowing was measured")
                        },
                        "braking",
                    ),
                    exposure,
                ),
                hardestAccelerationMps2 = gate(
                    MetricId.PEAK_ACCELERATION,
                    withinPhysics(
                        if (hardestAcceleration > 0.0) {
                            Metric.meaningful(
                                hardestAcceleration, accelerationSigma, "your hardest acceleration",
                            )
                        } else {
                            notEnough("no acceleration was measured")
                        },
                        "acceleration",
                    ),
                    exposure,
                ),
                peakLateralMps2 = gate(
                    MetricId.PEAK_LATERAL_ACCELERATION,
                    withinPhysics(
                        if (peakLateral > 0.0) {
                            Metric.meaningful(
                                peakLateral, lateralSigma, "your hardest change of direction",
                            )
                        } else {
                            notEnough("nothing was ridden fast enough to measure a turn rate")
                        },
                        "cornering",
                    ),
                    exposure,
                ),
                medianHorizontalAccuracyM = median(fixes.map { it.horizontalAccuracyM }),
                medianSpeedAccuracyMps = median(
                    fixes.map { it.speedAccuracyMps }.filter { it.isFinite() && it >= 0.0 },
                ),
                dropouts = context?.ingest?.gaps?.size ?: 0,
                notes = notes,
            )
        }

        private fun empty(fixCount: Int, notes: List<String>): SessionDigest {
            val none = notEnough("fewer than two usable fixes")
            return SessionDigest(
                fixCount = fixCount,
                wallSeconds = 0.0,
                movingSeconds = none,
                distanceM = none,
                topSpeedMps = none,
                meanMovingSpeedMps = none,
                hardestBrakingMps2 = none,
                hardestAccelerationMps2 = none,
                peakLateralMps2 = none,
                medianHorizontalAccuracyM = null,
                medianSpeedAccuracyMps = null,
                dropouts = 0,
                notes = notes,
            )
        }

        private fun notEnough(detail: String): Metric =
            Metric.suppressed(SuppressionReason.NOT_ENOUGH_DATA, detail)

        /**
         * The validation gate, applied here rather than argued about in a comment.
         *
         * Six of these figures are in [MetricValidation.OBSERVATIONS] and pass
         * through unchanged. The seventh is not, and must not
         * (handbook/decisions/0013-an-observation-is-a-channel-the-receiver-reports.html).
         */
        private fun gate(id: MetricId, computed: Metric, exposure: MetricExposure): Metric =
            MetricValidation.gate(id, computed, exposure)

        /**
         * Refuses any acceleration above [MAX_RIDER_FACING_ACCELERATION_G] g.
         *
         * Guard 2 of ADR 0013. A figure over the ceiling is not a hard-ridden
         * motorcycle, it is a broken input — at Aruani, a bearing channel logged as
         * `0°` when the receiver did not supply one — and the honest output is a
         * suppression that names the ceiling, so that whoever reads it knows the number
         * was computed and thrown away rather than never computed at all.
         *
         * @param what the channel, for the sentence the rider reads.
         */
        public fun withinPhysics(metric: Metric, what: String): Metric {
            if (metric !is Metric.Known) return metric
            if (abs(metric.value) <= MAX_RIDER_FACING_ACCELERATION_MPS2) return metric
            return Metric.suppressed(
                SuppressionReason.ABOVE_PHYSICAL_LIMIT,
                (
                    "%s came out at %.2f g, and no motorcycle exceeds about %.1f g, " +
                        "so the input is wrong rather than the riding remarkable"
                    ).format(
                        java.util.Locale.ROOT,
                        what,
                        metric.value / GRAVITY_MPS2,
                        MAX_RIDER_FACING_ACCELERATION_G,
                    ),
            )
        }

        /** Three sigma of the receiver's own speed accuracy, or walking pace. */
        private fun movingThreshold(a: FixSample, b: FixSample): Double {
            val sa = a.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 }
            val sb = b.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 }
            val worst = listOfNotNull(sa, sb).maxOrNull() ?: return MIN_MOVING_SPEED_MPS
            return maxOf(MOVING_SIGMAS * worst, MIN_MOVING_SPEED_MPS)
        }

        private fun speedSigma(a: FixSample, b: FixSample): Double {
            val sa = a.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            val sb = b.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0
            return sqrt(sa * sa + sb * sb)
        }

        /** Signed change in direction of travel, degrees, wrapped to ±180. Null if unreported. */
        private fun bearingChangeDeg(a: FixSample, b: FixSample): Double? {
            if (a.bearingAccuracyDeg < 0.0 || b.bearingAccuracyDeg < 0.0) return null
            if (!a.bearingDeg.isFinite() || !b.bearingDeg.isFinite()) return null
            var d = b.bearingDeg - a.bearingDeg
            while (d > 180.0) d -= 360.0
            while (d < -180.0) d += 360.0
            return d
        }

        /**
         * Lateral acceleration is speed times turn rate, so its error has both terms:
         * the bearings that set the turn rate and the speeds that scale it.
         */
        private fun lateralSigma(a: FixSample, b: FixSample, dt: Double, mean: Double): Double {
            val turnSigma = Math.toRadians(
                sqrt(
                    a.bearingAccuracyDeg * a.bearingAccuracyDeg +
                        b.bearingAccuracyDeg * b.bearingAccuracyDeg,
                ),
            ) / dt
            val speedPart = speedSigma(a, b) / 2.0
            val turn = abs(Math.toRadians(bearingChangeDeg(a, b) ?: 0.0) / dt)
            return sqrt((mean * turnSigma) * (mean * turnSigma) + (turn * speedPart) * (turn * speedPart))
        }

        /**
         * The highest speed that survived a median of [TOP_SPEED_WINDOW], with the
         * speed accuracy the receiver reported at the fix it came from.
         */
        private fun topSpeedFix(fixes: List<FixSample>): Pair<Double, Double>? {
            val speeds = fixes.map { it.speedMps }
            if (speeds.none { it.isFinite() }) return null
            if (fixes.size < TOP_SPEED_WINDOW) {
                val best = fixes.filter { it.speedMps.isFinite() }.maxByOrNull { it.speedMps }
                    ?: return null
                return best.speedMps to sigmaOf(best)
            }
            var bestValue = Double.NEGATIVE_INFINITY
            var bestIndex = 0
            for (i in 1 until fixes.size - 1) {
                val window = listOf(speeds[i - 1], speeds[i], speeds[i + 1]).sorted()
                if (window[1] > bestValue) {
                    bestValue = window[1]
                    bestIndex = i
                }
            }
            if (!bestValue.isFinite()) return null
            return bestValue to sigmaOf(fixes[bestIndex])
        }

        private fun sigmaOf(fix: FixSample): Double =
            fix.speedAccuracyMps.takeIf { it.isFinite() && it >= 0.0 } ?: 0.0

        private fun median(values: List<Double>): Double? {
            if (values.isEmpty()) return null
            val sorted = values.sorted()
            val middle = sorted.size / 2
            return if (sorted.size % 2 == 1) {
                sorted[middle]
            } else {
                (sorted[middle - 1] + sorted[middle]) / 2.0
            }
        }
    }
}
