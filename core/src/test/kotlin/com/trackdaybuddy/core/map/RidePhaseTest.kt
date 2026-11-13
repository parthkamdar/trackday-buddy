package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.map.RideDynamics.Sample
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The point of these is the refusals.
 *
 * Getting a braking segment red is easy; the thing that has to hold is that a receiver
 * which cannot support the call does not get one anyway. Measured 2026-11-13: the
 * Note 10's median reported speed accuracy on the committed fixtures is 1.5 m/s and
 * the Pixel 10's is 0.45 m/s, which is the difference between "cannot say" and "can".
 */
class RidePhaseTest {

    /** A 1 Hz run at a constant acceleration, with a stated speed accuracy. */
    private fun ramp(
        accelMps2: Double,
        seconds: Int = 12,
        startMps: Double = 20.0,
        accuracy: Double = 0.45,
    ) = (0 until seconds).map { i ->
        Sample(i.toDouble(), startMps + accelMps2 * i, accuracy)
    }

    @Test
    fun `firm braking on a good receiver is called`() {
        val phases = RideDynamics.classify(ramp(-4.0))
        // The ends have no window either side, so they are UNKNOWN by construction.
        val middle = phases.subList(2, phases.size - 2)
        assertTrue(
            middle.all { it == RidePhase.BRAKING },
            "expected braking through the middle, got $middle",
        )
    }

    @Test
    fun `hard acceleration on a good receiver is called`() {
        val middle = RideDynamics.classify(ramp(+3.0)).let { it.subList(2, it.size - 2) }
        assertTrue(
            middle.all { it == RidePhase.ACCELERATING },
            "expected accelerating through the middle, got $middle",
        )
    }

    @Test
    fun `a steady speed is steady, not a faint colour either way`() {
        val middle = RideDynamics.classify(ramp(0.0)).let { it.subList(2, it.size - 2) }
        assertTrue(middle.all { it == RidePhase.STEADY }, "got $middle")
    }

    @Test
    fun `the same braking is refused when the receiver's speed accuracy cannot support it`() {
        // 1.5 m/s is the Note 10's measured median. Over the 2 s window that is about
        // 1.06 m/s2 of sigma, so 2 sigma is 2.1 m/s2 — a 1.5 m/s2 deceleration is
        // inside the noise and must not be drawn as a brake point.
        val noisy = RideDynamics.classify(ramp(-1.5, accuracy = 1.5))
        assertTrue(
            noisy.none { it == RidePhase.BRAKING },
            "a deceleration inside the receiver's own noise was called braking: $noisy",
        )
        // The same deceleration on the Pixel's figure is callable.
        val clean = RideDynamics.classify(ramp(-1.5, accuracy = 0.45))
        assertTrue(clean.any { it == RidePhase.BRAKING }, "got $clean")
    }

    @Test
    fun `a receiver that reports no speed accuracy gets no phase at all`() {
        // Not "steady": we would be claiming the rider was holding a constant speed
        // when what we actually know is nothing.
        val phases = RideDynamics.classify(ramp(-4.0, accuracy = Double.NaN))
        assertTrue(phases.all { it == RidePhase.UNKNOWN }, "got $phases")
    }

    @Test
    fun `a dropout is not differenced across`() {
        // The Note 10 lost fixes for 7.78 s on 2026-11-08. Differencing across that is
        // two unrelated speeds over a long time, which reads as a confident gentle
        // coast that never happened.
        val samples = listOf(
            Sample(0.0, 30.0, 0.45),
            Sample(1.0, 30.0, 0.45),
            Sample(9.0, 5.0, 0.45), // 8 s gap
            Sample(10.0, 5.0, 0.45),
        )
        val phases = RideDynamics.classify(samples)
        assertTrue(
            phases.none { it == RidePhase.BRAKING },
            "a dropout was differenced across and called braking: $phases",
        )
    }

    @Test
    fun `a tiny but real acceleration is not worth a colour`() {
        // 0.2 m/s2 is about 0.7 km/h per second. Correct, and not actionable.
        val middle = RideDynamics.classify(ramp(0.2, accuracy = 0.01))
            .let { it.subList(2, it.size - 2) }
        assertTrue(middle.all { it == RidePhase.STEADY }, "got $middle")
    }

    /**
     * The regression that found itself.
     *
     * A receiver delivering at exactly 1.000 s sits on the window boundary, and with a
     * plain `> HALF_WINDOW` test floating-point rounding decided whether it counted.
     * Measured 2026-11-13 over the committed fixtures: the Pixel 10 walk, whose fix
     * channel runs at 1.00 Hz with zero jitter, classified 0% of its segments while
     * the Note 10's irregular 0.87 Hz classified 17%. The better receiver scoring
     * worse is what gave it away.
     */
    @Test
    fun `a perfectly regular 1 Hz stream is still classified`() {
        // Timestamps built the way the real ones are: nanoseconds divided out, so the
        // values carry the same rounding as a log does.
        val samples = (0 until 12).map { i ->
            Sample((i * 1_000_000_000L) / 1e9, 30.0 - 4.0 * i, 0.45)
        }
        val phases = RideDynamics.classify(samples)
        val middle = phases.subList(1, phases.size - 1)
        assertTrue(
            middle.all { it == RidePhase.BRAKING },
            "a clean 1 Hz stream fell off the window boundary: $phases",
        )
    }

    @Test
    fun `a jittery stream and a clean one at the same rate agree`() {
        val clean = RideDynamics.classify(
            (0 until 10).map { Sample(it.toDouble(), 25.0 - 3.0 * it, 0.45) },
        )
        val jittery = RideDynamics.classify(
            (0 until 10).map { Sample(it * 1.03, 25.0 - 3.0 * it * 1.03, 0.45) },
        )
        assertEquals(
            clean.count { it == RidePhase.BRAKING } > 0,
            jittery.count { it == RidePhase.BRAKING } > 0,
            "the result depended on timing jitter rather than on the riding",
        )
    }

    @Test
    fun `missing speeds and empty input do not throw`() {
        assertEquals(emptyList<RidePhase>(), RideDynamics.classify(emptyList()))
        assertEquals(listOf(RidePhase.UNKNOWN), RideDynamics.classify(listOf(Sample(0.0, 5.0, 0.4))))
        val withNaN = listOf(
            Sample(0.0, 10.0, 0.4),
            Sample(1.0, Double.NaN, 0.4),
            Sample(2.0, 2.0, 0.4),
            Sample(3.0, 1.0, 0.4),
        )
        val phases = RideDynamics.classify(withNaN)
        assertEquals(withNaN.size, phases.size)
        assertTrue(phases.none { it == RidePhase.ACCELERATING })
    }

    @Test
    fun `an unknown phase falls back to the speed ramp rather than inventing a colour`() {
        assertEquals(SpeedScale.rgb(0.4), PhaseScale.rgb(RidePhase.UNKNOWN, 0.4))
        assertEquals(SpeedScale.NO_SPEED_RGB, PhaseScale.rgb(RidePhase.UNKNOWN, Double.NaN))
        // And a known phase ignores the ramp entirely.
        assertEquals(PhaseScale.BRAKING_RGB, PhaseScale.rgb(RidePhase.BRAKING, 0.9))
        assertNotEquals(
            PhaseScale.rgb(RidePhase.ACCELERATING, 0.1),
            PhaseScale.rgb(RidePhase.BRAKING, 0.1),
        )
        assertEquals("#ff4d4d", PhaseScale.hex(RidePhase.BRAKING, 0.5))
    }
}
