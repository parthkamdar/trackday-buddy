package com.trackdaybuddy.core.lap

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * The test that matters here is not "does it produce numbers" but **"does it point at
 * the right part of the track"**.
 *
 * So the session below is a circle ridden at constant speed except for one arc of one
 * lap, where the rider slows by a known amount for a known stretch. The analysis has to
 * find that stretch and no other. A plausible-looking delta trace that points somewhere
 * else would be worse than none, because a rider would go and work on the wrong corner.
 */
class MicroSectorsTest {

    private val originLat = 12.9716
    private val originLon = 77.5946
    private val radiusM = 160.0
    private val lapSeconds = 55.0
    private val lapLengthM = 2 * PI * radiusM

    private val startFinish = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 90.0,
        widthM = 30.0,
        uniDirectional = true,
    )

    /**
     * A circle at 10 Hz, with one arc of one lap ridden slowly.
     *
     * 10 Hz rather than 1 Hz on purpose: this is about whether the slicing maths finds
     * the right place, and at 1 Hz a fix every 18 m against a 5 m slice would mean the
     * test was measuring interpolation instead. The 1 Hz case is covered by
     * [handles the real one-hertz sampling rate].
     */
    private fun circle(
        laps: Int,
        hz: Int = 10,
        slowLap: Int = -1,
        slowFromFraction: Double = 0.0,
        slowToFraction: Double = 0.0,
        slowFactor: Double = 1.0,
    ): Session {
        val out = ByteArrayOutputStream()
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val baseSpeed = lapLengthM / lapSeconds

        LogWriter.create(out).use { w ->
            var t = 0.0
            var distance = 0.0
            val dt = 1.0 / hz
            val totalDistance = lapLengthM * laps
            while (distance < totalDistance) {
                val lapNumber = (distance / lapLengthM).toInt() + 1
                val fractionThroughLap = (distance % lapLengthM) / lapLengthM
                val slow = lapNumber == slowLap &&
                    fractionThroughLap >= slowFromFraction &&
                    fractionThroughLap < slowToFraction
                val speed = if (slow) baseSpeed * slowFactor else baseSpeed

                val theta = 2 * PI * (distance % lapLengthM) / lapLengthM
                val east = radiusM * sin(theta)
                val north = radiusM * (1 - cos(theta))
                w.writeGnssFix(
                    tNanos = (t * 1e9).toLong(),
                    latDeg = originLat + north * latPerM,
                    lonDeg = originLon + east * lonPerM,
                    altM = 900.0,
                    speedMps = speed.toFloat(),
                    bearingDeg = (Math.toDegrees(theta) % 360.0).toFloat(),
                    horizontalAccuracyM = 6f,
                    speedAccuracyMps = 0.3f,
                    bearingAccuracyDeg = 2f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
                distance += speed * dt
                t += dt
            }
        }
        return SessionIngest.ingest(
            LogReader.open(ByteArrayInputStream(out.toByteArray())).records(),
        )
    }

    private fun analyse(session: Session): SectorAnalysis? =
        MicroSectors.analyse(session, LapDetector.detect(session, startFinish))

    @Test
    fun `slices are derived from the lap, not from a constant`() {
        val analysis = analyse(circle(laps = 4))
        assertNotNull(analysis)
        analysis!!
        // 1005 m / 200 target slices is about 5 m, which is the floor. A kart track
        // lands on the floor; a full circuit would land between the bounds.
        assertTrue(analysis.sliceLengthM in MicroSectors.MIN_SLICE_M..MicroSectors.MAX_SLICE_M,
            "slice length ${analysis.sliceLengthM} m outside the derived bounds")
        assertEquals(lapLengthM, analysis.lapLengthM, 5.0)
        assertEquals(analysis.lapLengthM, analysis.sliceCount * analysis.sliceLengthM, 1.0)
    }

    @Test
    fun `it finds the stretch where the rider actually lost time`() {
        // Lap 2 ridden at 70% speed from 40% to 55% of the way round: roughly 400 m to
        // 555 m along a 1005 m lap.
        val analysis = analyse(
            circle(laps = 4, slowLap = 2, slowFromFraction = 0.40, slowToFraction = 0.55, slowFactor = 0.7),
        )
        assertNotNull(analysis)
        analysis!!

        val slowLap = analysis.splits.first { it.lapIndex == 2 }
        val worst = analysis.worstLosses(slowLap.lapIndex, limit = 1).single()

        assertTrue(worst.startM in 350.0..430.0,
            "loss should begin near 400 m, reported ${worst.description}")
        assertTrue(worst.endM in 520.0..610.0,
            "loss should end near 555 m, reported ${worst.description}")

        // 15% of a 1005 m lap is 150.8 m. At 18.28 m/s that stretch takes 8.25 s; at
        // 70% of that speed it takes 11.79 s. So the loss is 3.54 s, and the analysis
        // has to recover it from timestamps alone.
        assertEquals(3.54, worst.secondsLost, 0.25,
            "time lost should match the slowdown that was ridden")
    }

    @Test
    fun `the reference lap is the rider's own best, and loses nothing to itself`() {
        val analysis = analyse(
            circle(laps = 4, slowLap = 3, slowFromFraction = 0.1, slowToFraction = 0.3, slowFactor = 0.8),
        )!!
        assertTrue(analysis.referenceLapIndex != 3, "the slow lap must not be the reference")
        assertTrue(analysis.worstLosses(analysis.referenceLapIndex).isEmpty(),
            "a lap cannot lose time to itself")
        assertEquals(0.0, analysis.cumulativeDelta(analysis.referenceLapIndex).last(), 1e-9)
    }

    @Test
    fun `cumulative delta at the end of a lap matches its lap time difference`() {
        // The slice-by-slice story must add up to the number on the lap board, or one of
        // them is lying and a rider has no way to tell which.
        val analysis = analyse(
            circle(laps = 4, slowLap = 2, slowFromFraction = 0.4, slowToFraction = 0.55, slowFactor = 0.7),
        )!!
        val reference = analysis.reference
        for (split in analysis.splits) {
            val expected = split.totalSeconds - reference.totalSeconds
            val actual = analysis.cumulativeDelta(split.lapIndex).last()
            assertEquals(expected, actual, 0.02,
                "lap ${split.lapIndex}: slices sum to $actual but the lap was $expected slower")
        }
    }

    @Test
    fun `theoretical best is no slower than the best lap, and no faster than reality allows`() {
        val analysis = analyse(
            circle(laps = 5, slowLap = 2, slowFromFraction = 0.2, slowToFraction = 0.4, slowFactor = 0.75),
        )!!
        val bestActual = analysis.splits.minOf { it.totalSeconds }
        assertTrue(analysis.theoreticalBestSeconds <= bestActual + 1e-6,
            "a lap made of best slices cannot be slower than the best whole lap")
        // On a constant-speed circle there is almost nothing to gain, so it must not
        // invent a wildly faster lap out of noise.
        assertTrue(analysis.theoreticalBestSeconds > bestActual - 2.0,
            "theoretical best ${analysis.theoreticalBestSeconds} is implausibly far below $bestActual")
    }

    @Test
    fun `handles the real one-hertz sampling rate`() {
        // The rate the phone actually gives. Slices are shorter than the gap between
        // fixes, so this is as much a test of the interpolation as of the slicing.
        val analysis = analyse(
            circle(laps = 5, hz = 1, slowLap = 3, slowFromFraction = 0.5, slowToFraction = 0.7, slowFactor = 0.6),
        )
        assertNotNull(analysis, "1 Hz must still produce an analysis")
        analysis!!
        val worst = analysis.worstLosses(3, limit = 1).single()
        assertTrue(worst.startM in 420.0..600.0,
            "even at 1 Hz the loss should land near 500 m, reported ${worst.description}")
        assertTrue(worst.secondsLost > 2.0, "the loss should be found, got ${worst.secondsLost}")
    }

    @Test
    fun `fewer than two clean laps produces nothing rather than a guess`() {
        assertEquals(null, analyse(circle(laps = 1)), "one crossing cannot be compared with anything")
    }
}
