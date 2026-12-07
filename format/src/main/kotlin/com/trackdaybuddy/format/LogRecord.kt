package com.trackdaybuddy.format

/**
 * One record from a raw session log.
 *
 * Every timestamp is `SystemClock.elapsedRealtimeNanos()` on the capture device, exactly
 * as the sensor reported it — uncorrected, so that per-device latency calibration stays
 * a decision made downstream (handbook/03-accuracy-playbook.html §7).
 */
public sealed interface LogRecord {
    /** Capture-device monotonic clock, nanoseconds. */
    public val tNanos: Long

    /** Session metadata and the device profile. Written first; may be rewritten at the end. */
    public data class Manifest(val json: String) : LogRecord {
        override val tNanos: Long get() = 0L
    }

    /** Specific force, device frame, m/s^2. Includes gravity. */
    public data class Accel(
        override val tNanos: Long,
        val xMps2: Float,
        val yMps2: Float,
        val zMps2: Float,
    ) : LogRecord

    /** Angular rate, device frame, rad/s. Uncalibrated — bias is a filter state. */
    public data class Gyro(
        override val tNanos: Long,
        val xRadps: Float,
        val yRadps: Float,
        val zRadps: Float,
    ) : LogRecord

    /** Magnetic field, device frame, microtesla. Logged, but a weak prior at best near an engine. */
    public data class Mag(
        override val tNanos: Long,
        val xUt: Float,
        val yUt: Float,
        val zUt: Float,
    ) : LogRecord

    /** Ambient pressure, hPa. The vertical channel we actually trust. */
    public data class Baro(
        override val tNanos: Long,
        val pressureHpa: Float,
    ) : LogRecord

    /**
     * The chipset's own position solution.
     *
     * [speedMps] is Doppler-derived and is an order of magnitude better than
     * differentiating [latDeg]/[lonDeg] — it is the primary channel, not the position
     * (handbook/03-accuracy-playbook.html §1).
     */
    public data class GnssFix(
        override val tNanos: Long,
        val latDeg: Double,
        val lonDeg: Double,
        val altM: Double,
        val speedMps: Float,
        val bearingDeg: Float,
        val horizontalAccuracyM: Float,
        val speedAccuracyMps: Float,
        val bearingAccuracyDeg: Float,
        val verticalAccuracyM: Float,
        val satellitesUsed: Int,
        /**
         * Which Android location provider produced this fix.
         *
         * Added in log v3 for ADR 0014. A v1 or v2 log carries no provider byte and
         * reads back as [FixProvider.GNSS], which is what those sessions were: a single
         * `GPS_PROVIDER` listener. Nothing downstream may assume one provider again.
         */
        val provider: FixProvider = FixProvider.GNSS,
    ) : LogRecord

    /**
     * One raw per-satellite measurement.
     *
     * [accumulatedDeltaRangeM] is carrier phase and is chipset-dependent; check
     * [adrState] before trusting it. [carrierFrequencyHz] distinguishes L1 from L5 —
     * L5 is markedly more multipath-resistant and should be weighted accordingly.
     */
    public data class GnssMeasurement(
        override val tNanos: Long,
        val constellation: Int,
        val svid: Int,
        val cn0DbHz: Float,
        val pseudorangeRateMps: Double,
        val pseudorangeRateUncertaintyMps: Float,
        val accumulatedDeltaRangeM: Double,
        val adrState: Int,
        val carrierFrequencyHz: Float,
    ) : LogRecord

    /** Android thermal status. Logged so we can prove whether throttling affected a session. */
    public data class Thermal(
        override val tNanos: Long,
        val status: Int,
        /**
         * How close the phone is to throttling, 0..1, or null in a v1 log.
         *
         * [status] is a step function that reads 0 right up until throttling has already
         * started. Headroom is the continuous warning, and it is the one worth watching
         * across four hours in the sun.
         */
        val headroom: Float? = null,
    ) : LogRecord

    /**
     * Where every satellite was in the sky at one epoch.
     *
     * Carrier phase tells us how far the range to a satellite changed. Turning that into
     * "which way did the motorcycle move" needs the direction to each satellite, and
     * this is where it comes from — the receiver has already computed it, so we log it
     * rather than decoding ephemeris ourselves.
     */
    public data class GnssStatus(
        override val tNanos: Long,
        val satellites: List<GnssSatellite>,
    ) : LogRecord

    public data class GnssSatellite(
        val constellation: Int,
        val svid: Int,
        /** Degrees clockwise from true north. */
        val azimuthDeg: Float,
        /** Degrees above the horizon. */
        val elevationDeg: Float,
        val cn0DbHz: Float,
        val usedInFix: Boolean,
        val hasEphemeris: Boolean,
        val hasAlmanac: Boolean,
    )

    /**
     * The receiver's clock at one measurement epoch.
     *
     * [hardwareClockDiscontinuityCount] matters more than it looks: when it changes, the
     * receiver's clock jumped, and accumulated phase either side of that jump cannot be
     * differenced. Missing it would produce a velocity spike that looks like riding.
     */
    public data class GnssClock(
        override val tNanos: Long,
        val timeNanos: Long,
        val fullBiasNanos: Long,
        val biasNanos: Double,
        val driftNanosPerSecond: Double,
        val hardwareClockDiscontinuityCount: Int,
        val leapSecond: Int,
        /** Bit flags: which of the optional fields the receiver actually reported. */
        val presentFields: Int,
    ) : LogRecord {
        public companion object {
            public const val HAS_FULL_BIAS: Int = 1 shl 0
            public const val HAS_BIAS: Int = 1 shl 1
            public const val HAS_DRIFT: Int = 1 shl 2
            public const val HAS_LEAP_SECOND: Int = 1 shl 3
        }

        public fun has(flag: Int): Boolean = presentFields and flag != 0
    }

    /**
     * One broadcast navigation message subframe, undecoded.
     *
     * **This is the record that makes our own velocity computable at all.** Carrier
     * phase and Doppler both measure the range rate between the receiver and a
     * satellite that is itself moving at about 3.87 km/s; separating the motorcycle's
     * motion from the satellite's needs the satellite's velocity, and that comes from
     * the ephemeris carried in these messages. Logging azimuth and elevation
     * ([GnssSatellite]) gives the direction to each satellite but not its velocity,
     * which is why [GnssSatellite.hasEphemeris] — a boolean saying the receiver holds
     * one — was never a substitute. See [LogFormat.FORMAT_VERSION].
     *
     * [data] is `GnssNavigationMessage.getData()` byte for byte. Not decoded here: the
     * logger writes raw only (ADR 0002), so a decoder that turns out to be wrong can be
     * fixed without re-riding.
     *
     * @param type the platform's message type, which encodes constellation and message
     *   family (for example GPS L1 C/A). Negative means the receiver did not say.
     * @param status whether the receiver believes the parity check passed. A message
     *   with a failed status is logged anyway — a decoder downstream decides what to do
     *   with it, and a message we discarded at capture is a message we cannot revisit.
     */
    public class GnssNavigationMessage(
        override val tNanos: Long,
        public val type: Int,
        public val svid: Int,
        public val messageId: Int,
        public val submessageId: Int,
        public val status: Int,
        public val data: ByteArray,
    ) : LogRecord {
        // Hand-written rather than a data class: a data class over a ByteArray compares
        // the array by identity, so two records holding the same subframe would read as
        // different. Every other record here is a data class and is compared by value in
        // round-trip tests; this one has to behave the same way or the round-trip test
        // passes for the wrong reason.
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            if (other !is GnssNavigationMessage) return false
            return tNanos == other.tNanos &&
                type == other.type &&
                svid == other.svid &&
                messageId == other.messageId &&
                submessageId == other.submessageId &&
                status == other.status &&
                data.contentEquals(other.data)
        }

        override fun hashCode(): Int {
            var result = tNanos.hashCode()
            result = 31 * result + type
            result = 31 * result + svid
            result = 31 * result + messageId
            result = 31 * result + submessageId
            result = 31 * result + status
            result = 31 * result + data.contentHashCode()
            return result
        }

        override fun toString(): String =
            "GnssNavigationMessage(tNanos=$tNanos, type=$type, svid=$svid, " +
                "messageId=$messageId, submessageId=$submessageId, status=$status, " +
                "data=${data.size} bytes)"

        public companion object {
            /** `GnssNavigationMessage.STATUS_PARITY_PASSED`. */
            public const val STATUS_PARITY_PASSED: Int = 1 shl 0

            /** `GnssNavigationMessage.STATUS_PARITY_REBUILT`. */
            public const val STATUS_PARITY_REBUILT: Int = 1 shl 1
        }
    }

    /** A point of interest in the session timeline. */
    public data class Marker(
        override val tNanos: Long,
        val kind: MarkerKind,
        val note: String,
    ) : LogRecord

    /** Samples were lost. Never silent — see handbook/10-product-spec.html. */
    public data class CaptureError(
        override val tNanos: Long,
        val kind: CaptureErrorKind,
        val detail: String,
    ) : LogRecord

    /** A record type this build does not know. Preserved so replay can report it. */
    public data class Unknown(
        override val tNanos: Long,
        val type: Int,
        val payloadSize: Int,
    ) : LogRecord
}


/**
 * Which fix stream a fix came from.
 *
 * Named for the provider because that is all it distinguished at first, and kept that
 * way deliberately: this byte is the one mechanism for telling the streams in a log
 * apart, and a second parallel mechanism beside it would be a second definition of what
 * a stream is. It now separates *request forms* as well as providers, which is the same
 * question — "which of the things we asked for produced this fix" — and `tdb providers`
 * needs no change to show a new one.
 *
 * Several of these are logged at once, and the reason is a measurement rather than a
 * preference. At Aruani on 2026-11-01 our `GPS_PROVIDER` stream under-read distance by
 * 30-40 % while RaceChrono agreed with the bike's odometer to within 4 %
 * (handbook/17-first-trackday-rca.html §4). ADR 0014 excluded the fused provider on the
 * 2026-11-06 road ride. What it could not exclude is the *form of the request*: our own
 * elimination of that rested on "two apps on one phone", and there were two phones
 * (handbook/18-what-the-competitors-do.html §8.4, B6), so it is a live candidate again.
 */
public enum class FixProvider(public val wire: Int) {
    /**
     * `LocationManager.GPS_PROVIDER`, asked for with the API 31
     * `LocationRequest.Builder`, and every log before v3.
     *
     * This is the stream the whole pipeline consumes. Everything else in this enum is a
     * cross-check against it.
     */
    GNSS(0),

    /** `LocationManager.FUSED_PROVIDER` — GNSS blended with the phone's own sensors. */
    FUSED(1),

    /**
     * `LocationManager.GPS_PROVIDER`, asked for with the legacy
     * `requestLocationUpdates(provider, 0L, 0f, listener, looper)`.
     *
     * The same provider as [GNSS] and a different request. RaceChrono uses this call at
     * all three of its sites and never references `LocationRequest` anywhere in its DEX
     * (handbook/18-what-the-competitors-do.html §8.3, answer 4), and it gets a fix rate we
     * do not. Whether the framework treats the two forms differently is not an APK
     * question and cannot be read out of one — only a ride with both registered at once
     * answers it, and the readout is **fix rate and median satellites used**, not
     * distance.
     *
     * Note the two forms also differ in where the callback lands: [GNSS] passes a
     * direct executor, so the listener runs on the delivering thread, while this one
     * passes the capture worker's looper as the pre-31 path always did. That difference
     * rides along with the request form rather than being separated from it, because
     * separating them would need four streams to answer a question two can.
     */
    GNSS_LEGACY_REQUEST(2),

    /** A stream in a log written by a newer build that this one does not know. */
    UNKNOWN(255),

    ;

    public companion object {
        public fun fromWire(wire: Int): FixProvider =
            entries.firstOrNull { it.wire == wire } ?: UNKNOWN
    }
}
