package com.trackdaybuddy.format

import java.io.BufferedInputStream
import java.io.Closeable
import java.io.EOFException
import java.io.File
import java.io.FileInputStream
import java.io.IOException
import java.io.InputStream
import java.nio.ByteBuffer

/** Thrown when a file is not a tdblog at all, as opposed to one that was cut short. */
public class LogFormatException(message: String) : IOException(message)

/**
 * Reads a raw session log.
 *
 * Two deliberate behaviours, both from handbook/10-product-spec.html's crash-safety
 * requirement:
 *  - A truncated final frame ends iteration cleanly and sets [truncated]. Every complete
 *    record before it is still returned. You do not get that session back, so we salvage
 *    everything up to the cut.
 *  - An unrecognised record type is returned as [LogRecord.Unknown] rather than throwing,
 *    so a log written by a newer build still replays here.
 */
public class LogReader private constructor(
    private val input: InputStream,
) : Closeable {

    public val formatVersion: Int
    public val flags: Int

    /** True if the file ended mid-frame — a crash, a dead battery, or a kill. */
    public var truncated: Boolean = false
        private set

    public var recordsRead: Long = 0L
        private set

    init {
        val header = ByteArray(LogFormat.HEADER_SIZE)
        val n = input.readFully(header, header.size)
        if (n < LogFormat.HEADER_SIZE) {
            throw LogFormatException("file is shorter than a ${LogFormat.HEADER_SIZE}-byte header")
        }
        if (!header.copyOfRange(0, 8).contentEquals(LogFormat.MAGIC)) {
            throw LogFormatException("bad magic — not a ${LogFormat.FILE_EXTENSION} file")
        }
        formatVersion = ((header[8].toInt() and 0xFF) shl 8) or (header[9].toInt() and 0xFF)
        flags = ((header[10].toInt() and 0xFF) shl 8) or (header[11].toInt() and 0xFF)
        if (formatVersion > LogFormat.FORMAT_VERSION) {
            throw LogFormatException(
                "log format v$formatVersion is newer than this build understands " +
                    "(v${LogFormat.FORMAT_VERSION})",
            )
        }
    }

    /** Single-pass sequence. Can only be consumed once. */
    public fun records(): Sequence<LogRecord> = generateSequence { readNext() }

    private fun readNext(): LogRecord? {
        val len = try {
            Varint.read(input)
        } catch (_: EOFException) {
            truncated = true
            return null
        }
        if (len < 0) return null
        if (len == 0 || len > LogFormat.MAX_FRAME_BYTES) {
            throw LogFormatException("implausible frame length $len at record $recordsRead")
        }

        val frame = ByteArray(len)
        val got = input.readFully(frame, len)
        if (got < len) {
            truncated = true
            return null
        }

        recordsRead++
        val buf = ByteBuffer.wrap(frame)
        val type = buf.get().toInt() and 0xFF
        return try {
            decode(type, buf, len)
        } catch (_: java.nio.BufferUnderflowException) {
            // A well-formed frame whose payload is shorter than its type demands: the
            // frame is intact but its contents are not what we expect, so report rather
            // than guess.
            throw LogFormatException("short payload for record type 0x${type.toString(16)}")
        }
    }

    private fun decode(type: Int, buf: ByteBuffer, frameLen: Int): LogRecord = when (type) {
        RecordType.MANIFEST -> {
            val bytes = ByteArray(buf.remaining())
            buf.get(bytes)
            LogRecord.Manifest(String(bytes, Charsets.UTF_8))
        }

        RecordType.ACCEL ->
            LogRecord.Accel(buf.long, buf.float, buf.float, buf.float)

        RecordType.GYRO ->
            LogRecord.Gyro(buf.long, buf.float, buf.float, buf.float)

        RecordType.MAG ->
            LogRecord.Mag(buf.long, buf.float, buf.float, buf.float)

        RecordType.BARO ->
            LogRecord.Baro(buf.long, buf.float)

        RecordType.GNSS_FIX -> LogRecord.GnssFix(
            tNanos = buf.long,
            latDeg = buf.double,
            lonDeg = buf.double,
            altM = buf.double,
            speedMps = buf.float,
            bearingDeg = buf.float,
            horizontalAccuracyM = buf.float,
            speedAccuracyMps = buf.float,
            bearingAccuracyDeg = buf.float,
            verticalAccuracyM = buf.float,
            satellitesUsed = buf.get().toInt() and 0xFF,
            // v1 and v2 carry no provider byte. Same reasoning as THERMAL above: those
            // sessions were a single GPS_PROVIDER listener, which is exactly what
            // FixProvider.GNSS means, so the default is the truth rather than a guess.
            provider = if (buf.remaining() >= 1) {
                FixProvider.fromWire(buf.get().toInt() and 0xFF)
            } else {
                FixProvider.GNSS
            },
        )

        RecordType.GNSS_MEASUREMENT -> LogRecord.GnssMeasurement(
            tNanos = buf.long,
            constellation = buf.get().toInt() and 0xFF,
            svid = buf.short.toInt(),
            cn0DbHz = buf.float,
            pseudorangeRateMps = buf.double,
            pseudorangeRateUncertaintyMps = buf.float,
            accumulatedDeltaRangeM = buf.double,
            adrState = buf.get().toInt() and 0xFF,
            carrierFrequencyHz = buf.float,
        )

        // v1 thermal carried status alone. Branching on the file's own version is what
        // the version field is for, and it means the two committed v1 fixtures keep
        // reading rather than being regenerated or abandoned.
        RecordType.THERMAL -> {
            val t = buf.long
            val status = buf.get().toInt() and 0xFF
            val headroom = if (buf.remaining() >= 4) buf.float else null
            LogRecord.Thermal(t, status, headroom)
        }

        RecordType.GNSS_STATUS -> {
            val t = buf.long
            val count = buf.short.toInt() and 0xFFFF
            val satellites = ArrayList<LogRecord.GnssSatellite>(count)
            repeat(count) {
                val constellation = buf.get().toInt() and 0xFF
                val svid = buf.short.toInt()
                val azimuth = buf.float
                val elevation = buf.float
                val cn0 = buf.float
                val flags = buf.get().toInt() and 0xFF
                satellites += LogRecord.GnssSatellite(
                    constellation = constellation,
                    svid = svid,
                    azimuthDeg = azimuth,
                    elevationDeg = elevation,
                    cn0DbHz = cn0,
                    usedInFix = flags and 0x01 != 0,
                    hasEphemeris = flags and 0x02 != 0,
                    hasAlmanac = flags and 0x04 != 0,
                )
            }
            LogRecord.GnssStatus(t, satellites)
        }

        RecordType.GNSS_CLOCK -> LogRecord.GnssClock(
            tNanos = buf.long,
            timeNanos = buf.long,
            fullBiasNanos = buf.long,
            biasNanos = buf.double,
            driftNanosPerSecond = buf.double,
            hardwareClockDiscontinuityCount = buf.int,
            leapSecond = buf.int,
            presentFields = buf.int,
        )

        // v4. Length-prefixed payload rather than "the rest of the frame", so a later
        // version can append a field after it without this decode silently swallowing
        // the new field as navigation-message bytes.
        RecordType.GNSS_NAV_MESSAGE -> {
            val t = buf.long
            val type = buf.int
            val svid = buf.short.toInt()
            val messageId = buf.short.toInt()
            val submessageId = buf.short.toInt()
            val status = buf.short.toInt() and 0xFFFF
            val length = buf.short.toInt() and 0xFFFF
            if (length > buf.remaining()) {
                throw LogFormatException(
                    "navigation message claims $length bytes but the frame holds " +
                        "${buf.remaining()}",
                )
            }
            val data = ByteArray(length).also { buf.get(it) }
            LogRecord.GnssNavigationMessage(
                tNanos = t,
                type = type,
                svid = svid,
                messageId = messageId,
                submessageId = submessageId,
                status = status,
                data = data,
            )
        }

        RecordType.MARKER -> {
            val t = buf.long
            val kind = MarkerKind.fromOrdinal(buf.get().toInt() and 0xFF)
            val note = ByteArray(buf.remaining()).also { buf.get(it) }
            LogRecord.Marker(t, kind, String(note, Charsets.UTF_8))
        }

        RecordType.CAPTURE_ERROR -> {
            val t = buf.long
            val kind = CaptureErrorKind.fromOrdinal(buf.get().toInt() and 0xFF)
            val detail = ByteArray(buf.remaining()).also { buf.get(it) }
            LogRecord.CaptureError(t, kind, String(detail, Charsets.UTF_8))
        }

        // Forward compatibility: the frame length told us how to skip it, and we already
        // consumed it. Report it so replay can say "this log has records I don't know".
        else -> LogRecord.Unknown(tNanos = 0L, type = type, payloadSize = frameLen - 1)
    }

    override fun close() {
        input.close()
    }

    public companion object {
        public fun open(file: File): LogReader =
            LogReader(BufferedInputStream(FileInputStream(file), 64 * 1024))

        public fun open(input: InputStream): LogReader = LogReader(input)
    }
}

/**
 * Fill [into] with up to [count] bytes, returning how many arrived.
 *
 * This is `InputStream.readNBytes(byte[], int, int)`, which we used until it threw
 * `NoSuchMethodError` on the primary capture device. **It is Java 9; Android did not
 * get it until API 33, and the Note 10 is API 31.** It compiled, every JVM test
 * passed, and reading a session on the phone had never once worked
 * (ADR 0009).
 *
 * A single `read` is not a substitute: it is allowed to return fewer bytes than asked
 * for at any time, and on a 34 MB file over a `BufferedInputStream` it regularly does.
 * Looping until the stream is exhausted is the whole point.
 */
private fun java.io.InputStream.readFully(into: ByteArray, count: Int): Int {
    var filled = 0
    while (filled < count) {
        val n = read(into, filled, count - filled)
        if (n < 0) break
        filled += n
    }
    return filled
}
