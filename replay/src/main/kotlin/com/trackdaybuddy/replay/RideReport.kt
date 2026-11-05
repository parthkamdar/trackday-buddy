package com.trackdaybuddy.replay

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.SessionDigest
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.util.Locale

/**
 * `tdb ride` — what a session contained, with no track and no laps.
 *
 * This is the validation instrument (ADR 0010). A trackday comes round about once a
 * week; a commute comes round twice a day. Every figure here can be checked against
 * something the rider already has — an odometer, a speedometer, the distance Google
 * Maps gives for the same route — so the frequent ride is how the rare one's numbers
 * eventually earn their accuracy claim.
 *
 * It deliberately asks for nothing but a log. `tdb debrief` needs a track with a
 * start/finish line, which is exactly the thing a road ride does not have.
 */
internal object RideReport {

    fun run(args: List<String>): Int {
        val parsed = Args.parse(args)
        val path = parsed.first()
        if (path == null) {
            System.err.println("ride needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        print(render(SessionDigest.of(session), file.name))
        return 0
    }

    fun render(digest: SessionDigest, sessionName: String): String = buildString {
        appendLine(sessionName)
        appendLine()
        appendLine("WHAT YOU RODE")
        appendLine("  distance        ${metres(digest.distanceM)}")
        appendLine("  top speed       ${kmh(digest.topSpeedMps)}")
        appendLine("  moving          ${duration(digest.movingSeconds)}")
        appendLine("  average         ${kmh(digest.meanMovingSpeedMps)}")
        appendLine("  hardest brake   ${gForce(digest.hardestBrakingMps2)}")
        appendLine("  hardest drive   ${gForce(digest.hardestAccelerationMps2)}")
        appendLine("  hardest turn    ${gForce(digest.peakLateralMps2)}")
        appendLine()
        appendLine("HOW WELL IT WAS SEEN")
        appendLine("  fixes           ${digest.fixCount}")
        appendLine("  wall clock      ${"%.0f s".format(Locale.ROOT, digest.wallSeconds)}")
        appendLine("  dropouts        ${digest.dropouts}")
        digest.medianHorizontalAccuracyM?.let {
            appendLine("  position        %.1f m typical".format(Locale.ROOT, it))
        }
        digest.medianSpeedAccuracyMps?.let {
            appendLine("  speed           %.2f m/s typical".format(Locale.ROOT, it))
        }
        if (digest.notes.isNotEmpty()) {
            appendLine()
            appendLine("READ THIS WITH IT")
            for (note in digest.notes) appendLine("  · $note")
        }
    }

    /**
     * Rider units at the edge, never earlier. SI runs the whole way through `:core`
     * (docs/11-engineering.html §6).
     */
    private const val G = 9.80665

    private fun kmh(metric: Metric): String = when (metric) {
        is Metric.Known -> "%.1f km/h  ±%.1f".format(
            Locale.ROOT, metric.value * 3.6, metric.uncertainty * 3.6,
        )
        is Metric.Suppressed -> metric.reason.riderFacing
    }

    private fun metres(metric: Metric): String = when (metric) {
        is Metric.Known ->
            if (metric.value < 1_000.0) {
                "%.0f m  ±%.0f".format(Locale.ROOT, metric.value, metric.uncertainty)
            } else {
                "%.3f km  ±%.3f".format(
                    Locale.ROOT, metric.value / 1000.0, metric.uncertainty / 1000.0,
                )
            }
        is Metric.Suppressed -> metric.reason.riderFacing
    }

    private fun duration(metric: Metric): String = when (metric) {
        is Metric.Known -> "%dm %02ds".format(
            Locale.ROOT, (metric.value / 60).toInt(), (metric.value % 60).toInt(),
        )
        is Metric.Suppressed -> metric.reason.riderFacing
    }

    private fun gForce(metric: Metric): String = when (metric) {
        is Metric.Known -> "%.2f g  ±%.2f   (%.1f m/s²)".format(
            Locale.ROOT, metric.value / G, metric.uncertainty / G, metric.value,
        )
        is Metric.Suppressed -> metric.reason.riderFacing
    }
}
