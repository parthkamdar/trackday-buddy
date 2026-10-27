package com.trackdaybuddy.format

/**
 * One record from a raw session log.
 *
 * Every timestamp is `SystemClock.elapsedRealtimeNanos()` on the capture device, exactly
 * as the sensor reported it — uncorrected, so that per-device latency calibration stays
 * a decision made downstream (docs/03-accuracy-playbook.md §7).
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
     * (docs/03-accuracy-playbook.md §1).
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
    ) : LogRecord

    /** A point of interest in the session timeline. */
    public data class Marker(
        override val tNanos: Long,
        val kind: MarkerKind,
        val note: String,
    ) : LogRecord

    /** Samples were lost. Never silent — see docs/10-product-spec.md. */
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
