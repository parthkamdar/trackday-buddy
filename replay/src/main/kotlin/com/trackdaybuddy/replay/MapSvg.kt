package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.MapBounds
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Draws a session as a track map: the ridden trajectory, coloured by speed, with a
 * track file's timing lines laid over it.
 *
 * This exists because nearly every mistake this project has made so far was invisible in
 * a table of numbers and would have been obvious in a picture — a start/finish line in
 * the wrong place produces entirely plausible lap times, and no amount of inspecting
 * record counts catches it.
 *
 * **The dots are the data; the line between them is drawn, not measured.** GNSS arrives
 * at 1 Hz, so at 100 km/h consecutive fixes are about 28 m apart. The map shows every
 * fix as a dot for exactly that reason: it is honest about the sampling rate instead of
 * implying a smooth path we did not observe (docs/13-metrics-feasibility.md).
 */
internal object MapSvg {

    private const val VIEW_WIDTH = 1000.0
    private const val VIEW_HEIGHT = 700.0
    private const val MARGIN = 40.0

    fun run(args: List<String>): Int {
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && (i == 0 || !args[i - 1].startsWith("--"))
        }
        val path = positional.firstOrNull()
        if (path == null) {
            System.err.println("map needs a path to a .tdblog file")
            return 2
        }
        val session = File(path)
        if (!session.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        val track = trackPath?.let {
            val f = File(it)
            if (!f.isFile) {
                System.err.println("not a file: $it")
                return 2
            }
            TrackDefinition.fromJson(f.readText())
        }
        val outPath = args.indexOf("--out").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }

        val fixes = readFixes(session)
        if (fixes.isEmpty()) {
            System.err.println("no GNSS fixes in ${session.name} — nothing to draw")
            return 1
        }

        // One frame for the whole map, at the first fix, exactly as a session would do it.
        val frame = EnuFrame(GeoPoint(fixes[0].latDeg, fixes[0].lonDeg))
        val points = fixes.map { frame.toEnu(GeoPoint(it.latDeg, it.lonDeg)) }
        val lines = buildList {
            track?.startFinish?.let { add(TrackMap.lineGeometry(it, frame) to true) }
            track?.sectors?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
            track?.unclassifiedLines?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
        }

        // Bound the trajectory and the lines together, so an imported line that sits a
        // long way from where the session was ridden is visible rather than cropped out.
        val bounds = TrackMap.bounds(points + lines.flatMap { listOf(it.first.a, it.first.b) })
        val svg = render(session.name, track, fixes, points, lines, bounds)

        if (outPath != null) {
            File(outPath).writeText(svg)
            val km = pathLengthM(points) / 1000.0
            println("wrote $outPath")
            println("  %d fixes, %.2f km ridden, %.0f x %.0f m extent".format(
                fixes.size, km, bounds.widthM, bounds.heightM,
            ))
            if (track != null) {
                println("  track ${track.name}: ${lines.size} line(s) drawn")
                if (track.startFinish == null) {
                    println("  NOTE: no start/finish assigned — no lap timing is possible from this file")
                }
            }
        } else {
            print(svg)
        }
        return 0
    }

    private fun readFixes(file: File): List<LogRecord.GnssFix> =
        LogReader.open(file).use { reader ->
            reader.records().filterIsInstance<LogRecord.GnssFix>().toList()
        }

    private fun render(
        sessionName: String,
        track: TrackDefinition?,
        fixes: List<LogRecord.GnssFix>,
        points: List<Vec3>,
        lines: List<Pair<com.trackdaybuddy.core.map.LineGeometry, Boolean>>,
        bounds: MapBounds,
    ): String = buildString {
        val w = VIEW_WIDTH - 2 * MARGIN
        val h = VIEW_HEIGHT - 2 * MARGIN
        fun project(p: Vec3): Pair<Double, Double> {
            val (x, y) = bounds.project(p, w, h)
            return (x + MARGIN) to (y + MARGIN)
        }

        val speeds = fixes.map { it.speedMps.toDouble() }
        val maxSpeed = speeds.maxOrNull()?.takeIf { it > 0.1 } ?: 1.0

        appendLine("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${fmt(VIEW_WIDTH)} ${fmt(VIEW_HEIGHT)}" width="${fmt(VIEW_WIDTH)}" height="${fmt(VIEW_HEIGHT)}">""")
        appendLine("""<rect width="100%" height="100%" fill="#111318"/>""")
        appendLine("""<style>text{font-family:ui-monospace,Menlo,Consolas,monospace;fill:#c8ccd4}</style>""")

        // Trajectory, one segment per fix pair so each can carry its own speed colour.
        appendLine("""<g stroke-width="2.5" stroke-linecap="round" fill="none">""")
        for (i in 0 until points.size - 1) {
            val (x1, y1) = project(points[i])
            val (x2, y2) = project(points[i + 1])
            val colour = speedColour(speeds[i] / maxSpeed)
            appendLine("""<line x1="${fmt(x1)}" y1="${fmt(y1)}" x2="${fmt(x2)}" y2="${fmt(y2)}" stroke="$colour"/>""")
        }
        appendLine("</g>")

        // Every fix, so the 1 Hz sampling is visible rather than hidden by interpolation.
        appendLine("""<g fill="#e8ecf4" fill-opacity="0.55">""")
        for (p in points) {
            val (x, y) = project(p)
            appendLine("""<circle cx="${fmt(x)}" cy="${fmt(y)}" r="1.6"/>""")
        }
        appendLine("</g>")

        for ((line, isStartFinish) in lines) {
            val (ax, ay) = project(line.a)
            val (bx, by) = project(line.b)
            val colour = if (isStartFinish) "#ff4d4d" else "#ffc44d"
            val dash = if (line.bearingKnown) "" else """ stroke-dasharray="6 4""""
            appendLine("""<line x1="${fmt(ax)}" y1="${fmt(ay)}" x2="${fmt(bx)}" y2="${fmt(by)}" stroke="$colour" stroke-width="3"$dash/>""")

            // An arrow through the centre, so the direction of travel is not a guess.
            if (line.bearingKnown) {
                val (cx, cy) = project(line.centre)
                val tipM = 12.0
                val scale = bounds.metresPerUnit(w, h)
                val tx = cx + line.travelEast * tipM / scale
                val ty = cy - line.travelNorth * tipM / scale
                appendLine("""<line x1="${fmt(cx)}" y1="${fmt(cy)}" x2="${fmt(tx)}" y2="${fmt(ty)}" stroke="$colour" stroke-width="1.5" marker-end="url(#arrow)"/>""")
            }
            val (lx, ly) = project(line.b)
            val label = if (line.bearingKnown) line.name else "${line.name} (no bearing)"
            appendLine("""<text x="${fmt(lx + 6)}" y="${fmt(ly - 4)}" font-size="12" fill="$colour">${escape(label)}</text>""")
        }

        appendLine("""<defs><marker id="arrow" viewBox="0 0 10 10" refX="8" refY="5" markerWidth="5" markerHeight="5" orient="auto-start-reverse"><path d="M0,0 L10,5 L0,10 z" fill="#ff4d4d"/></marker></defs>""")

        scaleBar(bounds, w, h)
        legend(sessionName, track, fixes, points, maxSpeed)

        appendLine("</svg>")
    }

    private fun StringBuilder.scaleBar(bounds: MapBounds, w: Double, h: Double) {
        val scale = bounds.metresPerUnit(w, h)
        // A round number of metres that lands near 150 drawn units.
        val rough = 150.0 * scale
        val magnitude = 10.0.pow(log10(rough).toInt().toDouble())
        val nice = listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }
            .minByOrNull { abs(it - rough) } ?: rough
        val px = nice / scale
        val y = VIEW_HEIGHT - 22.0
        appendLine("""<line x1="${fmt(MARGIN)}" y1="${fmt(y)}" x2="${fmt(MARGIN + px)}" y2="${fmt(y)}" stroke="#c8ccd4" stroke-width="2"/>""")
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y - 6)}" font-size="11">${nice.roundToInt()} m</text>""")
        appendLine("""<text x="${fmt(VIEW_WIDTH - MARGIN)}" y="${fmt(y)}" font-size="11" text-anchor="end">N ↑</text>""")
    }

    private fun StringBuilder.legend(
        sessionName: String,
        track: TrackDefinition?,
        fixes: List<LogRecord.GnssFix>,
        points: List<Vec3>,
        maxSpeedMps: Double,
    ) {
        var y = MARGIN - 18.0
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y)}" font-size="14" fill="#e8ecf4">${escape(sessionName)}</text>""")
        y = VIEW_HEIGHT - 44.0
        val km = pathLengthM(points) / 1000.0
        val detail = buildString {
            append("%d fixes at 1 Hz · %.2f km · top %.0f km/h".format(fixes.size, km, maxSpeedMps * 3.6))
            if (track != null) append(" · track: ${track.name}")
        }
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y)}" font-size="11" fill="#8d94a3">${escape(detail)}</text>""")
        appendLine("""<text x="${fmt(VIEW_WIDTH - MARGIN)}" y="${fmt(y)}" font-size="11" fill="#8d94a3" text-anchor="end">dots are fixes; lines between them are drawn, not measured</text>""")
    }

    /** Blue (slow) through to yellow (fastest in this session). Relative, never absolute. */
    private fun speedColour(fraction: Double): String {
        val t = fraction.coerceIn(0.0, 1.0)
        val r = (60 + 195 * t).roundToInt()
        val g = (110 + 100 * t).roundToInt()
        val b = (230 - 150 * t).roundToInt()
        return "rgb($r,$g,$b)"
    }

    private fun pathLengthM(points: List<Vec3>): Double {
        var total = 0.0
        for (i in 0 until points.size - 1) {
            total += (points[i + 1] - points[i]).horizontalNorm
        }
        return total
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
