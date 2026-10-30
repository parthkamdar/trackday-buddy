package com.trackdaybuddy.format.export

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The CSV writer.
 *
 * This is the format we control, so what is pinned here is the project's own
 * conventions rather than someone else's: the unit in every column name, SI plus one
 * convenience column, a point for a decimal separator whatever the machine's locale is,
 * and — the one that matters — an **empty cell** where a value does not exist.
 *
 * A zero in the `s_m` column means "on the start/finish line". A zero in `lap` means a
 * lap number that no rider counts. Writing either in place of "we do not know" is how a
 * spreadsheet ends up averaging a fact that was never measured.
 */
class CsvExportTest {

    @Test
    fun `the header row is the declared columns`() {
        val lines = body(CsvExport.render(session()))
        assertEquals(CsvExport.COLUMNS.joinToString(","), lines.first())
    }

    @Test
    fun `every column name carries its unit`() {
        // Except the ones that have none. A bare `speed` column has been misread as
        // km/h by every tool that ever received one.
        val unitless = setOf("utc_iso8601", "satellites", "lap")
        for (name in CsvExport.COLUMNS) {
            if (name in unitless) continue
            assertTrue(
                Regex("_(deg|m|s|mps|kph|seconds)$").containsMatchIn(name),
                "column '$name' does not say what it is measured in",
            )
        }
    }

    @Test
    fun `there is one row per fix, in order`() {
        val lines = body(CsvExport.render(session()))
        assertEquals(3, lines.size, "header plus two rows expected")
        val times = lines.drop(1).map { it.split(",")[CsvExport.COLUMNS.indexOf("t_seconds")].toDouble() }
        assertEquals(times.sorted(), times)
    }

    @Test
    fun `every row has one cell per column`() {
        for (line in body(CsvExport.render(session())).drop(1)) {
            assertEquals(CsvExport.COLUMNS.size, line.split(",").size, "wrong cell count: '$line'")
        }
    }

    @Test
    fun `a value that does not exist is an empty cell, never a zero`() {
        val rendered = CsvExport.render(session(withTrack = false))
        val row = body(rendered).drop(1).first().split(",")

        for (column in listOf("lap", "lap_time_s", "s_m", "n_m")) {
            assertEquals(
                "", row[CsvExport.COLUMNS.indexOf(column)],
                "'$column' was filled in for a session that has no track frame",
            )
        }
    }

    @Test
    fun `speed appears in both SI and the unit a rider reads`() {
        val row = body(CsvExport.render(session())).drop(1).first().split(",")
        val mps = row[CsvExport.COLUMNS.indexOf("speed_mps")].toDouble()
        val kph = row[CsvExport.COLUMNS.indexOf("speed_kph")].toDouble()

        assertEquals(30.0, mps, 1e-6)
        assertEquals(108.0, kph, 1e-3)
    }

    @Test
    fun `the utc column is ISO 8601 in UTC`() {
        val row = body(CsvExport.render(session())).drop(1).first().split(",")
        val utc = row[CsvExport.COLUMNS.indexOf("utc_iso8601")]

        assertTrue(utc.endsWith("Z"), "not UTC: '$utc'")
        assertTrue(
            Regex("""^\d{4}-\d{2}-\d{2}T\d{2}:\d{2}:\d{2}(\.\d+)?Z$""").matches(utc),
            "not ISO 8601: '$utc'",
        )
    }

    @Test
    fun `t_seconds counts from the first row, not from the capture clock's epoch`() {
        // elapsedRealtimeNanos is nanoseconds since the phone last booted. Exporting it
        // raw gives a first column of 431928.14, which means nothing to anyone.
        val row = body(CsvExport.render(session())).drop(1).first().split(",")
        assertEquals(0.0, row[CsvExport.COLUMNS.indexOf("t_seconds")].toDouble(), 1e-9)
    }

    @Test
    fun `the preamble is commented so a spreadsheet can skip it`() {
        val text = CsvExport.render(session(notes = listOf("no track frame: s and n are empty")))
        val preamble = text.lines().takeWhile { it.startsWith("#") }

        assertTrue(preamble.isNotEmpty(), "no preamble at all:\n$text")
        assertTrue(preamble.any { it.contains("no track frame") }, "the note is missing:\n$text")
        assertTrue(preamble.any { it.contains("aruani") }, "the session is not named:\n$text")
    }

    @Test
    fun `nothing in the preamble or the data can be mistaken for a cell`() {
        // A note containing a comma would silently shift every column of the row below
        // it in a naive reader.
        val text = CsvExport.render(session(notes = listOf("one, two, three")))
        for (line in text.lines().takeWhile { it.startsWith("#") }) {
            assertFalse(
                line.removePrefix("#").contains(","),
                "an uncommented comma survived into the preamble: '$line'",
            )
        }
    }

    @Test
    fun `numbers use a decimal point whatever the default locale is`() {
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            val row = body(CsvExport.render(session())).drop(1).first()
            assertEquals(CsvExport.COLUMNS.size, row.split(",").size, "a comma decimal: '$row'")
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    @Test
    fun `a session with no fixes gives a header and nothing else`() {
        val lines = body(CsvExport.render(session().copy(rows = emptyList())))
        assertEquals(1, lines.size, "expected only the header, got $lines")
    }

    @Test
    fun `write and render produce the same text`() {
        val built = StringBuilder()
        CsvExport.write(session(), built)
        assertEquals(CsvExport.render(session()), built.toString())
    }

    /** Everything that is not a `#` preamble line, blank lines dropped. */
    private fun body(text: String): List<String> =
        text.lines().filter { it.isNotBlank() && !it.startsWith("#") }

    private fun session(
        notes: List<String> = emptyList(),
        withTrack: Boolean = true,
    ) = ExportSession(
        sessionName = "aruani-2026-10-30.tdblog",
        trackName = if (withTrack) "Aruani Grid" else null,
        appVersion = "0.1.0-phase0+abc1234",
        rows = listOf(row(0, withTrack), row(1, withTrack)),
        notes = notes,
    )

    private fun row(i: Int, withTrack: Boolean) = ExportRow(
        tNanos = 431_928_000_000_000L + i * 1_000_000_000L,
        utcMillis = 1793785282250L + i * 1000L,
        latDeg = 12.877388,
        lonDeg = 77.743318,
        altM = 900.0,
        speedMps = 30.0,
        bearingDeg = 271.0,
        satellitesUsed = 22,
        horizontalAccuracyM = 8.0,
        speedAccuracyMps = 0.4,
        lapNumber = if (withTrack) 1 else null,
        lapTimeSeconds = if (withTrack) i.toDouble() else null,
        distanceAlongLapM = if (withTrack) i * 30.0 else null,
        offsetFromCentrelineM = if (withTrack) 1.5 else null,
    )
}
