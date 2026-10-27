package com.trackdaybuddy.core.metric

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

class MetricTest {

    @Test
    fun `a known metric carries its uncertainty`() {
        val lapTime = Metric.known(134.287, 0.03)
        assertEquals(134.287, lapTime.valueOrNull())
        assertEquals(0.03, (lapTime as Metric.Known).uncertainty)
    }

    @Test
    fun `a suppressed metric has no value and explains itself to the rider`() {
        val lean = Metric.suppressed(SuppressionReason.GNSS_GAP, "turns 4-6")
        assertNull(lean.valueOrNull())
        assertEquals(
            "GPS dropped out through this section",
            (lean as Metric.Suppressed).reason.riderFacing,
        )
    }

    @Test
    fun `a non-finite value is rejected rather than displayed`() {
        assertThrows<IllegalArgumentException> { Metric.known(Double.NaN, 0.1) }
        assertThrows<IllegalArgumentException> { Metric.known(Double.POSITIVE_INFINITY, 0.1) }
    }

    @Test
    fun `a negative uncertainty is rejected`() {
        assertThrows<IllegalArgumentException> { Metric.known(1.0, -0.1) }
    }

    @Test
    fun `every suppression reason has rider-facing text`() {
        for (reason in SuppressionReason.entries) {
            assert(reason.riderFacing.isNotBlank()) { "$reason has no rider-facing text" }
            // Must read as a clause inside a sentence the rider sees, e.g.
            // "Turn 4 lean angle: not enough clean laps yet". Acronyms may lead.
            assert(!reason.riderFacing.endsWith(".")) {
                "$reason text should not be a full sentence, was '${reason.riderFacing}'"
            }
        }
    }

    @Test
    fun `getOrElse forces the caller to handle suppression`() {
        val suppressed = Metric.suppressed(SuppressionReason.INSUFFICIENT_LAPS)
        assertEquals(-1.0, suppressed.getOrElse { -1.0 })
        assertEquals(5.0, Metric.known(5.0, 0.1).getOrElse { -1.0 })
    }
}
