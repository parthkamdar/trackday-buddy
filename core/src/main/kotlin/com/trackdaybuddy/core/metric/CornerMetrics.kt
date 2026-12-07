package com.trackdaybuddy.core.metric

import com.trackdaybuddy.core.corner.CornerPass
import com.trackdaybuddy.core.corner.CornerPhases
import com.trackdaybuddy.core.track.SegmentKind
import com.trackdaybuddy.core.track.TrackSegmentation
import com.trackdaybuddy.core.track.TrackTrace
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * One corner, on one lap. The row that everything in Groups B and C is a query over.
 *
 * [raw] is the measurement; the [Metric] fields are what may be shown. They differ
 * because nothing here has been validated at a track yet
 * (handbook/decisions/0008-build-and-validation-are-separate-tracks.html), so under
 * [MetricExposure.VALIDATED_ONLY] every one of them comes back suppressed while the raw
 * numbers stay available to the replay harness. Under [MetricExposure.SHOW_UNVALIDATED]
 * they are the computed values, unchanged and still unvalidated. Keeping both is what
 * lets the maths be developed now and turned on later by adding a fixture.
 */
public data class CornerRow(
    val cornerIndex: Int,
    val lapIndex: Int,
    val isLeft: Boolean,
    val radiusM: Double,
    val minSpeed: Metric,
    val exitSpeed: Metric,
    /** Metres before turn-in that braking began. */
    val brakePoint: Metric,
    val brakeDistance: Metric,
    val meanDeceleration: Metric,
    val raw: CornerPass,
)

/** One corner, across every clean lap of a session. */
public data class CornerSummary(
    val cornerIndex: Int,
    val isLeft: Boolean,
    val radiusM: Double,
    val passes: Int,
    /** σ of minimum speed across laps. For a beginner, repeatability is the skill. */
    val minSpeedConsistency: Metric,
    /** σ of brake point across laps — the number that survives a coarse absolute. */
    val brakePointConsistency: Metric,
    val meanMinSpeedMps: Double?,
)

public data class MetricTable(
    val rows: List<CornerRow>,
    val corners: List<CornerSummary>,
    /**
     * How much more speed the rider carries through one side than the other.
     *
     * Positive means faster through the lefts. The headline of Group B, and what
     * replaces lean angle: a rider who is shy on one side carries less speed through
     * those corners, and corner speed is the channel a pocket-carried phone measures
     * best (handbook/10-product-spec.html §1 group B).
     */
    val leftRightAsymmetry: Metric,
    val note: String,
)

/**
 * Builds the corner × lap table and the summaries over it.
 *
 * Every scalar leaves here through [MetricValidation.gate], so none of them can be
 * shown before a fixture has measured what they are worth — unless the caller passes
 * [MetricExposure.SHOW_UNVALIDATED], which waives that one reason and no other.
 */
public object CornerMetrics {

    /** Below this many passes, a σ describes the sample rather than the rider. */
    public const val MIN_PASSES_FOR_CONSISTENCY: Int = 5

    /** Below this many laps, a left/right difference is one bad corner, not a habit. */
    public const val MIN_LAPS_FOR_ASYMMETRY: Int = 3

    public fun build(
        trace: TrackTrace,
        segmentation: TrackSegmentation,
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): MetricTable {
        val corners = segmentation.segments.filter { it.kind == SegmentKind.CORNER }
        if (corners.isEmpty() || trace.laps.isEmpty()) {
            return MetricTable(
                rows = emptyList(),
                corners = emptyList(),
                leftRightAsymmetry = Metric.suppressed(
                    SuppressionReason.CORNER_NOT_SEGMENTED,
                    if (corners.isEmpty()) "this track has no corners" else "no clean laps",
                ),
                note = if (corners.isEmpty()) "no corners in the segmentation" else "no laps traced",
            )
        }

        val rows = trace.laps.flatMap { lap ->
            CornerPhases.analyse(lap, segmentation).map { pass ->
                val corner = corners.first { it.index == pass.cornerIndex }
                // Distance resolution is the fix spacing, and a value quantised to a
                // uniform interval has σ = interval / sqrt(12). Not a guess: it is
                // what the sampling can possibly support.
                val distanceSigma = pass.fixSpacingM / sqrt(12.0)
                CornerRow(
                    cornerIndex = pass.cornerIndex,
                    lapIndex = pass.lapIndex,
                    isLeft = corner.isLeft,
                    radiusM = corner.minRadiusM,
                    minSpeed = MetricValidation.gate(
                        MetricId.MIN_CORNER_SPEED,
                        Metric.known(pass.minSpeedMps, pass.speedAccuracyMps),
                        exposure,
                    ),
                    exitSpeed = MetricValidation.gate(
                        MetricId.EXIT_SPEED,
                        Metric.known(pass.exitSpeedMps, pass.speedAccuracyMps),
                        exposure,
                    ),
                    brakePoint = MetricValidation.gate(
                        MetricId.BRAKE_POINT,
                        pass.brakeBeforeTurnInM?.let { Metric.known(it, distanceSigma) }
                            ?: Metric.suppressed(
                                SuppressionReason.CORNER_NOT_SEGMENTED,
                                "no braking found before corner ${pass.cornerIndex}",
                            ),
                        exposure,
                    ),
                    brakeDistance = MetricValidation.gate(
                        MetricId.BRAKE_DISTANCE,
                        pass.brakeDistanceM?.let { Metric.known(it, distanceSigma * sqrt(2.0)) }
                            ?: Metric.suppressed(SuppressionReason.CORNER_NOT_SEGMENTED),
                        exposure,
                    ),
                    meanDeceleration = MetricValidation.gate(
                        MetricId.MEAN_DECELERATION,
                        decelerationOf(pass),
                        exposure,
                    ),
                    raw = pass,
                )
            }
        }

        val summaries = corners.map { corner ->
            val passes = rows.filter { it.cornerIndex == corner.index }.map { it.raw }
            CornerSummary(
                cornerIndex = corner.index,
                isLeft = corner.isLeft,
                radiusM = corner.minRadiusM,
                passes = passes.size,
                minSpeedConsistency = MetricValidation.gate(
                    MetricId.CORNER_SPEED_CONSISTENCY,
                    sigmaOf(passes.map { it.minSpeedMps }),
                    exposure,
                ),
                brakePointConsistency = MetricValidation.gate(
                    MetricId.BRAKE_POINT_CONSISTENCY,
                    sigmaOf(passes.mapNotNull { it.brakeBeforeTurnInM }),
                    exposure,
                ),
                meanMinSpeedMps = passes.map { it.minSpeedMps }.average().takeIf { passes.isNotEmpty() },
            )
        }

        return MetricTable(
            rows = rows,
            corners = summaries,
            leftRightAsymmetry = MetricValidation.gate(
                MetricId.LEFT_RIGHT_ASYMMETRY,
                asymmetryOf(summaries, trace.laps.size),
                exposure,
            ),
            note = trace.note,
        )
    }

    private fun decelerationOf(pass: CornerPass): Metric {
        val value = pass.meanDecelerationMps2
            ?: return Metric.suppressed(
                SuppressionReason.CORNER_NOT_SEGMENTED,
                "no braking zone before corner ${pass.cornerIndex}",
            )
        val seconds = pass.brakeSeconds ?: return Metric.suppressed(SuppressionReason.CORNER_NOT_SEGMENTED)
        // The spec suppresses a zone shorter than two seconds: below that the
        // quantised start and end dominate the answer.
        if (seconds < 2.0) {
            return Metric.suppressed(
                SuppressionReason.CORNER_NOT_SEGMENTED,
                "braking zone was %.1f s, too short to average over".format(seconds),
            )
        }
        // Two speeds each with the receiver's sigma, divided by a duration known to
        // about one fix interval.
        val sigma = pass.speedAccuracyMps * sqrt(2.0) / seconds
        return Metric.known(value, sigma)
    }

    /**
     * Sample standard deviation, with the uncertainty *of* that standard deviation.
     *
     * σ itself is an estimate from few samples, and its own standard error is
     * `σ / sqrt(2(n-1))`. On five laps that is a third of σ, which is the honest
     * reason "your brake point varies by 18 m" needs five laps and not two.
     */
    public fun sigmaOf(values: List<Double>): Metric {
        if (values.size < MIN_PASSES_FOR_CONSISTENCY) {
            return Metric.suppressed(
                SuppressionReason.INSUFFICIENT_LAPS,
                "${values.size} of $MIN_PASSES_FOR_CONSISTENCY passes needed",
            )
        }
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        val sigma = sqrt(variance)
        return Metric.known(sigma, sigma / sqrt(2.0 * (values.size - 1)))
    }

    /**
     * Left-versus-right speed, normalised for how tight the corners are.
     *
     * Comparing raw minimum speeds would just say which side happens to have the
     * faster corners. For a given grip level `v ∝ sqrt(R)`, so dividing by `sqrt(R)`
     * removes the geometry and leaves the rider. The result is scaled back up by the
     * median radius so it reads in m/s at a typical corner of this track rather than
     * in units nobody has a feel for.
     */
    public fun asymmetryOf(summaries: List<CornerSummary>, lapCount: Int): Metric {
        if (lapCount < MIN_LAPS_FOR_ASYMMETRY) {
            return Metric.suppressed(
                SuppressionReason.INSUFFICIENT_LAPS,
                "$lapCount of $MIN_LAPS_FOR_ASYMMETRY laps needed",
            )
        }
        val usable = summaries.filter {
            it.meanMinSpeedMps != null && it.radiusM.isFinite() && it.radiusM > 0
        }
        val lefts = usable.filter { it.isLeft }
        val rights = usable.filter { !it.isLeft }
        if (lefts.isEmpty() || rights.isEmpty()) {
            return Metric.suppressed(
                SuppressionReason.CORNER_NOT_SEGMENTED,
                "this track turns only one way: ${lefts.size} left, ${rights.size} right",
            )
        }

        fun normalised(s: CornerSummary) = s.meanMinSpeedMps!! / sqrt(s.radiusM)
        val left = lefts.map(::normalised)
        val right = rights.map(::normalised)
        val medianRadius = usable.map { it.radiusM }.sorted()[usable.size / 2]
        val scale = sqrt(medianRadius)

        val difference = (left.average() - right.average()) * scale
        val sigma = sqrt(
            standardErrorSquared(left) + standardErrorSquared(right),
        ) * scale
        return Metric.known(difference, sigma)
    }

    private fun standardErrorSquared(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        return variance / values.size
    }

    /** True when a difference is larger than the uncertainty on it. Keeps reports honest. */
    public fun isMeaningful(metric: Metric): Boolean =
        metric is Metric.Known && abs(metric.value) > metric.uncertainty
}
