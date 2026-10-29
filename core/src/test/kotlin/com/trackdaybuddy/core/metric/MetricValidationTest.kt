package com.trackdaybuddy.core.metric

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The gate between "we computed a number" and "we show a rider a number".
 *
 * This is docs/decisions/0008-build-and-validation-are-separate-tracks.md made
 * enforceable. The whole point of building ahead of validation is that nothing built
 * that way can reach a rider by accident, and the only way to be sure of that is a
 * test that fails the moment something does.
 */
class MetricValidationTest {

    @Test
    fun `nothing is validated yet, and that is the point`() {
        // This assertion fails the day someone validates a metric. That is correct:
        // adding an id to VALIDATED means claiming a fixture and a gate exist behind
        // it, and that claim should not be possible to make in passing. When it fails,
        // check the fixture is really committed and then update this test.
        assertTrue(
            MetricValidation.VALIDATED.isEmpty(),
            "metrics marked validated: ${MetricValidation.VALIDATED}. No session has " +
                "been recorded at a circuit with a second timing system running, so " +
                "nothing can honestly be in here yet.",
        )
    }

    @Test
    fun `every metric is suppressed until it is validated`() {
        for (id in MetricId.entries) {
            val gated = MetricValidation.gate(id, Metric.known(1.0, 0.1))
            assertTrue(
                gated is Metric.Suppressed,
                "${id.name} reached a rider without ever being checked at a track",
            )
            assertEquals(SuppressionReason.NOT_VALIDATED, (gated as Metric.Suppressed).reason)
        }
    }

    @Test
    fun `the suppression says which metric and why, in words a rider could read`() {
        val gated = MetricValidation.gate(MetricId.BRAKE_POINT, Metric.known(42.0, 5.0))
        val suppressed = gated as Metric.Suppressed

        assertTrue(suppressed.detail.contains("brake point"), suppressed.detail)
        assertTrue(suppressed.reason.riderFacing.isNotBlank())
    }

    @Test
    fun `a more specific suppression wins over not-validated`() {
        // "Not enough clean laps yet" tells a rider what to do about it. "Not checked
        // at a track" does not. When both are true the useful one has to survive.
        val original = Metric.suppressed(SuppressionReason.INSUFFICIENT_LAPS, "2 of 5 laps")
        val gated = MetricValidation.gate(MetricId.CORNER_SPEED_CONSISTENCY, original)

        assertSame(original, gated)
    }

    @Test
    fun `every metric id has a name a rider could read`() {
        for (id in MetricId.entries) {
            assertTrue(id.riderFacing.isNotBlank(), "${id.name} has no rider-facing name")
            assertTrue(
                id.riderFacing.none { it.isUpperCase() } || id.riderFacing.first().isUpperCase(),
                "${id.name} reads like an identifier: '${id.riderFacing}'",
            )
        }
    }

    @Test
    fun `every suppression reason has a sentence, not an error code`() {
        for (reason in SuppressionReason.entries) {
            assertTrue(reason.riderFacing.isNotBlank(), "${reason.name} has no sentence")
            assertTrue(
                !reason.riderFacing.contains('_') && reason.riderFacing != reason.name,
                "${reason.name} would be shown to a rider as '${reason.riderFacing}'",
            )
        }
    }
}
