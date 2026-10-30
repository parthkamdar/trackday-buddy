package com.trackdaybuddy.format.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The Racelogic `.vbo` writer.
 *
 * Most of this class is about one thing: **VBO stores minutes, and longitude is
 * positive WEST**. An exporter that writes signed decimal degrees produces a file that
 * every tool loads without complaint and draws mirrored, sixty times too small, in the
 * Atlantic. It is the single most likely defect here and the hardest to notice, because
 * nothing errors.
 *
 * Reference: Racelogic's own `.VBO Files` article gives `00058.49277` as 0 deg 58' 29.562",
 * i.e. the field is minutes; and states that a positive longitude means west.
 */
class VboExportTest {

    // ---- the coordinate convention ------------------------------------------------

    @Test
    fun `latitude is minutes, positive north`() {
        // Aruani Grid's start/finish, 12.877388 N.
        assertEquals(772.64328, VboExport.latitudeMinutes(12.877388), 1e-5)
    }

    @Test
    fun `a southern latitude is negative`() {
        assertEquals(-2100.0, VboExport.latitudeMinutes(-35.0), 1e-9)
    }

    @Test
    fun `an EAST longitude comes out NEGATIVE, because VBO counts west as positive`() {
        // Aruani Grid, 77.743318 E. If this reads +4664.6 the circuit lands in the
        // Atlantic off west Africa and every exported session is mirrored.
        assertEquals(-4664.59908, VboExport.longitudeMinutes(77.743318), 1e-5)
    }

    @Test
    fun `a WEST longitude comes out POSITIVE`() {
        // Silverstone, 1.016 W.
        assertEquals(60.96, VboExport.longitudeMinutes(-1.016), 1e-5)
    }

    @Test
    fun `Racelogic's own worked example round-trips`() {
        // Their article: 00058.49277 minutes is 0 deg 58' 29.562".
        val minutes = 58.49277
        val degrees = minutes / 60.0
        // Positive minutes is west, so the signed decimal degree is negative.
        assertEquals(minutes, VboExport.longitudeMinutes(-degrees), 1e-9)
    }

    @Test
    fun `both coordinates survive a round trip to five decimal places`() {
        // Whatever the padding and formatting end up being, a reader applying the
        // documented conversion has to get the original position back.
        for ((lat, lon) in listOf(12.877388 to 77.743318, -35.3 to -149.1, 0.0 to 0.0)) {
            val backLat = VboExport.latitudeMinutes(lat) / 60.0
            val backLon = -VboExport.longitudeMinutes(lon) / 60.0
            assertTrue(abs(backLat - lat) < 1e-7, "latitude $lat came back $backLat")
            assertTrue(abs(backLon - lon) < 1e-7, "longitude $lon came back $backLon")
        }
    }

    // ---- time ----------------------------------------------------------------------

    @Test
    fun `time of day is UTC HHMMSS with hundredths`() {
        // 2026-11-04T09:41:22.250Z
        assertEquals("094122.25", VboExport.timeOfDay(1793785282250L))
    }

    @Test
    fun `time of day pads to two digits and is never local time`() {
        // 2026-11-04T00:05:03.000Z. A local-time conversion in IST would read 053503.
        assertEquals("000503.00", VboExport.timeOfDay(1793750703000L))
    }

    // ---- the file ------------------------------------------------------------------

    @Test
    fun `the sections appear in VBOX's order`() {
        val text = VboExport.render(session())
        val order = listOf("[header]", "[comments]", "[column names]", "[data]")
            .map { text.indexOf(it) }

        assertTrue(order.all { it >= 0 }, "a section is missing:\n$text")
        assertEquals(order.sorted(), order, "sections are out of order:\n$text")
    }

    @Test
    fun `something precedes the header saying when the file was made`() {
        val text = VboExport.render(session())
        val firstLine = text.lineSequence().first()

        assertTrue(firstLine.isNotBlank(), "the file opens on a blank line")
        assertTrue(text.indexOf(firstLine) < text.indexOf("[header]"))
    }

    @Test
    fun `the column names line matches the declared channels`() {
        val text = VboExport.render(session())
        val names = text.lines()
            .dropWhile { !it.startsWith("[column names]") }
            .drop(1)
            .first { it.isNotBlank() }
            .trim()
            .split(Regex("\\s+"))

        assertEquals(VboExport.COLUMN_NAMES, names)
    }

    @Test
    fun `every data line has one field per column name`() {
        val text = VboExport.render(session())
        val data = dataLines(text)

        assertEquals(2, data.size, "expected one line per row:\n$text")
        for (line in data) {
            assertEquals(
                VboExport.COLUMN_NAMES.size,
                line.trim().split(Regex("\\s+")).size,
                "wrong field count in: '$line'",
            )
        }
    }

    @Test
    fun `velocity is written in km per hour, which is what VBOX means by it`() {
        // 30 m/s is 108 km/h. A file in m/s reads as a 30 km/h session and nothing
        // in the format says otherwise.
        val text = VboExport.render(session())
        val velocity = dataLines(text).first().trim().split(Regex("\\s+"))[
            VboExport.COLUMN_NAMES.indexOf("velocity"),
        ].toDouble()

        assertEquals(108.0, velocity, 0.01)
    }

    @Test
    fun `the data section carries the east longitude as a negative number`() {
        val text = VboExport.render(session())
        val long = dataLines(text).first().trim().split(Regex("\\s+"))[
            VboExport.COLUMN_NAMES.indexOf("long"),
        ].toDouble()

        assertTrue(long < 0, "an east longitude was written as $long, not negative")
        assertEquals(-4664.59908, long, 1e-4)
    }

    @Test
    fun `the notes reach the comments section`() {
        val text = VboExport.render(session(notes = listOf("UTC is the phone's wall clock")))

        assertTrue(text.contains("UTC is the phone's wall clock"), text)
        assertTrue(
            text.indexOf("UTC is the phone's") > text.indexOf("[comments]"),
            "a note landed outside [comments]:\n$text",
        )
    }

    @Test
    fun `the session and track are identifiable from the file alone`() {
        val text = VboExport.render(session())

        assertTrue(text.contains("aruani"), "no session name in:\n$text")
        assertTrue(text.contains("Aruani Grid"), "no track name in:\n$text")
    }

    @Test
    fun `a session with no fixes still produces a readable file`() {
        // An empty data section is a true statement. A crash, or a file with a header
        // promising columns that never arrive, is not.
        val text = VboExport.render(session().copy(rows = emptyList()))

        assertTrue(text.contains("[data]"), text)
        assertTrue(dataLines(text).isEmpty(), "rows appeared from nowhere:\n$text")
    }

    @Test
    fun `numbers are written with a decimal point whatever the default locale is`() {
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            val text = VboExport.render(session())
            assertTrue(
                dataLines(text).none { it.contains(",") },
                "a comma decimal separator reached the file:\n$text",
            )
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    private fun dataLines(text: String): List<String> = text.lines()
        .dropWhile { !it.startsWith("[data]") }
        .drop(1)
        .filter { it.isNotBlank() }

    private fun session(notes: List<String> = emptyList()) = ExportSession(
        sessionName = "aruani-2026-10-30.tdblog",
        trackName = "Aruani Grid",
        appVersion = "0.1.0-phase0+abc1234",
        rows = listOf(row(0), row(1)),
        notes = notes,
    )

    private fun row(i: Int) = ExportRow(
        tNanos = i * 1_000_000_000L,
        utcMillis = 1793785282250L + i * 1000L,
        latDeg = 12.877388,
        lonDeg = 77.743318,
        altM = 900.0,
        speedMps = 30.0,
        bearingDeg = 271.0,
        satellitesUsed = 22,
        horizontalAccuracyM = 8.0,
        speedAccuracyMps = 0.4,
        lapNumber = 1,
        lapTimeSeconds = i.toDouble(),
        distanceAlongLapM = i * 30.0,
        offsetFromCentrelineM = 1.5,
    )
}
