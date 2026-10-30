package com.trackdaybuddy.format.export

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

    /**
     * Write [session] as CSV.
     *
     * Preamble lines come first, each prefixed with `#`, then the header row, then one
     * row per fix in the order they appear in [ExportSession.rows].
     */
    public fun write(session: ExportSession, out: Appendable) {
        TODO("packet 0003")
    }

    /** Convenience for callers that just want the text. */
    public fun render(session: ExportSession): String {
        TODO("packet 0003")
    }
}
