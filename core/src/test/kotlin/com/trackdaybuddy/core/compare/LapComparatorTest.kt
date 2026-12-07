package com.trackdaybuddy.core.compare

import com.trackdaybuddy.core.lap.Lap
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.format.compare.ReferenceLap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Lining our lap list up against another system's, and measuring what is left over.
 *
 * Two things are being specified here and they are easy to confuse. **Alignment** is
 * which of our laps is which of theirs, and it must survive one list having an extra
 * lap at either end. **Agreement** is how far apart the paired laps are, and a
 * constant difference is not disagreement — it is two start/finish lines in two
 * places. Only the scatter is a fault, which is why the gate is on σ.
 */
class LapComparatorTest {

    @Test
    fun `identical lap lists align at zero with no scatter`() {
        val c = LapComparator.compare(ours(TIMES), reference(TIMES))

        assertEquals(0, c.shift)
        assertEquals(TIMES.size, c.pairs.size)
        assertEquals(0.0, c.offsetMs, 1e-6)
        assertEquals(0.0, c.sigmaMs, 1e-6)
        assertEquals(0, c.ourUnmatched)
        assertEquals(0, c.referenceUnmatched)
        assertTrue(c.gatePasses)
    }

    @Test
    fun `a constant difference is an offset, not a failure`() {
        // Their line is 200 ms of track away from ours. Every lap is measured from a
        // different point, so every lap differs by the same amount — and the gate is
        // on the scatter, not the offset, precisely so this passes.
        val c = LapComparator.compare(ours(TIMES), reference(TIMES.map { it - 0.200 }))

        assertEquals(200.0, c.offsetMs, 1e-6)
        assertEquals(0.0, c.sigmaMs, 1e-6)
        assertTrue(c.gatePasses, "a consistent offset is usable and must pass")
    }

    @Test
    fun `an extra reference lap at the front shifts the alignment forward`() {
        // They armed a lap before we did. Ours[i] is their [i+1].
        val c = LapComparator.compare(ours(TIMES), reference(listOf(78.0) + TIMES))

        assertEquals(1, c.shift)
        assertEquals(TIMES.size, c.pairs.size)
        assertEquals(0.0, c.sigmaMs, 1e-6)
        assertEquals(1, c.referenceUnmatched)
        assertEquals(0, c.ourUnmatched)
    }

    @Test
    fun `an extra lap of ours at the front shifts the alignment back`() {
        val c = LapComparator.compare(ours(listOf(78.0) + TIMES), reference(TIMES))

        assertEquals(-1, c.shift)
        assertEquals(TIMES.size, c.pairs.size)
        assertEquals(0.0, c.sigmaMs, 1e-6)
        assertEquals(1, c.ourUnmatched)
        assertEquals(0, c.referenceUnmatched)
    }

    @Test
    fun `pairs carry both sides' own lap identity`() {
        val c = LapComparator.compare(ours(TIMES), reference(listOf(78.0) + TIMES))
        val first = c.pairs.first()

        assertEquals(0, first.ourIndex, "our laps are indexed from zero by LapDetector")
        assertEquals(2, first.referenceNumber, "their lap 1 was the out-lap we missed")
        assertEquals(TIMES[0], first.ourSeconds, 1e-9)
        assertEquals(TIMES[0], first.referenceSeconds, 1e-9)
        assertEquals(0.0, first.deltaMs, 1e-9)
    }

    @Test
    fun `scatter inside the gate passes`() {
        val wobble = listOf(0.030, -0.030, 0.030, -0.030, 0.030)
        val c = LapComparator.compare(
            ours(TIMES),
            reference(TIMES.mapIndexed { i, t -> t - wobble[i] }),
        )

        assertEquals(TIMES.size, c.pairs.size)
        assertTrue(c.sigmaMs < LapComparator.COMPETITIVE_BASELINE_SIGMA_MS, "σ was ${c.sigmaMs}")
        assertTrue(c.gatePasses)
    }

    @Test
    fun `scatter outside the gate fails but is still reported`() {
        val wobble = listOf(0.200, -0.200, 0.200, -0.200, 0.200)
        val c = LapComparator.compare(
            ours(TIMES),
            reference(TIMES.mapIndexed { i, t -> t - wobble[i] }),
        )

        // Still aligned, still paired, still printable. A failing gate that produces
        // no numbers tells you nothing about which lap went wrong.
        assertEquals(TIMES.size, c.pairs.size)
        assertTrue(c.sigmaMs > LapComparator.COMPETITIVE_BASELINE_SIGMA_MS, "σ was ${c.sigmaMs}")
        assertFalse(c.gatePasses)
    }

    @Test
    fun `sigma is the sample standard deviation of the deltas`() {
        // Pinned arithmetic, so "σ" cannot quietly become a mean absolute deviation or
        // a population σ. Deltas of +30, -30, +30, -30, +30 ms: mean 6, and
        // sqrt(sum((d-6)^2)/4) = sqrt((576+1296+576+1296+576)/4) = sqrt(1080) = 32.863...
        val wobble = listOf(0.030, -0.030, 0.030, -0.030, 0.030)
        val c = LapComparator.compare(
            ours(TIMES),
            reference(TIMES.mapIndexed { i, t -> t - wobble[i] }),
        )

        assertEquals(30.0, c.offsetMs, 1e-6, "the median of the deltas")
        assertEquals(32.8634, c.sigmaMs, 1e-3)
    }

    @Test
    fun `the offset is the median, averaged across the middle pair on an even count`() {
        // Six laps, deltas of 10, 20, 30, 40, 50 and 60 ms. The median is 35 — the
        // mean of the two middle values — not 30 or 40. Taking either one biases the
        // reported line-placement offset by half the gap between them, every session
        // that happens to have an even number of laps.
        val sixLaps = listOf(62.400, 65.100, 61.200, 67.300, 63.800, 64.500)
        val deltas = listOf(0.010, 0.020, 0.030, 0.040, 0.050, 0.060)
        val c = LapComparator.compare(
            ours(sixLaps),
            reference(sixLaps.mapIndexed { i, t -> t - deltas[i] }),
        )

        assertEquals(6, c.pairs.size)
        assertEquals(35.0, c.offsetMs, 1e-6)
    }

    @Test
    fun `too few overlapping laps is refused rather than averaged`() {
        val c = LapComparator.compare(ours(listOf(62.4, 61.8)), reference(listOf(62.4, 61.8)))

        assertTrue(
            c.pairs.isEmpty(),
            "two laps is not a sample; pairing them invites a σ nobody should trust",
        )
        assertTrue(c.note.isNotBlank(), "a refusal must say why")
        assertFalse(c.gatePasses)
    }

    @Test
    fun `an empty reference is handled without an exception`() {
        val c = LapComparator.compare(ours(TIMES), emptyList())

        assertTrue(c.pairs.isEmpty())
        assertTrue(c.note.isNotBlank())
        assertFalse(c.gatePasses)
        assertEquals(TIMES.size, c.ourUnmatched)
    }

    @Test
    fun `both sides empty is handled without an exception`() {
        val c = LapComparator.compare(emptyList(), emptyList())

        assertTrue(c.pairs.isEmpty())
        assertTrue(c.note.isNotBlank())
        assertFalse(c.gatePasses)
    }

    @Test
    fun `an unclean lap is still paired, and flagged`() {
        // Hiding it would make the comparison look better than the ride was. A lap we
        // scored SHORT is exactly the lap most likely to explain a bad σ.
        val mine = listOf(
            lap(0, TIMES[0]),
            lap(1, TIMES[1], LapValidity.SHORT),
            lap(2, TIMES[2]),
            lap(3, TIMES[3]),
            lap(4, TIMES[4]),
        )
        val c = LapComparator.compare(mine, reference(TIMES))

        assertEquals(TIMES.size, c.pairs.size)
        assertFalse(c.pairs[1].ourLapWasClean)
        assertTrue(c.pairs[0].ourLapWasClean)
    }

    @Test
    fun `the same input gives the same answer`() {
        // handbook/11-engineering.html §5, determinism. A gate that moves cannot be a gate.
        val a = LapComparator.compare(ours(TIMES), reference(TIMES))
        val b = LapComparator.compare(ours(TIMES), reference(TIMES))
        assertEquals(a, b)
    }

    private companion object {
        /**
         * Five laps, each more than a second from its neighbours.
         *
         * Deliberately well separated: with laps a few hundredths apart, a wrong shift
         * scores almost as well as the right one, and a test that passes on a
         * coincidence is worse than no test. Real lap times at Aruani are closer
         * together than this, which is a limit of the alignment worth knowing.
         */
        val TIMES = listOf(62.400, 65.100, 61.200, 67.300, 63.800)

        fun lap(index: Int, seconds: Double, validity: LapValidity = LapValidity.CLEAN) = Lap(
            index = index,
            startTNanos = 0L,
            endTNanos = (seconds * 1e9).toLong(),
            distanceM = 1000.0,
            validity = validity,
        )

        fun ours(seconds: List<Double>) = seconds.mapIndexed { i, s -> lap(i, s) }

        fun reference(seconds: List<Double>) =
            seconds.mapIndexed { i, s -> ReferenceLap(number = i + 1, durationSeconds = s) }
    }
}
