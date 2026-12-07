package com.trackdaybuddy.format

/**
 * The on-disk raw session log ("tdblog").
 *
 * Design constraints, from handbook/00-principles.html and handbook/11-engineering.html:
 *  - The logger writes **raw only**. Nothing here is smoothed, corrected or converted.
 *    Timestamps are exactly what the sensor reported.
 *  - A session interrupted by a crash or a dead battery must still be fully processable
 *    up to the interruption, so the reader tolerates a truncated final frame.
 *  - A v1 log must still be readable by v3 code, so unknown record types are skipped
 *    using the frame length rather than treated as corruption.
 *
 * Layout:
 *
 *     header  : magic[8] "TDBLOG\0\0" | formatVersion u16 | flags u16 | reserved[20]
 *     frames  : repeated { varint frameLen | recordType u8 | payload[frameLen-1] }
 *
 * All multi-byte scalars are big-endian. `frameLen` counts the type byte plus payload.
 *
 * Rationale for a hand-rolled container rather than protobuf: see
 * handbook/decisions/0002-raw-log-format.html.
 */
public object LogFormat {
    public val MAGIC: ByteArray = byteArrayOf(
        'T'.code.toByte(), 'D'.code.toByte(), 'B'.code.toByte(), 'L'.code.toByte(),
        'O'.code.toByte(), 'G'.code.toByte(), 0, 0,
    )

    /**
     * 1 — the original set.
     * 2 — adds GNSS_STATUS and GNSS_CLOCK, and a headroom field on THERMAL.
     * 3 — adds a provider byte to GNSS_FIX, so more than one location provider can be
     *     recorded in one session and compared afterwards.
     * 4 — adds GNSS_NAV_MESSAGE: the broadcast navigation message as the receiver
     *     handed it to us, undecoded.
     *
     * Each bump is the same class of reason — something the session needs in order to
     * answer a question later, which cannot be reconstructed from what was recorded.
     * v2 was carrier phase being useless without satellite geometry and a receiver
     * clock. v3 was a fix that does not say which provider produced it
     * (handbook/17-first-trackday-rca.html §4).
     *
     * **v4 is satellite velocity, and it is the one that blocks the whole raw-GNSS
     * path.** The Doppler observation equation is
     * `rangeRate = lineOfSight . (vReceiver - vSatellite) + c * (driftReceiver -
     * driftSatellite)`. We already log the line of sight (GNSS_STATUS azimuth and
     * elevation) and the receiver's own drift (GNSS_CLOCK), but not `vSatellite`.
     * A GPS satellite travels at about 3.87 km/s and its line-of-sight range rate
     * reaches +/-800 m/s, roughly sixty times a motorcycle's 13.5 m/s, so the
     * satellite's own motion dominates the observation and the equation cannot be
     * inverted without it. TDCP has the same dependency. Satellite velocity comes from
     * the ephemeris, and the only ephemeris the platform will give us is the raw
     * navigation message. The `hasEphemeris` flag on GNSS_STATUS says the receiver
     * holds one; it does not say what it is.
     *
     * Older logs read back unchanged; see LogReader.
     */
    public const val FORMAT_VERSION: Int = 4
    public const val HEADER_SIZE: Int = 32
    public const val RESERVED_SIZE: Int = 20

    /** Guards against a corrupt length prefix being read as a gigabyte allocation. */
    public const val MAX_FRAME_BYTES: Int = 1 shl 20

    public const val FILE_EXTENSION: String = "tdblog"
}

/**
 * Record type tags. Values are permanent: never reuse or renumber one.
 * Grouped by decade so related types stay together as the set grows.
 */
public object RecordType {
    public const val MANIFEST: Int = 0x01

    public const val ACCEL: Int = 0x10
    public const val GYRO: Int = 0x11
    public const val MAG: Int = 0x12
    public const val BARO: Int = 0x13

    public const val GNSS_FIX: Int = 0x20
    public const val GNSS_MEASUREMENT: Int = 0x21

    /** v2. Per-satellite azimuth and elevation: the geometry that makes TDCP possible. */
    public const val GNSS_STATUS: Int = 0x22

    /** v2. The receiver's own clock, without which phase measurements cannot be aligned. */
    public const val GNSS_CLOCK: Int = 0x23

    /**
     * v4. One broadcast navigation message subframe, exactly as the receiver reported
     * it, undecoded.
     *
     * This is the ephemeris, and the ephemeris is satellite position and velocity.
     * Without it neither Doppler nor carrier phase can be inverted for the receiver's
     * own velocity — see [LogFormat.FORMAT_VERSION]. Stored raw rather than decoded
     * because the logger writes raw only (ADR 0002): the decode is a derived value and
     * belongs downstream, where it can be fixed without re-riding.
     */
    public const val GNSS_NAV_MESSAGE: Int = 0x24

    public const val THERMAL: Int = 0x30
    public const val MARKER: Int = 0x31
    public const val CAPTURE_ERROR: Int = 0x32
}

/** What a [LogRecord.Marker] marks. */
public enum class MarkerKind {
    SESSION_START,
    SESSION_END,
    CALIBRATION_STATIC_BEGIN,
    CALIBRATION_STATIC_END,
    CALIBRATION_STRAIGHT_BEGIN,
    CALIBRATION_STRAIGHT_END,
    RIDER_TAP,
    UNKNOWN,
    ;

    public companion object {
        public fun fromOrdinal(i: Int): MarkerKind = entries.getOrElse(i) { UNKNOWN }
    }
}

/**
 * Why a capture error was recorded. Any of these means samples were lost, which the
 * debrief must surface rather than hide (handbook/10-product-spec.html, non-functional
 * requirements).
 */
public enum class CaptureErrorKind {
    BUFFER_OVERRUN,
    WRITE_FAILURE,
    SENSOR_UNAVAILABLE,
    GNSS_UNAVAILABLE,
    UNKNOWN,
    ;

    public companion object {
        public fun fromOrdinal(i: Int): CaptureErrorKind = entries.getOrElse(i) { UNKNOWN }
    }
}
