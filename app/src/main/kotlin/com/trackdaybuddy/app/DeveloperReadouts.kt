package com.trackdaybuddy.app

import android.content.Context
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.lap.MicroSectors
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionSummarizer
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.LogReader
import java.io.File

/**
 * The two engineering read-outs the phase-0 screen offered per recording: the raw-log
 * summary and the plain lap timing. They are developer tools, so they stay as plain
 * monospace text for the technical log in Settings and are not localised.
 *
 * Moved unchanged from the old `MainActivity`.
 */
internal class DeveloperReadouts(private val context: Context) {

    fun timeLaps(file: File): String {
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val first = session.usableFixes.firstOrNull()
            ?: return "  no usable GNSS fixes — nothing to time"

        // Proximity picks the nearest, which is wrong if you are nowhere near any of
        // them — so say which was chosen and how far away it was, rather than quietly
        // timing a session against a circuit in another city. The choosing lives in
        // :core, because the phone and the replay harness have to agree about it.
        val match = TrackMatch.nearest(TrackStore(context).all(), first.geo)
            ?: return "  no bundled track has a start/finish line"
        val track = match.track

        return buildString {
            appendLine("  track: ${track.name} (%.1f km from your first fix)".format(match.distanceKm))
            if (match.warning.isNotBlank()) appendLine("  ${match.warning}")
            // The frame carries the circuit's length, which is the floor on what can
            // count as a lap (ADR 0015).
            val result = LapDetector.detect(
                session,
                track.startFinish!!,
                TrackFrame.of(track, session.frame),
            )
            if (result.laps.isEmpty()) {
                appendLine("  no laps: ${result.note.ifBlank { "never crossed the line" }}")
                appendLine("  %.2f km ridden".format(result.sessionDistanceM / 1000))
                return@buildString
            }
            for (lap in result.laps) {
                val flag = when {
                    lap.validity != LapValidity.CLEAN -> "  <- ${lap.validity.riderFacing}"
                    lap.spansGap -> "  <- GPS dropped out"
                    else -> ""
                }
                appendLine("  %2d  %8.3f s%s".format(lap.index, lap.durationSeconds, flag))
            }
            val best = result.best
            appendLine("  ${result.cleanLaps.size} clean of ${result.laps.size}")
            best?.let { appendLine("  best %.3f s".format(it.durationSeconds)) }

            MicroSectors.analyse(session, result)?.let { a ->
                appendLine()
                appendLine("  vs your lap ${a.referenceLapIndex}:")
                for (split in a.splits.sortedBy { it.lapIndex }) {
                    if (split.lapIndex == a.referenceLapIndex) continue
                    val losses = a.worstLosses(split.lapIndex, limit = 1)
                    val where = losses.firstOrNull()
                        ?.let { "%+.2f s at %s".format(it.secondsLost, it.description) }
                        ?: "nothing stands out"
                    appendLine("   %2d  %+6.2f s  %s".format(
                        split.lapIndex, split.totalSeconds - a.reference.totalSeconds, where,
                    ))
                }
                appendLine("  theoretical best %.3f s".format(a.theoreticalBestSeconds))
            }
        }
    }

    fun summarise(file: File): String {
        val summary = LogReader.open(file).use { reader ->
            val s = SessionSummarizer()
            reader.records().forEach(s::accept)
            s.summarize(reader.truncated)
        }
        return buildString {
            val i = summary.integrity
            appendLine(if (i.isClean) "  CLEAN — ${i.totalRecords} records" else "  NOT CLEAN")
            if (i.truncated) appendLine("  truncated: capture was interrupted")
            if (i.captureErrors.isNotEmpty()) {
                for (e in i.captureErrors) appendLine("  ERROR ${e.kind}: ${e.count}")
            }
            appendLine("  %.1f minutes".format(summary.durationSeconds / 60))
            for (c in summary.channels) {
                appendLine("  %-12s %7d  %6.1f Hz".format(c.channel, c.count, c.medianRateHz))
            }
            val g = summary.gnss
            appendLine("  fixes ${g.fixCount}, raw ${g.measurementCount}, max sats ${g.maxSatellitesUsed}")
            val r = summary.rawProcessing
            appendLine(if (r.isReady) "  raw GNSS: READY for later processing" else "  raw GNSS: missing ${r.missing.joinToString(", ")}")
            summary.minThermalHeadroom?.let {
                appendLine("  thermal headroom fell to %.2f".format(it))
            }
            val worstThermal = summary.thermalStatusCounts.keys.maxOrNull() ?: 0
            if (worstThermal >= 2) appendLine("  THROTTLED during this session — rates above are not the hardware's best")
        }
    }
}
