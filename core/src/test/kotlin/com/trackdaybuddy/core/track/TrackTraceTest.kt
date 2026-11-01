package com.trackdaybuddy.core.track

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin

/**
 * Stage 8 over a whole session: every fix of every lap, placed on the track.
 *
 * The session is a circle at a constant speed, so the right answer is arithmetic — a
 * lap is `2πR` long and `55 s` round, and a third of the lap took a third of the time.
 * Anything the projection or the unwrapping gets wrong shows up as a number that is
 * not a third.
 */
class TrackTraceTest {

    private val originLat = 12.9716
    private val originLon = 77.5946
    private val radiusM = 160.0
    /**
     * Deliberately not a whole number of seconds.
     *
     * At 1 Hz a lap of exactly 55 s puts every line crossing exactly on a fix, which
     * is the one case where the unwrapping and the sub-sample crossing times do not
     * matter. Real laps never do that, so neither does this one.
     */
    private val lapSeconds = 55.3
    private val lapLengthM = 2 * PI * radiusM

    @Test
    fun `every fix of a clean lap lands on the centreline`() {
        val trace = trace(laps = 4.0)

        assertTrue(trace.laps.isNotEmpty(), "no laps traced: ${trace.note}")
        for (lap in trace.laps) {
            val worst = lap.points.maxOf { abs(it.nM) }
            assertTrue(worst < 2.0, "lap ${lap.lapIndex} strayed ${worst} m off its own centreline")
        }
    }

    @Test
    fun `s runs from zero to the lap length and never goes backwards`() {
        val trace = trace(laps = 4.0)

        for (lap in trace.laps) {
            // Within one fix of the line: the crossing is solved between fixes, and
            // the first fix of the lap lands wherever the receiver happened to sample.
            val firstFixSpacing = lapLengthM / lapSeconds
            assertTrue(
                abs(lap.points.first().sM) < firstFixSpacing,
                "lap ${lap.lapIndex} started ${lap.points.first().sM} m from the line",
            )
            assertTrue(
                lap.points.zipWithNext().all { (a, b) -> b.sM >= a.sM },
                "lap ${lap.lapIndex} went backwards along the track",
            )
            // The last fix of a lap falls just before the line, up to one second of
            // riding short of a full lap at 1 Hz.
            assertEquals(
                lapLengthM, lap.points.last().sM, 1.1 * lapLengthM / lapSeconds,
                "lap ${lap.lapIndex} did not cover a lap's worth of track",
            )
        }
    }

    @Test
    fun `crossing the line mid-lap does not wind s back to zero`() {
        // Without unwrapping, the fix after the start/finish line reads s ≈ 0 while the
        // one before reads s ≈ 1005, and every interpolation after it runs backwards.
        // This is the failure the unwrap exists for and it is invisible on a lap that
        // happens to start exactly on a fix.
        val trace = trace(laps = 4.0)
        val lap = trace.laps.first()

        val drops = lap.points.zipWithNext().count { (a, b) -> b.sM < a.sM - 1.0 }
        assertEquals(0, drops, "s fell back $drops times inside one lap")
    }

    @Test
    fun `the time at a distance is interpolated between fixes`() {
        val trace = trace(laps = 4.0)
        val lap = trace.laps.first()

        // Constant speed, so reaching a quarter of the lap takes a quarter of the time.
        val quarter = lap.timeAt(lapLengthM / 4)
        assertTrue(quarter != null, "a quarter of the way round was not reached")
        assertEquals(lap.startSeconds + lapSeconds / 4, quarter!!, 0.5)
    }

    @Test
    fun `a distance the lap never reached has no time`() {
        val lap = trace(laps = 4.0).laps.first()
        assertNull(lap.timeAt(lapLengthM * 2))
        assertNull(lap.timeAt(-10.0))
    }

    @Test
    fun `speed is available along the lap`() {
        val lap = trace(laps = 4.0).laps.first()
        val expected = lapLengthM / lapSeconds
        assertEquals(expected, lap.speedAt(lapLengthM / 3)!!, 0.5)
    }

    @Test
    fun `sector times add up to the lap time`() {
        val trace = trace(laps = 4.0)
        val boundaries = listOf(
            SectorBoundary(0.0, "start/finish"),
            SectorBoundary(lapLengthM / 3, "third"),
            SectorBoundary(2 * lapLengthM / 3, "two thirds"),
        )
        val times = SectorTiming.analyse(trace, boundaries)

        assertTrue(times != null, "no sector times")
        for (split in times!!.splits) {
            assertEquals(3, split.sectorSeconds.size)
            assertEquals(lapSeconds, split.totalSeconds, 0.6, "lap ${split.lapIndex}")
            // Constant speed round a circle: every third takes a third of the lap.
            for (sector in split.sectorSeconds) {
                assertEquals(lapSeconds / 3, sector, 0.5)
            }
        }
    }

    @Test
    fun `the theoretical best is the sum of the best sectors and is never slower than the best lap`() {
        val trace = trace(laps = 5.0)
        val times = SectorTiming.analyse(
            trace,
            listOf(SectorBoundary(0.0, "s/f"), SectorBoundary(lapLengthM / 2, "half")),
        )!!

        assertEquals(times.bestPerSector.sum(), times.theoreticalBestSeconds, 1e-9)
        assertTrue(
            times.theoreticalBestSeconds <= times.bestLap!!.totalSeconds + 1e-9,
            "a lap made of the best pieces cannot be slower than the best whole lap",
        )
    }

    @Test
    fun `loss against the best is zero for the lap that set it`() {
        val trace = trace(laps = 5.0)
        val times = SectorTiming.analyse(
            trace,
            listOf(SectorBoundary(0.0, "s/f"), SectorBoundary(lapLengthM / 2, "half")),
        )!!

        for (sectorIndex in times.bestPerSector.indices) {
            val owner = times.splits.minByOrNull { it.sectorSeconds[sectorIndex] }!!
            assertEquals(0.0, times.lossAgainstBest(owner.lapIndex)!![sectorIndex], 1e-9)
        }
    }

    @Test
    fun `no boundaries means no sector times rather than one big sector`() {
        assertNull(SectorTiming.analyse(trace(laps = 4.0), emptyList()))
    }

    @Test
    fun `a session on another track is refused rather than projected`() {
        // The same ride, measured against a centreline a kilometre away. Every fix is
        // far off it, and a confident `s` here would time a Bangalore session against
        // a circuit in another city.
        val session = circle(laps = 4.0)
        val laps = LapDetector.detect(session, startFinish())
        val elsewhere = TrackFrame.of(
            TrackGeometry.circle(radiusM).map { it + com.trackdaybuddy.core.geo.Vec3(1000.0, 0.0, 0.0) },
        )!!
        val trace = TrackTraceBuilder.build(session, laps, elsewhere)

        assertTrue(trace.laps.isEmpty(), "a ride a kilometre away was traced anyway")
        assertTrue(trace.note.contains("off the centreline"), "note was '${trace.note}'")
    }

    /** The circle's own centreline, in the session's ENU frame. */
    private fun trace(laps: Double): TrackTrace {
        val session = circle(laps)
        val detected: LapSet = LapDetector.detect(session, startFinish())
        val centreline = (0..360).map { i ->
            val theta = 2 * PI * i / 360
            session.frame.toEnu(
                GeoPoint(
                    originLat + radiusM * (1 - cos(theta)) / 110_574.0,
                    originLon + radiusM * sin(theta) / (111_320.0 * cos(Math.toRadians(originLat))),
                ),
            )
        }
        val frame = TrackFrame.of(centreline, startFinish = centreline.first())!!
        return TrackTraceBuilder.build(session, detected, frame)
    }

    private fun startFinish() = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 90.0,
        widthM = 30.0,
        uniDirectional = true,
    )

    private fun circle(laps: Double): Session {
        val out = ByteArrayOutputStream()
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val speed = lapLengthM / lapSeconds
        val samples = (lapSeconds * laps).toInt()

        LogWriter.create(out).use { w ->
            for (i in 0 until samples) {
                val theta = 2 * PI * i / lapSeconds
                w.writeGnssFix(
                    tNanos = (i.toDouble() * 1e9).toLong(),
                    latDeg = originLat + radiusM * (1 - cos(theta)) * latPerM,
                    lonDeg = originLon + radiusM * sin(theta) * lonPerM,
                    altM = 900.0,
                    speedMps = speed.toFloat(),
                    bearingDeg = (Math.toDegrees(theta) % 360.0).toFloat(),
                    horizontalAccuracyM = 6f,
                    speedAccuracyMps = 0.4f,
                    bearingAccuracyDeg = 2f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        return SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }
}
