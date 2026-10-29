package com.trackdaybuddy.replay

import com.trackdaybuddy.core.compare.LapComparison
import com.trackdaybuddy.core.compare.LapPair
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What `tdb compare` prints.
 *
 * Layout is the executor's to choose; what is pinned is that nothing a reader needs in
 * order to distrust the verdict is missing. A report that prints σ without printing how
 * many laps it came from is the failure mode this guards against — four laps of an
 * eleven-lap session can produce a very convincing number.
 */
class CompareReportTest {

    @Test
    fun `the report names both sides`() {
        val out = Compare.render(passing(), OURS, THEIRS)

        assertTrue(out.contains(OURS), "our source is missing from:\n$out")
        assertTrue(out.contains(THEIRS), "the reference source is missing from:\n$out")
    }

    @Test
    fun `the alignment is reported before the verdict is earned`() {
        val out = Compare.render(passing(), OURS, THEIRS)

        assertTrue(Regex("""\b5\b""").containsMatchIn(out), "the matched lap count is missing")
        assertTrue(
            out.contains("shift", ignoreCase = true),
            "the shift used to align the lists is missing from:\n$out",
        )
    }

    @Test
    fun `laps that fell off either end are reported`() {
        val out = Compare.render(
            passing().copy(ourUnmatched = 2, referenceUnmatched = 1),
            OURS, THEIRS,
        )

        // Two of our laps had no counterpart. That is either a missed crossing or a
        // different session, and both are worth more than the σ underneath it.
        assertTrue(
            out.contains("unmatched", ignoreCase = true) ||
                out.contains("unpaired", ignoreCase = true),
            "unmatched laps are not mentioned in:\n$out",
        )
    }

    @Test
    fun `every paired lap gets a row`() {
        val out = Compare.render(passing(), OURS, THEIRS)

        for (pair in passing().pairs) {
            assertTrue(
                out.contains("%.3f".format(pair.ourSeconds)),
                "lap ${pair.ourIndex} (${pair.ourSeconds}s) has no row in:\n$out",
            )
        }
    }

    @Test
    fun `offset and sigma are both shown, in milliseconds`() {
        val out = Compare.render(passing(), OURS, THEIRS)

        assertTrue(out.contains("ms"), "the units are not stated in:\n$out")
        assertTrue(out.contains("120"), "the 120 ms offset is missing from:\n$out")
        assertTrue(out.contains("18"), "the 18 ms sigma is missing from:\n$out")
    }

    @Test
    fun `a passing gate says so and a failing one does not`() {
        val good = Compare.render(passing(), OURS, THEIRS)
        assertTrue(good.contains("PASS"), "a passing gate must say PASS:\n$good")

        val bad = Compare.render(
            passing().copy(sigmaMs = 240.0),
            OURS, THEIRS,
        )
        assertTrue(bad.contains("FAIL"), "a failing gate must say FAIL:\n$bad")
        assertFalse(
            bad.contains("PASS"),
            "a failing report must not also contain the word PASS:\n$bad",
        )
    }

    @Test
    fun `an unalignable comparison prints the note and no statistics`() {
        val refused = LapComparison(
            pairs = emptyList(),
            shift = 0,
            offsetMs = 0.0,
            sigmaMs = 0.0,
            ourUnmatched = 4,
            referenceUnmatched = 0,
            note = "only 2 laps overlap; 3 are needed before a deviation means anything",
        )
        val out = Compare.render(refused, OURS, THEIRS)

        assertTrue(out.contains(refused.note), "the reason is missing from:\n$out")
        assertFalse(
            out.contains("PASS"),
            "nothing was compared, so nothing passed:\n$out",
        )
        // σ over zero laps is 0.0, and printing it as a result would read as perfect
        // agreement. This is the single most dangerous line this report could print.
        assertFalse(
            Regex("""σ[^\n]*0""").containsMatchIn(out),
            "a sigma was printed for an empty comparison:\n$out",
        )
    }

    private companion object {
        const val OURS = "road-bangalore-pocket-20261028.tdblog"
        const val THEIRS = "racechrono-20261028.csv"

        fun passing() = LapComparison(
            pairs = listOf(
                LapPair(0, 1, 62.400, 62.280, true),
                LapPair(1, 2, 65.100, 64.985, true),
                LapPair(2, 3, 61.200, 61.078, false),
                LapPair(3, 4, 67.300, 67.182, true),
                LapPair(4, 5, 63.800, 63.675, true),
            ),
            shift = 0,
            offsetMs = 120.0,
            sigmaMs = 18.0,
            ourUnmatched = 0,
            referenceUnmatched = 0,
            note = "",
        )
    }
}
