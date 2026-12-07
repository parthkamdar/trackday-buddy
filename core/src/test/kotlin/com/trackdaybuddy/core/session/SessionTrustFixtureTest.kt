package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The trust verdict, against the sessions it exists because of.
 *
 * Every assertion here is over a committed recording, never synthetic data. A synthetic
 * session cannot tell us whether the thresholds are in the right place, because we would
 * be choosing both the data and the answer — and choosing both is exactly how the lap
 * debounce came to reject genuine laps (handbook/17-first-trackday-rca.html F3).
 *
 * Two of these are the acceptance condition for the verdict existing at all:
 * `track-aruani-s3` must come back untimeable — it is the session that produced one lap
 * out of nine and opened the debrief with a lap time of 5:06 — and
 * `road-bangalore-pocket` must not.
 *
 * The measured figures asserted below are the ones tabulated in 17 §1, so if ingest or
 * the arithmetic drifts, this fails against the document rather than against itself.
 */
class SessionTrustFixtureTest {

    @Test
    fun `the session that produced one lap out of nine cannot be timed`() {
        val trust = trustOf("track-aruani-s3-20261101.tdblog") ?: return

        assertEquals(
            SessionTrust.Verdict.UNTIMEABLE,
            trust.verdict,
            "session 3 was judged timeable: ${trust.reasons}",
        )
        assertFalse(trust.canTimeLaps)
        assertTrue(
            trust.headline.contains("too poor to time"),
            "the lead sentence does not say what is wrong: '${trust.headline}'",
        )
        // 17 §1: median h-accuracy 24 m, 24 % of the fixes missing against 1 Hz.
        assertEquals(24.0, trust.medianHorizontalAccuracyM!!, 0.001, "median h-accuracy")
        assertEquals(0.24, trust.fixLossFraction, 0.01, "fix loss against 1 Hz")
        assertTrue(
            trust.reasons.any { it.contains("24 m") },
            "the reason does not carry the figure it rests on: ${trust.reasons}",
        )
    }

    @Test
    fun `the failure case cannot be timed either`() {
        val trust = trustOf("track-aruani-s2-20261101.tdblog") ?: return

        // 13 RaceChrono-timed laps; we reported 4. 17 §1: 24 m median, 13 % fix loss.
        assertEquals(SessionTrust.Verdict.UNTIMEABLE, trust.verdict, trust.reasons.toString())
        assertEquals(24.0, trust.medianHorizontalAccuracyM!!, 0.001, "median h-accuracy")
        assertEquals(0.13, trust.fixLossFraction, 0.01, "fix loss against 1 Hz")
    }

    @Test
    fun `the best of the three track sessions is timeable, and says it is not ordinary`() {
        val trust = trustOf("track-aruani-s1-20261101.tdblog") ?: return

        // Session 1 passes the accuracy threshold — 8 m median, because six of its
        // seventeen minutes were spent stationary in the paddock — and its distance
        // was still 26 % low (17 §4). So it is timed, and the rider is told the
        // receiver was not itself: 15 satellites against the 17–36 this phone uses
        // while riding, 3 % of fixes missing, 27 of 1012 too poor to use.
        assertEquals(
            SessionTrust.Verdict.DEGRADED,
            trust.verdict,
            "session 1 was reported as ordinary: ${trust.reasons}",
        )
        assertTrue(trust.canTimeLaps, "session 1 is timeable and was not timed")
        assertEquals(8.0, trust.medianHorizontalAccuracyM!!, 0.001, "median h-accuracy")
        assertEquals(0.03, trust.fixLossFraction, 0.01, "fix loss against 1 Hz")
        assertTrue(trust.reasons.isNotEmpty(), "a degraded verdict with no reason given")
    }

    @Test
    fun `an ordinary road session is not held back`() {
        val trust = trustOf("road-bangalore-pocket-20261028.tdblog") ?: return

        assertEquals(
            SessionTrust.Verdict.NOMINAL,
            trust.verdict,
            "a clean 5-minute road session was flagged: ${trust.reasons}",
        )
        assertTrue(trust.canTimeLaps)
        assertTrue(trust.headline.isEmpty(), "a nominal session was given a headline")
        assertTrue(trust.reasons.isEmpty(), "a nominal session was given reasons")
        assertEquals(8.0, trust.medianHorizontalAccuracyM!!, 0.001, "median h-accuracy")
        assertEquals(23, trust.medianSatellitesUsed, "median satellites")
    }

    @Test
    fun `the worst good session we hold still passes`() {
        // Urban Bangalore at night in a thigh bag, close to worst-case multipath and
        // 21.7 minutes of it. If the thresholds were tuned until the track sessions
        // failed and nothing checked the other direction, this is where that would
        // show up: 12 of its 1294 fixes were rejected, which is the measured figure
        // MIN_USABLE_FIX_RATIO is set from.
        val trust = trustOf("road-bangalore-thighbag-20261028.tdblog") ?: return

        assertTrue(
            trust.canTimeLaps,
            "the primary road fixture was ruled untimeable: ${trust.reasons}",
        )
        assertEquals(8.0, trust.medianHorizontalAccuracyM!!, 0.001, "median h-accuracy")
    }

    @Test
    fun `the map warning is there exactly when the trace should not be believed`() {
        val bad = trustOf("track-aruani-s3-20261101.tdblog") ?: return
        val good = trustOf("road-bangalore-pocket-20261028.tdblog") ?: return

        assertTrue(bad.mapWarning.contains("24 m"), "the map carries no figure: ${bad.mapWarning}")
        assertTrue(good.mapWarning.isEmpty(), "a clean ride's map was warned about")
    }

    private fun trustOf(name: String): SessionTrust? {
        val file = available(findFixture(name)) ?: return null
        return LogReader.open(file).use { SessionTrust.of(SessionIngest.ingest(it.records())) }
    }

    /** Returns the fixture, or null after declaring the test skipped. See RoadSessionFixtureTest. */
    private fun available(file: File?): File? {
        assumeTrue(file != null, "fixture not found — run from inside the repository")
        val f = file!!
        assumeTrue(
            f.length() > LFS_POINTER_MAX_BYTES,
            "${f.name} is a Git LFS pointer, not a session. Install git-lfs and run " +
                "`git lfs pull` — see handbook/dev-setup.html.",
        )
        return f
    }

    private fun findFixture(name: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, "tests/fixtures/sessions/$name")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
