package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.SuppressionReason
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackPoint
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin

/**
 * The stages, wired once.
 *
 * There are three callers — the phone, `tdb debrief` and `tdb corners` — and the whole
 * point of this class is that they cannot drift apart. So what is pinned here is not
 * the arithmetic of any stage (each has its own tests) but the **shape of the wiring**:
 * that a missing centreline degrades rather than fails, that a session with no laps
 * still comes back with an explanation, and that nothing is silently skipped.
 */
class DebriefPipelineTest {

    private val originLat = 12.9716
    private val originLon = 77.5946

    @Test
    fun `a full track gives every stage`() {
        val result = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline())

        assertNotNull(result.frame)
        assertNotNull(result.segmentation)
        assertNotNull(result.trace)
        assertNotNull(result.sectors)
        assertTrue(result.laps.cleanLaps.isNotEmpty(), "no clean laps: ${result.laps.note}")
        assertTrue(result.table.rows.isNotEmpty(), "the corner table is empty")
    }

    @Test
    fun `a track with no centreline still times laps, and says what is missing`() {
        // A rider who has placed a start/finish but never had the track learned gets
        // lap times. Returning nothing, or a debrief that silently omits corners,
        // would both be worse.
        val result = DebriefPipeline.run(circle(laps = 5.0), trackWithoutCentreline())

        assertNull(result.frame)
        assertNull(result.trace)
        assertTrue(result.laps.laps.isNotEmpty(), "laps were lost with the centreline")
        assertTrue(
            result.limitations.any { it.contains("centreline") },
            "nothing explains the missing corners: ${result.limitations}",
        )
    }

    @Test
    fun `a track with no start finish line gets no laps, and still gets a ride`() {
        // Two rules at once, and they used to be in conflict.
        //
        // P6: a start/finish is never inferred. Inventing one produces entirely
        // plausible lap times measured from the wrong place, and nothing downstream
        // could detect it. So there are no laps, and there is no guess.
        //
        // ADR 0010: the ride still happened. Returning null here is what made two
        // commutes holding 700,000 good records each read on the phone as if the
        // capture had failed.
        val noLine = trackWithCentreline().copy(startFinish = null)
        val result = DebriefPipeline.run(circle(laps = 5.0), noLine)

        assertTrue(result.laps.laps.isEmpty(), "a lap was invented without a line")
        assertTrue(
            result.limitations.any { it.contains("start/finish") },
            "nothing told the rider why there are no laps: ${result.limitations}",
        )
        assertTrue(
            result.digest.distanceM is com.trackdaybuddy.core.metric.Metric.Known,
            "the ride was measured away along with the laps",
        )
    }

    @Test
    fun `no track at all is an ordinary ride, not an error`() {
        // The primary track-creation path is a rider arriving somewhere nobody has
        // mapped (P6), and every road ride is this case. It has to describe the ride.
        val result = DebriefPipeline.run(circle(laps = 5.0), null)

        assertTrue(result.laps.laps.isEmpty())
        assertTrue(
            result.digest.topSpeedMps is com.trackdaybuddy.core.metric.Metric.Known,
            "a ride with no track was given no top speed",
        )
        assertTrue(
            result.limitations.any { it.contains("no track here") },
            "nothing says why there are no laps: ${result.limitations}",
        )
    }

    @Test
    fun `a session that never crossed the line says so instead of returning nothing`() {
        val elsewhere = trackWithCentreline().copy(
            startFinish = startFinish().copy(centerLatDeg = 13.5, centerLonDeg = 80.2),
        )
        val result = DebriefPipeline.run(circle(laps = 5.0), elsewhere)

        assertTrue(result.laps.laps.isEmpty())
        assertTrue(
            result.limitations.any { it.contains("No laps") },
            "a lapless session explained nothing: ${result.limitations}",
        )
    }

    @Test
    fun `the exposure reaches every gate in the pipeline, and changes no lap`() {
        val strict = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline())
        val open = DebriefPipeline.run(
            circle(laps = 5.0), trackWithCentreline(), MetricExposure.SHOW_UNVALIDATED,
        )

        // Strict is what you get when you say nothing.
        assertTrue(strict.table.rows.all { it.minSpeed is Metric.Suppressed })
        assertTrue(strict.debrief.findings.isEmpty())

        // Open reaches the corner table, the findings and the card.
        assertTrue(open.table.rows.all { it.minSpeed is Metric.Known })
        assertTrue(open.debrief.findings.isNotEmpty(), "no finding reached the page")
        assertTrue(open.debrief.findings.all { it.isUnvalidated })
        // Four clean laps is one short of the five a sigma needs. That is true of this
        // ride, so opening the gate must leave it saying so.
        assertEquals(
            SuppressionReason.INSUFFICIENT_LAPS,
            (open.debrief.card.lapTimeSigma as Metric.Suppressed).reason,
        )

        // And touches nothing about what was timed. Lap detection and the trust verdict
        // are not behind this gate and must not move with it.
        assertEquals(
            strict.laps.laps.map { it.durationSeconds },
            open.laps.laps.map { it.durationSeconds },
        )
        assertEquals(strict.trust, open.trust)
        assertEquals(strict.debrief.card.laps, open.debrief.card.laps)
    }

    @Test
    fun `the debrief's own reason for being empty is carried up`() {
        // Every metric is currently suppressed, so every finding is withheld. The
        // pipeline has to pass that sentence on, or the phone shows a blank page that
        // looks like a session with nothing wrong in it.
        val result = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline())

        assertTrue(result.debrief.findings.isEmpty(), "a finding escaped the validation gate")
        assertTrue(result.debrief.withheld.isNotEmpty(), "no findings were made at all")
        assertTrue(
            result.limitations.any { it.contains("checked against a reference") },
            "the withholding is not explained: ${result.limitations}",
        )
    }

    @Test
    fun `a perfectly repeated session has nothing to say about itself`() {
        // Not a degenerate case to be worked around: it is the answer. A rider who
        // rode six identical laps is told so, and inventing a finding to fill the page
        // is how a debrief becomes noise.
        val result = DebriefPipeline.run(circle(laps = 5.0, driftMpsPerLap = 0.0), trackWithCentreline())

        assertTrue(result.debrief.findings.isEmpty())
        assertTrue(
            result.debrief.withheld.isEmpty(),
            "findings were invented for a session with nothing wrong in it: " +
                result.debrief.withheld.map { it.headline },
        )
    }

    @Test
    fun `the session card survives the wiring`() {
        val card = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline()).debrief.card

        assertTrue(card.totalLaps >= 3, "only ${card.totalLaps} laps from a five-lap session")
        assertEquals(card.totalLaps, card.laps.size)
        assertNotNull(card.bestLapSeconds)
    }

    @Test
    fun `a clean session has nothing to apologise for except the validation gate`() {
        val limitations = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline()).limitations

        assertFalse(
            limitations.any { it.contains("centreline") || it.contains("No laps") },
            "a clean session reported a problem it does not have: $limitations",
        )
    }

    @Test
    fun `the same session gives the same debrief`() {
        // The whole Result cannot be compared: TrackFrame is not a data class, so two
        // frames built from the same track are not equal. What has to be reproducible
        // is what a rider is shown.
        val a = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline())
        val b = DebriefPipeline.run(circle(laps = 5.0), trackWithCentreline())

        assertEquals(a.debrief, b.debrief)
        assertEquals(a.limitations, b.limitations)
        assertEquals(a.laps, b.laps)
    }

    // ---- fixtures -------------------------------------------------------------------

    /**
     * An oval, not a circle.
     *
     * `AutoSectors` thresholds curvature at `2π / lapLength`, which is the curvature of
     * a circle of that circumference — so a perfect circle sits exactly on the
     * threshold and segments into nothing at all. Correct behaviour, useless fixture.
     * An oval has unambiguous straights and unambiguous corners.
     */
    private val straightM = 200.0
    private val cornerRadiusM = 50.0
    private val speedMps = 20.0

    private val latPerM = 1.0 / 110_574.0
    private val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))

    /** The loop in metres east/north from the origin, closed, starting heading east. */
    private fun ovalPath(stepM: Double = 1.0): List<Pair<Double, Double>> = buildList {
        var d = 0.0
        while (d < straightM) { add(d to 0.0); d += stepM }
        val arc = (PI * cornerRadiusM / stepM).toInt()
        for (i in 0..arc) {
            val th = PI * i / arc
            add(straightM + cornerRadiusM * sin(th) to cornerRadiusM * (1 - cos(th)))
        }
        d = straightM
        while (d > 0.0) { add(d to 2 * cornerRadiusM); d -= stepM }
        for (i in 0..arc) {
            val th = PI * i / arc
            add(-cornerRadiusM * sin(th) to cornerRadiusM * (1 + cos(th)))
        }
    }

    private fun startFinish() = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 90.0,
        widthM = 40.0,
        uniDirectional = true,
    )

    private fun trackWithoutCentreline() = TrackDefinition(
        id = "oval",
        name = "An Oval",
        source = TrackSource.LEARNED_FROM_RIDING,
        startFinish = startFinish(),
    )

    private fun trackWithCentreline(): TrackDefinition {
        val path = ovalPath()
        var s = 0.0
        val points = path.mapIndexed { i, (x, y) ->
            if (i > 0) {
                val (px, py) = path[i - 1]
                s += hypot(x - px, y - py)
            }
            val (nx, ny) = path[(i + 1) % path.size]
            TrackPoint(
                sM = s,
                latDeg = originLat + y * latPerM,
                lonDeg = originLon + x * lonPerM,
                headingDeg = Math.toDegrees(atan2(nx - x, ny - y)).mod(360.0),
                // Recomputed by TrackFrame from the geometry; a stored track carries it.
                curvaturePerM = 0.0,
            )
        }
        return trackWithoutCentreline().copy(centerline = points)
    }

    /**
     * [laps] times round the oval at 1 Hz, each lap a little slower than the last.
     *
     * A perfectly repeated lap is the one session this app has nothing to say about,
     * which makes it the wrong fixture for testing that it says something. The drift
     * gives the debrief a real finding to make: lap-time scatter, and corners the
     * rider went through faster on their own earlier laps.
     */
    private fun circle(laps: Double, driftMpsPerLap: Double = 0.6): Session {
        val path = ovalPath(stepM = 0.5)
        val lengths = path.indices.map { i ->
            val (x, y) = path[i]
            val (nx, ny) = path[(i + 1) % path.size]
            hypot(nx - x, ny - y)
        }
        val lapLengthM = lengths.sum()
        val out = ByteArrayOutputStream()

        LogWriter.create(out).use { w ->
            var travelled = 0.0
            var i = 0
            while (travelled < lapLengthM * laps) {
                val lap = (travelled / lapLengthM).toInt()
                val v = speedMps - lap * driftMpsPerLap

                // Walk the polyline to where this second lands.
                var want = travelled % lapLengthM
                var k = 0
                while (want > lengths[k]) { want -= lengths[k]; k = (k + 1) % path.size }
                val (x, y) = path[k]
                val (nx, ny) = path[(k + 1) % path.size]
                val f = if (lengths[k] > 0) want / lengths[k] else 0.0

                w.writeGnssFix(
                    tNanos = (i.toDouble() * 1e9).toLong(),
                    latDeg = originLat + (y + (ny - y) * f) * latPerM,
                    lonDeg = originLon + (x + (nx - x) * f) * lonPerM,
                    altM = 900.0,
                    speedMps = v.toFloat(),
                    bearingDeg = Math.toDegrees(atan2(nx - x, ny - y)).mod(360.0).toFloat(),
                    horizontalAccuracyM = 6f,
                    speedAccuracyMps = 0.4f,
                    bearingAccuracyDeg = 2f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
                travelled += v
                i++
            }
        }
        return SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }
}
