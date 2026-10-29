package com.trackdaybuddy.replay

import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.metric.CornerMetrics
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricTable
import com.trackdaybuddy.core.metric.MetricValidation
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackTraceBuilder
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale
import kotlin.math.roundToInt

/**
 * The corner × lap table for a session — phases 3 and 4 end to end.
 *
 * Every metric in it is suppressed, because none has been checked against a reference
 * at a track (docs/decisions/0008-build-and-validation-are-separate-tracks.md). What
 * this prints is therefore the *raw measurements*, under a banner saying so. That is
 * the whole shape of the build-ahead-of-validation trade: the maths can be developed
 * against real sessions today, and nothing it produces can reach a rider until a
 * fixture has measured what it is worth.
 */
internal object Corners {

    private const val MPS_TO_KPH = 3.6

    fun run(args: List<String>): Int {
        val path = args.firstOrNull { !it.startsWith("--") }
        if (path == null) {
            System.err.println("corners needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }
        val trackPath = args.indexOf("--track").takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }
        if (trackPath == null) {
            System.err.println(
                "corners needs --track <file.tdbtrack>: a corner is a piece of a track, " +
                    "and we refuse to guess where the corners are from how the rider rode",
            )
            return 2
        }
        val trackFile = File(trackPath)
        if (!trackFile.isFile) {
            System.err.println("not a file: $trackPath")
            return 2
        }

        val track = TrackDefinition.fromJson(trackFile.readText())
        val startFinish = track.startFinish
        if (startFinish == null) {
            System.err.println("${track.name} has no start/finish line, so it has no laps")
            return 1
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val laps = LapDetector.detect(session, startFinish)
        val frame = TrackFrame.of(track, session.frame)
        if (frame == null) {
            System.err.println(
                "${track.name} has no centreline, so the corners are unknown. " +
                    "Add one with: tdb import-osm",
            )
            return 1
        }

        val segmentation = AutoSectors.segment(frame)
        val trace = TrackTraceBuilder.build(session, laps, frame)
        val table = CornerMetrics.build(trace, segmentation)

        print(render(table, track.name, file.name, trace.laps.size))
        return if (table.rows.isEmpty()) 1 else 0
    }

    fun render(
        table: MetricTable,
        trackName: String,
        sessionName: String,
        lapCount: Int,
    ): String = buildString {
        appendLine("$trackName — $sessionName")
        appendLine("  $lapCount clean laps, ${table.corners.size} corners")
        if (table.note.isNotBlank()) appendLine("  ${table.note}")
        appendLine()

        appendLine("NOTHING BELOW IS VALIDATED.")
        appendLine(
            "  ${MetricValidation.VALIDATED.size} of ${
                com.trackdaybuddy.core.metric.MetricId.entries.size
            } metrics have been checked against a reference at a track, so every one of",
        )
        appendLine("  them is suppressed. These are raw measurements, for development only.")
        appendLine("  See docs/decisions/0008-build-and-validation-are-separate-tracks.md")
        appendLine()

        if (table.rows.isEmpty()) {
            appendLine("NO CORNERS MEASURED. ${table.note.ifBlank { "no clean laps on this track" }}")
            return@buildString
        }

        appendLine(" corner  shape                      n   min speed   braking               scatter")
        // Numbered in the order they are ridden, not by segment index: a rider counts
        // corners, and the segmentation counts straights in between them.
        for ((ordinal, corner) in table.corners.withIndex()) {
            val passes = table.rows.filter { it.cornerIndex == corner.cornerIndex }
            val shape = "${if (corner.isLeft) "left" else "right"}, r=${corner.radiusM.roundToInt()} m"
            if (passes.isEmpty()) {
                // Shown, not skipped. A corner missing from the list reads as a track
                // with fewer corners; a corner with no passes reads as the thing it
                // is, which is usually a lap that ended partway round.
                appendLine(
                    "  %5d  %-24s %3d  %s".format(
                        Locale.ROOT, ordinal + 1, shape, 0, "no passes on any clean lap",
                    ),
                )
                continue
            }
            val minSpeed = passes.map { it.raw.minSpeedMps }.average() * MPS_TO_KPH
            val brakePoints = passes.mapNotNull { it.raw.brakeBeforeTurnInM }
            appendLine(
                "  %5d  %-24s %3d  %6.1f km/h  %-21s %s".format(
                    Locale.ROOT,
                    ordinal + 1,
                    shape,
                    passes.size,
                    minSpeed,
                    braking(brakePoints),
                    scatter(corner.brakePointConsistency, brakePoints),
                ),
            )
        }

        appendLine()
        val asymmetry = table.leftRightAsymmetry
        append("left/right: ")
        when (asymmetry) {
            is Metric.Suppressed -> appendLine(
                "${asymmetry.reason.riderFacing}" +
                    if (asymmetry.detail.isNotBlank()) " (${asymmetry.detail})" else "",
            )
            is Metric.Known -> appendLine(
                "%+.1f km/h through the lefts (±%.1f)".format(
                    Locale.ROOT, asymmetry.value * MPS_TO_KPH, asymmetry.uncertainty * MPS_TO_KPH,
                ),
            )
        }

        // The raw figure, so development is not blind while the metric is suppressed.
        val raw = CornerMetrics.asymmetryOf(table.corners, lapCount)
        if (raw is Metric.Known) {
            appendLine(
                "  raw: %+.1f km/h (±%.1f) — unvalidated".format(
                    Locale.ROOT, raw.value * MPS_TO_KPH, raw.uncertainty * MPS_TO_KPH,
                ),
            )
        }
    }

    /**
     * Where braking began, relative to turn-in.
     *
     * A negative distance means braking started *after* the rider turned in, and that
     * is reported as what it is rather than as a negative "before". It is not an
     * error: for a beginner it is one of the more useful things a debrief can say,
     * and clamping it to zero would delete the finding.
     */
    private fun braking(brakePoints: List<Double>): String {
        if (brakePoints.isEmpty()) return "not braked"
        val mean = brakePoints.average()
        return if (mean >= 0) {
            "%d m before turn-in".format(Locale.ROOT, mean.roundToInt())
        } else {
            "%d m AFTER turn-in".format(Locale.ROOT, (-mean).roundToInt())
        }
    }

    /** σ of the brake point, or why there isn't one. Scatter is the coaching number. */
    private fun scatter(consistency: Metric, values: List<Double>): String =
        when {
            values.size < CornerMetrics.MIN_PASSES_FOR_CONSISTENCY ->
                "needs ${CornerMetrics.MIN_PASSES_FOR_CONSISTENCY} laps"
            else -> {
                val raw = CornerMetrics.sigmaOf(values)
                if (raw is Metric.Known) {
                    "±%.1f m%s".format(
                        Locale.ROOT,
                        raw.value,
                        if (consistency is Metric.Suppressed) " (unvalidated)" else "",
                    )
                } else {
                    "—"
                }
            }
        }
}
