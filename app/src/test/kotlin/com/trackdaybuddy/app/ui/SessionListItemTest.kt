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
}
