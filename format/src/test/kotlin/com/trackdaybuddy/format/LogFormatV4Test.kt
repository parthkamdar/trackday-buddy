package com.trackdaybuddy.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertSame
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * Format v4 adds the one thing our own velocity cannot be computed without.
 *
 * The Doppler observation equation needs the satellite's velocity, the satellite moves
 * at about 3.87 km/s against the motorcycle's 13.5, and satellite velocity comes from
 * the ephemeris. We logged the direction to each satellite and the receiver's own clock
 * drift and called it enough; it was not, and so **no session this project has ever
 * recorded can support on-device raw processing**. See [LogFormat.FORMAT_VERSION].
 *
 * These are byte-exactness tests on purpose. A navigation message decoded wrong is not a
 * bug in a metric with raw data to fall back on — this *is* the raw data, and a session
 * recorded with it mangled is a session that has to be ridden again.
 */
class LogFormatV4Test {

    private fun roundTrip(block: LogWriter.() -> Unit): List<LogRecord> {
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { it.block() }
        return LogReader.open(ByteArrayInputStream(out.toByteArray())).records().toList()
    }

    /** A GPS L1 C/A subframe is 40 bytes; the pattern is arbitrary and must survive intact. */
    private fun subframe(seed: Int) = ByteArray(40) { ((it * 31 + seed) and 0xFF).toByte() }

    @Test
    fun `a navigation message survives the round trip byte for byte`() {
        val data = subframe(7)
        val records = roundTrip {
            writeGnssNavigationMessage(
                tNanos = 12_345_678_901L,
                type = 0x0101,
                svid = 23,
                messageId = 4,
                submessageId = 5,
                status = LogRecord.GnssNavigationMessage.STATUS_PARITY_PASSED,
                data = data,
            )
        }

        val message = records.filterIsInstance<LogRecord.GnssNavigationMessage>().single()
        assertEquals(12_345_678_901L, message.tNanos)
        assertEquals(0x0101, message.type)
        assertEquals(23, message.svid)
        assertEquals(4, message.messageId)
        assertEquals(5, message.submessageId)
        assertEquals(LogRecord.GnssNavigationMessage.STATUS_PARITY_PASSED, message.status)
        assertTrue(
            data.contentEquals(message.data),
            "the ephemeris bytes must come back unchanged, or the decode downstream is " +
                "decoding something else",
        )
    }

    @Test
    fun `two records holding the same subframe compare equal`() {
        // Not a formality. This record holds a ByteArray, and a Kotlin data class would
        // compare that array by identity — so a round-trip test would pass for the wrong
        // reason, reporting a difference between two copies of the same subframe and
        // never catching a real one. equals and hashCode are hand-written for this.
        val a = LogRecord.GnssNavigationMessage(1L, 2, 3, 4, 5, 1, subframe(1))
        val b = LogRecord.GnssNavigationMessage(1L, 2, 3, 4, 5, 1, subframe(1))
        val c = LogRecord.GnssNavigationMessage(1L, 2, 3, 4, 5, 1, subframe(2))

        assertEquals(a, b)
        assertEquals(a.hashCode(), b.hashCode())
        assertTrue(a != c, "different bytes must not compare equal")
    }

    @Test
    fun `a message with a failed parity check is logged anyway`() {
        // The logger writes raw only (ADR 0002). A decoder downstream decides what a
        // failed parity means; a message discarded at capture is a message nobody can
        // revisit, and this is the only copy.
        val records = roundTrip {
            writeGnssNavigationMessage(1L, 0x0101, 9, 1, 1, 0, subframe(3))
        }
        assertEquals(0, records.filterIsInstance<LogRecord.GnssNavigationMessage>().single().status)
    }

    @Test
    fun `an empty payload reads back as empty rather than as the rest of the frame`() {
        // The payload is length-prefixed rather than "whatever is left", so a later
        // version can append a field without this decode swallowing it as ephemeris.
        val records = roundTrip {
            writeGnssNavigationMessage(1L, 0, 1, 0, 0, 0, ByteArray(0))
            writeMarker(2L, MarkerKind.RIDER_TAP, "after")
        }
        assertEquals(0, records.filterIsInstance<LogRecord.GnssNavigationMessage>().single().data.size)
        assertEquals("after", records.filterIsInstance<LogRecord.Marker>().single().note)
    }

    @Test
    fun `several satellites in one epoch each keep their own message`() {
        val records = roundTrip {
            for (svid in listOf(3, 14, 22, 31)) {
                writeGnssNavigationMessage(1_000_000_000L, 0x0101, svid, 1, svid, 1, subframe(svid))
            }
        }
        val messages = records.filterIsInstance<LogRecord.GnssNavigationMessage>()
        assertEquals(listOf(3, 14, 22, 31), messages.map { it.svid })
        for (m in messages) {
            assertTrue(subframe(m.svid).contentEquals(m.data), "svid ${m.svid} bytes")
        }
    }

    @Test
    fun `a log with no navigation messages is still a valid v4 log`() {
        // Availability is device-dependent and some phones never deliver these at all.
        // Capture must not fail, and nothing downstream may read "none arrived" as a
        // corrupt file.
        val records = roundTrip {
            writeGnssFix(
                1L, 12.9716, 77.5946, 900.0, 20f, 90f, 8f, 0.5f, 10f, 3f, 22,
                FixProvider.GNSS,
            )
        }
        assertEquals(1, records.size)
        assertEquals(0, records.filterIsInstance<LogRecord.GnssNavigationMessage>().size)
    }

    @Test
    fun `the third fix stream is tagged and round-trips`() {
        // B6: the same GPS_PROVIDER asked for two ways at once. The tag is the only
        // thing that tells the two streams apart afterwards, and the log is the only
        // copy (ADR 0014).
        val records = roundTrip {
            writeGnssFix(1L, 12.9716, 77.5946, 900.0, 20f, 90f, 8f, 0.5f, 10f, 3f, 22, FixProvider.GNSS)
            writeGnssFix(2L, 12.9716, 77.5946, 900.0, 20f, 90f, 8f, 0.5f, 10f, 3f, 22, FixProvider.FUSED)
            writeGnssFix(
                3L, 12.9716, 77.5946, 900.0, 20f, 90f, 8f, 0.5f, 10f, 3f, 22,
                FixProvider.GNSS_LEGACY_REQUEST,
            )
        }
        assertEquals(
            listOf(FixProvider.GNSS, FixProvider.FUSED, FixProvider.GNSS_LEGACY_REQUEST),
            records.filterIsInstance<LogRecord.GnssFix>().map { it.provider },
        )
        // Wire values are permanent: a log written today must still read correctly when
        // a fourth stream exists.
        assertEquals(2, FixProvider.GNSS_LEGACY_REQUEST.wire)
        assertSame(FixProvider.GNSS_LEGACY_REQUEST, FixProvider.fromWire(2))
        assertSame(FixProvider.UNKNOWN, FixProvider.fromWire(3))
    }

    @Test
    fun `a record type this build does not know is still skipped by length`() {
        // Forward compatibility, which is what let the v2 Aruani fixtures survive the v3
        // bump. A v5 record must not stop a v4 reader.
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use { w ->
            w.writeGnssNavigationMessage(1L, 0x0101, 5, 1, 1, 1, subframe(5))
            w.writeMarker(2L, MarkerKind.RIDER_TAP, "still here")
        }
        val bytes = out.toByteArray()
        // Rewrite the navigation message's type byte to one nothing knows. Its frame
        // length is unchanged, which is the whole mechanism.
        val typeIndex = LogFormat.HEADER_SIZE + 1
        bytes[typeIndex] = 0x7E
        val records = LogReader.open(ByteArrayInputStream(bytes)).records().toList()

        val unknown = records.filterIsInstance<LogRecord.Unknown>().single()
        assertEquals(0x7E, unknown.type)
        assertEquals("still here", records.filterIsInstance<LogRecord.Marker>().single().note)
    }
}
