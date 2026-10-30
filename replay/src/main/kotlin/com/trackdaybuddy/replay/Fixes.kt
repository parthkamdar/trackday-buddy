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
 */
internal object Fixes {

    private const val HEADER =
        "tSeconds,latDeg,lonDeg,altM,speedMps,bearingDeg," +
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

        val out = StringBuilder(HEADER).append('\n')
        var firstNanos: Long? = null
        var count = 0

        LogReader.open(file).use { reader ->
            for (record in reader.records()) {
                if (record !is LogRecord.GnssFix) continue
                val t0 = firstNanos ?: record.tNanos.also { firstNanos = it }
                val seconds = (record.tNanos - t0) / 1e9
                out.append(format(seconds, record)).append('\n')
                count++
            }
        }

        print(out)
        if (count == 0) System.err.println("no GNSS fixes in ${file.name}")
        return 0
    }

    private fun format(seconds: Double, fix: LogRecord.GnssFix): String = buildString {
        append("%.3f".format(seconds)).append(',')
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
