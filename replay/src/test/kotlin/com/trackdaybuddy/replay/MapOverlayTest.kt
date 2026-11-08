package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * `tdb map --overlay`: two rides drawn on one picture.
 *
 * The artefact a two-phone ride is actually opened to look at. The thing that can go
 * wrong silently is the frame: an `EnuFrame` is anchored at its session's first fix, so
 * building the second ride its own frame places it relative to where *it* started, and
 * two phones that began recording a few metres apart then draw as two rides that
 * diverge by that offset — a picture of a problem that does not exist, on the one
 * command whose whole job is to show whether a problem exists.
 */
class MapOverlayTest {

    /**
     * A session overlaid on itself must draw exactly twice over itself.
     *
     * This is the frame test, and it is the only one that cannot be satisfied by a
     * near-miss: any difference in frame, bounds or projection between the base ride
     * and the overlay shows up here as two different sets of coordinates for identical
     * input.
     */
    @Test
    fun `a ride overlaid on itself draws over itself exactly`(@TempDir dir: Path) {
        val svg = renderOverlay(dir, overlaySelf = true)

        val a = segments(svg, COLOUR_A)
        val b = segments(svg, COLOUR_B)
        assertTrue(a.isNotEmpty(), "the base ride drew nothing:\n${svg.take(400)}")
        assertEquals(a, b, "the overlay was placed in a different frame from the base ride")
    }

    /** Two rides, two colours, and a legend saying which is which. */
    @Test
    fun `each ride is drawn in its own colour and named in the legend`(@TempDir dir: Path) {
        val svg = renderOverlay(dir, overlaySelf = false)

        assertTrue(segments(svg, COLOUR_A).isNotEmpty(), "ride A was not drawn")
        assertTrue(segments(svg, COLOUR_B).isNotEmpty(), "ride B was not drawn")
        assertTrue(svg.contains("base.tdblog"), "the base log is not named in the legend")
        assertTrue(svg.contains("other.tdblog"), "the overlaid log is not named in the legend")
    }

    /**
     * Colour means identity in an overlay, and the picture has to say so.
     *
     * A single ride is coloured by speed. Two speed-coloured rides would be
     * indistinguishable, so an overlay uses flat colour — and an overlay that looks
     * exactly like the speed-coloured map while meaning something else is the "map that
     * looks authoritative and is not" failure docs/10-product-spec.html §2.6 is about.
     */
    @Test
    fun `the overlay says colour is identity and not speed`(@TempDir dir: Path) {
        val svg = renderOverlay(dir, overlaySelf = false)

        assertTrue(
            svg.contains("colour is which log, not speed"),
            "the overlay does not say what its colours mean:\n$svg",
        )
    }

    /** Without `--overlay`, nothing about the single-ride map changes. */
    @Test
    fun `one log still draws one speed-coloured ride`(@TempDir dir: Path) {
        val log = File(dir.toFile(), "base.tdblog")
        write(log, laps = 3, seed = 1)
        val out = File(dir.toFile(), "single.svg")

        assertEquals(0, MapSvg.run(listOf(log.path, "--out", out.path)))

        val svg = out.readText()
        assertTrue(segments(svg, COLOUR_A).isEmpty(), "a single ride should not use the overlay colours")
        assertFalse(svg.contains("colour is which log"), "the overlay legend leaked into a single map")
        // The speed ramp is what a single ride is coloured by, and SpeedScale emits
        // per-segment colours that are neither the overlay palette nor the fixed
        // track/line colours.
        assertTrue(
            Regex("""stroke="#[0-9a-f]{6}"""").findAll(svg).map { it.value }.distinct().count() > 3,
            "a single ride is no longer coloured by speed:\n${svg.take(600)}",
        )
    }

    private fun renderOverlay(dir: Path, overlaySelf: Boolean): String {
        val base = File(dir.toFile(), "base.tdblog")
        write(base, laps = 3, seed = 1)
        val other = if (overlaySelf) {
            base
        } else {
            File(dir.toFile(), "other.tdblog").also { write(it, laps = 5, seed = 7) }
        }
        val out = File(dir.toFile(), "overlay.svg")

        assertEquals(
            0,
            MapSvg.run(listOf(base.path, "--overlay", other.path, "--out", out.path)),
            "tdb map --overlay did not succeed",
        )
        return out.readText()
    }

    private fun write(target: File, laps: Int, seed: Int) {
        SyntheticSession.write(
            target = target,
            laps = laps,
            injectGnssGap = false,
            injectDroppedSamples = false,
            seed = seed,
        )
    }

    /** The drawn segments of one colour, as text, so two sets can be compared exactly. */
    private fun segments(svg: String, colour: String): List<String> {
        val block = Regex("""<g stroke="$colour"[^>]*>(.*?)</g>""", RegexOption.DOT_MATCHES_ALL)
            .find(svg) ?: return emptyList()
        return Regex("""<line [^>]*/>""").findAll(block.groupValues[1]).map { it.value }.toList()
    }

    private companion object {
        const val COLOUR_A = "#4ec9ff"
        const val COLOUR_B = "#ffb14e"
    }
}
