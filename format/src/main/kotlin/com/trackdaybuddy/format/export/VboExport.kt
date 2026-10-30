package com.trackdaybuddy.format.export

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

    /**
     * Convert a signed decimal degree latitude to the VBO figure.
     *
     * Minutes, positive north: `latDeg * 60`.
     */
    public fun latitudeMinutes(latDeg: Double): Double {
        TODO("packet 0003")
    }

    /**
     * Convert a signed decimal degree longitude to the VBO figure.
     *
     * Minutes, **positive west**: `-lonDeg * 60`. Read the class KDoc before changing
     * this sign.
     */
    public fun longitudeMinutes(lonDeg: Double): Double {
        TODO("packet 0003")
    }

    /** UTC milliseconds to VBOX's `HHMMSS.SS` time-of-day field. */
    public fun timeOfDay(utcMillis: Long): String {
        TODO("packet 0003")
    }

    /**
     * Write [session] as a `.vbo` file.
     *
     * Sections in order: a creation line, `[header]`, `[comments]`, `[column names]`,
     * `[data]`.
     */
    public fun write(session: ExportSession, out: Appendable) {
        TODO("packet 0003")
    }

    /** Convenience for callers that just want the text. */
    public fun render(session: ExportSession): String {
        TODO("packet 0003")
    }
}
