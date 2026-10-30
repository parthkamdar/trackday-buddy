package com.trackdaybuddy.replay

import com.trackdaybuddy.core.export.ExportBuilder
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.export.CsvExport
import com.trackdaybuddy.format.export.VboExport
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File

/**
 * `tdb export` — a session in a format something else can open.
 *
 * ```
 * tdb export <session.tdblog> --format csv|vbo [--track <file.tdbtrack>] [-o <out>]
 * ```
 *
 * With no `-o`, the file is written next to the session with the matching extension
 * and the path is printed. With no `--track`, the lap, `s` and `n` columns are empty
 * and the file says why in its own comments — an export without a track is still
 * useful, and refusing to produce one would be worse.
 */
internal object Export {

    fun run(args: List<String>): Int {
        // Argument handling follows the same pattern as Laps.run — the closest prior
        // art. Positional: first arg that is not a flag or a flag-value.
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && !a.startsWith("-") &&
                (i == 0 || (!args[i - 1].startsWith("--") && !args[i - 1].startsWith("-")))
        }
        val path = positional.firstOrNull()
        if (path == null) {
            System.err.println("export needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val format = args.indexOf("--format").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        if (format == null) {
            System.err.println("export needs --format csv|vbo")
            return 2
        }
        if (format !in listOf("csv", "vbo")) {
            System.err.println("unknown format: $format  (supported: csv, vbo)")
            return 2
        }

        // --track is optional; without it, lap, s and n are empty.
        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val track: TrackDefinition? = if (trackPath != null) {
            val trackFile = File(trackPath)
            if (!trackFile.isFile) {
                System.err.println("not a file: $trackPath")
                return 2
            }
            TrackDefinition.fromJson(trackFile.readText())
        } else {
            null
        }

        // -o sets the output path; without it, write next to the session.
        val outputPath = args.indexOf("-o").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }

        // Detect laps only when we have a track with a start/finish line.
        val lapResult: LapSet = if (track?.startFinish != null) {
            LapDetector.detect(session, track.startFinish!!)
        } else {
            LapSet(laps = emptyList(), crossings = emptyList(), sessionDistanceM = 0.0, note = "")
        }

        // Build a TrackFrame in the session's ENU frame for s/n columns.
        val resolvedFrame: TrackFrame? = if (track != null) TrackFrame.of(track, session.frame) else null

        val export = ExportBuilder.build(session, lapResult, resolvedFrame, file.name, track?.name)

        val outFile = if (outputPath != null) {
            File(outputPath)
        } else {
            val baseName = file.nameWithoutExtension
            File(file.parentFile ?: File("."), "$baseName.$format")
        }

        val text = when (format) {
            "csv" -> CsvExport.render(export)
            "vbo" -> VboExport.render(export)
            else -> error("unreachable")
        }
        outFile.writeText(text)

        print(summary(outFile.path, format, export.rows.size, export.notes))

        // An export of zero rows is almost always a session that failed to ingest.
        return if (export.rows.isEmpty()) 1 else 0
    }

    /**
     * Render the report a run prints to stdout: what was written, where, how many rows.
     *
     * Held apart from [run] so it can be tested without a file system.
     */
    fun summary(path: String, format: String, rowCount: Int, notes: List<String>): String =
        buildString {
            if (rowCount == 0) {
                appendLine("wrote $path ($format)")
                appendLine("WARNING: no rows written — the session may have failed to ingest")
            } else {
                appendLine("wrote $path ($format, $rowCount rows)")
            }
            if (notes.isNotEmpty()) {
                appendLine("notes:")
                for (note in notes) appendLine("  $note")
            }
        }
}
