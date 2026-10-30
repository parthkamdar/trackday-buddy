package com.trackdaybuddy.format.export

import java.time.Instant
import java.time.ZoneOffset
import java.time.format.DateTimeFormatter
import java.util.Locale

/**
 * A session as a Racelogic `.vbo` file, which is what the rest of the paddock reads.
 *
 * VBOX's text format is the lingua franca of lap timing: Circuit Tools, Track
 * Attack, RaceChrono and most video overlay tools import it. Writing it is the
 * cheapest way for this app's data to leave this app.
 *
 * **Its coordinate convention is a trap and the whole reason this class is tested the
 * way it is.** Latitude and longitude are in *minutes*, not degrees, and longitude is
 * **positive west**. An exporter that writes east-positive degrees produces a file that
 * loads without complaint and draws the circuit mirrored, 60 times too small, in the
 * wrong hemisphere. Bangalore is 77.74 deg EAST, so every longitude in an Indian
 * session comes out NEGATIVE.
 */
public object VboExport {

    /**
     * Channel names for the `[column names]` line, in column order.
     *
     * These are VBOX's own short names, not ours; a reader matches on them. The data
     * section must have exactly this many space-separated fields per line.
     */
    public val COLUMN_NAMES: List<String> = listOf(
        "sats", "time", "lat", "long", "velocity", "heading", "height",
    )

    // Used for the creation-time preamble line. UTC only, never local.
    private val DATE_FORMATTER = DateTimeFormatter.ofPattern("yyyy/MM/dd HH:mm:ss")
        .withZone(ZoneOffset.UTC)

    /**
     * Convert a signed decimal degree latitude to the VBO figure.
     *
     * Minutes, positive north: `latDeg * 60`.
     */
    public fun latitudeMinutes(latDeg: Double): Double = latDeg * 60.0

    /**
     * Convert a signed decimal degree longitude to the VBO figure.
     *
     * Minutes, **positive west**: `-lonDeg * 60`. Read the class KDoc before changing
     * this sign.
     */
    public fun longitudeMinutes(lonDeg: Double): Double = -lonDeg * 60.0

    /** UTC milliseconds to VBOX's `HHMMSS.SS` time-of-day field. */
    public fun timeOfDay(utcMillis: Long): String {
        val instant = Instant.ofEpochMilli(utcMillis)
        val zdt = instant.atZone(ZoneOffset.UTC)
        val hh = zdt.hour
        val mm = zdt.minute
        val ss = zdt.second
        val hundredths = (utcMillis % 1000L) / 10
        return String.format(Locale.ROOT, "%02d%02d%02d.%02d", hh, mm, ss, hundredths)
    }

    /**
     * Write [session] as a `.vbo` file.
     *
     * Sections in order: a creation line, `[header]`, `[comments]`, `[column names]`,
     * `[data]`.
     */
    public fun write(session: ExportSession, out: Appendable) {
        // Creation line — must precede [header] so tools that index by section can skip it.
        val now = DATE_FORMATTER.format(Instant.now())
        out.append("File created: $now  ${session.sessionName}\n")
        if (session.trackName != null) out.append("Track: ${session.trackName}\n")
        out.append("\n")

        // [header] — one channel name per line.
        out.append("[header]\n")
        for (col in COLUMN_NAMES) out.append("$col\n")
        out.append("\n")

        // [comments] — session notes plus identification.
        out.append("[comments]\n")
        out.append("Session: ${session.sessionName}\n")
        if (session.trackName != null) out.append("Track: ${session.trackName}\n")
        out.append("App: ${session.appVersion}\n")
        for (note in session.notes) out.append("$note\n")
        out.append("\n")

        // [column names] — one space-separated line.
        out.append("[column names]\n")
        out.append(COLUMN_NAMES.joinToString(" "))
        out.append("\n\n")

        // [data] — one space-separated line per fix, fields matching COLUMN_NAMES.
        out.append("[data]\n")
        for (row in session.rows) {
            out.append(formatDataRow(row))
            out.append("\n")
        }
    }

    /** Convenience for callers that just want the text. */
    public fun render(session: ExportSession): String {
        val sb = StringBuilder()
        write(session, sb)
        return sb.toString()
    }

    private fun formatDataRow(row: ExportRow): String {
        // velocity is in km/h — VBOX documents this as km/h and tools display it as such.
        // Writing m/s would make every session look like it was ridden at 30 km/h.
        val velocityKph = row.speedMps * 3.6
        val lat = latitudeMinutes(row.latDeg)
        val lon = longitudeMinutes(row.lonDeg)
        return String.format(
            Locale.ROOT,
            "%d %s %.5f %.5f %.2f %.2f %.3f",
            row.satellitesUsed,
            timeOfDay(row.utcMillis),
            lat,
            lon,
            velocityKph,
            row.bearingDeg,
            row.altM,
        )
    }
}
