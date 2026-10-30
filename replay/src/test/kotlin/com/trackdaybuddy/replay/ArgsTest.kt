package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Argument parsing, which this CLI got wrong in a way that destroyed data.
 *
 * `args.firstOrNull { !it.startsWith("--") }` reads an option's value as a positional
 * argument whenever an option comes first. `tdb synth --track X out.tdblog` therefore
 * wrote a session log over `X`, a committed track definition. The first test here is
 * that exact command line.
 */
class ArgsTest {

    private val valued = setOf("--track", "--laps", "--out", "-o")

    @Test
    fun `an option's value is not mistaken for the positional argument`() {
        // The command that overwrote tracks/aruani-grid.tdbtrack.
        val args = Args.parse(
            listOf("--track", "tracks/aruani-grid.tdbtrack", "--laps", "7", "out.tdblog"),
            valued,
        )

        assertEquals("out.tdblog", args.first())
        assertEquals("tracks/aruani-grid.tdbtrack", args.value("--track"))
        assertEquals(7, args.int("--laps"))
    }

    @Test
    fun `a positional argument before the options still works`() {
        val args = Args.parse(listOf("session.tdblog", "--track", "t.tdbtrack"), valued)

        assertEquals("session.tdblog", args.first())
        assertEquals("t.tdbtrack", args.value("--track"))
    }

    @Test
    fun `a boolean flag does not swallow the next argument`() {
        val args = Args.parse(listOf("--gnss-gap", "out.tdblog"), valued)

        assertTrue(args.has("--gnss-gap"))
        assertEquals("out.tdblog", args.first())
    }

    @Test
    fun `an option given no value is present but empty`() {
        // "asked for and left blank" and "not asked for" need different answers: the
        // first is a usage error worth reporting, the second is a default.
        val args = Args.parse(listOf("--track"), valued)

        assertTrue(args.has("--track"))
        assertNull(args.value("--track"))
    }

    @Test
    fun `an option followed by another option has no value`() {
        // `--track --laps 7` is a missing track, not a track named "--laps".
        val args = Args.parse(listOf("--track", "--laps", "7", "out.tdblog"), valued)

        assertNull(args.value("--track"))
        assertEquals(7, args.int("--laps"))
        assertEquals("out.tdblog", args.first())
    }

    @Test
    fun `short options work too`() {
        val args = Args.parse(listOf("session.tdblog", "-o", "out.csv"), valued)
        assertEquals("out.csv", args.value("-o"))
        assertEquals("session.tdblog", args.first())
    }

    @Test
    fun `a negative number is not read as an option`() {
        // `--noise -1` would otherwise leave noise unset and silently use the default.
        val args = Args.parse(listOf("--offset", "-1.5", "out"), setOf("--offset"))
        assertEquals("out", args.first())
        // -1.5 starts with '-', so it is NOT taken as the value. The option is present
        // and empty, which the caller reports rather than defaulting through.
        assertNull(args.value("--offset"))
        assertTrue(args.has("--offset"))
    }

    @Test
    fun `several positional arguments keep their order`() {
        val args = Args.parse(listOf("a", "--track", "t", "b", "c"), valued)
        assertEquals(listOf("a", "b", "c"), args.positional)
    }

    @Test
    fun `an absent option is absent`() {
        val args = Args.parse(listOf("session.tdblog"), valued)

        assertFalse(args.has("--track"))
        assertNull(args.value("--track"))
        assertNull(args.int("--laps"))
    }

    @Test
    fun `a bare dash is a positional argument, since it means stdin`() {
        assertEquals("-", Args.parse(listOf("-"), valued).first())
    }

    @Test
    fun `nothing at all parses to nothing`() {
        val args = Args.parse(emptyList(), valued)
        assertNull(args.first())
        assertTrue(args.positional.isEmpty())
    }
}

/**
 * The second line of defence under `tdb synth`.
 *
 * The argument parser is the fix for the command that overwrote a track file. This is
 * what catches the next way of getting a wrong path into the same place, because what
 * synth does to a path is truncate it and start writing.
 */
class RefuseToClobberTest {

    @Test
    fun `an existing file that is not a session log is refused`() {
        val track = java.io.File.createTempFile("aruani", ".tdbtrack").apply { deleteOnExit() }
        val reason = refuseToClobber(track)

        assertTrue(reason != null, "a .tdbtrack was accepted as a synth target")
        assertTrue(reason!!.contains("tdbtrack"), reason)
        assertTrue(reason.contains(track.path), reason)
    }

    @Test
    fun `an existing session log may be overwritten`() {
        // Regenerating a fixture is the ordinary case and must stay frictionless.
        val log = java.io.File.createTempFile("session", ".tdblog").apply { deleteOnExit() }
        assertNull(refuseToClobber(log))
    }

    @Test
    fun `a path that does not exist yet is fine`() {
        assertNull(refuseToClobber(java.io.File("/tmp/does-not-exist-${System.nanoTime()}.tdblog")))
    }

    @Test
    fun `the extension check is not case sensitive`() {
        val log = java.io.File.createTempFile("session", ".TDBLOG").apply { deleteOnExit() }
        assertNull(refuseToClobber(log))
    }
}
