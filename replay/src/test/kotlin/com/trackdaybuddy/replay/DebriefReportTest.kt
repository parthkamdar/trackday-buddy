package com.trackdaybuddy.replay

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.Finding
import com.trackdaybuddy.core.debrief.FindingKind
import com.trackdaybuddy.core.debrief.LapLine
import com.trackdaybuddy.core.debrief.SessionCard
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricId
import com.trackdaybuddy.core.metric.SuppressionReason
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What `tdb debrief` prints.
 *
 * The report is the one place a rider meets the whole pipeline, so the things pinned
 * here are the ones that would quietly mislead: a format placeholder reaching the
 * page, a session that looks like it had nothing wrong with it when in fact nothing
 * was allowed to be shown, and laps numbered from whatever the detector counted.
 */
class DebriefReportTest {

    @Test
    fun `no format placeholder ever reaches the page`() {
        // A concatenated format string formats only its last literal, so "%.2f" in an
        // earlier one goes out verbatim. It happened; this catches it coming back.
        val out = DebriefReport.render(withFindings(), "Aruani", "session.tdblog")

        assertFalse(out.contains("%."), "an unformatted placeholder reached the report:\n$out")
        assertFalse(out.contains("%s"), "an unformatted placeholder reached the report:\n$out")
        assertFalse(out.contains("%d"), "an unformatted placeholder reached the report:\n$out")
    }

    @Test
    fun `the three things are numbered and carry their detail`() {
        val out = DebriefReport.render(withFindings(), "Aruani", "session.tdblog")

        assertTrue(out.contains("THREE THINGS"), out)
        assertTrue(out.contains("1. Turn 5 costs you"), out)
        assertTrue(out.contains("Best through it"), "Layer 2 detail is missing:\n$out")
    }

    @Test
    fun `a finding shown without validation says so on its own line`() {
        // Printed from the finding's id, not from a flag the caller remembered to set.
        val out = DebriefReport.render(withFindings(), "Aruani", "session.tdblog")

        val line = out.lines().first { it.contains("1. Turn 5 costs you") }
        assertTrue(line.contains("[not validated]"), "an unchecked finding reads as a checked one:\n$out")
    }

    @Test
    fun `an empty debrief says why it is empty`() {
        // Otherwise a session where nothing may be shown looks exactly like a session
        // with nothing wrong in it, which is the most misleading page this tool could
        // produce.
        val out = DebriefReport.render(allWithheld(), "Aruani", "session.tdblog")

        assertTrue(out.contains("nothing to show"), out)
        assertTrue(out.contains("none may be shown"), out)
    }

    @Test
    fun `withheld findings are listed with the reason each is waiting on`() {
        val out = DebriefReport.render(allWithheld(), "Aruani", "session.tdblog")

        assertTrue(out.contains("WITHHELD (1)"), out)
        assertTrue(out.contains(SuppressionReason.NOT_VALIDATED.riderFacing), out)
    }

    @Test
    fun `laps are numbered from one, whatever the detector counted from`() {
        // LapDetector numbers a lap by the crossing that opened it, so its first
        // complete lap is index 1. A rider's first lap is lap 1.
        val out = DebriefReport.render(allWithheld(), "Aruani", "session.tdblog")

        assertTrue(Regex("""lap\s+1\s""").containsMatchIn(out), "no lap 1 in:\n$out")
    }

    @Test
    fun `the session card is printed even when there are no findings`() {
        val out = DebriefReport.render(allWithheld(), "Aruani", "session.tdblog")

        assertTrue(out.contains("SESSION"), out)
        assertTrue(out.contains("best"), out)
        assertTrue(out.contains("laps clean"), out)
    }

    @Test
    fun `a suppressed consistency reads as a sentence, not as a blank`() {
        val out = DebriefReport.render(allWithheld(), "Aruani", "session.tdblog")
        assertTrue(
            out.contains("consistency") &&
                out.contains(SuppressionReason.NOT_VALIDATED.riderFacing),
            out,
        )
    }

    private fun finding(showable: Boolean) = Finding(
        kind = FindingKind.TIME_LOST_AT_A_CORNER,
        corners = listOf(5),
        timeCostSeconds = Metric.known(0.41, 0.03),
        headline = "Turn 5 costs you 0.41 s a lap. Your brake point here moves by 18 m lap to lap.",
        detail = "Best through it 4.12 s, average 4.53 s, over 7 laps.",
        backedBy = MetricId.SECTOR_TIME,
        backing = if (showable) {
            Metric.known(0.41, 0.03)
        } else {
            Metric.suppressed(SuppressionReason.NOT_VALIDATED, "sector time is not validated")
        },
    )

    private fun card() = SessionCard(
        totalLaps = 3,
        cleanLaps = 3,
        bestLapSeconds = 62.40,
        theoreticalBestSeconds = 61.80,
        gapSeconds = 0.60,
        lapTimeSigma = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
        laps = listOf(
            LapLine(1, 62.40, true, ""),
            LapLine(2, 62.95, true, ""),
            LapLine(3, 70.10, false, "longer than your other laps"),
        ),
        topSpeedMps = null,
    )

    private fun withFindings() = Debrief(
        findings = listOf(finding(showable = true)),
        withheld = emptyList(),
        card = card(),
        note = "",
    )

    private fun allWithheld() = Debrief(
        findings = emptyList(),
        withheld = listOf(finding(showable = false)),
        card = card(),
        note = "1 finding was made and none may be shown: no metric has been checked " +
            "against a reference at a track yet",
    )
}
