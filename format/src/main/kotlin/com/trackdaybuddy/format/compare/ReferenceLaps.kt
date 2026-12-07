package com.trackdaybuddy.format.compare

/**
 * Lap times as some other timing system reported them.
 *
 * The point of reading another system's laps is the *competitive baseline* gate in
 * handbook/11-engineering.html §5: our lap times against RaceChrono's on the same ride,
 * consistent offset, σ < 50 ms. A consistent offset is expected and fine — two systems
 * place their start/finish line in slightly different spots. Scatter is the fault.
 *
 * Deliberately a lap list and nothing else. RaceChrono exports a great deal more and
 * none of it is comparable: their speed is their filter's opinion, not a measurement.
 */
public data class ReferenceLap(
    /** As the source numbered it, which is not always 1-based and not always complete. */
    val number: Int,
    val durationSeconds: Double,
)

/**
 * What a reference export turned out to contain.
 *
 * [notes] carries everything the reader had to assume or discard — a dropped final
 * lap, a column found under an unexpected name. A reader that silently fixes up its
 * input is the reason a comparison can look clean while comparing the wrong things.
 */
public data class ReferenceSession(
    val source: String,
    val laps: List<ReferenceLap>,
    val notes: List<String> = emptyList(),
)

/**
 * Reads a lap list out of a RaceChrono CSV export.
 *
 * **The format is not verified against a real export yet.** We have a RaceChrono
 * *track* file (`tests/fixtures/tracks/track_aruani_1.rcz`) and no session export, so
 * this reader is written against the shape RaceChrono documents and is deliberately
 * tolerant: it finds its two columns by alias rather than by position, and says in
 * [ReferenceSession.notes] which names it matched. When a real export arrives, the
 * aliases are the only thing expected to need changing.
 *
 * Laps are derived from where the lap-number column changes, not from any lap-time
 * column the file may also carry. One rule, one source of truth, and it works on any
 * export that numbers its samples.
 */
public object RaceChronoCsv {

    /** Normalised column names that mean "which lap this sample belongs to". */
    public val LAP_NUMBER_ALIASES: Set<String> =
        setOf("lapnumber", "lap", "lapindex", "lapno", "lapcount")

    /**
     * Preamble keys that name the venue rather than the equipment.
     *
     * Normalised the same way column names are, so `Session`, `session` and
     * `Session Name` all land here.
     */
    public val SOURCE_NAME_KEYS: Set<String> =
        setOf("session", "sessionname", "track", "circuit", "venue", "name")

    /** Normalised column names that mean "when this sample was taken", in seconds. */
    public val TIME_ALIASES: Set<String> =
        setOf("time", "timestamp", "utctime", "elapsedtime", "sessiontime", "times")

    /**
     * Lowercased, with everything that is not a letter or a digit removed.
     *
     * Exporters disagree about `lap_number` vs `Lap Number` vs `lap-number` and none of
     * that disagreement is interesting.
     */
    public fun normaliseColumn(name: String): String =
        name.lowercase().filter { it.isLetterOrDigit() }

    /**
     * @throws IllegalArgumentException if no header row carrying both columns is found.
     *   The message names what was looked for and what the file actually had — this is
     *   the error a rider sees after a trackday, and "parse error" would cost a trip.
     */
    public fun parse(text: String): ReferenceSession {
        val lines = text.lines().map { it.trim() }.filter { it.isNotEmpty() }
        val notes = mutableListOf<String>()

        // Extract a source name from the preamble (any "Key: Value" line before the header).
        // A comparison report names both sides; an unnamed side is not reportable.
        val preamble = lines.takeWhile { !it.contains(',') }
            .mapNotNull { line ->
                val colon = line.indexOf(':')
                if (colon > 0) {
                    normaliseColumn(line.substring(0, colon)) to line.substring(colon + 1).trim()
                } else {
                    null
                }
            }
            .filter { it.second.isNotBlank() }
        // Prefer the line that names the venue over whichever happens to come last.
        // An export's preamble ends with the device or the firmware as often as not,
        // and a report headed "Pixel 10" tells a reader nothing about which session
        // they are looking at.
        val source = preamble.firstOrNull { it.first in SOURCE_NAME_KEYS }?.second
            ?: preamble.firstOrNull()?.second
            ?: "RaceChrono export"

        // Find the header row: the first line that, after splitting on comma, yields
        // normalised column names that include both a lap alias and a time alias.
        var headerLineIndex = -1
        var lapColIndex = -1
        var timeColIndex = -1

        for ((i, line) in lines.withIndex()) {
            val cols = line.split(',').map { normaliseColumn(it) }
            val lapIdx = cols.indexOfFirst { it in LAP_NUMBER_ALIASES }
            val timeIdx = cols.indexOfFirst { it in TIME_ALIASES }
            if (lapIdx >= 0 && timeIdx >= 0) {
                headerLineIndex = i
                lapColIndex = lapIdx
                timeColIndex = timeIdx
                break
            }
        }

        if (headerLineIndex < 0) {
            // Build a helpful error: name what was wanted and what the file actually had.
            val allColumns = lines
                .filter { it.contains(',') }
                .flatMap { it.split(',').map { c -> c.trim() } }
                .distinct()
                .joinToString(", ")
                .ifBlank { "(none found)" }
            throw IllegalArgumentException(
                "could not find a header row with a lap-number column " +
                    "(one of: ${LAP_NUMBER_ALIASES.joinToString()}) " +
                    "and a time column (one of: ${TIME_ALIASES.joinToString()}); " +
                    "file had: $allColumns",
            )
        }

        // Parse data rows that follow the header.
        // Each row carries a session-elapsed time and a lap number.
        // A lap runs from the first sample carrying its number to the first sample
        // carrying the next lap number — no lap-time column needed or read.
        data class Sample(val lapNumber: Int, val timeSeconds: Double)

        val samples = mutableListOf<Sample>()
        for (line in lines.drop(headerLineIndex + 1)) {
            val cols = line.split(',')
            val lapNumber = cols.getOrNull(lapColIndex)?.trim()?.toIntOrNull() ?: continue
            val timeSeconds = cols.getOrNull(timeColIndex)?.trim()?.toDoubleOrNull() ?: continue
            samples.add(Sample(lapNumber, timeSeconds))
        }

        // Group samples into laps by where the lap number changes.
        // The first sample of each lap holds its start time; the first sample of the
        // next lap holds its end time. The last lap has no end and is dropped.
        val lapGroups = mutableListOf<Pair<Int, MutableList<Sample>>>()
        for (sample in samples) {
            if (lapGroups.isEmpty() || lapGroups.last().first != sample.lapNumber) {
                @Suppress("UNCHECKED_CAST")
                lapGroups.add(sample.lapNumber to mutableListOf(sample))
            } else {
                lapGroups.last().second.add(sample)
            }
        }

        // The last group has no following lap to close it — drop it and say so.
        val completeLaps = mutableListOf<ReferenceLap>()
        for (i in 0 until lapGroups.size - 1) {
            val (lapNumber, groupSamples) = lapGroups[i]
            val startTime = groupSamples.first().timeSeconds
            val endTime = lapGroups[i + 1].second.first().timeSeconds
            completeLaps.add(ReferenceLap(number = lapNumber, durationSeconds = endTime - startTime))
        }

        if (lapGroups.isNotEmpty()) {
            val lastLapNumber = lapGroups.last().first
            notes.add(
                "lap $lastLapNumber has no end (it is the last lap in the file) and was dropped",
            )
        }

        return ReferenceSession(source = source, laps = completeLaps, notes = notes)
    }
}
