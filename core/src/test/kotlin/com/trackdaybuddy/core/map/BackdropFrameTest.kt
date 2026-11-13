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

    // ── the plan: what a map anywhere asks for ───────────────────────────────────────

    /** A straight line of fixes from [from], [northM] metres north and [eastM] east. */
    private fun line(from: GeoPoint, northM: Double, eastM: Double, n: Int = 200): List<GeoPoint> {
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * Math.cos(Math.toRadians(from.latDeg)))
        return (0 until n).map { k ->
            val f = k / (n - 1.0)
            GeoPoint(from.latDeg + f * northM * latPerM, from.lonDeg + f * eastM * lonPerM)
        }
    }

    private val indiranagar = GeoPoint(12.9785, 77.6367)

    private fun fetch(plan: BackdropFrame.Plan): BackdropFrame.Plan.Fetch {
        assertTrue(plan is BackdropFrame.Plan.Fetch, "expected a fetch, got $plan")
        return plan as BackdropFrame.Plan.Fetch
    }

    @Test
    fun `a ride far from any track is framed on itself, anywhere`() {
        val plan = fetch(BackdropFrame.plan(line(indiranagar, 500.0, 250.0), track))

        assertTrue(!plan.trackFramed)
        assertTrue(plan.bounds.contains(indiranagar))
        assertEquals(MercatorView.SATELLITE_MAX_ZOOM, plan.view.zoom)
    }

    @Test
    fun `a lap of the circuit is still framed on the circuit`() {
        val plan = fetch(BackdropFrame.plan(lapOfAruani(), track))
        assertTrue(plan.trackFramed)
        assertEquals(BackdropFrame.trackBounds(track), plan.bounds)
    }

    @Test
    fun `a city ride of a few kilometres is fetched`() {
        // About the size of road-bangalore-pocket-r3: 4.8 km north-south.
        val plan = fetch(BackdropFrame.plan(line(indiranagar, 4_800.0, 1_400.0), null))
        assertTrue(plan.view.metresPerPixel / BackdropFrame.IMAGE_DENSITY <= BackdropFrame.MAX_DELIVERED_METRES_PER_PIXEL)
    }

    /**
     * Past the span where one image can show a road, no image is fetched, and the
     * sentence the rider reads says how big the ride was and why.
     */
    @Test
    fun `a ride too large for one image to show a road is suppressed with its size`() {
        val plan = BackdropFrame.plan(line(indiranagar, 20_000.0, 2_000.0), null)

        assertTrue(plan is BackdropFrame.Plan.Suppressed, "$plan")
        val reason = (plan as BackdropFrame.Plan.Suppressed).reason
        assertTrue(reason.contains("wider than a road"), reason)
        assertTrue(Regex("""by 2\d\.\d km""").containsMatchIn(reason), reason)
    }

    @Test
    fun `the suppression edge is the zoom where a delivered pixel outgrows the road`() {
        // Largest frame that still fetches, and the smallest that does not, at 13 N:
        // zoom 14 holds about 11.9 km in 1280 px.
        assertTrue(BackdropFrame.plan(line(indiranagar, 10_000.0, 100.0), null) is BackdropFrame.Plan.Fetch)
        assertTrue(BackdropFrame.plan(line(indiranagar, 12_500.0, 100.0), null) is BackdropFrame.Plan.Suppressed)
    }

    /**
     * A long thin out-and-back must not be squared off. The short side may be widened
     * to [MercatorView.MIN_SIDE_PX], which only shows more ground either side — the
     * view is centre, zoom and size, so nothing is stretched — but the long side must
     * be the ground's own length at that zoom.
     */
    @Test
    fun `a long thin ride keeps its shape`() {
        val plan = fetch(BackdropFrame.plan(line(indiranagar, 5_000.0, 0.0), null))
        val view = plan.view

        assertEquals(MercatorView.MIN_SIDE_PX, view.widthPx)
        val worldPx = WebMercator.worldPixels(view.zoom)
        val groundHeightPx = (WebMercator.yFraction(plan.bounds.minLatDeg) -
            WebMercator.yFraction(plan.bounds.maxLatDeg)) * worldPx
        assertEquals(kotlin.math.ceil(groundHeightPx).toInt(), view.heightPx)
        assertTrue(view.heightPx > 4 * view.widthPx)
        // Both ends of the ride land inside the image.
        val (_, yStart) = view.project(plan.bounds.let { GeoPoint(it.minLatDeg, it.centerLonDeg) })
        val (_, yEnd) = view.project(plan.bounds.let { GeoPoint(it.maxLatDeg, it.centerLonDeg) })
        assertTrue(yStart in 0.0..view.heightPx.toDouble() && yEnd in 0.0..view.heightPx.toDouble())
    }

    @Test
    fun `nothing requested exceeds what the API serves`() {
        for (north in listOf(50.0, 500.0, 3_000.0, 6_000.0, 11_000.0)) {
            val plan = BackdropFrame.plan(line(indiranagar, north, north / 3), null)
            if (plan is BackdropFrame.Plan.Fetch) {
                assertTrue(plan.view.widthPx in MercatorView.MIN_SIDE_PX..BackdropFrame.MAX_SIDE_PX, "$plan")
                assertTrue(plan.view.heightPx in MercatorView.MIN_SIDE_PX..BackdropFrame.MAX_SIDE_PX, "$plan")
                assertTrue(plan.view.zoom <= MercatorView.SATELLITE_MAX_ZOOM)
            }
        }
    }

    /**
     * The 64x64 stub found on the Note 10 on 2026-11-06 was zoom 22: a frame with no
     * extent, from a build before the zoom-17 ceiling. A single fix now asks for the
     * smallest image at the imagery's own ceiling — about 75 m of ground around the
     * point — and never above it.
     */
    @Test
    fun `a single fix asks for a small honest image, not a zoom-22 stub`() {
        val plan = fetch(BackdropFrame.plan(listOf(indiranagar), null))

        assertEquals(MercatorView.SATELLITE_MAX_ZOOM, plan.view.zoom)
        assertEquals(MercatorView.MIN_SIDE_PX, plan.view.widthPx)
        assertEquals(MercatorView.MIN_SIDE_PX, plan.view.heightPx)
        assertEquals(indiranagar.latDeg, plan.view.center.latDeg, 1e-9)
    }

    /**
     * The brief for this work asked whether a NaN could reach the bounds and produce
     * the 64x64 stub. It cannot from a position: GeoPoint refuses one at construction.
     * (A log with a NaN latitude therefore fails in SessionIngest, before any map.)
     */
    @Test
    fun `a non-finite position cannot reach the framing at all`() {
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> { GeoPoint(Double.NaN, 77.6) }
        org.junit.jupiter.api.assertThrows<IllegalArgumentException> { GeoPoint(12.9, Double.NaN) }
    }

    @Test
    fun `bounds that are not finite are refused before anything is fetched`() {
        assertTrue(!GeoBounds(Double.NaN, 77.0, 13.0, 78.0).isFinite)
        assertTrue(!GeoBounds(-95.0, 77.0, 13.0, 78.0).isFinite)
        assertTrue(GeoBounds(12.0, 77.0, 13.0, 78.0).isFinite)
    }

    @Test
    fun `an empty ride is suppressed, not fetched`() {
        assertTrue(BackdropFrame.plan(emptyList(), null) is BackdropFrame.Plan.Suppressed)
    }

    @Test
    fun `a scene that dropped a distant track frames the ride alone`() {
        // MapScene drops a track more than TRACK_TOO_FAR_M away. Framing it anyway would
        // put Aruani and a ride 16 km off in one image, the ride a few pixels wide.
        val ride = line(indiranagar, 500.0, 250.0)
        val frame = com.trackdaybuddy.core.geo.EnuFrame(ride.first())
        val scene = MapScene.of(
            ride.mapIndexed { i, p -> MapFix(p.latDeg, p.lonDeg, 5.0, i.toDouble(), Double.NaN) },
            track,
            frame,
        )

        val plan = fetch(BackdropFrame.plan(scene, frame, track))
        assertTrue(scene.centreline.isEmpty())
        assertTrue(plan.bounds.heightM < 1_000.0, "${plan.bounds}")
    }
}
