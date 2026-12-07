package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.R
import com.trackdaybuddy.format.track.TrackLine
import java.io.File
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Which of two things the start/finish button is about to do, and which it just did.
 *
 * A track learned from a ridden lap gets a start/finish line placed for it, and that
 * line can land in the wrong place. So the button cannot simply disappear once a line
 * exists — the rider needs it to move one. What it must not do is keep saying "Place",
 * because pressing it then replaces a line the rider never meant to touch, and nothing
 * afterwards says so.
 *
 * The mapping lives in [StartFinishText] rather than inline in the composable for the
 * same reason [PlacementSummary] does: `MapController` takes a `Context`, so nothing
 * that goes through it can be exercised on a plain JVM. The wording is the part worth
 * pinning, and this is the seam where it can be.
 */
class StartFinishTextTest {

    /** A line in the shape the placement flow produces — the values do not matter, its presence does. */
    private fun line() = TrackLine(
        name = "Start/finish",
        centerLatDeg = 13.0,
        centerLonDeg = 77.5,
        bearingDeg = 90.0,
        widthM = 12.0,
        uniDirectional = true,
    )

    // ---- The button ---------------------------------------------------------------

    @Test
    fun `a track with no line offers to place one`() {
        assertEquals(R.string.map_place, StartFinishText.button(existing = null, placing = false))
    }

    @Test
    fun `a track that already has a line offers to move it, not to place another`() {
        assertEquals(R.string.map_move, StartFinishText.button(existing = line(), placing = false))
    }

    @Test
    fun `while placing on a fresh track the button cancels`() {
        assertEquals(R.string.map_place_cancel, StartFinishText.button(existing = null, placing = true))
    }

    @Test
    fun `while placing over an existing line the button still cancels`() {
        assertEquals(R.string.map_place_cancel, StartFinishText.button(existing = line(), placing = true))
    }

    /**
     * The branch is on whether a line exists, not on what is in it.
     *
     * A line imported from elsewhere, or one placed by hand, or one that is not
     * uni-directional are all still "there is already a line here". Pinned because an
     * implementation that inspected the fields would pass every other case in this file.
     */
    @Test
    fun `any line at all counts, whatever is in it`() {
        val odd = TrackLine(
            name = "imported line",
            centerLatDeg = -31.6,
            centerLonDeg = 149.2,
            bearingDeg = null,
            widthM = 3.5,
            uniDirectional = false,
            importedType = 7,
        )

        assertEquals(R.string.map_move, StartFinishText.button(existing = odd, placing = false))
        assertEquals(R.string.map_move_saved, StartFinishText.savedTitle(existing = odd))
        assertEquals(R.string.map_move_saved_note, StartFinishText.savedNote(existing = odd))
    }

    // ---- The confirmation ---------------------------------------------------------

    @Test
    fun `saving a first line reports it as saved`() {
        assertEquals(R.string.map_place_saved, StartFinishText.savedTitle(existing = null))
    }

    @Test
    fun `saving over an existing line reports it as moved`() {
        assertEquals(R.string.map_move_saved, StartFinishText.savedTitle(existing = line()))
    }

    @Test
    fun `the note for a first line says the track now times sessions`() {
        assertEquals(R.string.map_place_saved_note, StartFinishText.savedNote(existing = null))
    }

    @Test
    fun `the note for a moved line says laps are timed from the new one`() {
        assertEquals(R.string.map_move_saved_note, StartFinishText.savedNote(existing = line()))
    }

    // ---- The copy itself ----------------------------------------------------------

    /**
     * Every case above asserts a resource *id*, which cannot see the English behind it.
     *
     * That leaves one failure this file would otherwise wave through: swapping the title
     * and the note text inside `strings.xml`. The ids would still be chosen correctly
     * and the phone would show the note where the title goes. So read the file.
     *
     * The placeholders matter as much as the words. `map_move_saved` is formatted with
     * the track name and `map_move_saved_note` with the saved file name; a string that
     * dropped its `%1$s` would throw nothing and silently lose the argument.
     *
     * Read as UTF-8 explicitly rather than with the platform default: the expected text
     * contains an em dash, and on a JDK whose default charset is not UTF-8 this would
     * fail for a reason that has nothing to do with the code under test.
     */
    @Test
    fun `the new strings exist, with their copy and their placeholder`() {
        val xml = stringsXml().readText(Charsets.UTF_8)

        assertTrue(
            xml.contains("""<string name="map_move">Move start/finish</string>"""),
            "map_move is missing or reworded",
        )
        assertTrue(
            xml.contains("""<string name="map_move_saved">Start/finish moved on %1${'$'}s</string>"""),
            "map_move_saved is missing, reworded, or lost its %1\$s",
        )
        assertTrue(
            xml.contains(
                """<string name="map_move_saved_note">%1${'$'}s — laps here are now timed from the new line.</string>""",
            ),
            "map_move_saved_note is missing, reworded, or lost its %1\$s",
        )
    }

    /** Unit tests run from the module directory or the repo root depending on how Gradle was invoked. */
    private fun stringsXml(): File {
        val candidates = listOf(
            File("src/main/res/values/strings.xml"),
            File("app/src/main/res/values/strings.xml"),
        )
        return candidates.firstOrNull { it.isFile }
            ?: error("strings.xml not found from ${File(".").absolutePath} — tried ${candidates.joinToString()}")
    }
}
