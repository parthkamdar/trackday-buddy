package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * These pin the projection against values that are *known independently* of our code —
 * the defining corners of the Mercator square, and published tile coordinates.
 *
 * It matters more than most maths here, because a wrong Web Mercator does not throw or
 * look broken. The satellite image still loads and the trajectory still draws; it simply
 * sits a few metres off the track, which reads as GNSS error rather than as a bug.
 */
class WebMercatorTest {

    @Test
    fun `the corners of the world square are where the spec says`() {
        assertEquals(0.0, WebMercator.xFraction(-180.0), 1e-12)
        assertEquals(0.5, WebMercator.xFraction(0.0), 1e-12)
        assertEquals(1.0, WebMercator.xFraction(180.0), 1e-12)
        assertEquals(0.5, WebMercator.yFraction(0.0), 1e-12)
        assertEquals(0.0, WebMercator.yFraction(WebMercator.MAX_LATITUDE_DEG), 1e-9)
        assertEquals(1.0, WebMercator.yFraction(-WebMercator.MAX_LATITUDE_DEG), 1e-9)
    }

    @Test
    fun `tile numbering lands where it can be checked by hand`() {
        // Analytic cases rather than a remembered example. At zoom 2 the world is 4x4
        // tiles, so -90 degrees of longitude is exactly the x=1 boundary and 0 degrees
        // latitude is exactly the y=2 boundary.
        val world2 = WebMercator.worldPixels(2)
        assertEquals(1.0, WebMercator.xFraction(-90.0) * world2 / WebMercator.TILE_SIZE, 1e-12)
        assertEquals(2.0, WebMercator.xFraction(0.0) * world2 / WebMercator.TILE_SIZE, 1e-12)
        assertEquals(2.0, WebMercator.yFraction(0.0) * world2 / WebMercator.TILE_SIZE, 1e-12)

        // The latitude where Mercator y is exactly one quarter of the square:
        // atan(sinh(pi/2)) = 66.51326 degrees, a constant of the projection.
        assertEquals(66.51326, WebMercator.latDegrees(0.25), 1e-5)
    }

    @Test
    fun `projecting and inverting returns the same position`() {
        for (lat in listOf(-80.0, -12.9, 0.0, 12.877388, 52.52, 80.0)) {
            for (lon in listOf(-179.0, -77.74, 0.0, 77.743318, 179.0)) {
                assertEquals(lon, WebMercator.lonDegrees(WebMercator.xFraction(lon)), 1e-9)
                assertEquals(lat, WebMercator.latDegrees(WebMercator.yFraction(lat)), 1e-9)
            }
        }
    }

    @Test
    fun `the centre of the image is the centre of the request`() {
        val c = GeoPoint(12.877388, 77.743318)
        val (x, y) = WebMercator.toImagePixels(c, c, zoom = 17, widthPx = 1000, heightPx = 700)
        assertEquals(500.0, x, 1e-9)
        assertEquals(350.0, y, 1e-9)
    }

    @Test
    fun `north is up and east is right`() {
        val c = GeoPoint(12.877388, 77.743318)
        val (xe, _) = WebMercator.toImagePixels(GeoPoint(c.latDeg, c.lonDeg + 0.001), c, 17, 1000, 700)
        val (_, yn) = WebMercator.toImagePixels(GeoPoint(c.latDeg + 0.001, c.lonDeg), c, 17, 1000, 700)
        assertTrue(xe > 500.0, "further east must draw further right")
        assertTrue(yn < 350.0, "further north must draw higher up")
    }

    @Test
    fun `zoom to fit contains the bounds and does not waste a level`() {
        // Aruani Grid: about 300 x 250 m.
        val bounds = GeoBounds(12.8759, 77.7420, 12.8788, 77.7447)
        val w = 1000
        val h = 700
        val z = WebMercator.zoomToFit(bounds, w, h)

        fun spanPx(zoom: Int): Pair<Double, Double> {
            val world = WebMercator.worldPixels(zoom)
            return (WebMercator.xFraction(bounds.maxLonDeg) - WebMercator.xFraction(bounds.minLonDeg)) * world to
                (WebMercator.yFraction(bounds.minLatDeg) - WebMercator.yFraction(bounds.maxLatDeg)) * world
        }

        val (dx, dy) = spanPx(z)
        assertTrue(dx <= w && dy <= h, "the chosen zoom $z must contain the track: ${dx}x$dy in ${w}x$h")

        val (dx1, dy1) = spanPx(z + 1)
        assertTrue(dx1 > w || dy1 > h, "zoom ${z + 1} should not also fit, or we zoomed out too far")
    }

    @Test
    fun `ground resolution matches the published figure at the equator`() {
        // The standard reference value: zoom 0 is 156543.03 m per pixel at the equator,
        // halving each level.
        assertEquals(156_543.034, WebMercator.metresPerPixel(0.0, 0), 0.01)
        assertEquals(156_543.034 / 1024.0, WebMercator.metresPerPixel(0.0, 10), 0.001)
        // And it shrinks with the cosine of latitude.
        val atAruani = WebMercator.metresPerPixel(12.877388, 18)
        val atEquator = WebMercator.metresPerPixel(0.0, 18)
        assertEquals(atEquator * 0.9748, atAruani, 1e-4)
    }

    @Test
    fun `a metre of ground moves about a pixel at the zoom a kart track needs`() {
        // Sanity on the thing that actually matters: at the zoom chosen for Aruani, is
        // the scale fine enough to see a 7 m track at all?
        val bounds = GeoBounds(12.8759, 77.7420, 12.8788, 77.7447)
        val z = WebMercator.zoomToFit(bounds, 1000, 700)
        val mpp = WebMercator.metresPerPixel(bounds.centerLatDeg, z)
        assertTrue(mpp < 1.0, "expected sub-metre per pixel at zoom $z, got $mpp")
        assertTrue(7.0 / mpp > 10.0, "a 7 m track should span more than 10 px, got ${7.0 / mpp}")
    }

    @Test
    fun `ENU and Mercator must not be mixed, and here is the size of the mistake`() {
        // Web Mercator is defined on a SPHERE of radius 6378137 m. Our ENU frame sits on
        // the WGS84 ELLIPSOID, whose meridional radius at Aruani is 6338600 m. They
        // differ by 0.62%, so a position computed in one frame and drawn in the other
        // walks away from the truth the further it is from the centre.
        //
        // This test exists to stop anyone "simplifying" the renderer by reusing ENU
        // metres as Mercator pixels. The error is small enough to look like GNSS noise
        // and large enough to put a lap on the wrong side of a 7 m kart track.
        val centre = GeoPoint(12.877388, 77.743318)
        val frame = com.trackdaybuddy.core.geo.EnuFrame(centre)
        val zoom = 18
        val mpp = WebMercator.metresPerPixel(centre.latDeg, zoom)

        fun northDivergence(metresNorth: Double): Double {
            val p = frame.toGeo(com.trackdaybuddy.core.geo.Vec3(0.0, metresNorth, 0.0))
            val (_, py) = WebMercator.toImagePixels(p, centre, zoom, 1000, 1000)
            return abs((500.0 - py) * mpp - metresNorth)
        }

        // Grows linearly with distance, at the ratio the two earth models differ by.
        val expectedRatio = 1.0 - 6_338_600.0 / WebMercator.EARTH_RADIUS_M
        for (d in listOf(250.0, 500.0, 1000.0)) {
            assertEquals(d * expectedRatio, northDivergence(d), 0.15,
                "divergence at $d m north should be explained entirely by sphere vs ellipsoid")
        }

        // And the headline: over a kilometre it is metres, not centimetres.
        assertTrue(northDivergence(1000.0) > 5.0,
            "if this ever gets small, the projection has changed and the renderer needs re-checking")
    }
}
