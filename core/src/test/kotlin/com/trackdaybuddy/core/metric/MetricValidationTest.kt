package com.trackdaybuddy.core.metric

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The gate between "we computed a number" and "we show a rider a number".
 *
 * This is handbook/decisions/0008-build-and-validation-are-separate-tracks.html made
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
    fun `every coaching metric is suppressed until it is validated`() {
        // Observations are exempt by design and are covered by their own test below.
        // Everything else is a claim about how the motorcycle was ridden, assembled
        // from a segmentation and a comparison across laps, and only a second timing
        // system at a circuit can tell whether it is right.
        for (id in MetricId.entries - MetricValidation.OBSERVATIONS) {
            val gated = MetricValidation.gate(id, Metric.known(1.0, 0.1))
            assertTrue(
                gated is Metric.Suppressed,
                "${id.name} reached a rider without ever being checked at a track",
            )
            assertEquals(SuppressionReason.NOT_VALIDATED, (gated as Metric.Suppressed).reason)
        }
    }

    @Test
    fun `an observation passes the gate, because it claims nothing about riding`() {
        // ADR 0010. These restate the receiver's own channels and carry the
        // receiver's own accuracy, and the rider can check every one of them against
        // an odometer. Withholding them would cost the project its only frequent
        // instrument and buy no honesty at all.
        for (id in MetricValidation.OBSERVATIONS) {
            val gated = MetricValidation.gate(id, Metric.known(1.0, 0.1))
            assertTrue(gated is Metric.Known, "${id.name} was withheld; observations ship")
        }
    }

    @Test
    fun `the observation list cannot quietly grow to cover a coaching metric`() {
        // The exemption is narrow on purpose. Anything that compares laps, ranks
        // corners or turns a number into advice belongs behind a track fixture, and
        // the cheapest way to erode P4 would be to add one of them to OBSERVATIONS
        // because it was inconvenient to suppress.
        val coaching = setOf(
            MetricId.LAP_TIME,
            MetricId.SECTOR_TIME,
            MetricId.MICRO_SECTOR_DELTA,
            MetricId.THEORETICAL_BEST,
            MetricId.LAP_TIME_CONSISTENCY,
            MetricId.MIN_CORNER_SPEED,
            MetricId.CORNER_SPEED_CONSISTENCY,
            MetricId.EXIT_SPEED,
            MetricId.TOP_SPEED,
            MetricId.LEFT_RIGHT_ASYMMETRY,
            MetricId.BRAKE_POINT,
            MetricId.BRAKE_POINT_CONSISTENCY,
            MetricId.BRAKE_DISTANCE,
            MetricId.MEAN_DECELERATION,
            // ADR 0013. It is a derivative of a derivative, over a bearing channel the
            // receiver frequently does not supply, and it was on the observation list
            // for a day and a half. 2.65 g (17 F5) is what that cost.
            MetricId.PEAK_LATERAL_ACCELERATION,
        )
        val leaked = MetricValidation.OBSERVATIONS.intersect(coaching)
        assertTrue(
            leaked.isEmpty(),
            "$leaked are claims about how the bike was ridden and need a track fixture, " +
                "not an exemption",
        )
    }

    @Test
    fun `the observation list is exactly the six channels ADR 0013 argues for`() {
        // Guard 1 of handbook/decisions/0013. The ADR's own "Consequences" section says
        // this guard is a sentence until someone writes the test, and the previous
        // guard — that a *known* coaching metric cannot enter the list — would not
        // have caught PEAK_LATERAL_ACCELERATION, because nobody had called it a
        // coaching metric. So the list itself is pinned: a metric may only be in it if
        // every input is a channel the log records directly and the receiver states an
        // accuracy for, and adding anything else has to fail here and be argued in the
        // ADR rather than in a commit nobody reads.
        assertEquals(
            setOf(
                MetricId.DISTANCE_RIDDEN,
                MetricId.MOVING_TIME,
                MetricId.SESSION_TOP_SPEED,
                MetricId.MEAN_MOVING_SPEED,
                MetricId.PEAK_DECELERATION,
                MetricId.PEAK_ACCELERATION,
            ),
            MetricValidation.OBSERVATIONS,
            "the observation list changed. Every entry must restate one channel the " +
                "receiver reports and states an accuracy for — see ADR 0013 before " +
                "updating this test.",
        )
    }

    @Test
    fun `a value whose error bar swallowed it is not a value`() {
        // "0.23 g ±1.55" is the receiver saying it does not know, written in the shape
        // of a number that does. A rider skims the figure, not the tolerance.
        val gone = Metric.meaningful(0.23, 1.55, "cornering")
        assertTrue(gone is Metric.Suppressed, "a number smaller than its own error survived")
        assertEquals(SuppressionReason.UNCERTAIN, (gone as Metric.Suppressed).reason)

        val kept = Metric.meaningful(19.8, 0.3, "top speed")
        assertTrue(kept is Metric.Known, "a well-measured value was thrown away")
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


    // ---- MetricExposure --------------------------------------------------------
    //
    // The strict rule above is tested with no exposure argument at all, which is the
    // point: it is the default, so nothing that forgets to mention it can show more.
    // What follows pins what the open setting may and may not do.

    @Test
    fun `strict is what you get without asking, and asking for it changes nothing`() {
        for (id in MetricId.entries) {
            val known = Metric.known(1.0, 0.1)
            assertEquals(
                MetricValidation.gate(id, known),
                MetricValidation.gate(id, known, MetricExposure.VALIDATED_ONLY),
                "${id.name}: the default is not the strict rule",
            )
        }
    }

    @Test
    fun `opening the exposure shows the computed value untouched`() {
        // Not rounded, not widened, not relabelled. The figure and its uncertainty are
        // what the maths produced; the only thing exposure decides is whether to
        // return them.
        for (id in MetricId.entries) {
            val known = Metric.known(1.0, 0.1)
            assertSame(
                known,
                MetricValidation.gate(id, known, MetricExposure.SHOW_UNVALIDATED),
                "${id.name} was altered on its way through the open gate",
            )
        }
    }

    @Test
    fun `a real suppression survives either setting, with its own reason, for every metric`() {
        // The one thing a switch like this could quietly break. NOT_VALIDATED is a
        // statement about the method, so waiving it is the whole feature. Every other
        // reason is a statement about this ride — too few laps, a GPS gap, a value over
        // the physical limit — and showing more must never hide, replace or soften it.
        for (exposure in MetricExposure.entries) {
            for (id in MetricId.entries) {
                for (reason in SuppressionReason.entries) {
                    val original = Metric.suppressed(reason, "specific to this ride")
                    assertSame(
                        original,
                        MetricValidation.gate(id, original, exposure),
                        "${id.name} / $reason was changed under $exposure",
                    )
                }
            }
        }
    }

    @Test
    fun `the only thing the open exposure adds is what strict called not validated`() {
        // Strict and open agree everywhere except on metrics strict suppressed as
        // NOT_VALIDATED, and those are exactly the ids that are neither validated nor
        // observations. If this set moves, something other than NOT_VALIDATED is being
        // waived.
        val opened = MetricId.entries.filter {
            val known = Metric.known(1.0, 0.1)
            MetricValidation.gate(it, known, MetricExposure.VALIDATED_ONLY) !=
                MetricValidation.gate(it, known, MetricExposure.SHOW_UNVALIDATED)
        }.toSet()

        assertEquals(MetricId.entries.toSet() - MetricValidation.OBSERVATIONS, opened)
        assertEquals(15, opened.size, "the fifteen hidden metrics are not the ones opened: $opened")
    }

    @Test
    fun `a metric shown only because of the exposure still says it is unvalidated`() {
        // isUnvalidated is about what the metric is, not about how it got through, so
        // a surface cannot show one without having been able to ask.
        assertEquals(
            MetricId.entries.toSet() - MetricValidation.OBSERVATIONS - MetricValidation.VALIDATED,
            MetricId.entries.filter { MetricValidation.isUnvalidated(it) }.toSet(),
        )
        assertTrue(MetricValidation.isUnvalidated(MetricId.LAP_TIME))
        assertTrue(!MetricValidation.isUnvalidated(MetricId.DISTANCE_RIDDEN))
    }

    @Test
    fun `opening the exposure does not validate anything`() {
        // Whatever IN_USE is set to, VALIDATED is empty and isValidated is false for
        // every id. Shown is not checked.
        for (id in MetricId.entries) {
            assertTrue(!MetricValidation.isValidated(id), "${id.name} claims to be validated")
        }
        assertTrue(MetricValidation.VALIDATED.isEmpty())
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
