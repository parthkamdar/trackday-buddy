package com.trackdaybuddy.replay

import com.trackdaybuddy.core.compare.LapComparator
import com.trackdaybuddy.core.compare.LapComparison
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.compare.RaceChronoCsv
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File

/**
 * Times a session with our pipeline, reads another system's lap list, and reports
 * where the two disagree.
 *
 * This is the trackday evening, as one command. Without it, every comparison is a
 * spreadsheet built by hand from two apps' outputs, which is slow enough that it gets
 * done once and then not again — and the competitive-baseline gate in
 * handbook/11-engineering.html §5 is a gate precisely because it has to be re-run on every
 * fixture, forever.
 *
 * ```
 * tdb compare <session.tdblog> --track <file.tdbtrack> --reference <export.csv>
 * ```
 *
 * Exit codes follow the rest of the CLI: 0 when the gate passes, 1 when it fails or
 * the two lap lists could not be aligned, 2 for a usage or file error.
 */
internal object Compare {

    fun run(args: List<String>): Int {
        // Argument handling follows the same pattern as Laps.run — the closest prior art,
        // because compare takes the same --track and adds --reference.
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && (i == 0 || !args[i - 1].startsWith("--"))
        }
        val path = positional.firstOrNull()
        if (path == null) {
            System.err.println("compare needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }
        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        if (trackPath == null) {
            System.err.println("compare needs --track <file.tdbtrack>: a lap time is meaningless without a line")
            return 2
        }
        val trackFile = File(trackPath)
        if (!trackFile.isFile) {
            System.err.println("not a file: $trackPath")
            return 2
        }
        val referencePath = args.indexOf("--reference").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        if (referencePath == null) {
            System.err.println("compare needs --reference <export.csv>: nothing to compare against")
            return 2
        }
        val referenceFile = File(referencePath)
        if (!referenceFile.isFile) {
            System.err.println("not a file: $referencePath")
            return 2
        }

        val track = TrackDefinition.fromJson(trackFile.readText())
        val startFinish = track.startFinish
        if (startFinish == null) {
            System.err.println("NO START/FINISH in ${track.name}.")
            System.err.println("  A line is a human decision and we refuse to guess one (handbook/10 §2.5).")
            System.err.println("  Assign it with: tdb import-track ... --start-finish \"<line name>\"")
            return 2
        }

        val referenceSession = try {
            RaceChronoCsv.parse(referenceFile.readText())
        } catch (e: IllegalArgumentException) {
            System.err.println("could not read $referencePath: ${e.message}")
            return 2
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val lapResult = LapDetector.detect(session, startFinish, TrackFrame.of(track, session.frame))

        val comparison = LapComparator.compare(lapResult.laps, referenceSession.laps)
        print(render(comparison, file.name, referenceFile.name))

        return if (comparison.gatePasses) 0 else 1
    }

    /**
     * The report, as text, with no file or clock in it so a test can pin it.
     *
     * Leads with the alignment — how many laps matched, at what shift, and how many
     * fell off each end — because every number under it is conditional on that being
     * right. A σ computed over four laps of an eleven-lap session is not a baseline,
     * it is a coincidence, and the reader has to see that before the verdict.
     */
    fun render(
        comparison: LapComparison,
        ourSource: String,
        referenceSource: String,
    ): String = buildString {
        appendLine("=" .repeat(72))
        appendLine("  $ourSource")
        appendLine("  vs $referenceSource")
        appendLine("=" .repeat(72))
        appendLine()

        if (comparison.pairs.isEmpty()) {
            // Nothing was aligned — print the note and no statistics at all.
            // σ over zero laps is 0.0, and "σ = 0 ms" would read as perfect agreement.
            appendLine("COULD NOT ALIGN")
            appendLine("  ${comparison.note}")
            if (comparison.ourUnmatched > 0) {
                appendLine("  our laps unmatched: ${comparison.ourUnmatched}")
            }
            if (comparison.referenceUnmatched > 0) {
                appendLine("  reference laps unmatched: ${comparison.referenceUnmatched}")
            }
            appendLine()
            appendLine("RESULT  FAIL")
            return@buildString
        }

        // Alignment summary — this must come before any statistic, because every number
        // underneath is conditional on the alignment being right.
        appendLine("ALIGNMENT")
        appendLine("  matched laps     ${comparison.pairs.size}")
        appendLine("  shift            ${comparison.shift}  (positive = reference had more laps at the front)")
        if (comparison.ourUnmatched > 0 || comparison.referenceUnmatched > 0) {
            if (comparison.ourUnmatched > 0) {
                appendLine("  our unmatched    ${comparison.ourUnmatched}")
            }
            if (comparison.referenceUnmatched > 0) {
                appendLine("  ref unmatched    ${comparison.referenceUnmatched}  (unmatched or unpaired)")
            }
        }
        appendLine()

        // Per-lap table: our index, their number, both times, delta in ms, unclean flag.
        appendLine("  our   ref     ours         theirs       delta")
        for (pair in comparison.pairs) {
            val flag = if (!pair.ourLapWasClean) "  <- unclean" else ""
            appendLine(
                "  %3d   %3d   %9.3f s   %9.3f s   %+7.0f ms%s".format(
                    pair.ourIndex,
                    pair.referenceNumber,
                    pair.ourSeconds,
                    pair.referenceSeconds,
                    pair.deltaMs,
                    flag,
                ),
            )
        }
        appendLine()

        // Statistics: offset, σ, then the verdict.
        appendLine("STATISTICS")
        appendLine("  offset           %.1f ms  (line-placement difference, not an error)".format(comparison.offsetMs))
        appendLine("  sigma            %.4f ms  (gate: < %.0f ms)".format(comparison.sigmaMs, LapComparator.COMPETITIVE_BASELINE_SIGMA_MS))
        appendLine()

        val verdict = if (comparison.gatePasses) "PASS" else "FAIL"
        appendLine("RESULT  $verdict")
    }
}
