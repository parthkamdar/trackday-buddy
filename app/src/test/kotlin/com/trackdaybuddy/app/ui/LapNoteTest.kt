package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.debrief.LapLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

/**
 * A lap can be perfectly good and still have something worth saying about it. `reason`
 * is why a lap is excluded and is dropped for a clean lap; `note` is what to know about a
 * lap we are keeping, and must reach the screen either way.
 */
class LapNoteTest {

    private fun screen(line: LapLine) = LapDetailScreen.of(
        trackName = "Aruani Grid", sessionName = "s", position = 2, total = 5,
        lap = line, digest = null, bestSeconds = 91.84, previousSeconds = 92.4,
    )

    @Test
    fun `a clean lap with a note shows the note and no warning`() {
        val ready = screen(LapLine(2, 92.0, isClean = true, reason = "", note = "GPS dropped out mid-lap; the sector times in it are incomplete."))
        assertEquals("", ready.warning)
        assertEquals("GPS dropped out mid-lap; the sector times in it are incomplete.", ready.keptNote)
    }

    @Test
    fun `an excluded lap keeps its reason as the warning`() {
        val ready = screen(LapLine(2, 92.0, isClean = false, reason = "Missed the gate", note = ""))
        assertEquals("Missed the gate", ready.warning)
        assertEquals("", ready.keptNote)
    }

    @Test
    fun `an ordinary lap says nothing`() {
        val ready = screen(LapLine(2, 92.0, isClean = true, reason = ""))
        assertEquals("", ready.warning)
        assertEquals("", ready.keptNote)
    }
}
