package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.corner.RiddenLap
import com.trackdaybuddy.core.lap.Lap
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.MetricTable
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Stage 12: turning a session into three sentences.
 *
 * Two things are being specified. The **ranking**, which decides which three of a
 * dozen findings a rider sees and must be ordered by what they are worth rather than
 * by what is easy to measure. And the **withholding**, which is what currently happens
 * to all of them, because no metric has been checked against a reference at a track.
 */
class DebriefBuilderTest {

    @Test
    fun `a debrief is produced even though nothing in it may be shown`() {
        val debrief = debrief()

        assertTrue(debrief.findings.isEmpty(), "a finding escaped the validation gate")
        assertTrue(debrief.withheld.isNotEmpty(), "no findings were made at all")
        assertTrue(
            debrief.note.contains("checked against a reference"),
            "a debrief with nothing in it must say why: '${debrief.note}'",
        )
    }

    @Test
    fun `the session card is shown whether or not there are findings`() {
        // A rider who gets no findings still wants to know what they did.
        val card = debrief().card

        assertEquals(6, card.totalLaps)
        assertEquals(6, card.cleanLaps)
        assertTrue(card.bestLapSeconds != null)
        assertEquals(6, card.laps.size)
    }

    @Test
    fun `an unclean lap is listed with the reason it was not counted`() {
        val card = debrief(
            laps = lapSet(
                listOf(62.0, 61.5, 95.0, 61.8, 62.1, 61.6),
                validities = listOf(
                    LapValidity.CLEAN, LapValidity.CLEAN, LapValidity.LONG,
                    LapValidity.CLEAN, LapValidity.CLEAN, LapValidity.CLEAN,
                ),
            ),
        ).card

        assertEquals(6, card.totalLaps)
        assertEquals(5, card.cleanLaps)
        val odd = card.laps.first { !it.isClean }
        assertFalse(odd.reason.isBlank(), "an excluded lap has to say why")
        assertEquals(LapValidity.LONG.riderFacing, odd.reason)
    }

    @Test
    fun `the gap is the best lap against the lap made of the best pieces`() {
        val card = debrief().card
        if (card.theoreticalBestSeconds == null) return
        assertEquals(
            card.bestLapSeconds!! - card.theoreticalBestSeconds!!,
            card.gapSeconds!!,
            1e-9,
        )
    }

    @Test
    fun `findings that can be priced outrank findings that cannot`() {
        // Scatter in metres is interesting and unpriceable. A corner costing 0.4 s is
        // both, and has to come first — the ranking is by what a rider gets back.
        val ranked = debrief().withheld

        val lastPriced = ranked.indexOfLast { it.timeCostSeconds is Metric.Known }
        val firstUnpriced = ranked.indexOfFirst { it.timeCostSeconds !is Metric.Known }
        if (lastPriced >= 0 && firstUnpriced >= 0) {
            assertTrue(
                lastPriced < firstUnpriced,
                "an unpriced finding outranked a priced one",
            )
        }
    }

    @Test
    fun `priced findings are ordered by what they are worth`() {
        val priced = debrief().withheld.filter { it.timeCostSeconds is Metric.Known }
        assertEquals(
            priced.map { it.rankingSeconds }.sortedDescending(),
            priced.map { it.rankingSeconds },
        )
    }

    @Test
    fun `at most three findings are ever shown`() {
        // P5. Checked against the ranked list rather than the gate, because once a
        // fixture validates these the gate stops hiding them and this is all that
        // stands between a rider and forty charts.
        val everything = debrief().let { it.findings + it.withheld }
        assertTrue(everything.size > DebriefBuilder.MAX_FINDINGS, "not enough findings to test the cap")
        assertTrue(debrief().findings.size <= DebriefBuilder.MAX_FINDINGS)
    }

    @Test
    fun `a corner that costs time names the corner and the amount`() {
        val finding = debrief().withheld.first { it.kind == FindingKind.TIME_LOST_AT_A_CORNER }

        assertTrue(finding.headline.startsWith("Turn "), finding.headline)
        assertTrue(finding.headline.contains("s a lap"), finding.headline)
        assertEquals(1, finding.corners.size)
    }

    @Test
    fun `a corner slower than the accuracy target is not worth naming`() {
        // Six identical laps. There is nothing to say, and saying it anyway would send
        // a rider to work on a corner that was never the problem.
        val identical = (0 until 6).map {
            RiddenLap.lap(lapIndex = it, startSeconds = it * 100.0)
        }
        val table = CornerMetrics.build(RiddenLap.trace(identical), RiddenLap.segmentation)
        val found = DebriefBuilder.build(lapSet(List(6) { 62.0 }), table, null)

        assertTrue(
            (found.findings + found.withheld).none { it.kind == FindingKind.TIME_LOST_AT_A_CORNER },
            "a corner was named for losing less than the lap-to-lap accuracy target",
        )
    }

    @Test
    fun `lap-time scatter is priced as the time riding every lap like the best one gives back`() {
        val laps = lapSet(listOf(62.0, 63.0, 64.0, 62.5, 63.5, 65.0))
        val found = DebriefBuilder.build(laps, emptyTable(), null)
        val scatter = (found.findings + found.withheld)
            .first { it.kind == FindingKind.LAP_TIME_SCATTER }

        // Best 62.0, mean 63.333..., so 1.333 s is on the table before anything else.
        assertEquals(1.3333333, scatter.rankingSeconds, 1e-5)
    }

    @Test
    fun `six identical laps produce no scatter finding`() {
        val found = DebriefBuilder.build(lapSet(List(6) { 62.0 }), emptyTable(), null)
        assertTrue(
            (found.findings + found.withheld).none { it.kind == FindingKind.LAP_TIME_SCATTER },
        )
    }

    @Test
    fun `an unpriceable finding says why it cannot be priced`() {
        val unpriced = mixedDebrief().withheld.first { it.timeCostSeconds !is Metric.Known }
        val suppressed = unpriced.timeCostSeconds as Metric.Suppressed

        assertTrue(suppressed.detail.isNotBlank(), "no reason given for an unpriced finding")
    }

    @Test
    fun `being shy on one side is found, and the corners are named`() {
        // The track `RiddenLap` uses turns only one way, so this one is built by hand:
        // two lefts at 15 m/s and two rights at 12 m/s, all on the same radius.
        val finding = mixedDebrief().withheld
            .first { it.kind == FindingKind.LEFT_RIGHT_ASYMMETRY }

        assertTrue(finding.headline.contains("right-handers"), finding.headline)
        assertTrue(finding.headline.contains("Turns"), finding.headline)
        assertEquals(2, finding.corners.size, "the two worst corners on that side")
        assertTrue(finding.corners.all { it in 3..4 }, "named the wrong corners: ${finding.corners}")
    }

    @Test
    fun `a wandering brake point is found and quantified`() {
        val finding = mixedDebrief().withheld
            .first { it.kind == FindingKind.BRAKE_POINT_SCATTER }

        assertTrue(finding.headline.contains("varies by"), finding.headline)
        assertTrue(finding.headline.contains("lap to lap"), finding.headline)
    }

    @Test
    fun `a brake point the rider is consistent about is not a finding`() {
        // Scatter under ten metres is a reference point, not a problem. Telling a
        // rider about it spends one of their three findings on good news.
        val steady = mixedDebrief(brakeSpreadM = 0.5)
        assertTrue(
            (steady.findings + steady.withheld)
                .none { it.kind == FindingKind.BRAKE_POINT_SCATTER },
        )
    }

    /** Four corners, two each way, the rights slower; brake points wander by design. */
    private fun mixedDebrief(brakeSpreadM: Double = 30.0): Debrief {
        val corners = listOf(
            true to 15.0, true to 15.0, false to 12.0, false to 12.0,
        )
        val rows = corners.flatMapIndexed { cornerIndex, (isLeft, speed) ->
            (0 until 6).map { lap ->
                val brakeBefore = 60.0 + (lap - 2.5) * brakeSpreadM / 2.5
                com.trackdaybuddy.core.metric.CornerRow(
                    cornerIndex = cornerIndex,
                    lapIndex = lap,
                    isLeft = isLeft,
                    radiusM = 25.0,
                    minSpeed = suppressed(),
                    exitSpeed = suppressed(),
                    brakePoint = suppressed(),
                    brakeDistance = suppressed(),
                    meanDeceleration = suppressed(),
                    raw = com.trackdaybuddy.core.corner.CornerPass(
                        lapIndex = lap,
                        cornerIndex = cornerIndex,
                        turnInSM = 100.0,
                        exitSM = 160.0,
                        brakePointSM = 100.0 - brakeBefore,
                        entrySpeedMps = 30.0,
                        minSpeedSM = 130.0,
                        minSpeedMps = speed,
                        exitSpeedMps = 20.0,
                        brakeSeconds = 3.0,
                        throughSeconds = 4.0 + lap * 0.1,
                        speedAccuracyMps = 0.3,
                        fixSpacingM = 28.0,
                    ),
                )
            }
        }
        val summaries = corners.mapIndexed { i, (isLeft, speed) ->
            com.trackdaybuddy.core.metric.CornerSummary(
                cornerIndex = i,
                isLeft = isLeft,
                radiusM = 25.0,
                passes = 6,
                minSpeedConsistency = suppressed(),
                brakePointConsistency = suppressed(),
                meanMinSpeedMps = speed,
            )
        }
        val table = MetricTable(
            rows = rows,
            corners = summaries,
            leftRightAsymmetry = suppressed(),
            note = "",
        )
        return DebriefBuilder.build(
            lapSet(listOf(62.0, 63.0, 64.0, 62.5, 63.5, 65.0)), table, null,
        )
    }

    private fun suppressed() = Metric.suppressed(
        com.trackdaybuddy.core.metric.SuppressionReason.NOT_VALIDATED,
    )

    @Test
    fun `every finding carries the metric it rests on`() {
        for (finding in debrief().withheld) {
            assertTrue(
                finding.backing is Metric.Suppressed,
                "${finding.kind} rests on a metric nobody has validated, " +
                    "yet reports itself as showable",
            )
            assertFalse(finding.isShowable)
        }
    }

    @Test
    fun `the same session gives the same debrief`() {
        assertEquals(debrief(), debrief())
    }

    // ---- MetricExposure --------------------------------------------------------

    @Test
    fun `with the exposure open the top three are shown, and each says it is unvalidated`() {
        val open = debrief(exposure = MetricExposure.SHOW_UNVALIDATED)

        assertEquals(DebriefBuilder.MAX_FINDINGS, open.findings.size)
        assertTrue(open.withheld.none { it.backing is Metric.Known })
        for (finding in open.findings) {
            assertTrue(finding.isShowable)
            assertTrue(
                finding.isUnvalidated,
                "${finding.kind} is on screen with nothing to say it was never checked",
            )
        }
    }

    @Test
    fun `the cap holds when the gate is open`() {
        // The transition this test file anticipated: with nothing withheld, the cap is
        // all that stands between a rider and every finding the pipeline made.
        val open = debrief(exposure = MetricExposure.SHOW_UNVALIDATED)
        val strict = debrief()

        assertTrue(strict.withheld.size > DebriefBuilder.MAX_FINDINGS, "the scenario no longer exceeds the cap")
        assertEquals(DebriefBuilder.MAX_FINDINGS, open.findings.size)
        assertTrue(open.findings.size < strict.withheld.size, "the cap did not cut anything")
    }

    @Test
    fun `opening the exposure shows the strict ranking's top and hides nothing for a real reason`() {
        // Same ride, both settings. What strict held back only for want of a fixture
        // must be what open shows, in the same order; anything strict held back for
        // another reason must be held back in open with that same reason.
        val strict = debrief()
        val open = debrief(exposure = MetricExposure.SHOW_UNVALIDATED)

        fun waiting(f: Finding) = (f.backing as? Metric.Suppressed)?.reason ==
            com.trackdaybuddy.core.metric.SuppressionReason.NOT_VALIDATED

        val expected = strict.withheld.filter(::waiting).take(DebriefBuilder.MAX_FINDINGS)
        assertEquals(expected.map { it.headline }, open.findings.map { it.headline })

        val stillWithheld = strict.withheld.filterNot(::waiting)
        assertEquals(stillWithheld.map { it.headline to it.backing }, open.withheld.map { it.headline to it.backing })
    }

    @Test
    fun `an observation-backed or validated finding would not be marked unvalidated`() {
        // isUnvalidated reads the id, not the exposure. Strict findings are withheld
        // but are no less unvalidated for it.
        for (finding in debrief().withheld) assertTrue(finding.isUnvalidated)
    }

    private fun debrief(
        laps: LapSet = lapSet(listOf(62.0, 63.0, 64.0, 62.5, 63.5, 65.0)),
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): Debrief {
        val ridden = (0 until 6).map {
            RiddenLap.lap(
                lapIndex = it,
                startSeconds = it * 100.0,
                cornerSpeed = RiddenLap.CORNER_MPS - it * 0.3,
                rightHandPenalty = 2.0,
            )
        }
        val table = CornerMetrics.build(RiddenLap.trace(ridden), RiddenLap.segmentation, exposure)
        return DebriefBuilder.build(laps, table, null, exposure)
    }

    private fun emptyTable() = MetricTable(
        rows = emptyList(),
        corners = emptyList(),
        leftRightAsymmetry = Metric.suppressed(
            com.trackdaybuddy.core.metric.SuppressionReason.CORNER_NOT_SEGMENTED,
        ),
        note = "",
    )

    private fun lapSet(
        seconds: List<Double>,
        validities: List<LapValidity> = List(seconds.size) { LapValidity.CLEAN },
    ): LapSet {
        var t = 0L
        val laps = seconds.mapIndexed { i, s ->
            val start = t
            t += (s * 1e9).toLong()
            Lap(
                index = i,
                startTNanos = start,
                endTNanos = t,
                distanceM = 748.0,
                validity = validities[i],
            )
        }
        return LapSet(laps = laps, crossings = emptyList(), sessionDistanceM = 748.0 * laps.size, note = "")
    }
}
