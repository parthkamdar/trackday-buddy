package com.trackdaybuddy.app.ui

import java.util.Locale

/**
 * The few facts a rider scans a list of rides for: where, how many laps, the best one.
 *
 * Working them out means reading the whole log and running the debrief, which is seconds
 * per ride, so the result is kept on disk beside (not in) the sessions folder and
 * recomputed only when the log or the app changes. [SummaryCodec] is that file's format;
 * the cache itself, which needs a `Context`, lives in `SessionSummaries`.
 *
 * Every value is something the debrief already reports. Nothing here is a new number.
 */
internal data class SessionSummary(
    /** The matched track's name, or null when no track is near enough to call it that. */
    val place: String?,
    val lapCount: Int,
    val cleanLapCount: Int,
    val bestLapSeconds: Double?,
    /** Time from the first to the last usable fix. */
    val rideSeconds: Double,
)

internal object SummaryCodec {

    private const val VERSION = "1"

    /**
     * Text, not a binary or JSON: the format is nine short lines, and `:app` has no
     * serialisation plugin to justify one. [key] ties the file to the exact log and app
     * build it was made from; anything else decodes to null and is recomputed.
     */
    fun encode(key: String, s: SessionSummary): String = buildString {
        appendLine("tdb-summary $VERSION")
        appendLine("key=$key")
        appendLine("place=${s.place.orEmpty().replace('\n', ' ')}")
        appendLine("laps=${s.lapCount}")
        appendLine("clean=${s.cleanLapCount}")
        appendLine("best=${s.bestLapSeconds?.let { String.format(Locale.ROOT, "%.6f", it) }.orEmpty()}")
        appendLine("ride=${String.format(Locale.ROOT, "%.3f", s.rideSeconds)}")
    }

    fun decode(key: String, text: String): SessionSummary? {
        val lines = text.lines()
        if (lines.firstOrNull() != "tdb-summary $VERSION") return null
        val values = lines.drop(1).mapNotNull {
            val at = it.indexOf('=')
            if (at < 0) null else it.substring(0, at) to it.substring(at + 1)
        }.toMap()
        if (values["key"] != key) return null
        return runCatching {
            SessionSummary(
                place = values.getValue("place").ifBlank { null },
                lapCount = values.getValue("laps").toInt(),
                cleanLapCount = values.getValue("clean").toInt(),
                bestLapSeconds = values.getValue("best").ifBlank { null }?.toDouble(),
                rideSeconds = values.getValue("ride").toDouble(),
            )
        }.getOrNull()
    }
}
