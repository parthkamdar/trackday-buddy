package com.trackdaybuddy.replay

import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import java.io.File

/**
 * Dumps the GNSS fixes of a session as CSV, one row per fix.
 *
 * This is a diagnostic, not a product feature: when a number in `inspect` looks wrong,
 * this is how you find out whether the fault is in the receiver, the capture path or the
 * summary. It stays raw on purpose — no smoothing, no filtering, no unit conversion
 * beyond what the log already holds — so that what you read here is exactly what the
 * phone recorded.
 *
 * **Every row says which provider it came from, and `--provider` keeps one of them.**
 * A v3+ log carries one fix per epoch *per registered provider* (ADR 0014), so the
 * unfiltered dump interleaves up to three streams with different latencies and
 * different errors. Until 2026-11-14 this command printed them merged with no column
 * to tell them apart, and `--provider` was accepted and silently ignored — so a dump
 * taken to measure one receiver's behaviour actually measured the interleaving of
 * three. `tdb map` and `tdb versus` have taken `--provider` since ADR 0014; this is
 * the same option with the same spellings, defaulting the same way.
 */
internal object Fixes {

    private const val HEADER =
        "tSeconds,provider,latDeg,lonDeg,altM,speedMps,bearingDeg," +
            "hAccM,speedAccMps,bearingAccDeg,vAccM,satellitesUsed"

    fun run(args: List<String>): Int {
        val parsed = Args.parse(args)
        val path = parsed.first()
        if (path == null) {
            System.err.println("fixes needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        // No --provider dumps every stream, because this is a diagnostic and the
        // interleaving is sometimes the thing being diagnosed. The provider column
        // means that choice no longer hides anything.
        val providerName = args.indexOf("--provider").takeIf { it >= 0 }
            ?.let { args.getOrNull(it + 1) }
        val wanted = if (providerName == null) {
            null
        } else {
            ProviderLabel.parse(providerName) ?: run {
                System.err.println(
                    "unknown provider: $providerName (want ${ProviderLabel.OPTION_NAMES})",
                )
                return 2
            }
        }

        val out = StringBuilder(HEADER).append('\n')
        var firstNanos: Long? = null
        var count = 0
        var skipped = 0

        LogReader.open(file).use { reader ->
            for (record in reader.records()) {
                if (record !is LogRecord.GnssFix) continue
                // The clock starts at the session's first fix whichever stream it came
                // from, so two filtered dumps of one log share a time origin and can be
                // laid side by side.
                val t0 = firstNanos ?: record.tNanos.also { firstNanos = it }
                if (wanted != null && record.provider != wanted) {
                    skipped++
                    continue
                }
                val seconds = (record.tNanos - t0) / 1e9
                out.append(format(seconds, record)).append('\n')
                count++
            }
        }

        print(out)
        if (count == 0) {
            val which = wanted?.let { " from ${ProviderLabel.of(it)}" } ?: ""
            System.err.println("no GNSS fixes$which in ${file.name}")
            if (skipped > 0) System.err.println("  $skipped fix(es) from other providers")
        }
        return 0
    }

    private fun format(seconds: Double, fix: LogRecord.GnssFix): String = buildString {
        append("%.3f".format(seconds)).append(',')
        append(ProviderLabel.of(fix.provider)).append(',')
        // Seven decimals is ~11 mm at the equator — below any accuracy we can claim,
        // and short of Double's full width, which would just print noise.
        append("%.7f".format(fix.latDeg)).append(',')
        append("%.7f".format(fix.lonDeg)).append(',')
        append("%.2f".format(fix.altM)).append(',')
        append("%.3f".format(fix.speedMps)).append(',')
        append("%.2f".format(fix.bearingDeg)).append(',')
        append("%.2f".format(fix.horizontalAccuracyM)).append(',')
        append("%.3f".format(fix.speedAccuracyMps)).append(',')
        append("%.2f".format(fix.bearingAccuracyDeg)).append(',')
        append("%.2f".format(fix.verticalAccuracyM)).append(',')
        append(fix.satellitesUsed)
    }
}
