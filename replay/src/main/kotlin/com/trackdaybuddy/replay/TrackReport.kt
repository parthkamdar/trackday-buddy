package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.SegmentKind
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackSegmentation
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * What a track file says the track is: how long, what shape, where the sectors go.
 *
 * Takes no session. Segmentation comes from the centreline and nothing else
 * (docs/11-engineering.md §7, phase 3), so this answers "is this track file any good"
 * before a rider has been anywhere near it — which is the question after every
 * `import-osm` and every `make-track`.
 */
internal object TrackReport {

    fun run(args: List<String>): Int {
        val path = args.firstOrNull { !it.startsWith("--") }
        if (path == null) {
            System.err.println("track needs a path to a .tdbtrack file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }
        val sectorCount = args.indexOf("--sectors").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1)?.toIntOrNull() }
            ?: AutoSectors.TARGET_SECTORS

        val track = TrackDefinition.fromJson(file.readText())
        if (track.centerline.size < 2) {
            println("${track.name}: no centreline.")
            println("  A lap can still be timed against a start/finish line, but the shape")
            println("  of the track is unknown. Add one with: tdb import-osm")
            return 1
        }

        val origin = track.centerline.first()
        val enu = EnuFrame(GeoPoint(origin.latDeg, origin.lonDeg))
        val frame = TrackFrame.of(track, enu)
        if (frame == null) {
            System.err.println("could not build a track frame from ${track.name}")
            return 1
        }

        print(render(track, frame, AutoSectors.segment(frame), sectorCount))
        return 0
    }

    fun render(
        track: TrackDefinition,
        frame: TrackFrame,
        segmentation: TrackSegmentation,
        sectorCount: Int,
    ): String = buildString {
        appendLine(track.name)
        appendLine("  ${frame.lengthM.roundToInt()} m round, ${if (frame.isClosed) "closed" else "open"}")
        appendLine(
            "  sampled every %.1f m; a corner has to beat %.5f /m (radius %d m)".format(
                Locale.ROOT,
                frame.stepM,
                segmentation.curvatureThresholdPerM,
                (1 / segmentation.curvatureThresholdPerM).roundToInt(),
            ),
        )
        if (track.startFinish == null) {
            appendLine("  NO START/FINISH — s = 0 is the first stored point, which is arbitrary")
        }
        appendLine()

        if (segmentation.segments.isEmpty()) {
            appendLine("NO SEGMENTS. ${segmentation.note}")
            return@buildString
        }

        appendLine(
            "${segmentation.corners.size} corners, ${segmentation.straights.size} straight sections",
        )
        if (segmentation.note.isNotBlank()) appendLine("  ${segmentation.note}")
        appendLine()
        appendLine("     from       to   length  shape")
        for (segment in segmentation.segments) {
            appendLine(
                "  %7d  %7d  %7d  %s".format(
                    Locale.ROOT,
                    segment.startSM.roundToInt(),
                    segment.endSM.roundToInt(),
                    segment.lengthM.roundToInt(),
                    segment.description,
                ),
            )
        }

        val sectors = AutoSectors.sectors(segmentation, sectorCount)
        appendLine()
        if (sectors.size < sectorCount) {
            appendLine(
                "${sectors.size} sectors, not $sectorCount — this track has too few long " +
                    "straights to put another boundary anywhere a rider crosses the same way twice",
            )
        } else {
            appendLine("${sectors.size} sectors")
        }
        for ((i, boundary) in sectors.withIndex()) {
            val next = sectors.getOrNull(i + 1)?.sM ?: segmentation.lapLengthM
            appendLine(
                "  sector %d  %5d - %-5d m  (%d m)  boundary: %s".format(
                    Locale.ROOT,
                    i + 1,
                    boundary.sM.roundToInt(),
                    next.roundToInt(),
                    (next - boundary.sM).roundToInt(),
                    boundary.reason,
                ),
            )
        }

        val tightest = segmentation.corners.minByOrNull { it.minRadiusM }
        if (tightest != null) {
            appendLine()
            appendLine(
                "tightest corner: ${tightest.description} at ${tightest.startSM.roundToInt()} m",
            )
        }
        if (segmentation.segments.none { it.kind == SegmentKind.STRAIGHT && it.lengthM > 100 }) {
            appendLine("no straight over 100 m — short-track parameters apply throughout")
        }
    }
}
