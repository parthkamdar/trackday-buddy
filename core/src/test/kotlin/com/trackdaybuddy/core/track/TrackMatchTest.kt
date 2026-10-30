package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Picking the track a session was ridden at.
 *
 * The arithmetic is trivial; the behaviour is not. Proximity always returns something,
 * so the only thing standing between a rider and a plausible lap time measured at the
 * wrong circuit is that the distance is reported and an implausible one is called out.
 */
class TrackMatchTest {

    private val aruani = track("Aruani Grid", 12.877388, 77.743318)
    private val velocity = track("Velocity", 13.3, 77.5)
    private val mmrt = track("MMRT", 12.9, 80.1)

    @Test
    fun `the nearest track wins`() {
        val match = TrackMatch.nearest(listOf(velocity, aruani, mmrt), GeoPoint(12.8775, 77.7434))
        assertEquals("Aruani Grid", match!!.track.name)
    }

    @Test
    fun `the distance is reported, not just the choice`() {
        // A match with no distance is a match a rider cannot second-guess.
        val match = TrackMatch.nearest(listOf(aruani), GeoPoint(12.877388, 77.743318))
        assertEquals(0.0, match!!.distanceKm, 0.01)
    }

    @Test
    fun `a session a long way from everything still matches, and says so`() {
        // Bangalore to Chennai. The nearest track is still returned — refusing to
        // choose helps nobody — but the choice announces itself as wrong.
        val match = TrackMatch.nearest(listOf(aruani), GeoPoint(13.0, 80.2))!!

        assertFalse(match.isPlausible)
        assertTrue(match.warning.isNotBlank())
        assertTrue(match.warning.contains("km"), match.warning)
        assertTrue(match.distanceKm > 250, "distance looks wrong: ${match.distanceKm}")
    }

    @Test
    fun `a session at the track warns about nothing`() {
        val match = TrackMatch.nearest(listOf(aruani), GeoPoint(12.8780, 77.7440))!!

        assertTrue(match.isPlausible)
        assertEquals("", match.warning)
    }

    @Test
    fun `a track with no start finish line is not a candidate`() {
        // It cannot time anything, so matching a session to it is worse than matching
        // to nothing: the rider gets a track name and no laps and no explanation.
        val unlearned = TrackDefinition(
            id = "x", name = "Somewhere", source = TrackSource.LEARNED_FROM_RIDING,
            startFinish = null,
        )
        assertNull(TrackMatch.nearest(listOf(unlearned), GeoPoint(12.877, 77.743)))
    }

    @Test
    fun `no tracks at all is null, not an exception`() {
        assertNull(TrackMatch.nearest(emptyList(), GeoPoint(12.877, 77.743)))
    }

    @Test
    fun `the implausible threshold is longer than any circuit`() {
        // If it were not, a rider at the far end of a long circuit would be told their
        // session was somewhere else.
        assertTrue(TrackMatch.IMPLAUSIBLE_KM > 1.0)
    }

    private fun track(name: String, lat: Double, lon: Double) = TrackDefinition(
        id = name.lowercase().replace(' ', '-'),
        name = name,
        source = TrackSource.LEARNED_FROM_RIDING,
        startFinish = TrackLine(
            name = "start/finish",
            centerLatDeg = lat,
            centerLonDeg = lon,
            bearingDeg = 271.0,
            widthM = 42.0,
            uniDirectional = true,
        ),
    )
}
