package com.trackdaybuddy.replay

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionDigest
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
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
 *
 * **The distance is reported twice, by name.** Until 2026-11-08 this report printed one
 * distance and a footnote saying it came "from the receiver's Doppler channel, not from
 * differencing positions", and on the 2026-11-06 road fixtures that was false by 9 %:
 * the figure was the chord sum, because [com.trackdaybuddy.core.session.PathLength]
 * changed method on 2026-11-06 and the footnote stayed. A report that names the method
 * it is not using is worse than one that names none, because the reader cannot tell it
 * is wrong. Both sums are now printed with their uncertainties and both are labelled,
 * and nothing here decides which is right — see [Distances].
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

        // FixProvider.GNSS is SessionIngest's default and therefore what every other
        // command reports unless told otherwise. Named here rather than defaulted
        // silently, because a v3 log holds two streams and a report that does not say
        // which one it read is a report of an unknown quantity (ADR 0014).
        val provider = FixProvider.GNSS
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), provider) }
        print(render(session, provider, file.name))
        return 0
    }

    fun render(session: Session, provider: FixProvider, sessionName: String): String {
        val fixes = session.usableFixes
        return render(
            digest = SessionDigest.of(session),
            distances = Distances.of(fixes),
            provider = provider,
            usableFixes = session.ingest.usableFixes,
            totalFixes = session.ingest.totalFixes,
            sessionName = sessionName,
        )
    }

    fun render(
        digest: SessionDigest,
        distances: Distances,
        provider: FixProvider,
        usableFixes: Int,
        totalFixes: Int,
        sessionName: String,
    ): String = buildString {
        appendLine(sessionName)
        appendLine()
        appendLine("WHAT YOU RODE")
        appendLine("  distance        ${metres(digest.distanceM)}   chord sum")
        appendLine("  top speed       ${kmh(digest.topSpeedMps)}")
        appendLine("  moving          ${duration(digest.movingSeconds)}")
        appendLine("  average         ${kmh(digest.meanMovingSpeedMps)}")
        appendLine("  hardest brake   ${gForce(digest.hardestBrakingMps2)}")
        appendLine("  hardest drive   ${gForce(digest.hardestAccelerationMps2)}")
        appendLine("  hardest turn    ${gForce(digest.peakLateralMps2)}")
        appendLine()
        appendLine("HOW FAR, BOTH WAYS")
        appendLine(
            "  chord sum       ${km(distances.chordM, distances.chordSigmaM)}" +
                "   positions differenced, standstill gated",
        )
        appendLine(
            "  Doppler         ${km(distances.dopplerM, distances.dopplerSigmaM)}" +
                "   the receiver's own speed channel, integrated",
        )
        val ratio = distances.chordOverDoppler
        if (ratio != null) {
            appendLine(
                "  they differ by  %+.3f km   chord reads %.1f %% of Doppler".format(
                    Locale.ROOT,
                    (distances.chordM - distances.dopplerM) / 1000.0,
                    ratio * 100.0,
                ),
            )
        }
        appendLine(
            "  measured from   ${ProviderLabel.of(provider)}, " +
                "$usableFixes usable fixes of $totalFixes",
        )
        if (distances.chordM > 0.0 &&
            kotlin.math.abs(distances.chordM - distances.dopplerM) >
            distances.chordSigmaM + distances.dopplerSigmaM
        ) {
            // Said out loud because it is the whole point. Two measurements that
            // disagree by more than their stated errors allow mean at least one of
            // those errors is understated, and a reader who takes the ± at face value
            // would conclude the opposite — that the methods agree.
            appendLine(
                "  The gap is larger than both uncertainties together, so at least one of",
            )
            appendLine("  the two ± figures understates its error.")
        }
        appendLine()
        appendLine("  These are two different measurements of the same ride, not a figure and a")
        appendLine("  check on it. Which one is closer to the truth is unsettled. The headline")
        appendLine("  distance above is the chord sum, because that is what the pipeline returns")
        appendLine("  today (core PathLength) — not because it is known to be the better one.")
        appendLine("  An odometer reading for this ride is the thing that discriminates between")
        appendLine("  them: note it at the start and at the end, and compare it with both.")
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
        val notes = digest.notes.filterNot { it.startsWith(SUPERSEDED_METHOD_NOTE_PREFIX) }
        if (notes.isNotEmpty()) {
            appendLine()
            appendLine("READ THIS WITH IT")
            for (note in notes) appendLine("  · $note")
        }
    }

    /**
     * The digest note this report refuses to print, and why it is dropped rather than
     * corrected.
     *
     * `SessionDigest` appends "Distance and speed come from the receiver's Doppler
     * channel, not from differencing positions" to every digest unconditionally. Since
     * `PathLength` changed method on 2026-11-06 that sentence has been false about
     * `distanceM`, which is the chord sum. The honest fix is in `core`, in
     * `SessionDigest`, and this session was not allowed to touch
     * `core/.../session/` — so the note is suppressed here and the `HOW FAR, BOTH WAYS`
     * block above says what the numbers actually are.
     *
     * **This is a workaround and it only covers this one report.** Every other caller
     * of `SessionDigest.of` — the phone's debrief included — still carries the false
     * note. Removing it in `core` is the real fix and is still owed; see RESULT.md.
     *
     * Matched by prefix rather than in full so a reworded version of the same claim is
     * still caught, and the match is deliberately narrow enough that a genuinely new
     * note is never swallowed by it.
     */
    private const val SUPERSEDED_METHOD_NOTE_PREFIX =
        "Distance and speed come from the receiver's Doppler channel"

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

    /** A raw distance in km, for the side-by-side block where both are plain sums. */
    private fun km(metres: Double, sigmaM: Double): String =
        "%.3f km  ±%.3f".format(Locale.ROOT, metres / 1000.0, sigmaM / 1000.0)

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
