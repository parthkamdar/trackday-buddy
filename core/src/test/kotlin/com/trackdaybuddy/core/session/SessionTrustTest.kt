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

    /**
     * A straight ride at 1 Hz, written through the real log and the real ingest.
     *
     * Not hand-built `FixSample`s: the verdict reads the [IngestReport] — rejected
     * fixes, gaps — and those are produced by ingest, so a fixture that skipped it
     * would be testing a different object.
     *
     * @param keep which seconds survive, for fix loss.
     * @param poorEvery every n-th fix is logged at 48 m, which the quality filter
     *   rejects. Zero for none.
     */
    private fun session(
        seconds: Int,
        accuracyM: Float,
        satellites: Int,
        keep: (Int) -> Boolean = { true },
        poorEvery: Int = 0,
    ): Session {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { w ->
            for (i in 0..seconds) {
                if (!keep(i)) continue
                val poor = poorEvery > 0 && i % poorEvery == 0
                w.writeGnssFix(
                    tNanos = i.toLong() * 1_000_000_000L,
                    latDeg = 12.9716 + i * 1e-5,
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
