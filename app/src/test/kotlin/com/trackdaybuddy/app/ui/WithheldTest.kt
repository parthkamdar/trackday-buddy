package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.SuppressionReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class WithheldTest {

    @Test
    fun `a suppressed metric says why, in the rider's words`() {
        val why = RiderUnits.why(Metric.Suppressed(SuppressionReason.NOT_VALIDATED))
        assertEquals("Not checked against a reference at a track yet", why)
    }

    @Test
    fun `a known or missing metric has nothing to explain`() {
        assertEquals("", RiderUnits.why(Metric.Known(1.0, 0.1)))
        assertEquals("", RiderUnits.why(null))
    }

    @Test
    fun `every suppression reason has a sentence a rider can read`() {
        for (reason in SuppressionReason.entries) {
            val why = RiderUnits.why(Metric.Suppressed(reason))
            assertTrue(why.isNotBlank(), "$reason has no rider-facing sentence")
            assertTrue(why.first().isUpperCase(), "$reason is not capitalised: $why")
        }
    }

    @Test
    fun `a line is withheld exactly when it carries a reason`() {
        assertFalse(DebriefScreen.Line("top speed", "123 km/h").isWithheld)
        assertTrue(DebriefScreen.Line("top speed", "—", "Not built yet").isWithheld)
    }

    @Test
    fun `a figure splits into the number and its error bar, and rejoins unchanged`() {
        val f = FigureText.of("123 km/h ±4")
        assertEquals("123 km/h", f.value)
        assertEquals("±4", f.uncertainty)
        assertEquals("123 km/h ±4", f.value + " " + f.uncertainty)
    }

    @Test
    fun `a figure with no error bar has none`() {
        assertNull(FigureText.of("1:31.84").uncertainty)
        assertEquals("—", FigureText.of("—").value)
    }
}
