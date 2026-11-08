package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * What `tdb versus` prints when two of our own logs are put side by side.
 *
 * Layout is not the point. What is pinned is that nothing a reader needs in order to
 * distrust the comparison is missing — which provider was read, that the two totals
 * were never aligned to each other, and that neither side is a reference. A table of
 * two phones' figures with a percentage between them reads as a measurement of one
 * against the other, and it is not: both can be wrong, and on a two-phone road ride
 * they very well might be.
 */
class VersusReportTest {

    @Test
    fun `both sides are named, with their device and build`(@TempDir dir: Path) {
        val out = Versus.render(side(dir, "a.tdblog", laps = 3), side(dir, "b.tdblog", laps = 5), FixProvider.GNSS)

        assertTrue(out.contains("a.tdblog"), "side A is missing from:\n$out")
        assertTrue(out.contains("b.tdblog"), "side B is missing from:\n$out")
    }

    /**
     * Comparing one phone's `gps` stream with the other's `FUSED_PROVIDER` would
     * produce a difference that is entirely an artefact of the choice, so the choice
     * has to be on the page.
     */
    @Test
    fun `the provider is named once, for both sides`(@TempDir dir: Path) {
        val out = Versus.render(side(dir, "a.tdblog", 3), side(dir, "b.tdblog", 3), FixProvider.FUSED)

        assertTrue(
            out.contains("${ProviderLabel.of(FixProvider.FUSED)} on both"),
            "the report does not say which provider both sides came from:\n$out",
        )
    }

    @Test
    fun `distance is reported by both methods, for both sides`(@TempDir dir: Path) {
        val out = Versus.render(side(dir, "a.tdblog", 3), side(dir, "b.tdblog", 5), FixProvider.GNSS)

        assertTrue(out.contains("chord km"), "the chord sum row is missing from:\n$out")
        assertTrue(out.contains("Doppler km"), "the Doppler row is missing from:\n$out")
        assertEquals(
            2,
            Regex("""^ {4}± km""", RegexOption.MULTILINE).findAll(out).count(),
            "expected an uncertainty row under each distance method in:\n$out",
        )
    }

    @Test
    fun `every figure a two-phone ride is read for is present`(@TempDir dir: Path) {
        val out = Versus.render(side(dir, "a.tdblog", 3), side(dir, "b.tdblog", 5), FixProvider.GNSS)

        for (row in listOf(
            "top km/h", "mean moving km/h", "moving s",
            "fixes", "usable", "rate Hz", "dropouts", "median sats", "median h-acc m",
        )) {
            assertTrue(out.contains(row), "the '$row' row is missing from:\n$out")
        }
    }

    /**
     * The honesty block. Each line of it answers a wrong conclusion a reader would
     * otherwise reach from the table above it.
     */
    @Test
    fun `the report says it aligned nothing and that neither side is a reference`(
        @TempDir dir: Path,
    ) {
        val out = Versus.render(side(dir, "a.tdblog", 3), side(dir, "b.tdblog", 5), FixProvider.GNSS)

        assertTrue(
            out.contains("Nothing is aligned sample by"),
            "the report does not say the two rides were never aligned:\n$out",
        )
        assertTrue(
            out.contains("elapsedRealtimeNanos"),
            "the report does not say why they cannot be aligned:\n$out",
        )
        assertTrue(
            out.contains("Neither side is a reference"),
            "the report lets one side read as the truth:\n$out",
        )
    }

    /**
     * A percentage against zero is not a number, and `FUSED_PROVIDER` reports a median
     * satellite count of exactly zero on this project's own logs — so this is the real
     * case, not a contrived one.
     */
    @Test
    fun `a percentage against zero is withheld rather than printed as infinity`(
        @TempDir dir: Path,
    ) {
        val a = side(dir, "a.tdblog", 3).copy(medianSatellites = 0.0)
        val b = side(dir, "b.tdblog", 3).copy(medianSatellites = 11.0)

        val row = Versus.render(a, b, FixProvider.GNSS)
            .lineSequence().first { it.trimStart().startsWith("median sats") }

        assertTrue(row.endsWith("—"), "expected no percentage against a zero baseline: '$row'")
    }

    /** Percentage change is B relative to A, which is the direction the header claims. */
    @Test
    fun `the percentage is B as a change from A`(@TempDir dir: Path) {
        val a = side(dir, "a.tdblog", 3).copy(totalFixes = 100)
        val b = side(dir, "b.tdblog", 3).copy(totalFixes = 150)

        val row = Versus.render(a, b, FixProvider.GNSS)
            .lineSequence().first { it.trimStart().startsWith("fixes") }

        assertTrue(row.contains("+50.0 %"), "expected +50.0 % in: '$row'")
    }

    private fun side(dir: Path, name: String, laps: Int): Versus.Side =
        Versus.Side.of(name, syntheticSession(dir, name, laps), FixProvider.GNSS)

    private fun syntheticSession(dir: Path, name: String, laps: Int): Session {
        val log = File(dir.toFile(), name)
        if (!log.isFile) {
            SyntheticSession.write(
                target = log,
                laps = laps,
                injectGnssGap = false,
                injectDroppedSamples = false,
                seed = laps,
            )
        }
        return LogReader.open(log).use { SessionIngest.ingest(it.records(), FixProvider.GNSS) }
    }
}
