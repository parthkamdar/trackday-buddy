package com.trackdaybuddy.app

import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * What saving a start/finish line produces, and which line it replaced.
 *
 * `MapController.save()` did both jobs inline: build the track to write, and decide what
 * to tell the rider. Neither could be tested, because the controller takes a `Context` —
 * and the bug lived precisely there. After a save the controller never updated its own
 * matched track, so the next press saw the pre-save state: the button went back to
 * "Place start/finish" and a second save reported "saved" rather than "moved". With no
 * matched track at all it was worse, because the synthetic id carries a timestamp and a
 * second save wrote a second track file.
 *
 * So the decision moved here, where it is a pure function over data. [existing] is the
 * line the track held *before* this save — null when there was none — and it is the only
 * thing the confirmation wording depends on.
 *
 * What these cases still cannot reach: `apply` is pure, so nothing here proves the
 * controller assigns the result back to its matched track. A Thread B implementation
 * that forgets that assignment passes every case in this file. That one is the device
 * check's to catch, and the package's review checklist carries the step for it.
 */
class StartFinishSaveTest {

    private fun lineNamed(name: String, lat: Double = 13.0) = TrackLine(
        name = name,
        centerLatDeg = lat,
        centerLonDeg = 77.5,
        bearingDeg = 90.0,
        widthM = 12.0,
        uniDirectional = true,
    )

    private fun track(startFinish: TrackLine? = null) = TrackDefinition(
        id = "aruani-grid",
        name = "Aruani Grid",
        source = TrackSource.MANUAL,
        startFinish = startFinish,
        sectors = listOf(lineNamed("sector 1", lat = 13.1)),
        attribution = "© OpenStreetMap contributors",
        notes = "learned from a ridden lap",
    )

    /**
     * The synthetic track's name is not an internal detail — the rider reads it.
     *
     * `map_place_saved` is "Saved to %1$s", formatted with the track's name, so whatever
     * this builds is what appears on the phone after the first save of a ride.
     */
    @Test
    fun `with no matched track it builds one under the id it was given`() {
        val line = lineNamed("first")

        val result = StartFinishSave.apply(matched = null, line = line, newTrackId = "ride-1")

        assertNull(result.existing, "there was no track, so no line was replaced")
        assertEquals("ride-1", result.track.id)
        assertEquals("Loop from this ride", result.track.name)
        assertEquals(TrackSource.MANUAL, result.track.source)
        assertEquals(line, result.track.startFinish)
    }

    @Test
    fun `a matched track with no line keeps its own id`() {
        val line = lineNamed("first")

        val result = StartFinishSave.apply(matched = track(), line = line, newTrackId = "ride-1")

        assertNull(result.existing, "the track existed but had no line")
        assertEquals("aruani-grid", result.track.id, "an existing track must not be re-identified")
        assertEquals(line, result.track.startFinish)
    }

    @Test
    fun `replacing a line reports the one that was there`() {
        val old = lineNamed("old")
        val new = lineNamed("new", lat = 13.5)

        val result = StartFinishSave.apply(matched = track(old), line = new, newTrackId = "ride-1")

        assertEquals(old, result.existing)
        assertEquals(new, result.track.startFinish)
        assertEquals("aruani-grid", result.track.id)
    }

    /**
     * The case the test review found missing, and the reason this file exists.
     *
     * Feeding a save's result back in is what the controller does once it stops going
     * stale: the track it just wrote becomes the matched track, so the *next* save must
     * see the line it just placed and report a move. If the controller keeps handing
     * back the pre-save track instead, this is the assertion that fails.
     */
    @Test
    fun `a second save over the first reports the first line as replaced`() {
        val first = lineNamed("first")
        val second = lineNamed("second", lat = 13.9)

        val once = StartFinishSave.apply(matched = track(), line = first, newTrackId = "ride-1")
        val twice = StartFinishSave.apply(matched = once.track, line = second, newTrackId = "ride-2")

        assertEquals(first, twice.existing, "the second save must see the line the first one placed")
        assertEquals(second, twice.track.startFinish)
        assertEquals("aruani-grid", twice.track.id, "a second save must not write a second track")
    }

    /**
     * How the line came to exist is recorded, on both paths.
     *
     * `sourceDetail` is the only trace that this track's start/finish was put there by
     * hand on a phone rather than surveyed or imported. An implementation that drops it
     * satisfies every other case here.
     */
    @Test
    fun `the save records that the line was placed by hand`() {
        val expected = "start/finish placed by hand on the phone"

        val synthetic = StartFinishSave.apply(null, lineNamed("first"), "ride-1")
        val matched = StartFinishSave.apply(track(lineNamed("old")), lineNamed("new"), "ride-1")

        assertEquals(expected, synthetic.track.sourceDetail)
        assertEquals(expected, matched.track.sourceDetail)
    }

    /**
     * Only the start/finish and its sourceDetail change.
     *
     * Attribution is the one that would hurt: it is a licence obligation that travels
     * with the file (see TrackDefinition.attribution), so dropping it on save would turn
     * a correctly credited track into an uncredited one with no error anywhere.
     */
    @Test
    fun `everything else about the track survives the save`() {
        val before = track(lineNamed("old"))

        val after = StartFinishSave.apply(before, lineNamed("new"), "ride-1").track

        assertEquals(before.id, after.id)
        assertEquals(before.name, after.name)
        assertEquals(before.source, after.source)
        assertEquals(before.sectors, after.sectors)
        assertEquals(before.attribution, after.attribution)
        assertEquals(before.notes, after.notes)
    }
}
