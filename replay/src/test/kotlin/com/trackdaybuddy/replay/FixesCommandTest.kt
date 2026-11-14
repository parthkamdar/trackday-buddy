package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

/**
 * What `tdb fixes` does at the command line.
 *
 * The one that matters is the provider filter. Until 2026-11-14 `--provider` was
 * accepted and silently ignored, and no column said which stream a row came from — so
 * a dump taken to measure one receiver was really measuring three interleaved streams
 * with different latencies, and nothing about the output said so. That is the shape of
 * mistake this project exists to refuse, and it cost a measurement before it was found.
 */
class FixesCommandTest {

    private fun capture(block: () -> Int): Pair<Int, String> {
        val buffer = ByteArrayOutputStream()
        val original = System.out
        System.setOut(PrintStream(buffer, true, Charsets.UTF_8.name()))
        try {
            val code = block()
            return code to buffer.toString(Charsets.UTF_8.name())
        } finally {
            System.setOut(original)
        }
    }

    private fun committedSession(): File? =
        File("../tests/fixtures/sessions").listFiles()
            ?.firstOrNull { it.name.endsWith(".tdblog") && it.length() > 1_000 }

    @Test
    fun `a missing path fails rather than dumping nothing`() {
        assertEquals(2, Fixes.run(emptyList()))
    }

    @Test
    fun `a file that is not there fails`() {
        assertEquals(2, Fixes.run(listOf("/no/such/session.tdblog")))
    }

    @Test
    fun `an unknown provider fails instead of being ignored`() {
        // The whole defect in one line: this used to return 0 and dump every stream.
        assertEquals(2, Fixes.run(listOf("session.tdblog", "--provider", "galileo")))
    }

    @Test
    fun `every row says which provider it came from`() {
        val session = committedSession() ?: return
        val (code, out) = capture { Fixes.run(listOf(session.path)) }
        assertEquals(0, code)
        val lines = out.trim().lines()
        assertTrue(lines.first().startsWith("tSeconds,provider,"), "header: ${lines.first()}")
        val providers = lines.drop(1).map { it.split(',')[1] }.toSet()
        assertTrue(providers.isNotEmpty(), "no rows in ${session.name}")
        assertTrue(
            providers.all { it.isNotBlank() },
            "a row carried no provider in ${session.name}: $providers",
        )
    }

    @Test
    fun `the provider filter keeps one stream and only that one`() {
        val session = committedSession() ?: return
        val (allCode, all) = capture { Fixes.run(listOf(session.path)) }
        val (oneCode, one) = capture { Fixes.run(listOf(session.path, "--provider", "gps")) }
        assertEquals(0, allCode)
        assertEquals(0, oneCode)
        val kept = one.trim().lines().drop(1)
        assertTrue(
            kept.all { it.split(',')[1] == ProviderLabel.of(com.trackdaybuddy.format.FixProvider.GNSS) },
            "a filtered dump of ${session.name} let another provider through",
        )
        // A filter that keeps everything would pass the check above and still be broken,
        // so the count has to actually drop on a log that carries more than one stream.
        val total = all.trim().lines().drop(1)
        val streams = total.map { it.split(',')[1] }.toSet()
        if (streams.size > 1) {
            assertTrue(
                kept.size < total.size,
                "${session.name} holds $streams but the filter kept every row",
            )
        }
    }
}
