package com.trackdaybuddy.core.lap

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.session.Session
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
import kotlin.math.sin

/**
 * Lap detection against a known-exact session.
 *
 * A circle is a poor model of riding, but it is a perfect model for *timing*: the lap
 * length and lap time are known to the digit, so any error the detector introduces has
 * nowhere to hide. Riding realism is not the job here — arithmetic is.
 */
class LapDetectorTest {

    private val originLat = 12.9716
    private val originLon = 77.5946
    private val radiusM = 160.0
    private val lapSeconds = 55.0
    private val lapLengthM = 2 * PI * radiusM

    /** The gate at the circle's start point, across a due-east direction of travel. */
    private fun startFinish(widthM: Double = 30.0, uniDirectional: Boolean = true) = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 90.0,
        widthM = widthM,
        uniDirectional = uniDirectional,
    )

    /**
     * A circular session at 1 Hz, starting on the line and travelling east.
     *
     * [reverse] runs the circle the other way, for the direction test. [stopSeconds]
     * parks the bike on the line for a while, which is the RaceChrono failure mode.
     */
    private fun circle(
        laps: Double,
        reverse: Boolean = false,
        stopSeconds: Int = 0,
        hz: Int = 1,
    ): Session {
        val out = ByteArrayOutputStream()
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val speed = 2 * PI * radiusM / lapSeconds
        val samples = (lapSeconds * laps * hz).toInt()

        LogWriter.create(out).use { w ->
            // Sit on the line first, if asked: no distance covered, gate tripped over and
            // over by position noise. This is what produced a 32-second "best lap" at 5 m.
            for (i in 0 until stopSeconds) {
                val jitterE = if (i % 2 == 0) 0.6 else -0.6
                w.writeGnssFix(
                    tNanos = (i.toDouble() / hz * 1e9).toLong(),
                    latDeg = originLat,
                    lonDeg = originLon + jitterE * lonPerM,
                    altM = 900.0,
                    speedMps = 0.05f,
                    bearingDeg = 90f,
                    horizontalAccuracyM = 6f,
                    speedAccuracyMps = 0.4f,
                    bearingAccuracyDeg = -1f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 20,
                    provider = FixProvider.GNSS,
                )
            }
            for (i in 0 until samples) {
                val t = stopSeconds + i.toDouble() / hz
                val theta = 2 * PI * (i.toDouble() / hz) / lapSeconds * (if (reverse) -1.0 else 1.0)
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
                    speedAccuracyMps = 0.4f,
                    bearingAccuracyDeg = 2f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        val reader = LogReader.open(ByteArrayInputStream(out.toByteArray()))
        return SessionIngest.ingest(reader.records())
    }

    @Test
    fun `five laps of a circle give four timed laps at the right length`() {
        val result = LapDetector.detect(circle(laps = 5.0), startFinish())

        assertEquals(4, result.laps.size, "five crossings bound four complete laps")
        for (lap in result.laps) {
            assertEquals(lapSeconds, lap.durationSeconds, 0.05, "lap ${lap.index} duration")
            assertEquals(lapLengthM, lap.distanceM, 2.0, "lap ${lap.index} distance")
            assertEquals(LapValidity.CLEAN, lap.validity, "lap ${lap.index} validity")
        }
    }

    @Test
    fun `lap times are consistent to well inside the accuracy target`() {
        // The target in handbook/10-product-spec.html is +-0.02 s lap to lap. On a session this
        // regular the detector's own contribution must be far below that, or there is no
        // budget left for the real-world error.
        val laps = LapDetector.detect(circle(laps = 8.0), startFinish()).laps
        val times = laps.map { it.durationSeconds }
        val spread = times.max() - times.min()
        assertTrue(spread < 0.005, "lap-to-lap spread was $spread s, times=$times")
    }

    @Test
    fun `standing on the line does not manufacture laps`() {
        // The RaceChrono failure, reproduced: 40 s parked on the gate with the position
        // jittering across it, then real laps. The parked period must contribute nothing.
        val result = LapDetector.detect(circle(laps = 4.0, stopSeconds = 40), startFinish())

        assertEquals(3, result.laps.size, "only the real laps count; got ${result.laps.map { it.durationSeconds }}")
        for (lap in result.laps) {
            assertEquals(lapSeconds, lap.durationSeconds, 0.05)
        }
        assertTrue(
            result.laps.none { it.durationSeconds < 1.0 },
            "a sub-second lap means the debounce failed",
        )
    }

    @Test
    fun `a one-way gate ignores crossings the wrong way`() {
        val backwards = LapDetector.detect(circle(laps = 5.0, reverse = true), startFinish())
        assertEquals(0, backwards.laps.size, "riding the wrong way through a one-way gate is not a lap")

        val bidirectional = LapDetector.detect(
            circle(laps = 5.0, reverse = true),
            startFinish(uniDirectional = false),
        )
        assertTrue(bidirectional.laps.isNotEmpty(), "a two-way gate should still time it")
    }

    @Test
    fun `a gate narrower than the path still catches it, a gate missed by the path does not`() {
        // Width is a real parameter, not decoration: RaceChrono's 50 m default is
        // nonsense on a 7 m kart track, and too narrow loses laps entirely.
        val narrow = LapDetector.detect(circle(laps = 4.0), startFinish(widthM = 4.0))
        assertEquals(3, narrow.laps.size, "a 4 m gate on a path through its centre still counts")

        // Offset the gate far to the side of where the rider actually goes.
        val offset = startFinish().copy(centerLonDeg = originLon + 0.004)
        val missed = LapDetector.detect(circle(laps = 4.0), offset)
        assertEquals(0, missed.laps.size, "a gate the rider never crosses must produce no laps")
    }

    @Test
    fun `crossing time is solved inside the interval, not snapped to a fix`() {
        // At 1 Hz the rider covers 18 m between fixes. Snapping to the nearest fix would
        // quantise every lap time to whole seconds; the spread test above would pass and
        // the absolute time would still be wrong by up to half a second.
        //
        // Shift the gate a third of the way along the first interval and check the first
        // crossing moves by the matching fraction of a second rather than by 0 or 1.
        val speed = 2 * PI * radiusM / lapSeconds
        val shiftM = speed / 3.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val shifted = startFinish().copy(centerLonDeg = originLon + shiftM * lonPerM)

        val base = LapDetector.detect(circle(laps = 3.0), startFinish()).crossings.first()
        val moved = LapDetector.detect(circle(laps = 3.0), shifted).crossings.first()
        val deltaSeconds = (moved.tNanos - base.tNanos) / 1e9

        assertEquals(1.0 / 3.0, deltaSeconds, 0.02,
            "expected the crossing to move a third of a second, got $deltaSeconds")
    }

    @Test
    fun `a session that never reaches the line reports no laps and says so`() {
        val offset = startFinish().copy(centerLatDeg = originLat + 0.05)
        val result = LapDetector.detect(circle(laps = 3.0), offset)
        assertEquals(0, result.laps.size)
        assertTrue(result.note.isNotBlank(), "a session with no laps must explain itself")
    }
}
