package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.SuppressionReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * The velocity solve, against range rates generated from first principles.
 *
 * ## How the observations are made, and why it is not circular
 *
 * The solver models the range rate analytically: a line-of-sight dot product, a
 * satellite velocity from the ephemeris, a Sagnac rate term and the two clock drifts.
 * Generating the test observations from that same expression would test nothing — a sign
 * error in it would cancel.
 *
 * So [trueRangeRateMps] does not use it. It computes the **light time** instead: it
 * rotates both bodies into an inertial frame, solves `c * tau = |rSat(t - tau) -
 * rRx(t)|` for the signal's flight time, and numerically differentiates `c * tau` with
 * respect to the receive epoch. That is the definition of a pseudorange rate, and it
 * contains the transit-time geometry and the Sagnac effect as consequences rather than
 * as terms. If the solver's analytic formulation is right, the two agree; if any sign,
 * frame or rotation in it is wrong, they do not.
 *
 * ## The constellation
 *
 * Real orbits. The two committed broadcast element sets are rotated in right ascension
 * and mean anomaly to make a spread of satellites, each of which is still a physically
 * valid GPS orbit rather than a point placed on a sphere. Satellites below the horizon
 * are dropped, as a receiver drops them.
 */
class DopplerVelocitySolverTest {

    /** Aruani Grid, Bangalore, to within a few hundred metres. Synthetic, as a position. */
    private val receiver = GeoPoint(13.0207, 77.6790, 900.0)
    private val epoch = GpsTime(2443, 9300.0)
    private val c = GpsEphemeris.SPEED_OF_LIGHT_MPS

    @Test
    fun `recovers a known velocity and clock drift from noise-free range rates`() {
        val trueVelocityEnu = Vec3(x = 24.0, y = -9.0, z = 0.3)
        val trueDriftMps = -388.0 // the scale the Aruani receiver clock actually runs at
        val observations = synthesise(trueVelocityEnu, trueDriftMps, sigmaMps = 0.5, noise = null)
        assertTrue(observations.size >= 8, "need a real sky: had ${observations.size}")

        val epochSolution = DopplerVelocitySolver.solve(1L, epoch, receiver, observations)

        val solved = requireNotNull(epochSolution.velocityEnuMps)
        assertEquals(trueVelocityEnu.x, solved.x, 1e-3, "east")
        assertEquals(trueVelocityEnu.y, solved.y, 1e-3, "north")
        assertEquals(trueVelocityEnu.z, solved.z, 1e-3, "up")
        assertEquals(trueDriftMps, epochSolution.clockDriftMps, 1e-3, "receiver clock drift")

        val ground = epochSolution.groundSpeedMps
        assertTrue(ground is Metric.Known, "ground speed was $ground")
        assertEquals(
            sqrt(trueVelocityEnu.x * trueVelocityEnu.x + trueVelocityEnu.y * trueVelocityEnu.y),
            (ground as Metric.Known).value,
            1e-3,
        )
        assertTrue(
            epochSolution.normalisedResidualRms < 1e-3,
            "noise-free observations must leave essentially no residual, got " +
                "${epochSolution.normalisedResidualRms}",
        )
    }

    @Test
    fun `a standstill solves as a standstill`() {
        val observations = synthesise(Vec3.ZERO, -388.0, sigmaMps = 0.5, noise = null)
        val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, observations)
        val velocity = requireNotNull(solved.velocityEnuMps)
        assertTrue(velocity.norm < 1e-3, "solved $velocity for a parked motorcycle")
    }

    /**
     * The whole point of the exercise: the vendor fix's speed is attenuated and this
     * must not be. A 40 m/s solve has to come back as 40 m/s.
     */
    @Test
    fun `recovers speeds across the range a motorcycle rides at`() {
        for (speed in listOf(1.0, 5.0, 13.5, 27.0, 40.0, 60.0)) {
            val heading = 1.1 // radians from north, arbitrary and off-axis on purpose
            val truth = Vec3(speed * sin(heading), speed * cos(heading), 0.0)
            val solved = DopplerVelocitySolver.solve(
                1L, epoch, receiver, synthesise(truth, -388.0, 0.5, null),
            )
            val ground = solved.groundSpeedMps
            assertTrue(ground is Metric.Known, "at $speed m/s the solve gave $ground")
            assertEquals(speed, (ground as Metric.Known).value, 2e-3, "speed $speed")
        }
    }

    @Test
    fun `at the noise the Note 10 reports, the error stays inside the stated uncertainty`() {
        // 0.978 m/s is the median usable pseudorange-rate uncertainty measured on the
        // Aruani session 2 fixture; 0.15 m/s is the floor the same receiver reports.
        for (sigma in listOf(0.15, 0.978, 2.0)) {
            val truth = Vec3(24.0, -9.0, 0.3)
            val random = Random(4242)
            var worst = 0.0
            var inside = 0
            val trials = 200
            repeat(trials) {
                val solved = DopplerVelocitySolver.solve(
                    1L, epoch, receiver, synthesise(truth, -388.0, sigma, random),
                )
                val ground = solved.groundSpeedMps as? Metric.Known ?: return@repeat
                val truthSpeed = truth.horizontalNorm
                val error = abs(ground.value - truthSpeed)
                if (error > worst) worst = error
                // One sigma should hold about two thirds of the time; three sigma
                // essentially always. Assert the loose end, which is the one that
                // catches an uncertainty that is a decoration.
                if (error <= 3.0 * ground.uncertainty) inside++
            }
            assertTrue(
                inside >= (trials * 0.97).toInt(),
                "at sigma $sigma only $inside of $trials solves fell inside three of " +
                    "their own stated uncertainties, so the uncertainty is wrong",
            )
            assertTrue(
                worst < 10.0 * sigma,
                "at sigma $sigma the worst speed error over $trials trials was $worst m/s",
            )
        }
    }

    @Test
    fun `the stated uncertainty tracks the noise it was given`() {
        val truth = Vec3(24.0, -9.0, 0.0)
        val low = DopplerVelocitySolver.solve(
            1L, epoch, receiver, synthesise(truth, -388.0, 0.15, null),
        ).groundSpeedMps as Metric.Known
        val high = DopplerVelocitySolver.solve(
            1L, epoch, receiver, synthesise(truth, -388.0, 1.5, null),
        ).groundSpeedMps as Metric.Known
        // Ten times the measurement sigma, same geometry, so ten times the speed sigma.
        assertEquals(10.0, high.uncertainty / low.uncertainty, 0.05)
    }

    @Test
    fun `too few satellites is suppressed, not solved from four`() {
        val all = synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null)
        for (count in 0..4) {
            val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, all.take(count))
            assertNull(solved.velocityEnuMps, "$count satellites must not produce a velocity")
            val speed = solved.groundSpeedMps
            assertTrue(speed is Metric.Suppressed, "$count satellites gave $speed")
            assertEquals(
                SuppressionReason.NOT_ENOUGH_DATA,
                (speed as Metric.Suppressed).reason,
            )
        }
        // Five is the first count that solves, because it is the first with redundancy.
        assertTrue(DopplerVelocitySolver.solve(1L, epoch, receiver, all.take(5)).isSolved)
    }

    @Test
    fun `an outlier is reported and the epoch is suppressed`() {
        val truth = Vec3(24.0, -9.0, 0.0)
        val clean = synthesise(truth, -388.0, 0.5, null)
        val corrupted = clean.toMutableList()
        // 20 m/s on one satellite: a cycle-slip-scale error, well inside the physical
        // range of a satellite range rate, so nothing but the residual test sees it.
        corrupted[2] = corrupted[2].copy(
            pseudorangeRateMps = corrupted[2].pseudorangeRateMps + 20.0,
        )

        val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, corrupted)
        assertEquals(DopplerSuppression.RESIDUALS_INCONSISTENT, solved.suppression)
        assertTrue(solved.groundSpeedMps is Metric.Suppressed)
        assertEquals(
            SuppressionReason.POOR_SIGNAL_QUALITY,
            (solved.groundSpeedMps as Metric.Suppressed).reason,
        )
        // And it says which satellite, because the next question is always "which one".
        assertEquals(
            corrupted[2].svid,
            solved.residuals.maxByOrNull { abs(it.normalisedResidual) }!!.svid,
        )
        assertTrue(
            abs(solved.worstNormalisedResidual) > 5.0,
            "the worst normalised residual was only ${solved.worstNormalisedResidual}",
        )
    }

    @Test
    fun `a sky of satellites in one direction cannot separate velocity from clock drift`() {
        // Four satellites within a few degrees of each other: the design rows are nearly
        // parallel, so the normal equations are singular or nearly so.
        val all = synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null)
        val clustered = all.sortedBy { it.svid }.take(5).map { it.copy(ephemeris = all[0].ephemeris) }
        val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, clustered)
        assertTrue(
            solved.suppression != null,
            "five copies of one satellite must not produce a velocity, got " +
                "${solved.groundSpeedMps} with DOP ${solved.velocityDop}",
        )
    }

    @Test
    fun `a measurement whose uncertainty is the speed of light is not counted`() {
        val clean = synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null)
        // This is exactly what the Aruani logs are full of.
        val sentinel = clean.map { it.copy(uncertaintyMps = 299_792_448.0) }
        val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, sentinel)
        assertEquals(DopplerSuppression.NO_USABLE_UNCERTAINTY, solved.suppression)
        assertEquals(0, solved.observationsUsed)
        assertEquals(clean.size, solved.observationsWithoutUsableUncertainty)

        // Five real ones among the placeholders still solve, and the count is honest.
        val mixed = clean.take(5) + clean.drop(5).map { it.copy(uncertaintyMps = 299_792_448.0) }
        val mixedSolved = DopplerVelocitySolver.solve(1L, epoch, receiver, mixed)
        assertTrue(mixedSolved.isSolved)
        assertEquals(5, mixedSolved.observationsUsed)
        assertEquals(clean.size - 5, mixedSolved.observationsWithoutUsableUncertainty)
    }

    @Test
    fun `a non-finite range rate is skipped rather than poisoning the solve`() {
        val clean = synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null)
        val broken = clean.toMutableList()
        broken[0] = broken[0].copy(pseudorangeRateMps = Double.NaN)
        broken[1] = broken[1].copy(uncertaintyMps = Double.NaN)
        broken[3] = broken[3].copy(uncertaintyMps = 0.0)
        val solved = DopplerVelocitySolver.solve(1L, epoch, receiver, broken)
        assertEquals(clean.size - 3, solved.observationsUsed)
        assertTrue(solved.isSolved)
    }

    @Test
    fun `the geometry factor is a plausible DOP for a real sky`() {
        val solved = DopplerVelocitySolver.solve(
            1L, epoch, receiver, synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null),
        )
        assertTrue(
            solved.velocityDop > 1.0 && solved.velocityDop < 10.0,
            "DOP came out ${solved.velocityDop}",
        )
        assertTrue(
            solved.horizontalVelocityDop < solved.velocityDop,
            "the horizontal DOP must be the smaller part of the three-axis one",
        )
    }

    @Test
    fun `the chi-square gate scales with the redundancy`() {
        // More satellites means a larger absolute residual sum is still consistent.
        val one = DopplerVelocitySolver.chiSquareUpperQuantile(1)
        val five = DopplerVelocitySolver.chiSquareUpperQuantile(5)
        val twenty = DopplerVelocitySolver.chiSquareUpperQuantile(20)
        assertTrue(one < five && five < twenty, "$one $five $twenty")
        // Wilson-Hilferty against the exact 99.9th percentiles: 10.828, 20.515, 45.315.
        assertEquals(10.828, one, 0.4)
        assertEquals(20.515, five, 0.3)
        assertEquals(45.315, twenty, 0.2)
        // With nothing to test, nothing is rejected.
        assertTrue(DopplerVelocitySolver.chiSquareWithinTolerance(1e9, degreesOfFreedom = 0))
    }

    @Test
    fun `the line of sight the solve uses is far better than the logged angles`() {
        // The arithmetic ADR 0018 rests on, asserted so that nobody re-opens it: the
        // logged azimuth and elevation cannot be the line of sight, and the vendor fix
        // can be the receiver position.
        val observations = synthesise(Vec3(24.0, -9.0, 0.0), -388.0, 0.5, null)
        val ephemeris = observations[0].ephemeris
        val state = ephemeris.stateAt(epoch)
        val receiverEcef = EnuFrame.geodeticToEcef(receiver)
        val range = (state.positionEcefM - receiverEcef).norm

        // A tenth of a degree of angular error on the line of sight.
        val angularErrorRad = Math.toRadians(0.1)
        val rateErrorFromAngle = state.velocityEcefMps.norm * angularErrorRad
        assertTrue(
            rateErrorFromAngle > 4.0,
            "a tenth of a degree should cost several m/s, not $rateErrorFromAngle",
        )

        // Three hundred metres of receiver position error, which is worse than the
        // vendor fix ever was at Aruani.
        val positionErrorM = 300.0
        val rateErrorFromPosition = state.velocityEcefMps.norm * (positionErrorM / range)
        assertTrue(
            rateErrorFromPosition < 0.1,
            "300 m of receiver position should cost under 0.1 m/s, not $rateErrorFromPosition",
        )
        assertTrue(
            rateErrorFromAngle / rateErrorFromPosition > 50.0,
            "the two error sources should differ by orders of magnitude",
        )
    }

    // ---------------------------------------------------------------------------------
    // Observation generation
    // ---------------------------------------------------------------------------------

    /**
     * A sky of real GPS orbits, and the range rate each would report.
     *
     * @param noise null for exact observations; a generator to add Gaussian error at
     *   [sigmaMps], which is also what is reported as the uncertainty.
     */
    private fun synthesise(
        velocityEnu: Vec3,
        clockDriftMps: Double,
        sigmaMps: Double,
        noise: Random?,
    ): List<DopplerObservation> {
        val receiverEcef = EnuFrame.geodeticToEcef(receiver)
        val velocityEcef = enuToEcef(velocityEnu)
        val out = mutableListOf<DopplerObservation>()
        var svid = 1
        for (base in listOf(RealBroadcastElements.G05_IODE68, RealBroadcastElements.G05_IODE69)) {
            val template = ephemerisOf(base)
            for (raan in 0 until 6) {
                for (anomaly in 0 until 3) {
                    val candidate = template.copy(
                        svid = svid++,
                        rightAscensionRad = template.rightAscensionRad + raan * 2.0 * PI / 6.0,
                        meanAnomalyRad = template.meanAnomalyRad + anomaly * 2.0 * PI / 3.0,
                    )
                    val state = candidate.stateAt(epoch)
                    // Keep only what is above the horizon, as a receiver does.
                    val up = (state.positionEcefM - receiverEcef) dot upAt()
                    if (up <= 0.0) continue
                    val exact = trueRangeRateMps(candidate, receiverEcef, velocityEcef) +
                        clockDriftMps - c * state.clockDriftSecondsPerSecond
                    val observed = if (noise == null) exact else exact + gaussian(noise) * sigmaMps
                    out += DopplerObservation(
                        svid = candidate.svid,
                        pseudorangeRateMps = observed,
                        uncertaintyMps = sigmaMps,
                        ephemeris = candidate,
                        cn0DbHz = 40.0f,
                    )
                }
            }
        }
        return out
    }

    /**
     * The true pseudorange rate, from light time rather than from a dot product.
     *
     * Both bodies are rotated into an inertial frame anchored at [epoch], the light-time
     * equation `c * tau = |rSat(t - tau) - rRx(t)|` is solved at five receive epochs
     * either side, and `c * tau` is differentiated with a five-point stencil. Nothing
     * the solver computes is reused.
     */
    private fun trueRangeRateMps(
        ephemeris: GpsEphemeris,
        receiverEcefAtEpoch: Vec3,
        receiverVelocityEcef: Vec3,
    ): Double {
        val h = 0.5
        fun pseudorange(dt: Double): Double {
            val receiveTime = epoch.plusSeconds(dt)
            val rxEcef = receiverEcefAtEpoch + receiverVelocityEcef * dt
            val rxInertial = toInertial(rxEcef, dt)
            var tau = 0.0674
            repeat(6) {
                val transmitDt = dt - tau
                val satEcef = ephemeris.stateAt(epoch.plusSeconds(transmitDt)).positionEcefM
                val satInertial = toInertial(satEcef, transmitDt)
                tau = (satInertial - rxInertial).norm / c
            }
            // Keep the compiler honest about receiveTime being the epoch asked for.
            check(abs(receiveTime.secondsSince(epoch) - dt) < 1e-6)
            return c * tau
        }
        val p1 = pseudorange(-2 * h)
        val p2 = pseudorange(-h)
        val p3 = pseudorange(h)
        val p4 = pseudorange(2 * h)
        return (-p4 + 8.0 * p3 - 8.0 * p2 + p1) / (12.0 * h)
    }

    /** ECEF coordinates at [dt] after the epoch, expressed in the epoch's inertial frame. */
    private fun toInertial(ecef: Vec3, dt: Double): Vec3 {
        val theta = GpsEphemeris.OMEGA_E_DOT_RAD_PER_S * dt
        val cosT = cos(theta)
        val sinT = sin(theta)
        return Vec3(
            ecef.x * cosT - ecef.y * sinT,
            ecef.x * sinT + ecef.y * cosT,
            ecef.z,
        )
    }

    private fun upAt(): Vec3 {
        val lat = Math.toRadians(receiver.latDeg)
        val lon = Math.toRadians(receiver.lonDeg)
        return Vec3(cos(lat) * cos(lon), cos(lat) * sin(lon), sin(lat))
    }

    private fun enuToEcef(enu: Vec3): Vec3 {
        val lat = Math.toRadians(receiver.latDeg)
        val lon = Math.toRadians(receiver.lonDeg)
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val sinLon = sin(lon)
        val cosLon = cos(lon)
        return Vec3(
            -sinLon * enu.x - sinLat * cosLon * enu.y + cosLat * cosLon * enu.z,
            cosLon * enu.x - sinLat * sinLon * enu.y + cosLat * sinLon * enu.z,
            cosLat * enu.y + sinLat * enu.z,
        )
    }

    private var spare: Double? = null

    /** Box-Muller, so the noise is actually Gaussian rather than uniform. */
    private fun gaussian(random: Random): Double {
        spare?.let { spare = null; return it }
        var u: Double
        var v: Double
        var s: Double
        do {
            u = random.nextDouble() * 2.0 - 1.0
            v = random.nextDouble() * 2.0 - 1.0
            s = u * u + v * v
        } while (s >= 1.0 || s == 0.0)
        val factor = sqrt(-2.0 * kotlin.math.ln(s) / s)
        spare = v * factor
        return u * factor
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
