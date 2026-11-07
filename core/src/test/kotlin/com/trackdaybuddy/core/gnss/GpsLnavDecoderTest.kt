package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test
import kotlin.math.PI

/**
 * The subframe decode, against real broadcast values put back into subframes.
 *
 * The scale factors are written out again here rather than reached for from
 * [GpsLnavDecoder], which is the point: an expectation computed with the code under test
 * tests nothing. These are transcribed independently from the IS-GPS-200 parameter
 * tables, so a wrong exponent in either place fails here.
 *
 * **This does not prove the bit offsets are IS-GPS-200's.** Both the builder and the
 * decoder read the same table in this repository, so an offset that is wrong in the same
 * way in both round-trips cleanly. The offsets stay unproven until a log carrying real
 * subframes exists; RESULT.md says so, and [GpsSubframe] refuses any field that would
 * cross a parity group, which is the one class of offset error that can be caught here.
 */
class GpsLnavDecoderTest {

    private val semicirclesToRad = PI
    private val p2n5 = Math.pow(2.0, -5.0)
    private val p2n19 = Math.pow(2.0, -19.0)
    private val p2n29 = Math.pow(2.0, -29.0)
    private val p2n31 = Math.pow(2.0, -31.0)
    private val p2n33 = Math.pow(2.0, -33.0)
    private val p2n43 = Math.pow(2.0, -43.0)
    private val p2n55 = Math.pow(2.0, -55.0)
    private val p2p4 = 16.0

    @Test
    fun `subframe one gives back the clock half exactly`() {
        val ints = RealBroadcastElements.G05_IODE68
        val subframe = requireNotNull(
            GpsSubframe.parse(SubframeBuilder.subframe1(ints).build()),
        )
        val clock = requireNotNull(GpsLnavDecoder.decodeSubframe1(subframe, referenceWeek = 2443))

        assertEquals(2443, clock.weekNumber)
        assertEquals(68, clock.iodc)
        assertEquals(68, clock.iodeFromIodc)
        assertEquals(0, clock.healthBits)
        assertEquals(2, clock.uraIndex)
        assertEquals(ints.toc * p2p4, clock.tocSeconds)
        assertEquals(ints.af0 * p2n31, clock.af0Seconds)
        assertEquals(ints.af1 * p2n43, clock.af1SecondsPerS)
        assertEquals(ints.af2 * p2n55, clock.af2SecondsPerS2)
        assertEquals(ints.tgd * p2n31, clock.groupDelaySeconds)
    }

    @Test
    fun `subframe two gives back the first orbit half exactly`() {
        val ints = RealBroadcastElements.G05_IODE68
        val subframe = requireNotNull(
            GpsSubframe.parse(SubframeBuilder.subframe2(ints).build()),
        )
        val orbit = requireNotNull(GpsLnavDecoder.decodeSubframe2(subframe))

        assertEquals(68, orbit.iode)
        assertEquals(ints.toe * p2p4, orbit.toeSeconds)
        val sqrtA = ints.sqrtA * p2n19
        assertEquals(sqrtA * sqrtA, orbit.semiMajorAxisM)
        assertEquals(ints.e * p2n33, orbit.eccentricity)
        assertEquals(ints.m0 * p2n31 * semicirclesToRad, orbit.meanAnomalyRad)
        assertEquals(ints.deltaN * p2n43 * semicirclesToRad, orbit.meanMotionDifferenceRadPerS)
        assertEquals(ints.cuc * p2n29, orbit.cosLatitudeCorrectionRad)
        assertEquals(ints.cus * p2n29, orbit.sinLatitudeCorrectionRad)
        assertEquals(ints.crs * p2n5, orbit.sinRadiusCorrectionM)
    }

    @Test
    fun `subframe three gives back the second orbit half exactly`() {
        val ints = RealBroadcastElements.G05_IODE68
        val subframe = requireNotNull(
            GpsSubframe.parse(SubframeBuilder.subframe3(ints).build()),
        )
        val orbit = requireNotNull(GpsLnavDecoder.decodeSubframe3(subframe))

        assertEquals(68, orbit.iode)
        assertEquals(ints.omega0 * p2n31 * semicirclesToRad, orbit.rightAscensionRad)
        assertEquals(ints.omegaDot * p2n43 * semicirclesToRad, orbit.rightAscensionRateRadPerS)
        assertEquals(ints.i0 * p2n31 * semicirclesToRad, orbit.inclinationRad)
        assertEquals(ints.idot * p2n43 * semicirclesToRad, orbit.inclinationRateRadPerS)
        assertEquals(ints.omega * p2n31 * semicirclesToRad, orbit.argumentOfPerigeeRad)
        assertEquals(ints.crc * p2n5, orbit.cosRadiusCorrectionM)
        assertEquals(ints.cic * p2n29, orbit.cosInclinationCorrectionRad)
        assertEquals(ints.cis * p2n29, orbit.sinInclinationCorrectionRad)
    }

    @Test
    fun `the negative elements really are negative, so sign extension is exercised`() {
        // A round trip that only ever saw positive values would pass with the sign bit
        // dropped. These four are negative in the real broadcast.
        val ints = RealBroadcastElements.G05_IODE68
        check(ints.af0 < 0 && ints.crs < 0 && ints.omega0 < 0 && ints.idot < 0)
        val orbit2 = requireNotNull(
            GpsLnavDecoder.decodeSubframe2(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe2(ints).build())),
            ),
        )
        val orbit3 = requireNotNull(
            GpsLnavDecoder.decodeSubframe3(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe3(ints).build())),
            ),
        )
        assertEquals(true, orbit2.sinRadiusCorrectionM < 0.0)
        assertEquals(true, orbit3.rightAscensionRad < 0.0)
        assertEquals(true, orbit3.inclinationRateRadPerS < 0.0)
    }

    @Test
    fun `a decoder asked for the wrong subframe says no`() {
        val ints = RealBroadcastElements.G05_IODE68
        val one = requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe1(ints).build()))
        val two = requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe2(ints).build()))
        assertNull(GpsLnavDecoder.decodeSubframe2(one))
        assertNull(GpsLnavDecoder.decodeSubframe3(one))
        assertNull(GpsLnavDecoder.decodeSubframe1(two, referenceWeek = 2443))
    }

    @Test
    fun `the ten-bit week is unrolled from the receiver's own week`() {
        // Week 2443 is broadcast as 395, because 2443 - 2 x 1024 = 395.
        assertEquals(395, 2443 % 1024)
        assertEquals(2443, GpsLnavDecoder.resolveWeek(395, referenceWeek = 2443))
        assertEquals(2443, GpsLnavDecoder.resolveWeek(395, referenceWeek = 2600))
        assertEquals(2443, GpsLnavDecoder.resolveWeek(395, referenceWeek = 2100))
        // A different era resolves differently, which is the whole reason the era is
        // not a constant in the source.
        assertEquals(1419, GpsLnavDecoder.resolveWeek(395, referenceWeek = 1420))
        assertEquals(395, GpsLnavDecoder.resolveWeek(395, referenceWeek = 400))
    }

    @Test
    fun `the three halves only join when the issue of data agrees`() {
        val a = RealBroadcastElements.G05_IODE68
        val b = RealBroadcastElements.G05_IODE69
        val clockA = requireNotNull(
            GpsLnavDecoder.decodeSubframe1(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe1(a).build())), 2443,
            ),
        )
        val orbitA = requireNotNull(
            GpsLnavDecoder.decodeSubframe2(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe2(a).build())),
            ),
        )
        val orbitB3 = requireNotNull(
            GpsLnavDecoder.decodeSubframe3(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe3(b).build())),
            ),
        )
        val orbitA3 = requireNotNull(
            GpsLnavDecoder.decodeSubframe3(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe3(a).build())),
            ),
        )
        assertNotEquals(orbitA.iode, orbitB3.iode)

        assertNull(
            GpsLnavDecoder.assemble(5, clockA, orbitA, orbitB3, 600.0),
            "subframe 3 from a later upload must not be joined to subframe 2 from an " +
                "earlier one — the result would be a quietly inconsistent orbit",
        )
        val joined = requireNotNull(GpsLnavDecoder.assemble(5, clockA, orbitA, orbitA3, 600.0))
        assertEquals(68, joined.iode)
        assertEquals(2443, joined.weekNumber)
        assertEquals(7200.0, joined.toeSeconds)
        assertEquals(5, joined.svid)
    }

    @Test
    fun `toe is folded onto the week the subframe was sent in`() {
        val ints = RealBroadcastElements.G05_IODE68
        val clock = requireNotNull(
            GpsLnavDecoder.decodeSubframe1(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe1(ints).build())), 2443,
            ),
        )
        val orbit2 = requireNotNull(
            GpsLnavDecoder.decodeSubframe2(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe2(ints).build())),
            ),
        )
        val orbit3 = requireNotNull(
            GpsLnavDecoder.decodeSubframe3(
                requireNotNull(GpsSubframe.parse(SubframeBuilder.subframe3(ints).build())),
            ),
        )

        // toe is 7200 s, two hours into the week. A subframe sent at 604 000 s — ten
        // minutes before the week rolls — belongs to the week before that toe, so the
        // element set is next week's and the week number has to come forward.
        val lateInWeek = requireNotNull(
            GpsLnavDecoder.assemble(5, clock, orbit2, orbit3, transmissionTowSeconds = 604_000.0),
        )
        assertEquals(2444, lateInWeek.weekNumber)

        // Sent at 7000 s, just before its own toe, it is this week's.
        val sameWeek = requireNotNull(
            GpsLnavDecoder.assemble(5, clock, orbit2, orbit3, transmissionTowSeconds = 7_000.0),
        )
        assertEquals(2443, sameWeek.weekNumber)
    }
}
