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
        "road-bangalore-pixel-s1-20261114.tdblog" to 7L,
        "road-bangalore-pixel-s2-20261114.tdblog" to 2L,
        "track-aruani-pixel-s1-20261205.tdblog" to 4L,
        "track-aruani-pixel-s2-20261205.tdblog" to 10L,
        "track-aruani-pixel-s3-20261205.tdblog" to 4L,
    )

    /**
     * Backward steps on a **sensor** channel, per fixture. Zero for every other.
     *
     * Separate from the fix invariant above because they are a different fact with a
     * different meaning. A fix stepping back against its own provider is a defect: it
     * is the invariant [SessionIngest] relies on. A receiver-clock record arriving out
     * of order is a curiosity — nothing differences it, and no rider-visible number
     * comes from its order.
     *
     * Until 2026-11-15 the test below asserted `outOfOrderTimestamps == 0` and said in
     * its message that a provider had stepped back against itself. That total also
     * counts sensor channels, so when `road-bangalore-pixel-s1-20261114` arrived with
     * one out-of-order `gnss_clock` record the suite failed with a message naming the
     * wrong cause. The counts are pinned apart now, and the message each one carries is
     * the one its own evidence supports.
     */
    private val expectedChannelSteps = mapOf(
        "road-bangalore-pixel-s1-20261114.tdblog" to 1L, // gnss_clock
    )

    @Test
    fun `no committed fixture has a provider step back against itself`() {
        val files = fixtures()
        for (file in files) {
            val integrity = summarize(file).integrity
            assertEquals(
                0L, integrity.outOfOrderByStream[IntegrityReport.FIX_WITHIN_PROVIDER] ?: 0L,
                "${file.name}: a FIX stepped back against its own provider — a real defect, " +
                    "not interleave, and the invariant SessionIngest relies on",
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

    /**
     * The sensor channels, pinned apart from the fixes.
     *
     * Not folded into the test above: these do not mean the same thing, and a suite
     * that fails for either with one message cannot say which happened.
     */
    @Test
    fun `out-of-order records on sensor channels are pinned per fixture`() {
        for (file in fixtures()) {
            val integrity = summarize(file).integrity
            val onChannels = integrity.outOfOrderByStream
                .filterKeys { it != IntegrityReport.FIX_WITHIN_PROVIDER }
            assertEquals(
                expectedChannelSteps[file.name] ?: 0L, onChannels.values.sum(),
                "${file.name}: sensor-channel ordering changed — $onChannels",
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

        /**
         * The largest cross-provider step in any fixture: 230.168905 ms, in
         * `road-bangalore-pixel-s2-20261114`.
         *
         * This is a tripwire, not a tolerance — it is set to the exact largest value
         * measured so that anything bigger stops the suite and gets looked at. It was
         * 136.01482 ms (`road-bangalore-pocket-r3-20261106`) until 2026-11-15.
         *
         * Looked at, as the tripwire asks. At t=333 s a FUSED fix stamped 333.417 s
         * arrives after a GNSS fix stamped 333.647 s. The FUSED stream has its own
         * cadence either side of it (333.305, 334.212) while GNSS lands on 333.647 and
         * 334.647, so the two are simply running at different rates with different
         * delivery lag, and `tNanos` is when the fix was valid rather than when it
         * reached us. That is the mechanism
         * [IntegrityReport.outOfOrderTimestamps] already describes, at a larger size
         * than the Note 10 ever showed. Not a clock fault: a provider whose clock had
         * drifted would step back against **itself**, and the test above proves none
         * does.
         */
        const val MAX_MEASURED_REORDER_NANOS = 230_168_905L

        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
