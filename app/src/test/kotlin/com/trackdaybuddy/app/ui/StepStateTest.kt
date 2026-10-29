package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** The Actions screen's logic, held apart from its views so it can be tested at all. */
class StepStateTest {

    @Test
    fun `a running step cannot be pressed again`() {
        assertFalse(StepState.Running().isActionable, "a working step must not be re-entered")
        assertTrue(StepState.Idle.isActionable)
        assertTrue(StepState.Done("ok").isActionable, "a finished step can be run again")
        assertTrue(StepState.Failed("no").isActionable, "a failed step can be retried")
    }

    @Test
    fun `only running is running`() {
        assertTrue(StepState.Running("acquiring satellites").isRunning)
        assertFalse(StepState.Idle.isRunning)
        assertFalse(StepState.Done("").isRunning)
        assertFalse(StepState.Failed("").isRunning)
    }

    @Test
    fun `success and failure are different things, not a flag`() {
        // If these are ever equal, a failure can render as a success.
        assertFalse(StepState.Done("x").equals(StepState.Failed("x")))
    }

    @Test
    fun `elapsed time always has hours, minutes and seconds`() {
        assertEquals("00:00:00", elapsedLabel(0))
        assertEquals("00:00:09", elapsedLabel(9_400))
        assertEquals("00:04:12", elapsedLabel(252_000))
        assertEquals("00:59:59", elapsedLabel(3_599_000))
        assertEquals("01:00:00", elapsedLabel(3_600_000))
        assertEquals("04:12:33", elapsedLabel(15_153_000))
    }

    @Test
    fun `elapsed time rounds down, so the first second reads zero`() {
        // A clock that shows 00:00:01 the instant it starts is lying by most of a second.
        assertEquals("00:00:00", elapsedLabel(999))
        assertEquals("00:00:01", elapsedLabel(1_000))
    }

    @Test
    fun `a negative elapsed time is wrong, not broken`() {
        assertEquals("00:00:00", elapsedLabel(-5_000))
    }
}
