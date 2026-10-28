package com.trackdaybuddy.format.track

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.File

class RaceChronoImportTest {

    /** The real share exported from RaceChrono on the Note 10. */
    private val fixture = File("../tests/fixtures/tracks/track_aruani_1.rcz")

    @Test
    fun `coordinates decode as decimal minutes scaled by one hundred thousand`() {
        // 77264325 -> 772.64325 minutes -> 12 deg 52.643' -> 12.877387 deg.
        // This is the assertion that pins the encoding. Two other readings also yield
        // a valid latitude and longitude; one of them lands 50 km away, so getting it
        // wrong would be silent and would ruin every lap time measured against it.
        val imported = RaceChronoImport.read(fixture)
        val first = imported.track.unclassifiedLines.first { it.name == "New trap" }
        assertEquals(12.877387, first.centerLatDeg, 1e-6)
        assertEquals(77.743318, first.centerLonDeg, 1e-6)
    }

    @Test
    fun `the rejected encodings would have been obviously wrong`() {
        val imported = RaceChronoImport.read(fixture)
        val lat = imported.track.unclassifiedLines.first().centerLatDeg
        val lon = imported.track.unclassifiedLines.first().centerLonDeg
        // degrees x 1e7 would put this track in Somalia; a binary angle over 2^31 would
        // put it 50 km east of where it is. Both produce "valid" coordinates, which is
        // exactly why the encoding needed pinning rather than eyeballing.
        assertTrue(lat in 12.0..13.5, "latitude $lat is not in the Bangalore region")
        assertTrue(lon in 77.0..78.0, "longitude $lon is not in the Bangalore region")
    }

    @Test
    fun `bearing and width decode as millidegrees and millimetres`() {
        val lines = RaceChronoImport.read(fixture).track.unclassifiedLines
        val narrow = lines.first { it.name == "New trap" }
        assertEquals(271.0, narrow.bearingDeg)
        assertEquals(15.0, narrow.widthM)
        assertTrue(narrow.uniDirectional)
    }

    @Test
    fun `a bearing of zero is treated as unset rather than due north`() {
        val lines = RaceChronoImport.read(fixture).track.unclassifiedLines
        val wide = lines.first { it.name == "New trap (1)" }
        assertNull(wide.bearingDeg, "bearing 0 means the source never set one")
        assertEquals(50.0, wide.widthM)
    }

    @Test
    fun `the two traps are the distance apart that a kart track implies`() {
        val lines = RaceChronoImport.read(fixture).track.unclassifiedLines
        val a = lines[0]
        val b = lines[1]
        val dN = (b.centerLatDeg - a.centerLatDeg) * 111_132.0
        val dE = (b.centerLonDeg - a.centerLonDeg) * 111_320.0 *
            kotlin.math.cos(Math.toRadians(a.centerLatDeg))
        val separation = kotlin.math.hypot(dN, dE)
        // ~130 m. A decoding error in the scale would still give a sane-looking pair of
        // coordinates but an absurd separation, so this is a cheap independent check.
        assertEquals(130.0, separation, 5.0)
    }

    @Test
    fun `start finish is never guessed on import`() {
        val imported = RaceChronoImport.read(fixture)
        assertNull(
            imported.track.startFinish,
            "guessing would produce plausible lap times measured from the wrong place",
        )
        assertFalse(imported.track.isUsableForLapTiming)
        assertEquals(2, imported.track.unclassifiedLines.size)
        assertEquals(listOf(4, 3), imported.rawTrapTypes)
    }

    @Test
    fun `assigning the start finish moves it out of unclassified`() {
        val imported = RaceChronoImport.read(fixture)
        val resolved = RaceChronoImport.withStartFinish(imported.track, "New trap")
        assertTrue(resolved.isUsableForLapTiming)
        assertEquals("New trap", resolved.startFinish?.name)
        assertEquals(1, resolved.unclassifiedLines.size)
        assertEquals("New trap (1)", resolved.unclassifiedLines.single().name)
    }

    @Test
    fun `assigning a line that does not exist fails loudly`() {
        val imported = RaceChronoImport.read(fixture)
        assertThrows<IllegalArgumentException> {
            RaceChronoImport.withStartFinish(imported.track, "nope")
        }
    }

    @Test
    fun `the imported track round trips through tdbtrack json`() {
        val imported = RaceChronoImport.read(fixture)
        val resolved = RaceChronoImport.withStartFinish(imported.track, "New trap")
        assertEquals(resolved, TrackDefinition.fromJson(resolved.toJson()))
    }

    @Test
    fun `a file that is not a rcz is rejected`() {
        val notAZip = File.createTempFile("not", ".rcz").apply {
            writeText("plainly not a zip")
            deleteOnExit()
        }
        assertThrows<RaceChronoImportException> { RaceChronoImport.read(notAZip) }
    }

    @Test
    fun `json without a track object is rejected`() {
        assertThrows<RaceChronoImportException> { RaceChronoImport.parse("""{"id":1}""") }
    }

    @Test
    fun `a track with no traps imports but is not usable for timing`() {
        val t = RaceChronoImport.parse("""{"track":{"name":"Empty","traps":[]}}""")
        assertEquals("Empty", t.track.name)
        assertEquals("empty", t.track.id)
        assertFalse(t.track.isUsableForLapTiming)
        assertTrue(t.track.unclassifiedLines.isEmpty())
    }
}
