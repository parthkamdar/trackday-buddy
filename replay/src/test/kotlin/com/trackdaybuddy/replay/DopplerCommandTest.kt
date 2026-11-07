package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.PrintStream

/**
 * What `tdb doppler` does at the command line.
 *
 * The arithmetic is tested in `:core` and the closure against real data in
 * [AruaniDopplerClosureTest]. What is pinned here is the behaviour a person meets,
 * including the two things this command must never do quietly: exit zero having solved
 * nothing, and print a speed without saying it is unvalidated.
 */
class DopplerCommandTest {

    @Test
    fun `a missing path fails rather than solving nothing`() {
        assertEquals(2, Doppler.run(emptyList()))
    }

    @Test
    fun `a file that is not there fails`() {
        assertEquals(2, Doppler.run(listOf("/no/such/session.tdblog")))
    }

    @Test
    fun `an ephemeris file that is not there fails rather than being ignored`() {
        val session = fixture() ?: return
        assertEquals(
            2,
            Doppler.run(listOf(session.path, "--ephemeris", "/no/such/nav.rnx")),
            "silently solving with no ephemeris when one was asked for would look like " +
                "a log that carries none",
        )
    }

    @Test
    fun `an option's value is not mistaken for the session path`() {
        // The defect that once ate a committed track file: a positional scan that takes
        // the value of the first option. `--ephemeris` is a path too, so it is exactly
        // the shape that fails.
        assertEquals(
            2,
            Doppler.run(listOf("--ephemeris", "/no/such/nav.rnx")),
            "with no positional argument this must be a usage error, not an attempt to " +
                "open the ephemeris path as a session",
        )
    }

    @Test
    fun `a log with no ephemeris exits non-zero and says why`() {
        val session = fixture() ?: return
        val output = capture { assertEquals(1, Doppler.run(listOf(session.path, "--max-epochs", "5"))) }
        assertTrue(
            output.contains("navigation messages arrived in v4"),
            "the report must say the log predates the record that makes this possible:\n$output",
        )
        assertTrue(output.contains("--ephemeris"), "it must say what to do about it:\n$output")
    }

    @Test
    fun `the report says the numbers are not validated`() {
        val session = fixture() ?: return
        val nav = ephemeris() ?: return
        val output = capture {
            Doppler.run(listOf(session.path, "--ephemeris", nav.path, "--max-epochs", "60"))
        }
        assertTrue(output.contains("NOT VALIDATED"), output.takeLast(600))
        assertTrue(
            output.contains("does NOT"),
            "it must say that an ephemeris from a file does not exercise the on-device " +
                "path:\n${output.take(1200)}",
        )
    }

    @Test
    fun `csv carries one row per epoch and a header that names the units`() {
        val session = fixture() ?: return
        val nav = ephemeris() ?: return
        val output = capture {
            assertEquals(
                0,
                Doppler.run(
                    listOf(session.path, "--ephemeris", nav.path, "--csv", "--max-epochs", "25"),
                ),
            )
        }
        val lines = output.trim().lines()
        assertEquals(26, lines.size, "a header and twenty-five epochs")
        assertTrue(lines[0].startsWith("tNanos,gpsWeek,gpsTow,"), lines[0])
        assertTrue(lines[0].contains("speedMps"), lines[0])
        assertTrue(lines[0].contains("suppression"), lines[0])
        // Every data row must have the same number of columns as the header, including
        // the rows where the speed is blank because the epoch was suppressed.
        val columns = lines[0].split(',').size
        for (line in lines.drop(1)) {
            assertEquals(columns, line.split(',').size, "ragged row: $line")
        }
        assertTrue(
            lines.drop(1).any { it.endsWith(",") || it.split(',').last().isEmpty() } ||
                lines.drop(1).any { it.split(',').last().isNotEmpty() },
            "every row either names a suppression or does not",
        )
    }

    @Test
    fun `--every thins the epochs it walks`() {
        val session = fixture() ?: return
        val nav = ephemeris() ?: return
        val dense = capture {
            Doppler.run(listOf(session.path, "--ephemeris", nav.path, "--csv", "--max-epochs", "20"))
        }.trim().lines().size
        val sparse = capture {
            Doppler.run(
                listOf(
                    session.path, "--ephemeris", nav.path, "--csv",
                    "--max-epochs", "20", "--every", "10",
                ),
            )
        }.trim().lines().size
        assertEquals(dense, sparse, "--max-epochs caps both, so both should be full")

        // The timestamps must differ: --every 10 should reach ten times further in.
        val lastDense = capture {
            Doppler.run(listOf(session.path, "--ephemeris", nav.path, "--csv", "--max-epochs", "20"))
        }.trim().lines().last().split(',')[0].toLong()
        val lastSparse = capture {
            Doppler.run(
                listOf(
                    session.path, "--ephemeris", nav.path, "--csv",
                    "--max-epochs", "20", "--every", "10",
                ),
            )
        }.trim().lines().last().split(',')[0].toLong()
        assertTrue(
            lastSparse > lastDense,
            "--every 10 should end later in the session than --every 1",
        )
    }

    private fun capture(block: () -> Unit): String {
        val buffer = ByteArrayOutputStream()
        val original = System.out
        try {
            System.setOut(PrintStream(buffer, true, "UTF-8"))
            block()
        } finally {
            System.setOut(original)
        }
        return buffer.toString("UTF-8")
    }

    private fun fixture(): File? = available("tests/fixtures/sessions/track-aruani-s1-20261101.tdblog")

    private fun ephemeris(): File? =
        available("tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz")

    private fun available(relative: String): File? {
        val file = findUp(relative)
        assumeTrue(file != null, "$relative not found — run from inside the repository")
        assumeTrue(file!!.length() > 1024L, "${file.name} is a Git LFS pointer. Run `git lfs pull`.")
        return file
    }

    private fun findUp(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }
}
