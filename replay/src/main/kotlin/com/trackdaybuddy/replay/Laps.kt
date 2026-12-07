package com.trackdaybuddy.replay

import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.MicroSectors
import com.trackdaybuddy.core.lap.SectorAnalysis
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale
import kotlin.math.sqrt

/**
 * Ingests a session and times its laps against a track's start/finish line.
 *
 * The report leads with the things that decide whether the numbers below it mean
 * anything — how many fixes were usable, where the frame was anchored, whether anything
 * was rejected — because a lap list printed over bad input looks exactly like a lap list
 * printed over good input.
 */
internal object Laps {

    fun run(args: List<String>): Int {
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && (i == 0 || !args[i - 1].startsWith("--"))
        }
        val path = positional.firstOrNull()
        if (path == null) {
            System.err.println("laps needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }
        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        if (trackPath == null) {
            System.err.println("laps needs --track <file.tdbtrack>: a lap time is meaningless without a line")
            return 2
        }
        val trackFile = File(trackPath)
        if (!trackFile.isFile) {
            System.err.println("not a file: $trackPath")
            return 2
        }
        val track = TrackDefinition.fromJson(trackFile.readText())

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        print(renderIngest(session, file))

        val startFinish = track.startFinish
        if (startFinish == null) {
            println()
            println("NO START/FINISH in ${track.name}.")
            println("  A line is a human decision and we refuse to guess one (handbook/10 §2.5).")
            println("  Assign it with: tdb import-track ... --start-finish \"<line name>\"")
            return 1
        }

        // The circuit's own length is what debounces re-triggers, so the centreline goes
        // in (ADR 0015). Null when the track file carries none, and the note says so.
        val result = LapDetector.detect(session, startFinish, TrackFrame.of(track, session.frame))
        print(renderLaps(result, track))
        MicroSectors.analyse(session, result)?.let { print(renderSectors(it)) }
        return if (result.laps.isEmpty()) 1 else 0
    }

    private fun renderIngest(session: Session, file: File): String = buildString {
        val r = session.ingest
        appendLine("=".repeat(72))
        appendLine("  ${file.name}   ${fmt(session.durationSeconds, 1)} s")
        appendLine("=".repeat(72))
        appendLine()
        appendLine("INGEST")
        appendLine("  fixes            ${r.totalFixes}  (${r.usableFixes} usable)")
        if (r.frameOriginFixIndex > 0) {
            appendLine(
                "  frame origin     fix ${r.frameOriginFixIndex} — the first ${r.frameOriginFixIndex} " +
                    "fix(es) were too poor to anchor on",
            )
        } else {
            appendLine("  frame origin     fix 0")
        }
        for ((reason, n) in r.rejectedFixes) appendLine("  rejected         $n x $reason")
        if (r.outOfOrderDropped > 0) {
            appendLine("  OUT OF ORDER     ${r.outOfOrderDropped} fix(es) had a timestamp that went backwards")
        }
        for (gap in r.gaps) appendLine("  GAP              ${fmt(gap.durationSeconds, 1)} s with no usable fix")
        if (r.isClean && r.rejectedFixes.isEmpty()) appendLine("  clean")
    }

    private fun renderLaps(result: com.trackdaybuddy.core.lap.LapSet, track: TrackDefinition): String =
        buildString {
            appendLine()
            appendLine("LAPS against ${track.name} / ${track.startFinish?.name}")
            if (result.note.isNotBlank()) appendLine("  note: ${result.note}")
            if (result.laps.isEmpty()) {
                appendLine("  none")
                appendLine("  ${result.crossings.size} crossing(s), ${fmt(result.sessionDistanceM / 1000, 2)} km ridden")
                return@buildString
            }

            appendLine()
            appendLine("  lap        time        delta      distance   ")
            val best = result.best
            for (lap in result.laps) {
                val delta = best?.let { lap.durationSeconds - it.durationSeconds }
                val deltaText = when {
                    delta == null -> "       -"
                    lap == best -> "    best"
                    else -> "%+8.3f".format(delta)
                }
                // Boundary first: it is the only one of the three that means the lap
                // *time* is suspect, and it is the one a short-looking lap may be
                // explained by. The mid-lap dropout is last because it costs the lap
                // time nothing — see Lap.interiorGapSeconds.
                val flag = when {
                    lap.stoppedDuringLap ->
                        "  <- stopped for %.0f s".format(lap.standstillSeconds)
                    lap.containsMissedGate -> "  <- a start/finish crossing inside this lap was missed"
                    !lap.boundaryObserved ->
                        "  <- crossing placed across ${lap.boundarySpanIntervals} fix intervals"
                    lap.validity != LapValidity.CLEAN -> "  <- ${lap.validity.riderFacing}"
                    lap.interiorGapSeconds > 0.0 ->
                        "  <- %.0f s dropout mid-lap (lap time unaffected)"
                            .format(lap.interiorGapSeconds)
                    else -> ""
                }
                appendLine(
                    "  %3d   %9s   %s   %7.0f m%s".format(
                        lap.index, clock(lap.durationSeconds), deltaText, lap.distanceM, flag,
                    ),
                )
            }

            val clean = result.cleanLaps
            appendLine()
            appendLine("  ${clean.size} clean of ${result.laps.size}, ${fmt(result.sessionDistanceM / 1000, 2)} km ridden")
            best?.let { appendLine("  best       ${clock(it.durationSeconds)}") }
            if (clean.size >= 2) {
                val times = clean.map { it.durationSeconds }
                val mean = times.average()
                val sd = sqrt(times.sumOf { (it - mean) * (it - mean) } / (times.size - 1))
                appendLine("  spread     sigma ${fmt(sd, 3)} s over ${clean.size} clean laps")
                appendLine("             (consistency is the metric, not the best lap — handbook/10 §1 group A)")
            } else {
                appendLine("  spread     not enough clean laps yet")
            }
        }

    /**
     * Where the time went, not just how much.
     *
     * The lap table above already says a lap was 1.4 s off. This says which 80 metres of
     * track those seconds were spent in, which is the only version a rider can act on.
     */
    private fun renderSectors(a: SectorAnalysis): String = buildString {
        appendLine()
        appendLine("WHERE THE TIME WENT")
        appendLine(
            "  %d slices of %.0f m over a %.0f m lap, against your own lap %d".format(
                a.sliceCount, a.sliceLengthM, a.lapLengthM, a.referenceLapIndex,
            ),
        )
        appendLine()
        for (split in a.splits.sortedBy { it.lapIndex }) {
            if (split.lapIndex == a.referenceLapIndex) {
                appendLine("  lap %2d   %9s   reference".format(split.lapIndex, clock(split.totalSeconds)))
                continue
            }
            val losses = a.worstLosses(split.lapIndex, limit = 2)
            val where = if (losses.isEmpty()) {
                "nothing stands out — the difference is spread thin, or inside the noise"
            } else {
                losses.joinToString("; ") { "%+.2f s at %s".format(it.secondsLost, it.description) }
            }
            appendLine(
                "  lap %2d   %9s   %+6.3f   %s".format(
                    split.lapIndex, clock(split.totalSeconds),
                    split.totalSeconds - a.reference.totalSeconds, where,
                ),
            )
        }
        appendLine()
        appendLine("  theoretical best   ${clock(a.theoreticalBestSeconds)}")
        appendLine(
            "  = your own best in every slice, put together. Not a lap anyone rode, and",
        )
        appendLine("    not someone else's target — it is what you have already each done once.")
    }

    private fun clock(seconds: Double): String {
        val minutes = (seconds / 60).toInt()
        val rest = seconds - minutes * 60
        return if (minutes > 0) "%d:%06.3f".format(minutes, rest) else "%.3f".format(rest)
    }

    private fun fmt(v: Double, dp: Int): String = String.format(Locale.ROOT, "%.${dp}f", v)
}
