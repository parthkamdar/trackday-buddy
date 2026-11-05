package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.CaptureErrorKind
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.SessionManifest

/**
 * What a raw log actually contains, measured rather than assumed.
 *
 * This is the Phase 0 gate: capture a real ride, replay it, and read off whether the
 * device gave us what the device profile claimed. It stays useful afterwards — the
 * debrief surfaces [integrity] so a session with dropped samples is never quietly
 * presented as sound (docs/10-product-spec.html, non-functional requirements).
 */
public data class SessionSummary(
    val manifest: SessionManifest?,
    val durationSeconds: Double,
    val channels: List<ChannelStats>,
    val gnss: GnssObservations,
    val integrity: IntegrityReport,
    val markers: List<LogRecord.Marker>,
    val unknownRecordTypes: Map<Int, Int>,
    /**
     * How many thermal samples arrived at each Android thermal status, worst status last.
     * A long session that never leaves status 0 is a session the phone could sustain; one
     * that reaches 2 was being throttled while it recorded, and every rate above is suspect.
     */
    val thermalStatusCounts: Map<Int, Long>,
    /** Whether this session carries what raw-GNSS processing needs. */
    val rawProcessing: RawProcessingReadiness = RawProcessingReadiness(),
    /** Closest the phone came to throttling, 0..1, or null in a log that predates it. */
    val minThermalHeadroom: Double? = null,
)

/**
 * Whether a session can support carrier-phase processing at all.
 *
 * Worth reporting prominently, because the answer cannot be fixed afterwards. Carrier
 * phase gives the change in range to each satellite; turning that into motion needs the
 * direction to each satellite and a continuous receiver clock. A session missing either
 * is permanently limited to what the chipset's own position solution offers, and no
 * amount of later work recovers it.
 */
public data class RawProcessingReadiness(
    val satelliteGeometry: Boolean = false,
    val receiverClock: Boolean = false,
    val carrierPhase: Boolean = false,
    val maxSatellitesVisible: Int = 0,
    /** Each one breaks phase continuity either side of it. */
    val clockDiscontinuities: Int = 0,
) {
    public val isReady: Boolean get() = satelliteGeometry && receiverClock && carrierPhase

    public val missing: List<String>
        get() = buildList {
            if (!carrierPhase) add("carrier phase (ADR)")
            if (!satelliteGeometry) add("satellite azimuth/elevation")
            if (!receiverClock) add("receiver clock")
        }
}

/**
 * Per-channel timing. [medianRateHz] is what the sensor really delivered, which is
 * routinely not what was requested.
 */
public data class ChannelStats(
    val channel: String,
    val count: Long,
    /**
     * Distinct timestamps. For per-satellite GNSS measurements this is the number of
     * epochs, which is the meaningful rate — [count] counts one record per satellite
     * per epoch and would make a healthy 1 Hz chipset look like 8 Hz.
     */
    val epochCount: Long,
    val firstTNanos: Long,
    val lastTNanos: Long,
    /** Epochs per second. Duplicate timestamps within an epoch do not inflate it. */
    val medianRateHz: Double,
    /**
     * Spread of inter-sample intervals, as a fraction of the median interval. High
     * jitter degrades the filter even when the mean rate looks fine, so it is reported
     * separately rather than hidden inside an average.
     */
    val jitterRatio: Double,
    /**
     * Longest gap between consecutive samples. Reported next to [jitterRatio] because
     * the two say different things: real capture on a Note 10 shows an interquartile
     * range of 0.1 us (jitter reads 0.0%) while still producing occasional intervals
     * of 2.4x the median. A filter cares about that tail; a median does not show it.
     */
    val maxIntervalSeconds: Double,
    /** Intervals longer than [GAP_FACTOR] times the median — dropped samples or a stall. */
    val gaps: List<Gap>,
) {
    public val durationSeconds: Double get() = (lastTNanos - firstTNanos) / 1e9

    public companion object {
        public const val GAP_FACTOR: Double = 5.0
    }
}

public data class Gap(val startTNanos: Long, val durationSeconds: Double)

/** What the GNSS chipset actually produced, as opposed to what it advertises. */
public data class GnssObservations(
    val fixCount: Long,
    val measurementCount: Long,
    val medianFixRateHz: Double,
    val medianMeasurementRateHz: Double,
    val constellationsSeen: Set<Int>,
    val carrierFrequenciesHz: Set<Long>,
    val dualFrequency: Boolean,
    /** True only if at least one measurement carried a usable accumulated delta range. */
    val accumulatedDeltaRangeSeen: Boolean,
    val maxSatellitesUsed: Int,
    val medianHorizontalAccuracyM: Double?,
    val medianSpeedAccuracyMps: Double?,
)

/**
 * Whether this session can be trusted.
 *
 * [isClean] is deliberately strict: any dropped sample, any truncation, any capture
 * error means the answer is no. A session that fails this is still processable, but the
 * debrief must say so.
 */
public data class IntegrityReport(
    val truncated: Boolean,
    val captureErrors: List<CaptureErrorSummary>,
    val totalRecords: Long,
    val outOfOrderTimestamps: Long,
) {
    public val isClean: Boolean
        get() = !truncated && captureErrors.isEmpty() && outOfOrderTimestamps == 0L
}

public data class CaptureErrorSummary(
    val kind: CaptureErrorKind,
    val count: Int,
    val firstDetail: String,
)
