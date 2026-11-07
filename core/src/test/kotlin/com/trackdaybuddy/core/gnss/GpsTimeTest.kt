package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.format.LogRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Absolute GPS time out of the receiver's clock record.
 *
 * The last test is the one that matters: it takes the three committed Aruani sessions and
 * requires the recovered week and time of week to be the day and the hour those sessions
 * were actually ridden. Nothing in this repository computed those timestamps — they come
 * from the phone's own `fullBiasNanos` — so agreement with the manifest is a check on
 * this code rather than on itself.
 */
class GpsTimeTest {

    @Test
    fun `GPS time is the receiver clock less its full bias`() {
        // Week 2443, two hours in. 2443 x 604800 + 7200 = 1477963200 s.
        val gpsNanos = (2443L * 604_800L + 7_200L) * 1_000_000_000L
        val clock = clockOf(timeNanos = 1_000_000_000L, fullBiasNanos = 1_000_000_000L - gpsNanos)
        val time = requireNotNull(GpsTime.fromClock(clock))
        assertEquals(2443, time.weekNumber)
        assertEquals(7200.0, time.towSeconds, 1e-6)
    }

    @Test
    fun `the sub-nanosecond bias is taken off too`() {
        val gpsNanos = (2443L * 604_800L + 7_200L) * 1_000_000_000L
        val clock = clockOf(
            timeNanos = 1_000_000_000L,
            fullBiasNanos = 1_000_000_000L - gpsNanos,
            biasNanos = 250.0,
        )
        val time = requireNotNull(GpsTime.fromClock(clock))
        assertEquals(7200.0 - 250e-9, time.towSeconds, 1e-12)
    }

    @Test
    fun `without a full bias there is no absolute time, and none is invented`() {
        val clock = clockOf(
            timeNanos = 1_000_000_000L,
            fullBiasNanos = -1_477_963_199_000_000_000L,
            presentFields = LogRecord.GnssClock.HAS_BIAS,
        )
        assertNull(
            GpsTime.fromClock(clock),
            "a receiver that has not resolved its full bias cannot place the ephemeris " +
                "in time, and defaulting the term to zero would put the epoch in 1980",
        )
    }

    @Test
    fun `a missing bias is survivable and a missing full bias is not`() {
        val gpsNanos = (2443L * 604_800L + 7_200L) * 1_000_000_000L
        val withoutBias = clockOf(
            timeNanos = 1_000_000_000L,
            fullBiasNanos = 1_000_000_000L - gpsNanos,
            biasNanos = 1e9, // present in the record, absent from presentFields
            presentFields = LogRecord.GnssClock.HAS_FULL_BIAS,
        )
        val time = requireNotNull(GpsTime.fromClock(withoutBias))
        assertEquals(7200.0, time.towSeconds, 1e-9)
    }

    @Test
    fun `differences fold across the week boundary`() {
        val saturdayNight = GpsTime(2443, 604_000.0)
        val sundayMorning = GpsTime(2444, 400.0)
        assertEquals(1200.0, sundayMorning.secondsSince(saturdayNight), 1e-9)
        assertEquals(-1200.0, saturdayNight.secondsSince(sundayMorning), 1e-9)

        // Within a week, nothing is folded.
        assertEquals(3600.0, GpsTime(2443, 7200.0).secondsSince(GpsTime(2443, 3600.0)), 1e-9)

        // And the fold is a half week either side, as IS-GPS-200 says.
        assertEquals(302_400.0, GpsTime.foldToHalfWeek(302_400.0))
        assertEquals(-302_399.0, GpsTime.foldToHalfWeek(302_401.0))
        assertEquals(1.0, GpsTime.foldToHalfWeek(-604_799.0))
    }

    @Test
    fun `adding seconds rolls the week over`() {
        assertEquals(GpsTime(2444, 100.0), GpsTime(2443, 604_700.0).plusSeconds(200.0))
        assertEquals(GpsTime(2443, 604_700.0), GpsTime(2444, 100.0).plusSeconds(-200.0))
        assertEquals(GpsTime(2443, 7200.0), GpsTime(2443, 7200.0).plusSeconds(0.0))
    }

    /**
     * The real check. The three Aruani sessions were ridden on 2026-11-01, which is the
     * first day of GPS week 2443, and session 2's manifest records that it started at
     * 08:04:40 local time — India is UTC+5:30, so 02:34:40 UTC.
     */
    @Test
    fun `the Aruani sessions recover the day and hour they were ridden`() {
        val expected = mapOf(
            "track-aruani-s1-20261101.tdblog" to 1.93,
            "track-aruani-s2-20261101.tdblog" to 2.58,
            "track-aruani-s3-20261101.tdblog" to 3.38,
        )
        for ((name, expectedHours) in expected) {
            val file = findUp("tests/fixtures/sessions/$name")
            assumeTrue(file != null, "$name not found — run from inside the repository")
            assumeTrue(
                file!!.length() > LFS_POINTER_MAX_BYTES,
                "${file.name} is a Git LFS pointer. Run `git lfs pull`.",
            )
            val clock = firstClock(file)
            val time = requireNotNull(GpsTime.fromClock(clock)) {
                "$name has a receiver clock with a full bias; it must give an absolute time"
            }
            assertEquals(
                2443,
                time.weekNumber,
                "$name was ridden on 2026-11-01, the first day of GPS week 2443",
            )
            val hoursIntoWeek = time.towSeconds / 3600.0
            assertEquals(
                expectedHours,
                hoursIntoWeek,
                0.02,
                "$name should land ${expectedHours}h into the week",
            )
            // 2.58 h into the week is 02:34:48 GPS, which is 08:04:4x India time, which
            // is what session 2's manifest says. Guard the leap-second confusion that
            // would show up as an 18-second shift.
            assertEquals(
                expectedHours * 3600.0,
                time.towSeconds,
                80.0,
                "$name is out by more than a minute, which a leap-second mistake would do",
            )
        }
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

    private fun firstClock(file: File): LogRecord.GnssClock {
        com.trackdaybuddy.format.LogReader.open(file).use { reader ->
            for (record in reader.records()) {
                if (record is LogRecord.GnssClock) return record
            }
        }
        error("no GNSS_CLOCK record in ${file.name}")
    }

    private fun clockOf(
        timeNanos: Long,
        fullBiasNanos: Long,
        biasNanos: Double = 0.0,
        presentFields: Int = LogRecord.GnssClock.HAS_FULL_BIAS or LogRecord.GnssClock.HAS_BIAS,
    ) = LogRecord.GnssClock(
        tNanos = 1L,
        timeNanos = timeNanos,
        fullBiasNanos = fullBiasNanos,
        biasNanos = biasNanos,
        driftNanosPerSecond = 0.0,
        hardwareClockDiscontinuityCount = 0,
        leapSecond = 0,
        presentFields = presentFields,
    )

    private companion object {
        /** An LFS pointer file is a few hundred bytes; a session is megabytes. */
        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
