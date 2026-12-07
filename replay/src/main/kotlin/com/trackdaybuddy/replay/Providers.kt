package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionDigest
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.util.Locale

/**
 * The two location providers, side by side, over one ride.
 *
 * This is the whole point of ADR 0014, and the question it exists to answer is in
 * handbook/17-first-trackday-rca.html §4: at Aruani our `GPS_PROVIDER` stream under-read
 * distance by 30-40 %, while RaceChrono on the same phone at the same moment agreed
 * with the bike's odometer to within 4 %. One candidate explanation is that RaceChrono
 * was not reading `GPS_PROVIDER`.
 *
 * Each stream is ingested **alone**, through the identical pipeline, and the figures
 * are printed next to each other. Nothing here decides which is right — a known
 * distance does that. What it does is make the difference, if there is one, impossible
 * to miss.
 */
internal object Providers {

    fun run(args: List<String>): Int {
        val path = args.firstOrNull()
        if (path == null) {
            System.err.println("usage: tdb providers <session.tdblog>")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val records = LogReader.open(file).use { it.records().toList() }
        val streams = FixProvider.entries
            .filter { it != FixProvider.UNKNOWN }
            .map { it to SessionIngest.ingest(records.asSequence(), it) }
            .filter { it.second.fixes.isNotEmpty() }

        println("=".repeat(72))
        println("  ${file.name}   location providers")
        println("=".repeat(72))

        if (streams.isEmpty()) {
            println()
            println("  No GNSS fixes from any provider.")
            return 1
        }
        if (streams.size == 1) {
            println()
            println("  Only ${label(streams[0].first)} is in this log.")
            println(
                "  Logs written before format v3 carry no provider byte and read back " +
                    "as GNSS,",
            )
            println(
                "  which is what they were. Record a ride on a v3 build to compare " +
                    "(ADR 0014).",
            )
            println()
        }

        row("", streams.map { label(it.first) })
        println("  " + "-".repeat(70))
        row("fixes", streams.map { "${it.second.fixes.size}" })
        row("usable", streams.map { "${it.second.usableFixes.size}" })
        row("rate Hz", streams.map { "%.2f".format(Locale.ROOT, rate(it.second)) })
        row("dropouts", streams.map { "${it.second.ingest.gaps.size}" })
        // Over the *usable* fixes, which is what every figure below this line is
        // computed from. `tdb inspect` medians every fix in the log and gets a
        // different number for the same session — 16.0 m here against 24.00 m there on
        // Aruani S2 and S3, measured 2026-11-06 — because the fixes ingest rejects are
        // the worst ones. Neither was wrong; both were labelled "median h-acc", and
        // that was. The label now says which population it means.
        row(
            "median h-acc m*",
            streams.map { median(it.second.usableFixes.map { f -> f.horizontalAccuracyM }) },
        )
        row(
            "median sats",
            streams.map { median(it.second.usableFixes.map { f -> f.satellitesUsed.toDouble() }) },
        )
        row(
            "median spd-acc",
            streams.map { median(it.second.usableFixes.map { f -> f.speedAccuracyMps }) },
        )
        println("  " + "-".repeat(70))
        row("Doppler km", streams.map { "%.3f".format(Locale.ROOT, doppler(it.second) / 1000) })
        row("chord km", streams.map { "%.3f".format(Locale.ROOT, chord(it.second) / 1000) })
        row(
            "chord/Doppler",
            streams.map {
                val d = doppler(it.second)
                if (d > 0) "%.3f".format(Locale.ROOT, chord(it.second) / d) else "—"
            },
        )
        val digests = streams.map { SessionDigest.of(it.second) }
        row("top km/h", digests.map { metric(it.topSpeedMps, 3.6, "%.1f") })
        row("mean moving km/h", digests.map { metric(it.meanMovingSpeedMps, 3.6, "%.1f") })
        row("moving s", digests.map { metric(it.movingSeconds, 1.0, "%.0f") })

        println()
        if (streams.size >= 2) {
            // The primary figure, so the comparison is the one the pipeline would make.
            val a = chord(streams[0].second)
            val b = chord(streams[1].second)
            if (a > 0) {
                println(
                    "  %s measures %.0f %% of what %s does.".format(
                        Locale.ROOT, label(streams[1].first), b / a * 100, label(streams[0].first),
                    ),
                )
            }
            println(
                "  Neither is known to be right. Ride a measured distance and compare " +
                    "both against it.",
            )
        }
        println()
        println(
            "  * medians are over usable fixes only. `tdb inspect` medians every fix " +
                "in the log,",
        )
        println(
            "    so its h-acc reads higher on a session with rejected fixes. Same " +
                "data, two populations.",
        )
        println()
        return 0
    }

    /**
     * One spelling, shared with `tdb ride` and `tdb versus`.
     *
     * It lived here until 2026-11-08 and three commands now name the stream their
     * figures came from, so it lives in [ProviderLabel]: two reports calling
     * `FixProvider.GNSS` different things are two reports that look like they measured
     * different quantities.
     */
    private fun label(provider: FixProvider) = ProviderLabel.of(provider)

    private fun row(label: String, values: List<String>) {
        print("  %-18s".format(label))
        for (v in values) print("%18s".format(v))
        println()
    }

    private fun rate(session: Session): Double {
        val f = session.fixes
        if (f.size < 2) return 0.0
        val span = (f.last().tNanos - f.first().tNanos) / 1e9
        return if (span > 0) (f.size - 1) / span else 0.0
    }

    private fun doppler(session: Session): Double {
        val f = session.usableFixes
        return (0 until (f.size - 1).coerceAtLeast(0))
            .sumOf { PathLength.dopplerBetween(f[it], f[it + 1]) }
    }

    /**
     * The pipeline's own figure, through the same code every other stage uses.
     *
     * Not an inline chord sum any more. It was one until 2026-11-06, when the chord
     * became the primary distance and [PathLength.between] started returning it — at
     * which point a local reimplementation here would have been a second definition of
     * the headline number, differing from the pipeline's by the standstill gate alone
     * and saying nothing about why.
     */
    private fun chord(session: Session): Double {
        val f = session.usableFixes
        return (0 until (f.size - 1).coerceAtLeast(0))
            .sumOf { PathLength.between(f[it], f[it + 1]) }
    }

    private fun median(values: List<Double>): String {
        if (values.isEmpty()) return "—"
        val sorted = values.sorted()
        return "%.1f".format(Locale.ROOT, sorted[sorted.size / 2])
    }

    private fun metric(
        metric: com.trackdaybuddy.core.metric.Metric,
        scale: Double,
        format: String,
    ): String = when (metric) {
        is com.trackdaybuddy.core.metric.Metric.Known ->
            format.format(Locale.ROOT, metric.value * scale)
        else -> "—"
    }
}
