package com.trackdaybuddy.replay

import com.trackdaybuddy.core.debrief.Debrief
import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.session.SessionTrust
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import java.util.Locale

/**
 * The debrief, as a rider would read it — Layer 1 then Layer 2.
 *
 * The whole pipeline in one command: ingest, laps, track frame, segmentation, corner
 * table, findings. It is also the honest demonstration of what
 * handbook/decisions/0008-build-and-validation-are-separate-tracks.html costs right now —
 * the findings are made, ranked, and then every one of them is withheld, because no
 * metric has been checked against a reference at a track.
 */
internal object DebriefReport {

    fun run(args: List<String>): Int {
        val parsed = Args.parse(args, valued = setOf("--track"))
        val path = parsed.first()
            ?: return fail("debrief needs a path to a .tdblog file")
        val file = File(path)
        if (!file.isFile) return fail("not a file: $path")

        val trackPath = parsed.value("--track")
            ?: return fail("debrief needs --track <file.tdbtrack>")
        val trackFile = File(trackPath)
        if (!trackFile.isFile) return fail("not a file: $trackPath")

        val track = TrackDefinition.fromJson(trackFile.readText())
        if (track.startFinish == null) {
            return fail("${track.name} has no start/finish line, so it has no laps")
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        // One wiring of the stages, shared with `tdb corners` and with the phone's
        // DebriefActivity. The three used to assemble it separately, which is how they
        // come to disagree about the same session.
        val result = DebriefPipeline.run(session, track, MetricExposure.IN_USE)
        if (result.frame == null) {
            println("${track.name} has no centreline, so there are no corners to report on.")
            println("  Lap times still work. Add a centreline with: tdb import-osm")
        }
        val debrief = result.debrief

        print(render(debrief, track.name, file.name, result.trust))
        print(renderRide(session, MetricExposure.IN_USE))
        return 0
    }

    private fun fail(message: String): Int {
        System.err.println(message)
        return 2
    }

    /**
     * @param trust the session verdict, printed above everything when it has anything
     *   to say. Null only in tests that are about the findings and not the session.
     *   This block is first because on 2026-11-01 the same report printed three lap
     *   times for a session that could not be timed (17 F6).
     */
    fun render(
        debrief: Debrief,
        trackName: String,
        sessionName: String,
        trust: SessionTrust? = null,
    ): String = buildString {
        appendLine("$trackName — $sessionName")
        appendLine()

        if (trust != null && trust.headline.isNotBlank()) {
            appendLine(if (trust.canTimeLaps) "READ THIS FIRST" else "THIS SESSION CANNOT BE TIMED")
            appendLine("  ${trust.headline}")
            for (reason in trust.reasons) appendLine("  · $reason")
            appendLine()
        }

        appendLine("THREE THINGS")
        if (debrief.findings.isEmpty()) {
            appendLine("  nothing to show.")
            if (debrief.note.isNotBlank()) appendLine("  ${debrief.note}.")
        }
        for ((i, finding) in debrief.findings.withIndex()) {
            appendLine("  ${i + 1}. ${finding.headline}${tag(finding.isUnvalidated)}")
            appendLine("     ${finding.detail}")
        }
        appendLine()

        val card = debrief.card
        appendLine("SESSION")
        appendLine("  ${card.cleanLaps} of ${card.totalLaps} laps clean")
        card.bestLapSeconds?.let { appendLine("  best          %8.2f s".format(Locale.ROOT, it)) }
        card.theoreticalBestSeconds?.let {
            appendLine("  theoretical   %8.2f s".format(Locale.ROOT, it))
        }
        card.gapSeconds?.let {
            appendLine("  on the table  %8.2f s  (your own best pieces, joined up)".format(Locale.ROOT, it))
        }
        appendLine(
            "  consistency   ${describe(card.lapTimeSigma, "s")}" +
                tag(card.lapTimeSigma is Metric.Known),
        )
        appendLine()
        // Numbered by position, not by Lap.index: the detector numbers laps from the
        // crossing that opened them, so the first complete lap of a session is lap 1
        // to a rider and index 1 to the detector, and a session that started mid-lap
        // would be off by one again.
        for ((position, lap) in card.laps.withIndex()) {
            appendLine(
                "  lap %2d  %8.2f s  %s".format(
                    Locale.ROOT, position + 1, lap.seconds,
                    // `note` is for a lap we are keeping, so unlike `reason` it is
                    // printed whether or not the lap is clean. Dropping it here is how
                    // the mid-lap dropout message would have gone missing.
                    if (lap.isClean) lap.note else lap.reason,
                ).trimEnd(),
            )
        }

        if (debrief.withheld.isNotEmpty()) {
            appendLine()
            appendLine("WITHHELD (${debrief.withheld.size})")
            appendLine("  Found, ranked, and not shown. Each one is waiting on a fixture.")
            for (finding in debrief.withheld) {
                val cost = finding.timeCostSeconds.let {
                    if (it is Metric.Known) " [%.2f s a lap]".format(Locale.ROOT, it.value) else ""
                }
                appendLine("  · ${finding.headline}$cost")
                val why = finding.backing
                if (why is Metric.Suppressed) appendLine("      ${why.reason.riderFacing}")
            }
        }
    }

    /**
     * The lap-free half of the debrief.
     *
     * Printed after the findings because at a circuit it is context, not the headline.
     * It is literally the report `tdb ride` prints on its own for a road session — the
     * whole [Session], not a pre-computed digest, so the two cannot disagree about one
     * ride and the distance block names its method in both places.
     */
    fun renderRide(
        session: Session,
        exposure: MetricExposure = MetricExposure.VALIDATED_ONLY,
    ): String =
        "\n" + RideReport.render(session, FixProvider.GNSS, "", exposure).trimStart('\n')

    /**
     * Said on the same line as every figure that is shown without having been checked.
     * Not a flag a caller passes: callers pass what the metric *is*, so a new surface
     * cannot print one without having to decide what to put here.
     */
    private fun tag(unvalidated: Boolean): String = if (unvalidated) "   [not validated]" else ""

    /** A metric as a rider would see it: the number, or the sentence saying why not. */
    private fun describe(metric: Metric, unit: String): String = when (metric) {
        is Metric.Known -> "±%.2f %s (±%.2f)".format(
            Locale.ROOT, metric.value, unit, metric.uncertainty,
        )
        is Metric.Suppressed -> metric.reason.riderFacing
    }
}
