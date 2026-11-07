package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.core.geo.Vec3
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Where a satellite is, how fast it is going, and what its own clock is doing.
 *
 * All three are needed to invert the Doppler observation, and the velocity is the one
 * that is easy to get almost right. See [GpsEphemeris.stateAt].
 */
public data class SatelliteState(
    /** ECEF metres, at the epoch asked for. */
    val positionEcefM: Vec3,
    /** ECEF metres per second. The analytic derivative of the orbit, not a difference. */
    val velocityEcefMps: Vec3,
    /** Satellite clock offset from GPS time, seconds. Group delay included. */
    val clockBiasSeconds: Double,
    /** Rate of change of [clockBiasSeconds], seconds per second. */
    val clockDriftSecondsPerSecond: Double,
)

/**
 * One GPS broadcast ephemeris: the Keplerian element set from subframes 1, 2 and 3.
 *
 * Angles are **radians** and distances **metres** — the broadcast sends semicircles and
 * power-of-two-scaled integers, and both conversions happen once, in [GpsLnavDecoder],
 * so that nothing downstream has to remember which units a given element arrived in.
 *
 * The orbit model is IS-GPS-200 Table 20-IV ("Elements of Coordinate Systems"), which
 * is not a general-purpose orbit propagator: it is the specific perturbed-Keplerian
 * evaluation the broadcast parameters are *fitted to*, so using anything else with
 * these numbers — including a better physical model — gives a worse answer.
 */
public data class GpsEphemeris(
    val svid: Int,
    /** Full GPS week, not the broadcast's 10-bit field. Applies to [toeSeconds]. */
    val weekNumber: Int,
    /** Issue of data, ephemeris. Ties subframes 2 and 3 to each other and to the IODC. */
    val iode: Int,
    /** Issue of data, clock. Its eight low bits must equal [iode] for a consistent set. */
    val iodc: Int,
    /** Reference time of ephemeris, seconds of week. */
    val toeSeconds: Double,
    /** Reference time of clock, seconds of week. */
    val tocSeconds: Double,
    val semiMajorAxisM: Double,
    val eccentricity: Double,
    val meanAnomalyRad: Double,
    val meanMotionDifferenceRadPerS: Double,
    val argumentOfPerigeeRad: Double,
    val rightAscensionRad: Double,
    val rightAscensionRateRadPerS: Double,
    val inclinationRad: Double,
    val inclinationRateRadPerS: Double,
    val cosLatitudeCorrectionRad: Double,
    val sinLatitudeCorrectionRad: Double,
    val cosRadiusCorrectionM: Double,
    val sinRadiusCorrectionM: Double,
    val cosInclinationCorrectionRad: Double,
    val sinInclinationCorrectionRad: Double,
    val clockBiasSeconds: Double,
    val clockDriftSecondsPerS: Double,
    val clockDriftRateSecondsPerS2: Double,
    val groupDelaySeconds: Double,
    /** Six-bit SV health from subframe 1. Zero means all signals nominal. */
    val healthBits: Int,
    /** User range accuracy index from subframe 1. A log of the receiver's own estimate. */
    val uraIndex: Int,
) {
    init {
        require(semiMajorAxisM > 0.0) { "semi-major axis must be positive, was $semiMajorAxisM" }
        require(eccentricity >= 0.0 && eccentricity < 1.0) {
            "eccentricity out of range for a closed orbit: $eccentricity"
        }
    }

    /** The reference epoch of the orbit, as an instant rather than a time of week. */
    public val toe: GpsTime get() = GpsTime(weekNumber, toeSeconds)

    /** Seconds from [toe] to [time], week crossover folded out. Negative before [toe]. */
    public fun ageSeconds(time: GpsTime): Double = time.secondsSince(toe)

    /**
     * Position, velocity and clock at [time].
     *
     * ## The velocity is differentiated, not differenced
     *
     * Every term below is the analytic derivative of the position expression directly
     * above it. The tempting alternative — evaluate the orbit at `t ± h` and divide —
     * is wrong here for a reason specific to this project rather than for a reason of
     * taste. A GPS satellite accelerates at about 0.56 m/s², so a central difference
     * carries a truncation error of `h²·|ṙ⃗|/6`; worse, the step has to come from
     * somewhere, and the only clock available is the receiver's, whose error is exactly
     * the quantity the fourth unknown of the velocity solve is there to estimate. A
     * differenced satellite velocity therefore feeds a share of the receiver's own
     * clock error back into the observation as though it were satellite motion, and the
     * solve cannot separate the two. The derivative has neither problem and costs about
     * twenty multiplications.
     *
     * The clock terms carry the relativistic correction (IS-GPS-200 §20.3.3.3.3.1) and
     * its derivative. Both are small — the drift term is about 1 mm/s of range rate —
     * and both are free.
     */
    public fun stateAt(time: GpsTime): SatelliteState {
        val a = semiMajorAxisM
        val sqrtA = sqrt(a)
        val tk = ageSeconds(time)

        val n0 = sqrt(GM_M3_PER_S2 / (a * a * a))
        val n = n0 + meanMotionDifferenceRadPerS
        val mk = meanAnomalyRad + n * tk

        val ek = solveKepler(mk, eccentricity)
        val sinEk = sin(ek)
        val cosEk = cos(ek)
        val oneMinusECosE = 1.0 - eccentricity * cosEk
        val sqrtOneMinusE2 = sqrt(1.0 - eccentricity * eccentricity)

        // True anomaly, and its rate via dE/dt = n / (1 - e cos E).
        val nuk = kotlin.math.atan2(sqrtOneMinusE2 * sinEk, cosEk - eccentricity)
        val ekDot = n / oneMinusECosE
        val nukDot = ekDot * sqrtOneMinusE2 / oneMinusECosE

        val phik = nuk + argumentOfPerigeeRad
        val sin2Phi = sin(2.0 * phik)
        val cos2Phi = cos(2.0 * phik)

        val duk = sinLatitudeCorrectionRad * sin2Phi + cosLatitudeCorrectionRad * cos2Phi
        val drk = sinRadiusCorrectionM * sin2Phi + cosRadiusCorrectionM * cos2Phi
        val dik = sinInclinationCorrectionRad * sin2Phi + cosInclinationCorrectionRad * cos2Phi

        // d/dt of each correction. phi̇ = ν̇, and the arguments are 2φ.
        val dukDot = 2.0 * nukDot * (sinLatitudeCorrectionRad * cos2Phi - cosLatitudeCorrectionRad * sin2Phi)
        val drkDot = 2.0 * nukDot * (sinRadiusCorrectionM * cos2Phi - cosRadiusCorrectionM * sin2Phi)
        val dikDot = 2.0 * nukDot * (sinInclinationCorrectionRad * cos2Phi - cosInclinationCorrectionRad * sin2Phi)

        val uk = phik + duk
        val rk = a * oneMinusECosE + drk
        val ik = inclinationRad + inclinationRateRadPerS * tk + dik

        val ukDot = nukDot + dukDot
        val rkDot = a * eccentricity * sinEk * ekDot + drkDot
        val ikDot = inclinationRateRadPerS + dikDot

        val sinUk = sin(uk)
        val cosUk = cos(uk)
        val xOrbit = rk * cosUk
        val yOrbit = rk * sinUk
        val xOrbitDot = rkDot * cosUk - rk * sinUk * ukDot
        val yOrbitDot = rkDot * sinUk + rk * cosUk * ukDot

        // Right ascension of the ascending node, in the earth-fixed frame. The -ωe·toe
        // term is what makes the result ECEF rather than inertial.
        val omegak = rightAscensionRad +
            (rightAscensionRateRadPerS - OMEGA_E_DOT_RAD_PER_S) * tk -
            OMEGA_E_DOT_RAD_PER_S * toeSeconds
        val omegakDot = rightAscensionRateRadPerS - OMEGA_E_DOT_RAD_PER_S

        val sinOmega = sin(omegak)
        val cosOmega = cos(omegak)
        val sinIk = sin(ik)
        val cosIk = cos(ik)

        val x = xOrbit * cosOmega - yOrbit * cosIk * sinOmega
        val y = xOrbit * sinOmega + yOrbit * cosIk * cosOmega
        val z = yOrbit * sinIk

        val xDot = xOrbitDot * cosOmega - yOrbitDot * cosIk * sinOmega +
            yOrbit * sinIk * sinOmega * ikDot -
            omegakDot * (xOrbit * sinOmega + yOrbit * cosIk * cosOmega)
        val yDot = xOrbitDot * sinOmega + yOrbitDot * cosIk * cosOmega -
            yOrbit * sinIk * cosOmega * ikDot +
            omegakDot * (xOrbit * cosOmega - yOrbit * cosIk * sinOmega)
        val zDot = yOrbitDot * sinIk + yOrbit * cosIk * ikDot

        // Satellite clock. tc is referenced to toc, and IS-GPS-200 says to use GPS time
        // uncorrected for the bias itself — the second-order term it would change is
        // 1e-12 s, which is 0.3 mm of range.
        val tc = GpsTime.foldToHalfWeek(
            time.secondsSince(GpsTime(weekNumber, tocSeconds)),
        )
        val relativistic = RELATIVISTIC_F_S_PER_SQRT_M * eccentricity * sqrtA * sinEk
        val relativisticDot = RELATIVISTIC_F_S_PER_SQRT_M * eccentricity * sqrtA * cosEk * ekDot
        val bias = clockBiasSeconds +
            clockDriftSecondsPerS * tc +
            clockDriftRateSecondsPerS2 * tc * tc +
            relativistic -
            groupDelaySeconds
        val drift = clockDriftSecondsPerS + 2.0 * clockDriftRateSecondsPerS2 * tc + relativisticDot

        return SatelliteState(
            positionEcefM = Vec3(x, y, z),
            velocityEcefMps = Vec3(xDot, yDot, zDot),
            clockBiasSeconds = bias,
            clockDriftSecondsPerSecond = drift,
        )
    }

    public companion object {
        /**
         * WGS84 earth gravitational constant **as IS-GPS-200 specifies it**, m³/s².
         *
         * Deliberately not the later, better-measured 3.986004418e14. The broadcast
         * elements are least-squares fits made by the control segment using this value;
         * substituting a more accurate constant does not make the orbit more accurate,
         * it makes it disagree with the fit.
         */
        public const val GM_M3_PER_S2: Double = 3.986005e14

        /** WGS84 earth rotation rate, rad/s (IS-GPS-200 Table 20-IV). */
        public const val OMEGA_E_DOT_RAD_PER_S: Double = 7.2921151467e-5

        /** Speed of light in vacuum, m/s (IS-GPS-200 §20.3.4.3). */
        public const val SPEED_OF_LIGHT_MPS: Double = 2.99792458e8

        /** IS-GPS-200 §20.3.3.3.3.1 relativistic constant, s/√m. */
        public const val RELATIVISTIC_F_S_PER_SQRT_M: Double = -4.442807633e-10

        /**
         * The broadcast is fitted over four hours and nominally valid for two either
         * side of [toeSeconds]; beyond that the fit is extrapolation.
         *
         * IS-GPS-200 §20.3.4.4 gives the nominal curve-fit interval as four hours for a
         * normally operating satellite. Two hours of age is where the error is still
         * well inside a metre.
         */
        public const val MAX_AGE_SECONDS: Double = 2.0 * 3600.0

        /**
         * Newton on `M = E - e sin E`.
         *
         * GPS eccentricity is under 0.02, so this converges to the tolerance below in
         * three or four passes. The cap exists so that a corrupt eccentricity cannot
         * spin here forever; it is not expected to be reached.
         */
        private fun solveKepler(meanAnomalyRad: Double, eccentricity: Double): Double {
            var e = meanAnomalyRad
            for (i in 0 until MAX_KEPLER_ITERATIONS) {
                val delta = (e - eccentricity * sin(e) - meanAnomalyRad) /
                    (1.0 - eccentricity * cos(e))
                e -= delta
                if (abs(delta) < KEPLER_TOLERANCE_RAD) break
            }
            return e
        }

        private const val MAX_KEPLER_ITERATIONS = 30

        /** 1e-13 rad on a 26 560 km orbit is 2.7 nm. Far below anything else here. */
        private const val KEPLER_TOLERANCE_RAD = 1e-13
    }
}
