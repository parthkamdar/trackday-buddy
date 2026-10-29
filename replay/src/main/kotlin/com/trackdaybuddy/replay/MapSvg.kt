package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.GeoBounds
import com.trackdaybuddy.core.map.LineGeometry
import com.trackdaybuddy.core.map.MapBounds
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.map.WebMercator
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
 * track file's timing lines laid over it, and optionally a satellite image behind.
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
 *
 * With `--satellite` the geometry is projected through Web Mercator to line up with the
 * image. Without it, the same data is drawn in the session's ENU frame. Both paths are
 * supported on purpose: the backdrop is a presentation layer that may be absent, and
 * nothing may depend on it (ADR 0006).
 */
internal object MapSvg {

    private const val VIEW_WIDTH = 1000.0
    private const val VIEW_HEIGHT = 700.0
    private const val MARGIN = 40.0

    /**
     * How wide to draw a track that does not say how wide it is.
     *
     * An assumption, stated rather than hidden: OSM carries no width for Aruani, and a
     * kart circuit runs 6-8 m. Once a centreline is averaged from the rider's own laps
     * the width can be measured from how much of it they actually use, which is both
     * real and more useful.
     */
    private const val TRACK_WIDTH_M = 7.0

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
        val wantSatellite = "--satellite" in args

        val fixes = readFixes(session)
        if (fixes.isEmpty()) {
            System.err.println("no GNSS fixes in ${session.name} — nothing to draw")
            return 1
        }

        val frame = EnuFrame(GeoPoint(fixes[0].latDeg, fixes[0].lonDeg))
        val geoPoints = fixes.map { GeoPoint(it.latDeg, it.lonDeg) }
        val lines = buildList {
            track?.startFinish?.let { add(TrackMap.lineGeometry(it, frame) to true) }
            track?.sectors?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
            track?.unclassifiedLines?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
        }
        // Bound the trajectory and the lines together, so an imported line far from where
        // the session was ridden is visible rather than cropped out.
        val lineGeo = lines.flatMap { listOf(frame.toGeo(it.first.a), frame.toGeo(it.first.b)) }

        var satellite: Satellite.Image? = null
        if (wantSatellite) {
            val token = Satellite.token(repoRoot())
            if (token == null) {
                System.err.println(Satellite.missingTokenHelp())
            } else {
                val bounds = GeoBounds.of(geoPoints + lineGeo)
                val req = Satellite.request(bounds, 1000, 700, token)
                Satellite.fetch(req)
                    .onSuccess { satellite = it }
                    .onFailure { System.err.println("satellite backdrop skipped: ${it.message}") }
            }
        }

        val svg = if (satellite != null) {
            renderOverSatellite(session.name, track, fixes, lines, frame, satellite!!)
        } else {
            val enu = geoPoints.map { frame.toEnu(it) }
            val bounds = TrackMap.bounds(enu + lines.flatMap { listOf(it.first.a, it.first.b) })
            renderGeometry(session.name, track, fixes, enu, lines, bounds)
        }

        if (outPath != null) {
            File(outPath).writeText(svg)
            println("wrote $outPath")
            val km = pathLengthM(fixes) / 1000.0
            println("  %d fixes, %.2f km ridden".format(fixes.size, km))
            satellite?.let {
                println("  satellite: zoom %d, %dx%d @2x, %d KB embedded".format(
                    it.request.zoom, it.request.widthPx, it.request.heightPx, it.bytes / 1024,
                ))
            }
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

    /** Walks up for the repository root, so the token file is found from any working directory. */
    private fun repoRoot(): File {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            if (File(dir, ".git").exists()) return dir
            dir = dir.parentFile
        }
        return File(System.getProperty("user.dir"))
    }

    private fun readFixes(file: File): List<LogRecord.GnssFix> =
        LogReader.open(file).use { reader ->
            reader.records().filterIsInstance<LogRecord.GnssFix>().toList()
        }

    private fun renderOverSatellite(
        sessionName: String,
        track: TrackDefinition?,
        fixes: List<LogRecord.GnssFix>,
        lines: List<Pair<LineGeometry, Boolean>>,
        /**
         * The session's own frame — the one the line geometry was built in. Making a new
         * frame here and converting through it would silently shift every timing line by
         * the distance from the first fix to the image centre.
         */
        frame: EnuFrame,
        image: Satellite.Image,
    ): String = buildString {
        val r = image.request
        val w = r.widthPx.toDouble()
        val h = r.heightPx.toDouble()
        fun project(p: GeoPoint) = WebMercator.toImagePixels(p, r.center, r.zoom, r.widthPx, r.heightPx)

        val speeds = fixes.map { it.speedMps.toDouble() }
        val maxSpeed = speeds.maxOrNull()?.takeIf { it > 0.1 } ?: 1.0
        val pts = fixes.map { project(GeoPoint(it.latDeg, it.lonDeg)) }

        appendLine("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${fmt(w)} ${fmt(h)}" width="${fmt(w)}" height="${fmt(h)}">""")
        appendLine("""<style>text{font-family:ui-monospace,Menlo,Consolas,monospace}</style>""")
        // The image bytes, not the URL — a URL would carry the access token.
        appendLine("""<image x="0" y="0" width="${fmt(w)}" height="${fmt(h)}" href="${image.dataUri}"/>""")

        val mpp = WebMercator.metresPerPixel(r.center.latDeg, r.zoom)
        centerline(track, TRACK_WIDTH_M, mpp) { project(it) }
        trajectory(pts, speeds, maxSpeed)
        timingLines(lines) { project(frame.toGeo(it)) }
        scaleBar(mpp, w, h)
        legend(sessionName, track, fixes, maxSpeed, w, h, satellite = true)
        appendLine("</svg>")
    }

    private fun renderGeometry(
        sessionName: String,
        track: TrackDefinition?,
        fixes: List<LogRecord.GnssFix>,
        points: List<Vec3>,
        lines: List<Pair<LineGeometry, Boolean>>,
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

        val frame = EnuFrame(GeoPoint(fixes[0].latDeg, fixes[0].lonDeg))
        centerline(track, TRACK_WIDTH_M, bounds.metresPerUnit(w, h)) { project(frame.toEnu(it)) }
        trajectory(points.map { project(it) }, speeds, maxSpeed)
        timingLines(lines) { project(it) }

        scaleBar(bounds.metresPerUnit(w, h), VIEW_WIDTH, VIEW_HEIGHT)
        legend(sessionName, track, fixes, maxSpeed, VIEW_WIDTH, VIEW_HEIGHT, satellite = false)
        appendLine("</svg>")
    }

    /**
     * The track itself, drawn at its width rather than as a hairline.
     *
     * A centreline tells a rider nothing about whether they used the track; a surface
     * with their line inside it does (docs/10-product-spec.md §2.6). Width is not in the
     * OSM data for a kart track, so it is stated here as an assumption rather than
     * implied as a measurement — and the legend says so.
     */
    private fun StringBuilder.centerline(
        track: TrackDefinition?,
        widthM: Double,
        metresPerUnit: Double,
        project: (GeoPoint) -> Pair<Double, Double>,
    ) {
        val points = track?.centerline.orEmpty()
        if (points.size < 2) return
        val path = points.mapIndexed { i, p ->
            val (x, y) = project(GeoPoint(p.latDeg, p.lonDeg))
            "${if (i == 0) "M" else "L"}${fmt(x)} ${fmt(y)}"
        }.joinToString(" ")
        val strokeUnits = widthM / metresPerUnit
        appendLine("""<path d="$path" fill="none" stroke="#ffffff" stroke-opacity="0.22" stroke-width="${fmt(strokeUnits)}" stroke-linejoin="round" stroke-linecap="round"/>""")
        appendLine("""<path d="$path" fill="none" stroke="#ffffff" stroke-opacity="0.30" stroke-width="1" stroke-dasharray="3 9"/>""")
    }

    private fun StringBuilder.trajectory(
        pts: List<Pair<Double, Double>>,
        speeds: List<Double>,
        maxSpeed: Double,
    ) {
        appendLine("""<g stroke-width="3" stroke-linecap="round" fill="none">""")
        for (i in 0 until pts.size - 1) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[i + 1]
            appendLine("""<line x1="${fmt(x1)}" y1="${fmt(y1)}" x2="${fmt(x2)}" y2="${fmt(y2)}" stroke="${speedColour(speeds[i] / maxSpeed)}"/>""")
        }
        appendLine("</g>")
        appendLine("""<g fill="#ffffff" fill-opacity="0.75">""")
        for ((x, y) in pts) {
            appendLine("""<circle cx="${fmt(x)}" cy="${fmt(y)}" r="1.7"/>""")
        }
        appendLine("</g>")
    }

    private fun StringBuilder.timingLines(
        lines: List<Pair<LineGeometry, Boolean>>,
        project: (Vec3) -> Pair<Double, Double>,
    ) {
        if (lines.isEmpty()) return
        for ((line, isStartFinish) in lines) {
            val (ax, ay) = project(line.a)
            val (bx, by) = project(line.b)
            val colour = if (isStartFinish) "#ff4d4d" else "#ffc44d"
            val dash = if (line.bearingKnown) "" else """ stroke-dasharray="6 4""""
            appendLine("""<line x1="${fmt(ax)}" y1="${fmt(ay)}" x2="${fmt(bx)}" y2="${fmt(by)}" stroke="$colour" stroke-width="3.5"$dash/>""")
            val label = if (line.bearingKnown) line.name else "${line.name} (no bearing)"
            // Roughly 7 px per character at this size. A label that would run past the
            // right edge is anchored from its other end instead of being cropped.
            val wouldOverrun = bx + 6 + label.length * 7 > VIEW_WIDTH
            val anchor = if (wouldOverrun) """ text-anchor="end"""" else ""
            val labelX = if (wouldOverrun) bx - 6 else bx + 6
            appendLine("""<text x="${fmt(labelX)}" y="${fmt(by - 4)}" font-size="12" fill="$colour" stroke="#000" stroke-width="2.5" paint-order="stroke"$anchor>${escape(label)}</text>""")
        }
    }

    private fun StringBuilder.scaleBar(metresPerUnit: Double, w: Double, h: Double) {
        val rough = 150.0 * metresPerUnit
        val magnitude = 10.0.pow(log10(rough).toInt().toDouble())
        val nice = listOf(1.0, 2.0, 5.0, 10.0).map { it * magnitude }
            .minByOrNull { abs(it - rough) } ?: rough
        val px = nice / metresPerUnit
        val y = h - 22.0
        appendLine("""<line x1="${fmt(MARGIN)}" y1="${fmt(y)}" x2="${fmt(MARGIN + px)}" y2="${fmt(y)}" stroke="#ffffff" stroke-width="2.5"/>""")
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y - 6)}" font-size="11" fill="#ffffff" stroke="#000" stroke-width="2.5" paint-order="stroke">${nice.roundToInt()} m</text>""")
        appendLine("""<text x="${fmt(w - MARGIN)}" y="${fmt(y)}" font-size="11" fill="#ffffff" stroke="#000" stroke-width="2.5" paint-order="stroke" text-anchor="end">N ↑</text>""")
    }

    private fun StringBuilder.legend(
        sessionName: String,
        track: TrackDefinition?,
        fixes: List<LogRecord.GnssFix>,
        maxSpeedMps: Double,
        w: Double,
        h: Double,
        satellite: Boolean,
    ) {
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(26.0)}" font-size="14" fill="#ffffff" stroke="#000" stroke-width="3" paint-order="stroke">${escape(sessionName)}</text>""")
        val detail = buildString {
            append("%d fixes at 1 Hz · top %.0f km/h".format(fixes.size, maxSpeedMps * 3.6))
            if (track != null) append(" · track: ${track.name}")
            if (track != null && track.attribution.isNotBlank()) append(" · ${track.attribution}")
            // Required when attribution=false is sent to the static-images endpoint.
            if (satellite) append(" · © Mapbox © OpenStreetMap © Maxar")
        }
        // Two lines, not one. They shared a row until the detail grew long enough to
        // run underneath the note, which made both unreadable in the one place a rider
        // would be squinting at a phone in the sun.
        appendLine("""<text x="${fmt(w - MARGIN)}" y="${fmt(h - 60.0)}" font-size="10.5" fill="#aab2c0" stroke="#000" stroke-width="2.5" paint-order="stroke" text-anchor="end">dots are fixes; the line between them is drawn, not measured</text>""")
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(h - 44.0)}" font-size="11" fill="#dfe3ea" stroke="#000" stroke-width="2.5" paint-order="stroke">${escape(detail)}</text>""")
    }

    /** Blue (slow) through to yellow (fastest in this session). Relative, never absolute. */
    private fun speedColour(fraction: Double): String {
        val t = fraction.coerceIn(0.0, 1.0)
        return "rgb(${(60 + 195 * t).roundToInt()},${(110 + 100 * t).roundToInt()},${(230 - 150 * t).roundToInt()})"
    }

    /**
     * Distance ridden, from speed rather than from summing the gaps between fixes.
     *
     * Summing positions looks obvious and is badly wrong once they are noisy: at the
     * 8 m accuracy the Note 10 reports while moving, it overstates the distance by about
     * a third. See [com.trackdaybuddy.core.lap.LapDetector].
     */
    private fun pathLengthM(fixes: List<LogRecord.GnssFix>): Double {
        var total = 0.0
        for (i in 0 until fixes.size - 1) {
            val dt = (fixes[i + 1].tNanos - fixes[i].tNanos) / 1e9
            if (dt > 0) total += (fixes[i].speedMps + fixes[i + 1].speedMps) / 2.0 * dt
        }
        return total
    }

    private fun fmt(v: Double): String = String.format(Locale.ROOT, "%.1f", v)

    private fun escape(s: String): String =
        s.replace("&", "&amp;").replace("<", "&lt;").replace(">", "&gt;")
}
