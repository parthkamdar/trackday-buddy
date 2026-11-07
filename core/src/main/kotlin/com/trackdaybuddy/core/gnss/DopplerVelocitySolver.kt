package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.SuppressionReason
import kotlin.math.abs
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * One satellite's contribution to an epoch.
 *
 * @param pseudorangeRateMps `GnssMeasurement.getPseudorangeRateMetersPerSecond()`,
 *   uncorrected, so it still contains both clock drifts. Positive means the satellite
 *   is receding.
 * @param uncertaintyMps the receiver's own one-sigma on that rate. It is the weight,
 *   so a measurement without one is not used rather than being given a guessed weight.
 */
public data class DopplerObservation(
    val svid: Int,
    val pseudorangeRateMps: Double,
    val uncertaintyMps: Double,
    val ephemeris: GpsEphemeris,
    /** C/N0, carried for reporting only. Never used as a weight — the sigma is. */
    val cn0DbHz: Float = Float.NaN,
)

/** What a satellite contributed, and what was left over. For diagnosis. */
public data class DopplerResidual(
    val svid: Int,
    val elevationDeg: Double,
    val azimuthDeg: Double,
    /** Measured minus modelled, m/s. */
    val residualMps: Double,
    /** [residualMps] divided by the receiver's reported sigma. Dimensionless. */
    val normalisedResidual: Double,
    val lineOfSightRangeRateMps: Double,
)

/** Why an epoch produced no speed. Each maps to a rider-facing [SuppressionReason]. */
public enum class DopplerSuppression(
    public val reason: SuppressionReason,
    public val detail: String,
) {
    NO_EPHEMERIS(
        SuppressionReason.NOT_ENOUGH_DATA,
        "no satellite in this epoch had a current broadcast ephemeris",
    ),
    NO_USABLE_UNCERTAINTY(
        SuppressionReason.POOR_SIGNAL_QUALITY,
        "the receiver reported no Doppler accuracy for any satellite in this epoch",
    ),
    TOO_FEW_SATELLITES(
        SuppressionReason.NOT_ENOUGH_DATA,
        "fewer than ${DopplerVelocitySolver.MIN_OBSERVATIONS} usable Doppler measurements",
    ),
    SINGULAR_GEOMETRY(
        SuppressionReason.POOR_SIGNAL_QUALITY,
        "the satellites did not separate velocity from clock drift",
    ),
    RESIDUALS_INCONSISTENT(
        SuppressionReason.POOR_SIGNAL_QUALITY,
        "the Doppler measurements disagreed with each other by more than their own stated accuracy allows",
    ),
    UNCERTAINTY_TOO_WIDE(
        SuppressionReason.POOR_SIGNAL_QUALITY,
        "the geometry put the speed uncertainty above what a speed trace is worth",
    ),
    /**
     * Solved, and the speed came out smaller than its own error bar.
     *
     * At a standstill this is the only honest answer, and it is the common case: a
     * motorcycle parked in the pits solves to a few centimetres per second with half a
     * metre per second of uncertainty, and "0.3 m/s" printed from that would be a
     * number the solve does not have. [Metric.meaningful] is what decides it; this
     * exists so that the epoch records *why* it has no speed rather than having a
     * suppressed metric and no reason beside it.
     */
    SPEED_WITHIN_ITS_OWN_UNCERTAINTY(
        SuppressionReason.UNCERTAIN,
        "the solved speed was smaller than its own error bar, which at a standstill is the honest answer",
    ),
    ABOVE_PHYSICAL_LIMIT(
        SuppressionReason.ABOVE_PHYSICAL_LIMIT,
        "the solved speed is faster than a motorcycle goes, so something upstream is wrong",
    ),
    ;

    public fun toMetric(): Metric = Metric.suppressed(reason, detail)
}

/** One epoch, solved or honestly refused, with the numbers needed to tell which. */
public data class DopplerEpoch(
    /** Capture-device monotonic clock of the measurement epoch. */
    val tNanos: Long,
    val time: GpsTime,
    /** Measurements handed in, whatever state they were in. */
    val observationsOffered: Int,
    /** Measurements with an ephemeris, a finite rate and a usable uncertainty. */
    val observationsUsed: Int,
    /**
     * Measurements dropped because the receiver stated no real uncertainty for them.
     *
     * On the Aruani logs this is the majority of them; see
     * [DopplerVelocitySolver.MAX_USABLE_RATE_UNCERTAINTY_MPS]. Carried per epoch rather
     * than summed at the end, because it is how a thin sky is told apart from a
     * receiver that has stopped reporting accuracies.
     */
    val observationsWithoutUsableUncertainty: Int,
    /** Solved velocity in the local east-north-up frame, or null if nothing was solved. */
    val velocityEnuMps: Vec3?,
    /** Solved velocity in ECEF, or null. The frame the solve actually happens in. */
    val velocityEcefMps: Vec3?,
    /** `c` times the solved receiver clock drift, m/s. The fourth unknown. */
    val clockDriftMps: Double,
    /** Speed over the ground: the horizontal part of [velocityEnuMps]. */
    val groundSpeedMps: Metric,
    /** Speed in three dimensions, including the vertical channel. */
    val speedMps: Metric,
    /** Root mean square of the raw residuals, m/s. */
    val residualRmsMps: Double,
    /**
     * Residual RMS in units of the receiver's own stated sigmas. One is nominal.
     *
     * This is the number to look at first on real data, because it says whether the
     * receiver's reported `pseudorangeRateUncertaintyMps` means anything. Much above
     * one and either the model or the stated accuracy is wrong; much below one and the
     * receiver is being pessimistic and the gate below is too loose.
     */
    val normalisedResidualRms: Double,
    val worstNormalisedResidual: Double,
    /** Geometry factor on the three velocity axes, local frame. Dimensionless. */
    val velocityDop: Double,
    /** The same, horizontal axes only. */
    val horizontalVelocityDop: Double,
    val residuals: List<DopplerResidual>,
    val suppression: DopplerSuppression?,
) {
    /** True when this epoch produced a speed. */
    public val isSolved: Boolean get() = suppression == null && groundSpeedMps is Metric.Known
}

/**
 * Receiver velocity from raw Doppler, one epoch at a time.
 *
 * ## The observation equation
 *
 * For each satellite, with `u` the unit vector from receiver to satellite,
 *
 * ```
 * rangeRate = u . (vSatellite - vReceiver) + c * (driftReceiver - driftSatellite)
 * ```
 *
 * which is ADR 0018's equation with the line of sight pointing the other way; the two
 * forms are the same statement and this one matches the sign convention of
 * `GnssMeasurement.getPseudorangeRateMetersPerSecond()`, where a positive value means
 * the satellite is receding. Everything on the right except `vReceiver` and
 * `driftReceiver` comes from the ephemeris, so the equation is linear in the four
 * unknowns and no iteration over them is needed.
 *
 * ## The line of sight is computed, never read from the log
 *
 * `u` comes from `satellite position - receiver position`, both ECEF, and **not** from
 * the azimuth and elevation the receiver reported, even though the log holds them. The
 * arithmetic is unforgiving: a GPS satellite moves at about 3.87 km/s, so an angular
 * error `d` on the line of sight puts roughly `|vSat| * d` into the modelled range
 * rate. At 0.1 deg — 1.75 mrad — that is 6.8 m/s, half the speed of the motorcycle. Even
 * 0.01 deg leaves 0.68 m/s. Android reports those angles as floats in degrees with no
 * stated resolution and the log rounds nothing, but a receiver has no reason to publish
 * them better than a tenth of a degree because nothing in its own API needs them better.
 *
 * The receiver *position* is a different matter, and this is what ADR 0018 means by
 * calling the vendor fix a coarse anchor: at 20 000 km range, 300 m of receiver
 * position error moves the line of sight by 15 microradians, which is 0.06 m/s. So the
 * fix stream we do not trust for distance is entirely good enough to point at a
 * satellite with.
 *
 * The logged azimuth and elevation are still used — for matching and for the per-satellite
 * residual report — but never inside the solve.
 *
 * ## Shape of the solve
 *
 * Weighted least squares, weight `1 / sigma^2` from the receiver's own
 * `pseudorangeRateUncertaintyMps`. Satellite position and velocity are evaluated at the
 * *transmit* epoch, found by iterating the geometric transit time, and the earth's
 * rotation during that transit is taken out with the standard Sagnac rate term. Without
 * the transit-time correction the satellite is about 270 m from where the signal left
 * it and its velocity is 0.04 m/s stale; both are small and both are free to fix.
 */
public object DopplerVelocitySolver {

    /**
     * Five, for the reason [FixClassifier.MIN_GOOD_SATELLITES] gives.
     *
     * Four is the arithmetic minimum for four unknowns, and at four there is no
     * redundancy: the residuals are identically zero, so a wrong measurement produces a
     * wrong velocity with a perfect fit and nothing to show it. Five is the first count
     * at which the measurements can be asked whether they agree.
     */
    public const val MIN_OBSERVATIONS: Int = 5

    /**
     * Above this, the receiver's stated uncertainty is not an uncertainty, m/s.
     *
     * Measured on the three committed Aruani fixtures on 2026-11-06, reading
     * `pseudorangeRateUncertaintyMps` out of the logs: **between half and two thirds of
     * every raw measurement reports the uncertainty as 299 792 448 m/s, which is the
     * speed of light rounded to a float.** There is a second tier at about 299.79 m/s,
     * a few hundred per session, and a hard floor at exactly 0.150 m/s. The first two
     * are placeholders; why the HAL emits them is not established and is not guessed at
     * here.
     *
     * A weighted solve would survive them — `1/sigma^2` for the light-speed value is
     * 1e-17 — but the *count* would not, and the count is what decides whether an epoch
     * has redundancy. Five observations of which four are placeholders would pass
     * [MIN_OBSERVATIONS] while carrying one measurement.
     *
     * The bound is [FixClassifier.MAX_GOOD_SPEED_ACCURACY_MPS], which this project
     * already fixed, with its reasoning, as the accuracy below which a speed trace is
     * not worth plotting. An observation whose own stated accuracy is worse than the
     * standard the whole speed channel is held to does not get to be counted towards
     * meeting it. What survives the bound, measured on the same three sessions:
     *
     * | session | GPS only | GPS + Galileo | all constellations |
     * |---|---|---|---|
     * | s1 | 7 per epoch, 5 or more in 79.6 % | 10, 96.1 % | 18, 99.9 % |
     * | s2 | 4 per epoch, 5 or more in 46.8 % | 6, 76.0 % | 10, 93.1 % |
     * | s3 | 4 per epoch, 5 or more in 45.9 % | 6, 70.1 % | 10, 94.4 % |
     *
     * Which is the measured reason multi-constellation ephemeris is not an optimisation
     * for this path: GPS alone gets a speed on under half the epochs of two of the
     * three sessions.
     */
    public val MAX_USABLE_RATE_UNCERTAINTY_MPS: Double =
        FixClassifier.MAX_GOOD_SPEED_ACCURACY_MPS

    /**
     * How often we accept throwing away a good epoch, for the residual test.
     *
     * The gate below is a chi-square test, so it needs a false-rejection rate rather
     * than a threshold in m/s — and that rate can be derived rather than picked. A
     * session is twenty minutes at 1 Hz, so about 1 200 epochs; one in a thousand
     * discards about one good epoch per session, which is invisible in a speed trace
     * that is interpolated across a dropped fix anyway.
     *
     * Note what this is *not*: it is not a claim about how big a residual is too big.
     * The size comes from the receiver's own stated uncertainties and the number of
     * satellites in the epoch, both of which change epoch to epoch.
     */
    public const val RESIDUAL_FALSE_REJECTION_RATE: Double = 0.001

    /** The standard normal deviate for [RESIDUAL_FALSE_REJECTION_RATE] in one tail. */
    private const val RESIDUAL_Z = 3.090232

    /**
     * Fastest a motorcycle on an Indian circuit goes, plus a wide margin, m/s.
     *
     * 100 m/s is 360 km/h. Nothing on a kart track or a club circuit approaches it, so
     * a solved speed above it is not a fast lap, it is a broken solve — the same guard
     * and the same reasoning as [SuppressionReason.ABOVE_PHYSICAL_LIMIT].
     */
    public const val MAX_PLAUSIBLE_SPEED_MPS: Double = 100.0

    private const val C = GpsEphemeris.SPEED_OF_LIGHT_MPS
    private const val OMEGA_E = GpsEphemeris.OMEGA_E_DOT_RAD_PER_S

    /** Transit time starts here: 20 200 km / c, the nominal range to a GPS satellite. */
    private const val INITIAL_TRANSIT_SECONDS = 0.0674

    /**
     * Three passes. The first is already good to a microsecond, which is 4 mm of
     * satellite travel; the rest is insurance against a very low elevation.
     */
    private const val TRANSIT_ITERATIONS = 3

    /**
     * Solves one epoch.
     *
     * @param receiverPosition the vendor fix for this epoch — the coarse anchor of
     *   ADR 0018, used to point at satellites and for nothing else.
     */
    public fun solve(
        tNanos: Long,
        time: GpsTime,
        receiverPosition: GeoPoint,
        observations: List<DopplerObservation>,
    ): DopplerEpoch {
        val receiverEcef = EnuFrame.geodeticToEcef(receiverPosition)
        val enuRotation = ecefToEnuRotation(receiverPosition)

        val weighted = WeightedLeastSquares4()
        val geometry = WeightedLeastSquares4()
        val rows = ArrayList<DoubleArray>(observations.size)
        val reduced = ArrayList<Double>(observations.size)
        val sigmas = ArrayList<Double>(observations.size)
        val used = ArrayList<DopplerObservation>(observations.size)
        val lineOfSightRates = ArrayList<Double>(observations.size)
        var withoutUsableUncertainty = 0

        // Earth rotation vector crossed into the receiver position: the receiver's own
        // inertial velocity has this in it, and it is 460 m/s at this latitude, so it
        // is not a correction, it is a term.
        val receiverFrameVelocity = Vec3(
            -OMEGA_E * receiverEcef.y,
            OMEGA_E * receiverEcef.x,
            0.0,
        )

        for (observation in observations) {
            if (!observation.pseudorangeRateMps.isFinite()) continue
            val sigma = observation.uncertaintyMps
            if (!sigma.isFinite() || sigma <= 0.0) continue
            if (sigma > MAX_USABLE_RATE_UNCERTAINTY_MPS) {
                withoutUsableUncertainty++
                continue
            }

            val transmission = stateAtTransmission(observation.ephemeris, time, receiverEcef)
                ?: continue

            // Rotate the satellite's state out of the earth-fixed frame at the instant
            // the signal left it and into the one at the instant it arrived. That is
            // the whole of the Sagnac effect, handled as a frame change rather than as
            // a correction term, which is what makes the rest of this exact.
            val theta = OMEGA_E * transmission.transitSeconds
            val cosTheta = cos(theta)
            val sinTheta = sin(theta)
            val satellitePosition = Vec3(
                transmission.state.positionEcefM.x * cosTheta + transmission.state.positionEcefM.y * sinTheta,
                -transmission.state.positionEcefM.x * sinTheta + transmission.state.positionEcefM.y * cosTheta,
                transmission.state.positionEcefM.z,
            )
            // The satellite's inertial velocity, in those same rotated axes.
            val satelliteFrameVelocity = Vec3(
                transmission.state.velocityEcefMps.x - OMEGA_E * transmission.state.positionEcefM.y,
                transmission.state.velocityEcefMps.y + OMEGA_E * transmission.state.positionEcefM.x,
                transmission.state.velocityEcefMps.z,
            )
            val satelliteVelocity = Vec3(
                satelliteFrameVelocity.x * cosTheta + satelliteFrameVelocity.y * sinTheta,
                -satelliteFrameVelocity.x * sinTheta + satelliteFrameVelocity.y * cosTheta,
                satelliteFrameVelocity.z,
            )

            val toSatellite = satellitePosition - receiverEcef
            val range = toSatellite.norm
            if (!range.isFinite() || range <= 0.0) continue
            val u = toSatellite * (1.0 / range)

            // Retardation: the signal leaves a satellite that is itself moving, so the
            // flight time changes while the signal is in flight. Differentiating the
            // light-time equation gives the factor below. It is 2.7 parts per million
            // on a range rate of up to 800 m/s, which is 2 mm/s — negligible for a
            // motorcycle and free, and leaving it out is the difference between a model
            // that closes against light-time geometry and one that nearly does.
            val closingFactor = 1.0 + (u dot satelliteVelocity) / C

            val alongSatellite = (u dot satelliteVelocity) / closingFactor
            val alongEarthRotation = (u dot receiverFrameVelocity) / closingFactor

            rows += doubleArrayOf(-u.x / closingFactor, -u.y / closingFactor, -u.z / closingFactor, 1.0)
            reduced += observation.pseudorangeRateMps - alongSatellite + alongEarthRotation +
                C * transmission.state.clockDriftSecondsPerSecond
            sigmas += sigma
            used += observation
            lineOfSightRates += alongSatellite

            val weight = 1.0 / (sigma * sigma)
            weighted.add(rows[rows.size - 1], reduced[reduced.size - 1], weight)
            geometry.add(rows[rows.size - 1], reduced[reduced.size - 1], 1.0)
        }

        if (used.isEmpty()) {
            return empty(
                tNanos, time, observations.size, 0, withoutUsableUncertainty,
                if (withoutUsableUncertainty > 0) {
                    DopplerSuppression.NO_USABLE_UNCERTAINTY
                } else {
                    DopplerSuppression.NO_EPHEMERIS
                },
            )
        }
        if (used.size < MIN_OBSERVATIONS) {
            return empty(
                tNanos, time, observations.size, used.size, withoutUsableUncertainty,
                DopplerSuppression.TOO_FEW_SATELLITES,
            )
        }

        val solution = weighted.solve() ?: return empty(
            tNanos, time, observations.size, used.size, withoutUsableUncertainty,
            DopplerSuppression.SINGULAR_GEOMETRY,
        )
        val geometrySolution = geometry.solve() ?: return empty(
            tNanos, time, observations.size, used.size, withoutUsableUncertainty,
            DopplerSuppression.SINGULAR_GEOMETRY,
        )

        val velocityEcef = Vec3(solution.estimate[0], solution.estimate[1], solution.estimate[2])
        val clockDriftMps = solution.estimate[3]
        val velocityEnu = rotate(enuRotation, velocityEcef)

        // Residuals, from the estimate rather than from the normal equations, so that
        // each satellite can be named in the report.
        val residuals = ArrayList<DopplerResidual>(used.size)
        var squareSum = 0.0
        var normalisedSquareSum = 0.0
        var worstNormalised = 0.0
        for (i in used.indices) {
            val row = rows[i]
            var modelled = 0.0
            for (k in 0 until 4) modelled += row[k] * solution.estimate[k]
            val residual = reduced[i] - modelled
            val normalised = residual / sigmas[i]
            squareSum += residual * residual
            normalisedSquareSum += normalised * normalised
            if (abs(normalised) > abs(worstNormalised)) worstNormalised = normalised

            val los = Vec3(-row[0], -row[1], -row[2])
            val losEnu = rotate(enuRotation, los)
            residuals += DopplerResidual(
                svid = used[i].svid,
                elevationDeg = Math.toDegrees(kotlin.math.asin(losEnu.z.coerceIn(-1.0, 1.0))),
                azimuthDeg = (Math.toDegrees(kotlin.math.atan2(losEnu.x, losEnu.y)) + 360.0) % 360.0,
                residualMps = residual,
                normalisedResidual = normalised,
                lineOfSightRangeRateMps = lineOfSightRates[i],
            )
        }
        val residualRms = sqrt(squareSum / used.size)
        val normalisedRms = sqrt(normalisedSquareSum / used.size)

        val qEast = geometryVariance(geometrySolution, enuRotation, 0)
        val qNorth = geometryVariance(geometrySolution, enuRotation, 1)
        val qUp = geometryVariance(geometrySolution, enuRotation, 2)
        val horizontalDop = sqrt(qEast + qNorth)
        val velocityDop = sqrt(qEast + qNorth + qUp)

        val groundSpeed = sqrt(velocityEnu.x * velocityEnu.x + velocityEnu.y * velocityEnu.y)
        val speed = velocityEnu.norm
        val groundSigma = sigmaOfSpeed(solution, enuRotation, velocityEnu, horizontalOnly = true)
        val speedSigma = sigmaOfSpeed(solution, enuRotation, velocityEnu, horizontalOnly = false)

        val suppression = when {
            !chiSquareWithinTolerance(
                solution.weightedResidualSumOfSquares,
                solution.degreesOfFreedom,
            ) -> DopplerSuppression.RESIDUALS_INCONSISTENT

            groundSigma > FixClassifier.MAX_GOOD_SPEED_ACCURACY_MPS ->
                DopplerSuppression.UNCERTAINTY_TOO_WIDE

            groundSpeed > MAX_PLAUSIBLE_SPEED_MPS -> DopplerSuppression.ABOVE_PHYSICAL_LIMIT

            else -> null
        }

        // The metric is formed first, because Metric.meaningful can refuse a value the
        // gates above were happy with — a speed inside its own error bar. An epoch with
        // a suppressed metric and no suppression beside it would be a third state, and
        // there are meant to be two.
        val groundMetric = suppression?.toMetric()
            ?: Metric.meaningful(groundSpeed, groundSigma, "how fast you were going")
        val speedMetric = suppression?.toMetric()
            ?: Metric.meaningful(speed, speedSigma, "how fast you were going")
        val finalSuppression = suppression
            ?: if (groundMetric is Metric.Suppressed) {
                DopplerSuppression.SPEED_WITHIN_ITS_OWN_UNCERTAINTY
            } else {
                null
            }

        return DopplerEpoch(
            tNanos = tNanos,
            time = time,
            observationsOffered = observations.size,
            observationsUsed = used.size,
            observationsWithoutUsableUncertainty = withoutUsableUncertainty,
            velocityEnuMps = velocityEnu,
            velocityEcefMps = velocityEcef,
            clockDriftMps = clockDriftMps,
            groundSpeedMps = groundMetric,
            speedMps = speedMetric,
            residualRmsMps = residualRms,
            normalisedResidualRms = normalisedRms,
            worstNormalisedResidual = worstNormalised,
            velocityDop = velocityDop,
            horizontalVelocityDop = horizontalDop,
            residuals = residuals,
            suppression = finalSuppression,
        )
    }

    /**
     * Is `r'Wr` consistent with chi-square on [degreesOfFreedom]?
     *
     * The upper quantile comes from the Wilson–Hilferty transformation, which is a
     * cube-root normalisation of the chi-square distribution and is within about a
     * percent of exact for three degrees of freedom and better above that. A percent on
     * the gate is irrelevant; what matters is that the gate scales with the redundancy
     * and with the receiver's own stated accuracy instead of being a number somebody
     * liked.
     *
     * With no degrees of freedom there is nothing to test, and the honest answer is that
     * the epoch passes the residual test while failing the count test above.
     */
    public fun chiSquareWithinTolerance(
        weightedResidualSumOfSquares: Double,
        degreesOfFreedom: Int,
    ): Boolean {
        if (degreesOfFreedom <= 0) return true
        return weightedResidualSumOfSquares <= chiSquareUpperQuantile(degreesOfFreedom)
    }

    /** The [RESIDUAL_FALSE_REJECTION_RATE] upper quantile of chi-square on [dof]. */
    public fun chiSquareUpperQuantile(dof: Int): Double {
        val v = dof.toDouble()
        val h = 2.0 / (9.0 * v)
        val factor = 1.0 - h + RESIDUAL_Z * sqrt(h)
        return v * factor * factor * factor
    }

    /**
     * Satellite state at the epoch the signal left it.
     *
     * The transit time is geometric — range over `c`, iterated — and not derived from a
     * pseudorange, because the log does not carry one. It does not need to be: the
     * iteration converges from the nominal range in a single pass, and the quantity it
     * feeds is a satellite position, where a microsecond is four millimetres.
     */
    private fun stateAtTransmission(
        ephemeris: GpsEphemeris,
        receiveTime: GpsTime,
        receiverEcef: Vec3,
    ): Transmission? {
        var transit = INITIAL_TRANSIT_SECONDS
        var state = ephemeris.stateAt(receiveTime.plusSeconds(-transit))
        for (i in 0 until TRANSIT_ITERATIONS) {
            // The range is measured in the frame the signal arrived in, so the
            // satellite position is rotated forward by the transit before differencing.
            val theta = OMEGA_E * transit
            val rotatedX = state.positionEcefM.x * cos(theta) + state.positionEcefM.y * sin(theta)
            val rotatedY = -state.positionEcefM.x * sin(theta) + state.positionEcefM.y * cos(theta)
            val dx = rotatedX - receiverEcef.x
            val dy = rotatedY - receiverEcef.y
            val dz = state.positionEcefM.z - receiverEcef.z
            val range = sqrt(dx * dx + dy * dy + dz * dz)
            if (!range.isFinite() || range <= 0.0) return null
            transit = range / C
            state = ephemeris.stateAt(receiveTime.plusSeconds(-transit))
        }
        return Transmission(state, transit)
    }

    /** A satellite state and the flight time it was evaluated for. */
    private class Transmission(val state: SatelliteState, val transitSeconds: Double)

    /** ECEF to east-north-up, as a row-major 3x3. See [com.trackdaybuddy.core.geo.EnuFrame]. */
    private fun ecefToEnuRotation(at: GeoPoint): DoubleArray {
        val lat = Math.toRadians(at.latDeg)
        val lon = Math.toRadians(at.lonDeg)
        val sinLat = sin(lat)
        val cosLat = cos(lat)
        val sinLon = sin(lon)
        val cosLon = cos(lon)
        return doubleArrayOf(
            -sinLon, cosLon, 0.0,
            -sinLat * cosLon, -sinLat * sinLon, cosLat,
            cosLat * cosLon, cosLat * sinLon, sinLat,
        )
    }

    private fun rotate(rotation: DoubleArray, v: Vec3): Vec3 = Vec3(
        rotation[0] * v.x + rotation[1] * v.y + rotation[2] * v.z,
        rotation[3] * v.x + rotation[4] * v.y + rotation[5] * v.z,
        rotation[6] * v.x + rotation[7] * v.y + rotation[8] * v.z,
    )

    /**
     * The variance along local [axis] implied by [solution]'s covariance.
     *
     * Fed the unweighted solution it is a cofactor, i.e. a DOP term; fed the weighted
     * one it is a variance in m/s. The arithmetic is the same either way, which is why
     * there is one function.
     */
    private fun geometryVariance(
        solution: WeightedLeastSquares4.Solution,
        rotation: DoubleArray,
        axis: Int,
    ): Double {
        val direction = doubleArrayOf(
            rotation[axis * 3], rotation[axis * 3 + 1], rotation[axis * 3 + 2], 0.0,
        )
        val sigma = solution.sigmaAlong(direction)
        return sigma * sigma
    }

    /**
     * One sigma on the speed, from the covariance projected onto the direction of travel.
     *
     * Speed is `|v|`, whose gradient is the unit vector along `v`, so this is the right
     * propagation rather than a quadrature sum of axis sigmas — and in this geometry the
     * axes are strongly correlated, with the vertical and the clock drift almost
     * degenerate, so the difference is not cosmetic.
     *
     * At a standstill the direction of travel does not exist, and the fallback is the
     * trace, which upper-bounds the variance in every direction. Conservative in the
     * one case where being wrong would print a speed for a parked motorcycle.
     */
    private fun sigmaOfSpeed(
        solution: WeightedLeastSquares4.Solution,
        rotation: DoubleArray,
        velocityEnu: Vec3,
        horizontalOnly: Boolean,
    ): Double {
        val magnitude = if (horizontalOnly) velocityEnu.horizontalNorm else velocityEnu.norm
        if (magnitude < STANDSTILL_DIRECTION_FLOOR_MPS) {
            var trace = 0.0
            val axes = if (horizontalOnly) 2 else 3
            for (axis in 0 until axes) trace += geometryVariance(solution, rotation, axis)
            return sqrt(trace)
        }
        val east = velocityEnu.x / magnitude
        val north = velocityEnu.y / magnitude
        val up = if (horizontalOnly) 0.0 else velocityEnu.z / magnitude
        val direction = DoubleArray(4)
        for (i in 0 until 3) {
            direction[i] = east * rotation[i] + north * rotation[3 + i] + up * rotation[6 + i]
        }
        return solution.sigmaAlong(direction)
    }

    /** Below this there is no direction of travel to project a sigma onto. */
    private const val STANDSTILL_DIRECTION_FLOOR_MPS = 0.05

    private fun empty(
        tNanos: Long,
        time: GpsTime,
        offered: Int,
        used: Int,
        withoutUsableUncertainty: Int,
        suppression: DopplerSuppression,
    ): DopplerEpoch = DopplerEpoch(
        tNanos = tNanos,
        time = time,
        observationsOffered = offered,
        observationsUsed = used,
        observationsWithoutUsableUncertainty = withoutUsableUncertainty,
        velocityEnuMps = null,
        velocityEcefMps = null,
        clockDriftMps = Double.NaN,
        groundSpeedMps = suppression.toMetric(),
        speedMps = suppression.toMetric(),
        residualRmsMps = Double.NaN,
        normalisedResidualRms = Double.NaN,
        worstNormalisedResidual = Double.NaN,
        velocityDop = Double.NaN,
        horizontalVelocityDop = Double.NaN,
        residuals = emptyList(),
        suppression = suppression,
    )
}
