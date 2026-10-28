package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TrackMapTest {

    private val aruani = GeoPoint(12.877388, 77.743318)
    private val frame = EnuFrame(aruani)

    private fun line(bearingDeg: Double?, widthM: Double = 15.0) = TrackLine(
        name = "test",
        centerLatDeg = aruani.latDeg,
        centerLonDeg = aruani.lonDeg,
        bearingDeg = bearingDeg,
        widthM = widthM,
        uniDirectional = true,
    )

    @Test
    fun `a gate runs across the direction of travel, not along it`() {
        // Riding due north: the gate must run east-west, or we would be drawing the
        // racing line and calling it a timing line.
        val g = TrackMap.lineGeometry(line(0.0), frame)
        assertEquals(-7.5, g.a.x, 1e-6, "west end, east component")
        assertEquals(0.0, g.a.y, 1e-6, "west end, north component")
        assertEquals(7.5, g.b.x, 1e-6, "east end, east component")
        assertEquals(0.0, g.b.y, 1e-6, "east end, north component")
        assertEquals(0.0, g.travelEast, 1e-9)
        assertEquals(1.0, g.travelNorth, 1e-9)
    }

    @Test
    fun `riding east puts the gate north-south`() {
        val g = TrackMap.lineGeometry(line(90.0), frame)
        assertEquals(0.0, g.a.x, 1e-6)
        assertEquals(7.5, g.a.y, 1e-6)
        assertEquals(0.0, g.b.x, 1e-6)
        assertEquals(-7.5, g.b.y, 1e-6)
        assertEquals(1.0, g.travelEast, 1e-9)
        assertEquals(0.0, g.travelNorth, 1e-9)
    }

    @Test
    fun `the gate is exactly as wide as the track file says`() {
        val g = TrackMap.lineGeometry(line(271.0, widthM = 15.0), frame)
        assertEquals(15.0, (g.b - g.a).horizontalNorm, 1e-6)
    }

    @Test
    fun `a missing bearing is reported, not invented`() {
        val g = TrackMap.lineGeometry(line(null), frame)
        assertFalse(g.bearingKnown, "a file with no bearing must not imply one")
        val known = TrackMap.lineGeometry(line(45.0), frame)
        assertTrue(known.bearingKnown)
    }

    @Test
    fun `both axes are drawn at the same scale`() {
        // A wide, short extent must not be stretched to fill a square viewport: a track
        // with the wrong aspect ratio has corners of the wrong shape.
        val bounds = TrackMap.bounds(
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(400.0, 100.0, 0.0)),
            paddingM = 0.0,
        )
        val scale = bounds.metresPerUnit(viewWidth = 100.0, viewHeight = 100.0)
        assertEquals(4.0, scale, 1e-9, "the limiting axis sets the scale")

        val (x0, y0) = bounds.project(Vec3(0.0, 0.0, 0.0), 100.0, 100.0)
        val (x1, y1) = bounds.project(Vec3(400.0, 0.0, 0.0), 100.0, 100.0)
        val (_, y2) = bounds.project(Vec3(0.0, 100.0, 0.0), 100.0, 100.0)
        assertEquals(100.0, x1 - x0, 1e-9, "400 m east spans the full width")
        assertEquals(25.0, y0 - y2, 1e-9, "100 m north spans a quarter of it")
        assertEquals(y0, y1, 1e-9, "a due-east move does not change y")
    }

    @Test
    fun `north is up`() {
        val bounds = TrackMap.bounds(
            listOf(Vec3(0.0, 0.0, 0.0), Vec3(100.0, 100.0, 0.0)),
            paddingM = 0.0,
        )
        val (_, ySouth) = bounds.project(Vec3(0.0, 0.0, 0.0), 100.0, 100.0)
        val (_, yNorth) = bounds.project(Vec3(0.0, 100.0, 0.0), 100.0, 100.0)
        assertTrue(yNorth < ySouth, "further north must draw higher up the screen")
    }
}
