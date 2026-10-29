package com.trackdaybuddy.format.compare

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertThrows
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Reading a lap list out of another system's CSV export.
 *
 * The reader is tolerant on purpose: we have never seen a real RaceChrono session
 * export, only a track share, so the column names here are the documented ones rather
 * than observed ones. Everything the reader cannot take for granted is pinned below,
 * so that when a real export arrives the failure is one assertion naming one column
 * rather than a silent lap list that is subtly wrong.
 */
class RaceChronoCsvTest {

    @Test
    fun `column names are matched ignoring case, spaces and punctuation`() {
        assertEquals("lapnumber", RaceChronoCsv.normaliseColumn("Lap Number"))
        assertEquals("lapnumber", RaceChronoCsv.normaliseColumn("lap_number"))
        assertEquals("lapnumber", RaceChronoCsv.normaliseColumn("lap-number"))
        assertEquals("lapnumber", RaceChronoCsv.normaliseColumn("  LAPNUMBER  "))
        assertEquals("time", RaceChronoCsv.normaliseColumn("Time"))
    }

    @Test
    fun `the header is found after the exporter's metadata preamble`() {
        val session = RaceChronoCsv.parse(EXPORT)
        assertEquals(2, session.laps.size, "two complete laps in the fixture")
    }

    @Test
    fun `a lap lasts from its first sample to the first sample of the next lap`() {
        val laps = RaceChronoCsv.parse(EXPORT).laps
        assertEquals(62.400, laps[0].durationSeconds, 1e-6)
        assertEquals(62.500, laps[1].durationSeconds, 1e-6)
    }

    @Test
    fun `the source's own lap numbering is preserved`() {
        // Their lap 1 is not necessarily our lap 1 — that is the whole reason the
        // comparator aligns by sequence. Renumbering here would destroy the evidence.
        val laps = RaceChronoCsv.parse(EXPORT).laps
        assertEquals(listOf(1, 2), laps.map { it.number })
    }

    @Test
    fun `the final lap is incomplete and is dropped, and the reader says so`() {
        val session = RaceChronoCsv.parse(EXPORT)
        assertEquals(2, session.laps.size, "lap 3 has no end and must not be reported")
        assertTrue(
            session.notes.any { it.contains("3") },
            "a dropped lap is a note, not a silence; notes were ${session.notes}",
        )
    }

    @Test
    fun `every documented alias for the lap column is accepted`() {
        for (alias in RaceChronoCsv.LAP_NUMBER_ALIASES) {
            val text = EXPORT.replace("lap_number", alias)
            assertEquals(
                2, RaceChronoCsv.parse(text).laps.size,
                "alias '$alias' is in LAP_NUMBER_ALIASES but was not matched",
            )
        }
    }

    @Test
    fun `every documented alias for the time column is accepted`() {
        for (alias in RaceChronoCsv.TIME_ALIASES) {
            val text = EXPORT.replaceFirst("time,", "$alias,")
            assertEquals(
                2, RaceChronoCsv.parse(text).laps.size,
                "alias '$alias' is in TIME_ALIASES but was not matched",
            )
        }
    }

    @Test
    fun `a missing lap column is refused by name, not by a parse error`() {
        val text = EXPORT.replace("lap_number", "sector")
        val thrown = assertThrows(IllegalArgumentException::class.java) {
            RaceChronoCsv.parse(text)
        }
        val message = thrown.message ?: ""
        // This message is read after a trackday, by someone holding the only copy of
        // the data. It has to say what was wanted and what was there.
        assertTrue(
            message.contains("lap", ignoreCase = true),
            "the message must name the column it wanted: '$message'",
        )
        assertTrue(
            message.contains("sector", ignoreCase = true),
            "the message must say what the file actually had: '$message'",
        )
    }

    @Test
    fun `a file with no header at all is refused`() {
        assertThrows(IllegalArgumentException::class.java) {
            RaceChronoCsv.parse("RaceChrono CSV export\nSession: Aruani Grid\n")
        }
    }

    @Test
    fun `an export naming its source keeps it`() {
        assertTrue(
            RaceChronoCsv.parse(EXPORT).source.isNotBlank(),
            "a comparison report names both sides; an unnamed side is not reportable",
        )
    }

    @Test
    fun `the source is the venue, not whatever the preamble ends with`() {
        // The fixture's preamble ends with the device. A report headed "Pixel 10"
        // says nothing about which session is being compared.
        assertEquals("Aruani Grid", RaceChronoCsv.parse(EXPORT).source)
    }

    @Test
    fun `an export with no recognisable name still reports a source`() {
        val anonymous = EXPORT
            .replace("Session: Aruani Grid", "Exported: 2026-10-30")
            .replace("Device: Pixel 10", "Firmware: 9.1.2")
        assertTrue(RaceChronoCsv.parse(anonymous).source.isNotBlank())
    }

    private companion object {
        /**
         * The shape RaceChrono documents: a short metadata preamble, then a header row,
         * then one row per sample. Three laps, of which the last has no end.
         */
        val EXPORT = """
            RaceChrono CSV export
            Session: Aruani Grid
            Device: Pixel 10

            time,lap_number,speed_kph
            0.000,1,0.0
            1.000,1,41.2
            62.400,2,88.7
            63.000,2,90.1
            124.900,3,91.0
            125.000,3,89.4
        """.trimIndent()
    }
}
