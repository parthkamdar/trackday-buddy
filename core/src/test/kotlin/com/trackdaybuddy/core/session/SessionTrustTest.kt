package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Each threshold, one at a time, on a session built to cross exactly that one.
 *
 * The verdict is judged against the real Aruani sessions in [SessionTrustFixtureTest],
 * which is where the question "are the thresholds in the right place" is answered.
 * This file answers a different and narrower one: does each check fire on the channel
 * it claims to, and only on that channel. Synthetic data is the right instrument for
 * that and the wrong one for the other, because here the answer is a property of the
 * rule rather than of any ride.
 */
class SessionTrustTest {

    @Test
    fun `a clean 1 Hz session with a full sky is nominal`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 6f, satellites = 24))

        assertEquals(SessionTrust.Verdict.NOMINAL, trust.verdict, trust.reasons.toString())
        assertTrue(trust.canTimeLaps)
    }

    @Test
    fun `accuracy past the measured gate window is the one thing that stops timing`() {
        // 12 m is the worst position noise at which a 40-45 m gate has been measured to
        // find every lap (handbook/16). The receiver's ladder puts the next rung at 16 m.
        val good = SessionTrust.of(session(seconds = 600, accuracyM = 12f, satellites = 24))
        val bad = SessionTrust.of(session(seconds = 600, accuracyM = 16f, satellites = 24))

        assertTrue(good.canTimeLaps, "12 m is inside the measured window and was refused")
        assertFalse(bad.canTimeLaps, "16 m is outside it and was timed anyway")
        assertEquals(SessionTrust.Verdict.UNTIMEABLE, bad.verdict)
    }

    @Test
    fun `a collapsed satellite count is reported without suppressing the session`() {
        // 17 F1's mechanism, not its consequence. The consequence is position accuracy,
        // which is what the timing threshold is measured against, so suppressing on
        // both would count one failure twice.
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 8f, satellites = 9))

        assertEquals(SessionTrust.Verdict.DEGRADED, trust.verdict)
        assertTrue(trust.canTimeLaps)
        assertTrue(
            trust.reasons.any { it.contains("9 satellites") },
            "the reason does not name the count: ${trust.reasons}",
        )
    }

    @Test
    fun `fix loss is measured against the 1 Hz the receiver actually runs at`() {
        // Two seconds in every eight is 25 %, which is session 3's figure (17 §1),
        // and in 3-second holes rather than 1-second ones so that the gap counter sees
        // them too — a dropout is longer than two sampling intervals (SessionIngest).
        val trust = SessionTrust.of(
            session(seconds = 600, accuracyM = 8f, satellites = 24, keep = { it % 8 > 1 }),
        )

        assertEquals(0.25, trust.fixLossFraction, 0.01)
        assertEquals(SessionTrust.Verdict.DEGRADED, trust.verdict)
        assertTrue(
            trust.reasons.any { it.contains("25%") },
            "the reason does not carry the figure: ${trust.reasons}",
        )
        assertTrue(trust.dropouts > 0, "600 seconds with a quarter of them missing found no gaps")
    }

    @Test
    fun `rejected fixes are counted and named, because the filter is not the villain`() {
        // 17 §3 measured that rejecting poor fixes costs under 1 % of distance. A low
        // usable ratio is a symptom worth printing, not a reason to refuse the session.
        val trust = SessionTrust.of(
            // Worse than 32 m is rejected by FixClassifier; one second in ten here.
            session(seconds = 600, accuracyM = 8f, satellites = 24, poorEvery = 10),
        )

        assertTrue(trust.canTimeLaps, "the quality filter suppressed a timeable session")
        assertEquals(SessionTrust.Verdict.DEGRADED, trust.verdict)
        assertTrue(trust.rejectedFixes > 0)
        assertTrue(
            trust.reasons.any { it.contains("too poor to use") },
            "rejected fixes were counted and not mentioned: ${trust.reasons}",
        )
    }

    @Test
    fun `a session with nothing usable in it says so rather than dividing by zero`() {
        // One fix. Nothing can be measured between a single moment and itself.
        val trust = SessionTrust.of(session(seconds = 0, accuracyM = 6f, satellites = 24))

        assertEquals(SessionTrust.Verdict.UNTIMEABLE, trust.verdict)
        assertTrue(
            trust.reasons.single().contains("good enough to use"),
            trust.reasons.toString(),
        )
    }

    @Test
    fun `an empty session is untimeable and reports no figures it does not have`() {
        val empty = SessionIngest.ingest(emptySequence())
        val trust = SessionTrust.of(empty)

        assertEquals(SessionTrust.Verdict.UNTIMEABLE, trust.verdict)
        assertTrue(trust.medianHorizontalAccuracyM == null, "an accuracy was invented")
        assertTrue(trust.medianSatellitesUsed == null, "a satellite count was invented")
    }

    @Test
    fun `every reason reads as a sentence a rider could act on`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 24f, satellites = 9))

        assertTrue(trust.reasons.isNotEmpty())
        for (reason in trust.reasons) {
            assertTrue(reason.endsWith("."), "'$reason' is not a sentence")
            assertFalse(reason.contains("%"), "'$reason' carries an unformatted placeholder")
            assertFalse(reason.contains('_'), "'$reason' reads like an identifier")
        }
    }

    // ---- The accuracy limit depends on how fast the receiver samples ----------------

    /**
     * Case 1 and 9. 13 m is past the 1 Hz limit and inside the 2 Hz one.
     *
     * Measured, not argued: `track-aruani-pixel-s2-20261205` sat at 13.11 m median on a
     * 2.05 Hz Pixel and our lap times matched the rider's RaceChrono export on all six
     * laps, worst disagreement 188 ms. The session this rule used to refuse is a session
     * we time correctly.
     *
     * The caveat is the other half of the rule. Lap times appear, so the rider has to be
     * told how much to trust them, and "about a second" is session 3's measured worst
     * (782, 1199 and 1224 ms out of thirteen laps).
     */
    @Test
    fun `at 2 Hz, 13 m is timed and the rider is told a lap can be a second out`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 13f, satellites = 24, hz = 2.0))

        assertEquals(SessionTrust.Verdict.DEGRADED, trust.verdict, trust.reasons.toString())
        assertTrue(trust.canTimeLaps, "a 2 Hz session at 13 m was refused")
        val reason = trust.reasons.firstOrNull { it.contains("13 m") }
        assertTrue(reason != null, "no reason carries the figure it rests on: ${trust.reasons}")
        assertTrue(
            reason!!.contains("out by about a second"),
            "the rider is shown lap times with no idea how far out they are: '$reason'",
        )
    }

    /** Case 2 — the band is inclusive at its top, where the measured headroom runs out. */
    @Test
    fun `at 2 Hz, 14 m is still timed`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 14f, satellites = 24, hz = 2.0))

        assertEquals(SessionTrust.Verdict.DEGRADED, trust.verdict, trust.reasons.toString())
        assertTrue(trust.canTimeLaps, "14 m is the limit itself and was refused")
    }

    /** Case 3 — and one metre past it is refused, because nothing above 14 m is measured at 2 Hz. */
    @Test
    fun `at 2 Hz, past 14 m the session is not timed`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 15f, satellites = 24, hz = 2.0))

        assertEquals(SessionTrust.Verdict.UNTIMEABLE, trust.verdict)
        assertFalse(trust.canTimeLaps)
    }

    /**
     * Case 4 — the headline case against loosening this for everyone.
     *
     * The same 13 m on a 1 Hz receiver stays untimeable. Half as many fixes cross the
     * same timing gate, and 12 m is still the worst noise at which 1 Hz timing has been
     * measured to work. An implementation that simply raised the constant to 14 passes
     * cases 1-3 and fails here.
     */
    @Test
    fun `at 1 Hz, 13 m is still too poor to time`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 13f, satellites = 24))

        assertEquals(SessionTrust.Verdict.UNTIMEABLE, trust.verdict)
        assertFalse(trust.canTimeLaps, "the slow receiver's 12 m limit was abandoned")
    }

    /** Case 5 — a slow receiver inside its own limit is unaffected by any of this. */
    @Test
    fun `at 1 Hz, 11 m is timed as it always was`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 11f, satellites = 24))

        assertTrue(trust.canTimeLaps)
        assertTrue(
            trust.reasons.none { it.contains("Position accuracy") },
            "an accuracy complaint was raised inside the limit: ${trust.reasons}",
        )
    }

    /** Cases 6 and 9 — below the band nothing is said about accuracy, and nothing about a second. */
    @Test
    fun `at 2 Hz, 11 m says nothing about accuracy at all`() {
        val trust = SessionTrust.of(session(seconds = 600, accuracyM = 11f, satellites = 24, hz = 2.0))

        assertEquals(SessionTrust.Verdict.NOMINAL, trust.verdict, trust.reasons.toString())
        assertTrue(
            trust.reasons.none { it.contains("second") },
            "a clean session was given the noisy session's caveat: ${trust.reasons}",
        )
    }

    /**
     * Cases 7 and 8 — which side of the rate boundary a session falls on.
     *
     * The nominal rates here are 1.5 and 1.4; the rates the verdict actually measures are
     * marginally higher, 1.5017 and 1.4017, because the generator writes an inclusive
     * sample at both ends. Exactly 1.5 Hz cannot be produced by this harness, so the
     * window between 1.4017 and 1.5017 is untested and a session landing inside it is not
     * pinned by anything here. The package fixes the comparison as "at or above 1.5".
     */
    @Test
    fun `the rate boundary decides which limit applies`() {
        val fast = SessionTrust.of(session(seconds = 600, accuracyM = 13f, satellites = 24, hz = 1.5))
        val slow = SessionTrust.of(session(seconds = 600, accuracyM = 13f, satellites = 24, hz = 1.4))

        assertTrue(fast.canTimeLaps, "1.5 Hz took the slow receiver's limit")
        assertFalse(slow.canTimeLaps, "1.4 Hz took the fast receiver's limit")
    }

    /**
     * A straight ride at 1 Hz, written through the real log and the real ingest.
     *
     * Not hand-built `FixSample`s: the verdict reads the [IngestReport] — rejected
     * fixes, gaps — and those are produced by ingest, so a fixture that skipped it
     * would be testing a different object.
     *
     * @param keep which samples survive, for fix loss.
     * @param poorEvery every n-th fix is logged at 48 m, which the quality filter
     *   rejects. Zero for none.
     * @param hz how often a fix is written. The default of 1.0 is the Note 10, which
     *   every case above was written against; 2.0 is the Pixel 10. The position step is
     *   divided by [hz] so that ground speed does not change with the rate — only the
     *   number of fixes crossing a given stretch of ground does, which is the whole
     *   reason a faster receiver tolerates more position noise.
     */
    private fun session(
        seconds: Int,
        accuracyM: Float,
        satellites: Int,
        keep: (Int) -> Boolean = { true },
        poorEvery: Int = 0,
        hz: Double = 1.0,
    ): Session {
        val intervalNanos = (1_000_000_000.0 / hz).toLong()
        val samples = (seconds * hz).toInt()
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { w ->
            for (i in 0..samples) {
                if (!keep(i)) continue
                val poor = poorEvery > 0 && i % poorEvery == 0
                w.writeGnssFix(
                    tNanos = i.toLong() * intervalNanos,
                    latDeg = 12.9716 + i * 1e-5 / hz,
                    lonDeg = 77.5946,
                    altM = 900.0,
                    speedMps = 20f,
                    bearingDeg = 0f,
                    horizontalAccuracyM = if (poor) 48f else accuracyM,
                    speedAccuracyMps = 0.4f,
                    bearingAccuracyDeg = 2f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = satellites,
                    provider = FixProvider.GNSS,
                )
            }
        }
        return SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }
}
