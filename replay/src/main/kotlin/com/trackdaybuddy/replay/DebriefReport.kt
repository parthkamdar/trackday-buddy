package com.trackdaybuddy.replay

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.DebriefBuilder
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.SectorTiming
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackTraceBuilder
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale

/**
 * The debrief, as a rider would read it — Layer 1 then Layer 2.
 *
 * The whole pipeline in one command: ingest, laps, track frame, segmentation, corner
 * table, findings. It is also the honest demonstration of what
 * docs/decisions/0008-build-and-validation-are-separate-tracks.md costs right now —
 * the findings are made, ranked, and then every one of them is withheld, because no
 * metric has been checked against a reference at a track.
 */
internal object DebriefReport {

    fun run(args: List<String>): Int {
        val path = args.firstOrNull { !it.startsWith("--") }
            ?: return fail("debrief needs a path to a .tdblog file")
        val file = File(path)
        if (!file.isFile) return fail("not a file: $path")

        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
            ?: return fail("debrief needs --track <file.tdbtrack>")
        val trackFile = File(trackPath)
        if (!trackFile.isFile) return fail("not a file: $trackPath")

        val track = TrackDefinition.fromJson(trackFile.readText())
        val startFinish = track.startFinish
            ?: return fail("${track.name} has no start/finish line, so it has no laps")

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val laps = LapDetector.detect(session, startFinish)

        val frame = TrackFrame.of(track, session.frame)
        val segmentation = frame?.let { AutoSectors.segment(it) }
        val trace = frame?.let { TrackTraceBuilder.build(session, laps, it) }
        val table = if (trace != null && segmentation != null) {
            CornerMetrics.build(trace, segmentation)
        } else {
            null
        }
        val sectors = if (trace != null && segmentation != null) {
            SectorTiming.analyse(trace, AutoSectors.sectors(segmentation))
        } else {
            null
        }

        if (table == null) {
            println("${track.name} has no centreline, so there are no corners to report on.")
            println("  Lap times still work. Add a centreline with: tdb import-osm")
        }

        val debrief = DebriefBuilder.build(
            laps,
            table ?: com.trackdaybuddy.core.metric.MetricTable(
                emptyList(), emptyList(),
                Metric.suppressed(
                    com.trackdaybuddy.core.metric.SuppressionReason.CORNER_NOT_SEGMENTED,
                ),
                "no centreline",
            ),
            sectors,
        )
        print(render(debrief, track.name, file.name))
        return 0
    }

    private fun fail(message: String): Int {
        System.err.println(message)
        return 2
    }

    fun render(debrief: Debrief, trackName: String, sessionName: String): String = buildString {
        appendLine("$trackName — $sessionName")
        appendLine()

        appendLine("THREE THINGS")
        if (debrief.findings.isEmpty()) {
            appendLine("  nothing to show.")
            if (debrief.note.isNotBlank()) appendLine("  ${debrief.note}.")
        }
        for ((i, finding) in debrief.findings.withIndex()) {
            appendLine("  ${i + 1}. ${finding.headline}")
            appendLine("     ${finding.detail}")
        }
        appendLine()

        val card = debrief.card
        appendLine("SESSION")
        appendLine("  ${card.cleanLaps} of ${card.totalLaps} laps clean")
        card.bestLapSeconds?.let { appendLine("  best          %8.2f s".format(Locale.ROOT, it)) }
        card.theoreticalBestSeconds?.let {
            appendLine("  theoretical   %8.2f s".format(Locale.ROOT, it))
        }
        card.gapSeconds?.let {
            appendLine("  on the table  %8.2f s  (your own best pieces, joined up)".format(Locale.ROOT, it))
        }
        appendLine("  consistency   ${describe(card.lapTimeSigma, "s")}")
        appendLine()
        // Numbered by position, not by Lap.index: the detector numbers laps from the
        // crossing that opened them, so the first complete lap of a session is lap 1
        // to a rider and index 1 to the detector, and a session that started mid-lap
        // would be off by one again.
        for ((position, lap) in card.laps.withIndex()) {
            appendLine(
                "  lap %2d  %8.2f s  %s".format(
                    Locale.ROOT, position + 1, lap.seconds,
                    if (lap.isClean) "" else lap.reason,
                ).trimEnd(),
            )
        }

        if (debrief.withheld.isNotEmpty()) {
            appendLine()
            appendLine("WITHHELD (${debrief.withheld.size})")
            appendLine("  Found, ranked, and not shown. Each one is waiting on a fixture.")
            for (finding in debrief.withheld) {
                val cost = finding.timeCostSeconds.let {
                    if (it is Metric.Known) " [%.2f s a lap]".format(Locale.ROOT, it.value) else ""
                }
                appendLine("  · ${finding.headline}$cost")
                val why = finding.backing
                if (why is Metric.Suppressed) appendLine("      ${why.reason.riderFacing}")
            }
        }
    }

    /** A metric as a rider would see it: the number, or the sentence saying why not. */
    private fun describe(metric: Metric, unit: String): String = when (metric) {
        is Metric.Known -> "±%.2f %s (±%.2f)".format(
            Locale.ROOT, metric.value, unit, metric.uncertainty,
        )
        is Metric.Suppressed -> metric.reason.riderFacing
    }
}
