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

    /**
     * Aruani Grid's mapped layout: 812 m round, inside a 168 x 143 m box
     * (handbook/17-first-trackday-rca.html §1). Centred where the backdrop cached on the
     * phone on 2026-10-30 was centred, so this is the framing that actually happened.
     */
    private val aruaniBox = GeoBounds(
        minLatDeg = 12.8768 - 0.001285 / 2,
        minLonDeg = 77.74268 - 0.001548 / 2,
        maxLatDeg = 12.8768 + 0.001285 / 2,
        maxLonDeg = 77.74268 + 0.001548 / 2,
    )

    @Test
    fun `a backdrop is never requested above the zoom the imagery has`() {
        // F7: the 215 m frame around Aruani fits zoom 19, so that is what was asked
        // for, and Mapbox returned an upsampled blur rather than an error. The cached
        // file on the phone is named z19. The limit is the imagery's, not ours.
        val view = MercatorView.cover(aruaniBox, 1280)
        assertTrue(
            view.zoom <= MercatorView.SATELLITE_MAX_ZOOM,
            "Aruani framed at zoom ${view.zoom}, above the imagery's ceiling of " +
                "${MercatorView.SATELLITE_MAX_ZOOM} — this is the blurred backdrop again",
        )

        // And the cap is what is doing the work here, not a coincidence of the box
        // size: uncapped, the same box still asks for more than the imagery holds.
        val uncapped = MercatorView.cover(aruaniBox, 1280, maxZoom = 22)
        assertTrue(
            uncapped.zoom > MercatorView.SATELLITE_MAX_ZOOM,
            "this box no longer exceeds the ceiling without the cap, so the test " +
                "proves nothing — it came out at zoom ${uncapped.zoom}",
        )
    }

    @Test
    fun `no box, however small, gets past the ceiling`() {
        // A session that never moved has a zero-span box, and zoomToFit answers
        // maxZoom for one rather than dividing by zero. That path has to honour the
        // ceiling too: it used to return 22.
        val stationary = GeoBounds(aruani.latDeg, aruani.lonDeg, aruani.latDeg, aruani.lonDeg)
        assertEquals(MercatorView.SATELLITE_MAX_ZOOM, MercatorView.cover(stationary, 1280).zoom)

        // Every scale from a paddock to a commute.
        for (spanDeg in listOf(1e-6, 1e-5, 1e-4, 1e-3, 1e-2, 1e-1)) {
            val box = GeoBounds(
                aruani.latDeg, aruani.lonDeg,
                aruani.latDeg + spanDeg, aruani.lonDeg + spanDeg,
            )
            val zoom = MercatorView.cover(box, 1280).zoom
            assertTrue(
                zoom <= MercatorView.SATELLITE_MAX_ZOOM,
                "a $spanDeg deg box asked for zoom $zoom",
            )
        }
    }

    @Test
    fun `capping the zoom still covers the whole box`() {
        // The cap must not crop. Dropping two zoom levels shrinks the image in pixels
        // and coarsens the ground resolution; it must not lose the corners, because a
        // backdrop that cuts off the corner the rider opened the map to look at is
        // worse than a blurred one.
        val view = MercatorView.cover(aruaniBox, 1280)
        val corners = listOf(
            GeoPoint(aruaniBox.minLatDeg, aruaniBox.minLonDeg),
            GeoPoint(aruaniBox.minLatDeg, aruaniBox.maxLonDeg),
            GeoPoint(aruaniBox.maxLatDeg, aruaniBox.minLonDeg),
            GeoPoint(aruaniBox.maxLatDeg, aruaniBox.maxLonDeg),
        )
        for (corner in corners) {
            val (x, y) = view.project(corner)
            assertTrue(
                x >= -1.0 && x <= view.widthPx + 1.0 && y >= -1.0 && y <= view.heightPx + 1.0,
                "$corner landed at ($x, $y) outside a ${view.widthPx}x${view.heightPx} image",
            )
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
