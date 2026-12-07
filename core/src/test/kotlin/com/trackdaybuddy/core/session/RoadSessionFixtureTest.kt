package com.trackdaybuddy.core.session

import com.trackdaybuddy.format.LogReader
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File

/**
 * Pins the summariser against a real recorded ride.
 *
 * Every other test here is built from synthetic records, which proves the plumbing and
 * nothing else: synthetic data cannot surprise us, because we wrote it. This one reads
 * 1.5 million records captured on a motorcycle and asserts exactly what came back, so a
 * change that quietly alters ingest — a timestamp base, a rate estimator, a record
 * decoder — fails here rather than six phases later.
 *
 * The numbers below are not targets. They are what the phone recorded on 2026-10-28,
 * and if the code starts disagreeing with them, the code changed.
 */
class RoadSessionFixtureTest {

    private val fixture: File? by lazy { findFixture("road-bangalore-thighbag-20261028.tdblog") }

    @Test
    fun `summarises the 21-minute thigh-bag road session exactly as recorded`() {
        val file = available() ?: return

        val summary = LogReader.open(file).use { reader ->
            val s = SessionSummarizer()
            reader.records().forEach(s::accept)
            s.summarize(reader.truncated)
        }

        // Integrity first: everything below is meaningless if the log is not intact.
        assertTrue(summary.integrity.isClean, "fixture must be a clean session")
        assertEquals(1_505_086L, summary.integrity.totalRecords, "record count")
        assertEquals(0L, summary.integrity.outOfOrderTimestamps, "out-of-order timestamps")
        assertEquals(1300.8, summary.durationSeconds, 0.1, "duration")

        fun channel(name: String) = summary.channels.single { it.channel == name }

        // The rates that the HIGH_SAMPLING_RATE_SENSORS fix bought us. If the IMU ever
        // reads 200 Hz again, that permission has been lost and the profile is lying.
        assertEquals(500.0, channel("accel").medianRateHz, 1.0, "accel rate")
        assertEquals(500.0, channel("gyro").medianRateHz, 1.0, "gyro rate")
        assertEquals(100.0, channel("mag").medianRateHz, 1.0, "mag rate")
        assertEquals(10.0, channel("baro").medianRateHz, 0.5, "baro rate")
        assertEquals(650_198L, channel("accel").count, "accel sample count")
        assertEquals(650_404L, channel("gyro").count, "gyro sample count")

        // GNSS: the write path that had never once run before this session.
        val gnss = summary.gnss
        assertEquals(1294L, gnss.fixCount, "GNSS fixes")
        assertEquals(59_985L, gnss.measurementCount, "raw GNSS measurements")
        assertEquals(1300L, channel("gnss_meas").epochCount, "measurement epochs")
        assertEquals(1.0, gnss.medianFixRateHz, 0.05, "fix rate")
        assertEquals(1.0, gnss.medianMeasurementRateHz, 0.05, "measurement rate")
        assertTrue(gnss.dualFrequency, "L1+L5 must be seen")
        assertTrue(gnss.accumulatedDeltaRangeSeen, "carrier phase must be valid — TDCP depends on it")
        assertEquals(36, gnss.maxSatellitesUsed, "max satellites used")

        // The phone never throttled across 21.7 minutes. If this starts failing, the
        // thermal story changed and the rates above are no longer what the hardware can do.
        assertEquals(mapOf(0 to 131L), summary.thermalStatusCounts, "thermal status histogram")
    }

    @Test
    fun `the pocket session is intact too`() {
        val file = available(findFixture("road-bangalore-pocket-20261028.tdblog")) ?: return

        val summary = LogReader.open(file).use { reader ->
            val s = SessionSummarizer()
            reader.records().forEach(s::accept)
            s.summarize(reader.truncated)
        }

        assertTrue(summary.integrity.isClean, "fixture must be a clean session")
        assertEquals(357_696L, summary.integrity.totalRecords, "record count")
        assertEquals(305L, summary.gnss.fixCount, "GNSS fixes")
    }

    /**
     * Returns the fixture, or null after declaring the test skipped.
     *
     * A missing fixture is almost always Git LFS not being installed, in which case the
     * file is present but holds a ~130-byte pointer. Failing on that would send someone
     * hunting a decoder bug that is really a setup step, so say which it is.
     */
    private fun available(file: File? = fixture): File? {
        assumeTrue(file != null, "fixture not found — run from inside the repository")
        val f = file!!
        assumeTrue(
            f.length() > LFS_POINTER_MAX_BYTES,
            "${f.name} is a Git LFS pointer, not a session. Install git-lfs and run " +
                "`git lfs pull` — see handbook/dev-setup.html.",
        )
        return f
    }

    private fun findFixture(name: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, "tests/fixtures/sessions/$name")
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        /** An LFS pointer file is a few lines of text; a real session is megabytes. */
        const val LFS_POINTER_MAX_BYTES = 1024L
    }
}
