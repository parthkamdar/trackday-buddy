package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * A log written before format v3 must read back unchanged.
 *
 * This is not a formality. The four sessions this project has from a real motorcycle,
 * including the three from Aruani that every lap-detection change will now be judged
 * against, are **v2 files that will never be re-recorded**. A reader that needs a
 * provider byte they do not contain would not throw — it would read the next frame's
 * length prefix as a provider and produce plausible nonsense.
 *
 * So the test is run over the committed fixtures themselves rather than over anything
 * synthetic, because the question is whether *those* files still work.
 */
class OlderLogsStillReadTest {

    @Test
    fun `a v2 session reads, and its fixes are GPS_PROVIDER`() {
        val file = fixture("track-aruani-s1-20261101.tdblog")
            ?: fixture("road-bangalore-pocket-20261028.tdblog")
        assumeTrue(file != null, "no session fixture found — run from inside the repository")
        assumeTrue(
            file!!.length() > 200_000,
            "${file.name} is a Git LFS pointer. Run `git lfs pull` — see handbook/dev-setup.html.",
        )

        val reader = LogReader.open(file)
        val version = reader.formatVersion
        val session = reader.use { SessionIngest.ingest(it.records()) }

        assertEquals(2, version, "fixture is no longer the v2 file this test exists for")
        assertTrue(session.fixes.size > 500, "only ${session.fixes.size} fixes came back")
        assertTrue(
            session.fixes.all { it.provider == FixProvider.GNSS },
            "a v2 log has no provider byte, so every fix must read back as GNSS",
        )
        // The real check that nothing shifted: positions still land at Aruani or in
        // Bangalore rather than in the sea, which is where a misread byte would put them.
        assertTrue(
            session.fixes.all { it.geo.latDeg in 12.0..14.0 && it.geo.lonDeg in 77.0..78.5 },
            "positions moved — the frame is being decoded at the wrong offset",
        )
    }

    private fun fixture(name: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, "tests/fixtures/sessions/$name")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }
}
