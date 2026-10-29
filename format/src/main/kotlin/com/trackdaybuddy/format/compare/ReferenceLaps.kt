package com.trackdaybuddy.format.compare

/**
 * Lap times as some other timing system reported them.
 *
 * The point of reading another system's laps is the *competitive baseline* gate in
 * docs/11-engineering.md §5: our lap times against RaceChrono's on the same ride,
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

    /** Normalised column names that mean "when this sample was taken", in seconds. */
    public val TIME_ALIASES: Set<String> =
        setOf("time", "timestamp", "utctime", "elapsedtime", "sessiontime", "times")

    /**
     * Lowercased, with everything that is not a letter or a digit removed.
     *
     * Exporters disagree about `lap_number` vs `Lap Number` vs `lap-number` and none of
     * that disagreement is interesting.
     */
    public fun normaliseColumn(name: String): String = TODO("packet 0002")

    /**
     * @throws IllegalArgumentException if no header row carrying both columns is found.
     *   The message names what was looked for and what the file actually had — this is
     *   the error a rider sees after a trackday, and "parse error" would cost a trip.
     */
    public fun parse(text: String): ReferenceSession = TODO("packet 0002")
}
