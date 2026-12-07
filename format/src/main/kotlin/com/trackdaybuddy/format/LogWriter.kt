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
 * queue (handbook/11-engineering.html §3); adding synchronisation here would hide that
 * contract rather than enforce it.
 *
 * Nothing is transformed on the way in. If a value looks wrong, it is wrong on the
 * device, and we want to see that in the log rather than discover it was quietly fixed.
 */
public class LogWriter private constructor(
    private val out: OutputStream,
) : Closeable {

    /**
     * Reused per record so steady-state capture allocates nothing.
     *
     * Sized for the records that repeat — an IMU sample is 21 bytes and the largest
     * satellite epoch a little over 2 KiB — and grown on demand for the ones that do
     * not. Until 2026-10-29 this was a hard cap instead, which meant the writer
     * rejected frames the reader would happily have read: see
     * [LogFormat.MAX_FRAME_BYTES] and RealProfileManifestTest.
     */
    private var scratch = ByteArray(INITIAL_SCRATCH_BYTES)
    private var buf: ByteBuffer = ByteBuffer.wrap(scratch)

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
        /**
         * No default, deliberately.
         *
         * It had one for about an hour, and in that hour a fused fix reached the queue,
         * was dropped back to GNSS by the writer's dispatch, and the comparison the
         * whole change exists for silently measured nothing. A default here means
         * "whatever the caller forgot", and what is forgotten at a writer is lost for
         * good: the log is the only copy. Every caller states which provider it has.
         */
        provider: FixProvider,
    ) {
        begin(RecordType.GNSS_FIX)
        buf.putLong(tNanos)
            .putDouble(latDeg).putDouble(lonDeg).putDouble(altM)
            .putFloat(speedMps).putFloat(bearingDeg)
            .putFloat(horizontalAccuracyM).putFloat(speedAccuracyMps)
            .putFloat(bearingAccuracyDeg).putFloat(verticalAccuracyM)
            .put(satellitesUsed.coerceIn(0, 255).toByte())
            .put(provider.wire.toByte())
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

    public fun writeThermal(tNanos: Long, status: Int, headroom: Float) {
        begin(RecordType.THERMAL)
        buf.putLong(tNanos).put(status.coerceIn(0, 255).toByte()).putFloat(headroom)
        endFrame()
    }

    /**
     * One record per epoch, holding every satellite the receiver can see.
     *
     * Written as a single frame rather than one per satellite so that an epoch is
     * atomic: a half-written sky is worse than none, because the geometry would be
     * solved from a subset without anything saying so.
     */
    public fun writeGnssStatus(tNanos: Long, satellites: List<LogRecord.GnssSatellite>) {
        val count = satellites.size.coerceAtMost(MAX_SATELLITES)
        beginVariable(RecordType.GNSS_STATUS, 8 + 2 + count * SATELLITE_BYTES)
        buf.putLong(tNanos).putShort(count.toShort())
        for (i in 0 until count) {
            val sv = satellites[i]
            var flags = 0
            if (sv.usedInFix) flags = flags or 0x01
            if (sv.hasEphemeris) flags = flags or 0x02
            if (sv.hasAlmanac) flags = flags or 0x04
            buf.put(sv.constellation.coerceIn(0, 255).toByte())
                .putShort(sv.svid.coerceIn(0, Short.MAX_VALUE.toInt()).toShort())
                .putFloat(sv.azimuthDeg)
                .putFloat(sv.elevationDeg)
                .putFloat(sv.cn0DbHz)
                .put(flags.toByte())
        }
        endFrame()
    }

    public fun writeGnssClock(
        tNanos: Long,
        timeNanos: Long,
        fullBiasNanos: Long,
        biasNanos: Double,
        driftNanosPerSecond: Double,
        hardwareClockDiscontinuityCount: Int,
        leapSecond: Int,
        presentFields: Int,
    ) {
        begin(RecordType.GNSS_CLOCK)
        buf.putLong(tNanos)
            .putLong(timeNanos)
            .putLong(fullBiasNanos)
            .putDouble(biasNanos)
            .putDouble(driftNanosPerSecond)
            .putInt(hardwareClockDiscontinuityCount)
            .putInt(leapSecond)
            .putInt(presentFields)
        endFrame()
    }

    /**
     * One navigation message subframe, bytes unchanged.
     *
     * The payload is small — a GPS L1 C/A subframe is 40 bytes — and arrives a few
     * times a second at most, so this costs little. What it buys is in
     * [LogFormat.FORMAT_VERSION]: without it there is no satellite velocity, and
     * without satellite velocity neither Doppler nor carrier phase can be inverted for
     * the motorcycle's own velocity.
     *
     * A message longer than [MAX_NAV_MESSAGE_BYTES] is truncated rather than dropped,
     * and the length written is the length stored, so a reader never has to guess. No
     * constellation we have seen comes close; the bound exists so one malformed message
     * cannot overrun a frame.
     */
    public fun writeGnssNavigationMessage(
        tNanos: Long,
        type: Int,
        svid: Int,
        messageId: Int,
        submessageId: Int,
        status: Int,
        data: ByteArray,
    ) {
        val length = data.size.coerceAtMost(MAX_NAV_MESSAGE_BYTES)
        beginVariable(RecordType.GNSS_NAV_MESSAGE, 8 + 4 + 2 + 2 + 2 + 2 + 2 + length)
        buf.putLong(tNanos)
            .putInt(type)
            .putShort(svid.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            .putShort(messageId.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort())
            .putShort(
                submessageId.coerceIn(Short.MIN_VALUE.toInt(), Short.MAX_VALUE.toInt()).toShort(),
            )
            .putShort(status.coerceIn(0, Short.MAX_VALUE.toInt()).toShort())
            .putShort(length.toShort())
            .put(data, 0, length)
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

    /**
     * Starts a record whose length is not known until it is built.
     *
     * The only limit is the format's own, the one [LogReader] enforces on the way back
     * in. A writer that refuses what the reader accepts is not a smaller limit, it is a
     * second and undocumented definition of the format, and the way it announces itself
     * is a thread dying on a record that was always legal.
     */
    private fun beginVariable(type: Int, payloadSize: Int) {
        val needed = 1 + payloadSize
        require(needed <= LogFormat.MAX_FRAME_BYTES) {
            "record type $type is $needed bytes, over the " +
                "${LogFormat.MAX_FRAME_BYTES}-byte format limit"
        }
        if (needed > scratch.size) {
            scratch = ByteArray(needed.coerceAtLeast(scratch.size * 2))
            buf = ByteBuffer.wrap(scratch)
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
        /** 16 bytes each: constellation, svid, azimuth, elevation, C/N0, flags. */
        private const val SATELLITE_BYTES = 16

        /** Comfortably above any real sky; bounds the frame so one epoch cannot overrun. */
        private const val MAX_SATELLITES = 128

        /**
         * A GPS L1 C/A subframe is 40 bytes and GLONASS a string of 11; 1 KiB is far
         * above anything the platform reports. Here so a malformed length cannot grow
         * one frame without bound, not as a judgement about any constellation.
         */
        private const val MAX_NAV_MESSAGE_BYTES = 1024

        /**
         * Enough for every record that repeats, so steady-state capture never grows it.
         * A full 128-satellite epoch is 2 KiB; an IMU sample is 21 bytes.
         */
        private const val INITIAL_SCRATCH_BYTES = 8 * 1024

        /** 64 KiB keeps syscalls rare at 500 Hz while bounding what a crash can lose. */
        private const val BUFFER_BYTES = 64 * 1024

        public fun create(file: File): LogWriter =
            LogWriter(BufferedOutputStream(FileOutputStream(file), BUFFER_BYTES))

        public fun create(out: OutputStream): LogWriter = LogWriter(out)
    }
}
