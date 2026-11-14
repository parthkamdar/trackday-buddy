package com.trackdaybuddy.core.session

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File

/**
 * The marker that makes a recording the rider started survive the recording failing.
 *
 * Everything here is about the case that cost two sessions on 2026-11-13: START was
 * pressed and nothing — no file, no row, no error — existed afterwards.
 */
class CaptureAttemptTest {

    @TempDir
    lateinit var dir: File

    @Test
    fun `begin writes a marker that can be read back`() {
        val written = CaptureAttempts.begin(dir, "20261114-121500", 1_763_000_000_000L)
        assertNotNull(written)

        val read = CaptureAttempts.read(dir, "20261114-121500")
        assertEquals(written, read)
        assertEquals(AttemptStage.REQUESTED, read!!.stage)
        assertNull(read.failure)
    }

    @Test
    fun `update moves an attempt on and records the reason`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        CaptureAttempts.update(
            dir, "20261114-121500", AttemptStage.FAILED,
            AttemptFailure.NO_DEVICE_PROFILE, "profile json did not decode",
        )

        val read = CaptureAttempts.read(dir, "20261114-121500")!!
        assertEquals(AttemptStage.FAILED, read.stage)
        assertEquals(AttemptFailure.NO_DEVICE_PROFILE, read.failure)
        assertEquals("profile json did not decode", read.detail)
    }

    @Test
    fun `the first failure wins, because the rest are its consequences`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        CaptureAttempts.update(
            dir, "20261114-121500", AttemptStage.FAILED, AttemptFailure.WRITER_FAILED, "no space",
        )
        CaptureAttempts.update(
            dir, "20261114-121500", AttemptStage.FAILED, AttemptFailure.SENSORS_UNAVAILABLE, "gyro",
        )

        val read = CaptureAttempts.read(dir, "20261114-121500")!!
        assertEquals(AttemptFailure.WRITER_FAILED, read.failure)
        assertEquals("no space", read.detail)
    }

    @Test
    fun `update never resurrects a marker the rider deleted`() {
        assertNull(
            CaptureAttempts.update(dir, "20261114-121500", AttemptStage.FAILED, AttemptFailure.NOT_READY),
        )
        assertFalse(File(dir, "20261114-121500.tdbattempt").exists())
    }

    @Test
    fun `a half-written marker still reads as an attempt`() {
        // A process killed mid-write. The name is the stamp, so the row still has a time.
        File(dir, "20261114-121500.tdbattempt").writeText("id=20261114-121500\nstartedAt")

        val read = CaptureAttempts.read(dir, "20261114-121500")!!
        assertEquals("20261114-121500", read.id)
        assertEquals(AttemptStage.REQUESTED, read.stage)
        assertNull(read.failure)
    }

    @Test
    fun `a stage or a failure from a newer build does not throw`() {
        File(dir, "20261114-121500.tdbattempt")
            .writeText("startedAtMs=7\nstage=TELEPORTED\nfailure=COSMIC_RAYS\n")

        val read = CaptureAttempts.read(dir, "20261114-121500")!!
        assertEquals(7L, read.startedAtMs)
        assertEquals(AttemptStage.REQUESTED, read.stage)
        assertNull(read.failure)
    }

    @Test
    fun `a multi-line detail stays on one line`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        CaptureAttempts.update(
            dir, "20261114-121500", AttemptStage.FAILED, AttemptFailure.WRITER_FAILED,
            "IOException: frame too large\n\tat LogWriter.write",
        )

        val text = File(dir, "20261114-121500.tdbattempt").readText()
        assertEquals(
            1, text.lines().count { it.startsWith("detail=") },
        )
        assertTrue(
            CaptureAttempts.read(dir, "20261114-121500")!!.detail.contains("at LogWriter.write"),
        )
    }

    @Test
    fun `inDirectory reads every marker and ignores the logs beside them`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        CaptureAttempts.begin(dir, "20261114-131500", 2L)
        File(dir, "20261114-121500.tdblog").writeText("not really a log")

        assertEquals(
            listOf("20261114-121500", "20261114-131500"),
            CaptureAttempts.inDirectory(dir).map { it.id }.sorted(),
        )
    }

    @Test
    fun `a write leaves no part file behind`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        assertEquals(
            listOf("20261114-121500.tdbattempt"),
            dir.listFiles()!!.map { it.name }.sorted(),
        )
    }

    @Test
    fun `discard removes the marker`() {
        CaptureAttempts.begin(dir, "20261114-121500", 1L)
        assertTrue(CaptureAttempts.discard(dir, "20261114-121500"))
        assertNull(CaptureAttempts.read(dir, "20261114-121500"))
    }
}
