package com.trackdaybuddy.core.gnss

import kotlin.math.PI
import kotlin.math.roundToLong

/**
 * Turns GPS L1 C/A subframes 1, 2 and 3 into a [GpsEphemeris].
 *
 * ## Where the bit offsets come from
 *
 * Every offset below is IS-GPS-200 subframe-bit numbering, taken from the parameter
 * tables: Table 20-I for subframe 1 (clock), Table 20-II for subframe 2 and
 * Table 20-III for subframe 3 (ephemeris), with the scale factors from the same tables.
 * They are written as named constants rather than inline numbers for one reason: a
 * wrong offset here produces an orbit that is plausible and wrong, so the offsets have
 * to be readable next to the standard without decoding Kotlin at the same time.
 *
 * [GpsSubframe.bits] refuses a field that crosses a 30-bit word boundary, which turns
 * the most likely class of transcription error into an exception. It cannot catch an
 * offset that is wrong by a few bits *within* a word; what catches that is a decode of
 * a real subframe, which this repository does not yet have — see RESULT.md.
 *
 * ## Angles
 *
 * The broadcast sends angles in semicircles. They are multiplied by π here, once, so
 * that [GpsEphemeris] is radians throughout and no call site has to remember.
 */
public object GpsLnavDecoder {

    /** `GnssNavigationMessage.TYPE_GPS_L1CA`. */
    public const val TYPE_GPS_L1CA: Int = 0x0101

    /** `GnssStatus.CONSTELLATION_GPS`. */
    public const val CONSTELLATION_GPS: Int = 1

    // ---- Subframe 1: Table 20-I -------------------------------------------------
    private const val SF1_WEEK_NUMBER_BIT = 61
    private const val SF1_WEEK_NUMBER_LEN = 10
    private const val SF1_URA_INDEX_BIT = 73
    private const val SF1_URA_INDEX_LEN = 4
    private const val SF1_SV_HEALTH_BIT = 77
    private const val SF1_SV_HEALTH_LEN = 6
    private const val SF1_IODC_MSB_BIT = 83
    private const val SF1_IODC_MSB_LEN = 2
    private const val SF1_TGD_BIT = 197
    private const val SF1_TGD_LEN = 8
    private const val SF1_IODC_LSB_BIT = 211
    private const val SF1_IODC_LSB_LEN = 8
    private const val SF1_TOC_BIT = 219
    private const val SF1_TOC_LEN = 16
    private const val SF1_AF2_BIT = 241
    private const val SF1_AF2_LEN = 8
    private const val SF1_AF1_BIT = 249
    private const val SF1_AF1_LEN = 16
    private const val SF1_AF0_BIT = 271
    private const val SF1_AF0_LEN = 22

    // ---- Subframe 2: Table 20-II ------------------------------------------------
    private const val SF2_IODE_BIT = 61
    private const val SF2_IODE_LEN = 8
    private const val SF2_CRS_BIT = 69
    private const val SF2_CRS_LEN = 16
    private const val SF2_DELTA_N_BIT = 91
    private const val SF2_DELTA_N_LEN = 16
    private const val SF2_M0_MSB_BIT = 107
    private const val SF2_M0_MSB_LEN = 8
    private const val SF2_M0_LSB_BIT = 121
    private const val SF2_M0_LSB_LEN = 24
    private const val SF2_CUC_BIT = 151
    private const val SF2_CUC_LEN = 16
    private const val SF2_E_MSB_BIT = 167
    private const val SF2_E_MSB_LEN = 8
    private const val SF2_E_LSB_BIT = 181
    private const val SF2_E_LSB_LEN = 24
    private const val SF2_CUS_BIT = 211
    private const val SF2_CUS_LEN = 16
    private const val SF2_SQRT_A_MSB_BIT = 227
    private const val SF2_SQRT_A_MSB_LEN = 8
    private const val SF2_SQRT_A_LSB_BIT = 241
    private const val SF2_SQRT_A_LSB_LEN = 24
    private const val SF2_TOE_BIT = 271
    private const val SF2_TOE_LEN = 16

    // ---- Subframe 3: Table 20-III -----------------------------------------------
    private const val SF3_CIC_BIT = 61
    private const val SF3_CIC_LEN = 16
    private const val SF3_OMEGA0_MSB_BIT = 77
    private const val SF3_OMEGA0_MSB_LEN = 8
    private const val SF3_OMEGA0_LSB_BIT = 91
    private const val SF3_OMEGA0_LSB_LEN = 24
    private const val SF3_CIS_BIT = 121
    private const val SF3_CIS_LEN = 16
    private const val SF3_I0_MSB_BIT = 137
    private const val SF3_I0_MSB_LEN = 8
    private const val SF3_I0_LSB_BIT = 151
    private const val SF3_I0_LSB_LEN = 24
    private const val SF3_CRC_BIT = 181
    private const val SF3_CRC_LEN = 16
    private const val SF3_OMEGA_MSB_BIT = 197
    private const val SF3_OMEGA_MSB_LEN = 8
    private const val SF3_OMEGA_LSB_BIT = 211
    private const val SF3_OMEGA_LSB_LEN = 24
    private const val SF3_OMEGA_DOT_BIT = 241
    private const val SF3_OMEGA_DOT_LEN = 24
    private const val SF3_IODE_BIT = 271
    private const val SF3_IODE_LEN = 8
    private const val SF3_IDOT_BIT = 279
    private const val SF3_IDOT_LEN = 14

    // ---- Scale factors, Tables 20-I to 20-III -----------------------------------
    private const val TWO_P4 = 16.0
    private const val TWO_M5 = 1.0 / 32.0
    private const val TWO_M19 = 1.0 / 524288.0
    private const val TWO_M29 = 1.0 / 536870912.0
    private const val TWO_M31 = 1.0 / 2147483648.0
    private const val TWO_M33 = 1.0 / 8589934592.0
    private const val TWO_M43 = 1.0 / 8796093022208.0
    private const val TWO_M55 = 1.0 / 36028797018963968.0
    private const val SEMICIRCLES_TO_RAD = PI

    /** The 10-bit broadcast week number wraps every 1024 weeks, i.e. every 19.6 years. */
    private const val WEEK_ROLLOVER = 1024

    /** Clock parameters from subframe 1, before they are joined to an orbit. */
    public data class ClockParameters(
        val weekNumber: Int,
        val iodc: Int,
        val tocSeconds: Double,
        val af0Seconds: Double,
        val af1SecondsPerS: Double,
        val af2SecondsPerS2: Double,
        val groupDelaySeconds: Double,
        val healthBits: Int,
        val uraIndex: Int,
    ) {
        /** IS-GPS-200 §20.3.4.4: the clock set belongs to the orbit set with this IODE. */
        val iodeFromIodc: Int get() = iodc and 0xFF
    }

    /** Orbit parameters from subframe 2: the half of the element set with `toe` in it. */
    public data class OrbitParametersA(
        val iode: Int,
        val toeSeconds: Double,
        val semiMajorAxisM: Double,
        val eccentricity: Double,
        val meanAnomalyRad: Double,
        val meanMotionDifferenceRadPerS: Double,
        val cosLatitudeCorrectionRad: Double,
        val sinLatitudeCorrectionRad: Double,
        val sinRadiusCorrectionM: Double,
    )

    /** Orbit parameters from subframe 3: the orientation half of the element set. */
    public data class OrbitParametersB(
        val iode: Int,
        val rightAscensionRad: Double,
        val rightAscensionRateRadPerS: Double,
        val inclinationRad: Double,
        val inclinationRateRadPerS: Double,
        val argumentOfPerigeeRad: Double,
        val cosRadiusCorrectionM: Double,
        val cosInclinationCorrectionRad: Double,
        val sinInclinationCorrectionRad: Double,
    )

    /**
     * Resolves the broadcast's 10-bit week into a full week count.
     *
     * The 1024-week era is simply not in the message, so it has to come from somewhere
     * else, and the only honest source is the receiver's own clock — which this path
     * already requires, because `fullBiasNanos` is what makes the epoch absolute at
     * all ([GpsTime.fromClock]). Hard-coding the current era would be a time bomb with
     * a known detonation date, and this project does not hard-code what it can derive.
     */
    public fun resolveWeek(broadcastWeek10Bit: Int, referenceWeek: Int): Int {
        val eras = ((referenceWeek - broadcastWeek10Bit).toDouble() / WEEK_ROLLOVER).roundToLong()
        return broadcastWeek10Bit + (eras * WEEK_ROLLOVER).toInt()
    }

    /**
     * Subframe 1's clock parameters, or null if [subframe] is not subframe 1.
     *
     * @param referenceWeek a full GPS week near the transmission, for [resolveWeek].
     */
    public fun decodeSubframe1(subframe: GpsSubframe, referenceWeek: Int): ClockParameters? {
        if (subframe.subframeId != 1) return null
        val week10 = subframe.bits(SF1_WEEK_NUMBER_BIT, SF1_WEEK_NUMBER_LEN).toInt()
        val iodc = subframe.splitBits(
            SF1_IODC_MSB_BIT, SF1_IODC_MSB_LEN, SF1_IODC_LSB_BIT, SF1_IODC_LSB_LEN,
        ).toInt()
        return ClockParameters(
            weekNumber = resolveWeek(week10, referenceWeek),
            iodc = iodc,
            tocSeconds = subframe.bits(SF1_TOC_BIT, SF1_TOC_LEN) * TWO_P4,
            af0Seconds = subframe.signedBits(SF1_AF0_BIT, SF1_AF0_LEN) * TWO_M31,
            af1SecondsPerS = subframe.signedBits(SF1_AF1_BIT, SF1_AF1_LEN) * TWO_M43,
            af2SecondsPerS2 = subframe.signedBits(SF1_AF2_BIT, SF1_AF2_LEN) * TWO_M55,
            groupDelaySeconds = subframe.signedBits(SF1_TGD_BIT, SF1_TGD_LEN) * TWO_M31,
            healthBits = subframe.bits(SF1_SV_HEALTH_BIT, SF1_SV_HEALTH_LEN).toInt(),
            uraIndex = subframe.bits(SF1_URA_INDEX_BIT, SF1_URA_INDEX_LEN).toInt(),
        )
    }

    /** Subframe 2's orbit parameters, or null if [subframe] is not subframe 2. */
    public fun decodeSubframe2(subframe: GpsSubframe): OrbitParametersA? {
        if (subframe.subframeId != 2) return null
        val sqrtA = subframe.splitBits(
            SF2_SQRT_A_MSB_BIT, SF2_SQRT_A_MSB_LEN, SF2_SQRT_A_LSB_BIT, SF2_SQRT_A_LSB_LEN,
        ) * TWO_M19
        return OrbitParametersA(
            iode = subframe.bits(SF2_IODE_BIT, SF2_IODE_LEN).toInt(),
            toeSeconds = subframe.bits(SF2_TOE_BIT, SF2_TOE_LEN) * TWO_P4,
            semiMajorAxisM = sqrtA * sqrtA,
            eccentricity = subframe.splitBits(
                SF2_E_MSB_BIT, SF2_E_MSB_LEN, SF2_E_LSB_BIT, SF2_E_LSB_LEN,
            ) * TWO_M33,
            meanAnomalyRad = subframe.signedSplitBits(
                SF2_M0_MSB_BIT, SF2_M0_MSB_LEN, SF2_M0_LSB_BIT, SF2_M0_LSB_LEN,
            ) * TWO_M31 * SEMICIRCLES_TO_RAD,
            meanMotionDifferenceRadPerS =
                subframe.signedBits(SF2_DELTA_N_BIT, SF2_DELTA_N_LEN) * TWO_M43 * SEMICIRCLES_TO_RAD,
            cosLatitudeCorrectionRad = subframe.signedBits(SF2_CUC_BIT, SF2_CUC_LEN) * TWO_M29,
            sinLatitudeCorrectionRad = subframe.signedBits(SF2_CUS_BIT, SF2_CUS_LEN) * TWO_M29,
            sinRadiusCorrectionM = subframe.signedBits(SF2_CRS_BIT, SF2_CRS_LEN) * TWO_M5,
        )
    }

    /** Subframe 3's orbit parameters, or null if [subframe] is not subframe 3. */
    public fun decodeSubframe3(subframe: GpsSubframe): OrbitParametersB? {
        if (subframe.subframeId != 3) return null
        return OrbitParametersB(
            iode = subframe.bits(SF3_IODE_BIT, SF3_IODE_LEN).toInt(),
            rightAscensionRad = subframe.signedSplitBits(
                SF3_OMEGA0_MSB_BIT, SF3_OMEGA0_MSB_LEN, SF3_OMEGA0_LSB_BIT, SF3_OMEGA0_LSB_LEN,
            ) * TWO_M31 * SEMICIRCLES_TO_RAD,
            rightAscensionRateRadPerS = subframe.signedBits(
                SF3_OMEGA_DOT_BIT, SF3_OMEGA_DOT_LEN,
            ) * TWO_M43 * SEMICIRCLES_TO_RAD,
            inclinationRad = subframe.signedSplitBits(
                SF3_I0_MSB_BIT, SF3_I0_MSB_LEN, SF3_I0_LSB_BIT, SF3_I0_LSB_LEN,
            ) * TWO_M31 * SEMICIRCLES_TO_RAD,
            inclinationRateRadPerS =
                subframe.signedBits(SF3_IDOT_BIT, SF3_IDOT_LEN) * TWO_M43 * SEMICIRCLES_TO_RAD,
            argumentOfPerigeeRad = subframe.signedSplitBits(
                SF3_OMEGA_MSB_BIT, SF3_OMEGA_MSB_LEN, SF3_OMEGA_LSB_BIT, SF3_OMEGA_LSB_LEN,
            ) * TWO_M31 * SEMICIRCLES_TO_RAD,
            cosRadiusCorrectionM = subframe.signedBits(SF3_CRC_BIT, SF3_CRC_LEN) * TWO_M5,
            cosInclinationCorrectionRad = subframe.signedBits(SF3_CIC_BIT, SF3_CIC_LEN) * TWO_M29,
            sinInclinationCorrectionRad = subframe.signedBits(SF3_CIS_BIT, SF3_CIS_LEN) * TWO_M29,
        )
    }

    /**
     * The three halves joined, or null if they do not belong together.
     *
     * The check is IS-GPS-200 §20.3.4.4's: the two IODEs must match each other and the
     * eight low bits of the IODC. A receiver that uploads a new element set mid-session
     * emits subframes from the old and the new set interleaved for up to thirty seconds,
     * and joining one across that boundary produces an element set that is internally
     * inconsistent by a few hundred metres with nothing to show it happened.
     *
     * @param transmissionTowSeconds seconds of week at which subframe 2 was sent, used
     *   to place `toe` on the right side of a week boundary.
     */
    public fun assemble(
        svid: Int,
        clock: ClockParameters,
        orbitA: OrbitParametersA,
        orbitB: OrbitParametersB,
        transmissionTowSeconds: Double,
    ): GpsEphemeris? {
        if (orbitA.iode != orbitB.iode) return null
        if (orbitA.iode != clock.iodeFromIodc) return null

        // `toe` is a time of week and the week number came from subframe 1, so near a
        // Saturday-midnight rollover the two can be a week apart. Fold toe onto the
        // half-week containing the transmission.
        var week = clock.weekNumber
        val offset = orbitA.toeSeconds - transmissionTowSeconds
        if (offset < -GpsTime.SECONDS_PER_WEEK / 2.0) week += 1
        if (offset > GpsTime.SECONDS_PER_WEEK / 2.0) week -= 1

        if (orbitA.eccentricity >= 1.0 || orbitA.semiMajorAxisM <= 0.0) return null

        return GpsEphemeris(
            svid = svid,
            weekNumber = week,
            iode = orbitA.iode,
            iodc = clock.iodc,
            toeSeconds = orbitA.toeSeconds,
            tocSeconds = clock.tocSeconds,
            semiMajorAxisM = orbitA.semiMajorAxisM,
            eccentricity = orbitA.eccentricity,
            meanAnomalyRad = orbitA.meanAnomalyRad,
            meanMotionDifferenceRadPerS = orbitA.meanMotionDifferenceRadPerS,
            argumentOfPerigeeRad = orbitB.argumentOfPerigeeRad,
            rightAscensionRad = orbitB.rightAscensionRad,
            rightAscensionRateRadPerS = orbitB.rightAscensionRateRadPerS,
            inclinationRad = orbitB.inclinationRad,
            inclinationRateRadPerS = orbitB.inclinationRateRadPerS,
            cosLatitudeCorrectionRad = orbitA.cosLatitudeCorrectionRad,
            sinLatitudeCorrectionRad = orbitA.sinLatitudeCorrectionRad,
            cosRadiusCorrectionM = orbitB.cosRadiusCorrectionM,
            sinRadiusCorrectionM = orbitA.sinRadiusCorrectionM,
            cosInclinationCorrectionRad = orbitB.cosInclinationCorrectionRad,
            sinInclinationCorrectionRad = orbitB.sinInclinationCorrectionRad,
            clockBiasSeconds = clock.af0Seconds,
            clockDriftSecondsPerS = clock.af1SecondsPerS,
            clockDriftRateSecondsPerS2 = clock.af2SecondsPerS2,
            groupDelaySeconds = clock.groupDelaySeconds,
            healthBits = clock.healthBits,
            uraIndex = clock.uraIndex,
        )
    }

    /** True when [type] is a message family this decoder can read. */
    public fun handlesType(type: Int): Boolean = type == TYPE_GPS_L1CA || type < 0
}
