package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Pins what the out-of-order timestamps in our logs actually are, over every committed
 * session fixture, so the next person reads that this was reasoned about rather than
 * tuned away.
 *
 * Until 2026-11-13 the integrity check counted backward steps on the merged fix channel
 * and called both 2026-11-08 Pixel logs "NOT CLEAN — 10 out-of-order timestamps". A
 * per-record walk of all sixteen fixtures found:
 *
 *  - every backward step in any channel is on the fix channel;
 *  - every one is between two **different** providers;
 *  - none is longer than 136 ms — delivery latency, not a clock fault;
 *  - **no provider ever steps back, or repeats a timestamp, against itself.**
 *
 * So the merged channel is legitimately non-monotonic — `tNanos` is when the fix was
 * valid, records are written when it arrived, and three listeners deliver at different
 * latencies — and the integrity check was asking for the wrong invariant. It now checks
 * per provider (see [IntegrityReport.outOfOrderTimestamps]) and reports the merged count
 * as [IntegrityReport.crossProviderReorders].
 *
 * The Pixel's "exactly 10 in each log, on sessions of different length" is five moments,
 * each putting the GNSS and the GNSS_LEGACY_REQUEST copy of one fix behind a FUSED fix
 * stamped up to 92 ms later. Both logs hold the same five, with identical step sizes,
 * because both installs were recording the same streams over the same minutes; the
 * probe's extra 46 s simply had none. Not a start-up transient: the first is 27 s in.
 * On the Note 10 the direction is the reverse — FUSED arrives behind GNSS — which is
 * what tests/fixtures/sessions/README.md guessed for 2026-11-06 without a provider
 * column to confirm it. It is now confirmed.
 */
class FixOrderingFixtureTest {

    /** Cross-provider reorders per fixture, measured 2026-11-13. Zero for every other. */
    private val expectedReorders = mapOf(
        "road-bangalore-pocket-r1-20261106.tdblog" to 5L,
        "road-bangalore-pocket-r2-20261106.tdblog" to 1L,
        "road-bangalore-pocket-r3-20261106.tdblog" to 63L,
        "track-aruani-s2-20261107.tdblog" to 1L,
        "track-aruani-s4-20261107.tdblog" to 1L,
        "walk-twoapp-pixel-main-20261108.tdblog" to 10L,
        "walk-twoapp-pixel-probe-20261108.tdblog" to 10L,
    )

    @Test
    fun `no committed fixture has a provider step back against itself`() {
        val files = fixtures()
        for (file in files) {
            val integrity = summarize(file).integrity
            assertEquals(
                0L, integrity.outOfOrderTimestamps,
                "${file.name}: a stream stepped back against itself — a real defect, not interleave",
            )
            assertEquals(
                expectedReorders[file.name] ?: 0L, integrity.crossProviderReorders,
                "${file.name}: cross-provider reorder count changed",
            )
            assertTrue(
                integrity.maxCrossProviderReorderNanos <= MAX_MEASURED_REORDER_NANOS,
                "${file.name}: a cross-provider step of ${integrity.maxCrossProviderReorderNanos} ns " +
                    "is longer than any seen when this was reasoned about — look at it",
            )
        }
    }

    @Test
    fun `both Pixel walk logs are clean, and say how much they reordered`() {
        for (name in PIXEL_LOGS) {
            val file = fixture(name) ?: continue
            val integrity = summarize(file).integrity
            assertTrue(integrity.isClean, "$name should now be clean: $integrity")
            assertEquals(10L, integrity.crossProviderReorders, name)
            assertEquals(92_410_183L, integrity.maxCrossProviderReorderNanos, name)
        }
    }

    @Test
    fun `ingest drops nothing from any provider on the Pixel walk logs`() {
        // The consumer's view of the same invariant: SessionIngest takes one provider at
        // a time and drops a fix whose time is <= the last it kept.
        for (name in PIXEL_LOGS) {
            val file = fixture(name) ?: continue
            for (provider in listOf(FixProvider.GNSS, FixProvider.FUSED, FixProvider.GNSS_LEGACY_REQUEST)) {
                val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), provider) }
                assertTrue(session.fixes.isNotEmpty(), "$name has $provider fixes")
                assertEquals(0, session.ingest.outOfOrderDropped, "$name / $provider")
            }
        }
    }

    private fun summarize(file: File): SessionSummary = LogReader.open(file).use { reader ->
        val s = SessionSummarizer()
        reader.records().forEach(s::accept)
        s.summarize(reader.truncated)
    }

    private fun fixtures(): List<File> {
        val dir = fixtureDir()
        assumeTrue(dir != null, "fixture directory not found — run from inside the repository")
        val files = dir!!.listFiles { f -> f.name.endsWith(".tdblog") }!!.sortedBy { it.name }
        assumeTrue(files.all { it.length() > LFS_POINTER_MAX_BYTES }, "LFS pointers present — run `git lfs pull`")
        // Every fixture named above must still exist, or the table is pinning nothing.
        val names = files.map { it.name }.toSet()
        for (name in expectedReorders.keys) assertTrue(name in names, "$name is missing")
        return files
    }

    private fun fixture(name: String): File? {
        val f = fixtureDir()?.let { File(it, name) }
        assumeTrue(f != null && f.isFile, "$name not found")
        assumeTrue(f!!.length() > LFS_POINTER_MAX_BYTES, "$name is an LFS pointer — run `git lfs pull`")
        return f
    }

    private fun fixtureDir(): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, "tests/fixtures/sessions")
            if (candidate.isDirectory) return candidate
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        val PIXEL_LOGS = listOf(
            "walk-twoapp-pixel-main-20261108.tdblog",
            "walk-twoapp-pixel-probe-20261108.tdblog",
        )

        /** road-bangalore-pocket-r3-20261106: 136.01482 ms, the largest in any fixture. */
        const val MAX_MEASURED_REORDER_NANOS = 136_014_820L

        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
