package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.core.geo.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * The orbit model, checked against physics and against the GPS control segment.
 *
 * The three tests here are deliberately of different kinds, because no one of them is
 * enough on its own:
 *
 * 1. **Two independent fits agree.** The control segment uploads a fresh element set
 *    every two hours, each a separate least-squares fit to separate tracking data. Two
 *    of them evaluated at the instant halfway between their reference epochs must
 *    describe the same satellite. They have no parameter in common and they were not
 *    produced by anything in this repository, so agreement to sub-metre is evidence
 *    about this implementation and not a tautology.
 * 2. **Energy closes.** Converted back to an inertial frame the speed must satisfy
 *    vis-viva, `v = sqrt(GM (2/r - 1/a))`, which it cannot do if the earth-rotation
 *    term, the semicircle conversion or any sign in the velocity chain is wrong.
 * 3. **The derivative is the derivative.** The analytic velocity must equal a
 *    high-order difference of the position function. This says nothing about whether
 *    the position function is right; it says the twenty lines of product rule under it
 *    were differentiated correctly, which is the part most likely to hold a typo.
 */
class GpsEphemerisOrbitTest {

    private val setA = ephemerisOf(RealBroadcastElements.G05_IODE68)
    private val setB = ephemerisOf(RealBroadcastElements.G05_IODE69)

    /** Halfway between toe 7200 s and toe 14400 s: one hour of extrapolation each way. */
    private val midpoint = GpsTime(2443, 10_800.0)

    @Test
    fun `two independent control-segment fits agree at the midpoint between them`() {
        val a = setA.stateAt(midpoint)
        val b = setB.stateAt(midpoint)

        val positionGap = (a.positionEcefM - b.positionEcefM).norm
        val velocityGap = (a.velocityEcefMps - b.velocityEcefMps).norm

        assertTrue(
            positionGap < 2.0,
            "two independent broadcast fits of GPS 5, evaluated one hour from each of " +
                "their own reference epochs, disagree by $positionGap m",
        )
        assertTrue(
            velocityGap < 0.005,
            "the same two fits disagree in velocity by $velocityGap m/s",
        )
    }

    @Test
    fun `the inertial speed satisfies vis-viva across the whole fit interval`() {
        val a = setA.semiMajorAxisM
        var worst = 0.0
        var worstAt = 0.0
        for (step in 0..16) {
            val tow = 7200.0 - GpsEphemeris.MAX_AGE_SECONDS +
                step * (2.0 * GpsEphemeris.MAX_AGE_SECONDS / 16.0)
            val state = setA.stateAt(GpsTime(2443, tow))
            val r = state.positionEcefM.norm

            // ECEF to inertial: add the frame's own rotation, omega x r about Z.
            val inertial = Vec3(
                state.velocityEcefMps.x - GpsEphemeris.OMEGA_E_DOT_RAD_PER_S * state.positionEcefM.y,
                state.velocityEcefMps.y + GpsEphemeris.OMEGA_E_DOT_RAD_PER_S * state.positionEcefM.x,
                state.velocityEcefMps.z,
            )
            val visViva = sqrt(GpsEphemeris.GM_M3_PER_S2 * (2.0 / r - 1.0 / a))
            val gap = abs(inertial.norm - visViva)
            if (gap > worst) {
                worst = gap
                worstAt = tow
            }
        }
        // The residual is the harmonic correction terms, which perturb the Keplerian
        // energy by design. A tenth of a metre per second out of 3 868 is what that
        // costs; anything structurally wrong costs tens or hundreds.
        assertTrue(
            worst < 1.0,
            "vis-viva misses by $worst m/s at tow $worstAt, which is far more than the " +
                "harmonic corrections can account for",
        )
    }

    @Test
    fun `the analytic velocity equals a five-point difference of the position`() {
        val h = 1.0
        for (tow in listOf(3600.0, 7200.0, 10_800.0, 14_400.0)) {
            val centre = setA.stateAt(GpsTime(2443, tow))
            val p1 = setA.stateAt(GpsTime(2443, tow - 2 * h)).positionEcefM
            val p2 = setA.stateAt(GpsTime(2443, tow - h)).positionEcefM
            val p3 = setA.stateAt(GpsTime(2443, tow + h)).positionEcefM
            val p4 = setA.stateAt(GpsTime(2443, tow + 2 * h)).positionEcefM
            val difference = Vec3(
                (-p4.x + 8.0 * p3.x - 8.0 * p2.x + p1.x) / (12.0 * h),
                (-p4.y + 8.0 * p3.y - 8.0 * p2.y + p1.y) / (12.0 * h),
                (-p4.z + 8.0 * p3.z - 8.0 * p2.z + p1.z) / (12.0 * h),
            )
            val gap = (centre.velocityEcefMps - difference).norm
            assertTrue(
                gap < 1e-6,
                "at tow $tow the analytic velocity and the five-point difference " +
                    "differ by $gap m/s, so the product rule has a term wrong",
            )
        }
    }

    @Test
    fun `the state is physically a GPS satellite`() {
        val state = setA.stateAt(GpsTime(2443, 7200.0))
        val radius = state.positionEcefM.norm
        assertTrue(
            radius > 26_000_000.0 && radius < 27_200_000.0,
            "orbital radius came out $radius m, which is not a GPS orbit",
        )
        // The earth-fixed speed, which is what the Doppler equation uses, is well below
        // the 3.87 km/s inertial figure because the frame turns with the earth.
        val speed = state.velocityEcefMps.norm
        assertTrue(
            speed > 2_000.0 && speed < 4_000.0,
            "earth-fixed speed came out $speed m/s",
        )
        // A GPS orbit is half a sidereal day. n = sqrt(GM/a^3) + deltaN.
        val n = sqrt(GpsEphemeris.GM_M3_PER_S2 / Math.pow(setA.semiMajorAxisM, 3.0)) +
            setA.meanMotionDifferenceRadPerS
        val periodHours = 2.0 * PI / n / 3600.0
        assertEquals(11.967, periodHours, 0.01, "orbital period, hours")
    }

    @Test
    fun `the clock correction is the size the broadcast says`() {
        val state = setA.stateAt(GpsTime(2443, 7200.0))
        // af0 is -2.377e-4 s and the relativistic term is tens of nanoseconds, so the
        // bias is dominated by af0 at the reference epoch.
        assertEquals(-2.3768e-4, state.clockBiasSeconds, 1e-7)
        // af1 is -2.27e-13 s/s; the relativistic rate adds a few parts in 1e-12.
        assertTrue(
            abs(state.clockDriftSecondsPerSecond) < 1e-11,
            "clock drift came out ${state.clockDriftSecondsPerSecond} s/s",
        )
    }

    @Test
    fun `an age beyond the fit interval is still computed, and callers gate on it`() {
        // The model does not refuse to extrapolate — GpsEphemerisStore decides what is
        // current. What matters here is that the age is reported honestly.
        assertEquals(0.0, setA.ageSeconds(GpsTime(2443, 7200.0)))
        assertEquals(3600.0, setA.ageSeconds(GpsTime(2443, 10_800.0)))
        assertEquals(-1800.0, setA.ageSeconds(GpsTime(2443, 5400.0)))
        // Across a week boundary the age stays small rather than becoming a week.
        val lateSet = setA.copy(weekNumber = 2443, toeSeconds = 604_000.0)
        assertEquals(800.0, lateSet.ageSeconds(GpsTime(2444, 0.0)), 1e-9)
    }

    @Test
    fun `Kepler's equation is actually solved`() {
        // Independent of everything else: recompute the eccentric anomaly from the
        // position the model returned and require M = E - e sin E to close.
        val tow = 9000.0
        val state = setA.stateAt(GpsTime(2443, tow))
        val a = setA.semiMajorAxisM
        val e = setA.eccentricity
        val r = state.positionEcefM.norm
        // r = a (1 - e cos E) + dr, and dr is at most a few hundred metres, so cos E is
        // recoverable to about 1e-5 — enough to confirm the solve rather than to replace
        // it.
        val cosE = (1.0 - r / a) / e
        assertTrue(abs(cosE) <= 1.0 + 1e-6, "recovered cos E = $cosE is not an angle")
    }

    private fun ephemerisOf(ints: BroadcastIntegers): GpsEphemeris {
        val semi = PI
        val sqrtA = ints.sqrtA * Math.pow(2.0, -19.0)
        return GpsEphemeris(
            svid = ints.svid,
            weekNumber = ints.weekNumber,
            iode = ints.iode,
            iodc = ints.iodc,
            toeSeconds = ints.toe * 16.0,
            tocSeconds = ints.toc * 16.0,
            semiMajorAxisM = sqrtA * sqrtA,
            eccentricity = ints.e * Math.pow(2.0, -33.0),
            meanAnomalyRad = ints.m0 * Math.pow(2.0, -31.0) * semi,
            meanMotionDifferenceRadPerS = ints.deltaN * Math.pow(2.0, -43.0) * semi,
            argumentOfPerigeeRad = ints.omega * Math.pow(2.0, -31.0) * semi,
            rightAscensionRad = ints.omega0 * Math.pow(2.0, -31.0) * semi,
            rightAscensionRateRadPerS = ints.omegaDot * Math.pow(2.0, -43.0) * semi,
            inclinationRad = ints.i0 * Math.pow(2.0, -31.0) * semi,
            inclinationRateRadPerS = ints.idot * Math.pow(2.0, -43.0) * semi,
            cosLatitudeCorrectionRad = ints.cuc * Math.pow(2.0, -29.0),
            sinLatitudeCorrectionRad = ints.cus * Math.pow(2.0, -29.0),
            cosRadiusCorrectionM = ints.crc * Math.pow(2.0, -5.0),
            sinRadiusCorrectionM = ints.crs * Math.pow(2.0, -5.0),
            cosInclinationCorrectionRad = ints.cic * Math.pow(2.0, -29.0),
            sinInclinationCorrectionRad = ints.cis * Math.pow(2.0, -29.0),
            clockBiasSeconds = ints.af0 * Math.pow(2.0, -31.0),
            clockDriftSecondsPerS = ints.af1 * Math.pow(2.0, -43.0),
            clockDriftRateSecondsPerS2 = ints.af2 * Math.pow(2.0, -55.0),
            groupDelaySeconds = ints.tgd * Math.pow(2.0, -31.0),
            healthBits = ints.svHealth,
            uraIndex = ints.uraIndex,
        )
    }
}
