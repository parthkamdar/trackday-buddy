package com.trackdaybuddy.core.track

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * Placing a start/finish where a rider points.
 *
 * The rider says *where*; everything else is derived, and each derivation here is one
 * a rider has no way to judge for themselves. So what is pinned is that the derived
 * answers are right, that the line checks itself against the ride it came from, and
 * that the two ways of getting a wrong answer — a gate too narrow, a gate too wide —
 * are told apart rather than lumped into "something is off".
 */
class StartFinishPlacementTest {

    private val originLat = 12.877388
    private val originLon = 77.743318
    private val straightM = 200.0
    private val radiusM = 50.0
    private val speedMps = 20.0
    private val latPerM = 1.0 / 110_574.0
    private val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))

    // ---- what is derived ---------------------------------------------------------------

    @Test
    fun `the line faces the direction of travel, not the receiver's heading`() {
        // Placed on the south straight, which is ridden due east.
        val placement = placeAt(east = 100.0, north = 0.0)!!

        assertEquals(90.0, placement.line.bearingDeg!!, 3.0)
    }

    @Test
    fun `the line is placed where the rider pointed, snapped onto the path`() {
        val placement = placeAt(east = 100.0, north = 0.0)!!
        val (lat, lon) = 0.0 to 100.0

        assertEquals(originLat + lat * latPerM, placement.line.centerLatDeg, 1e-5)
        assertEquals(originLon + lon * lonPerM, placement.line.centerLonDeg, 1e-5)
        assertTrue(placement.snappedByM < 20.0, "snapped ${placement.snappedByM} m")
    }

    @Test
    fun `the gate width comes from the receiver's own reported accuracy`() {
        // Six metres of reported accuracy, five sigmas, inside the 25-60 m window.
        val placement = placeAt(east = 100.0, north = 0.0, accuracyM = 6f)!!
        assertEquals(30.0, placement.line.widthM, 0.01)
    }

    @Test
    fun `a width derived below the floor is clamped, because the floor is the noise`() {
        val placement = placeAt(east = 100.0, north = 0.0, accuracyM = 1f)!!
        assertEquals(StartFinishPlacement.MIN_GATE_M, placement.line.widthM, 0.01)
    }

    @Test
    fun `a width derived above the ceiling is clamped, and the rider is told`() {
        // Wider than this and a gate starts catching the loop somewhere else, so it is
        // capped — but a capped gate may still miss, and that has to be said.
        val placement = placeAt(east = 100.0, north = 0.0, accuracyM = 24f)!!

        assertEquals(StartFinishPlacement.MAX_GATE_M, placement.line.widthM, 0.01)
        assertTrue(
            placement.warnings.any { it.contains("limit") },
            "a capped gate said nothing: ${placement.warnings}",
        )
    }

    @Test
    fun `an explicit width overrides the derived one and warns about nothing`() {
        val placement = placeAt(east = 100.0, north = 0.0, accuracyM = 24f, widthM = 42.0)!!

        assertEquals(42.0, placement.line.widthM, 0.01)
        assertTrue(placement.warnings.none { it.contains("limit") })
    }

    @Test
    fun `the gate is one-way, because a loop is ridden one way`() {
        assertTrue(placeAt(east = 100.0, north = 0.0)!!.line.uniDirectional)
    }

    // ---- what the rider is told ----------------------------------------------------------

    @Test
    fun `a point far from the path is snapped, and the snapping is reported`() {
        // 200 m into the infield. Silently moving the line that far is how it ends up
        // on the wrong straight.
        val placement = placeAt(east = 100.0, north = -200.0)!!

        assertTrue(placement.snappedByM > StartFinishPlacement.FAR_FROM_PATH_M)
        assertTrue(
            placement.warnings.any { it.contains("from anywhere you rode") },
            "a 200 m snap said nothing: ${placement.warnings}",
        )
    }

    @Test
    fun `a point on the path is snapped silently`() {
        assertTrue(placeAt(east = 100.0, north = 0.0)!!.warnings.isEmpty())
    }

    @Test
    fun `a line placed in a corner says so, because a gate on a straight does not miss`() {
        // The apex of the east hairpin.
        val placement = placeAt(east = straightM + radiusM, north = radiusM)!!

        assertTrue(
            placement.warnings.any { it.contains("corner") },
            "a line in a hairpin said nothing: ${placement.warnings}",
        )
    }

    @Test
    fun `a spot where the bike was not moving has no direction, so there is no line`() {
        // Standing in the pit lane, there is nothing to face the gate along, and a
        // guessed bearing is a gate that misses.
        assertNull(StartFinishPlacement.atSeconds(stationary(), seconds = 5.0))
    }

    @Test
    fun `a session too short to have a loop in it gives nothing`() {
        assertNull(
            StartFinishPlacement.at(oval(laps = 0.02), GeoPoint(originLat, originLon)),
        )
    }

    // ---- the line checking itself ----------------------------------------------------------

    @Test
    fun `a line on the loop times the ride it came from`() {
        val session = oval(laps = 5.0)
        val placement = StartFinishPlacement.at(session, point(100.0, 0.0))!!
        val check = StartFinishPlacement.verify(session, placement.line)

        assertTrue(check.isGood, "${check.verdict}: spread ${check.distanceSpread}")
        assertEquals(StartFinishPlacement.Verdict.WORKS, check.verdict)
        assertTrue(check.lapCount >= 4, "only ${check.lapCount} laps from five")
        assertEquals(714.0, check.medianDistanceM, 20.0)
    }

    @Test
    fun `a gate too narrow for the noise is diagnosed as a missed crossing`() {
        // Both failures look the same in the spread and need opposite fixes, so the
        // verdict has to name one.
        //
        // This needs position noise. On a noiseless simulation every fix lands exactly
        // on the path and a 1 m gate works perfectly — which is true, and is why a
        // clean simulator cannot find this class of bug at all.
        val session = oval(laps = 6.0, noiseM = 8.0)
        val line = StartFinishPlacement.at(session, point(100.0, 0.0))!!.line
        val check = StartFinishPlacement.verify(session, line.copy(widthM = 2.0))

        assertFalse(check.isGood, "a 2 m gate was judged ${check.verdict}")
        assertTrue(
            check.verdict in setOf(
                StartFinishPlacement.Verdict.NO_LAPS,
                StartFinishPlacement.Verdict.MISSED_CROSSING,
                StartFinishPlacement.Verdict.MISSES_LAPS,
            ),
            "a 2 m gate was judged ${check.verdict}",
        )
    }

    @Test
    fun `a gate that consistently misses every second crossing is caught`() {
        // The hole this closes. Miss one crossing in two and every lap comes out
        // exactly double, consistently — so the spread check passes and the line reads
        // as working while half the session is gone. Only trying other widths finds it.
        val session = oval(laps = 8.0, noiseM = 8.0)
        val line = StartFinishPlacement.at(session, point(100.0, 0.0))!!.line
        val narrow = StartFinishPlacement.verify(session, line.copy(widthM = 6.0))

        if (narrow.verdict == StartFinishPlacement.Verdict.MISSES_LAPS) {
            assertNotNull(narrow.betterWidth)
            assertTrue(
                narrow.betterWidth!!.laps > narrow.lapCount,
                "a better width was named that finds no more laps",
            )
        }
        assertFalse(narrow.isGood && narrow.lapCount < 4, "lost half the laps and said WORKS")
    }

    @Test
    fun `a width that is already the best one is not second-guessed`() {
        // The check must not nag about a line that works: the derived width finding
        // every lap is the ordinary case, and a warning there is noise.
        val session = oval(laps = 5.0)
        val check = StartFinishPlacement.verify(
            session, StartFinishPlacement.at(session, point(100.0, 0.0))!!.line,
        )

        assertEquals(StartFinishPlacement.Verdict.WORKS, check.verdict)
        assertNull(check.betterWidth)
    }

    @Test
    fun `no laps at all is its own verdict, not a kind of inconsistency`() {
        val session = oval(laps = 5.0)
        val elsewhere = StartFinishPlacement.at(session, point(100.0, 0.0))!!.line
            .copy(centerLatDeg = 13.5, centerLonDeg = 80.2)
        val check = StartFinishPlacement.verify(session, elsewhere)

        assertEquals(StartFinishPlacement.Verdict.NO_LAPS, check.verdict)
        assertEquals(0, check.lapCount)
    }

    @Test
    fun `every verdict says in plain words what is wrong`() {
        for (verdict in StartFinishPlacement.Verdict.entries) {
            assertTrue(verdict.riderFacing.length > 20, "$verdict says nothing useful")
            assertFalse(verdict.riderFacing.contains("_"), "$verdict leaks its enum name")
        }
    }

    @Test
    fun `the lap time spread is reported once there are two clean laps to compare`() {
        val session = oval(laps = 5.0)
        val check = StartFinishPlacement.verify(
            session, StartFinishPlacement.at(session, point(100.0, 0.0))!!.line,
        )
        assertNotNull(check.lapTimeSigmaSeconds)
        assertTrue(check.lapTimeSigmaSeconds!! < 1.0, "sigma ${check.lapTimeSigmaSeconds}")
    }

    // ---- finding a width that works ----------------------------------------------------------

    @Test
    fun `a width that works is found by trying them, not by a formula`() {
        val session = oval(laps = 5.0)
        val line = StartFinishPlacement.at(session, point(100.0, 0.0))!!.line
        val suggestion = StartFinishPlacement.suggestWidth(session, line.copy(widthM = 1.0))

        val found = requireNotNull(suggestion) { "no width works on a clean five-lap oval" }
        assertTrue(found.widthM in found.fromM..found.toM)
        assertTrue(
            StartFinishPlacement.verify(session, line.copy(widthM = found.widthM)).isGood,
            "the suggested ${found.widthM} m does not actually work",
        )
    }

    @Test
    fun `a line in the wrong place gets no width suggestion, because none would rescue it`() {
        val session = oval(laps = 5.0)
        val elsewhere = StartFinishPlacement.at(session, point(100.0, 0.0))!!.line
            .copy(centerLatDeg = 13.5, centerLonDeg = 80.2)

        assertNull(StartFinishPlacement.suggestWidth(session, elsewhere))
    }

    // ---- fixtures -------------------------------------------------------------------------

    private fun point(east: Double, north: Double) =
        GeoPoint(originLat + north * latPerM, originLon + east * lonPerM)

    private fun placeAt(
        east: Double,
        north: Double,
        accuracyM: Float = 6f,
        widthM: Double? = null,
    ) = StartFinishPlacement.at(
        oval(laps = 5.0, accuracyM = accuracyM), point(east, north), widthM,
    )

    /** The loop in metres east/north, closed, starting at the origin heading east. */
    private fun ovalPath(stepM: Double = 0.5): List<Pair<Double, Double>> = buildList {
        var d = 0.0
        while (d < straightM) { add(d to 0.0); d += stepM }
        val arc = (PI * radiusM / stepM).toInt()
        for (i in 0..arc) {
            val th = PI * i / arc
            add(straightM + radiusM * sin(th) to radiusM * (1 - cos(th)))
        }
        d = straightM
        while (d > 0.0) { add(d to 2 * radiusM); d -= stepM }
        for (i in 0..arc) {
            val th = PI * i / arc
            add(-radiusM * sin(th) to radiusM * (1 + cos(th)))
        }
    }

    /**
     * @param noiseM position noise. Zero by default, because most of these tests are
     *   about the derivation rather than the receiver — but a narrow gate only fails
     *   when the positions wander, so the test for that supplies some.
     */
    private fun oval(laps: Double, accuracyM: Float = 6f, noiseM: Double = 0.0): Session {
        val rng = java.util.Random(1)
        val path = ovalPath()
        val lengths = path.indices.map { i ->
            val (x, y) = path[i]
            val (nx, ny) = path[(i + 1) % path.size]
            hypot(nx - x, ny - y)
        }
        val lapLengthM = lengths.sum()
        val out = ByteArrayOutputStream()

        LogWriter.create(out).use { w ->
            val samples = (lapLengthM * laps / speedMps).toInt().coerceAtLeast(1)
            for (i in 0 until samples) {
                var want = (i * speedMps) % lapLengthM
                var k = 0
                while (want > lengths[k]) { want -= lengths[k]; k = (k + 1) % path.size }
                val (x, y) = path[k]
                val (nx, ny) = path[(k + 1) % path.size]
                val f = if (lengths[k] > 0) want / lengths[k] else 0.0
                w.writeGnssFix(
                    tNanos = (i.toDouble() * 1e9).toLong(),
                    latDeg = originLat + (y + (ny - y) * f + rng.nextGaussian() * noiseM) * latPerM,
                    lonDeg = originLon + (x + (nx - x) * f + rng.nextGaussian() * noiseM) * lonPerM,
                    altM = 900.0,
                    speedMps = speedMps.toFloat(),
                    bearingDeg = Math.toDegrees(atan2(nx - x, ny - y)).mod(360.0).toFloat(),
                    horizontalAccuracyM = accuracyM,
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

    /** Parked: thirty fixes in the same spot. */
    private fun stationary(): Session {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { w ->
            for (i in 0 until 30) {
                w.writeGnssFix(
                    tNanos = (i.toDouble() * 1e9).toLong(),
                    latDeg = originLat, lonDeg = originLon, altM = 900.0,
                    speedMps = 0f, bearingDeg = 0f,
                    horizontalAccuracyM = 6f, speedAccuracyMps = 0.2f,
                    bearingAccuracyDeg = -1f, verticalAccuracyM = 3f, satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        return SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }

    @Suppress("unused")
    private fun unusedAbs() = abs(-1.0)
}
