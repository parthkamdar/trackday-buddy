package com.trackdaybuddy.format

import java.io.BufferedOutputStream
import java.io.Closeable
import java.io.File
import java.io.FileOutputStream
import java.io.OutputStream
import java.nio.ByteBuffer

/**
 * Appends raw records to a session log.
 *
 * **Not thread-safe by design.** Capture uses a single writer thread draining a bounded
 * queue (docs/11-engineering.md §3); adding synchronisation here would hide that
 * contract rather than enforce it.
 *
 * Nothing is transformed on the way in. If a value looks wrong, it is wrong on the
 * device, and we want to see that in the log rather than discover it was quietly fixed.
 */
public class LogWriter private constructor(
    private val out: OutputStream,
) : Closeable {

    /** Reused per record so steady-state capture allocates nothing. */
    private val scratch = ByteArray(LogFormat.MAX_FRAME_BYTES.coerceAtMost(8 * 1024))
    private val buf: ByteBuffer = ByteBuffer.wrap(scratch)

    public var recordsWritten: Long = 0L
        private set

    public var bytesWritten: Long = 0L
        private set

    init {
        out.write(LogFormat.MAGIC)
        out.write((LogFormat.FORMAT_VERSION ushr 8) and 0xFF)
        out.write(LogFormat.FORMAT_VERSION and 0xFF)
        out.write(0)
        out.write(0)
        out.write(ByteArray(LogFormat.RESERVED_SIZE))
        bytesWritten += LogFormat.HEADER_SIZE
    }

    public fun writeManifest(json: String) {
        val bytes = json.toByteArray(Charsets.UTF_8)
        beginVariable(RecordType.MANIFEST, bytes.size)
        buf.put(bytes)
        endFrame()
    }

    public fun writeAccel(tNanos: Long, xMps2: Float, yMps2: Float, zMps2: Float) {
        writeVec3(RecordType.ACCEL, tNanos, xMps2, yMps2, zMps2)
    }

    public fun writeGyro(tNanos: Long, xRadps: Float, yRadps: Float, zRadps: Float) {
        writeVec3(RecordType.GYRO, tNanos, xRadps, yRadps, zRadps)
    }

    public fun writeMag(tNanos: Long, xUt: Float, yUt: Float, zUt: Float) {
        writeVec3(RecordType.MAG, tNanos, xUt, yUt, zUt)
    }

    public fun writeBaro(tNanos: Long, pressureHpa: Float) {
        begin(RecordType.BARO)
        buf.putLong(tNanos).putFloat(pressureHpa)
        endFrame()
    }

    public fun writeGnssFix(
        tNanos: Long,
        latDeg: Double,
        lonDeg: Double,
        altM: Double,
        speedMps: Float,
        bearingDeg: Float,
        horizontalAccuracyM: Float,
        speedAccuracyMps: Float,
        bearingAccuracyDeg: Float,
        verticalAccuracyM: Float,
        satellitesUsed: Int,
    ) {
        begin(RecordType.GNSS_FIX)
        buf.putLong(tNanos)
            .putDouble(latDeg).putDouble(lonDeg).putDouble(altM)
            .putFloat(speedMps).putFloat(bearingDeg)
            .putFloat(horizontalAccuracyM).putFloat(speedAccuracyMps)
            .putFloat(bearingAccuracyDeg).putFloat(verticalAccuracyM)
            .put(satellitesUsed.coerceIn(0, 255).toByte())
        endFrame()
    }

    public fun writeGnssMeasurement(
        tNanos: Long,
        constellation: Int,
        svid: Int,
        cn0DbHz: Float,
        pseudorangeRateMps: Double,
        pseudorangeRateUncertaintyMps: Float,
        accumulatedDeltaRangeM: Double,
        adrState: Int,
        carrierFrequencyHz: Float,
    ) {
        begin(RecordType.GNSS_MEASUREMENT)
        buf.putLong(tNanos)
            .put(constellation.coerceIn(0, 255).toByte())
            .putShort(svid.coerceIn(0, Short.MAX_VALUE.toInt()).toShort())
            .putFloat(cn0DbHz)
            .putDouble(pseudorangeRateMps)
            .putFloat(pseudorangeRateUncertaintyMps)
            .putDouble(accumulatedDeltaRangeM)
            .put(adrState.coerceIn(0, 255).toByte())
            .putFloat(carrierFrequencyHz)
        endFrame()
    }

    public fun writeThermal(tNanos: Long, status: Int) {
        begin(RecordType.THERMAL)
        buf.putLong(tNanos).put(status.coerceIn(0, 255).toByte())
        endFrame()
    }

    public fun writeMarker(tNanos: Long, kind: MarkerKind, note: String = "") {
        val bytes = note.toByteArray(Charsets.UTF_8)
        beginVariable(RecordType.MARKER, 8 + 1 + bytes.size)
        buf.putLong(tNanos).put(kind.ordinal.toByte()).put(bytes)
        endFrame()
    }

    public fun writeCaptureError(tNanos: Long, kind: CaptureErrorKind, detail: String) {
        val bytes = detail.toByteArray(Charsets.UTF_8)
        beginVariable(RecordType.CAPTURE_ERROR, 8 + 1 + bytes.size)
        buf.putLong(tNanos).put(kind.ordinal.toByte()).put(bytes)
        endFrame()
    }

    public fun flush() {
        out.flush()
    }

    override fun close() {
        out.flush()
        out.close()
    }

    private fun writeVec3(type: Int, tNanos: Long, x: Float, y: Float, z: Float) {
        begin(type)
        buf.putLong(tNanos).putFloat(x).putFloat(y).putFloat(z)
        endFrame()
    }

    private fun begin(type: Int) {
        buf.clear()
        buf.put(type.toByte())
    }

    private fun beginVariable(type: Int, payloadSize: Int) {
        val needed = 1 + payloadSize
        require(needed <= scratch.size) {
            "record type $type is $needed bytes, over the ${scratch.size}-byte frame limit"
        }
        begin(type)
    }

    private fun endFrame() {
        val len = buf.position()
        Varint.write(out, len)
        out.write(scratch, 0, len)
        recordsWritten++
        bytesWritten += Varint.encodedSize(len) + len
    }

    public companion object {
        /** 64 KiB keeps syscalls rare at 500 Hz while bounding what a crash can lose. */
        private const val BUFFER_BYTES = 64 * 1024

        public fun create(file: File): LogWriter =
            LogWriter(BufferedOutputStream(FileOutputStream(file), BUFFER_BYTES))

        public fun create(out: OutputStream): LogWriter = LogWriter(out)
    }
}
