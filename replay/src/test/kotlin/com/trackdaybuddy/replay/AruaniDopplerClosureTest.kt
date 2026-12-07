package com.trackdaybuddy.replay

import com.trackdaybuddy.core.gnss.DopplerVelocitySolver
import com.trackdaybuddy.core.gnss.GpsEphemeris
import com.trackdaybuddy.core.metric.Metric
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs

/**
 * The raw-Doppler solve against the Aruani session 1 log and a real day's ephemeris.
 *
 * ## Why this is evidence and not a demonstration
 *
 * The first test is the one that counts. The solve's fourth unknown is the receiver's
 * own clock drift, and nothing in `:core` ever reads `GnssClock.driftNanosPerSecond` —
 * the drift is estimated from the pseudorange rates and the ephemeris alone. The
 * receiver computed its own drift independently, by its own means, and wrote it into the
 * log. Requiring the two to agree therefore checks the entire chain at once: absolute
 * GPS time out of the clock record, the week unrolling, the orbit model, the satellite
 * velocity, the line of sight, the sign convention of `pseudorangeRateMps`, and the
 * least squares. Any of those being wrong moves the estimate by far more than the
 * tolerance below.
 *
 * It is worth being precise about what this does **not** establish. The ephemeris comes
 * from a file fetched from IGS after the ride, so the subframe framing and decode in
 * `:core` are not exercised here at all — no committed session is format v4 and none
 * carries a navigation message. And no reference measured the motorcycle's actual speed
 * at Aruani, so nothing here says the solved speed is *right*, only that it is
 * self-consistent with the receiver's own clock and its own stated accuracies.
 */
class AruaniDopplerClosureTest {

    private val session: File? by lazy {
        findUp("tests/fixtures/sessions/track-aruani-s1-20261101.tdblog")
    }
    private val ephemeris: File? by lazy {
        findUp("tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz")
    }

    private val solved by lazy {
        val s = requireNotNull(session)
        val e = requireNotNull(ephemeris)
        Doppler.solveSession(s, e)
    }

    @Test
    fun `the solved receiver clock drift agrees with the receiver's own`() {
        if (!available()) return
        val (gnss, epochs) = solved
        val ours = epochs.filter { it.isSolved }.map { it.clockDriftMps }.sorted()
        assertTrue(ours.size > 300, "only ${ours.size} epochs solved; expected hundreds")

        // What the receiver said, converted to the same units the fourth unknown is in.
        val theirs = gnss.clocks
            .map { it.driftNanosPerSecond * 1e-9 * GpsEphemeris.SPEED_OF_LIGHT_MPS }
            .filter { it != 0.0 }
            .sorted()
        assumeTrue(theirs.isNotEmpty(), "this log reports no receiver clock drift to compare with")

        val oursMedian = ours[ours.size / 2]
        val theirsMedian = theirs[theirs.size / 2]
        assertEquals(
            theirsMedian,
            oursMedian,
            2.0,
            "the solve estimated the receiver clock drift as $oursMedian m/s and the " +
                "receiver itself reported $theirsMedian m/s; these are computed by " +
                "completely different means from different inputs, so a disagreement " +
                "larger than 2 m/s out of about 388 means something in the chain is wrong",
        )
    }

    @Test
    fun `the residuals are the size the receiver's own stated accuracies predict`() {
        if (!available()) return
        val (_, epochs) = solved
        val normalised = epochs.filter { it.isSolved }.map { it.normalisedResidualRms }.sorted()
        assertTrue(normalised.isNotEmpty())
        val median = normalised[normalised.size / 2]
        assertTrue(
            median in 0.2..2.0,
            "the normalised residual RMS median is $median. Near one means the model " +
                "closes to within the receiver's own stated Doppler accuracy. Far above " +
                "one would mean the model is wrong or those accuracies are optimistic; " +
                "far below, that they are pessimistic and the gate is too loose",
        )
    }

    @Test
    fun `the solved speeds are physically possible on a kart track`() {
        if (!available()) return
        val (_, epochs) = solved
        val speeds = epochs.mapNotNull { (it.groundSpeedMps as? Metric.Known)?.value }.sorted()
        assertTrue(speeds.isNotEmpty())
        assertTrue(
            speeds.last() < 60.0,
            "the fastest solved speed was ${speeds.last()} m/s. Aruani Grid is a one " +
                "kilometre kart track; 60 m/s is 216 km/h and nothing there goes that fast",
        )
        assertTrue(
            speeds[speeds.size / 2] in 3.0..25.0,
            "the median solved speed was ${speeds[speeds.size / 2]} m/s, which is not a " +
                "trackday",
        )
        // And every solved speed carries a real uncertainty, below the bound the gate
        // enforces, because that is what the gate is.
        for (epoch in epochs.filter { it.isSolved }) {
            val known = epoch.groundSpeedMps as Metric.Known
            assertTrue(
                known.uncertainty > 0.0 &&
                    known.uncertainty <= DopplerVelocitySolver.MAX_USABLE_RATE_UNCERTAINTY_MPS,
                "epoch ${epoch.tNanos} reports uncertainty ${known.uncertainty}",
            )
        }
    }

    @Test
    fun `every unsolved epoch says why, and the reasons add up`() {
        if (!available()) return
        val (_, epochs) = solved
        for (epoch in epochs) {
            if (epoch.isSolved) {
                assertEquals(null, epoch.suppression, "a solved epoch carries no suppression")
            } else {
                assertTrue(
                    epoch.suppression != null,
                    "epoch ${epoch.tNanos} produced no speed and no reason",
                )
                assertTrue(epoch.groundSpeedMps is Metric.Suppressed)
            }
        }
        val solvedCount = epochs.count { it.isSolved }
        val suppressed = epochs.count { it.suppression != null }
        assertEquals(epochs.size, solvedCount + suppressed)
    }

    @Test
    fun `the log carries no ephemeris of its own, which is why this test needs a file`() {
        if (!available()) return
        val (gnss, _) = solved
        assertEquals(
            0,
            gnss.navMessages.size,
            "track-aruani-s1 is log format v2. If this ever fails, a v4 fixture has " +
                "landed and the on-device decode can finally be tested for real",
        )
        // Solving without the external file must therefore produce nothing at all,
        // rather than quietly producing something.
        val (_, withoutEphemeris) = Doppler.solveSession(
            requireNotNull(session),
            ephemerisFile = null,
            maxEpochs = 40,
        )
        assertTrue(withoutEphemeris.isNotEmpty(), "epochs should still be walked")
        assertTrue(
            withoutEphemeris.none { it.isSolved },
            "with no ephemeris at all, no epoch may produce a velocity",
        )
    }

    /**
     * Direction, against a channel the solve never touches.
     *
     * Everything else here tests the *magnitude* of the velocity or the clock. This
     * tests where it points, against the only independent direction available in these
     * logs: the heading implied by two consecutive vendor **positions**. The receiver's
     * own `bearingDeg` would be the natural reference and it cannot be used — at Aruani
     * that channel collapsed, and no fix in this session reports a bearing accuracy
     * (handbook/17-first-trackday-rca.html F5) — but the position channel is a separate
     * solution from the Doppler one, so the chord between fixes is a fair check.
     *
     * The chord heading is itself noisy at 8 m over a second, so the assertion is on the
     * *fraction* that agree rather than on any one epoch.
     */
    @Test
    fun `the solved velocity points the way the vendor positions moved`() {
        if (!available()) return
        val (gnss, epochs) = solved
        val fixes = gnss.fixes.sortedBy { it.tNanos }
        var compared = 0
        var agreed = 0
        for (epoch in epochs) {
            if (!epoch.isSolved) continue
            val velocity = epoch.velocityEnuMps ?: continue
            if (velocity.horizontalNorm < 8.0) continue

            // The pair of fixes bracketing this epoch, one second apart at most.
            val index = fixes.indexOfFirst { it.tNanos >= epoch.tNanos }
            if (index <= 0 || index >= fixes.size) continue
            val before = fixes[index - 1]
            val after = fixes[index]
            val dt = (after.tNanos - before.tNanos) / 1e9
            if (dt <= 0.0 || dt > 1.5) continue
            if (before.speedMps < 8.0 || after.speedMps < 8.0) continue

            val frame = com.trackdaybuddy.core.geo.EnuFrame(
                com.trackdaybuddy.core.geo.GeoPoint(before.latDeg, before.lonDeg, before.altM),
            )
            val step = frame.toEnu(
                com.trackdaybuddy.core.geo.GeoPoint(after.latDeg, after.lonDeg, after.altM),
            )
            if (step.horizontalNorm < 4.0) continue

            val chordHeading = (Math.toDegrees(kotlin.math.atan2(step.x, step.y)) + 360.0) % 360.0
            val ourHeading =
                (Math.toDegrees(kotlin.math.atan2(velocity.x, velocity.y)) + 360.0) % 360.0
            var delta = abs(ourHeading - chordHeading)
            if (delta > 180.0) delta = 360.0 - delta
            compared++
            if (delta < 45.0) agreed++
        }
        assertTrue(
            compared >= 20,
            "only $compared epochs had both a solved velocity above 8 m/s and a usable " +
                "pair of vendor positions; the test needs more than that to mean anything",
        )
        assertTrue(
            agreed.toDouble() / compared > 0.7,
            "only $agreed of $compared solved velocities pointed within 45 degrees of " +
                "the way the vendor positions actually moved, so the direction of the " +
                "solved velocity is probably wrong",
        )
    }

    private fun available(): Boolean {
        val s = session
        val e = ephemeris
        assumeTrue(s != null, "session fixture not found — run from inside the repository")
        assumeTrue(e != null, "ephemeris fixture not found — run from inside the repository")
        assumeTrue(s!!.length() > 1024L, "${s.name} is a Git LFS pointer. Run `git lfs pull`.")
        assumeTrue(e!!.length() > 1024L, "${e.name} is a Git LFS pointer. Run `git lfs pull`.")
        return true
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
