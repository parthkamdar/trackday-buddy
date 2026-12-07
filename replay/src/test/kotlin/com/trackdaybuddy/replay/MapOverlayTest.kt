package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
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
     * looks authoritative and is not" failure handbook/10-product-spec.html §2.6 is about.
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

    /**
     * `tdb map` and `tdb versus` must count the same fixes for the same provider.
     *
     * This is the regression that mattered. `MapSvg` reads raw `LogRecord.GnssFix`
     * records and ignored `GnssFix.provider` entirely, so on a v3 log — which holds one
     * record per epoch *per registered provider* — it drew all of them as one polyline.
     * On `track-aruani-s1-20261107` that was 2006 records over 682 epochs, 662 `gps` +
     * 662 `gps/legacy` + 682 `FUSED_PROVIDER`: three times the points, plus a jump to
     * another receiver's answer and back wherever they disagreed (122 epochs by more
     * than 0.10 m, 21 by more than 1 m; on `road-bangalore-pocket-r3-20261106`, 129
     * epochs by more than 5 m and one by 34 m). `tdb map` said 2006 where `tdb versus`
     * said 662 for the same session, and the two numbers describing one ride could not
     * be reconciled by a reader.
     *
     * So the count is pinned across the two commands rather than to a literal: a
     * literal would have to be updated whenever the fixture changed, and the thing that
     * actually matters is that the two agree.
     *
     * Skips when git-lfs has not been pulled, like `AruaniDopplerClosureTest`.
     */
    @Test
    fun `map draws one provider, and counts it the same way versus does`(@TempDir dir: Path) {
        val log = findUp("tests/fixtures/sessions/track-aruani-s1-20261107.tdblog") ?: return

        for (provider in listOf(FixProvider.GNSS, FixProvider.FUSED, FixProvider.GNSS_LEGACY_REQUEST)) {
            val label = ProviderLabel.of(provider)
            val session = LogReader.open(log).use { SessionIngest.ingest(it.records(), provider) }
            val expected = Versus.Side.of(log.name, session, provider).totalFixes

            val out = File(dir.toFile(), "map-${provider.name}.svg")
            assertEquals(
                0,
                MapSvg.run(listOf(log.path, "--provider", optionName(provider), "--out", out.path)),
                "tdb map --provider ${optionName(provider)} did not succeed",
            )

            // The legend states the count and the stream, which is where a reader
            // reconciles the picture with the numbers.
            val legend = Regex("""(\d+) ${Regex.escape(label)} fixes at 1 Hz""")
                .find(out.readText())
            assertTrue(legend != null, "the legend does not name $label and its fix count")
            assertEquals(
                expected,
                legend!!.groupValues[1].toInt(),
                "map drew a different number of $label fixes than versus counts",
            )
        }
    }

    /**
     * A log holds the three streams in different sizes, so drawing the wrong one is a
     * different picture — not merely a differently labelled one.
     */
    @Test
    fun `the three streams of one log are different sizes`() {
        val log = findUp("tests/fixtures/sessions/track-aruani-s1-20261107.tdblog") ?: return
        val counts = listOf(FixProvider.GNSS, FixProvider.FUSED).map { p ->
            LogReader.open(log).use { SessionIngest.ingest(it.records(), p) }.fixes.size
        }
        assertTrue(
            counts.distinct().size > 1,
            "this fixture no longer distinguishes providers ($counts); the filter is untested",
        )
    }

    /**
     * Asking for a stream a log does not hold says what it does hold.
     *
     * "no fixes" alone sends the reader to look for a broken log, when the usual answer
     * is that the session never registered that provider — every log before format v3
     * carries no provider byte and reads back as `gps`.
     */
    @Test
    fun `a provider the log does not carry is refused, naming what it has`(@TempDir dir: Path) {
        val log = findUp("tests/fixtures/sessions/road-bangalore-pocket-20261028.tdblog") ?: return

        val err = java.io.ByteArrayOutputStream()
        val saved = System.err
        val code = try {
            System.setErr(java.io.PrintStream(err, true))
            MapSvg.run(
                listOf(log.path, "--provider", "fused", "--out", File(dir.toFile(), "x.svg").path),
            )
        } finally {
            System.setErr(saved)
        }

        assertEquals(1, code, "expected a non-zero exit when nothing could be drawn")
        val text = err.toString()
        assertTrue(
            text.contains(ProviderLabel.of(FixProvider.FUSED)),
            "the refusal does not name the provider that was asked for:\n$text",
        )
        assertTrue(
            text.contains(ProviderLabel.of(FixProvider.GNSS)),
            "the refusal does not say which streams the log does hold:\n$text",
        )
    }

    /** An unknown `--provider` is a usage error, not a silently ignored flag. */
    @Test
    fun `an unknown provider name is rejected`() {
        assertEquals(2, MapSvg.run(listOf("ignored.tdblog", "--provider", "satnav")))
    }

    private fun optionName(provider: FixProvider): String = when (provider) {
        FixProvider.GNSS -> "gps"
        FixProvider.FUSED -> "fused"
        FixProvider.GNSS_LEGACY_REQUEST -> "gps-legacy"
        FixProvider.UNKNOWN -> "unknown"
    }

    private fun findUp(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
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
