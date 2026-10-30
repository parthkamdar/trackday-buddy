package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The window a satellite image is, and the inverse that makes it usable.
 *
 * Worth pinning hard, because every failure here is silent. A projection that is
 * wrong does not throw: the map just draws the rider's line a confident few metres
 * from where they rode, and looks entirely plausible doing it.
 */
class MercatorViewTest {

    private val aruani = GeoPoint(12.9716, 77.5946)

    @Test
    fun `a point projected and unprojected comes back where it started`() {
        // The rider places a start/finish by touching the picture, so the inverse has
        // to land on the same ground the forward projection drew. A map you can look
        // at but not touch accurately is a map that puts the line in the wrong place.
        val view = MercatorView(aruani, zoom = 18, widthPx = 1000, heightPx = 700)

        for (dLat in listOf(-0.002, 0.0, 0.0015)) {
            for (dLon in listOf(-0.002, 0.0, 0.0015)) {
                val original = GeoPoint(aruani.latDeg + dLat, aruani.lonDeg + dLon)
                val (x, y) = view.project(original)
                val back = view.unproject(x, y)

                assertEquals(original.latDeg, back.latDeg, 1e-7, "latitude drifted")
                assertEquals(original.lonDeg, back.lonDeg, 1e-7, "longitude drifted")
            }
        }
    }

    @Test
    fun `the centre of the view is the centre of the image`() {
        val view = MercatorView(aruani, zoom = 17, widthPx = 800, heightPx = 600)
        val (x, y) = view.project(aruani)

        assertEquals(400.0, x, 1e-6)
        assertEquals(300.0, y, 1e-6)
    }

    @Test
    fun `fitting a bounding box keeps all of it inside the image`() {
        // Zoom rounds down so the subject is padded rather than cropped. A map that
        // cuts off the gate the rider opened it to check is worse than one with
        // margins.
        val corners = listOf(
            GeoPoint(12.9700, 77.5930),
            GeoPoint(12.9735, 77.5965),
        )
        val view = MercatorView.fit(GeoBounds.of(corners), widthPx = 900, heightPx = 600)

        for (corner in corners) {
            val (x, y) = view.project(corner)
            assertTrue(x in 0.0..900.0, "$corner projected to x=$x, outside the image")
            assertTrue(y in 0.0..600.0, "$corner projected to y=$y, outside the image")
        }
    }

    @Test
    fun `ENU and Mercator disagree enough to matter, which is why this type exists`() {
        // The reason the overlay is not just drawn in ENU metres. At 13 degrees north
        // the Mercator scale factor is about 1.027, so a kilometre of track drawn in
        // ENU onto Mercator imagery would be out by tens of metres — and the error
        // grows with distance from the centre, which is exactly the signature of a
        // map that is subtly and invisibly wrong.
        val frame = EnuFrame(aruani)
        val view = MercatorView(aruani, zoom = 16, widthPx = 1000, heightPx = 1000)

        // A point 1 km due east.
        val east = frame.toGeo(com.trackdaybuddy.core.geo.Vec3(1_000.0, 0.0, 0.0))
        val (x, _) = view.project(east)
        val mercatorMetres = (x - 500.0) * view.metresPerPixel

        // metresPerPixel already divides out the scale factor at this latitude, so a
        // true kilometre comes back as a kilometre. What would NOT come back is the
        // raw pixel distance read as metres, and the gap is the thing being asserted.
        assertEquals(1_000.0, mercatorMetres, 5.0)

        val rawPixelsAsMetres = (x - 500.0) * (2 * Math.PI * WebMercator.EARTH_RADIUS_M /
            WebMercator.worldPixels(16))
        assertTrue(
            abs(rawPixelsAsMetres - 1_000.0) > 20.0,
            "ignoring the latitude scale factor would have been harmless, which would " +
                "mean this type is unnecessary — it came out ${rawPixelsAsMetres} m",
        )
    }
}
