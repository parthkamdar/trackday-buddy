package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * The four "Doppler distances" of one ride, reproduced from one function.
 *
 * `tdb map` printed 6.75 km for `road-bangalore-pocket-r3-20261106` where `tdb ride`
 * printed 6.684 km. Both were Doppler integrals of the same GNSS stream; they differed
 * in two choices, the population and the standstill gate, made silently in two code
 * paths. [PathLength.dopplerDistance] makes both choices parameters. This pins that each
 * of the four combinations comes out of it, so the difference between any two printed
 * figures can be named rather than argued about. None of these is a validated distance.
 */
class DopplerDistanceFixtureTest {

    @Test
    fun `every population and gate on the r3 ride comes out of the one function`() {
        val file = fixture("road-bangalore-pocket-r3-20261106.tdblog") ?: return
        val session = LogReader.open(file).use { SessionIngest.ingest(it.records(), FixProvider.GNSS) }

        // Every GNSS fix record. Ingest drops none of this stream for order (see
        // FixOrderingFixtureTest), so Session.fixes is every record the log holds.
        val all = session.fixes
        val usable = session.usableFixes
        assertEquals(1444, all.size)
        assertEquals(1439, usable.size)

        fun km(fixes: List<FixSample>, gate: Double) = PathLength.dopplerDistance(fixes, gate).distanceM / 1000.0

        assertEquals(6.749, km(all, 0.0), 0.0005, "what tdb map printed")
        assertEquals(6.705, km(all, PathLength.STANDSTILL_SPEED_MPS), 0.0005)
        assertEquals(6.728, km(usable, 0.0), 0.0005)
        assertEquals(6.684, km(usable, PathLength.STANDSTILL_SPEED_MPS), 0.0005, "what tdb ride prints")
    }

    private fun fixture(name: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, "tests/fixtures/sessions/$name")
            if (candidate.isFile) {
                assumeTrue(candidate.length() > 1024L, "$name is an LFS pointer — run `git lfs pull`")
                return candidate
            }
            dir = dir.parentFile
        }
        assumeTrue(false, "$name not found — run from inside the repository")
        return null
    }
}
