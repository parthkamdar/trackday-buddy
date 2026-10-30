package com.trackdaybuddy.format.export

/**
 * A session reduced to the rows another tool can read.
 *
 * Export is deliberately a *flat table of fixes*, not a dump of the raw log. The raw
 * log is 1.8 million records and belongs to us; what a rider hands to a coach, or opens
 * in a spreadsheet, or loads into Circuit Tools, is one row per GNSS fix with the
 * derived columns already attached.
 *
 * Nothing in here is `Metric` — these are measurements, not findings, and the
 * validation gate in `MetricValidation` deliberately does not apply. Exporting the
 * speed the receiver reported is not a claim about accuracy; it is the receiver's own
 * number, passed through.
 */
public data class ExportSession(
    /** The log file's name, so an export can be traced to the session it came from. */
    public val sessionName: String,
    /** Null when the session was never matched to a track. */
    public val trackName: String?,
    /** The build that recorded it, from the manifest. */
    public val appVersion: String,
    public val rows: List<ExportRow>,
    /**
     * Anything the reader has to know to read the numbers honestly.
     *
     * These reach the file: a VBO `[comments]` section, a CSV preamble. A session whose
     * UTC came from the phone's wall clock rather than from GPS time says so here, and
     * so does one exported without a track frame.
     */
    public val notes: List<String>,
)

/**
 * One GNSS fix, with everything the pipeline knows about it.
 *
 * Fields that need a track frame are nullable, because a session can be exported before
 * anyone has drawn a centreline for the venue. A null is written as an empty cell, never
 * as a zero — a zero here reads as "on the start/finish line", which is a real position.
 */
public data class ExportRow(
    /** Capture-device monotonic clock, as recorded. */
    public val tNanos: Long,
    /**
     * Wall clock, milliseconds since the Unix epoch.
     *
     * Derived from the manifest's `startedAtEpochMs` / `startedAtElapsedNanos` pair,
     * which is the only link between the capture clock and any other clock. That is the
     * *phone's* idea of the time, good to perhaps a few tens of milliseconds. GPS time
     * from `LogRecord.GnssClock` would be better and is a later improvement; see
     * BRIEF.md.
     */
    public val utcMillis: Long,
    public val latDeg: Double,
    public val lonDeg: Double,
    public val altM: Double,
    /** The receiver's Doppler speed. */
    public val speedMps: Double,
    public val bearingDeg: Double,
    public val satellitesUsed: Int,
    public val horizontalAccuracyM: Double,
    public val speedAccuracyMps: Double,
    /** 1-based as a rider counts them. Null for a fix that falls outside any lap. */
    public val lapNumber: Int?,
    /** Seconds since this lap's start crossing. Null outside a lap. */
    public val lapTimeSeconds: Double?,
    /** Distance along the centreline. Null without a track frame. */
    public val distanceAlongLapM: Double?,
    /** Offset from the centreline, positive left of travel. Null without a track frame. */
    public val offsetFromCentrelineM: Double?,
)
