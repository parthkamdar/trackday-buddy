package com.trackdaybuddy.replay

import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path
import kotlin.math.abs

/**
 * What a GNSS outage costs a lap time, depending on where it falls.
 *
 * Run as a controlled experiment on 2026-12-05 because the question could not be
 * settled from recorded rides. `DebriefBuilder` marks a lap unclean when **any** gap
 * starts anywhere inside it — `spansGap = gaps.any { it.afterTNanos in start until end }`
 * — and on the 2026-12-05 Aruani sessions that condemned 17 laps to catch the 3 that
 * were actually wrong. Fourteen of the seventeen matched RaceChrono to under 200 ms.
 *
 * The real data also carried a clue: S3's two worst laps were **−1199 ms and +1224 ms**,
 * summing to +25 ms. That is not two bad laps. That is one crossing misplaced, with the
 * laps either side absorbing it equally. These tests reproduce that signature from a
 * generator whose true lap times are known by construction, so the mechanism is
 * demonstrated rather than inferred.
 *
 * **The finding: where the gap falls is everything.** Mid-lap costs nothing at all. On a
 * crossing it moves that crossing, and the error grows with the outage — ±88 ms at 12 s,
 * ±250 ms at 20 s, ±7.7 s at 30 s — while the pair of laps always sums correctly.
 *
 * That finding is now the rule: [com.trackdaybuddy.core.lap.Lap.boundarySpanIntervals]
 * decides whether a lap time is comparable, and
 * [com.trackdaybuddy.core.lap.Lap.interiorGapSeconds] is reported without excluding
 * anything. The last test here is the regression guard for it.
 */
class TrackLapGapTest {

    private fun track(): TrackDefinition? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val f = File(dir, "tracks/aruani-grid.tdbtrack")
            if (f.isFile) return TrackDefinition.fromJson(f.readText())
            dir = dir.parentFile
        }
        return null
    }

    /** Detected laps from a generated ride, with the outage placed at [gap]. */
    private fun detect(dir: Path, name: String, gap: ClosedFloatingPointRange<Double>?): LapSet {
        val t = track()!!
        val file = File(dir.toFile(), "$name.tdblog")
        TrackLapSession.write(file, t, laps = 6, seed = 1, positionNoiseM = NOISE_M, gapSeconds = gap)
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        return LapDetector.detect(session, t.startFinish!!, TrackFrame.of(t, session.frame))
    }

    /** Lap durations in seconds, from a generated ride. */
    private fun laps(dir: Path, name: String, gap: ClosedFloatingPointRange<Double>?): List<Double> =
        detect(dir, name, gap).laps.map { it.durationSeconds }

    @Test
    fun `an outage between crossings costs the lap time nothing`(@TempDir dir: Path) {
        assumeTrue(track() != null, "aruani-grid.tdbtrack not found")
        val base = laps(dir, "base", null)
        assumeTrue(base.size >= 4, "generator produced too few laps to test")
        for (seconds in listOf(12.0, 20.0)) {
            val withGap = laps(dir, "mid$seconds", MID_LAP..(MID_LAP + seconds))
            assertEquals(base.size, withGap.size, "a mid-lap outage of ${seconds}s lost a lap")
            for (i in base.indices) {
                assertEquals(
                    base[i], withGap[i], 1e-6,
                    "lap ${i + 1} moved for a ${seconds}s outage that was nowhere near a crossing",
                )
            }
        }
    }

    @Test
    fun `an outage on a crossing moves that crossing, and only that crossing`(@TempDir dir: Path) {
        assumeTrue(track() != null, "aruani-grid.tdbtrack not found")
        val base = laps(dir, "base", null)
        assumeTrue(base.size >= 4, "generator produced too few laps to test")
        val withGap = laps(dir, "cross", AT_CROSSING..(AT_CROSSING + 20.0))
        assertEquals(base.size, withGap.size)

        val moved = base.indices.filter { abs(base[it] - withGap[it]) > 1e-6 }
        assertEquals(
            2, moved.size,
            "expected exactly the two laps either side of one crossing to move, got $moved",
        )
        assertEquals(moved[0] + 1, moved[1], "the two laps that moved are not adjacent: $moved")

        // The load-bearing one. A misplaced crossing takes from one lap and gives to the
        // next, so the pair is still right even though neither lap is — which is why a
        // rider sees one lap too long beside one too short, and why the sum is the
        // evidence that nothing was lost.
        val a = moved[0]
        assertEquals(
            base[a] + base[a + 1], withGap[a] + withGap[a + 1], 1e-3,
            "the pair either side of the crossing did not conserve: a lap was lost, not moved",
        )
        assertTrue(
            abs(base[a] - withGap[a]) > 0.1,
            "a 20s outage on the crossing should move it by more than 100 ms",
        )
    }

    @Test
    fun `a gap late in the session leaves every lap time untouched`(@TempDir dir: Path) {
        // Guards the generator rather than the detector: the outage must not disturb
        // the random draws, or two runs differing only in where the gap falls would
        // differ in their noise everywhere after it, and every comparison above would
        // be measuring that instead. See TrackLapSession's burned draws.
        assumeTrue(track() != null, "aruani-grid.tdbtrack not found")
        val base = laps(dir, "base", null)
        assumeTrue(base.size >= 4, "generator produced too few laps to test")
        val late = laps(dir, "late", AFTER_LAST_CROSSING..(AFTER_LAST_CROSSING + 6.0))
        for (i in base.indices) {
            assertEquals(
                base[i], late[i], 1e-9,
                "lap ${i + 1} changed for an outage after every crossing — the gap is " +
                    "shifting the noise sequence, so the other tests here prove nothing",
            )
        }
    }

    @Test
    fun `a mid-lap outage is no longer a reason to exclude a lap`(@TempDir dir: Path) {
        // The regression test for the defect this file was written to measure. Until
        // 2026-12-05 a lap was excluded when any dropout started anywhere inside it, so
        // this exact session — one outage, between two well-placed crossings — lost laps
        // from the comparison whose times the two tests above prove are exact to the
        // nanosecond.
        //
        // What is asserted is that the dropout contributes nothing: the crossings either
        // side are still single-interval, the bike did not stop, no gate was missed. What
        // is deliberately *not* asserted is that such a lap is always clean, because on
        // this fixture it is not: a 20-second outage on a 51-second lap leaves 40 % of the
        // lap unobserved, the chord drawn across it understates the distance badly, and
        // the lap then fails the circuit-distance test honestly. Its *time* is still
        // exact, which is what the first test here measures. The real 2026-12-05 Aruani
        // sessions show the ordinary case: seven laps carrying 2-7 s mid-lap dropouts are
        // clean, and `AruaniPixelLapDetectionTest` pins that.
        assumeTrue(track() != null, "aruani-grid.tdbtrack not found")
        val set = detect(dir, "flag", MID_LAP..(MID_LAP + 20.0))
        val touched = set.laps.filter { it.interiorGapSeconds > 0.0 }
        assertTrue(
            touched.isNotEmpty(),
            "the generator stopped producing a detectable mid-lap outage, so this test " +
                "is passing without exercising anything",
        )
        for (lap in touched) {
            assertEquals(
                1, lap.boundarySpanIntervals,
                "lap ${lap.index}: the outage reached a crossing, so this is not the mid-lap case",
            )
            assertFalse(
                lap.stoppedDuringLap,
                "lap ${lap.index}: a dropout was read as the bike standing still",
            )
            assertFalse(
                lap.containsMissedGate,
                "lap ${lap.index}: a dropout was read as a missed crossing",
            )
        }
    }

    /** Why a lap was excluded, for an assertion message that explains itself. */
    private fun com.trackdaybuddy.core.lap.Lap.reasonForTest(): String = when {
        stoppedDuringLap -> "lap $index stopped ${standstillSeconds}s"
        containsMissedGate -> "lap $index missed gate"
        !boundaryObserved -> "lap $index boundary span $boundarySpanIntervals"
        validity != com.trackdaybuddy.core.lap.LapValidity.CLEAN -> "lap $index $validity"
        else -> "lap $index ok"
    }

    private companion object {
        /** The Note 10's measured accuracy bucket while moving. A flattering test is no test. */
        const val NOISE_M = 8.0

        /** Between two crossings, with room either side for the longest outage tested. */
        const val MID_LAP = 125.0

        /** Straddling the third crossing, which the generator puts near 154 s. */
        const val AT_CROSSING = 148.0

        /** Past the final crossing, so nothing timed can be affected. */
        const val AFTER_LAST_CROSSING = 290.0
    }
}
