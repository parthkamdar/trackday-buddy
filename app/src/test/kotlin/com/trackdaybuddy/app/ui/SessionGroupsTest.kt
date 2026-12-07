package com.trackdaybuddy.app.ui

import java.time.LocalDate
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * How the sessions list is divided into days.
 *
 * The list is one flat run of rows today, so a rider with four trackdays on it scrolls
 * past three of them to reach the one they want. Grouping by the local date each session
 * was recorded is the fix, and the part worth pinning is not the Compose wiring — it is
 * the order. Newest day first, newest session first inside a day, and nothing silently
 * lost on the way.
 *
 * [SessionGroups] is generic over a `startedAtMs` selector precisely so these cases can
 * be written with plain `Long`s: no app types, no Android, no device. The identity
 * selector below means a group's items *are* their timestamps, which makes an expected
 * value readable as a list of lists.
 *
 * The one case that is not about ordering is the undated group. `SessionCatalog.startOf`
 * returns `0L` for a capture attempt that never got a start time, and a recording that
 * saved nothing is exactly the row a rider needs to see. Filing it under 1 Jan 1970
 * would both invent a date and bury it in the oldest group, which starts collapsed.
 */
class SessionGroupsTest {

    private val ist = ZoneId.of("Asia/Kolkata")
    private val utc = ZoneId.of("UTC")

    /** An epoch millisecond for a wall-clock time in a zone, so the cases read as dates. */
    private fun at(year: Int, month: Int, day: Int, hour: Int, minute: Int, zone: ZoneId = ist): Long =
        LocalDateTime.of(year, month, day, hour, minute).atZone(zone).toInstant().toEpochMilli()

    /** Group plain timestamps by themselves: items and keys are the same value. */
    private fun group(items: List<Long>, zone: ZoneId = ist) = SessionGroups.of(items, zone) { it }

    private fun date(year: Int, month: Int, day: Int) = LocalDate.of(year, month, day)

    // ---- of(): the shape of the answer -------------------------------------------

    /** Case 1. */
    @Test
    fun `an empty list gives no groups`() {
        assertEquals(emptyList<SessionGroups.Group<Long>>(), group(emptyList()))
    }

    /** Case 2. */
    @Test
    fun `sessions all on one date give exactly one group carrying that date`() {
        val groups = group(listOf(at(2026, 12, 5, 7, 54), at(2026, 12, 5, 9, 27), at(2026, 12, 5, 9, 57)))

        assertEquals(1, groups.size)
        assertEquals(date(2026, 12, 5), groups[0].date)
        assertEquals(3, groups[0].items.size)
    }

    /** Case 3. */
    @Test
    fun `three dates give three groups, newest date first`() {
        val groups = group(listOf(at(2026, 11, 1, 12, 0), at(2026, 12, 5, 9, 27), at(2026, 11, 7, 15, 30)))

        assertEquals(
            listOf(date(2026, 12, 5), date(2026, 11, 7), date(2026, 11, 1)),
            groups.map { it.date },
        )
    }

    /**
     * Case 4.
     *
     * Supplied oldest-first on purpose. The catalog's order is not a contract, so the
     * sort has to be explicit rather than inherited from the caller.
     */
    @Test
    fun `items inside a group come back newest first whatever order they arrived in`() {
        val early = at(2026, 12, 5, 7, 54)
        val mid = at(2026, 12, 5, 9, 27)
        val late = at(2026, 12, 5, 9, 57)

        val groups = group(listOf(early, mid, late))

        assertEquals(listOf(late, mid, early), groups[0].items)
    }

    /** Case 5 — the midnight boundary, where a day's last session and the next day's first meet. */
    @Test
    fun `two minutes either side of midnight are two different days`() {
        val groups = group(listOf(at(2026, 12, 5, 23, 59), at(2026, 12, 6, 0, 1)))

        assertEquals(listOf(date(2026, 12, 6), date(2026, 12, 5)), groups.map { it.date })
    }

    /**
     * Case 6 — the same instant belongs to different days in different zones.
     *
     * 00:30 on 6 December in Bangalore is 19:00 on 5 December in UTC. Both answers are
     * correct for their zone, which is why the zone is a parameter and not read from the
     * default. An implementation using `Instant` arithmetic or the system zone fails one
     * half of this.
     */
    @Test
    fun `the day an instant belongs to depends on the zone it is read in`() {
        val justAfterMidnightInBangalore = at(2026, 12, 6, 0, 30)

        assertEquals(date(2026, 12, 6), group(listOf(justAfterMidnightInBangalore), ist)[0].date)
        assertEquals(date(2026, 12, 5), group(listOf(justAfterMidnightInBangalore), utc)[0].date)
    }

    /** Case 7. */
    @Test
    fun `grouping is by date, not by instant`() {
        val groups = group(listOf(at(2026, 12, 5, 7, 54), at(2026, 12, 5, 19, 40)))

        assertEquals(1, groups.size, "two times on one date are one day, however far apart")
    }

    // ---- of(): nothing lost on the way -------------------------------------------

    /**
     * Case 11 — every input appears exactly once.
     *
     * The ordering cases above are all satisfied by an implementation that keeps only the
     * first session of each day, which is a plausible thing for a `groupBy`-and-`map`
     * chain to do by accident. This is the case that catches it.
     */
    @Test
    fun `every session survives grouping, none dropped and none duplicated`() {
        val input = shuffledAcrossThreeDays()

        val returned = group(input).flatMap { it.items }

        assertEquals(input.size, returned.size)
        assertEquals(input.sorted(), returned.sorted())
    }

    /**
     * Case 12.
     *
     * Two sessions can share a start time — a duplicated file, or two attempts recorded
     * in the same minute. `distinct()` anywhere in the chain silently loses one of them.
     */
    @Test
    fun `two sessions with the identical timestamp both survive`() {
        val same = at(2026, 12, 5, 9, 27)

        val groups = group(listOf(same, same))

        assertEquals(1, groups.size)
        assertEquals(listOf(same, same), groups[0].items)
    }

    /**
     * Case 13 — group order and within-group order pinned in one assertion.
     *
     * Sorting everything ascending and then reversing the group list passes every case
     * above: the days come out newest first and each day's items come out oldest first,
     * which no single-day case can see. Only the whole expected structure catches it.
     */
    @Test
    fun `the whole grouped structure is pinned, days and sessions together`() {
        val groups = group(shuffledAcrossThreeDays())

        assertEquals(
            listOf(
                SessionGroups.Group(
                    date(2026, 12, 5),
                    listOf(at(2026, 12, 5, 9, 57), at(2026, 12, 5, 9, 27), at(2026, 12, 5, 7, 54)),
                ),
                SessionGroups.Group(
                    date(2026, 11, 7),
                    listOf(at(2026, 11, 7, 15, 30), at(2026, 11, 7, 10, 0)),
                ),
                SessionGroups.Group(
                    date(2026, 11, 1),
                    listOf(at(2026, 11, 1, 12, 0)),
                ),
            ),
            groups,
        )
    }

    /** Three days, two of them with more than one session, deliberately out of order. */
    private fun shuffledAcrossThreeDays() = listOf(
        at(2026, 11, 1, 12, 0),
        at(2026, 12, 5, 9, 27),
        at(2026, 11, 7, 15, 30),
        at(2026, 12, 5, 9, 57),
        at(2026, 11, 7, 10, 0),
        at(2026, 12, 5, 7, 54),
    )

    // ---- of(): the sessions with no date -----------------------------------------

    /** Case 14. */
    @Test
    fun `a session with no start time gets a null date, not 1970`() {
        val groups = group(listOf(at(2026, 12, 5, 9, 27), 0L))

        assertNull(groups.last().date, "no usable start time means no date at all")
        assertEquals(listOf(0L), groups.last().items)
    }

    /** Case 15. */
    @Test
    fun `dated groups come newest first and the undated group comes last`() {
        val groups = group(listOf(0L, at(2026, 11, 7, 10, 0), at(2026, 12, 5, 9, 27)))

        assertEquals(listOf(date(2026, 12, 5), date(2026, 11, 7), null), groups.map { it.date })
    }

    /**
     * Case 15b — several undated sessions are one group, in the order they arrived.
     *
     * Three things this is the only case to reach, each of which an implementation can
     * get wrong while passing every other case in this file:
     *
     * - **One group, not one per item.** A `groupBy` on a null-producing key gives one
     *   group; a `partition` and a `map` per leftover item gives several.
     * - **Input order, not sorted order.** There is no meaningful order to sort these by,
     *   so the list the catalog handed over is the one to keep. Sorting the undated items
     *   descending with the rest would put the `-5L` between the two `0L`s.
     * - **`<= 0`, not `== 0`.** A negative start time is as unusable as a zero, and it is
     *   what a clock read before the epoch would produce. Tested against `== 0` it would
     *   be filed under 1969 — the invented date this group exists to avoid.
     */
    @Test
    fun `several undated sessions form one group, in the order they arrived`() {
        val dec5 = at(2026, 12, 5, 9, 27)

        val groups = group(listOf(0L, dec5, -5L, 0L))

        assertEquals(
            listOf(
                SessionGroups.Group(date(2026, 12, 5), listOf(dec5)),
                SessionGroups.Group(null, listOf(0L, -5L, 0L)),
            ),
            groups,
        )
    }

    // ---- key() --------------------------------------------------------------------

    /** Case 16. */
    @Test
    fun `a group's key is its ISO date, or the literal unknown`() {
        val groups = group(listOf(at(2026, 12, 5, 9, 27), 0L))

        assertEquals("2026-12-05", SessionGroups.key(groups[0]))
        assertEquals("unknown", SessionGroups.key(groups[1]))
    }

    // ---- initialCollapsed() -------------------------------------------------------

    /** Case 17. */
    @Test
    fun `everything but the first group starts collapsed`() {
        val one = group(listOf(at(2026, 12, 5, 9, 27)))
        val three = group(listOf(at(2026, 12, 5, 9, 27), at(2026, 11, 7, 10, 0), at(2026, 11, 1, 12, 0)))

        assertEquals(emptySet<String>(), SessionGroups.initialCollapsed(emptyList()))
        assertEquals(emptySet<String>(), SessionGroups.initialCollapsed(one), "a single day has nothing to fold")
        assertEquals(setOf("2026-11-07", "2026-11-01"), SessionGroups.initialCollapsed(three))
    }

    /**
     * Case 17b — the undated group collapses under the key it is actually looked up by.
     *
     * `groups.drop(1).map { it.date.toString() }` passes case 17 and yields `"null"` for
     * the undated group. The screen looks that group up by `key(...)`, which gives
     * `"unknown"`, so the header would never match its own collapsed entry and the group
     * would render expanded while the set said otherwise.
     */
    @Test
    fun `the undated group collapses under its key, not under its date`() {
        val groups = group(listOf(at(2026, 12, 5, 9, 27), 0L))

        assertEquals(setOf("unknown"), SessionGroups.initialCollapsed(groups))
    }

    /**
     * Case 17c — a rider whose only sessions are failed attempts still sees them.
     *
     * The undated group sorts last, so "all but the first" is what keeps it open when it
     * is the only group. Without this the first thing such a rider sees is a single
     * collapsed header.
     */
    @Test
    fun `an undated group on its own stays expanded`() {
        assertEquals(emptySet<String>(), SessionGroups.initialCollapsed(group(listOf(0L))))
    }

    // ---- toggle() -----------------------------------------------------------------

    /** Case 18. */
    @Test
    fun `toggling adds a key that was absent and removes one that was present`() {
        val collapsed = SessionGroups.toggle(emptySet(), "2026-12-05")
        assertEquals(setOf("2026-12-05"), collapsed)

        assertEquals(emptySet<String>(), SessionGroups.toggle(collapsed, "2026-12-05"))
    }

    /** Toggling one day must not disturb another. */
    @Test
    fun `toggling one group leaves the other collapsed keys alone`() {
        val before = setOf("2026-11-07", "2026-11-01")

        val after = SessionGroups.toggle(before, "2026-11-07")

        assertEquals(setOf("2026-11-01"), after)
        assertTrue(before.contains("2026-11-07"), "toggle must not mutate the set it was given")
    }
}
