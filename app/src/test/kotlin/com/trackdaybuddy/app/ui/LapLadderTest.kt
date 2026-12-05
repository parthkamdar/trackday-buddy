package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Test

class LapLadderTest {

    private fun row(delta: Double?) = DebriefScreen.LapRow(
        number = 1, lapIndex = 1, time = "1:30.00", deltaToBest = "", topSpeed = "", distance = "",
        isClean = true, isBest = delta == 0.0, note = "", deltaSeconds = delta,
    )

    @Test
    fun `the slowest lap gets the full bar and the best gets none`() {
        val f = LapLadder.fractions(listOf(row(0.0), row(0.5), row(1.0)))
        assertEquals(listOf(0f, 0.5f, 1f), f)
    }

    @Test
    fun `identical laps have no bars, since there is nothing to compare`() {
        assertEquals(listOf(0f, 0f), LapLadder.fractions(listOf(row(0.0), row(0.0))))
    }

    @Test
    fun `a lap with no delta is not drawn longer than a lap with one`() {
        assertEquals(listOf(0f, 1f), LapLadder.fractions(listOf(row(null), row(2.0))))
    }

    @Test
    fun `no laps is no bars`() {
        assertEquals(emptyList<Float>(), LapLadder.fractions(emptyList()))
    }
}
