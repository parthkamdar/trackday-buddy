package com.trackdaybuddy.core.session

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.gnss.FixClassifier
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.SessionManifest

/**
 * Pipeline stages 1 and 2: ingest, timestamp alignment, ENU projection.
 *
 * Small, and three of its decisions are load-bearing enough to be worth stating.
 *
 * **The frame origin is the first *good* fix, not the first fix.** A cold receiver's
 * opening fixes are terrible — the 2026-10-28 road session starts at 96 m claimed
 * accuracy and 8 satellites, drifting 15 m while stationary. Anchoring the session frame
 * there would put a systematic offset into every position for the whole session, and
 * nothing downstream could see it, because everything would be consistently wrong.
 *
 * **Out-of-order fixes are dropped, not sorted.** A timestamp that goes backwards means
 * something is wrong with the clock or the log, and silently re-sorting would hide it
 * while producing confident nonsense. They are counted and reported.
 *
 * **Rejected fixes are kept in the session.** They are excluded from every computation
 * but remain visible, because "the GPS was bad here" is a thing a rider should be able
 * to see rather than a hole we quietly closed.
 */
public object SessionIngest {

    /**
     * Longer than this between usable fixes and we call it a gap.
     *
     * Derived, not chosen: GNSS here runs at 1 Hz, and the measured worst interval on a
     * clean session was 1.055 s. Anything past two intervals is a dropout rather than
     * jitter.
     */
    public const val GAP_THRESHOLD_SECONDS: Double = 2.0

    /**
     * Ingest one provider's fixes.
     *
     * [provider] defaults to [FixProvider.GNSS], which is what every log before v3
     * contains and what the whole pipeline has always consumed — so this signature is
     * source-compatible and the default behaviour is unchanged.
     *
     * A session may now hold two streams (ADR 0014). They are deliberately **not**
     * merged: interleaving two providers would produce a fix sequence no receiver ever
     * emitted, with a sampling rate and a noise character belonging to neither. The
     * point of recording both is to run the identical pipeline over each and compare
     * the answers, which only works if each is ingested alone.
     */
    public fun ingest(
        records: Sequence<LogRecord>,
        provider: FixProvider = FixProvider.GNSS,
    ): Session {
        var manifest: SessionManifest? = null
        val raw = mutableListOf<LogRecord.GnssFix>()
        var outOfOrder = 0
        var lastNanos = Long.MIN_VALUE

        for (record in records) {
            when (record) {
                is LogRecord.Manifest -> manifest = parseManifest(record)
                is LogRecord.GnssFix -> {
                    if (record.provider != provider) {
                        Unit
                    } else if (record.tNanos <= lastNanos) {
                        outOfOrder++
                    } else {
                        lastNanos = record.tNanos
                        raw += record
                    }
                }
                else -> Unit
            }
        }

        if (raw.isEmpty()) {
            return Session(
                manifest = manifest,
                frame = EnuFrame(GeoPoint(0.0, 0.0)),
                fixes = emptyList(),
                ingest = IngestReport(0, 0, emptyMap(), outOfOrder, emptyList(), -1),
            )
        }

        val qualities = raw.map {
            FixClassifier.classify(
                horizontalAccuracyM = it.horizontalAccuracyM.toDouble(),
                satellitesUsed = it.satellitesUsed,
                speedAccuracyMps = it.speedAccuracyMps.toDouble(),
                speedMps = it.speedMps.toDouble(),
            )
        }

        // Prefer a GOOD fix for the origin; fall back to the first usable one, and only
        // then to the first fix at all, so a session of nothing but poor fixes still
        // produces coherent relative geometry.
        val originIndex = qualities.indexOfFirst { it == FixQuality.GOOD }
            .takeIf { it >= 0 }
            ?: qualities.indexOfFirst { it.isUsable }.takeIf { it >= 0 }
            ?: 0
        val origin = raw[originIndex].let { GeoPoint(it.latDeg, it.lonDeg, it.altM) }
        val frame = EnuFrame(origin)

        val rejected = linkedMapOf<String, Int>()
        val samples = raw.mapIndexed { i, fix ->
            val geo = GeoPoint(fix.latDeg, fix.lonDeg, fix.altM)
            val quality = qualities[i]
            if (quality == FixQuality.REJECTED) {
                val reason = FixClassifier.rejectionReason(
                    fix.horizontalAccuracyM.toDouble(),
                    fix.satellitesUsed,
                    fix.speedMps.toDouble(),
                )
                rejected[reason] = (rejected[reason] ?: 0) + 1
            }
            FixSample(
                tNanos = fix.tNanos,
                geo = geo,
                enu = frame.toEnu(geo),
                speedMps = fix.speedMps.toDouble(),
                speedAccuracyMps = fix.speedAccuracyMps.toDouble(),
                bearingDeg = fix.bearingDeg.toDouble(),
                bearingAccuracyDeg = fix.bearingAccuracyDeg.toDouble(),
                horizontalAccuracyM = fix.horizontalAccuracyM.toDouble(),
                satellitesUsed = fix.satellitesUsed,
                quality = quality,
                provider = fix.provider,
            )
        }

        val gaps = mutableListOf<FixGap>()
        var previous: FixSample? = null
        for (sample in samples) {
            if (!sample.quality.isUsable) continue
            val prev = previous
            if (prev != null) {
                val seconds = (sample.tNanos - prev.tNanos) / 1e9
                if (seconds > GAP_THRESHOLD_SECONDS) gaps += FixGap(prev.tNanos, seconds)
            }
            previous = sample
        }

        return Session(
            manifest = manifest,
            frame = frame,
            fixes = samples,
            ingest = IngestReport(
                totalFixes = samples.size,
                usableFixes = samples.count { it.quality.isUsable },
                rejectedFixes = rejected,
                outOfOrderDropped = outOfOrder,
                gaps = gaps,
                frameOriginFixIndex = originIndex,
            ),
        )
    }

    // A manifest we cannot parse is not worth failing a whole session over: the fixes
    // are still fixes. It is null, and the report says the session is unidentified.
    private fun parseManifest(record: LogRecord.Manifest): SessionManifest? =
        runCatching { SessionManifest.fromJson(record.json) }.getOrNull()
}
