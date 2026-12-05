package com.trackdaybuddy.replay

import com.trackdaybuddy.core.corner.CornerPass
import com.trackdaybuddy.core.metric.CornerRow
import com.trackdaybuddy.core.metric.CornerSummary
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.SuppressionReason
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What `tdb corners` prints.
 *
 * The report exists to let the corner maths be developed against real sessions while
 * every metric it produces is suppressed. That is a dangerous shape — raw numbers on
 * screen that are not allowed to be believed — so what is pinned here is the banner
 * that says so, and the two findings a careless layout would hide.
 */
class CornersReportTest {

    @Test
    fun `the report says loudly that nothing in it is validated`() {
        val out = Corners.render(table(), "Aruani", "session.tdblog", 7)

        assertTrue(out.contains("NOTHING BELOW IS VALIDATED"), out)
        assertTrue(out.contains("0008"), "the reason is not linked:\n$out")
    }

    @Test
    fun `with the exposure open the banner changes its wording and not its claim`() {
        val strict = Corners.render(table(), "Aruani", "session.tdblog", 7)
        val open = Corners.render(table(), "Aruani", "session.tdblog", 7, MetricExposure.SHOW_UNVALIDATED)

        assertTrue(strict.contains("every one of"), strict)
        assertFalse(open.contains("every one of"), "the open banner still says they are suppressed:\n$open")
        assertTrue(open.contains("NOTHING BELOW IS VALIDATED"), open)
        assertTrue(open.contains("Showing a figure is not checking it"), open)
        assertTrue(open.contains("0 of"), "the validated count went missing:\n$open")
    }

    @Test
    fun `braking after turn-in is reported as that, not as a negative distance`() {
        // "-43 m before turn-in" is a puzzle. "43 m AFTER turn-in" is a finding, and
        // for a beginner it is one of the more useful ones a debrief can make.
        val out = Corners.render(
            table(brakeBeforeTurnIn = -43.0), "Aruani", "session.tdblog", 7,
        )

        assertTrue(out.contains("AFTER turn-in"), out)
        assertFalse(out.contains("-43"), "a negative 'before' reached the report:\n$out")
    }

    @Test
    fun `braking before turn-in reads the ordinary way round`() {
        val out = Corners.render(table(brakeBeforeTurnIn = 58.0), "Aruani", "session.tdblog", 7)

        assertTrue(out.contains("58 m before turn-in"), out)
        assertFalse(out.contains("AFTER"), out)
    }

    @Test
    fun `a corner nobody completed is listed, not quietly dropped`() {
        // A corner missing from the list reads as a track with fewer corners.
        val out = Corners.render(tableWithAnUnriddenCorner(), "Aruani", "session.tdblog", 7)

        assertTrue(out.contains("no passes"), out)
        assertTrue(Regex("""\n\s+2\s""").containsMatchIn(out), "corner 2 is missing:\n$out")
    }

    @Test
    fun `corners are numbered the way a rider counts them`() {
        // Segment indices count the straights in between, so the corners of a track
        // are segments 1, 3, 5. A rider calls those corners 1, 2, 3.
        val out = Corners.render(tableWithAnUnriddenCorner(), "Aruani", "session.tdblog", 7)

        assertFalse(out.contains(" 11  "), "a segment index leaked into the report:\n$out")
    }

    @Test
    fun `a session with no corners measured says so rather than printing an empty table`() {
        val empty = MetricTable(
            rows = emptyList(),
            corners = emptyList(),
            leftRightAsymmetry = Metric.suppressed(SuppressionReason.CORNER_NOT_SEGMENTED),
            note = "no clean laps on this track",
        )
        val out = Corners.render(empty, "Aruani", "session.tdblog", 0)

        assertTrue(out.contains("NO CORNERS MEASURED"), out)
        assertTrue(out.contains("no clean laps"), out)
    }

    private fun pass(cornerIndex: Int, lapIndex: Int, brakeBeforeTurnIn: Double) = CornerPass(
        lapIndex = lapIndex,
        cornerIndex = cornerIndex,
        turnInSM = 100.0,
        exitSM = 160.0,
        brakePointSM = 100.0 - brakeBeforeTurnIn,
        entrySpeedMps = 30.0,
        minSpeedSM = 130.0,
        minSpeedMps = 12.0,
        exitSpeedMps = 20.0,
        brakeSeconds = 3.0,
        throughSeconds = 4.0,
        speedAccuracyMps = 0.3,
        fixSpacingM = 28.0,
    )

    private fun table(brakeBeforeTurnIn: Double = 58.0): MetricTable {
        val rows = (0 until 6).map { lap ->
            CornerRow(
                cornerIndex = 1,
                lapIndex = lap,
                isLeft = true,
                radiusM = 21.0,
                minSpeed = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                exitSpeed = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                brakePoint = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                brakeDistance = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                meanDeceleration = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                raw = pass(1, lap, brakeBeforeTurnIn),
            )
        }
        return MetricTable(
            rows = rows,
            corners = listOf(summary(1)),
            leftRightAsymmetry = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
            note = "",
        )
    }

    private fun tableWithAnUnriddenCorner(): MetricTable {
        val base = table()
        return base.copy(corners = listOf(summary(1), summary(11)))
    }

    private fun summary(cornerIndex: Int) = CornerSummary(
        cornerIndex = cornerIndex,
        isLeft = true,
        radiusM = 21.0,
        passes = 6,
        minSpeedConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
        brakePointConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
        meanMinSpeedMps = 12.0,
    )
}
