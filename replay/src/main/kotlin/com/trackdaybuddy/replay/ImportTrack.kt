package com.trackdaybuddy.replay

import com.trackdaybuddy.format.track.RaceChronoImport
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import java.io.File
import java.util.Locale

/**
 * `tdb import-track <in.rcz> <out.tdbtrack> [--start-finish "<line name>"]`
 *
 * Converts a RaceChrono track share into a `.tdbtrack`. Without `--start-finish` it
 * writes the track with every line unclassified and prints the candidates, because
 * which line is the start/finish is not something to infer — see
 * RaceChronoImport.parse.
 */
internal object ImportTrack {

    fun run(args: List<String>): Int {
        val positional = args.filterNot { it.startsWith("--") }
        val input = positional.getOrNull(0)
        if (input == null) {
            System.err.println("import-track needs a path to a .rcz file")
            return 2
        }
        val inFile = File(input)
        if (!inFile.isFile) {
            System.err.println("not a file: $input")
            return 2
        }

        val startFinishName = args.indexOf("--start-finish")
            .takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1) }

        val imported = try {
            RaceChronoImport.read(inFile)
        } catch (e: Exception) {
            System.err.println("could not import ${inFile.name}: ${e.message}")
            return 1
        }

        var track = imported.track
        if (startFinishName != null) {
            track = try {
                RaceChronoImport.withStartFinish(track, startFinishName)
            } catch (e: IllegalArgumentException) {
                System.err.println(e.message)
                return 2
            }
        }

        println(render(track, imported.rawTrapTypes))

        val outPath = positional.getOrNull(1) ?: "${track.id}.${TrackDefinition.FILE_EXTENSION}"
        File(outPath).writeText(track.toJson())
        println("wrote $outPath")

        if (!track.isUsableForLapTiming) {
            println()
            println("NOT YET USABLE FOR LAP TIMING - no start/finish assigned.")
            println("Re-run with:  --start-finish \"<one of the names above>\"")
            return 1
        }
        return 0
    }

    private fun render(track: TrackDefinition, rawTypes: List<Int>): String = buildString {
        appendLine("=".repeat(72))
        appendLine("  ${track.name}   id=${track.id}   source=${track.source}")
        appendLine("=".repeat(72))
        appendLine()
        track.startFinish?.let {
            appendLine("START/FINISH")
            appendLine(describe(it))
            appendLine()
        }
        if (track.sectors.isNotEmpty()) {
            appendLine("SECTORS")
            track.sectors.forEach { appendLine(describe(it)) }
            appendLine()
        }
        if (track.unclassifiedLines.isNotEmpty()) {
            appendLine("UNCLASSIFIED LINES  (RaceChrono trap types seen: ${rawTypes.joinToString()})")
            track.unclassifiedLines.forEach { appendLine(describe(it)) }
            appendLine()
        }
        if (track.centerline.isEmpty()) {
            appendLine(
                "No centreline yet. It comes from averaging your own laps, which is both\n" +
                    "more accurate than anything importable and the only route to (s, n).",
            )
        }
    }

    private fun describe(line: TrackLine): String = buildString {
        appendLine("  ${line.name}")
        appendLine(
            "    %.6f, %.6f   width %.0f m   bearing %s   %s".format(
                Locale.ROOT,
                line.centerLatDeg,
                line.centerLonDeg,
                line.widthM,
                line.bearingDeg?.let { "%.0f deg".format(Locale.ROOT, it) } ?: "(not set)",
                if (line.uniDirectional) "one-way" else "both ways",
            ),
        )
        appendLine(
            "    https://www.google.com/maps/search/?api=1&query=%.6f,%.6f".format(
                Locale.ROOT, line.centerLatDeg, line.centerLonDeg,
            ),
        )
    }
}
