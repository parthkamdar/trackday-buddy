package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.CornerSummary
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.MetricId
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.MetricValidation
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.metric.valueOrNull
import com.trackdaybuddy.core.track.SectorTimes
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.sqrt

/**
 * Turns a session into three sentences.
 *
 * Stage 12 of the pipeline (handbook/11-engineering.html §4). The hard part is not finding
 * things wrong with a lap — there are always dozens — it is deciding which three are
 * worth a rider's attention. The rule is time cost first, and a finding that cannot
 * honestly be priced in seconds ranks below every finding that can, however
 * interesting it is.
 *
 * Nothing here invents a conversion to make a finding rank higher. Scatter in metres
 * does not become seconds without assuming how the rider would otherwise have ridden,
 * and that assumption would put a made-up number at the top of a ranking whose entire
 * purpose is to be ordered by truth.
 */
public object DebriefBuilder {

    /** Three. P5: three findings beat forty charts. */
    public const val MAX_FINDINGS: Int = 3

    /**
     * A corner has to cost at least this much before it is worth naming.
     *
     * The same figure `MicroSectors` uses, and for the same reason: below the
     * lap-to-lap accuracy target we cannot tell a slower corner from where the
     * interpolation happened to land, and sending a rider to work on a corner that
     * was never the problem is the failure the three-findings rule exists to prevent.
     */
    public const val MIN_REPORTABLE_LOSS_SECONDS: Double = 0.02

    /** Below this many metres of scatter, a brake point is a reference point. */
    public const val BRAKE_SCATTER_WORTH_SAYING_M: Double = 10.0

    public fun build(
        laps: LapSet,
        table: MetricTable,
        sectors: SectorTimes?,
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): Debrief {
        val card = card(laps, sectors, exposure)
        val candidates = buildList {
            addAll(timeLostAtCorners(table, exposure))
            asymmetry(table, exposure)?.let { add(it) }
            addAll(brakePointScatter(table))
            lapTimeScatter(laps, exposure)?.let { add(it) }
        }

        // Priced findings first, by what they are worth. Unpriced after, in the order
        // FindingKind declares, which is a product decision and not an accident of
        // iteration. Then by corner, so the answer never moves between runs.
        val ranked = candidates.sortedWith(
            compareByDescending<Finding> { it.rankingSeconds }
                .thenBy { it.kind.ordinal }
                .thenBy { it.corners.firstOrNull() ?: Int.MAX_VALUE },
        )

        val showable = ranked.filter { it.isShowable }
        return Debrief(
            findings = showable.take(MAX_FINDINGS),
            withheld = ranked.filterNot { it.isShowable },
            card = card,
            note = if (showable.isEmpty() && ranked.isNotEmpty()) {
                "${ranked.size} findings were made and none may be shown: no metric has " +
                    "been checked against a reference at a track yet"
            } else {
                ""
            },
        )
    }

    // ---- Layer 2 ----------------------------------------------------------------

    private fun card(laps: LapSet, sectors: SectorTimes?, exposure: MetricExposure): SessionCard {
        val clean = laps.cleanLaps
        val best = clean.minByOrNull { it.durationSeconds }?.durationSeconds
        val theoretical = sectors?.theoreticalBestSeconds
        return SessionCard(
            totalLaps = laps.laps.size,
            cleanLaps = clean.size,
            bestLapSeconds = best,
            theoreticalBestSeconds = theoretical,
            gapSeconds = if (best != null && theoretical != null) best - theoretical else null,
            lapTimeSigma = MetricValidation.gate(
                MetricId.LAP_TIME_CONSISTENCY,
                CornerMetrics.sigmaOf(clean.map { it.durationSeconds }),
                exposure,
            ),
            laps = laps.laps.map {
                LapLine(
                    index = it.index,
                    seconds = it.durationSeconds,
                    // Only the boundaries decide this. A dropout in the middle of a lap
                    // leaves its time exact, so it no longer costs the lap its place in
                    // the comparison — it earns a sentence instead, below.
                    isClean = it.timeTrustworthy,
                    reason = when {
                        // Ordered worst first. A missed crossing outranks everything —
                        // the number is two laps added together. A bad boundary outranks
                        // a bad length, because a lap that looks short may only look
                        // short for that reason.
                        it.stoppedDuringLap ->
                            "you were stopped for %.0f s during this lap, so it is not a lap time"
                                .format(it.standstillSeconds)
                        it.containsMissedGate ->
                            "you passed the start/finish inside this lap and we did not " +
                                "see it, so this time covers more than one lap"
                        !it.boundaryObserved ->
                            "the start/finish crossing was placed across " +
                                "${it.boundarySpanIntervals} fix intervals, so this lap " +
                                "and the one beside it trade time — their total is still right"
                        it.validity != com.trackdaybuddy.core.lap.LapValidity.CLEAN ->
                            it.validity.riderFacing
                        else -> ""
                    },
                    // Said about a lap we are keeping, so it goes in `note` and not in
                    // `reason`: the lap time is exact and the rider should still know
                    // that part of the lap is missing from everything measured inside it.
                    note = if (it.interiorGapSeconds > 0.0) {
                        "GPS dropped out for %.0f s mid-lap. The lap time is unaffected, but "
                            .format(it.interiorGapSeconds) +
                            "sector times and brake points within this lap are incomplete."
                    } else {
                        ""
                    },
                )
            },
            topSpeedMps = null,
        )
    }

    // ---- Layer 1 generators -----------------------------------------------------

    /**
     * Where the rider is slower through a corner than they have already been.
     *
     * Against their own best pass at that corner, never a prescribed ideal (P5). A
     * target the rider has already hit once is both reachable and theirs.
     */
    private fun timeLostAtCorners(table: MetricTable, exposure: MetricExposure): List<Finding> =
        table.corners.mapIndexedNotNull { ordinal, corner ->
            val passes = table.rows.filter { it.cornerIndex == corner.cornerIndex }
            val times = passes.mapNotNull { it.raw.throughSeconds }
            if (times.size < 2) return@mapIndexedNotNull null

            val bestThrough = times.min()
            val lost = times.average() - bestThrough
            if (lost < MIN_REPORTABLE_LOSS_SECONDS) return@mapIndexedNotNull null

            val brakeSpread = passes.mapNotNull { it.raw.brakeBeforeTurnInM }
            val why = brakeReason(brakeSpread)

            Finding(
                kind = FindingKind.TIME_LOST_AT_A_CORNER,
                corners = listOf(ordinal + 1),
                // The raw measurement, deliberately ungated: this is the ranking key,
                // not something shown. Gating it would collapse every priced finding
                // to zero while nothing is validated, and then the order would lurch
                // the day one fixture lands — for reasons nothing to do with the ride.
                // `isShowable` is the single gate, and it is on `backing`.
                timeCostSeconds = Metric.known(lost, uncertaintyOfMean(times)),
                headline = "Turn ${ordinal + 1} costs you %.2f s a lap.%s".format(lost, why),
                detail = "Best through it %.2f s, average %.2f s, over %d laps.".format(
                    bestThrough, times.average(), times.size,
                ),
                backedBy = MetricId.SECTOR_TIME,
                backing = MetricValidation.gate(
                    MetricId.SECTOR_TIME,
                    Metric.known(lost, uncertaintyOfMean(times)),
                    exposure,
                ),
            )
        }

    /** The one sentence of cause we can honestly attach to a slow corner. */
    private fun brakeReason(brakePoints: List<Double>): String {
        if (brakePoints.size < 2) return ""
        val spread = brakePoints.max() - brakePoints.min()
        if (spread < BRAKE_SCATTER_WORTH_SAYING_M) return ""
        return " Your brake point here moves by ${spread.roundToInt()} m lap to lap."
    }

    /**
     * Group B's headline. Shy on one side, and almost nobody knows they are.
     *
     * Not priced: the time an asymmetry costs depends on how much of the lap is spent
     * turning each way and on what the rider would do instead, neither of which is
     * measured here.
     */
    private fun asymmetry(table: MetricTable, exposure: MetricExposure): Finding? {
        val raw = CornerMetrics.asymmetryOf(table.corners, table.rows.size)
        val known = raw as? Metric.Known ?: return null
        if (!CornerMetrics.isMeaningful(known)) return null

        val slowerSide = if (known.value > 0) "right" else "left"
        val named = table.corners
            .mapIndexed { ordinal, corner -> ordinal + 1 to corner }
            .filter { (_, corner) -> corner.isLeft == (slowerSide == "left") }
            .sortedBy { (_, corner) -> normalised(corner) ?: Double.MAX_VALUE }
            .take(2)
            .map { it.first }

        val kph = abs(known.value) * 3.6
        return Finding(
            kind = FindingKind.LEFT_RIGHT_ASYMMETRY,
            corners = named,
            timeCostSeconds = Metric.suppressed(
                SuppressionReason.NOT_YET_IMPLEMENTED,
                "what an asymmetry costs depends on what the rider would do instead",
            ),
            headline = "You carry %.1f km/h less through your %s-handers.%s".format(
                kph,
                slowerSide,
                if (named.isEmpty()) "" else " Turns ${named.joinToString(" and ")}.",
            ),
            detail = (
                "Normalised for corner radius, so this is you and not the track. " +
                    "±%.1f km/h."
                ).format(known.uncertainty * 3.6),
            backedBy = MetricId.LEFT_RIGHT_ASYMMETRY,
            backing = MetricValidation.gate(MetricId.LEFT_RIGHT_ASYMMETRY, known, exposure),
        )
    }

    private fun normalised(corner: CornerSummary): Double? {
        val speed = corner.meanMinSpeedMps ?: return null
        if (!corner.radiusM.isFinite() || corner.radiusM <= 0) return null
        return speed / sqrt(corner.radiusM)
    }

    /**
     * No reference point yet — the most actionable thing you can tell a beginner.
     *
     * Not priced, for the same reason as the asymmetry: the cost of braking 20 m early
     * depends on what they would have done with the 20 m.
     */
    private fun brakePointScatter(table: MetricTable): List<Finding> =
        table.corners.mapIndexedNotNull { ordinal, corner ->
            val raw = CornerMetrics.sigmaOf(
                table.rows
                    .filter { it.cornerIndex == corner.cornerIndex }
                    .mapNotNull { it.raw.brakeBeforeTurnInM },
            )
            val known = raw as? Metric.Known ?: return@mapIndexedNotNull null
            if (known.value < BRAKE_SCATTER_WORTH_SAYING_M) return@mapIndexedNotNull null

            Finding(
                kind = FindingKind.BRAKE_POINT_SCATTER,
                corners = listOf(ordinal + 1),
                timeCostSeconds = Metric.suppressed(
                    SuppressionReason.NOT_YET_IMPLEMENTED,
                    "scatter in metres does not convert to seconds without assuming " +
                        "how the rider would otherwise have ridden",
                ),
                headline = "Your brake point into Turn ${ordinal + 1} varies by " +
                    "${known.value.roundToInt()} m lap to lap.",
                detail = (
                    "One standard deviation over ${corner.passes} laps, " +
                        "±%.0f m on the figure itself."
                    ).format(known.uncertainty),
                backedBy = MetricId.BRAKE_POINT_CONSISTENCY,
                backing = corner.brakePointConsistency,
            )
        }

    /**
     * Repeatability, which for a developing rider is the skill.
     *
     * Priced, and honestly: the difference between the average lap and the best one is
     * exactly the time a rider gets back by doing every lap the way they already did
     * their best one.
     */
    private fun lapTimeScatter(laps: LapSet, exposure: MetricExposure): Finding? {
        val clean = laps.cleanLaps.map { it.durationSeconds }
        val sigma = CornerMetrics.sigmaOf(clean) as? Metric.Known ?: return null
        val best = clean.min()
        val cost = clean.average() - best
        if (cost < MIN_REPORTABLE_LOSS_SECONDS) return null

        return Finding(
            kind = FindingKind.LAP_TIME_SCATTER,
            corners = emptyList(),
            timeCostSeconds = Metric.known(cost, sigma.value / sqrt(clean.size.toDouble())),
            // Parenthesised deliberately: `.format` binds tighter than `+`, so on a
            // concatenation it formats only the last literal and the placeholders in
            // the earlier ones reach the rider as "%.2f".
            headline = (
                "Your laps vary by %.2f s. Riding every lap like your best one " +
                    "is worth %.2f s before anything else changes."
                ).format(sigma.value, cost),
            detail = "Best %.2f s, average %.2f s, over %d clean laps.".format(
                best, clean.average(), clean.size,
            ),
            backedBy = MetricId.LAP_TIME_CONSISTENCY,
            backing = MetricValidation.gate(MetricId.LAP_TIME_CONSISTENCY, sigma, exposure),
        )
    }

    /** Standard error of a mean: σ / sqrt(n). */
    private fun uncertaintyOfMean(values: List<Double>): Double {
        if (values.size < 2) return 0.0
        val mean = values.average()
        val variance = values.sumOf { (it - mean) * (it - mean) } / (values.size - 1)
        return sqrt(variance / values.size)
    }
}
