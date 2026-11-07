package com.trackdaybuddy.replay

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.PI

/**
 * The RINEX navigation reader, against the committed broadcast file for the Aruani day.
 *
 * The important test is the second one. The same element set — GPS 5, issue of data 68,
 * reference epoch 7200 s of GPS week 2443 — is hard-coded as *broadcast integers* in
 * `:core`'s `RealBroadcastElements`, transcribed by hand from this file's decoded values
 * and the IS-GPS-200 scale factors. Reading it back through this parser and requiring
 * the two to agree closes that loop: if a scale factor was transcribed wrongly, or if
 * this parser applies one it should not, the two disagree.
 */
class RinexNavTest {

    private val fixture: File? by lazy {
        findUp("tests/fixtures/ephemeris/BRDC00IGS_R_20263050000_01D_MN.rnx.gz")
    }

    @Test
    fun `reads the whole day for every GPS satellite`() {
        val file = available() ?: return
        val result = RinexNav.read(file)

        assertTrue(
            result.ephemerides.size > 300,
            "a day of broadcast nav should hold hundreds of GPS sets, got ${result.ephemerides.size}",
        )
        assertEquals(0, result.malformedRecords, "no GPS record should fail to parse")
        assertTrue(
            result.nonGpsRecords > 1000,
            "a mixed file is mostly other constellations, got ${result.nonGpsRecords}",
        )
        assertTrue(result.programLine.contains("IGS"), result.programLine)

        // 2026-11-01 is itself the first day of GPS week 2443, so the file straddles a
        // week boundary: a handful of sets uploaded just before midnight carry 2442.
        // That is the data, not a parse error, and it is exactly the case
        // GpsTime.secondsSince has to fold.
        val weeks = result.ephemerides.groupingBy { it.weekNumber }.eachCount()
        assertEquals(
            setOf(2442, 2443),
            weeks.keys,
            "the file is day 305 of 2026, which is the first day of GPS week 2443",
        )
        assertTrue(
            weeks.getValue(2443) > 20 * weeks.getValue(2442),
            "almost all of it is the new week: $weeks",
        )

        // And every satellite number must be a GPS one.
        assertTrue(result.ephemerides.all { it.svid in 1..32 })
        assertTrue(
            result.ephemerides.map { it.svid }.toSet().size >= 28,
            "the constellation should be nearly complete",
        )
    }

    @Test
    fun `the decoded elements agree with the integers transcribed into core's tests`() {
        val file = available() ?: return
        val result = RinexNav.read(file)
        val set = requireNotNull(
            result.ephemerides.firstOrNull { it.svid == 5 && it.toeSeconds == 7200.0 },
        ) { "GPS 5 with toe 7200 s should be in this file" }

        assertEquals(68, set.iode)
        assertEquals(68, set.iodc)
        assertEquals(2443, set.weekNumber)
        assertEquals(7200.0, set.tocSeconds, 1e-6, "toc from the epoch line's calendar date")
        assertEquals(0, set.healthBits)

        // The same values, from the integers in core's RealBroadcastElements. A RINEX
        // file holds radians and metres, so the scale factors go on here and nowhere
        // else; applying them twice would miss by factors of two.
        val semi = PI
        assertEquals(
            (2_701_964_712.0 * Math.pow(2.0, -19.0)).let { it * it },
            set.semiMajorAxisM,
            1.0,
        )
        assertEquals(44_608_714.0 * Math.pow(2.0, -33.0), set.eccentricity, 1e-12)
        assertEquals(1_994_920_036.0 * Math.pow(2.0, -31.0) * semi, set.meanAnomalyRad, 1e-9)
        assertEquals(
            11_415.0 * Math.pow(2.0, -43.0) * semi,
            set.meanMotionDifferenceRadPerS,
            1e-18,
        )
        assertEquals(-216_291_573.0 * Math.pow(2.0, -31.0) * semi, set.rightAscensionRad, 1e-9)
        assertEquals(671_655_835.0 * Math.pow(2.0, -31.0) * semi, set.inclinationRad, 1e-9)
        assertEquals(1_034_266_461.0 * Math.pow(2.0, -31.0) * semi, set.argumentOfPerigeeRad, 1e-9)
        assertEquals(-22_390.0 * Math.pow(2.0, -43.0) * semi, set.rightAscensionRateRadPerS, 1e-18)
        assertEquals(-172.0 * Math.pow(2.0, -43.0) * semi, set.inclinationRateRadPerS, 1e-18)
        assertEquals(-109.0 * Math.pow(2.0, -5.0), set.sinRadiusCorrectionM, 1e-9)
        assertEquals(10_454.0 * Math.pow(2.0, -5.0), set.cosRadiusCorrectionM, 1e-9)
        assertEquals(-58.0 * Math.pow(2.0, -29.0), set.cosLatitudeCorrectionRad, 1e-15)
        assertEquals(1_783.0 * Math.pow(2.0, -29.0), set.sinLatitudeCorrectionRad, 1e-15)
        assertEquals(58.0 * Math.pow(2.0, -29.0), set.cosInclinationCorrectionRad, 1e-15)
        assertEquals(-4.0 * Math.pow(2.0, -29.0), set.sinInclinationCorrectionRad, 1e-15)
        assertEquals(-510_423.0 * Math.pow(2.0, -31.0), set.clockBiasSeconds, 1e-15)
        assertEquals(-22.0 * Math.pow(2.0, -31.0), set.groupDelaySeconds, 1e-18)
    }

    @Test
    fun `one satellite's uploads cover the day, near-duplicates included`() {
        val file = available() ?: return
        val sets = RinexNav.read(file).ephemerides
            .filter { it.svid == 5 && it.weekNumber == 2443 }
            .sortedBy { it.toeSeconds }
        assertTrue(sets.size >= 12, "a day should hold about twelve uploads, got ${sets.size}")
        assertEquals(0.0, sets.first().toeSeconds, 1.0, "the day starts at the week boundary")
        assertTrue(
            sets.last().toeSeconds >= 79_200.0,
            "the last upload should be late in the day, was ${sets.last().toeSeconds}",
        )

        // Real broadcast data holds near-duplicate uploads: this file has GPS 5 at
        // 07:59:44 and again at 08:00:00, sixteen seconds apart. Asserted rather than
        // tolerated, because it is the case GpsEphemerisStore has to handle — two
        // element sets both current, both healthy, and it must pick one.
        val gaps = (1 until sets.size).map { sets[it].toeSeconds - sets[it - 1].toeSeconds }
        assertTrue(
            gaps.any { it < 60.0 },
            "expected at least one near-duplicate upload; gaps were $gaps",
        )
        // Every gap is either a near-duplicate or roughly the nominal two hours.
        for (gap in gaps) {
            assertTrue(
                gap < 60.0 || kotlin.math.abs(gap - 7200.0) < 600.0,
                "gap of $gap s is neither a duplicate nor a two-hour upload",
            )
        }
        // The issue of data advances with every upload, which is what ties the three
        // subframes of a set together.
        assertEquals(
            sets.size,
            sets.map { it.iode }.toSet().size,
            "every upload should carry its own issue of data",
        )
    }

    @Test
    fun `a file with no records parses to nothing rather than throwing`() {
        val empty = java.io.BufferedReader(
            java.io.StringReader(
                """     3.04           N: GNSS NAV DATA    M: MIXED            RINEX VERSION / TYPE
test                IGS                 20261103 113506 GMT PGM / RUN BY / DATE
                                                            END OF HEADER
""",
            ),
        )
        val result = RinexNav.parse(empty)
        assertEquals(0, result.ephemerides.size)
        assertEquals(0, result.malformedRecords)
    }

    private fun available(): File? {
        val file = fixture
        assumeTrue(file != null, "ephemeris fixture not found — run from inside the repository")
        assumeTrue(
            file!!.length() > 1024L,
            "${file.name} is a Git LFS pointer. Run `git lfs pull`.",
        )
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
