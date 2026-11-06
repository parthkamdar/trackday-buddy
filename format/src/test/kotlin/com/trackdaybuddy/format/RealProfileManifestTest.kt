package com.trackdaybuddy.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

/**
 * The manifest of a real session, at the size a real device actually produces.
 *
 * Written after 2026-10-29, when a drive to the office recorded nothing.
 *
 * The Note 10's profile serialises to a manifest of 8191 bytes — one byte inside the
 * writer's 8 KiB frame limit, which nothing had ever noticed because nothing had ever
 * measured it. The mount note is the only part of a manifest a rider types, so the
 * margin was however many characters they felt like using. That day it was
 * "taking the car to office, keeping in my pocket", 26 bytes more than the session
 * before, [LogWriter.writeManifest] threw on the session's very first record, the
 * writer thread died, and the service went on holding a wake lock and a "Recording"
 * notification over a log that stayed 32 bytes long for sixty-eight minutes.
 *
 * The synthetic manifest in [ManifestTest] is about 1 KB and could never have caught
 * it. This one is the profile off the Note 10, committed as a fixture, because the
 * thing that broke was the size and nothing but a real size tests a size.
 */
class RealProfileManifestTest {

    private fun note10Profile(): DeviceProfile {
        val text = checkNotNull(
            javaClass.getResourceAsStream("/note10-device-profile.json"),
        ) { "fixture note10-device-profile.json is missing" }.use { it.readBytes().decodeToString() }
        return DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), text)
    }

    /** The session that was lost, reconstructed from the phone's own saved values. */
    private fun manifest(mountNote: String = LOST_SESSION_MOUNT_NOTE) = SessionManifest(
        sessionId = "20261029-162324",
        startedAtEpochMs = 1_793_000_000_000L,
        startedAtElapsedNanos = 123_456_789L,
        appVersion = "0.1.0-phase0+4236cb2",
        mountNote = mountNote,
        deviceProfile = note10Profile(),
    )

    @Test
    fun `the manifest that was lost is larger than eight kilobytes`() {
        val size = manifest().toJson().toByteArray(Charsets.UTF_8).size
        assertTrue(
            size > 8 * 1024,
            "this manifest is $size bytes; the test exists because it is over 8 KiB",
        )
    }

    @Test
    fun `how close the margin was`() {
        // Twenty-six characters of mount note decided whether a session recorded. Here
        // so that nobody reading the fix mistakes it for a large overrun: the writer's
        // limit sat one byte above a real manifest, and the only variable-length thing
        // in it was free text a rider types on the day.
        //
        // The number was 8191 — one byte under the old 8 KiB writer cap — until log v4
        // added the two navigation-message fields to GnssCapability and to the manifest
        // itself. The margin is a fact about 2026-10-29 and cannot be re-measured now
        // that the shape has changed, so what is pinned is the shape's size today and
        // the statement that it is still within a few hundred bytes of the cap that
        // killed that session. The cap itself is gone: the writer grows on demand and
        // the only limit is LogFormat.MAX_FRAME_BYTES.
        val short = manifest(mountNote = "breast pocket, left").toJson()
            .toByteArray(Charsets.UTF_8).size
        assertEquals(8363, short, "the manifest size today")
        assertTrue(
            short > 8 * 1024 - 512,
            "a real manifest still sits around the 8 KiB that the old writer cap " +
                "sat one byte above; it was 8191 bytes on 2026-10-29",
        )
    }

    @Test
    fun `a real device manifest survives a write and a read`() {
        val original = manifest()
        val bytes = ByteArrayOutputStream().also { out ->
            LogWriter.create(out).use { it.writeManifest(original.toJson()) }
        }.toByteArray()

        val records = LogReader.open(ByteArrayInputStream(bytes)).use { it.records().toList() }
        val manifestRecord = records.filterIsInstance<LogRecord.Manifest>().single()
        val roundTripped = SessionManifest.fromJson(manifestRecord.json)

        assertEquals(original.sessionId, roundTripped.sessionId)
        assertEquals(original.deviceProfile.sensors.size, roundTripped.deviceProfile.sensors.size)
        assertEquals(original.deviceProfile, roundTripped.deviceProfile)
    }

    @Test
    fun `the writer accepts every frame the reader accepts`() {
        // These two numbers disagreeing is what killed the session. The writer capped
        // its scratch buffer at 8 KiB while the reader accepted a megabyte, so the
        // format had two different definitions of a legal frame and only one of them
        // was written down.
        val justUnderTheReadersLimit = LogFormat.MAX_FRAME_BYTES - 64
        val payload = "x".repeat(justUnderTheReadersLimit)

        val bytes = ByteArrayOutputStream().also { out ->
            LogWriter.create(out).use { it.writeManifest("\"$payload\"") }
        }.toByteArray()

        val records = LogReader.open(ByteArrayInputStream(bytes)).use { it.records().toList() }
        assertEquals(1, records.filterIsInstance<LogRecord.Manifest>().size)
    }

    private companion object {
        /** What was typed into the mount field on 2026-10-29, read back off the phone. */
        const val LOST_SESSION_MOUNT_NOTE = "taking the car to office, keeping in my pocket"
    }
}
