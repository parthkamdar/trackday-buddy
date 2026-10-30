package com.trackdaybuddy.format.export

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A session as a spreadsheet.
 *
 * The format we control, so it follows the project's own conventions rather than
 * anyone else's: SI units, the unit in every column name, `Locale.ROOT` so a decimal
 * point stays a point, and an empty cell where a value does not exist.
 */
public object CsvExport {

    /**
     * The header row, in order. The data rows must match it exactly, column for column.
     *
     * Units are in the names because a bare `speed` column has been misread as km/h by
     * every tool that ever received one.
     */
    public val COLUMNS: List<String> = listOf(
        "utc_iso8601",
        "t_seconds",
        "lat_deg",
        "lon_deg",
        "alt_m",
        "speed_mps",
        "speed_kph",
        "bearing_deg",
        "satellites",
        "h_accuracy_m",
        "speed_accuracy_mps",
        "lap",
        "lap_time_s",
        "s_m",
        "n_m",
    )

    private val ISO8601 = DateTimeFormatter.ofPattern("yyyy-MM-dd'T'HH:mm:ss.SSS'Z'")
        .withZone(ZoneOffset.UTC)

    /**
     * Write [session] as CSV.
     *
     * Preamble lines come first, each prefixed with `#`, then the header row, then one
     * row per fix in the order they appear in [ExportSession.rows].
     */
    public fun write(session: ExportSession, out: Appendable) {
        // Preamble: commented so a spreadsheet can skip it. Commas are stripped from
        // notes — a note containing a comma would silently shift every column below it.
        out.append("# trackday-buddy export\n")
        out.append("# session: ${session.sessionName}\n")
        if (session.trackName != null) out.append("# track: ${session.trackName}\n")
        out.append("# app: ${session.appVersion}\n")
        for (note in session.notes) {
            out.append("# ${note.replace(",", ";")}\n")
        }

        // Header row.
        out.append(COLUMNS.joinToString(","))
        out.append("\n")

        // One data row per fix. t_seconds is relative to the first row's capture clock,
        // so the first column reads 0.0 rather than the phone's elapsed-since-boot value.
        val baseNanos = session.rows.firstOrNull()?.tNanos ?: 0L
        for (row in session.rows) {
            out.append(formatRow(row, baseNanos))
            out.append("\n")
        }
    }

    /** Convenience for callers that just want the text. */
    public fun render(session: ExportSession): String {
        val sb = StringBuilder()
        write(session, sb)
        return sb.toString()
    }

    private fun formatRow(row: ExportRow, baseNanos: Long): String {
        val utc = ISO8601.format(Instant.ofEpochMilli(row.utcMillis))
        val tSeconds = (row.tNanos - baseNanos) / 1e9
        val speedKph = row.speedMps * 3.6
        return buildString {
            append(utc); append(",")
            append(String.format(Locale.ROOT, "%.6f", tSeconds)); append(",")
            append(String.format(Locale.ROOT, "%.6f", row.latDeg)); append(",")
            append(String.format(Locale.ROOT, "%.6f", row.lonDeg)); append(",")
            append(String.format(Locale.ROOT, "%.3f", row.altM)); append(",")
            append(String.format(Locale.ROOT, "%.4f", row.speedMps)); append(",")
            append(String.format(Locale.ROOT, "%.4f", speedKph)); append(",")
            append(String.format(Locale.ROOT, "%.2f", row.bearingDeg)); append(",")
            append(row.satellitesUsed); append(",")
            append(String.format(Locale.ROOT, "%.3f", row.horizontalAccuracyM)); append(",")
            append(String.format(Locale.ROOT, "%.4f", row.speedAccuracyMps)); append(",")
            // Nullable columns: empty cell, never zero.
            append(row.lapNumber ?: ""); append(",")
            append(row.lapTimeSeconds?.let { String.format(Locale.ROOT, "%.6f", it) } ?: ""); append(",")
            append(row.distanceAlongLapM?.let { String.format(Locale.ROOT, "%.3f", it) } ?: ""); append(",")
            append(row.offsetFromCentrelineM?.let { String.format(Locale.ROOT, "%.3f", it) } ?: "")
        }
    }
}
