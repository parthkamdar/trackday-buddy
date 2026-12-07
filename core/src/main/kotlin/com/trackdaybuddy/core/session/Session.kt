package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.format.SessionManifest

/**
 * A session after ingest: ordered, projected, and judged.
 *
 * Stage 1 and 2 of the pipeline (handbook/11-engineering.html §4) land here. Everything
 * downstream — laps, sectors, corners, metrics — reads this and never the raw log, so
 * there is exactly one place where "what the phone recorded" becomes "where the
 * motorcycle was".
 */
public data class Session(
    public val manifest: SessionManifest?,
    /** The local frame all geometry below is expressed in. */
    public val frame: EnuFrame,
    public val fixes: List<FixSample>,
    public val ingest: IngestReport,
) {
    public val durationSeconds: Double
        get() = if (fixes.size < 2) 0.0 else (fixes.last().tNanos - fixes.first().tNanos) / 1e9

    /** Fixes good enough to compute from. The rest are kept, so nothing is silently dropped. */
    public val usableFixes: List<FixSample> get() = fixes.filter { it.quality.isUsable }
}

/**
 * One GNSS fix, projected and classified.
 *
 * [enu] is the position in the session frame. [speedMps] is the receiver's Doppler
 * speed, which is a far better channel than differentiating [enu] and is why the
 * position's own accuracy bucket matters less than it looks
 * (handbook/13-metrics-feasibility.html).
 */
public data class FixSample(
    public val tNanos: Long,
    public val geo: GeoPoint,
    public val enu: Vec3,
    public val speedMps: Double,
    public val speedAccuracyMps: Double,
    public val bearingDeg: Double,
    /** Negative when the receiver did not report one — never silently treated as zero. */
    public val bearingAccuracyDeg: Double,
    public val horizontalAccuracyM: Double,
    public val satellitesUsed: Int,
    public val quality: FixQuality,
    /**
     * Which Android provider reported this fix.
     *
     * One session can now hold two streams (ADR 0014). Everything downstream ingests
     * one provider at a time, so this is here to say which one you are looking at, not
     * to be branched on.
     */
    public val provider: FixProvider = FixProvider.GNSS,
) {
    /** Seconds from an arbitrary base, for readable reports. */
    public fun secondsSince(baseNanos: Long): Double = (tNanos - baseNanos) / 1e9
}

/**
 * What ingest found. Reported, never thrown away — a session with problems is still a
 * session, and the rider is told which parts we do not trust.
 */
public data class IngestReport(
    public val totalFixes: Int,
    public val usableFixes: Int,
    public val rejectedFixes: Map<String, Int>,
    /** Fixes whose timestamp did not advance. Logged and dropped; they break every later stage. */
    public val outOfOrderDropped: Int,
    /** Gaps longer than this many seconds between consecutive usable fixes. */
    public val gaps: List<FixGap>,
    public val frameOriginFixIndex: Int,
) {
    public val isClean: Boolean get() = outOfOrderDropped == 0 && gaps.isEmpty()
}

public data class FixGap(val afterTNanos: Long, val durationSeconds: Double)
