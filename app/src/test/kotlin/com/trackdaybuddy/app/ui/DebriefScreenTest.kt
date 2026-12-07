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
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.FixGap
import com.trackdaybuddy.core.session.IngestReport
import com.trackdaybuddy.core.session.Session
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
    fun `no format placeholder ever reaches this screen`() {
        // A concatenated format string formats only its last literal, so "%.0f" in an
        // earlier one goes out verbatim. It has now happened three times — in the CLI
        // debrief, in the lap-scatter headline, and here. Every screen gets this test.
        for (screen in listOf(
            screen(),
            screen(laps = 0, distanceKm = 16.4),
            screen(laps = 0, distanceKm = 0.2),
            screen(fixes = 0),
            screen(dropouts = 5),
        )) {
            val everything = listOf(
                screen.capture.headline, screen.capture.detail, screen.noTrackHere,
                screen.nothingToShow, screen.trackWarning,
            ) + screen.card.map { it.value } + screen.corners.map { it.geometry }

            for (text in everything) {
                assertFalse(text.contains("%."), "unformatted placeholder: '$text'")
                assertFalse(text.contains("%s"), "unformatted placeholder: '$text'")
                assertFalse(text.contains("%d"), "unformatted placeholder: '$text'")
            }
        }
    }

    // ---- did it record? ----------------------------------------------------------------

    @Test
    fun `a session that recorded says so, first, whatever else is true of it`() {
        // 2026-10-30: two commutes recorded 706k and 581k records with 416 and 419 GPS
        // fixes, and the screen opened on "0 of 0 laps clean" because the only bundled
        // track was 16 km away. Parth reported the app as broken and the capture as
        // lost. Neither was true. This is that bug.
        val screen = screen(laps = 0, distanceKm = 16.4)

        assertTrue(screen.capture.isGood, "a good capture reported itself as bad")
        assertTrue(screen.capture.headline.contains("419 GPS fixes"), screen.capture.headline)
        assertTrue(screen.capture.headline.contains("7m 00s"), screen.capture.headline)
    }

    @Test
    fun `a session with no fixes is the one case that reports a bad capture`() {
        val screen = screen(fixes = 0)

        assertFalse(screen.capture.isGood)
        assertTrue(screen.capture.headline.contains("No GPS fixes"), screen.capture.headline)
        assertTrue(screen.capture.detail.contains("open sky"), screen.capture.detail)
    }

    @Test
    fun `dropouts are reported without downgrading the verdict`() {
        // "It recorded, here is what was imperfect" and "it did not record" are
        // different news and must not render alike.
        val screen = screen(dropouts = 5)

        assertTrue(screen.capture.isGood)
        assertTrue(screen.capture.detail.contains("5 GPS dropouts"), screen.capture.detail)
    }

    @Test
    fun `a clean capture says there were no dropouts rather than staying silent`() {
        assertTrue(screen().capture.detail.contains("No dropouts"), screen().capture.detail)
    }

    // ---- no laps, and whose fault it is ---------------------------------------------------

    @Test
    fun `no track within range reads as a missing track, not a failed ride`() {
        val screen = screen(laps = 0, distanceKm = 16.4)

        assertTrue(screen.noTrackHere.contains("recorded fine"), screen.noTrackHere)
        assertTrue(screen.noTrackHere.contains("16 km"), screen.noTrackHere)
        assertTrue(
            screen.noTrackHere.contains("place a start/finish"),
            "the rider is not told what to do about it: ${screen.noTrackHere}",
        )
    }

    @Test
    fun `no laps at the right track is a different sentence`() {
        // The track is correct and the line was never crossed. That needs the rider to
        // check the line, not to make a new track.
        val screen = screen(laps = 0, distanceKm = 0.2)

        assertTrue(screen.noTrackHere.contains("never crossed"), screen.noTrackHere)
        assertFalse(screen.noTrackHere.contains("place a start/finish"), screen.noTrackHere)
    }

    @Test
    fun `a session with laps explains nothing, because there is nothing to explain`() {
        assertEquals("", screen().noTrackHere)
    }

    @Test
    fun `a lapless session does not also claim it needs two clean laps`() {
        // Two sentences for one situation is one sentence too many, and the vaguer of
        // the two was the one being shown.
        assertEquals("", screen(laps = 0, distanceKm = 16.4).nothingToShow)
    }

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
    fun `a thing shown without validation carries that on the screen`() {
        // Showing a figure is not checking it. The finding says what it rests on, the
        // screen carries that per thing, and the activity prints a line under each one
        // that has it.
        val things = screen().things

        assertTrue(things.isNotEmpty())
        assertTrue(things.all { it.isUnvalidated }, "an unchecked finding reads as a checked one")
    }

    @Test
    fun `a lap-time consistency that is shown is labelled unvalidated, and a suppressed one is not`() {
        val shown = screen(card = card().copy(lapTimeSigma = Metric.known(0.3, 0.1)))
        assertTrue(
            shown.card.any { it.label == "consistency (unvalidated)" },
            shown.card.toString(),
        )

        val hidden = screen()
        assertTrue(hidden.card.any { it.label == "consistency" }, hidden.card.toString())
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

    @Test
    fun `an ordinary session is not lectured about its signal`() {
        val screen = screen()

        assertTrue(screen.trust.headline.isEmpty(), "a clean session was warned about")
        assertTrue(screen.trust.reasons.isEmpty())
        assertTrue(screen.trust.canTimeLaps)
        assertTrue(screen.trust.mapWarning.isEmpty(), "a clean session's map was warned about")
    }

    @Test
    fun `a session that cannot be timed leads with that, and the map carries it too`() {
        // handbook/17-first-trackday-rca.html F6. 24 m of position accuracy on a circuit
        // 168 m across, and the old screen opened on a lap time.
        val screen = screen(accuracyM = 24.0, satellites = 9)

        assertFalse(screen.trust.canTimeLaps)
        assertTrue(
            screen.trust.headline.contains("too poor to time"),
            "the page does not say what is wrong: '${screen.trust.headline}'",
        )
        assertTrue(screen.trust.reasons.isNotEmpty(), "no measured reason reaches the page")
        assertTrue(screen.trust.mapWarning.contains("24 m"), screen.trust.mapWarning)
    }

    @Test
    fun `an untimed session is not also told it missed the start finish line`() {
        // The sentence this screen used to show for it, and it was false: nothing
        // looked for a crossing, so nothing can say one was missed.
        val screen = screen(laps = 0, accuracyM = 24.0, satellites = 9)

        assertTrue(
            screen.noTrackHere.isEmpty(),
            "the screen guessed at a reason it does not have: '${screen.noTrackHere}'",
        )
    }

    @Test
    fun `a degraded session keeps its laps and still says the signal was poor`() {
        // 9 satellites against the 17-36 this phone uses while riding, with position
        // accuracy still inside the measured gate window — session 1 at Aruani in
        // shape, which timed its laps and under-read its distance by 26 %.
        val screen = screen(accuracyM = 8.0, satellites = 9)

        assertTrue(screen.trust.canTimeLaps, "a timeable session was refused")
        assertTrue(screen.trust.headline.isNotBlank(), "the rider is told nothing")
        assertTrue(screen.lapTable.isNotEmpty(), "the laps were dropped from a timeable session")
    }

    // ---- fixtures ---------------------------------------------------------------------

    private fun screen(
        findings: List<Finding> = listOf(finding("Turn 5", 0.4)),
        withheld: List<Finding> = emptyList(),
        card: SessionCard = card(),
        limitations: List<String> = emptyList(),
        distanceKm: Double = 0.2,
        laps: Int? = null,
        fixes: Int = 419,
        dropouts: Int = 0,
        accuracyM: Double = 8.0,
        satellites: Int = 22,
    ): DebriefScreen.Ready = DebriefScreen.of(
        sessionName = "2026-10-30T09-15.tdblog",
        match = TrackMatch.Match(track(), distanceKm),
        result = DebriefPipeline.Result(
            laps = LapSet(emptyList(), emptyList(), 0.0, ""),
            digest = com.trackdaybuddy.core.session.SessionDigest.of(session(fixes, dropouts)),
            lapDigests = emptyMap(),
            // From the real verdict over the same fixes rather than hand-built, so a
            // threshold moving in :core shows up on the screen's tests too.
            trust = com.trackdaybuddy.core.session.SessionTrust.of(
                session(fixes, dropouts, accuracyM, satellites),
            ),
            frame = null,
            segmentation = null,
            trace = null,
            table = table(),
            sectors = null,
            debrief = Debrief(
                findings = findings,
                withheld = withheld,
                card = if (laps == null) card else card.copy(totalLaps = laps, cleanLaps = laps, laps = emptyList()),
                note = if (withheld.isNotEmpty()) {
                    "${withheld.size} findings were made and none may be shown: no metric " +
                        "has been checked against a reference at a track yet"
                } else {
                    ""
                },
            ),
            limitations = limitations,
        ),
        session = session(fixes, dropouts, accuracyM, satellites),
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

    /** Seven minutes of riding with [fixes] usable fixes and [dropouts] gaps. */
    private fun session(
        fixes: Int,
        dropouts: Int,
        accuracyM: Double = 8.0,
        satellites: Int = 22,
    ): Session {
        val samples = (0 until fixes).map {
            FixSample(
                tNanos = it * 1_000_000_000L,
                geo = GeoPoint(12.877388, 77.743318, 900.0),
                enu = Vec3(it * 20.0, 0.0, 0.0),
                speedMps = 20.0,
                speedAccuracyMps = 0.4,
                bearingDeg = 90.0,
                bearingAccuracyDeg = 10.0,
                horizontalAccuracyM = accuracyM,
                satellitesUsed = satellites,
                quality = FixQuality.GOOD,
            )
        }
        // 7m 00s regardless of the fix count, so the duration assertion is stable.
        val stretched = if (samples.isEmpty()) {
            samples
        } else {
            samples.dropLast(1) + samples.last().copy(tNanos = 420_000_000_000L)
        }
        return Session(
            manifest = null,
            frame = EnuFrame(GeoPoint(12.877388, 77.743318, 900.0)),
            fixes = stretched,
            ingest = IngestReport(
                totalFixes = fixes,
                usableFixes = fixes,
                rejectedFixes = emptyMap(),
                outOfOrderDropped = 0,
                gaps = (0 until dropouts).map { FixGap(it * 1_000_000_000L, 12.0) },
                frameOriginFixIndex = 0,
            ),
        )
    }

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
