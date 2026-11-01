package com.trackdaybuddy.format

import com.trackdaybuddy.format.FixProvider
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertInstanceOf
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class LogRoundTripTest {

    private fun write(block: LogWriter.() -> Unit): ByteArray {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { it.block() }
        return out.toByteArray()
    }

    private fun read(bytes: ByteArray): Pair<List<LogRecord>, LogReader> {
        val reader = LogReader.open(ByteArrayInputStream(bytes))
        return reader.records().toList() to reader
    }

    @Test
    fun `every record type survives a round trip`() {
        val bytes = write {
            writeMarker(1_000L, MarkerKind.SESSION_START, "Aruani Grid")
            writeAccel(2_000L, 0.1f, -9.81f, 0.3f)
            writeGyro(3_000L, 0.01f, 0.02f, -0.03f)
            writeMag(4_000L, 12.5f, -3.25f, 40f)
            writeBaro(5_000L, 1013.25f)
            writeGnssFix(
                tNanos = 6_000L,
                latDeg = 12.9716, lonDeg = 77.5946, altM = 920.5,
                speedMps = 22.5f, bearingDeg = 183.25f,
                horizontalAccuracyM = 2.5f, speedAccuracyMps = 0.08f,
                bearingAccuracyDeg = 1.5f, verticalAccuracyM = 4.0f,
                satellitesUsed = 23,
                provider = FixProvider.GNSS,
            )
            writeGnssMeasurement(
                tNanos = 7_000L,
                constellation = 1, svid = 14, cn0DbHz = 41.5f,
                pseudorangeRateMps = -523.125,
                pseudorangeRateUncertaintyMps = 0.05f,
                accumulatedDeltaRangeM = 1234.5678,
                adrState = 1, carrierFrequencyHz = 1.57542e9f,
            )
            writeThermal(8_000L, 2, 0.75f)
            writeCaptureError(9_000L, CaptureErrorKind.BUFFER_OVERRUN, "dropped 3 accel")
            writeMarker(10_000L, MarkerKind.SESSION_END, "")
        }

        val (records, reader) = read(bytes)
        assertFalse(reader.truncated, "a cleanly closed log must not report truncation")
        assertEquals(10, records.size)

        assertEquals(LogRecord.Marker(1_000L, MarkerKind.SESSION_START, "Aruani Grid"), records[0])
        assertEquals(LogRecord.Accel(2_000L, 0.1f, -9.81f, 0.3f), records[1])
        assertEquals(LogRecord.Gyro(3_000L, 0.01f, 0.02f, -0.03f), records[2])
        assertEquals(LogRecord.Mag(4_000L, 12.5f, -3.25f, 40f), records[3])
        assertEquals(LogRecord.Baro(5_000L, 1013.25f), records[4])

        val fix = assertInstanceOf(LogRecord.GnssFix::class.java, records[5])
        assertEquals(12.9716, fix.latDeg)
        assertEquals(77.5946, fix.lonDeg)
        assertEquals(23, fix.satellitesUsed)
        assertEquals(22.5f, fix.speedMps)

        val meas = assertInstanceOf(LogRecord.GnssMeasurement::class.java, records[6])
        assertEquals(14, meas.svid)
        assertEquals(-523.125, meas.pseudorangeRateMps)
        assertEquals(1234.5678, meas.accumulatedDeltaRangeM)

        assertEquals(LogRecord.Thermal(8_000L, 2, 0.75f), records[7])
        assertEquals(
            LogRecord.CaptureError(9_000L, CaptureErrorKind.BUFFER_OVERRUN, "dropped 3 accel"),
            records[8],
        )
    }

    @Test
    fun `a log truncated mid-frame yields every complete record and flags truncation`() {
        val bytes = write {
            repeat(50) { writeAccel(it * 1_000L, it.toFloat(), 0f, 0f) }
        }
        // Chop the tail so the final frame is incomplete, as a dead battery would.
        val cut = bytes.copyOfRange(0, bytes.size - 7)

        val (records, reader) = read(cut)
        assertTrue(reader.truncated, "a cut log must report truncation")
        assertEquals(49, records.size, "every complete record before the cut must survive")
        assertEquals(LogRecord.Accel(0L, 0f, 0f, 0f), records.first())
        assertEquals(LogRecord.Accel(48_000L, 48f, 0f, 0f), records.last())
    }

    @Test
    fun `truncation exactly at a frame boundary is a clean end, not a truncation`() {
        val out = ByteArrayOutputStream()
        val writer = LogWriter.create(out)
        writer.writeAccel(1_000L, 1f, 2f, 3f)
        writer.flush()
        val exact = out.toByteArray()

        val (records, reader) = read(exact)
        assertEquals(1, records.size)
        assertFalse(reader.truncated)
    }

    @Test
    fun `an unknown record type is reported and does not stop the stream`() {
        // Hand-build a log containing a record type this build has never heard of,
        // sandwiched between two it knows. This is the forward-compatibility contract:
        // a v1 reader must survive a v3 writer.
        val known = write { writeAccel(1_000L, 1f, 2f, 3f) }
        val tail = write { writeBaro(3_000L, 1000f) }

        val out = ByteArrayOutputStream()
        out.write(known)                       // header + accel frame
        val payload = byteArrayOf(0x7E, 1, 2, 3, 4, 5)  // type 0x7E, 5 payload bytes
        Varint.write(out, payload.size)
        out.write(payload)
        out.write(tail, LogFormat.HEADER_SIZE, tail.size - LogFormat.HEADER_SIZE)

        val (records, reader) = read(out.toByteArray())
        assertFalse(reader.truncated)
        assertEquals(3, records.size)
        assertEquals(LogRecord.Accel(1_000L, 1f, 2f, 3f), records[0])
        val unknown = assertInstanceOf(LogRecord.Unknown::class.java, records[1])
        assertEquals(0x7E, unknown.type)
        assertEquals(5, unknown.payloadSize)
        assertEquals(LogRecord.Baro(3_000L, 1000f), records[2])
    }

    @Test
    fun `a file that is not a tdblog is rejected rather than misread`() {
        val junk = ByteArray(64) { it.toByte() }
        assertThrows<LogFormatException> { LogReader.open(ByteArrayInputStream(junk)) }
    }

    @Test
    fun `a file shorter than the header is rejected`() {
        assertThrows<LogFormatException> {
            LogReader.open(ByteArrayInputStream(LogFormat.MAGIC))
        }
    }

    @Test
    fun `writer reports the byte count it actually produced`() {
        val out = ByteArrayOutputStream()
        val writer = LogWriter.create(out)
        repeat(100) { writer.writeGyro(it.toLong(), 0f, 0f, 0f) }
        writer.close()
        assertEquals(100L, writer.recordsWritten)
        assertEquals(out.size().toLong(), writer.bytesWritten)
    }
}
