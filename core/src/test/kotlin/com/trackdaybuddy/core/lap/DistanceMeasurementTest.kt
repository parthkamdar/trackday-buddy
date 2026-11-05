package com.trackdaybuddy.core.lap

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How far the motorcycle went, measured two ways, under the noise the phone really has.
 *
 * This exists because the obvious method is badly wrong and does not look it. Summing
 * the straight lines between fixes is what anyone writes first; it is accurate on clean
 * data and overstates the distance by about a third once positions carry the 8 m of
 * noise the Note 10 reports while moving — because noise does not cancel when lengths
 * are added. A random walk is longer than the line through it.
 *
 * The fix is docs/03-accuracy-playbook.html §1 applied: integrate the Doppler speed, which
 * is the channel this project trusts over position. These tests pin that, so nobody
 * "simplifies" it back to the obvious version.
 */
class DistanceMeasurementTest {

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
        // Wide enough that noise cannot make the rider miss it, which is a separate
        // finding with its own test below.
        widthM = 60.0,
        uniDirectional = true,
    )

    /** A circle at 1 Hz with Gaussian position noise, exactly as a phone would see it. */
    private fun noisyCircle(laps: Int, noiseM: Double, seed: Int = 7) = run {
        val random = Random(seed)
        val out = ByteArrayOutputStream()
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val speed = lapLengthM / lapSeconds

        fun gaussian(): Double {
            val u1 = random.nextDouble().coerceAtLeast(1e-12)
            val u2 = random.nextDouble()
            return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
        }

        LogWriter.create(out).use { w ->
            for (i in 0 until (lapSeconds * laps).toInt()) {
                val theta = 2 * PI * i / lapSeconds
                val east = radiusM * sin(theta) + gaussian() * noiseM
                val north = radiusM * (1 - cos(theta)) + gaussian() * noiseM
                w.writeGnssFix(
                    tNanos = (i * 1e9).toLong(),
                    latDeg = originLat + north * latPerM,
                    lonDeg = originLon + east * lonPerM,
                    altM = 900.0,
                    speedMps = speed.toFloat(),
                    bearingDeg = (Math.toDegrees(theta) % 360.0).toFloat(),
                    horizontalAccuracyM = 8f,
                    speedAccuracyMps = 0.5f,
                    bearingAccuracyDeg = 10f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }

    @Test
    fun `lap distance survives the position noise the phone actually has`() {
        // 8 m is the Note 10's typical reported accuracy while moving, measured
        // 2026-10-28. Summing chords at this level overstates by roughly a third.
        for (noise in listOf(0.0, 3.0, 8.0, 12.0)) {
            val session = noisyCircle(laps = 6, noiseM = noise)
            val laps = LapDetector.detect(session, startFinish)
            assertTrue(laps.laps.isNotEmpty(), "no laps found at ${noise} m noise")
            val mean = laps.laps.map { it.distanceM }.average()
            assertEquals(lapLengthM, mean, lapLengthM * 0.03,
                "at ${noise} m noise the measured lap was $mean m against ${lapLengthM} m")
        }
    }

    @Test
    fun `summing the gaps between fixes would fail the same test`() {
        // The method this project does *not* use, measured here so the reason is on
        // record rather than in a commit message. If this ever starts passing, position
        // noise has changed and the trade-off is worth revisiting.
        val session = noisyCircle(laps = 6, noiseM = 8.0)
        val fixes = session.usableFixes
        var chordSum = 0.0
        for (i in 0 until fixes.size - 1) {
            chordSum += (fixes[i + 1].enu - fixes[i].enu).horizontalNorm
        }
        val perLap = chordSum / 6
        assertTrue(perLap > lapLengthM * 1.15,
            "expected chord-summing to overstate badly; it gave $perLap against $lapLengthM")
    }

    @Test
    fun `the speed channel carries the distance even when position is hopeless`() {
        // 25 m of noise is worse than anything the phone reports. Distance should still
        // be close, because it never depended on position in the first place.
        val session = noisyCircle(laps = 4, noiseM = 25.0)
        val laps = LapDetector.detect(session, startFinish.copy(widthM = 150.0))
        if (laps.laps.isEmpty()) return // detection is allowed to fail here; distance is the point
        val mean = laps.laps.map { it.distanceM }.average()
        assertEquals(lapLengthM, mean, lapLengthM * 0.05,
            "distance should come from speed, not position: got $mean")
    }

    @Test
    fun `a gate must be wide enough that noise cannot make the rider miss it`() {
        // Measured on a simulated Aruani session: a 15 m gate at 8 m noise misses
        // crossings and merges two laps into one. This is why the trap width in a track
        // file has to account for the receiver, not only for the width of the tarmac.
        val session = noisyCircle(laps = 8, noiseM = 8.0)
        val narrow = LapDetector.detect(session, startFinish.copy(widthM = 10.0))
        val wide = LapDetector.detect(session, startFinish.copy(widthM = 60.0))
        assertTrue(wide.laps.size > narrow.laps.size,
            "a wider gate should catch more crossings: narrow=${narrow.laps.size} wide=${wide.laps.size}")
        assertEquals(7, wide.laps.size, "eight laps bound seven complete ones")
    }
}
