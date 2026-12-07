package com.trackdaybuddy.replay

import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionDigest
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.util.Locale
import kotlin.math.max
import kotlin.math.min

/**
 * `tdb versus` — two of our own logs, side by side.
 *
 * `tdb compare` puts our lap times against *another system's* export. There was no way
 * to put two of our own logs next to each other, which is exactly what a two-phone ride
 * produces: one route, recorded twice, by two receivers whose disagreement is the
 * measurement.
 *
 * It exists for the Note 10 question (handbook/17-first-trackday-rca.html). Four lines of
 * evidence point at that phone's vendor position engine rather than at our pipeline,
 * and the cheapest way to add a fifth is to ride one route with two phones running the
 * same build and see whether the figures part company. If they agree, the pipeline is
 * not the problem and neither phone is unusual. If they do not, the difference is in
 * the device.
 *
 * **Whole-session totals only, and that is deliberate.** No attempt is made to align
 * the two rides sample by sample. [android.os.SystemClock.elapsedRealtimeNanos] is each
 * phone's own clock, counting from its own boot, so `tNanos` from two devices are not
 * on the same axis and differencing them is meaningless. Aligning properly needs GNSS
 * time, and the log's per-fix record does not carry it — it is in the `GnssClock`
 * records, and pairing those to fixes is its own piece of work (see `ExportRow.utcMillis`,
 * which has the same limitation). So each session's totals are computed independently
 * and printed next to each other. The wall-clock block at the bottom is from each
 * phone's own `startedAtEpochMs`, printed so a reader can see the two sessions
 * overlapped, and used for nothing else.
 *
 * ```
 * tdb versus <a.tdblog> <b.tdblog> [--provider gps|fused|gps-legacy]
 * ```
 */
internal object Versus {

    fun run(args: List<String>): Int {
        val parsed = Args.parse(args, valued = setOf("--provider"))
        if (parsed.positional.size < 2) {
            System.err.println("usage: tdb versus <a.tdblog> <b.tdblog> [--provider ${ProviderLabel.OPTION_NAMES}]")
            System.err.println("  two of our own logs of the same ride, usually one per phone")
            return 2
        }
        val files = parsed.positional.take(2).map { File(it) }
        for (f in files) {
            if (!f.isFile) {
                System.err.println("not a file: ${f.path}")
                return 2
            }
        }

        // One provider for both logs, named in the report. A v3 log holds `gps` and
        // `FUSED_PROVIDER` together, and comparing one phone's fused stream with the
        // other's gps stream would produce a difference that is entirely an artefact
        // of the choice (ADR 0014).
        val providerName = parsed.value("--provider")
        val provider = if (providerName == null) {
            FixProvider.GNSS
        } else {
            ProviderLabel.parse(providerName) ?: run {
                System.err.println("unknown provider: $providerName (want ${ProviderLabel.OPTION_NAMES})")
                return 2
            }
        }

        val sides = files.map { file ->
            val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), provider) }
            Side.of(file.name, session, provider)
        }

        val missing = sides.filter { it.usableFixes < 2 }
        if (missing.isNotEmpty()) {
            for (side in missing) {
                System.err.println(
                    "${side.sessionName} has ${side.usableFixes} usable " +
                        "${ProviderLabel.of(provider)} fixes — nothing to compare.",
                )
            }
            System.err.println(
                "  A log written before format v3 carries no provider byte and reads " +
                    "back as gps. Try --provider gps, or check the log with: tdb providers",
            )
            return 1
        }

        print(render(sides[0], sides[1], provider))
        return 0
    }

    /**
     * One log's figures, computed independently of the other's.
     *
     * Everything here comes from the same `:core` code the phone runs, over the same
     * usable-fix population, so a difference between two sides is a difference between
     * two rides and never between two ways of measuring one.
     */
    internal data class Side(
        val sessionName: String,
        val device: String,
        val appVersion: String,
        val distances: Distances,
        val digest: SessionDigest,
        val totalFixes: Int,
        val usableFixes: Int,
        val dropouts: Int,
        /** Over the usable fixes, like every other figure here. */
        val fixRateHz: Double,
        val medianSatellites: Double?,
        val medianHorizontalAccuracyM: Double?,
        /** Wall clock of the first usable fix, or null when the log has no manifest. */
        val startedAtEpochMs: Long?,
        val endedAtEpochMs: Long?,
    ) {
        companion object {
            fun of(sessionName: String, session: Session, provider: FixProvider): Side {
                val fixes = session.usableFixes
                val manifest = session.manifest
                val span = if (fixes.size >= 2) {
                    (fixes.last().tNanos - fixes.first().tNanos) / 1e9
                } else {
                    0.0
                }
                // startedAtEpochMs is the phone's wall clock at startedAtElapsedNanos,
                // the only link between the capture clock and any other clock. Good to
                // tens of milliseconds at best, and both phones' clocks are only as
                // close as their last NTP sync — which is why this is printed for
                // context and never used arithmetically against the other side.
                val epochOf: ((Long) -> Long)? = manifest?.let { m ->
                    { tNanos -> m.startedAtEpochMs + (tNanos - m.startedAtElapsedNanos) / 1_000_000L }
                }
                return Side(
                    sessionName = sessionName,
                    device = manifest?.deviceProfile?.device?.let { "${it.manufacturer} ${it.model}" }
                        ?: "device not recorded",
                    appVersion = manifest?.appVersion ?: "build not recorded",
                    distances = Distances.of(fixes),
                    digest = SessionDigest.of(session),
                    totalFixes = session.ingest.totalFixes,
                    usableFixes = session.ingest.usableFixes,
                    dropouts = session.ingest.gaps.size,
                    fixRateHz = if (span > 0) (fixes.size - 1) / span else 0.0,
                    medianSatellites = median(fixes.map { it.satellitesUsed.toDouble() }),
                    medianHorizontalAccuracyM = median(fixes.map { it.horizontalAccuracyM }),
                    startedAtEpochMs = fixes.firstOrNull()?.tNanos?.let { t -> epochOf?.invoke(t) },
                    endedAtEpochMs = fixes.lastOrNull()?.tNanos?.let { t -> epochOf?.invoke(t) },
                )
            }

            private fun median(values: List<Double>): Double? {
                val sorted = values.filter { it.isFinite() }.sorted()
                return if (sorted.isEmpty()) null else sorted[sorted.size / 2]
            }
        }
    }

    /** The report, as text, so a test can pin it without a file or a clock. */
    fun render(a: Side, b: Side, provider: FixProvider): String = buildString {
        appendLine("=".repeat(72))
        appendLine("  A  ${a.sessionName}")
        appendLine("     ${a.device} · ${a.appVersion}")
        appendLine("  B  ${b.sessionName}")
        appendLine("     ${b.device} · ${b.appVersion}")
        appendLine("  provider: ${ProviderLabel.of(provider)} on both")
        appendLine("=".repeat(72))
        appendLine()

        row("", "A", "B", "B vs A")
        line()
        appendLine("  HOW FAR")
        num("chord km", a.distances.chordM / 1000, b.distances.chordM / 1000, "%.3f")
        sigma("  ± km", a.distances.chordSigmaM / 1000, b.distances.chordSigmaM / 1000)
        num("Doppler km", a.distances.dopplerM / 1000, b.distances.dopplerM / 1000, "%.3f")
        sigma("  ± km", a.distances.dopplerSigmaM / 1000, b.distances.dopplerSigmaM / 1000)
        num(
            "chord/Doppler",
            a.distances.chordOverDoppler,
            b.distances.chordOverDoppler,
            "%.3f",
        )
        line()
        appendLine("  HOW FAST")
        num("top km/h", metric(a.digest.topSpeedMps, 3.6), metric(b.digest.topSpeedMps, 3.6), "%.1f")
        num(
            "mean moving km/h",
            metric(a.digest.meanMovingSpeedMps, 3.6),
            metric(b.digest.meanMovingSpeedMps, 3.6),
            "%.1f",
        )
        num("moving s", metric(a.digest.movingSeconds, 1.0), metric(b.digest.movingSeconds, 1.0), "%.0f")
        line()
        appendLine("  HOW WELL IT WAS SEEN")
        num("fixes", a.totalFixes.toDouble(), b.totalFixes.toDouble(), "%.0f")
        num("usable", a.usableFixes.toDouble(), b.usableFixes.toDouble(), "%.0f")
        num("rate Hz", a.fixRateHz, b.fixRateHz, "%.2f")
        num("dropouts", a.dropouts.toDouble(), b.dropouts.toDouble(), "%.0f")
        num("median sats", a.medianSatellites, b.medianSatellites, "%.1f")
        num(
            "median h-acc m",
            a.medianHorizontalAccuracyM,
            b.medianHorizontalAccuracyM,
            "%.1f",
        )
        line()
        appendLine()

        appendLine("WHEN EACH WAS RECORDED")
        appendLine("  A  ${window(a)}")
        appendLine("  B  ${window(b)}")
        val overlap = overlapSeconds(a, b)
        if (overlap != null) {
            appendLine("  overlap         %.0f s".format(Locale.ROOT, overlap))
        } else {
            appendLine("  overlap         unknown — a log has no manifest to date it by")
        }
        appendLine()

        appendLine("READ THIS WITH IT")
        appendLine("  · Whole-session totals, compared end to end. Nothing is aligned sample by")
        appendLine("    sample: elapsedRealtimeNanos counts from each phone's own boot, so the two")
        appendLine("    logs' timestamps are not on one axis, and the log carries no GNSS time to")
        appendLine("    put them on one. A route ridden slightly differently by the two phones is")
        appendLine("    therefore indistinguishable here from a receiver measuring it differently.")
        appendLine("  · The wall-clock times above come from each phone's own clock through the")
        appendLine("    session manifest. They are there to show the two sessions were the same")
        appendLine("    ride. They align nothing.")
        appendLine("  · Both chord and Doppler are printed because they disagree, and which is")
        appendLine("    right is unsettled (core PathLength). Compare both against the odometer.")
        appendLine("  · Neither side is a reference. Two phones agreeing does not make them")
        appendLine("    correct, and two phones differing does not say which one is wrong.")
        appendLine()
    }

    private fun StringBuilder.line() = appendLine("  " + "-".repeat(68))

    private fun StringBuilder.row(label: String, a: String, b: String, delta: String) {
        appendLine("  %-20s%14s%14s%16s".format(label, a, b, delta).trimEnd())
    }

    /** A figure for each side, and what B is as a percentage change from A. */
    private fun StringBuilder.num(label: String, a: Double?, b: Double?, format: String) {
        row(
            label,
            a?.let { format.format(Locale.ROOT, it) } ?: "—",
            b?.let { format.format(Locale.ROOT, it) } ?: "—",
            percent(a, b),
        )
    }

    /** A sigma pair, with no percentage: the ratio of two error bars means nothing. */
    private fun StringBuilder.sigma(label: String, a: Double, b: Double) {
        row(label, "%.3f".format(Locale.ROOT, a), "%.3f".format(Locale.ROOT, b), "")
    }

    /**
     * B as a percentage change from A, or an em dash.
     *
     * A zero A has no percentage — "+∞ %" against a median satellite count of 0, which
     * is exactly what `FUSED_PROVIDER` reports, would be a number where there is none.
     */
    private fun percent(a: Double?, b: Double?): String {
        if (a == null || b == null || a == 0.0) return "—"
        return "%+.1f %%".format(Locale.ROOT, (b - a) / a * 100.0)
    }

    private fun metric(metric: Metric, scale: Double): Double? = when (metric) {
        is Metric.Known -> metric.value * scale
        is Metric.Suppressed -> null
    }

    private val CLOCK: DateTimeFormatter =
        DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss").withZone(ZoneId.systemDefault())

    private fun window(side: Side): String {
        val start = side.startedAtEpochMs ?: return "no manifest, so no wall-clock time"
        val end = side.endedAtEpochMs ?: return CLOCK.format(Instant.ofEpochMilli(start))
        return "%s → %s  (%.0f s of fixes)".format(
            Locale.ROOT,
            CLOCK.format(Instant.ofEpochMilli(start)),
            CLOCK.format(Instant.ofEpochMilli(end)),
            (end - start) / 1000.0,
        )
    }

    private fun overlapSeconds(a: Side, b: Side): Double? {
        val a0 = a.startedAtEpochMs ?: return null
        val a1 = a.endedAtEpochMs ?: return null
        val b0 = b.startedAtEpochMs ?: return null
        val b1 = b.endedAtEpochMs ?: return null
        return (min(a1, b1) - max(a0, b0)).coerceAtLeast(0L) / 1000.0
    }
}
