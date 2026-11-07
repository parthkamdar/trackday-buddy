package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.format.LogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** Collecting subframes into element sets, and handing out the right one. */
class GpsEphemerisStoreTest {

    private val receiverTime = GpsTime(2443, 7000.0)

    @Test
    fun `three subframes make a set, and the first two make nothing`() {
        val ints = RealBroadcastElements.G05_IODE68
        val store = GpsEphemerisStore()

        assertNull(store.offer(navMessage(ints.svid, SubframeBuilder.subframe1(ints)), receiverTime))
        assertNull(store.offer(navMessage(ints.svid, SubframeBuilder.subframe2(ints)), receiverTime))
        val completed = requireNotNull(
            store.offer(navMessage(ints.svid, SubframeBuilder.subframe3(ints)), receiverTime),
        )

        assertEquals(5, completed.svid)
        assertEquals(68, completed.iode)
        assertEquals(1, store.counts.setsCompleted)
        assertEquals(3, store.counts.offered)
        assertEquals(0, store.counts.notASubframe)
        assertEquals(0, store.counts.parityFailed)
        assertEquals(1, store.counts.bySubframeId[1])
        assertEquals(1, store.counts.bySubframeId[2])
        assertEquals(1, store.counts.bySubframeId[3])
        assertEquals(setOf(5), store.satellites())
    }

    @Test
    fun `a set already held is not completed twice`() {
        val ints = RealBroadcastElements.G05_IODE68
        val store = GpsEphemerisStore()
        store.offer(navMessage(ints.svid, SubframeBuilder.subframe1(ints)), receiverTime)
        store.offer(navMessage(ints.svid, SubframeBuilder.subframe2(ints)), receiverTime)
        store.offer(navMessage(ints.svid, SubframeBuilder.subframe3(ints)), receiverTime)
        // The satellite keeps sending the same set every thirty seconds.
        assertNull(store.offer(navMessage(ints.svid, SubframeBuilder.subframe3(ints)), receiverTime))
        assertEquals(1, store.counts.setsCompleted)
        assertEquals(1, store.all().size)
    }

    @Test
    fun `halves from different uploads are counted as inconsistent, not joined`() {
        val a = RealBroadcastElements.G05_IODE68
        val b = RealBroadcastElements.G05_IODE69
        val store = GpsEphemerisStore()
        store.offer(navMessage(a.svid, SubframeBuilder.subframe1(a)), receiverTime)
        store.offer(navMessage(a.svid, SubframeBuilder.subframe2(a)), receiverTime)
        assertNull(store.offer(navMessage(a.svid, SubframeBuilder.subframe3(b)), receiverTime))
        assertEquals(1, store.counts.setsInconsistent)
        assertEquals(0, store.counts.setsCompleted)

        // The matching half arriving later completes it.
        requireNotNull(store.offer(navMessage(a.svid, SubframeBuilder.subframe3(a)), receiverTime))
        assertEquals(1, store.counts.setsCompleted)
    }

    @Test
    fun `a payload that is not a GPS subframe is counted and skipped`() {
        val store = GpsEphemerisStore()
        // Galileo I/NAV pages are a different length and arrive in the same stream.
        assertNull(
            store.offer(
                LogRecord.GnssNavigationMessage(
                    tNanos = 1L, type = GpsLnavDecoder.TYPE_GPS_L1CA, svid = 9,
                    messageId = -1, submessageId = 1, status = 1, data = ByteArray(16),
                ),
                receiverTime,
            ),
        )
        assertEquals(1, store.counts.wrongLength)

        // A message family this decoder does not read is skipped before framing.
        assertNull(
            store.offer(
                LogRecord.GnssNavigationMessage(
                    tNanos = 2L, type = 0x0601, svid = 9,
                    messageId = -1, submessageId = 1, status = 1, data = ByteArray(40),
                ),
                receiverTime,
            ),
        )
        assertEquals(1, store.counts.wrongType)
    }

    @Test
    fun `subframes four and five are read and contribute nothing to the orbit`() {
        val store = GpsEphemerisStore()
        for (id in intArrayOf(4, 5)) {
            assertNull(store.offer(navMessage(5, SubframeBuilder(id)), receiverTime))
            assertEquals(1, store.counts.bySubframeId[id])
        }
        assertEquals(0, store.counts.setsCompleted)
    }

    @Test
    fun `the youngest healthy set within the fit interval wins`() {
        val store = GpsEphemerisStore()
        val a = ephemeris(toeSeconds = 7200.0, iode = 68)
        val b = ephemeris(toeSeconds = 14_400.0, iode = 69)
        store.put(a)
        store.put(b)

        assertEquals(68, store.bestFor(5, GpsTime(2443, 7300.0))!!.iode)
        assertEquals(69, store.bestFor(5, GpsTime(2443, 14_000.0))!!.iode)
        // Dead centre: a is 1800 s old, b is 1800 s away. Either is defensible; what
        // matters is that one of them comes back rather than nothing.
        assertTrue(store.bestFor(5, GpsTime(2443, 10_800.0)) != null)
    }

    @Test
    fun `a set outside the fit interval is not handed out`() {
        val store = GpsEphemerisStore()
        store.put(ephemeris(toeSeconds = 7200.0, iode = 68))
        assertTrue(store.bestFor(5, GpsTime(2443, 7200.0 + 7100.0)) != null)
        assertNull(
            store.bestFor(5, GpsTime(2443, 7200.0 + 7300.0)),
            "beyond two hours the broadcast parameters are extrapolation, not an orbit",
        )
        assertNull(store.bestFor(5, GpsTime(2443, 7200.0 - 7300.0)))
    }

    @Test
    fun `an unhealthy satellite is never handed out`() {
        val store = GpsEphemerisStore()
        store.put(ephemeris(toeSeconds = 7200.0, iode = 68, healthBits = 0b100000))
        assertNull(
            store.bestFor(5, GpsTime(2443, 7200.0)),
            "the control segment flagged this satellite; its orbit can be kilometres out",
        )
        assertEquals(1, store.all().size, "it is still held, so a report can say so")
    }

    @Test
    fun `a satellite with no set at all gives null`() {
        assertNull(GpsEphemerisStore().bestFor(31, GpsTime(2443, 7200.0)))
    }

    private fun navMessage(svid: Int, builder: SubframeBuilder) = LogRecord.GnssNavigationMessage(
        tNanos = 1L,
        type = GpsLnavDecoder.TYPE_GPS_L1CA,
        svid = svid,
        messageId = -1,
        submessageId = 1,
        status = LogRecord.GnssNavigationMessage.STATUS_PARITY_PASSED,
        data = builder.build(),
    )

    private fun ephemeris(toeSeconds: Double, iode: Int, healthBits: Int = 0) = GpsEphemeris(
        svid = 5,
        weekNumber = 2443,
        iode = iode,
        iodc = iode,
        toeSeconds = toeSeconds,
        tocSeconds = toeSeconds,
        semiMajorAxisM = 26_559_476.0,
        eccentricity = 0.005,
        meanAnomalyRad = 0.0,
        meanMotionDifferenceRadPerS = 0.0,
        argumentOfPerigeeRad = 0.0,
        rightAscensionRad = 0.0,
        rightAscensionRateRadPerS = 0.0,
        inclinationRad = 0.96,
        inclinationRateRadPerS = 0.0,
        cosLatitudeCorrectionRad = 0.0,
        sinLatitudeCorrectionRad = 0.0,
        cosRadiusCorrectionM = 0.0,
        sinRadiusCorrectionM = 0.0,
        cosInclinationCorrectionRad = 0.0,
        sinInclinationCorrectionRad = 0.0,
        clockBiasSeconds = 0.0,
        clockDriftSecondsPerS = 0.0,
        clockDriftRateSecondsPerS2 = 0.0,
        groupDelaySeconds = 0.0,
        healthBits = healthBits,
        uraIndex = 2,
    )
}
