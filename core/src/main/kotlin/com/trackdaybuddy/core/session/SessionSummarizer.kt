package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.CaptureErrorKind
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.SessionManifest
import java.io.File
import kotlin.math.abs

/**
 * Single pass over a raw log, producing [SessionSummary].
 *
 * Single pass because the same code runs on the phone right after a session, where
 * re-reading a 100 MB file is not free. Memory is bounded regardless of session length:
 * inter-sample intervals are decimated once the retained set is full, which leaves the
 * median unchanged while keeping the footprint flat.
 */
public class SessionSummarizer {

    private val channels = LinkedHashMap<String, ChannelAccumulator>()
    private val markers = mutableListOf<LogRecord.Marker>()
    private val captureErrors = LinkedHashMap<CaptureErrorKind, MutableList<String>>()
    private val unknownTypes = LinkedHashMap<Int, Int>()
    private val thermalStatuses = sortedMapOf<Int, Long>()
    private var satelliteGeometrySeen = false
    private var maxSatellitesVisible = 0
    private var clockDiscontinuities = 0
    private var lastClockDiscontinuity = -1
    private var thermalHeadroomSeen = false
    private var minThermalHeadroom = Float.MAX_VALUE

    private var manifest: SessionManifest? = null
    private var manifestParseError: String? = null
    private var totalRecords = 0L

    private val constellations = linkedSetOf<Int>()
    private val carrierFrequencies = linkedSetOf<Long>()
    private var maxSatellitesUsed = 0

    // Carrier phase, counted rather than flagged. Until 2026-11-06 this was a single
    // `adrSeen` boolean set on the first valid measurement and never reconsidered, so
    // one good measurement anywhere in seventeen minutes satisfied the readiness
    // verdict. The requirement is continuity, which a boolean cannot express.
    private var adrMeasurements = 0L
    private var adrEpochs = 0L
    private var adrValid = 0L
    private var adrResets = 0L
    private var adrCycleSlips = 0L
    private var lastMeasurementTNanos = Long.MIN_VALUE

    // The ephemeris. Without it there is no satellite velocity, and without satellite
    // velocity neither Doppler nor carrier phase can be inverted for the motorcycle's
    // own velocity — see LogFormat.FORMAT_VERSION. No log before v4 holds any.
    private var navMessageCount = 0L
    private val navMessageSatellites = linkedSetOf<Int>()
    private val horizontalAccuracies = BoundedSamples()
    private val speedAccuracies = BoundedSamples()

    // Fix ordering is checked per provider, not on the merged channel. The reasoning is
    // on IntegrityReport.outOfOrderTimestamps; the evidence is in FixOrderingFixtureTest.
    private val lastFixTNanosByProvider = HashMap<FixProvider, Long>()
    private var fixMaxTNanos = Long.MIN_VALUE
    private var fixOutOfOrderWithinProvider = 0L
    private var crossProviderReorders = 0L
    private var maxCrossProviderReorderNanos = 0L

    public fun accept(record: LogRecord) {
        totalRecords++
        when (record) {
            is LogRecord.Manifest -> parseManifest(record)

            is LogRecord.Accel -> channel(CH_ACCEL).add(record.tNanos)
            is LogRecord.Gyro -> channel(CH_GYRO).add(record.tNanos)
            is LogRecord.Mag -> channel(CH_MAG).add(record.tNanos)
            is LogRecord.Baro -> channel(CH_BARO).add(record.tNanos)

            is LogRecord.GnssFix -> {
                channel(CH_GNSS_FIX).add(record.tNanos)
                checkFixOrder(record)
                maxSatellitesUsed = maxOf(maxSatellitesUsed, record.satellitesUsed)
                if (record.horizontalAccuracyM > 0f) {
                    horizontalAccuracies.add(record.horizontalAccuracyM.toDouble())
                }
                if (record.speedAccuracyMps > 0f) {
                    speedAccuracies.add(record.speedAccuracyMps.toDouble())
                }
            }

            is LogRecord.GnssMeasurement -> {
                channel(CH_GNSS_MEAS).add(record.tNanos)
                constellations += record.constellation
                if (record.carrierFrequencyHz > 0f) {
                    carrierFrequencies += record.carrierFrequencyHz.toLong()
                }
                adrMeasurements++
                // Per-satellite measurements of one epoch share a timestamp, so a
                // change of timestamp is a new epoch. The same rule ChannelAccumulator
                // uses, for the same reason.
                if (record.tNanos != lastMeasurementTNanos) {
                    adrEpochs++
                    lastMeasurementTNanos = record.tNanos
                }
                // ADR state bit 0 is "valid"; anything else means the carrier phase
                // cannot be used, however non-zero the range looks. Bits 1 and 2 are a
                // reset and a cycle slip: the accumulated range restarted, so phase
                // either side of one cannot be differenced.
                if (record.adrState and ADR_VALID != 0 && record.accumulatedDeltaRangeM != 0.0) {
                    adrValid++
                }
                if (record.adrState and ADR_RESET != 0) adrResets++
                if (record.adrState and ADR_CYCLE_SLIP != 0) adrCycleSlips++
            }

            is LogRecord.GnssNavigationMessage -> {
                channel(CH_GNSS_NAV).add(record.tNanos)
                navMessageCount++
                navMessageSatellites += record.svid
            }

            is LogRecord.GnssStatus -> {
                channel(CH_GNSS_STATUS).add(record.tNanos)
                maxSatellitesVisible = maxOf(maxSatellitesVisible, record.satellites.size)
                if (record.satellites.any { it.elevationDeg != 0f || it.azimuthDeg != 0f }) {
                    satelliteGeometrySeen = true
                }
            }

            is LogRecord.GnssClock -> {
                channel(CH_GNSS_CLOCK).add(record.tNanos)
                // A change here means the receiver's clock jumped and accumulated phase
                // either side of it cannot be differenced.
                val previous = lastClockDiscontinuity
                if (previous >= 0 && record.hardwareClockDiscontinuityCount != previous) {
                    clockDiscontinuities++
                }
                lastClockDiscontinuity = record.hardwareClockDiscontinuityCount
            }

            is LogRecord.Thermal -> {
                channel(CH_THERMAL).add(record.tNanos)
                thermalStatuses[record.status] = (thermalStatuses[record.status] ?: 0L) + 1L
                record.headroom?.let {
                    minThermalHeadroom = minOf(minThermalHeadroom, it)
                    thermalHeadroomSeen = true
                }
            }
            is LogRecord.Marker -> markers += record
            is LogRecord.CaptureError ->
                captureErrors.getOrPut(record.kind) { mutableListOf() } += record.detail

            is LogRecord.Unknown ->
                unknownTypes[record.type] = (unknownTypes[record.type] ?: 0) + 1
        }
    }

    public fun summarize(truncated: Boolean): SessionSummary {
        val stats = channels.map { (name, acc) -> acc.toStats(name) }
        val span = stats.filter { it.count > 1 }
        val duration = if (span.isEmpty()) {
            0.0
        } else {
            (span.maxOf { it.lastTNanos } - span.minOf { it.firstTNanos }) / 1e9
        }

        val errors = captureErrors.map { (kind, details) ->
            CaptureErrorSummary(kind, details.size, details.firstOrNull().orEmpty())
        }

        val fixStats = stats.firstOrNull { it.channel == CH_GNSS_FIX }
        val measStats = stats.firstOrNull { it.channel == CH_GNSS_MEAS }

        return SessionSummary(
            manifest = manifest,
            durationSeconds = duration,
            channels = stats,
            gnss = GnssObservations(
                fixCount = fixStats?.count ?: 0L,
                measurementCount = measStats?.count ?: 0L,
                medianFixRateHz = fixStats?.medianRateHz ?: 0.0,
                medianMeasurementRateHz = measStats?.medianRateHz ?: 0.0,
                constellationsSeen = constellations,
                carrierFrequenciesHz = carrierFrequencies,
                dualFrequency = distinctBands(carrierFrequencies) >= 2,
                accumulatedDeltaRangeSeen = adrValid > 0,
                maxSatellitesUsed = maxSatellitesUsed,
                medianHorizontalAccuracyM = horizontalAccuracies.median(),
                medianSpeedAccuracyMps = speedAccuracies.median(),
            ),
            integrity = IntegrityReport(
                truncated = truncated,
                captureErrors = errors,
                totalRecords = totalRecords,
                // The merged fix channel's own count is left out on purpose: it counts
                // cross-provider reorders, which are not a defect. The fix channel's
                // contribution is the per-provider count instead.
                outOfOrderTimestamps = channels
                    .filterKeys { it != CH_GNSS_FIX }
                    .values.sumOf { it.outOfOrder } + fixOutOfOrderWithinProvider,
                outOfOrderByStream = buildMap {
                    for ((name, c) in channels) {
                        if (name != CH_GNSS_FIX && c.outOfOrder > 0) put(name, c.outOfOrder)
                    }
                    if (fixOutOfOrderWithinProvider > 0) {
                        put(IntegrityReport.FIX_WITHIN_PROVIDER, fixOutOfOrderWithinProvider)
                    }
                },
                crossProviderReorders = crossProviderReorders,
                maxCrossProviderReorderNanos = maxCrossProviderReorderNanos,
            ),
            markers = markers.toList(),
            unknownRecordTypes = unknownTypes.toMap(),
            thermalStatusCounts = thermalStatuses.toMap(),
            rawProcessing = RawProcessingReadiness(
                satelliteGeometry = satelliteGeometrySeen,
                receiverClock = channels.containsKey(CH_GNSS_CLOCK),
                ephemeris = EphemerisObservations(
                    messageCount = navMessageCount,
                    satellitesWithMessages = navMessageSatellites.size,
                    registered = manifest?.navigationMessagesRegistered,
                ),
                carrierPhase = CarrierPhaseContinuity(
                    measurements = adrMeasurements,
                    epochs = adrEpochs,
                    validMeasurements = adrValid,
                    resets = adrResets,
                    cycleSlips = adrCycleSlips,
                ),
                maxSatellitesVisible = maxSatellitesVisible,
                clockDiscontinuities = clockDiscontinuities,
            ),
            minThermalHeadroom = if (thermalHeadroomSeen) minThermalHeadroom.toDouble() else null,
        )
    }

    /**
     * One provider's fixes must strictly increase in time. A repeated timestamp counts
     * against it too, because [SessionIngest] drops a fix whose time is `<=` the last
     * one it kept: a check that let a duplicate through would call a log clean while
     * ingest quietly discarded part of it.
     *
     * A fix that is in order for its own provider but behind another provider's latest
     * fix is a cross-provider reorder — counted and sized, never a failure.
     */
    private fun checkFixOrder(fix: LogRecord.GnssFix) {
        val last = lastFixTNanosByProvider[fix.provider]
        if (last != null && fix.tNanos <= last) {
            fixOutOfOrderWithinProvider++
        } else {
            lastFixTNanosByProvider[fix.provider] = fix.tNanos
            if (fix.tNanos < fixMaxTNanos) {
                crossProviderReorders++
                maxCrossProviderReorderNanos =
                    maxOf(maxCrossProviderReorderNanos, fixMaxTNanos - fix.tNanos)
            }
        }
        if (fix.tNanos > fixMaxTNanos) fixMaxTNanos = fix.tNanos
    }

    private fun parseManifest(record: LogRecord.Manifest) {
        try {
            manifest = SessionManifest.fromJson(record.json)
        } catch (e: Exception) {
            // A damaged manifest must not stop us salvaging the sensor data behind it.
            manifestParseError = e.message
        }
    }

    private fun channel(name: String) = channels.getOrPut(name) { ChannelAccumulator() }

    /**
     * Carrier frequencies within a megahertz of each other are the same band; chipsets
     * report slightly different values for GPS L1 and Galileo E1, which are both ~1575
     * MHz and must not be counted as dual-frequency.
     */
    private fun distinctBands(frequencies: Set<Long>): Int {
        val sorted = frequencies.sorted()
        var bands = 0
        var last = Long.MIN_VALUE
        for (f in sorted) {
            if (abs(f - last) > BAND_SEPARATION_HZ) {
                bands++
                last = f
            }
        }
        return bands
    }

    public companion object {
        public const val CH_ACCEL: String = "accel"
        public const val CH_GYRO: String = "gyro"
        public const val CH_MAG: String = "mag"
        public const val CH_BARO: String = "baro"
        public const val CH_GNSS_FIX: String = "gnss_fix"
        public const val CH_GNSS_MEAS: String = "gnss_meas"
        public const val CH_GNSS_STATUS: String = "gnss_status"
        public const val CH_GNSS_CLOCK: String = "gnss_clock"

        /** Log v4 and later: the broadcast navigation messages, i.e. the ephemeris. */
        public const val CH_GNSS_NAV: String = "gnss_nav"
        public const val CH_THERMAL: String = "thermal"

        /** `GnssMeasurement.ADR_STATE_VALID`. */
        private const val ADR_VALID = 1 shl 0

        /** `GnssMeasurement.ADR_STATE_RESET` — the accumulation restarted here. */
        private const val ADR_RESET = 1 shl 1

        /** `GnssMeasurement.ADR_STATE_CYCLE_SLIP` — phase lock was lost and regained. */
        private const val ADR_CYCLE_SLIP = 1 shl 2

        private const val BAND_SEPARATION_HZ = 50_000_000L

        /** Convenience for the replay CLI and for the on-device debrief. */
        public fun summarize(file: File): SessionSummary =
            LogReader.open(file).use { reader ->
                val summarizer = SessionSummarizer()
                reader.records().forEach(summarizer::accept)
                summarizer.summarize(reader.truncated)
            }
    }
}

/** Accumulates timing for one channel without retaining every sample. */
private class ChannelAccumulator {
    var count = 0L
    var epochs = 0L
    var first = Long.MAX_VALUE
    var last = Long.MIN_VALUE
    var outOfOrder = 0L
    var maxIntervalNanos = 0L

    private var previous = Long.MIN_VALUE
    private val intervals = BoundedSamples()

    /** Intervals above this are kept in full; real gaps are rare, so this stays small. */
    private val gapCandidates = mutableListOf<Pair<Long, Long>>()

    fun add(tNanos: Long) {
        count++
        if (tNanos < first) first = tNanos
        if (tNanos > last) last = tNanos
        if (previous != Long.MIN_VALUE) {
            val delta = tNanos - previous
            when {
                delta < 0 -> outOfOrder++
                // Several records sharing one timestamp are one epoch, not several
                // samples: per-satellite GNSS measurements arrive this way.
                delta == 0L -> Unit
                else -> {
                    epochs++
                    intervals.add(delta.toDouble())
                    if (delta > maxIntervalNanos) maxIntervalNanos = delta
                    if (delta > GAP_CANDIDATE_NANOS && gapCandidates.size < MAX_GAP_CANDIDATES) {
                        gapCandidates += previous to delta
                    }
                }
            }
        } else {
            epochs++
        }
        if (tNanos > previous) previous = tNanos
    }

    fun toStats(name: String): ChannelStats {
        val medianInterval = intervals.median()
        val rate = if (medianInterval != null && medianInterval > 0) 1e9 / medianInterval else 0.0
        val jitter = if (medianInterval != null && medianInterval > 0) {
            (intervals.interquartileRange() ?: 0.0) / medianInterval
        } else {
            0.0
        }
        val gapThreshold = (medianInterval ?: 0.0) * ChannelStats.GAP_FACTOR
        val gaps = gapCandidates
            .filter { gapThreshold > 0 && it.second > gapThreshold }
            .map { Gap(it.first, it.second / 1e9) }

        return ChannelStats(
            channel = name,
            count = count,
            epochCount = epochs,
            firstTNanos = if (count == 0L) 0L else first,
            lastTNanos = if (count == 0L) 0L else last,
            medianRateHz = rate,
            jitterRatio = jitter,
            maxIntervalSeconds = maxIntervalNanos / 1e9,
            gaps = gaps,
        )
    }

    companion object {
        private const val GAP_CANDIDATE_NANOS = 50_000_000L // 50 ms
        private const val MAX_GAP_CANDIDATES = 10_000
    }
}

/**
 * Keeps a bounded, unbiased sample of a stream for order statistics. Once full it
 * discards every other retained value and doubles the stride, so memory stays flat and
 * the sample stays spread across the whole session.
 */
private class BoundedSamples(private val capacity: Int = 200_000) {
    private var values = DoubleArray(1024)
    private var size = 0
    private var stride = 1
    private var seen = 0L

    fun add(value: Double) {
        seen++
        if (seen % stride != 0L) return
        if (size == values.size) {
            if (size >= capacity) {
                decimate()
                if (seen % stride != 0L) return
            } else {
                values = values.copyOf(values.size * 2)
            }
        }
        values[size++] = value
    }

    private fun decimate() {
        var w = 0
        var r = 0
        while (r < size) {
            values[w++] = values[r]
            r += 2
        }
        size = w
        stride *= 2
    }

    fun median(): Double? = quantile(0.5)

    fun interquartileRange(): Double? {
        val q3 = quantile(0.75) ?: return null
        val q1 = quantile(0.25) ?: return null
        return q3 - q1
    }

    private fun quantile(q: Double): Double? {
        if (size == 0) return null
        val sorted = values.copyOf(size).also { it.sort() }
        val idx = ((sorted.size - 1) * q).toInt().coerceIn(0, sorted.size - 1)
        return sorted[idx]
    }
}
