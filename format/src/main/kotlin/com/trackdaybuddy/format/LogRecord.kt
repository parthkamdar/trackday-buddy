package com.trackdaybuddy.format

/**
 * One record from a raw session log.
 *
 * Every timestamp is `SystemClock.elapsedRealtimeNanos()` on the capture device, exactly
 * as the sensor reported it — uncorrected, so that per-device latency calibration stays
 * a decision made downstream (docs/03-accuracy-playbook.html §7).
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
     * (docs/03-accuracy-playbook.html §1).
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

    /** A point of interest in the session timeline. */
    public data class Marker(
        override val tNanos: Long,
        val kind: MarkerKind,
        val note: String,
    ) : LogRecord

    /** Samples were lost. Never silent — see docs/10-product-spec.html. */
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
 * The Android location provider a fix came from.
 *
 * Two of these are logged at once from log v3 onward, and the reason is a measurement
 * rather than a preference: at Aruani on 2026-11-01 our `GPS_PROVIDER` stream
 * under-read distance by 30-40 % while RaceChrono, on the same phone at the same
 * moment, agreed with the bike's odometer to within 4 %
 * (docs/17-first-trackday-rca.html §4). One candidate explanation is that it was not
 * reading `GPS_PROVIDER`. This enum is what lets the two be compared on one ride
 * instead of argued about.
 */
public enum class FixProvider(public val wire: Int) {
    /** `LocationManager.GPS_PROVIDER` — the raw GNSS solution, and every log before v3. */
    GNSS(0),

    /** `LocationManager.FUSED_PROVIDER` — GNSS blended with the phone's own sensors. */
    FUSED(1),

    /** A provider the log was written by a newer build that this one does not know. */
    UNKNOWN(255),

    ;

    public companion object {
        public fun fromWire(wire: Int): FixProvider =
            entries.firstOrNull { it.wire == wire } ?: UNKNOWN
    }
}
