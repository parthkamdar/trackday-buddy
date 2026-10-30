package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What `tdb export` does at the command line.
 *
 * The command itself is thin — the formats are tested in `:format` and the row building
 * in `:core`. What is pinned here is the behaviour a person meets: a wrong flag that
 * says what the right ones are, and a summary that names the file it just wrote,
 * because an export whose path you have to guess at is an export you cannot find.
 */
class ExportCommandTest {

    @Test
    fun `a missing path fails rather than exporting nothing`() {
        assertEquals(2, Export.run(emptyList()))
    }

    @Test
    fun `a missing format fails`() {
        assertEquals(2, Export.run(listOf("session.tdblog")))
    }

    @Test
    fun `an unknown format fails`() {
        assertEquals(2, Export.run(listOf("session.tdblog", "--format", "xlsx")))
    }

    @Test
    fun `a file that is not there fails`() {
        assertEquals(2, Export.run(listOf("/no/such/session.tdblog", "--format", "csv")))
    }

    @Test
    fun `an option's value is not mistaken for the session path`() {
        // The defect that ate a track file: a positional scan that takes the value of
        // the first option. Here it would try to export the track file as a session.
        assertEquals(
            2,
            Export.run(listOf("--track", "/no/such/t.tdbtrack", "--format", "csv")),
            "no session path was given, so this must fail rather than export a track file",
        )
    }

    @Test
    fun `the summary names the file, the format and the row count`() {
        val out = Export.summary("/tmp/road.csv", "csv", 1294, emptyList())

        assertTrue(out.contains("/tmp/road.csv"), out)
        assertTrue(out.contains("1294"), out)
        assertTrue(out.lowercase().contains("csv"), out)
    }

    @Test
    fun `the summary repeats every caveat the export carries`() {
        // The notes are in the file, but a rider who exported to hand to a coach reads
        // the terminal, not the file's comment block.
        val out = Export.summary(
            "/tmp/road.vbo", "vbo", 1294,
            listOf("no centreline: s and n are empty", "12 fixes rejected by ingest"),
        )

        assertTrue(out.contains("no centreline"), out)
        assertTrue(out.contains("12 fixes rejected"), out)
    }

    @Test
    fun `an export with nothing to say about itself says nothing extra`() {
        val out = Export.summary("/tmp/road.csv", "csv", 1294, emptyList())
        assertFalse(out.contains("note"), "an empty note list produced a heading:\n$out")
    }

    @Test
    fun `an export of zero rows is reported as such, not as success`() {
        // A 0-row export is almost always a session that failed to ingest. Printing
        // "wrote /tmp/road.csv" and exiting 0 hides it.
        val out = Export.summary("/tmp/road.csv", "csv", 0, emptyList())
        assertTrue(out.lowercase().contains("no "), "zero rows read as an ordinary success:\n$out")
    }
}
