package com.trackdaybuddy.core.export

import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.export.ExportRow
import com.trackdaybuddy.format.export.ExportSession

/**
 * Stage 13: the session as a table somebody else can read.
 *
 * Everything the pipeline has worked out about each fix, flattened. The one piece of
 * judgement here is **which fixes go in**: only `Session.usableFixes`, because a fix
 * that ingest rejected at 96 m of reported accuracy is not a position, and putting it
 * in an export hands a third-party tool a spike we already decided not to believe.
 * How many were left out goes in `ExportSession.notes`, so the omission is visible.
 */
public object ExportBuilder {

    /**
     * @param frame null when no centreline exists for this venue; the `s` and `n`
     *   columns are then null throughout and a note says so.
     * @param trackName the venue, for the file header. Null is allowed.
     */
    public fun build(
        session: Session,
        laps: LapSet,
        frame: TrackFrame?,
        sessionName: String,
        trackName: String?,
    ): ExportSession {
        val notes = mutableListOf<String>()
        val appVersion = session.manifest?.appVersion ?: "unknown"

        // UTC clock: derived from the manifest's two-clock link. Without it, we only
        // have the capture clock (elapsed-since-boot), which is useless as a wall time.
        // A truncated log has no manifest; we fall back to the capture clock and say so.
        val (epochOffsetMs, hasManifest) = if (session.manifest != null) {
            // epochMs at (tNanos - startedAtElapsedNanos + startedAtEpochMs*1e6) / 1e6
            val m = session.manifest
            // utcMillis = startedAtEpochMs + (tNanos - startedAtElapsedNanos) / 1_000_000
            val offset = m.startedAtEpochMs - m.startedAtElapsedNanos / 1_000_000L
            offset to true
        } else {
            notes.add("no manifest: wall-clock time is unavailable; the capture clock is used as a base")
            0L to false
        }

        // How many fixes were dropped — visible rather than silent.
        val droppedCount = session.ingest.totalFixes - session.ingest.usableFixes
        if (droppedCount > 0) {
            notes.add("$droppedCount fix(es) rejected by ingest and not included in this export")
        }

        // Track-frame columns: null when no centreline is available.
        if (frame == null) {
            notes.add("no centreline: s and n columns are empty (no track frame)")
        }

        // Build the lap index: for each usable fix, which lap (if any) contains it?
        // Lap.index is 1-based as recorded by LapDetector (the first complete lap has
        // index 1, not 0). A rider's first lap is lap 1 — the indices already agree.
        val rows = session.usableFixes
            .sortedBy { it.tNanos }
            .map { fix ->
                // Find the lap this fix belongs to: startTNanos <= tNanos < endTNanos.
                val lap = laps.laps.firstOrNull { it.startTNanos <= fix.tNanos && fix.tNanos < it.endTNanos }

                val lapNumber = lap?.index
                val lapTimeSeconds = lap?.let { (fix.tNanos - it.startTNanos) / 1e9 }

                val (sM, nM) = if (frame != null) {
                    val pos = frame.project(fix.enu)
                    pos.sM to pos.nM
                } else {
                    null to null
                }

                ExportRow(
                    tNanos = fix.tNanos,
                    utcMillis = epochOffsetMs + fix.tNanos / 1_000_000L,
                    latDeg = fix.geo.latDeg,
                    lonDeg = fix.geo.lonDeg,
                    altM = fix.geo.altM,
                    speedMps = fix.speedMps,
                    bearingDeg = fix.bearingDeg,
                    satellitesUsed = fix.satellitesUsed,
                    horizontalAccuracyM = fix.horizontalAccuracyM,
                    speedAccuracyMps = fix.speedAccuracyMps,
                    lapNumber = lapNumber,
                    lapTimeSeconds = lapTimeSeconds,
                    distanceAlongLapM = sM,
                    offsetFromCentrelineM = nM,
                )
            }

        return ExportSession(
            sessionName = sessionName,
            trackName = trackName,
            appVersion = appVersion,
            rows = rows,
            notes = notes,
        )
    }
}
