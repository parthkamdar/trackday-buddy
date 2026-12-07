package com.trackdaybuddy.core.debrief

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionTrust
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * What the pipeline does with a session it cannot time, on the session it could not time.
 *
 * The whole of 17 F6 is here: the app had 24 m median accuracy and 24 % fix loss in hand
 * and still opened session 3's debrief with a lap time of 5:06 for a circuit that laps
 * in a minute. Flagging the laps was not enough — every one of them was already marked
 * "0 clean of 3" and the times were read anyway — so the laps are not produced at all.
 *
 * Over the committed Aruani fixture and the real track file, because the point is what
 * happens to *that* session.
 */
class DebriefPipelineTrustTest {

    @Test
    fun `the session that cannot be timed gets no laps at all, and says why first`() {
        val session = session("track-aruani-s3-20261101.tdblog") ?: return
        val track = track() ?: return

        val result = DebriefPipeline.run(session, track)

        assertEquals(SessionTrust.Verdict.UNTIMEABLE, result.trust.verdict)
        assertTrue(result.laps.laps.isEmpty(), "laps were timed on untimeable data")
        assertTrue(result.laps.crossings.isEmpty(), "a gate crossing was claimed")
        assertEquals(0, result.debrief.card.totalLaps, "the card still counts laps")
        assertNull(result.debrief.card.bestLapSeconds, "a best lap survived: this is 17 F6")
        assertTrue(
            result.limitations.first().contains("too poor to time"),
            "the debrief does not lead with the verdict: ${result.limitations}",
        )
        assertTrue(
            result.limitations.any { it.contains("24 m") },
            "the figure behind the verdict is not given: ${result.limitations}",
        )
        assertTrue(result.trust.mapWarning.isNotEmpty(), "the map carries no health warning")
    }

    @Test
    fun `the ride is still described, because it still happened`() {
        // Suppressing the laps must not suppress the session. The rider rode 15
        // minutes and is entitled to know what was in them (ADR 0010) — with the
        // caveat above it, which is the part that was missing.
        val session = session("track-aruani-s3-20261101.tdblog") ?: return
        val track = track() ?: return

        val result = DebriefPipeline.run(session, track)

        assertTrue(
            result.digest.distanceM is Metric.Known,
            "the whole session was withheld, not just its lap times",
        )
        assertTrue(result.digest.fixCount > 500, "only ${result.digest.fixCount} fixes reached the digest")
    }

    @Test
    fun `nothing invents a second reason for the missing laps`() {
        // "You never crossed the start/finish line" would be a different and false
        // explanation, and it is what the pipeline said before the verdict existed.
        val session = session("track-aruani-s3-20261101.tdblog") ?: return
        val track = track() ?: return

        val limitations = DebriefPipeline.run(session, track).limitations

        assertTrue(
            limitations.none { it.contains("never crossed") || it.contains("No clean laps") },
            "the pipeline guessed at a second reason: $limitations",
        )
    }

    private fun session(name: String) =
        fixture("tests/fixtures/sessions/$name")?.let { file ->
            LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        }

    private fun track() =
        fixture("tracks/aruani-grid.tdbtrack")?.let { TrackDefinition.fromJson(it.readText()) }

    /** Returns the file, or null after declaring the test skipped. See RoadSessionFixtureTest. */
    private fun fixture(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        var found: File? = null
        while (dir != null && found == null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) found = candidate
            dir = dir.parentFile
        }
        assumeTrue(found != null, "$relative not found — run from inside the repository")
        assumeTrue(
            found!!.length() > LFS_POINTER_MAX_BYTES || !relative.endsWith(".tdblog"),
            "${found.name} is a Git LFS pointer, not a session. Install git-lfs and run " +
                "`git lfs pull` — see handbook/dev-setup.html.",
        )
        return found
    }

    private companion object {
        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
