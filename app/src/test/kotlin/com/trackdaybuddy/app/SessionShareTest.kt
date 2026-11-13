package com.trackdaybuddy.app

import com.trackdaybuddy.app.ui.ShareName
import org.junit.jupiter.api.Assertions.assertArrayEquals
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.util.zip.ZipFile

/**
 * The parts of sending that need no phone: what a real log is called once it leaves,
 * and that a bundle holds exactly the bytes that went in. The share sheet, the content
 * URI and the read grant do need a phone, and are not tested here.
 */
class SessionShareTest {

    private fun fixture(name: String): File? {
        var dir: File? = File("").absoluteFile
        while (dir != null) {
            val f = File(dir, "tests/fixtures/sessions/$name")
            if (f.isFile) return f
            dir = dir.parentFile
        }
        return null
    }

    @Test
    fun `a real Note 10 log is named from its own manifest`() {
        val log = fixture("track-aruani-s1-20261107.tdblog")
        // An LFS pointer is ~130 bytes; the real file is 19 MB. Skip, loudly, without it.
        assumeTrue(log != null && log.length() > 1_000_000, "needs `git lfs pull`")
        val d = SessionShare.describe(log!!, phoneId = "k7q2")
        val fields = d.sharedName.removeSuffix(ShareName.LOG_EXTENSION).split('_')
        assertEquals(5, fields.size, d.sharedName)
        assertEquals("samsung", d.manufacturer)
        assertEquals("samsung-SM-N970F", fields[2], d.sharedName)
        assertEquals("k7q2", fields[3])
        assertFalse(fields[4] == ShareName.UNKNOWN_BUILD, "the build stamp came from the manifest")
        assertTrue(ShareName.isShareable(d.sharedName))
    }

    @Test
    fun `a file that is not a log still gets a name, saying what is unknown`(@TempDir dir: File) {
        val junk = File(dir, "20261108-112319.tdblog").apply { writeBytes(ByteArray(64) { 7 }) }
        val d = SessionShare.describe(junk, phoneId = "k7q2")
        assertEquals("tdb_20261108-112319_unknown-device_k7q2_unknown-build.tdblog", d.sharedName)
    }

    @Test
    fun `a bundle holds exactly the bytes and names that went in`(@TempDir dir: File) {
        val a = File(dir, "a.tdblog").apply { writeBytes(ByteArray(300_000) { (it % 251).toByte() }) }
        val b = File(dir, "b.tdblog").apply { writeBytes(ByteArray(10) { 1 }) }
        val out = File(dir, "tdb_x_2-sessions.zip")
        SessionShare.writeBundle(listOf(a to "tdb_a.tdblog", b to "tdb_b.tdblog"), out)

        assertFalse(File(dir, out.name + ".part").exists(), "no half-written file left behind")
        ZipFile(out).use { zip ->
            assertEquals(listOf("tdb_a.tdblog", "tdb_b.tdblog"), zip.entries().toList().map { it.name })
            assertArrayEquals(a.readBytes(), zip.getInputStream(zip.getEntry("tdb_a.tdblog")).readBytes())
            assertArrayEquals(b.readBytes(), zip.getInputStream(zip.getEntry("tdb_b.tdblog")).readBytes())
        }
    }
}
