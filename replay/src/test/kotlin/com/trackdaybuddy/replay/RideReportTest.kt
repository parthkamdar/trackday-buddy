package com.trackdaybuddy.replay

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.DistanceMethod
import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.SessionDigest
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
import kotlin.math.abs

/**
 * What `tdb ride` says about distance, and which method it says produced it.
 *
 * ## The defect this exists to stop coming back
 *
 * Until 2026-11-08 the report printed one distance and a footnote saying it came "from
 * the receiver's Doppler channel, not from differencing positions". On
 * `road-bangalore-pocket-r3-20261106` that distance was **7.270 km** and it was the
 * chord sum; the Doppler integration of the same ride is **6.684 km**. The report named
 * the method it was not using, and was wrong by 9 %.
 *
 * Nothing about the figures was broken. `PathLength` changed method on 2026-11-06 and
 * the footnote did not, and no test could tell — because no test read the report. This
 * one reads it.
 */
class RideReportTest {

    /**
     * The headline distance and the chord sum are the same number, computed twice.
     *
     * [Distances] sums `PathLength.between` itself rather than reading the digest, so
     * the two could drift apart. If the digest ever changes method again, this fails
     * here instead of the report quietly labelling the new figure with the old name.
     */
    @Test
    fun `the chord sum in the report is the pipeline's own distance`(@TempDir dir: Path) {
        val session = syntheticSession(dir)
        val digest = SessionDigest.of(session)
        val distances = Distances.of(session.usableFixes)

        val headline = digest.distanceM
        assertTrue(headline is Metric.Known, "the synthetic ride produced no distance")
        headline as Metric.Known

        assertEquals(headline.value, distances.chordM, 1e-9)
        assertEquals(headline.uncertainty, distances.chordSigmaM, 1e-9)
    }

    @Test
    fun `both methods are printed, each named, with its uncertainty`(@TempDir dir: Path) {
        val out = report(dir)

        assertTrue(out.contains("chord sum"), "the chord sum is not named in:\n$out")
        assertTrue(out.contains("Doppler"), "the Doppler figure is not named in:\n$out")
        // Two km figures with a ± each, under the dual-method heading.
        val block = out.substringAfter("HOW FAR, BOTH WAYS").substringBefore("HOW WELL")
        assertEquals(
            2,
            Regex("""km {2}±""").findAll(block).count(),
            "expected a ± on both methods in:\n$block",
        )
    }

    /**
     * The one thing a reader must not be able to miss: the two are different
     * measurements and an external reference is what settles them.
     */
    @Test
    fun `the report says the odometer is what discriminates`(@TempDir dir: Path) {
        val out = report(dir)

        assertTrue(
            out.contains("odometer", ignoreCase = true),
            "nothing points the reader at an external reference in:\n$out",
        )
        assertTrue(
            out.contains("two different measurements"),
            "the report does not say the two figures are independent measurements:\n$out",
        )
    }

    /** The stream the figures came from, because a v3 log holds two (ADR 0014). */
    @Test
    fun `the report names the provider it read`(@TempDir dir: Path) {
        val out = report(dir)

        assertTrue(
            out.contains(ProviderLabel.of(FixProvider.GNSS)),
            "the provider is not named in:\n$out",
        )
    }

    /**
     * The false method note is gone from `core`, so there is nothing left to filter.
     *
     * This test used to assert that `core` *still* emitted "Distance and speed come
     * from the receiver's Doppler channel", so that it would fail the day the real fix
     * landed and tell whoever was there to drop the prefix filter in [RideReport]. That
     * day was 2026-11-13. It now asserts the opposite in both places — the digest
     * carries no such note and the report prints no such sentence — and that every
     * note the digest does carry reaches the report, since there is no filter any more
     * to swallow one.
     */
    @Test
    fun `no method footnote exists, and every real note is printed`(@TempDir dir: Path) {
        val session = syntheticSession(dir)
        val digest = SessionDigest.of(session)
        val out = RideReport.render(session, FixProvider.GNSS, "synthetic.tdblog")

        assertFalse(
            digest.notes.any { it.contains("Doppler channel") || it.contains("differencing positions") },
            "core emits a method note again: ${digest.notes}",
        )
        assertFalse(
            out.contains("come from the receiver's Doppler channel"),
            "the superseded footnote is being printed:\n$out",
        )
        for (note in digest.notes) {
            assertTrue(out.contains(note), "a genuine note is missing: $note\n$out")
        }
    }

    /** The headline row is labelled from the digest's own method, not a typed string. */
    @Test
    fun `the headline distance is labelled with the method the digest reports`(@TempDir dir: Path) {
        val session = syntheticSession(dir)
        val digest = SessionDigest.of(session)
        val out = RideReport.render(session, FixProvider.GNSS, "synthetic.tdblog")

        assertEquals(DistanceMethod.CHORD_SUM, digest.distanceMethod)
        val headline = out.substringAfter("WHAT YOU RODE").lines().first { it.trimStart().startsWith("distance ") }
        assertTrue(headline.endsWith("chord sum"), "headline row: $headline")
    }

    /**
     * `tdb ride`'s Doppler figure and `core`'s one Doppler sum are the same number.
     *
     * [Distances] predates [PathLength.dopplerDistance] and still sums the steps
     * itself; until it is moved onto the core function this pins the two together, so
     * the fifth "Doppler distance" cannot appear here.
     */
    @Test
    fun `the report's Doppler figure is core's canonical Doppler sum`(@TempDir dir: Path) {
        val session = syntheticSession(dir)
        val distances = Distances.of(session.usableFixes)
        val canonical = PathLength.dopplerDistance(session.usableFixes)

        assertTrue(canonical.distanceM > 0.0, "the synthetic ride produced no Doppler distance")
        assertEquals(canonical.distanceM, distances.dopplerM, 1e-9)
        assertEquals(canonical.sigmaM, distances.dopplerSigmaM, 1e-9)
    }

    /**
     * On a ride where the two methods disagree by more than their error bars, the
     * report says so.
     *
     * Without this line a reader who trusts the ± would conclude the methods agree,
     * which is the opposite of what the numbers show. The synthetic ride is noise-free
     * so the two methods agree there; this uses the committed road fixture, which is
     * the session the defect was found on, and skips when LFS has not been pulled.
     */
    @Test
    fun `a disagreement wider than both uncertainties is called out`() {
        val file = findUp("tests/fixtures/sessions/road-bangalore-pocket-r3-20261106.tdblog")
            ?: return
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), FixProvider.GNSS) }
        val distances = Distances.of(session.usableFixes)

        // The fixture this was found on: ~7.27 km of chord against ~6.68 km of Doppler.
        assertTrue(
            abs(distances.chordM - distances.dopplerM) >
                distances.chordSigmaM + distances.dopplerSigmaM,
            "this fixture no longer disagrees by more than its error bars — " +
                "chord ${distances.chordM} ±${distances.chordSigmaM}, " +
                "Doppler ${distances.dopplerM} ±${distances.dopplerSigmaM}",
        )

        val out = RideReport.render(session, FixProvider.GNSS, file.name)
        assertTrue(
            out.contains("larger than both uncertainties"),
            "the report does not flag that the two disagree beyond their sigmas:\n$out",
        )
    }

    private fun report(dir: Path): String =
        RideReport.render(syntheticSession(dir), FixProvider.GNSS, "synthetic.tdblog")

    private fun syntheticSession(dir: Path) = run {
        val log = File(dir.toFile(), "synthetic.tdblog")
        SyntheticSession.write(
            target = log,
            laps = 3,
            injectGnssGap = false,
            injectDroppedSamples = false,
            seed = 1,
        )
        LogReader.open(log).use { SessionIngest.ingest(it.records(), FixProvider.GNSS) }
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
}
