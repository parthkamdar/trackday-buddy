package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapBounds
import com.trackdaybuddy.core.map.MapLine
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.PhaseScale
import com.trackdaybuddy.core.map.SpeedScale
import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.map.WebMercator
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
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
 * implying a smooth path we did not observe (handbook/13-metrics-feasibility.html).
 *
 * With `--satellite` the geometry is projected through Web Mercator to line up with the
 * image. Without it, the same data is drawn in the session's ENU frame. Both paths are
 * supported on purpose: the backdrop is a presentation layer that may be absent, and
 * nothing may depend on it (ADR 0006).
 *
 * **One provider, named on the picture.** This reads raw [LogRecord.GnssFix] records
 * rather than building a `Session`, and until 2026-11-08 it ignored
 * [LogRecord.GnssFix.provider] entirely — so on a v3 log, which carries one record per
 * epoch *per registered provider*, it drew all of them as a single polyline. Measured on
 * `track-aruani-s1-20261107`: 2006 records over 682 epochs, 662 `gps` + 662 `gps/legacy`
 * + 682 `FUSED_PROVIDER`, of which 122 epochs held coordinates more than 0.10 m apart
 * and 21 more than 1 m. On `road-bangalore-pocket-r3-20261106` it is far worse — 129
 * epochs spread by over 5 m and one by 34 m. The drawn line was an interleave of up to
 * three streams: three times the points, plus a jump to another receiver's answer and
 * back, at every epoch where they disagreed. It was not any one receiver's trajectory
 * and no stated method produced it, which is the one thing a map must never be
 * (handbook/10-product-spec.html §2.6). `GnssFix.provider`'s own KDoc says it: *"Nothing
 * downstream may assume one provider again."*
 *
 * So `--provider` picks the stream, defaulting to `gps` — the same spelling and the same
 * default as `tdb versus` and `tdb ride`, so the fix count printed here reconciles with
 * theirs on the same log, and `MapOverlayTest` pins that.
 */
internal object MapSvg {

    private const val VIEW_WIDTH = 1000.0
    private const val VIEW_HEIGHT = 700.0
    private const val MARGIN = 40.0

    /**
     * The two colours an overlay draws its rides in.
     *
     * **Colour stops meaning speed as soon as there are two rides.** A single
     * trajectory is coloured by speed through [SpeedScale], which is the right thing
     * when there is one line. Two speed-coloured lines over each other are two lines
     * nobody can tell apart, and the question an overlay is opened to answer — did the
     * two phones see the same route — is a question about identity, not speed. So in
     * overlay mode colour means which log, the legend says so, and the speed ramp is
     * not drawn at all rather than drawn and meaning something else.
     */
    private const val OVERLAY_A = "#4ec9ff"
    private const val OVERLAY_B = "#ffb14e"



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

        val providerName = args.indexOf("--provider").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1) }
        val provider = if (providerName == null) {
            FixProvider.GNSS
        } else {
            ProviderLabel.parse(providerName) ?: run {
                System.err.println(
                    "unknown provider: $providerName (want ${ProviderLabel.OPTION_NAMES})",
                )
                return 2
            }
        }
        val providerLabel = ProviderLabel.of(provider)

        // A second ride, drawn over the first in the first's frame. This is what a
        // two-phone ride is opened to look at: `tdb versus` says the totals differ and
        // this says whether the two receivers put the rider on the same road.
        val overlayPath = args.indexOf("--overlay").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1) }
        val overlayFile = overlayPath?.let {
            val f = File(it)
            if (!f.isFile) {
                System.err.println("not a file: $it")
                return 2
            }
            f
        }

        val read = readFixes(session, provider)
        if (read.chosen.isEmpty()) {
            reportNoFixes(session, provider, read)
            return 1
        }
        val fixes = read.chosen
        // The same provider on both sides, for the reason `tdb versus` gives: drawing
        // one phone's gps stream over the other's FUSED_PROVIDER would show a
        // difference that is entirely an artefact of the choice.
        val overlayRead = overlayFile?.let { readFixes(it, provider) }
        if (overlayFile != null && overlayRead!!.chosen.isEmpty()) {
            reportNoFixes(overlayFile, provider, overlayRead)
            return 1
        }
        val overlayFixes = overlayRead?.chosen

        val frame = EnuFrame(GeoPoint(fixes[0].latDeg, fixes[0].lonDeg))
        val lines = buildList {
            track?.startFinish?.let { add(TrackMap.lineGeometry(it, frame) to true) }
            track?.sectors?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
            track?.unclassifiedLines?.forEach { add(TrackMap.lineGeometry(it, frame) to false) }
        }

        var satellite: Satellite.Image? = null
        if (wantSatellite) {
            val token = Satellite.token(repoRoot())
            if (token == null) {
                System.err.println(Satellite.missingTokenHelp())
            } else {
                when (val plan = satellitePlan(session, overlayFile, provider, track)) {
                    is BackdropFrame.Plan.Suppressed ->
                        System.err.println("satellite backdrop skipped: ${plan.reason}")
                    is BackdropFrame.Plan.Fetch -> {
                        val req = Satellite.request(plan.bounds, token)
                        // Satellite sizes its own request from the bounds. If that ever
                        // drifts from the plan, this is no longer the phone's image.
                        check(req.view == plan.view) {
                            "tdb asked for ${req.view} where the phone would ask for ${plan.view}"
                        }
                        Satellite.fetch(req)
                            .onSuccess { satellite = it }
                            .onFailure { System.err.println("satellite backdrop skipped: ${it.message}") }
                    }
                }
            }
        }

        // One scene, three renderers: this, the satellite variant, and the phone's
        // MapView. The decisions — projection, track width, what counts as fast — are
        // made once in :core, because renderers that each decide for themselves are
        // maps that will eventually disagree (handbook/10-product-spec.html §2.6).
        val baseScene = MapScene.of(
            fixes.first().tNanos.let { t0 ->
                fixes.map {
                    MapFix(
                        it.latDeg,
                        it.lonDeg,
                        it.speedMps.toDouble(),
                        (it.tNanos - t0) / 1e9,
                        it.speedAccuracyMps.toDouble(),
                    )
                }
            },
            track,
            frame,
        )
        // The overlay is built in the FIRST session's frame, not its own. A frame is
        // anchored at its first fix, so a second scene with its own frame would place
        // the second ride relative to where *it* started — which on two phones that
        // began recording a few metres apart shifts the whole overlay by that offset
        // and makes the two lines look like they diverge when they do not.
        val overlayScene = overlayFixes?.let {
            MapScene.of(
                it.first().tNanos.let { t0 ->
                    it.map { f ->
                        MapFix(
                            f.latDeg,
                            f.lonDeg,
                            f.speedMps.toDouble(),
                            (f.tNanos - t0) / 1e9,
                            f.speedAccuracyMps.toDouble(),
                        )
                    }
                },
                track = null,
                frame = frame,
            )
        }
        // Both rides framed together, so neither is cropped and both are at one scale.
        val scene = if (overlayScene == null) {
            baseScene
        } else {
            baseScene.copy(bounds = union(baseScene.bounds, overlayScene.bounds))
        }

        val overlayName = overlayFile?.name
        val svg = if (satellite != null) {
            renderOverSatellite(
                session.name, scene, fixes.size, frame, satellite, overlayScene, overlayName,
                providerLabel,
            )
        } else {
            renderGeometry(session.name, scene, fixes.size, overlayScene, overlayName, providerLabel)
        }

        if (outPath != null) {
            File(outPath).writeText(svg)
            println("wrote $outPath")
            // The count is AFTER filtering, and the provider is named beside it, so
            // this line reconciles with `tdb versus` on the same log. It did not
            // before: map said 2006 where versus said 662 for the same session,
            // because map was counting three streams as one.
            println("  ${fixes.size} $providerLabel fixes of ${read.total}, ${dopplerKm(fixes)}")
            if (overlayScene != null) {
                println(
                    "  overlay ${overlayFile!!.name}: ${overlayFixes!!.size} $providerLabel " +
                        "fixes of ${overlayRead!!.total}, ${dopplerKm(overlayFixes)}",
                )
                println("  colour is which log, not speed — see the legend")
            }
            if (read.census.size > 1 || overlayRead?.census?.size ?: 0 > 1) {
                println("  other streams in these logs were not drawn — see --provider")
            }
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

    /**
     * What to fetch behind this map: the phone's own decision, made by the phone's own
     * function.
     *
     * The phone opens a session as `SessionIngest.ingest` over the log and frames the
     * imagery on what it draws, which is the usable fixes ([BackdropFrame.plan]). This
     * reads the log the same way, with the same provider, so for a single session the
     * two ask Mapbox for the same file — the property the cache and every
     * desktop-versus-phone comparison rest on. Framing on this map's own trajectory
     * instead, which holds every record including the rejected ones, asked for
     * 242x465 where the phone asked for 240x462 on the Pixel walk.
     *
     * With `--overlay` there is no phone equivalent, so both rides' usable fixes are
     * framed together, still through the same function.
     */
    internal fun satellitePlan(
        log: File,
        overlay: File?,
        provider: FixProvider,
        track: TrackDefinition?,
    ): BackdropFrame.Plan {
        val session = LogReader.open(log).use { SessionIngest.ingest(it.records(), provider) }
        if (overlay == null) return BackdropFrame.plan(session, track)
        val other = LogReader.open(overlay).use { SessionIngest.ingest(it.records(), provider) }
        val sceneTrack = if (session.usableFixes.isEmpty()) {
            null
        } else {
            MapScene.of(
                session.usableFixes.first().tNanos.let { t0 ->
                    session.usableFixes.map {
                        MapFix(
                            it.geo.latDeg,
                            it.geo.lonDeg,
                            it.speedMps,
                            (it.tNanos - t0) / 1e9,
                            it.speedAccuracyMps,
                        )
                    }
                },
                track,
                session.frame,
            ).takeIf { it.centreline.isNotEmpty() }?.let { track }
        }
        val ride = (session.usableFixes + other.usableFixes).map { GeoPoint(it.geo.latDeg, it.geo.lonDeg) } +
            sceneTrack?.centerline.orEmpty().map { GeoPoint(it.latDeg, it.lonDeg) }
        return BackdropFrame.plan(ride, sceneTrack)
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

    /**
     * One provider's fixes, and a census of every provider the log held.
     *
     * The census is carried rather than recomputed because both things that need it —
     * the console line and the "no fixes for that provider" message — need it on paths
     * where the filtered list is the wrong population to count.
     */
    private data class ProviderFixes(
        val chosen: List<LogRecord.GnssFix>,
        val census: Map<FixProvider, Int>,
    ) {
        /** Every fix record in the log, across all providers. */
        val total: Int get() = census.values.sum()
    }

    private fun readFixes(file: File, provider: FixProvider): ProviderFixes {
        val all = LogReader.open(file).use { reader ->
            reader.records().filterIsInstance<LogRecord.GnssFix>().toList()
        }
        return ProviderFixes(
            chosen = all.filter { it.provider == provider },
            census = all.groupingBy { it.provider }.eachCount(),
        )
    }

    /**
     * Why nothing was drawn, and what the log does hold.
     *
     * "no fixes" on its own sends the reader to look for a broken log when the real
     * answer is usually that they asked for a stream this session never registered.
     * A log written before format v3 carries no provider byte and reads back as `gps`,
     * so `--provider fused` on an October session lands here legitimately.
     */
    private fun reportNoFixes(file: File, provider: FixProvider, read: ProviderFixes) {
        System.err.println(
            "no ${ProviderLabel.of(provider)} fixes in ${file.name} — nothing to draw",
        )
        if (read.census.isEmpty()) {
            System.err.println("  the log holds no GNSS fixes at all.")
            return
        }
        val held = read.census.entries
            .sortedByDescending { it.value }
            .joinToString(", ") { "${ProviderLabel.of(it.key)} ${it.value}" }
        System.err.println("  it holds: $held")
        System.err.println("  pick one with --provider ${ProviderLabel.OPTION_NAMES}")
    }

    private fun renderOverSatellite(
        sessionName: String,
        scene: MapScene,
        fixCount: Int,
        /**
         * The session's own frame — the one the line geometry was built in. Making a new
         * frame here and converting through it would silently shift every timing line by
         * the distance from the first fix to the image centre.
         */
        frame: EnuFrame,
        image: Satellite.Image,
        overlay: MapScene?,
        overlayName: String?,
        providerLabel: String,
    ): String = buildString {
        val r = image.request
        val w = r.widthPx.toDouble()
        val h = r.heightPx.toDouble()
        fun project(p: Vec3) =
            WebMercator.toImagePixels(frame.toGeo(p), r.center, r.zoom, r.widthPx, r.heightPx)

        appendLine("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${fmt(w)} ${fmt(h)}" width="${fmt(w)}" height="${fmt(h)}">""")
        appendLine("""<style>text{font-family:ui-monospace,Menlo,Consolas,monospace}</style>""")
        // The image bytes, not the URL — a URL would carry the access token.
        appendLine("""<image x="0" y="0" width="${fmt(w)}" height="${fmt(h)}" href="${image.dataUri}"/>""")

        val mpp = WebMercator.metresPerPixel(r.center.latDeg, r.zoom)
        centerline(scene, mpp) { project(it) }
        drawRides(scene, overlay) { project(it) }
        timingLines(scene.timingLines) { project(it) }
        scaleBar(mpp, w, h)
        legend(sessionName, scene, fixCount, w, h, satellite = true, providerLabel = providerLabel)
        overlayLegend(sessionName, overlayName, overlay, h)
        outsideNote(scene, overlay, w, h) { project(it) }
        appendLine("</svg>")
    }

    private fun renderGeometry(
        sessionName: String,
        scene: MapScene,
        fixCount: Int,
        overlay: MapScene?,
        overlayName: String?,
        providerLabel: String,
    ): String =
        buildString {
            val w = VIEW_WIDTH - 2 * MARGIN
            val h = VIEW_HEIGHT - 2 * MARGIN
            fun project(p: Vec3): Pair<Double, Double> {
                val (x, y) = scene.bounds.project(p, w, h)
                return (x + MARGIN) to (y + MARGIN)
            }

            appendLine("""<svg xmlns="http://www.w3.org/2000/svg" viewBox="0 0 ${fmt(VIEW_WIDTH)} ${fmt(VIEW_HEIGHT)}" width="${fmt(VIEW_WIDTH)}" height="${fmt(VIEW_HEIGHT)}">""")
            appendLine("""<rect width="100%" height="100%" fill="#111318"/>""")
            appendLine("""<style>text{font-family:ui-monospace,Menlo,Consolas,monospace;fill:#c8ccd4}</style>""")

            centerline(scene, scene.bounds.metresPerUnit(w, h)) { project(it) }
            drawRides(scene, overlay) { project(it) }
            timingLines(scene.timingLines) { project(it) }

            scaleBar(scene.bounds.metresPerUnit(w, h), VIEW_WIDTH, VIEW_HEIGHT)
            legend(sessionName, scene, fixCount, VIEW_WIDTH, VIEW_HEIGHT, satellite = false, providerLabel = providerLabel)
            overlayLegend(sessionName, overlayName, overlay, VIEW_HEIGHT)
            appendLine("</svg>")
        }

    /**
     * The track itself, drawn at its width rather than as a hairline.
     *
     * A centreline tells a rider nothing about whether they used the track; a surface
     * with their line inside it does (handbook/10-product-spec.html §2.6). The width is an
     * assumption, and [MapScene.notes] says so in the legend.
     */
    private fun StringBuilder.centerline(
        scene: MapScene,
        metresPerUnit: Double,
        project: (Vec3) -> Pair<Double, Double>,
    ) {
        if (scene.centreline.size < 2) return
        val path = scene.centreline.mapIndexed { i, p ->
            val (x, y) = project(p)
            "${if (i == 0) "M" else "L"}${fmt(x)} ${fmt(y)}"
        }.joinToString(" ")
        val strokeUnits = scene.trackWidthM / metresPerUnit
        appendLine("""<path d="$path" fill="none" stroke="#ffffff" stroke-opacity="0.22" stroke-width="${fmt(strokeUnits)}" stroke-linejoin="round" stroke-linecap="round"/>""")
        appendLine("""<path d="$path" fill="none" stroke="#ffffff" stroke-opacity="0.30" stroke-width="1" stroke-dasharray="3 9"/>""")
    }

    /**
     * One ride coloured by speed, or two coloured by which ride they are.
     *
     * The switch is here rather than at each call site so both renderers — SVG on
     * geometry and SVG over satellite — cannot end up disagreeing about what the
     * colours mean.
     */
    private fun StringBuilder.drawRides(
        scene: MapScene,
        overlay: MapScene?,
        project: (Vec3) -> Pair<Double, Double>,
    ) {
        if (overlay == null) {
            // A fix with no speed carries a NaN fraction, which SpeedScale draws grey;
            // the scene's notes say what grey means.
            trajectory(
                scene.trajectory.map { project(it.enu) },
                // Phase where the receiver's own figures support it, the speed ramp
                // where they do not. PhaseScale makes that fallback, not this call.
                scene.trajectory.map { PhaseScale.hex(it.phase, it.speedFraction) },
            )
            return
        }
        // B first, A on top: A is the session named in the title, so it is the one
        // that must not be hidden where the two coincide.
        flatTrajectory(overlay.trajectory.map { project(it.enu) }, OVERLAY_B)
        flatTrajectory(scene.trajectory.map { project(it.enu) }, OVERLAY_A)
    }

    /** One ride in a single colour, for an overlay. Same dots-are-the-data rule. */
    private fun StringBuilder.flatTrajectory(pts: List<Pair<Double, Double>>, colour: String) {
        appendLine("""<g stroke="$colour" stroke-width="2.6" stroke-linecap="round" fill="none" stroke-opacity="0.85">""")
        for (i in 0 until pts.size - 1) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[i + 1]
            appendLine("""<line x1="${fmt(x1)}" y1="${fmt(y1)}" x2="${fmt(x2)}" y2="${fmt(y2)}"/>""")
        }
        appendLine("</g>")
        appendLine("""<g fill="$colour" fill-opacity="0.9">""")
        for ((x, y) in pts) {
            appendLine("""<circle cx="${fmt(x)}" cy="${fmt(y)}" r="1.6"/>""")
        }
        appendLine("</g>")
    }

    /**
     * Which colour is which log, and the sentence that keeps the picture honest.
     *
     * Without the "colour is which log, not speed" line the overlay is a map that looks
     * exactly like the speed-coloured one and means something else, which is the
     * failure mode handbook/10-product-spec.html §2.6 is about: a map that looks
     * authoritative and is not.
     */
    /**
     * How many fixes the satellite image cuts off.
     *
     * The image is framed on the fixes the phone draws — the usable ones — and on the
     * track when the ride is a ride of it, where up to a tenth of the ride may sit
     * outside ([BackdropFrame.MIN_RIDE_INSIDE_FRACTION]). This map draws every record
     * of the provider, rejected fixes included, so a few can land past the edge of
     * the picture, where SVG crops them without a trace. Said, rather than left for
     * someone to wonder where the out lap went.
     */
    private fun StringBuilder.outsideNote(
        scene: MapScene,
        overlay: MapScene?,
        w: Double,
        h: Double,
        project: (Vec3) -> Pair<Double, Double>,
    ) {
        val points = scene.trajectory + overlay?.trajectory.orEmpty()
        val outside = points.count { p ->
            val (x, y) = project(p.enu)
            x < 0.0 || x > w || y < 0.0 || y > h
        }
        if (outside == 0) return
        val y = if (overlay == null) h - 92.0 else h - 118.0
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y)}" font-size="10.5" fill="#dfe3ea" stroke="#000" stroke-width="2.5" paint-order="stroke">$outside of ${points.size} fixes fall outside the image and are not shown</text>""")
    }

    private fun StringBuilder.overlayLegend(
        sessionName: String,
        overlayName: String?,
        overlay: MapScene?,
        h: Double,
    ) {
        if (overlay == null || overlayName == null) return
        val y = h - 92.0
        for ((i, pair) in listOf(OVERLAY_A to sessionName, OVERLAY_B to overlayName).withIndex()) {
            val (colour, name) = pair
            val rowY = y + i * 15.0
            appendLine("""<line x1="${fmt(MARGIN)}" y1="${fmt(rowY)}" x2="${fmt(MARGIN + 22)}" y2="${fmt(rowY)}" stroke="$colour" stroke-width="3"/>""")
            appendLine("""<text x="${fmt(MARGIN + 28)}" y="${fmt(rowY + 4)}" font-size="11" fill="$colour" stroke="#000" stroke-width="2.5" paint-order="stroke">${escape(name)}</text>""")
        }
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(y - 10.0)}" font-size="10.5" fill="#dfe3ea" stroke="#000" stroke-width="2.5" paint-order="stroke">colour is which log, not speed</text>""")
    }

    private fun StringBuilder.trajectory(
        pts: List<Pair<Double, Double>>,
        colours: List<String>,
    ) {
        // A casing under the line, because a 3-unit stroke of any colour disappears
        // into a satellite photograph of tarmac. Drawn as one path group so it cannot
        // land on top of the coloured segments.
        appendLine("""<g stroke="#05070b" stroke-opacity="0.55" stroke-width="6.5" stroke-linecap="round" fill="none">""")
        for (i in 0 until pts.size - 1) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[i + 1]
            appendLine("""<line x1="${fmt(x1)}" y1="${fmt(y1)}" x2="${fmt(x2)}" y2="${fmt(y2)}"/>""")
        }
        appendLine("</g>")
        appendLine("""<g stroke-width="4.2" stroke-linecap="round" fill="none">""")
        for (i in 0 until pts.size - 1) {
            val (x1, y1) = pts[i]
            val (x2, y2) = pts[i + 1]
            appendLine("""<line x1="${fmt(x1)}" y1="${fmt(y1)}" x2="${fmt(x2)}" y2="${fmt(y2)}" stroke="${colours[i]}"/>""")
        }
        appendLine("</g>")
        appendLine("""<g fill="#ffffff" fill-opacity="0.75">""")
        for ((x, y) in pts) {
            appendLine("""<circle cx="${fmt(x)}" cy="${fmt(y)}" r="1.7"/>""")
        }
        appendLine("</g>")
    }

    private fun StringBuilder.timingLines(
        lines: List<MapLine>,
        project: (Vec3) -> Pair<Double, Double>,
    ) {
        if (lines.isEmpty()) return
        for (mapLine in lines) {
            val line = mapLine.geometry
            val (ax, ay) = project(line.a)
            val (bx, by) = project(line.b)
            val colour = if (mapLine.isStartFinish) "#ff4d4d" else "#ffc44d"
            val dash = if (line.bearingKnown) "" else """ stroke-dasharray="6 4""""
            appendLine("""<line x1="${fmt(ax)}" y1="${fmt(ay)}" x2="${fmt(bx)}" y2="${fmt(by)}" stroke="$colour" stroke-width="3.5"$dash/>""")
            val label = mapLine.label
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
        scene: MapScene,
        fixCount: Int,
        w: Double,
        h: Double,
        satellite: Boolean,
        /**
         * Which stream was drawn. On the picture and not only on the console, because
         * the SVG is the artefact that gets looked at a week later, and a trajectory
         * that does not say which receiver produced it is a trajectory nobody can
         * reconcile with a number.
         */
        providerLabel: String,
    ) {
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(26.0)}" font-size="14" fill="#ffffff" stroke="#000" stroke-width="3" paint-order="stroke">${escape(sessionName)}</text>""")
        val detail = buildString {
            append("%d %s fixes at 1 Hz · ".format(fixCount, providerLabel))
            append(
                if (scene.topSpeedKnown) "top %.0f km/h".format(scene.topSpeedMps * 3.6)
                else "no speed reported",
            )
            scene.trackName?.let { append(" · track: $it") }
            if (scene.attribution.isNotBlank()) append(" · ${scene.attribution}")
            // Required when attribution=false is sent to the static-images endpoint.
            if (satellite) append(" · © Mapbox © OpenStreetMap © Maxar")
        }
        // The caveats come from the scene, so the phone and this picture carry the
        // same ones. Two lines, not one: they shared a row until the detail grew long
        // enough to run underneath, which made both unreadable in the one place a
        // rider would be squinting at a screen in the sun.
        appendLine("""<text x="${fmt(w - MARGIN)}" y="${fmt(h - 60.0)}" font-size="10.5" fill="#aab2c0" stroke="#000" stroke-width="2.5" paint-order="stroke" text-anchor="end">${escape(scene.notes.joinToString(" · "))}</text>""")
        appendLine("""<text x="${fmt(MARGIN)}" y="${fmt(h - 44.0)}" font-size="11" fill="#dfe3ea" stroke="#000" stroke-width="2.5" paint-order="stroke">${escape(detail)}</text>""")
    }

    /**
     * The Doppler distance as a sentence, or why there is not one.
     *
     * It printed "NaN km" on every Aruani fixture before this, which is a number-shaped
     * way of saying nothing. A fix with no reported speed cannot be integrated, so the
     * count is given instead.
     */
    private fun dopplerKm(fixes: List<LogRecord.GnssFix>): String {
        val missing = fixes.count { !it.speedMps.isFinite() }
        if (missing > 0) {
            return "no Doppler distance: $missing of ${fixes.size} fixes carry no speed " +
                "(`tdb ride` prints the chord sum, which does not need one)"
        }
        return "%.2f km by Doppler integration (`tdb ride` prints both methods)"
            .format(dopplerPathLengthM(fixes) / 1000.0)
    }

    /** The smallest box holding both, so two rides are framed together at one scale. */
    private fun union(a: MapBounds, b: MapBounds): MapBounds = MapBounds(
        minEastM = kotlin.math.min(a.minEastM, b.minEastM),
        maxEastM = kotlin.math.max(a.maxEastM, b.maxEastM),
        minNorthM = kotlin.math.min(a.minNorthM, b.minNorthM),
        maxNorthM = kotlin.math.max(a.maxNorthM, b.maxNorthM),
    )

    /**
     * Distance ridden by integrating the receiver's speed channel. **Doppler, and only
     * Doppler** — it is named that way wherever it is printed.
     *
     * This used to be called `pathLengthM` and its KDoc claimed that summing positions
     * "overstates the distance by about a third" at the Note 10's 8 m accuracy. That
     * claim came from a white-noise simulation and does not survive contact with the
     * phone: [com.trackdaybuddy.core.session.PathLength] records the three measured
     * road trips where chord-summing beat Doppler every time, and the chord sum has
     * been the pipeline's primary distance since 2026-11-06.
     *
     * It is kept rather than switched because it is the one thing in this file that
     * does not go through `:core` — `MapSvg` reads raw [LogRecord.GnssFix] records and
     * never builds a `Session`, so it has no ENU positions and no standstill gate to
     * apply. What was wrong was the label, not the arithmetic. `tdb ride` and
     * `tdb versus` print both methods properly; this line is a sanity check beside a
     * picture and now says which method it is.
     */
    private fun dopplerPathLengthM(fixes: List<LogRecord.GnssFix>): Double {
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
