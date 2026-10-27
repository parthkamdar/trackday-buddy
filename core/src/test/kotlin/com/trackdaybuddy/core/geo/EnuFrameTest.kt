package com.trackdaybuddy.core.geo

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class EnuFrameTest {

    /** Aruani Grid, Bangalore — roughly. First validation venue, so it is the test origin. */
    private val aruani = GeoPoint(12.9716, 77.5946, 900.0)
    private val frame = EnuFrame(aruani)

    @Test
    fun `the origin maps to zero`() {
        val enu = frame.toEnu(aruani)
        assertTrue(enu.norm < 1e-6, "origin should map to (0,0,0), got $enu")
    }

    @Test
    fun `geodetic to enu and back is lossless to sub-millimetre`() {
        val points = listOf(
            GeoPoint(12.9716, 77.5946, 900.0),
            GeoPoint(12.9750, 77.5980, 915.0),
            GeoPoint(12.9680, 77.5900, 890.0),
            GeoPoint(13.0000, 77.6200, 920.0),
        )
        for (p in points) {
            val back = frame.toGeo(frame.toEnu(p))
            // 1e-9 degrees is about 0.1 mm of latitude.
            assertTrue(abs(back.latDeg - p.latDeg) < 1e-9, "lat drift for $p -> $back")
            assertTrue(abs(back.lonDeg - p.lonDeg) < 1e-9, "lon drift for $p -> $back")
            assertTrue(abs(back.altM - p.altM) < 1e-3, "alt drift for $p -> $back")
        }
    }

    @Test
    fun `east and north have the expected signs`() {
        val north = frame.toEnu(GeoPoint(aruani.latDeg + 0.01, aruani.lonDeg, aruani.altM))
        assertTrue(north.y > 0, "increasing latitude must be +north, got $north")
        assertTrue(abs(north.x) < 1.0, "pure latitude change must not move east, got $north")

        val east = frame.toEnu(GeoPoint(aruani.latDeg, aruani.lonDeg + 0.01, aruani.altM))
        assertTrue(east.x > 0, "increasing longitude must be +east, got $east")
        assertTrue(abs(east.y) < 1.0, "pure longitude change must not move north, got $east")

        val up = frame.toEnu(GeoPoint(aruani.latDeg, aruani.lonDeg, aruani.altM + 50.0))
        assertEquals(50.0, up.z, 1e-6)
    }

    @Test
    fun `a degree of latitude is about 110 point 6 km at this latitude`() {
        val oneDegNorth = frame.toEnu(GeoPoint(aruani.latDeg + 1.0, aruani.lonDeg, aruani.altM))
        // Meridian arc at ~13 deg N is ~110.6 km. Tangent-plane distortion over a whole
        // degree is a few hundred metres, which is why sessions use a local origin.
        assertEquals(110_600.0, oneDegNorth.y, 500.0)
    }

    @Test
    fun `a degree of longitude shrinks with the cosine of latitude`() {
        val equator = EnuFrame(GeoPoint(0.0, 77.0, 0.0))
        val atEquator = equator.toEnu(GeoPoint(0.0, 78.0, 0.0)).x

        val high = EnuFrame(GeoPoint(60.0, 77.0, 0.0))
        val atSixty = high.toEnu(GeoPoint(60.0, 78.0, 0.0)).x

        // cos(60) = 0.5, so a degree of longitude is about half as long.
        assertEquals(0.5, atSixty / atEquator, 0.01)
    }

    @Test
    fun `displacement over a kart-track-sized distance matches the ellipsoid`() {
        // Ground truth is the ellipsoid, not a sphere. At 13 deg N the meridional
        // radius of curvature is ~6338.6 km while the usual spherical mean is
        // 6371.0 km, so a haversine reference over-reads north-south distance by
        // ~0.5% - about 5 m per km, which is larger than everything this project
        // is trying to measure. Hence: no spheres anywhere in this codebase.
        val dLatDeg = 0.009
        val dLonDeg = 0.0092
        val p = GeoPoint(aruani.latDeg + dLatDeg, aruani.lonDeg + dLonDeg, aruani.altM)
        val enu = frame.toEnu(p)

        val lat = Math.toRadians(aruani.latDeg)
        val sinLat = kotlin.math.sin(lat)
        val w = 1.0 - EnuFrame.WGS84_E2 * sinLat * sinLat
        // Prime vertical and meridional radii of curvature at the origin latitude.
        val n = EnuFrame.WGS84_A / kotlin.math.sqrt(w)
        val m = EnuFrame.WGS84_A * (1.0 - EnuFrame.WGS84_E2) / (w * kotlin.math.sqrt(w))

        val expectedEast = (n + aruani.altM) * kotlin.math.cos(lat) * Math.toRadians(dLonDeg)
        val expectedNorth = (m + aruani.altM) * Math.toRadians(dLatDeg)

        // 5 cm over ~1 km: tight enough that a wrong radius or a missing altitude term
        // fails, loose enough for the first-order approximation used as the reference.
        assertEquals(expectedEast, enu.x, 0.05)
        assertEquals(expectedNorth, enu.y, 0.05)
        assertEquals(
            kotlin.math.hypot(expectedEast, expectedNorth),
            enu.horizontalNorm,
            0.05,
        )
    }

    @Test
    fun `altitude scales horizontal displacement`() {
        // A point 1 km east is further apart measured 1 km higher up. Small, but it is
        // the kind of term that silently biases a track map if dropped.
        val low = EnuFrame(GeoPoint(aruani.latDeg, aruani.lonDeg, 0.0))
        val high = EnuFrame(GeoPoint(aruani.latDeg, aruani.lonDeg, 10_000.0))
        val dLon = 0.0092
        val atLow = low.toEnu(GeoPoint(aruani.latDeg, aruani.lonDeg + dLon, 0.0)).x
        val atHigh = high.toEnu(GeoPoint(aruani.latDeg, aruani.lonDeg + dLon, 10_000.0)).x
        assertTrue(atHigh > atLow, "$atHigh should exceed $atLow")
        assertEquals(1.0 + 10_000.0 / EnuFrame.WGS84_A, atHigh / atLow, 1e-4)
    }

}
