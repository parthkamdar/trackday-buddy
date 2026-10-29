package com.trackdaybuddy.core.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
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

    @Test
    fun `a directory that does not exist is empty, not a crash`() {
        // The sessions directory is created on first capture, so a fresh install opens
        // this screen before anything has made it.
        val catalog = SessionCatalog.ofDirectory(File("/no/such/place"), zone)
        assertTrue(catalog.entries.isEmpty())
        assertTrue(catalog.unreadable.isEmpty())
    }
}
