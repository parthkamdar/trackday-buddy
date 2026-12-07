package com.trackdaybuddy.app.ui

/**
 * What to do at a trackday, in order.
 *
 * Instructions only. The reasoning behind each one is in
 * handbook/reviews/pre-trackday.html and ADR 0008 — a rider holding a helmet does not want
 * a paragraph, and a checklist that explains itself is a checklist nobody finishes.
 *
 * Each item carries a stable [Item.id], because the tick marks are saved against it.
 * **Changing an id resets that tick**, and changing the text does not, which is the
 * right way round: rewording an instruction should not wipe a rider's place in the
 * list halfway through a trackday.
 */
internal object TrackChecklist {

    /** What fits on one line of monospace at 15sp on a 1080-wide phone. */
    const val MAX_LINE: Int = 37

    data class Item(val id: String, val text: String)

    data class Section(val title: String, val items: List<Item>)

    val sections: List<Section> = listOf(
        Section(
            "THE NIGHT BEFORE",
            listOf(
                Item("maps", "Download track maps, on wi-fi"),
                Item("charge", "Charge the phone to 100%"),
                Item("space", "Leave 2 GB free — 20 min is ~35 MB"),
                Item("powerbank", "Pack a power bank and cable"),
                Item("racechrono", "Check RaceChrono still opens"),
            ),
        ),
        Section(
            "AT THE TRACK, ONCE",
            listOf(
                Item("preflight", "Run Pre-flight check"),
                Item("mount", "Record asks placement each session"),
                Item("trip-start", "Write down the bike's trip meter"),
                Item("noise-floor", "Record 2 min standing still"),
            ),
        ),
        Section(
            "EVERY SESSION",
            listOf(
                Item("start-before", "Start capture before you move"),
                Item("start-rc", "Start RaceChrono too"),
                Item("pocket", "Phone in breast pocket, zip shut"),
                Item("stop-after", "Stop capture after you have stopped"),
                Item("trip-each", "Note the trip meter"),
                Item("check-green", "Debrief: RECORDED is green"),
                Item("check-drops", "Dropouts over 10? Move phone higher"),
                Item("check-laps", "Lap data: lap count looks right"),
            ),
        ),
        Section(
            "ONE TIME EACH, ANY SESSION",
            listOf(
                Item("slow-lap", "Ride one deliberately slow lap"),
                Item("wrong-place", "One lap, phone in trouser pocket"),
                Item("place-line", "Map: place start/finish, check WORKS"),
            ),
        ),
        Section(
            "BEFORE YOU DRIVE HOME",
            listOf(
                Item("rc-export", "RaceChrono: export session to CSV"),
                Item("trip-end", "Note the final trip meter"),
                Item("keep", "Delete nothing"),
                Item("photo", "Photo of the lap-time sheet"),
            ),
        ),
    )

    /** Every item, flat. Used to count progress and to clear the ticks. */
    val allItems: List<Item> get() = sections.flatMap { it.items }
}
