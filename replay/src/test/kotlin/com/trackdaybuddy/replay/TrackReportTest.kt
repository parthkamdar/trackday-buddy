package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackPoint
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * What `tdb track` prints.
 *
 * The report exists to answer "is this track file any good" straight after an import,
 * so what is pinned here is that it cannot look fine while hiding the two things that
 * make a track file useless: no centreline to segment, and no start/finish line to
 * measure from.
 */
class TrackReportTest {

    @Test
    fun `a report names the length, the shape and the sectors`() {
        val out = render(roundedRectangle())

        assertTrue(out.contains("corners"), out)
        assertTrue(out.contains("straight"), out)
        assertTrue(out.contains("sector 1"), out)
        assertTrue(out.contains("m round"), out)
    }

    @Test
    fun `the curvature threshold is shown, because every corner here depends on it`() {
        val out = render(roundedRectangle())
        assertTrue(out.contains("has to beat"), out)
    }

    @Test
    fun `a track with no start finish says so`() {
        // Without a line, s = 0 is wherever the file happens to start. Every distance
        // in the report is still correct and every one of them is measured from an
        // arbitrary point, which a reader has to be told.
        val out = render(roundedRectangle(withStartFinish = false))
        assertTrue(out.contains("NO START/FINISH"), out)
    }

    @Test
    fun `a track that cannot be segmented says why instead of printing nothing`() {
        val out = render(shortStub())
        assertTrue(out.contains("NO SEGMENTS"), out)
        assertTrue(out.contains("too short"), out)
    }

    @Test
    fun `fewer sectors than asked for is explained`() {
        // An oval has two straights, and one carries the start/finish line.
        val out = render(oval(), sectorCount = 3)
        assertTrue(out.contains("not 3"), out)
    }

    private fun render(track: TrackDefinition, sectorCount: Int = 3): String {
        val origin = track.centerline.first()
        val enu = EnuFrame(GeoPoint(origin.latDeg, origin.lonDeg))
        val frame = requireNotNull(TrackFrame.of(track, enu))
        return TrackReport.render(track, frame, AutoSectors.segment(frame), sectorCount)
    }

    private fun track(
        name: String,
        points: List<Pair<Double, Double>>,
        withStartFinish: Boolean,
    ): TrackDefinition {
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(BASE_LAT)))
        val centre = points.mapIndexed { i, (east, north) ->
            TrackPoint(
                sM = i.toDouble(),
                latDeg = BASE_LAT + north * latPerM,
                lonDeg = BASE_LON + east * lonPerM,
                headingDeg = 0.0,
                curvaturePerM = 0.0,
            )
        }
        return TrackDefinition(
            id = name,
            name = name,
            source = TrackSource.LEARNED_FROM_RIDING,
            centerline = centre,
            startFinish = if (!withStartFinish) null else {
                com.trackdaybuddy.format.track.TrackLine(
                    name = "start/finish",
                    centerLatDeg = centre.first().latDeg,
                    centerLonDeg = centre.first().lonDeg,
                    bearingDeg = 90.0,
                    widthM = 20.0,
                    uniDirectional = true,
                )
            },
        )
    }

    private fun roundedRectangle(withStartFinish: Boolean = true): TrackDefinition {
        val side = 200.0
        val r = 30.0
        val pts = mutableListOf<Pair<Double, Double>>()
        val run = side - 2 * r
        val centres = listOf(side - r to r, side - r to side - r, r to side - r, r to r)
        val starts = listOf(-PI / 2, 0.0, PI / 2, PI)
        val froms = listOf(r to 0.0, side to r, side - r to side, 0.0 to side - r)
        val alongs = listOf(1.0 to 0.0, 0.0 to 1.0, -1.0 to 0.0, 0.0 to -1.0)
        for (s in 0..3) {
            var d = 0.0
            while (d < run) {
                pts += (froms[s].first + alongs[s].first * d) to (froms[s].second + alongs[s].second * d)
                d += 2.0
            }
            for (i in 0..20) {
                val theta = starts[s] + (PI / 2) * i / 20
                pts += (centres[s].first + r * cos(theta)) to (centres[s].second + r * sin(theta))
            }
        }
        pts += r to 0.0
        return track("Rectangle", pts, withStartFinish)
    }

    private fun oval(): TrackDefinition {
        val straight = 200.0
        val r = 50.0
        val pts = mutableListOf<Pair<Double, Double>>()
        var d = 0.0
        while (d < straight) { pts += d to 0.0; d += 2.0 }
        for (i in 0..60) {
            val theta = PI * i / 60
            pts += (straight + r * sin(theta)) to (r * (1 - cos(theta)))
        }
        d = straight
        while (d > 0.0) { pts += d to 2 * r; d -= 2.0 }
        for (i in 0..60) {
            val theta = PI * i / 60
            pts += (-r * sin(theta)) to (r * (1 + cos(theta)))
        }
        return track("Oval", pts, withStartFinish = true)
    }

    private fun shortStub(): TrackDefinition =
        track("Stub", (0..8).map { (it * 5.0) to 0.0 }, withStartFinish = true)

    private companion object {
        const val BASE_LAT = 12.9716
        const val BASE_LON = 77.5946
    }
}
