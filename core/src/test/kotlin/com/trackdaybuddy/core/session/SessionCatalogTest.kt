package com.trackdaybuddy.core.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.time.LocalDateTime
import java.time.ZoneId

/**
 * The session list, which is the only screen that shows a rider everything they have
 * recorded.
 *
 * Every time is in Asia/Kolkata and passed explicitly, because a test that depends on
 * the machine's timezone passes in Bangalore and fails in CI.
 */
class SessionCatalogTest {

    private val zone = ZoneId.of("Asia/Kolkata")

    private fun at(text: String): Long =
        LocalDateTime.parse(text).atZone(zone).toInstant().toEpochMilli()

    private fun file(name: String, endedAt: String, sizeBytes: Long = 1_000_000) =
        SessionFile(name, at(endedAt), sizeBytes)

    @Test
    fun `newest first, because that is the one you just recorded`() {
        val catalog = SessionCatalog.of(
            listOf(
                file("20261028-143446.tdblog", "2026-10-28T14:40:00"),
                file("20261029-215558.tdblog", "2026-10-29T22:01:00"),
                file("20261028-222035.tdblog", "2026-10-28T22:42:00"),
            ),
            zone,
        )
        assertEquals(
            listOf("20261029-215558.tdblog", "20261028-222035.tdblog", "20261028-143446.tdblog"),
            catalog.entries.map { it.fileName },
        )
    }

    @Test
    fun `the label is the date and the two times`() {
        val catalog = SessionCatalog.of(
            listOf(file("20261029-215558.tdblog", "2026-10-29T22:01:00")),
            zone,
        )
        assertEquals("29 Oct | 21:55 - 22:01", catalog.entries.single().label(zone))
    }

    @Test
    fun `the start time comes from the name and the end from the file`() {
        val entry = SessionCatalog.of(
            listOf(file("20261029-215558.tdblog", "2026-10-29T22:01:00")),
            zone,
        ).entries.single()

        assertEquals(at("2026-10-29T21:55:58"), entry.startedAtMs)
        assertEquals(at("2026-10-29T22:01:00"), entry.endedAtMs)
        assertEquals(302L, entry.durationSeconds)
    }

    @Test
    fun `a file older than its own name has no duration rather than a negative one`() {
        // A session copied back onto a device carries whatever last-modified the copy
        // gave it. Nonsense in, nothing out — never a negative time on screen.
        val entry = SessionCatalog.of(
            listOf(file("20261029-215558.tdblog", "2026-10-29T20:00:00")),
            zone,
        ).entries.single()
        assertEquals(0L, entry.durationSeconds)
    }

    @Test
    fun `an empty session is listed, not hidden`() {
        // Six zero-byte files exist on the Note 10 from a crash that survived eight
        // attempts partly because nothing on the phone showed them.
        val catalog = SessionCatalog.of(
            listOf(
                file("20261028-134747.tdblog", "2026-10-28T13:47:47", sizeBytes = 0),
                file("20261028-143446.tdblog", "2026-10-28T14:40:00"),
            ),
            zone,
        )
        assertEquals(2, catalog.entries.size)
        assertTrue(catalog.entries.first { it.sizeBytes == 0L }.isEmpty)
        assertFalse(catalog.entries.first { it.sizeBytes > 0L }.isEmpty)
    }

    @Test
    fun `anything that is not a session is reported, never silently dropped`() {
        val catalog = SessionCatalog.of(
            listOf(
                file("20261029-215558.tdblog", "2026-10-29T22:01:00"),
                file("notes.txt", "2026-10-29T22:01:00"),
                file("rubbish.tdblog", "2026-10-29T22:01:00"),
            ),
            zone,
        )
        assertEquals(listOf("20261029-215558.tdblog"), catalog.entries.map { it.fileName })
        assertEquals(setOf("notes.txt", "rubbish.tdblog"), catalog.unreadable.toSet())
    }

    @Test
    fun `reads a real directory`(@TempDir dir: File) {
        File(dir, "20261029-215558.tdblog").apply {
            writeBytes(ByteArray(2048))
            setLastModified(at("2026-10-29T22:01:00"))
        }
        File(dir, "20261029-220500.tdblog").apply {
            writeBytes(ByteArray(0))
            setLastModified(at("2026-10-29T22:05:01"))
        }

        val catalog = SessionCatalog.ofDirectory(dir, zone)

        assertEquals(2, catalog.entries.size)
        assertEquals("20261029-220500.tdblog", catalog.entries.first().fileName)
        assertEquals(2048L, catalog.entries.last().sizeBytes)
    }

    // ── Attempts ──────────────────────────────────────────────────────────────────────
    //
    // The rider pressed START. Whatever happened next, that has to be on the screen.

    private fun attempt(
        id: String,
        startedAt: String,
        stage: AttemptStage = AttemptStage.REQUESTED,
        failure: AttemptFailure? = null,
    ) = CaptureAttempt(id, at(startedAt), stage, failure)

    @Test
    fun `an attempt with no log at all is still a row`() {
        val catalog = SessionCatalog.of(
            emptyList(),
            zone,
            listOf(attempt("20261113-091500", "2026-11-13T09:15:00")),
        )

        val entry = catalog.entries.single()
        assertEquals("20261113-091500.tdbattempt", entry.fileName)
        assertTrue(entry.isEmpty)
        assertTrue(entry.isAttemptOnly)
        assertEquals(AttemptStage.REQUESTED, entry.attempt!!.stage)
    }

    @Test
    fun `an attempt that never started shows one time, not a range of zero length`() {
        val catalog = SessionCatalog.of(
            emptyList(),
            zone,
            listOf(attempt("20261113-091500", "2026-11-13T09:15:00")),
        )
        assertEquals("13 Nov | 09:15", catalog.entries.single().label(zone))
    }

    @Test
    fun `attempts sort into the list by when START was pressed`() {
        val catalog = SessionCatalog.of(
            listOf(
                file("20261113-080000.tdblog", "2026-11-13T08:20:00"),
                file("20261113-100000.tdblog", "2026-11-13T10:20:00"),
            ),
            zone,
            listOf(attempt("20261113-091500", "2026-11-13T09:15:00")),
        )
        assertEquals(
            listOf("20261113-100000.tdblog", "20261113-091500.tdbattempt", "20261113-080000.tdblog"),
            catalog.entries.map { it.fileName },
        )
    }

    @Test
    fun `an attempt whose recording holds data is stale, never a second row`() {
        val catalog = SessionCatalog.of(
            listOf(file("20261113-091500.tdblog", "2026-11-13T09:35:00", sizeBytes = 2_000_000)),
            zone,
            listOf(attempt("20261113-091500", "2026-11-13T09:15:00", AttemptStage.CAPTURING)),
        )

        assertEquals(1, catalog.entries.size)
        assertNull(catalog.entries.single().attempt)
        assertEquals(listOf("20261113-091500.tdbattempt"), catalog.staleAttempts)
    }

    @Test
    fun `an empty log keeps its attempt, because the reason is the point`() {
        val catalog = SessionCatalog.of(
            listOf(file("20261113-091500.tdblog", "2026-11-13T09:16:00", sizeBytes = 0)),
            zone,
            listOf(
                attempt(
                    "20261113-091500", "2026-11-13T09:15:00",
                    AttemptStage.FAILED, AttemptFailure.WRITER_FAILED,
                ),
            ),
        )

        val entry = catalog.entries.single()
        assertEquals("20261113-091500.tdblog", entry.fileName)
        assertFalse(entry.isAttemptOnly)
        assertEquals(AttemptFailure.WRITER_FAILED, entry.attempt!!.failure)
        assertTrue(catalog.staleAttempts.isEmpty())
    }

    @Test
    fun `a marker file is never listed as rubbish`() {
        val catalog = SessionCatalog.of(
            listOf(SessionFile("20261113-091500.tdbattempt", at("2026-11-13T09:15:00"), 64)),
            zone,
            listOf(attempt("20261113-091500", "2026-11-13T09:15:00")),
        )
        assertTrue(catalog.unreadable.isEmpty())
        assertEquals(1, catalog.entries.size)
    }

    @Test
    fun `a marker with no body falls back to its own name for the time`() {
        val catalog = SessionCatalog.of(
            emptyList(),
            zone,
            listOf(CaptureAttempt("20261113-091500", startedAtMs = 0L, stage = AttemptStage.REQUESTED)),
        )
        assertEquals(at("2026-11-13T09:15:00"), catalog.entries.single().startedAtMs)
    }

    @Test
    fun `a real directory folds its markers in`(@TempDir dir: File) {
        File(dir, "20261113-080000.tdblog").apply {
            writeBytes(ByteArray(2048))
            setLastModified(at("2026-11-13T08:20:00"))
        }
        CaptureAttempts.begin(dir, "20261113-091500", at("2026-11-13T09:15:00"))

        val catalog = SessionCatalog.ofDirectory(dir, zone)

        assertEquals(
            listOf("20261113-091500.tdbattempt", "20261113-080000.tdblog"),
            catalog.entries.map { it.fileName },
        )
        assertTrue(catalog.unreadable.isEmpty())
    }

    @Test
    fun `a directory that does not exist is empty, not a crash`() {
        // The sessions directory is created on first capture, so a fresh install opens
        // this screen before anything has made it.
        val catalog = SessionCatalog.ofDirectory(File("/no/such/place"), zone)
        assertTrue(catalog.entries.isEmpty())
        assertTrue(catalog.unreadable.isEmpty())
    }
}
