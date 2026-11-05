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
 * docs/17-first-trackday-rca.html §4: at Aruani our `GPS_PROVIDER` stream under-read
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
        row(
            "median h-acc m",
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
            val a = doppler(streams[0].second)
            val b = doppler(streams[1].second)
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
        return 0
    }

    private fun label(provider: FixProvider) = when (provider) {
        FixProvider.GNSS -> "GPS_PROVIDER"
        FixProvider.FUSED -> "FUSED_PROVIDER"
        FixProvider.UNKNOWN -> "unknown"
    }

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
            .sumOf { PathLength.between(f[it], f[it + 1]) }
    }

    private fun chord(session: Session): Double {
        val f = session.usableFixes
        return (0 until (f.size - 1).coerceAtLeast(0))
            .sumOf { (f[it + 1].enu - f[it].enu).horizontalNorm }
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
