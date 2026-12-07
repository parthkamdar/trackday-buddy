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
 * presented as sound (handbook/10-product-spec.html, non-functional requirements).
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
 * Whether a session can support raw-GNSS processing at all.
 *
 * Worth reporting prominently, because the answer cannot be fixed afterwards: no amount
 * of later work puts into a file what the recording never captured.
 *
 * **This said yes for eighteen months of sessions and was wrong, twice over.** Until
 * 2026-11-06 the verdict was `satelliteGeometry && receiverClock && carrierPhase`, and
 * `tdb inspect` printed "available (ADR valid) - TDCP velocity is on the table" over
 * every session we hold. Both halves were false:
 *
 *  - **It never checked for ephemeris.** Carrier phase and Doppler both measure range
 *    rate against a satellite travelling at about 3.87 km/s; separating the
 *    motorcycle's motion from the satellite's needs the satellite's velocity, which
 *    comes from the ephemeris and from nothing else we log. Azimuth and elevation give
 *    direction, not velocity. No session recorded before log v4 carries a navigation
 *    message, so for every one of them the honest verdict is no.
 *  - **Carrier phase was one boolean OR'd over a whole session.** The summarizer set it
 *    on the first measurement whose ADR state was valid and whose range was non-zero,
 *    and never reconsidered — so one good measurement anywhere in seventeen minutes
 *    satisfied it. The requirement is phase *continuity*, which a boolean cannot
 *    express, so [carrierPhase] is now a measurement and not a claim.
 */
public data class RawProcessingReadiness(
    val satelliteGeometry: Boolean = false,
    val receiverClock: Boolean = false,
    /**
     * The satellite ephemeris, as broadcast navigation messages logged in this session.
     *
     * Log v4 and later. A log that predates it holds none, and that is permanent.
     */
    val ephemeris: EphemerisObservations = EphemerisObservations(),
    /** What the carrier phase actually did across the session, rather than whether it ever worked. */
    val carrierPhase: CarrierPhaseContinuity = CarrierPhaseContinuity(),
    val maxSatellitesVisible: Int = 0,
    /** Each one breaks phase continuity either side of it. */
    val clockDiscontinuities: Int = 0,
) {
    /**
     * Whether this session can support **time-differenced carrier phase**.
     *
     * The ephemeris, the satellite geometry, the receiver clock, and a carrier phase
     * that clears the geometric minimum — see
     * [CarrierPhaseContinuity.meetsGeometricMinimum]. The last of those is not a
     * threshold anyone chose: below three valid measurements in an epoch there is no
     * velocity solution to compute, whatever the rest of the file holds. Everything
     * softer than that is a caveat in [limits] rather than part of the verdict.
     */
    public val isReady: Boolean
        get() = satelliteGeometry && receiverClock && ephemeris.isPresent &&
            carrierPhase.meetsGeometricMinimum

    /**
     * Whether the **Doppler** path is open, which is a different and weaker question.
     *
     * Inverting the Doppler observation for the receiver's own velocity needs the
     * satellite's velocity (the ephemeris) and the receiver's clock drift, and nothing
     * else here — not the carrier phase, and not its continuity. Reported separately
     * because it is the cheaper of the two and the one the velocity plan starts from, so
     * collapsing the two into one verdict would hide a session that can do one and not
     * the other. Both still need the ephemeris, which is why no session recorded before
     * log v4 can do either.
     */
    public val dopplerVelocityPossible: Boolean
        get() = receiverClock && ephemeris.isPresent

    public val missing: List<String>
        get() = buildList {
            if (!ephemeris.isPresent) {
                add(
                    "satellite ephemeris (no navigation messages — needs a log of " +
                        "format v4 or later)",
                )
            }
            if (!carrierPhase.anyValid) {
                add("carrier phase (ADR)")
            } else if (!carrierPhase.meetsGeometricMinimum) {
                add(
                    "usable carrier phase — only " +
                        "${"%.1f".format(carrierPhase.validPerEpoch ?: 0.0)} valid ADR " +
                        "per epoch, and " +
                        "${CarrierPhaseContinuity.MIN_VALID_PER_EPOCH.toInt()} is the " +
                        "minimum for a velocity solution",
                )
            }
            if (!satelliteGeometry) add("satellite azimuth/elevation")
            if (!receiverClock) add("receiver clock")
        }

    /**
     * Everything present, and still reasons to be careful. Empty is not a guarantee.
     *
     * Separate from [missing] because the two mean different things: [missing] is "this
     * cannot be done with this file", while this is "it can be attempted, and here is
     * what will fight you".
     */
    public val limits: List<String>
        get() = buildList {
            if (clockDiscontinuities > 0) {
                add(
                    "$clockDiscontinuities receiver clock jump(s) — accumulated phase " +
                        "cannot be differenced across these",
                )
            }
            if (carrierPhase.resets > 0) add("${carrierPhase.resets} ADR reset(s)")
            if (carrierPhase.cycleSlips > 0) add("${carrierPhase.cycleSlips} cycle slip(s)")
            carrierPhase.validFraction?.let {
                if (it < 1.0) {
                    add(
                        "only ${(it * 100).toInt()} % of measurements carried a valid " +
                            "accumulated delta range",
                    )
                }
            }
        }
}

/**
 * The broadcast navigation messages a session captured.
 *
 * Counted rather than flagged, and the two fields answer different questions: whether
 * the platform would give them to us at all on this device, and whether enough arrived
 * to hold an ephemeris for the satellites that were actually in use.
 */
public data class EphemerisObservations(
    val messageCount: Long = 0,
    /** Distinct satellites that broadcast at least one message. */
    val satellitesWithMessages: Int = 0,
    /**
     * Whether capture got a registration, from the session manifest.
     *
     * Null means unknown — every log before v4, and any v4 log whose closing manifest
     * was never written because the session was cut short. Null is never "no".
     */
    val registered: Boolean? = null,
) {
    public val isPresent: Boolean get() = messageCount > 0
}

/**
 * What the carrier phase did across a session, as a measurement.
 *
 * Replaces a single boolean that one valid measurement anywhere in the session could
 * satisfy. The quantity that matters for time-differenced carrier phase is not "did ADR
 * ever work" but "did it stay locked", so what is reported is how much of it was valid
 * and how often it broke.
 *
 * ADR state bits, from `android.location.GnssMeasurement`: bit 0 valid, bit 1 reset,
 * bit 2 cycle slip. A reset or a slip means the accumulated range restarted, so the
 * phase either side of it cannot be differenced — the same failure a receiver clock jump
 * causes, counted separately because it is per satellite rather than per receiver.
 */
public data class CarrierPhaseContinuity(
    val measurements: Long = 0,
    val epochs: Long = 0,
    val validMeasurements: Long = 0,
    val resets: Long = 0,
    val cycleSlips: Long = 0,
) {
    public val anyValid: Boolean get() = validMeasurements > 0

    /** Fraction of measurements carrying a valid accumulated delta range, or null if none at all. */
    public val validFraction: Double?
        get() = if (measurements == 0L) null else validMeasurements.toDouble() / measurements

    /**
     * Valid-ADR measurements per epoch, averaged.
     *
     * Four is the minimum for a position solution and three for a velocity with a known
     * clock, so this number says whether phase processing is even geometrically
     * possible epoch by epoch. Null when there were no epochs.
     */
    public val validPerEpoch: Double?
        get() = if (epochs == 0L) null else validMeasurements.toDouble() / epochs

    /**
     * Whether there is enough valid phase per epoch for a velocity solution to exist.
     *
     * Not a quality bar and not a judgement — arithmetic. Below
     * [MIN_VALID_PER_EPOCH] there are fewer observations than unknowns and there is
     * nothing to solve, however good the few are.
     *
     * Measured on the three Aruani sessions, 2026-11-06: 6.7, 2.7 and 2.4 valid per
     * epoch, so two of the three fail this outright. That is what the old single
     * boolean — set on the first valid measurement of the session and never
     * reconsidered — reported as carrier phase being available.
     */
    public val meetsGeometricMinimum: Boolean
        get() = (validPerEpoch ?: 0.0) >= MIN_VALID_PER_EPOCH

    public companion object {
        /**
         * Valid phase measurements an epoch needs before a velocity can be solved.
         *
         * Three unknowns in the velocity, so three observations with a known receiver
         * clock. Four would be needed if the clock drift had to be solved for as well,
         * which it does not here — the receiver reports it.
         */
        public const val MIN_VALID_PER_EPOCH: Double = 3.0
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
    /**
     * Timestamps that went backwards **within one stream**: within one sensor channel,
     * and — for fixes — within one [com.trackdaybuddy.format.FixProvider]. Any of these
     * makes the session not clean.
     *
     * Until 2026-11-13 the fix channel was checked as one merged stream, and that asked
     * for an invariant the log was never meant to hold. A v3+ log carries up to three
     * fix streams (GNSS, FUSED, GNSS_LEGACY_REQUEST — ADR 0014), each delivered by its
     * own listener and appended in arrival order, while each record's `tNanos` is the
     * fix's own `Location.elapsedRealtimeNanos` — when the position was valid, not when
     * it reached us. A fix from one provider that took longer to arrive than a later-
     * stamped fix from another is therefore written after it, and the merged channel
     * steps back. That is the raw log being faithful, not a defect: sorting it in the
     * writer would destroy the arrival order and need a guessed buffering window.
     *
     * Measured over every committed session fixture on 2026-11-13: every backward step
     * in any channel was on the fix channel, every one was between two different
     * providers, the largest was 136 ms, and **no provider ever stepped back against
     * itself** — so per-provider order is the invariant the data actually holds, and the
     * one [SessionIngest] relies on, since it ingests one provider at a time. The two
     * 2026-11-08 Pixel logs' "10 out-of-order timestamps" were five such moments, each
     * hitting the GNSS and GNSS_LEGACY_REQUEST copies of one fix behind a FUSED fix; both
     * logs show the same five because both apps were recording the same streams over the
     * same minutes. Pinned in `FixOrderingFixtureTest`.
     *
     * The merged-stream count is not hidden: it is [crossProviderReorders].
     */
    val outOfOrderTimestamps: Long,
    /**
     * Which streams the [outOfOrderTimestamps] were on, and how many each contributed.
     *
     * Keyed by channel name, with the fix channel's per-provider count under
     * [FIX_WITHIN_PROVIDER]. Only non-zero entries appear, so an empty map means a clean
     * log.
     *
     * Here because the total on its own is not actionable. On 2026-11-13 a fresh Pixel 10
     * log read "1 out-of-order timestamps" out of 71,278 records and nothing in the CLI
     * could say whether that was a sensor channel or a fix stepping back against its own
     * provider — which are a curiosity and a real defect respectively. One number that
     * cannot be followed up is barely better than no number.
     */
    val outOfOrderByStream: Map<String, Long> = emptyMap(),
    /**
     * Fixes in order for their own provider but behind another provider's latest fix.
     * Informational — it does not affect [isClean]; see [outOfOrderTimestamps] for why.
     */
    val crossProviderReorders: Long = 0L,
    /**
     * The largest of those backward steps. Reported so a human can tell a delivery-
     * latency reorder (tens of milliseconds) from something stranger: a provider whose
     * clock runs seconds away from the others would show here and nowhere else, because
     * its own stream would still be monotonic.
     */
    val maxCrossProviderReorderNanos: Long = 0L,
) {
    public val isClean: Boolean
        get() = !truncated && captureErrors.isEmpty() && outOfOrderTimestamps == 0L

    public companion object {
        /**
         * [outOfOrderByStream]'s key for fixes that went backwards against their own
         * provider. Not a channel name: the fix channel holds up to three providers'
         * streams merged, and only the per-provider order is an invariant the log holds.
         */
        public const val FIX_WITHIN_PROVIDER: String = "gnss_fix (within provider)"
    }
}

public data class CaptureErrorSummary(
    val kind: CaptureErrorKind,
    val count: Int,
    val firstDetail: String,
)
