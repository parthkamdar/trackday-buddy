package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.session.AttemptStage
import com.trackdaybuddy.core.session.CaptureAttempt
import com.trackdaybuddy.core.session.SessionEntry
import java.time.LocalDateTime
import java.time.ZoneId
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

class SessionListItemTest {

    private val zone = ZoneId.of("Asia/Kolkata")
    private val start = LocalDateTime.of(2026, 12, 5, 10, 42).atZone(zone).toInstant().toEpochMilli()

    private fun entry(size: Long = 35_000_000L, minutes: Long = 20, attempt: CaptureAttempt? = null) =
        SessionEntry(
            fileName = "20261205-104200.tdblog",
            startedAtMs = start,
            endedAtMs = start + minutes * 60_000L,
            sizeBytes = size,
            attempt = attempt,
        )

    @Test
    fun `a ride says where, when, how many laps and the best`() {
        val summary = SessionSummary("Aruani Grid", lapCount = 5, cleanLapCount = 4, bestLapSeconds = 91.84, rideSeconds = 1180.0)
        val item = SessionListItem.of(entry(), summary, zone, null)
        assertEquals(SessionListItem.Kind.RIDE, item.kind)
        assertEquals("Aruani Grid", item.title)
        assertEquals("Sat 5 Dec · 10:42", item.whenText)
        assertEquals("20 min", item.durationText)
        assertEquals("5 laps", item.lapsText)
        assertEquals("1:31.84", item.bestLap)
    }

    @Test
    fun `a ride whose summary is not worked out yet shows only what the file knows`() {
        val item = SessionListItem.of(entry(), null, zone, null)
        assertEquals(SessionListItem.UNNAMED_RIDE, item.title)
        assertEquals("20 min", item.durationText)
        assertNull(item.lapsText)
        assertNull(item.bestLap)
    }

    @Test
    fun `no track nearby is a plain Ride, not an invented place`() {
        val summary = SessionSummary(null, 0, 0, null, 600.0)
        val item = SessionListItem.of(entry(), summary, zone, null)
        assertEquals("Ride", item.title)
        assertEquals("No laps timed", item.lapsText)
        assertNull(item.bestLap)
    }

    @Test
    fun `one lap is not plural`() {
        val summary = SessionSummary("Aruani Grid", 1, 1, 100.0, 300.0)
        assertEquals("1 lap", SessionListItem.of(entry(), summary, zone, null).lapsText)
    }

    @Test
    fun `an empty file is nothing recorded, with no figures`() {
        val item = SessionListItem.of(entry(size = 0), null, zone, null)
        assertEquals(SessionListItem.Kind.EMPTY, item.kind)
        assertEquals(SessionListItem.NOTHING_RECORDED, item.title)
        assertNull(item.durationText)
    }

    @Test
    fun `a start with nothing behind it carries the reason`() {
        val attempt = CaptureAttempt(id = "20261205-104200", startedAtMs = start, stage = AttemptStage.FAILED)
        val item = SessionListItem.of(entry(size = 0, attempt = attempt), null, zone, "Location was switched off.")
        assertEquals(SessionListItem.Kind.ATTEMPT, item.kind)
        assertEquals("Location was switched off.", item.problemText)
    }

    @Test
    fun `under half a minute is not rounded to zero minutes`() {
        assertEquals("<1 min", SessionListItem.minutes(12.0))
        assertNull(SessionListItem.minutes(0.0))
    }

    @Test
    fun `the summary file round-trips and is refused for any other log`() {
        val s = SessionSummary("Aruani Grid", 5, 4, 91.84, 1180.5)
        val text = SummaryCodec.encode("k1", s)
        assertEquals(s, SummaryCodec.decode("k1", text))
        assertNull(SummaryCodec.decode("k2", text), "a changed log or build must not reuse the old summary")
        assertNull(SummaryCodec.decode("k1", "garbage"))
        val noBest = SessionSummary(null, 0, 0, null, 60.0)
        assertEquals(noBest, SummaryCodec.decode("k", SummaryCodec.encode("k", noBest)))
    }

    // ---- The date and the time, split apart -----------------------------------------

    /**
     * Grouping the list by day needs the date on its own, and a row inside a day needs
     * the time on its own: repeating "Sat 5 Dec" on every row of a day whose header
     * already says it is noise. So the one formatter splits into two, and the composition
     * stays as the third.
     *
     * The split is the risk here, not the formatting. `whenText` is still what the delete
     * confirmation shows, and the assertion at :32 above is the guard that its output did
     * not move; these cases pin the two halves it is now built from.
     */
    @Test
    fun `the date alone is the day, the date and the short month`() {
        assertEquals("Sat 5 Dec", SessionListItem.dateText(start, zone))
    }

    @Test
    fun `the time alone is hours and minutes`() {
        assertEquals("10:42", SessionListItem.timeText(start, zone))
    }

    /**
     * Zero-padding, which the 10:42 fixture cannot see.
     *
     * A morning session at 09:05 is the common case at a trackday — the first group goes
     * out early. Dropped padding gives "9:5", which reads as a lap time.
     */
    @Test
    fun `a morning time is zero-padded on both halves`() {
        val morning = LocalDateTime.of(2026, 12, 5, 9, 5).atZone(zone).toInstant().toEpochMilli()

        assertEquals("09:05", SessionListItem.timeText(morning, zone))
    }

    /**
     * The composition, asserted as a literal rather than as `dateText + " · " + timeText`.
     *
     * Written the second way this case would only check the implementation against
     * itself and would pass whatever the separator became. Written as a literal it pins
     * the separator, the order and the padding together — and the padding is why this
     * uses 09:05 rather than the 10:42 fixture, where it changes nothing.
     */
    @Test
    fun `the full date and time is the date, a dot and the time`() {
        val morning = LocalDateTime.of(2026, 12, 5, 9, 5).atZone(zone).toInstant().toEpochMilli()

        assertEquals("Sat 5 Dec · 09:05", SessionListItem.whenText(morning, zone))
    }

    /**
     * Every kind of row carries its time.
     *
     * `of(...)` builds the data class on three separate branches — a ride, a file with
     * nothing in it, and a capture attempt that failed — so a forgotten `timeText =`
     * would show up on exactly one of them and nowhere else. An empty recording and a
     * failed attempt are the two rows a rider most needs placed in the day, because they
     * are the ones they will ask about.
     */
    @Test
    fun `a ride, an empty file and a failed attempt all carry the time`() {
        val attempt = CaptureAttempt(id = "20261205-104200", startedAtMs = start, stage = AttemptStage.FAILED)

        val ride = SessionListItem.of(entry(), SessionSummary("Aruani Grid", 5, 4, 91.84, 1180.0), zone, null)
        val empty = SessionListItem.of(entry(size = 0), null, zone, null)
        val failed = SessionListItem.of(entry(size = 0, attempt = attempt), null, zone, "Location was switched off.")

        assertEquals(SessionListItem.Kind.RIDE, ride.kind)
        assertEquals(SessionListItem.Kind.EMPTY, empty.kind)
        assertEquals(SessionListItem.Kind.ATTEMPT, failed.kind)

        assertEquals("10:42", ride.timeText)
        assertEquals("10:42", empty.timeText)
        assertEquals("10:42", failed.timeText)
    }
}
