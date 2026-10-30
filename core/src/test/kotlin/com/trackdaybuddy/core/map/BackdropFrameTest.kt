package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackPoint
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a satellite backdrop frames, and why it must not be the screen.
 *
 * The whole feature turns on one fact that no amount of code review would reveal: **a
 * paddock has no signal.** An image framed on the session can only ever be fetched
 * after the session exists, which is to say at the circuit, which is to say never. The
 * tests here are about the property that fixes it — that two rides of the same track
 * ask for the same image — rather than about the arithmetic, because the arithmetic
 * being right is not what was wrong.
 */
class BackdropFrameTest {

    // Aruani Grid, roughly: a kart circuit a kilometre around at 12.877 N.
    private val track = TrackDefinition(
        id = "aruani",
        name = "Aruani",
        source = TrackSource.RACECHRONO_RCZ,
        startFinish = TrackLine(
            name = "start",
            centerLatDeg = 12.8773875,
            centerLonDeg = 77.743318,
            bearingDeg = 271.0,
            widthM = 42.0,
            uniDirectional = true,
        ),
        centerline = listOf(
            point(12.8774422, 77.7421861),
            point(12.8761546, 77.742248),
            point(12.8763682, 77.743224),
            point(12.8774422, 77.7434484),
        ),
    )

    private fun point(lat: Double, lon: Double) =
        TrackPoint(sM = 0.0, latDeg = lat, lonDeg = lon, headingDeg = 0.0, curvaturePerM = 0.0)

    /** A lap of the circuit, give or take the width of the track. */
    private fun lapOfAruani(): List<GeoPoint> = listOf(
        GeoPoint(12.8774000, 77.7422000),
        GeoPoint(12.8762000, 77.7422500),
        GeoPoint(12.8763700, 77.7432000),
        GeoPoint(12.8773900, 77.7434000),
    )

    @Test
    fun `two different rides of the same track ask for the same image`() {
        // This is the test. Not that the framing is correct — that it is *identical*,
        // because a cache key that moves with the session is a cache that is always
        // cold, and a cold cache at a circuit means no backdrop at all.
        val morning = lapOfAruani()
        val afternoon = lapOfAruani().map { GeoPoint(it.latDeg + 0.00004, it.lonDeg - 0.00003) }

        val a = MercatorView.cover(BackdropFrame.of(morning, track), 1280)
        val b = MercatorView.cover(BackdropFrame.of(afternoon, track), 1280)

        assertEquals(a, b, "the same circuit framed two different ways needs two downloads")
    }

    @Test
    fun `the frame does not depend on the screen it will be drawn in`() {
        // The old framing took the view's width and height, so a phone in landscape,
        // a phone with a taller caption, and a different phone each fetched their own
        // copy. Nothing in this signature can express that any more, and this test
        // fails to compile if someone puts it back.
        val bounds = BackdropFrame.of(lapOfAruani(), track)
        assertEquals(
            MercatorView.cover(bounds, 1280),
            MercatorView.cover(bounds, 1280),
        )
    }

    @Test
    fun `a ride of the track is framed on the track`() {
        assertTrue(BackdropFrame.isTrackFramed(lapOfAruani(), track))
        assertEquals(
            BackdropFrame.trackBounds(track),
            BackdropFrame.of(lapOfAruani(), track),
        )
    }

    @Test
    fun `a commute past the circuit is framed on the commute`() {
        // The 11:37 ride home passes within 14 km of Aruani. Framing it on the circuit
        // would put the whole 2.9 km somewhere off the edge of the image.
        val commute = (0..20).map { GeoPoint(12.95 + it * 0.002, 77.60 + it * 0.001) }
        assertTrue(!BackdropFrame.isTrackFramed(commute, track))
        val bounds = BackdropFrame.of(commute, track)
        assertTrue(commute.all { bounds.contains(it) }, "the ride fell outside its own frame")
    }

    @Test
    fun `an out lap from the paddock still counts as being at the track`() {
        // A rider rolls out of a paddock that is outside the circuit's own outline.
        // Insisting on every point being inside would throw away the cached image for
        // the sake of three fixes on an access road.
        val withOutLap = listOf(
            GeoPoint(12.87580, 77.74280),
            GeoPoint(12.87600, 77.74290),
        ) + lapOfAruani() + lapOfAruani()
        assertTrue(BackdropFrame.isTrackFramed(withOutLap, track))
    }

    @Test
    fun `a track with no shape has no bounds, and the ride frames itself`() {
        val nameOnly = TrackDefinition(
            id = "unknown",
            name = "Somewhere",
            source = TrackSource.MANUAL,
        )
        assertNull(BackdropFrame.trackBounds(nameOnly))
        val ride = lapOfAruani()
        assertEquals(
            GeoBounds.of(ride, padFraction = BackdropFrame.RIDE_PADDING_FRACTION),
            BackdropFrame.of(ride, nameOnly),
        )
    }

    @Test
    fun `the start finish is inside the frame even when the centreline is not around it`() {
        val bounds = BackdropFrame.trackBounds(track)
        assertNotNull(bounds)
        assertTrue(
            bounds!!.contains(GeoPoint(12.8773875, 77.743318)),
            "the start/finish was framed out of its own track's map",
        )
        assertTrue(
            bounds.contains(GeoPoint(12.8761546, 77.742248)),
            "the far side of the centreline was framed out",
        )
    }

    @Test
    fun `everything the frame covers lands inside the image it asks for`() {
        // A backdrop whose subject falls off the edge is worse than none: the rider
        // sees a photograph of somewhere adjacent and no reason to doubt it.
        val bounds = BackdropFrame.of(lapOfAruani(), track)
        val view = MercatorView.cover(bounds, 1280)
        val corners = listOf(
            GeoPoint(bounds.minLatDeg, bounds.minLonDeg),
            GeoPoint(bounds.minLatDeg, bounds.maxLonDeg),
            GeoPoint(bounds.maxLatDeg, bounds.minLonDeg),
            GeoPoint(bounds.maxLatDeg, bounds.maxLonDeg),
        )
        for (corner in corners) {
            val (x, y) = view.project(corner)
            assertTrue(
                x >= -1.0 && x <= view.widthPx + 1.0 && y >= -1.0 && y <= view.heightPx + 1.0,
                "corner $corner projected to ($x, $y) outside ${view.widthPx}x${view.heightPx}",
            )
        }
    }

    @Test
    fun `the image is no bigger than the provider allows`() {
        val wide = GeoBounds(12.80, 77.60, 13.05, 77.80)
        val view = MercatorView.cover(wide, 1280)
        assertTrue(view.widthPx in MercatorView.MIN_SIDE_PX..1280, "width ${view.widthPx}")
        assertTrue(view.heightPx in MercatorView.MIN_SIDE_PX..1280, "height ${view.heightPx}")
    }

    @Test
    fun `a cover round trips through its own inverse`() {
        // unproject is how a tap becomes a start/finish over imagery. A forward
        // projection without a working inverse is a map you can look at but not use.
        val bounds = BackdropFrame.of(lapOfAruani(), track)
        val view = MercatorView.cover(bounds, 1280)
        val point = GeoPoint(12.8773875, 77.743318)
        val (x, y) = view.project(point)
        val back = view.unproject(x, y)
        assertEquals(point.latDeg, back.latDeg, 1e-9)
        assertEquals(point.lonDeg, back.lonDeg, 1e-9)
    }
}
