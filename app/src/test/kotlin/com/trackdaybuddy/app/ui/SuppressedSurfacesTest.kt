package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.session.SessionDigest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Suppressing a number and saying why is the product's premise (handbook/00-principles.html,
 * principle 4). On the Pixel the whole-ride table showed "Hardest turn  —": the reason was
 * computed in the core and thrown away one layer up, because the Line was built without it.
 * `WithheldTest` checked that [RiderUnits.why] works, not that anything *called* it, so the
 * hole sat between the two. These tests build the lines the way the screen does.
 */
class SuppressedSurfacesTest {

    private val known = Metric.Known(10.0, 1.0)
    private val reason = SuppressionReason.entries.first()

    private fun digest(
        top: Metric = known, distance: Metric = known, moving: Metric = known, mean: Metric = known,
        brake: Metric = known, drive: Metric = known, lateral: Metric = known,
    ) = SessionDigest(
        fixCount = 600, wallSeconds = 700.0, movingSeconds = moving, distanceM = distance,
        topSpeedMps = top, meanMovingSpeedMps = mean, hardestBrakingMps2 = brake,
        hardestAccelerationMps2 = drive, peakLateralMps2 = lateral,
        medianHorizontalAccuracyM = 3.0, medianSpeedAccuracyMps = 0.2, dropouts = 0, notes = emptyList(),
    )

    private val withheld = Metric.Suppressed(reason)

    @Test
    fun `every figure in the whole-ride table explains itself when it is withheld`() {
        val all = digest(withheld, withheld, withheld, withheld, withheld, withheld, withheld)
        val lines = DebriefScreen.ride(all).filter { it.label != "GPS accuracy" }

        assertEquals(7, lines.size, "the whole-ride table changed shape; update this test on purpose")
        for (line in lines) {
            assertEquals(DebriefScreen.UNKNOWN, line.value, line.label)
            assertTrue(line.isWithheld, "'${line.label}' shows a bare dash with no reason")
            assertEquals(RiderUnits.why(withheld), line.why, line.label)
        }
    }

    @Test
    fun `one withheld figure does not withhold its neighbours`() {
        val lines = DebriefScreen.ride(digest(lateral = withheld))
        val turn = lines.single { it.label.startsWith("hardest turn") }
        assertTrue(turn.isWithheld)
        assertTrue(lines.filter { it !== turn }.none { it.isWithheld })
    }

    @Test
    fun `the stat tiles explain a withheld top speed and distance`() {
        val tiles = DebriefScreen.absoluteTiles(digest(top = withheld, distance = withheld))
        assertEquals(2, tiles.size)
        assertTrue(tiles.all { it.isWithheld && it.value == DebriefScreen.UNKNOWN })
        val shown = DebriefScreen.absoluteTiles(digest())
        assertFalse(shown.any { it.isWithheld })
    }

    @Test
    fun `the lap detail page explains its withheld figures too`() {
        val ready = LapDetailScreen.of(
            trackName = "Aruani Grid", sessionName = "s", position = 1, total = 3,
            lap = com.trackdaybuddy.core.debrief.LapLine(1, 61.58, isClean = true, reason = ""),
            digest = digest(brake = withheld, drive = withheld, lateral = withheld, top = withheld),
            bestSeconds = 61.58, previousSeconds = null,
        )
        val withheldLines = ready.sections.flatMap { it.lines }.filter { it.value == DebriefScreen.UNKNOWN }
        assertTrue(withheldLines.isNotEmpty())
        assertTrue(withheldLines.all { it.isWithheld }, "a bare dash on the lap page: $withheldLines")
    }
}
