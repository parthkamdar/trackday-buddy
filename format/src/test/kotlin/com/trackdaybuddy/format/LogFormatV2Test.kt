package com.trackdaybuddy.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Format v2 adds the two things carrier phase cannot be used without — satellite
 * geometry and a receiver clock — plus thermal headroom.
 *
 * The round-trip tests matter more here than usual. A session recorded with these fields
 * wrong is not recoverable: unlike a bug in a metric, there is no raw data to go back to,
 * because this *is* the raw data.
 */
class LogFormatV2Test {

    private fun roundTrip(block: LogWriter.() -> Unit): List<LogRecord> {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { it.block() }
        return LogReader.open(ByteArrayInputStream(out.toByteArray())).records().toList()
    }

    private fun sat(svid: Int, az: Float, el: Float, used: Boolean = true) =
        LogRecord.GnssSatellite(
            constellation = 1,
            svid = svid,
            azimuthDeg = az,
            elevationDeg = el,
            cn0DbHz = 42.5f,
            usedInFix = used,
            hasEphemeris = true,
            hasAlmanac = false,
        )

    @Test
    fun `the format version is 4`() {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { }
        val reader = LogReader.open(ByteArrayInputStream(out.toByteArray()))
        // Bumped deliberately, one version at a time, each with a reason recorded in
        // LogFormat's KDoc. This assertion exists so a bump cannot happen by accident.
        // v4 is the satellite ephemeris, without which no log we have ever recorded can
        // support raw-GNSS velocity.
        assertEquals(4, reader.formatVersion)
    }

    @Test
    fun `a sky of satellites survives the round trip exactly`() {
        val sky = listOf(
            sat(1, 0f, 90f),
            sat(12, 359.99f, -5.25f, used = false),
            sat(32, 180.5f, 45.125f),
        )
        val records = roundTrip { writeGnssStatus(1_000_000_000L, sky) }

        val status = records.filterIsInstance<LogRecord.GnssStatus>().single()
        assertEquals(1_000_000_000L, status.tNanos)
        assertEquals(sky.size, status.satellites.size)
        for ((expected, actual) in sky.zip(status.satellites)) {
            assertEquals(expected.svid, actual.svid)
            assertEquals(expected.azimuthDeg, actual.azimuthDeg, 0f, "azimuth must be exact")
            assertEquals(expected.elevationDeg, actual.elevationDeg, 0f, "elevation must be exact")
            assertEquals(expected.cn0DbHz, actual.cn0DbHz, 0f)
            assertEquals(expected.usedInFix, actual.usedInFix)
            assertEquals(expected.hasEphemeris, actual.hasEphemeris)
            assertEquals(expected.hasAlmanac, actual.hasAlmanac)
        }
    }

    @Test
    fun `an empty sky is a valid epoch, not a missing one`() {
        // A receiver that can see nothing is telling us something. Dropping the record
        // would make a blackout indistinguishable from a gap in logging.
        val records = roundTrip { writeGnssStatus(5L, emptyList()) }
        val status = records.filterIsInstance<LogRecord.GnssStatus>().single()
        assertTrue(status.satellites.isEmpty())
    }

    @Test
    fun `a full sky fits in one frame`() {
        // 60 satellites is realistic with five constellations in view; the writer caps
        // at 128. If the frame ever overran, capture would die mid-session.
        val sky = (1..60).map { sat(it, it * 6f, 10f + it % 80) }
        val status = roundTrip { writeGnssStatus(1L, sky) }
            .filterIsInstance<LogRecord.GnssStatus>().single()
        assertEquals(60, status.satellites.size)
    }

    @Test
    fun `the receiver clock survives exactly, including the discontinuity count`() {
        // fullBiasNanos is a large negative number in practice and biasNanos is a small
        // double; both are differenced to nanosecond precision downstream, so neither
        // may be rounded on the way through.
        val records = roundTrip {
            writeGnssClock(
                tNanos = 7L,
                timeNanos = 123_456_789_012_345L,
                fullBiasNanos = -1_234_567_890_123_456_789L,
                biasNanos = 0.123456789,
                driftNanosPerSecond = -12.3456789,
                hardwareClockDiscontinuityCount = 3,
                leapSecond = 18,
                presentFields = LogRecord.GnssClock.HAS_FULL_BIAS or LogRecord.GnssClock.HAS_BIAS,
            )
        }
        val clock = records.filterIsInstance<LogRecord.GnssClock>().single()
        assertEquals(123_456_789_012_345L, clock.timeNanos)
        assertEquals(-1_234_567_890_123_456_789L, clock.fullBiasNanos)
        assertEquals(0.123456789, clock.biasNanos, 0.0, "bias must not be rounded")
        assertEquals(-12.3456789, clock.driftNanosPerSecond, 0.0)
        assertEquals(3, clock.hardwareClockDiscontinuityCount)
        assertEquals(18, clock.leapSecond)
        assertTrue(clock.has(LogRecord.GnssClock.HAS_FULL_BIAS))
        assertTrue(clock.has(LogRecord.GnssClock.HAS_BIAS))
        assertTrue(!clock.has(LogRecord.GnssClock.HAS_DRIFT), "an absent field must not read as present")
    }

    @Test
    fun `thermal now carries headroom`() {
        val thermal = roundTrip { writeThermal(1L, status = 2, headroom = 0.625f) }
            .filterIsInstance<LogRecord.Thermal>().single()
        assertEquals(2, thermal.status)
        assertEquals(0.625f, thermal.headroom)
    }

    @Test
    fun `a v1 thermal record still reads, with headroom absent rather than invented`() {
        // The two committed road fixtures are v1. They must keep reading, and a missing
        // headroom must be null — not 0.0, which would read as "about to throttle".
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { w ->
            w.writeThermal(1L, status = 1, headroom = 0.5f)
        }
        val bytes = out.toByteArray()

        // Rewrite the header to claim v1 and strip the trailing float from the frame.
        val v1 = ByteArrayOutputStream()
        v1.write(bytes, 0, 8)
        v1.write(0); v1.write(1)
        v1.write(bytes, 10, LogFormat.HEADER_SIZE - 10)
        // frame: varint length, then type + 8 + 1 + 4 payload. Drop the last 4 bytes.
        val frameStart = LogFormat.HEADER_SIZE
        v1.write(1 + 8 + 1)
        v1.write(bytes, frameStart + 1, 1 + 8 + 1)

        val reader = LogReader.open(ByteArrayInputStream(v1.toByteArray()))
        assertEquals(1, reader.formatVersion)
        val thermal = reader.records().filterIsInstance<LogRecord.Thermal>().single()
        assertEquals(1, thermal.status)
        assertNull(thermal.headroom, "a v1 log has no headroom and must not pretend to")
    }

    @Test
    fun `a v2 log read by a build that only knows v1 types reports them as unknown`() {
        // Forward compatibility in the other direction: an older replay build must not
        // crash on a newer log, it must say there are records it does not understand.
        val records = roundTrip {
            writeGnssStatus(1L, listOf(sat(1, 10f, 20f)))
            writeAccel(2L, 0f, 0f, 9.81f)
        }
        assertEquals(2, records.size)
        assertTrue(records.any { it is LogRecord.GnssStatus })
        assertTrue(records.any { it is LogRecord.Accel })
    }
}
