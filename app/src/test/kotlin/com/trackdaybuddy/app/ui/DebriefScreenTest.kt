package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.debrief.Finding
import com.trackdaybuddy.core.debrief.FindingKind
import com.trackdaybuddy.core.debrief.LapLine
import com.trackdaybuddy.core.debrief.SessionCard
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.metric.CornerSummary
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricId
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the debrief screen decides to show.
 *
 * These are product decisions, not layout: which three things, what is said when there
 * are none, and how a metric nobody has validated appears. They are tested here, on the
 * JVM, because the alternative is finding out on a phone in a paddock.
 */
class DebriefScreenTest {

    @Test
    fun `the three things keep the ranking they arrived in`() {
        val screen = screen(findings = listOf(finding("Turn 5", 0.4), finding("Turn 2", 0.1)))

        assertEquals(
            listOf("Turn 5", "Turn 2"),
            screen.things.map { it.headline.substringBefore(" costs") },
        )
    }

    @Test
    fun `each thing carries its backing detail`() {
        // Layer 1 is one sentence; Layer 2's detail sits under it for the rider who
        // wants to know why. Dropping it makes the headline unfalsifiable.
        val screen = screen(findings = listOf(finding("Turn 5", 0.4)))
        assertTrue(screen.things.single().detail.isNotBlank())
    }

    @Test
    fun `an empty page says why it is empty, and never just goes blank`() {
        val screen = screen(findings = emptyList(), withheld = listOf(finding("Turn 5", 0.4)))

        assertTrue(screen.things.isEmpty())
        assertTrue(screen.nothingToShow.isNotBlank(), "a blank page with no explanation")
        assertTrue(
            screen.nothingToShow.contains("none may be shown"),
            screen.nothingToShow,
        )
    }

    @Test
    fun `nothing withheld and nothing found reads as a good session, not a broken one`() {
        // Six near-identical laps. "Nothing stands out" and "we are not allowed to
        // tell you" must never render the same way.
        val screen = screen(findings = emptyList(), withheld = emptyList())

        assertTrue(screen.nothingToShow.contains("Nothing stands out"), screen.nothingToShow)
    }

    @Test
    fun `a session too short to compare says that, rather than that nothing stands out`() {
        val screen = screen(
            findings = emptyList(),
            withheld = emptyList(),
            card = card(total = 1, clean = 1),
        )

        assertTrue(screen.nothingToShow.contains("Two clean laps"), screen.nothingToShow)
    }

    @Test
    fun `the session card is shown whether or not there are findings`() {
        val labels = screen(findings = emptyList()).card.map { it.label }

        assertTrue(labels.contains("laps"))
        assertTrue(labels.contains("best"))
        assertTrue(labels.contains("consistency"))
    }

    @Test
    fun `laps are numbered from one, whatever the detector counted from`() {
        val screen = screen()
        assertEquals(listOf(1, 2, 3), screen.laps.map { it.number })
    }

    @Test
    fun `an excluded lap is marked and carries its reason`() {
        val odd = screen().laps.single { !it.isClean }
        assertFalse(odd.note.isBlank(), "an excluded lap has to say why")
    }

    @Test
    fun `a suppressed metric is a dash, not its sentence repeated down the page`() {
        // Every corner metric is currently suppressed for the same reason. Printing it
        // thirty-six times buries the two things that are known; the footnote carries
        // the reason once.
        val corner = screen().corners.single()

        assertEquals(DebriefScreen.UNKNOWN, corner.minSpeed)
        assertEquals(DebriefScreen.UNKNOWN, corner.exitSpeed)
        assertEquals(DebriefScreen.UNKNOWN, corner.brakePoint)
        assertFalse(
            corner.minSpeed.contains("reference"),
            "the suppression sentence leaked into a cell",
        )
    }

    @Test
    fun `a corner still says what the track knows about it`() {
        // Geometry comes from the track and is never suppressed. A Layer 3 of nothing
        // but dashes would be worthless; this is what makes it worth opening.
        val corner = screen().corners.single()

        assertTrue(corner.geometry.contains("left"), corner.geometry)
        assertTrue(corner.geometry.contains("25 m"), corner.geometry)
        assertTrue(corner.geometry.contains("6 laps"), corner.geometry)
    }

    @Test
    fun `corners are numbered the way a rider counts them`() {
        // Segment indices count the straights in between, so the corners of a track
        // are segments 1, 3, 5. A rider calls those corners 1, 2, 3.
        assertEquals(listOf(1), screen().corners.map { it.number })
    }

    @Test
    fun `the limitations reach the page`() {
        val screen = screen(limitations = listOf("This track has no centreline"))
        assertEquals(listOf("This track has no centreline"), screen.limitations)
    }

    @Test
    fun `a track match that is implausibly far away warns on the page`() {
        val screen = screen(distanceKm = 280.0)

        assertTrue(screen.trackWarning.isNotBlank(), "no warning for a 280 km match")
        assertTrue(screen.trackWarning.contains("280"), screen.trackWarning)
    }

    @Test
    fun `a track match at the track warns about nothing`() {
        assertEquals("", screen().trackWarning)
    }

    @Test
    fun `times are formatted to hundredths, which is what the accuracy target supports`() {
        // Thousandths would claim an accuracy nothing in this pipeline has.
        for (lap in screen().laps) {
            assertTrue(Regex("""^\d+\.\d{2} s$""").matches(lap.time), "bad lap time: '${lap.time}'")
        }
    }

    @Test
    fun `numbers are formatted the same way whatever the machine's locale is`() {
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            assertTrue(screen().laps.first().time.contains("."), screen().laps.first().time)
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    // ---- fixtures ---------------------------------------------------------------------

    private fun screen(
        findings: List<Finding> = listOf(finding("Turn 5", 0.4)),
        withheld: List<Finding> = emptyList(),
        card: SessionCard = card(),
        limitations: List<String> = emptyList(),
        distanceKm: Double = 0.2,
    ): DebriefScreen.Ready = DebriefScreen.of(
        sessionName = "2026-10-30T09-15.tdblog",
        match = TrackMatch.Match(track(), distanceKm),
        result = DebriefPipeline.Result(
            laps = LapSet(emptyList(), emptyList(), 0.0, ""),
            frame = null,
            segmentation = null,
            trace = null,
            table = table(),
            sectors = null,
            debrief = Debrief(
                findings = findings,
                withheld = withheld,
                card = card,
                note = if (withheld.isNotEmpty()) {
                    "${withheld.size} findings were made and none may be shown: no metric " +
                        "has been checked against a reference at a track yet"
                } else {
                    ""
                },
            ),
            limitations = limitations,
        ),
    )

    private fun finding(corner: String, cost: Double) = Finding(
        kind = FindingKind.TIME_LOST_AT_A_CORNER,
        corners = listOf(5),
        timeCostSeconds = Metric.known(cost, 0.02),
        headline = "$corner costs you %.2f s a lap.".format(cost),
        detail = "Best through it 4.12 s, average 4.53 s, over 7 laps.",
        backedBy = MetricId.SECTOR_TIME,
        backing = Metric.known(cost, 0.02),
    )

    private fun card(total: Int = 3, clean: Int = 2) = SessionCard(
        totalLaps = total,
        cleanLaps = clean,
        bestLapSeconds = 62.40,
        theoreticalBestSeconds = 61.80,
        gapSeconds = 0.60,
        lapTimeSigma = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
        laps = listOf(
            LapLine(1, 62.40, true, ""),
            LapLine(2, 62.95, true, ""),
            LapLine(3, 70.10, false, "longer than your other laps"),
        ).take(maxOf(total, 1)),
        topSpeedMps = null,
    )

    private fun table() = MetricTable(
        rows = emptyList(),
        corners = listOf(
            CornerSummary(
                cornerIndex = 1,
                isLeft = true,
                radiusM = 25.0,
                passes = 6,
                minSpeedConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                brakePointConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
                meanMinSpeedMps = 12.0,
            ),
        ),
        leftRightAsymmetry = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
        note = "",
    )

    private fun track() = TrackDefinition(
        id = "aruani-grid",
        name = "Aruani Grid",
        source = TrackSource.LEARNED_FROM_RIDING,
        startFinish = TrackLine(
            name = "start/finish",
            centerLatDeg = 12.877388,
            centerLonDeg = 77.743318,
            bearingDeg = 271.0,
            widthM = 42.0,
            uniDirectional = true,
        ),
    )
}
