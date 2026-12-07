package com.trackdaybuddy.core.corner

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Finding the braking, the apex and the exit inside a corner whose shape is already
 * known.
 *
 * The lap is ridden to a profile — flat out at 30 m/s, a 60 m linear ramp down into
 * each corner, 12 m/s through it — so the brake point and the minimum speed have
 * known answers and a detector that merely produces plausible numbers fails.
 */
class CornerPhasesTest {

    @Test
    fun `every corner on the track gets a pass`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)
        assertEquals(RiddenLap.segmentation.corners.size, passes.size)
    }

    @Test
    fun `braking is found, and it starts before turn-in`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)

        for (pass in passes) {
            assertNotNull(pass.brakePointSM, "corner ${pass.cornerIndex} found no braking")
            assertTrue(
                pass.brakePointSM!! < pass.turnInSM,
                "corner ${pass.cornerIndex} braked at ${pass.brakePointSM}, " +
                    "after turning in at ${pass.turnInSM}",
            )
        }
    }

    @Test
    fun `the brake point is where the ramp began`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)

        for (pass in passes) {
            // The ramp is 60 m long and fixes land about 30 m apart at 30 m/s, so the
            // brake point is resolved to roughly one fix.
            assertEquals(
                RiddenLap.BRAKE_ZONE_M, pass.brakeBeforeTurnInM!!, 35.0,
                "corner ${pass.cornerIndex}",
            )
        }
    }

    @Test
    fun `entry speed is the speed before braking and minimum speed is the corner speed`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)

        for (pass in passes) {
            assertEquals(RiddenLap.STRAIGHT_MPS, pass.entrySpeedMps!!, 4.0)
            assertEquals(RiddenLap.CORNER_MPS, pass.minSpeedMps, 1.5)
        }
    }

    @Test
    fun `a flat out lap has no braking at all`() {
        // Every corner taken at the same speed as the straights. A detector that finds
        // a brake point here is finding noise, and would give a rider a reference point
        // for something they never did.
        val passes = CornerPhases.analyse(RiddenLap.lap(flatOut = true), RiddenLap.segmentation)

        assertEquals(RiddenLap.segmentation.corners.size, passes.size)
        for (pass in passes) {
            assertNull(pass.brakePointSM, "corner ${pass.cornerIndex} invented a brake point")
            assertNull(pass.meanDecelerationMps2)
            assertNull(pass.brakeDistanceM)
        }
    }

    @Test
    fun `speed noise below the receiver's own sigma does not create braking`() {
        // Flat out, but with the speed channel wobbling by up to 0.8 m/s and saying so.
        // Anything that compares speeds against a fixed number rather than against the
        // reported accuracy finds braking here.
        val passes = CornerPhases.analyse(
            RiddenLap.lap(flatOut = true, noise = 0.8),
            RiddenLap.segmentation,
        )

        val invented = passes.count { it.brakePointSM != null }
        assertEquals(0, invented, "$invented corners found braking in noise")
    }

    @Test
    fun `mean deceleration is a plausible figure and the same at every corner`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)
        val decelerations = passes.mapNotNull { it.meanDecelerationMps2 }

        assertEquals(passes.size, decelerations.size, "a corner was braked for but not measured")

        // The ramp ridden is 30 m/s to 12 m/s over 60 m, which is 6.3 m/s² — two
        // thirds of a g, a plausible road-tyre figure. The measured value reads
        // *lower* than that and always will: at 30 m/s a 1 Hz fix lands every 30 m,
        // so the detected brake point can only ever be at or before the real one, and
        // the zone it implies is longer than the zone that was ridden. This is the
        // bias handbook/10-product-spec.html §1 group C means by "a second-rate substitute,
        // honest about being one".
        for (decel in decelerations) {
            assertTrue(decel in 3.5..6.5, "deceleration of $decel m/s² is not braking")
        }
        // The bias is what makes the number usable anyway: it is the same at every
        // corner, so comparing corners and comparing laps still works.
        val spread = decelerations.max() - decelerations.min()
        assertTrue(spread < 2.0, "the same braking read differently corner to corner: $spread")
    }

    @Test
    fun `braking distance runs from the brake point to the slowest point`() {
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)

        for (pass in passes) {
            assertEquals(
                pass.minSpeedSM - pass.brakePointSM!!, pass.brakeDistanceM!!, 1e-9,
            )
            assertTrue(pass.brakeDistanceM!! > 0.0)
        }
    }

    @Test
    fun `the slowest point is inside the corner, not on the approach`() {
        for (pass in CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)) {
            assertTrue(
                pass.minSpeedSM >= pass.turnInSM && pass.minSpeedSM <= pass.exitSM,
                "corner ${pass.cornerIndex} apexed at ${pass.minSpeedSM}, outside " +
                    "${pass.turnInSM}..${pass.exitSM}",
            )
        }
    }

    @Test
    fun `braking is never attributed to before the previous corner ended`() {
        // On a short track the corners are close together. A search window that runs
        // back past the previous corner would call its exit the next one's braking.
        val passes = CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation)
        val corners = RiddenLap.segmentation.corners

        for (pass in passes) {
            val previousEnd = corners.filter { it.endSM <= pass.turnInSM }.maxOfOrNull { it.endSM }
            if (previousEnd != null && pass.brakePointSM != null) {
                assertTrue(
                    pass.brakePointSM!! >= previousEnd,
                    "corner ${pass.cornerIndex} braked at ${pass.brakePointSM}, " +
                        "before the previous corner ended at $previousEnd",
                )
            }
        }
    }

    @Test
    fun `the same lap gives the same phases`() {
        assertEquals(
            CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation),
            CornerPhases.analyse(RiddenLap.lap(), RiddenLap.segmentation),
        )
    }
}
