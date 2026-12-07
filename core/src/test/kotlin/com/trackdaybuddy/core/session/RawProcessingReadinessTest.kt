package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.LogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The readiness verdict, which said yes for every session we hold and was wrong.
 *
 * Until 2026-11-06 `isReady` was `satelliteGeometry && receiverClock && carrierPhase`
 * and `tdb inspect` printed *"available (ADR valid) - TDCP velocity is on the table"*
 * over all three Aruani sessions. Both halves were false:
 *
 *  - it never checked for **ephemeris**, without which satellite velocity is unknown and
 *    neither Doppler nor carrier phase can be inverted for the motorcycle's own
 *    velocity. No log before format v4 carries a navigation message, so the honest
 *    verdict for every session recorded to date is no, permanently;
 *  - `carrierPhase` was one boolean set on the **first** valid measurement and never
 *    reconsidered, so one good measurement anywhere in seventeen minutes satisfied it.
 *    The requirement is continuity.
 *
 * The measurements below are over the committed Aruani fixtures, which is the point: a
 * verdict about what a file contains has to be tested against the files.
 */
class RawProcessingReadinessTest {

    @Test
    fun `no session recorded before log v4 is ready, and says why`() {
        for (name in SESSIONS) {
            val summary = summarize(name) ?: return
            val r = summary.rawProcessing

            assertFalse(
                r.isReady,
                "$name: a v2 log carries no ephemeris and can never support raw processing",
            )
            assertTrue(
                r.missing.any { it.contains("ephemeris") },
                "$name: the verdict must name the ephemeris as what is missing, got ${r.missing}",
            )
            // Everything else really is there, which is why the old verdict looked
            // right. The satellite geometry and the receiver clock are what v2 was
            // bumped for and they work.
            assertTrue(r.satelliteGeometry, "$name: satellite geometry")
            assertTrue(r.receiverClock, "$name: receiver clock")
            assertTrue(r.carrierPhase.anyValid, "$name: some ADR is valid")

            // Null, not false: these fields did not exist when the file was written, and
            // "we did not ask" is not "the device refused".
            assertNull(
                r.ephemeris.registered,
                "$name: a pre-v4 log cannot say whether capture asked for navigation messages",
            )
            assertEquals(0L, r.ephemeris.messageCount, "$name: navigation messages")
        }
    }

    @Test
    fun `carrier phase is a measured fraction, not a boolean`() {
        // What the old boolean hid. Every one of these sessions would have satisfied it
        // on its first valid measurement; here is what the rest of the session did.
        // These are the phone's numbers, not targets.
        // What the old boolean hid. Every one of these sessions satisfied it on its
        // first valid measurement, and `tdb inspect` then printed "available (ADR valid)
        // - TDCP velocity is on the table" over all three. Here is what the rest of the
        // session did. **Between 6 and 15 % of measurements carried a valid accumulated
        // delta range, and there were 597 to 773 cycle slips in each.** Four
        // measurements is the minimum for a position solution and three for a velocity
        // with a known clock, and S2 and S3 average 2.4 and 2.7 valid per epoch — so
        // carrier phase was not merely discontinuous at Aruani, it was below the
        // geometric minimum most of the time.
        //
        // Every number is the phone's, not a target.
        val expected = mapOf(
            //        measurements, valid ADR, epochs, cycle slips
            "s1" to listOf(45041L, 6948L, 1042L, 773L),
            "s2" to listOf(44692L, 2905L, 1074L, 758L),
            "s3" to listOf(35964L, 2235L, 929L, 597L),
        )
        val expectedPerEpoch = mapOf("s1" to 6.67, "s2" to 2.70, "s3" to 2.41)
        for (name in SESSIONS) {
            val summary = summarize(name) ?: return
            val phase = summary.rawProcessing.carrierPhase
            assertEquals(
                expected[name],
                listOf(
                    phase.measurements,
                    phase.validMeasurements,
                    phase.epochs,
                    phase.cycleSlips,
                ),
                "$name: measurements, valid ADR, epochs, cycle slips",
            )
            assertEquals(
                expectedPerEpoch[name]!!,
                phase.validPerEpoch!!,
                0.01,
                "$name: valid ADR measurements per epoch",
            )
            // Over 99 % valid and about 43 usable per epoch, which is a healthy raw
            // stream — and exactly why the missing ephemeris is the binding constraint
            // rather than the phase.
            // The headline, pinned as an inequality as well as a number, so a change in
            // either direction is visible: nowhere near the "available" the old verdict
            // claimed.
            assertTrue(
                phase.validFraction!! < 0.20,
                "$name: valid fraction ${phase.validFraction} — the old verdict called " +
                    "this available",
            )
            assertTrue(
                summary.rawProcessing.limits.any { it.contains("accumulated delta range") },
                "$name: the fraction must be reported as a caveat, got " +
                    "${summary.rawProcessing.limits}",
            )
            assertTrue(
                summary.rawProcessing.limits.any { it.contains("cycle slip") },
                "$name: the slips must be reported, got ${summary.rawProcessing.limits}",
            )
        }
    }

    @Test
    fun `two of the three sessions are below the geometric minimum for a phase solution`() {
        // Three valid measurements per epoch is the floor for a velocity with a known
        // receiver clock, four for a position. This is the number that says carrier
        // phase at Aruani was never going to work, and no boolean could have expressed
        // it. It is also the reason the missing ephemeris is not the only thing standing
        // between these sessions and TDCP — it is merely the permanent one.
        val belowMinimum = SESSIONS.filter { name ->
            val summary = summarize(name) ?: return
            (summary.rawProcessing.carrierPhase.validPerEpoch ?: 0.0) < 3.0
        }
        assertEquals(listOf("s2", "s3"), belowMinimum, "sessions averaging under three valid ADR per epoch")
    }

    @Test
    fun `a clock jump is reported as a caveat rather than folded into the verdict`() {
        // Presence is one question and usability another. The verdict claims only
        // presence; anything that would fight a solver is said separately, because a
        // caveat folded into a yes is a caveat nobody reads.
        val ready = RawProcessingReadiness(
            satelliteGeometry = true,
            receiverClock = true,
            ephemeris = EphemerisObservations(messageCount = 500, satellitesWithMessages = 12),
            carrierPhase = CarrierPhaseContinuity(
                measurements = 1000,
                epochs = 100,
                validMeasurements = 900,
                resets = 3,
                cycleSlips = 2,
            ),
            clockDiscontinuities = 1,
        )
        assertTrue(ready.isReady, "every input is present")
        assertEquals(emptyList<String>(), ready.missing)
        assertTrue(ready.limits.any { it.contains("clock jump") }, ready.limits.toString())
        assertTrue(ready.limits.any { it.contains("reset") }, ready.limits.toString())
        assertTrue(ready.limits.any { it.contains("cycle slip") }, ready.limits.toString())
        assertTrue(ready.limits.any { it.contains("90 %") }, ready.limits.toString())
    }

    @Test
    fun `one valid measurement in a whole session no longer satisfies the verdict`() {
        // The defect, stated as a test. This is a session with a single valid ADR among
        // ten thousand measurements and a full ephemeris; it is "ready" on presence and
        // the continuity figure is what says it is hopeless. The old boolean said yes
        // and offered no number at all.
        val summarizer = SessionSummarizer()
        summarizer.accept(LogRecord.GnssStatus(1L, listOf(satellite())))
        summarizer.accept(clock(1L))
        summarizer.accept(LogRecord.GnssNavigationMessage(1L, 0x0101, 3, 1, 1, 1, ByteArray(40)))
        for (i in 0 until 10_000) {
            summarizer.accept(
                measurement(
                    tNanos = 1L + i / 40 * 1_000_000_000L,
                    // Exactly one measurement with ADR bit 0 set.
                    adrState = if (i == 0) 1 else 0,
                ),
            )
        }
        val r = summarizer.summarize(truncated = false).rawProcessing

        assertEquals(1L, r.carrierPhase.validMeasurements)
        assertEquals(10_000L, r.carrierPhase.measurements)
        assertTrue(
            r.carrierPhase.validFraction!! < 0.001,
            "one in ten thousand is what the old boolean accepted as carrier phase",
        )
        // And the verdict is no, because below three valid measurements per epoch there
        // is nothing to solve. The old boolean said yes on this exact data.
        assertFalse(r.isReady, "one valid measurement in a session is not carrier phase")
        assertTrue(
            r.missing.any { it.contains("usable carrier phase") },
            "the verdict must say the phase is unusable, got ${r.missing}",
        )
        // The Doppler path is open on this session, and that is the point of reporting
        // the two separately: it needs the ephemeris and the clock, not the phase.
        assertTrue(r.dopplerVelocityPossible, "ephemeris and clock are both present here")
    }

    private fun satellite() = LogRecord.GnssSatellite(
        constellation = 1,
        svid = 3,
        azimuthDeg = 120f,
        elevationDeg = 45f,
        cn0DbHz = 40f,
        usedInFix = true,
        hasEphemeris = true,
        hasAlmanac = true,
    )

    private fun clock(tNanos: Long) = LogRecord.GnssClock(
        tNanos = tNanos,
        timeNanos = 1_000_000L,
        fullBiasNanos = -1_477_533_352_144_344_101L,
        biasNanos = 0.0,
        driftNanosPerSecond = 1.0,
        hardwareClockDiscontinuityCount = 49,
        leapSecond = 0,
        presentFields = LogRecord.GnssClock.HAS_FULL_BIAS or LogRecord.GnssClock.HAS_BIAS,
    )

    private fun measurement(tNanos: Long, adrState: Int) = LogRecord.GnssMeasurement(
        tNanos = tNanos,
        constellation = 1,
        svid = 3,
        cn0DbHz = 40f,
        pseudorangeRateMps = -500.0,
        pseudorangeRateUncertaintyMps = 0.1f,
        accumulatedDeltaRangeM = 12.5,
        adrState = adrState,
        carrierFrequencyHz = 1_575_420_000f,
    )

    private fun summarize(name: String): SessionSummary? {
        val f = findUp("tests/fixtures/sessions/track-aruani-$name-20261101.tdblog")
        assumeTrue(f != null, "$name fixture not found — run from inside the repository")
        assumeTrue(
            f!!.length() > LFS_POINTER_MAX_BYTES,
            "${f.name} is a Git LFS pointer. Run `git lfs pull` — see handbook/dev-setup.html.",
        )
        return summaries.getOrPut(name) { SessionSummarizer.summarize(f) }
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

    private companion object {
        val SESSIONS = listOf("s1", "s2", "s3")
        const val LFS_POINTER_MAX_BYTES = 1024L

        /** Three 25 MB sessions, summarized once for the whole class. */
        val summaries = mutableMapOf<String, SessionSummary>()
    }
}
