package com.trackdaybuddy.core.export

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.core.lap.Lap
import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.lap.LapValidity
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.IngestReport
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackGeometry
import com.trackdaybuddy.format.DeviceIdentity
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.GnssCapability
import com.trackdaybuddy.format.SessionManifest
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Stage 13: flattening a session into exportable rows.
 *
 * Two decisions are pinned here, and both are about honesty rather than arithmetic.
 *
 * **Rejected fixes do not go in.** Ingest already decided a 96 m fix is not a position.
 * Exporting it anyway hands another tool a spike we do not believe, and that tool has
 * no way to know. How many were dropped goes in the notes, so the omission is visible
 * rather than silent.
 *
 * **Absent is not zero.** Without a track frame there is no `s`, and the field is null.
 * A zero would read as the start/finish line.
 */
class ExportBuilderTest {

    @Test
    fun `only usable fixes are exported, and the rest are accounted for`() {
        val export = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", "Test Oval")

        assertEquals(4, export.rows.size, "a rejected fix reached the export")
        assertTrue(
            export.notes.any { it.contains("1") && it.lowercase().contains("reject") },
            "the dropped fix is not mentioned: ${export.notes}",
        )
    }

    @Test
    fun `rows come out in time order`() {
        val rows = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows
        assertEquals(rows.map { it.tNanos }.sorted(), rows.map { it.tNanos })
    }

    @Test
    fun `wall clock time comes from the manifest's two-clock link`() {
        // startedAtEpochMs 1_700_000_000_000 is the wall clock at startedAtElapsedNanos
        // 1_000_000_000. The first usable fix is at 2_000_000_000, one second later.
        val first = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows.first()
        assertEquals(1_700_000_001_000L, first.utcMillis)
    }

    @Test
    fun `a session with no manifest still exports, with the capture clock as the base`() {
        // A truncated log has no manifest. Refusing to export it would be worse than
        // exporting it with a stated caveat.
        val export = ExportBuilder.build(
            session(manifest = null), laps(), frame(), "road.tdblog", null,
        )

        assertEquals(4, export.rows.size)
        assertTrue(
            export.notes.any { it.lowercase().contains("clock") || it.lowercase().contains("manifest") },
            "no caveat about the missing clock: ${export.notes}",
        )
    }

    @Test
    fun `lap numbers count the way a rider does`() {
        // LapDetector numbers a lap by the crossing that opened it, so its first
        // complete lap is index 1. A rider's first lap is lap 1.
        val rows = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows
        val numbers = rows.mapNotNull { it.lapNumber }.distinct()

        assertEquals(listOf(1, 2), numbers, "lap numbering did not start at 1")
    }

    @Test
    fun `a fix outside every lap has no lap number and no lap time`() {
        // The out-lap, before the first crossing. It is real riding and belongs in the
        // file; it is just not part of a lap.
        val rows = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows
        val outlap = rows.first()

        assertNull(outlap.lapNumber, "a fix before the first crossing was given a lap")
        assertNull(outlap.lapTimeSeconds)
    }

    @Test
    fun `lap time is measured from the lap's own start crossing`() {
        val rows = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows
        val inLap = rows.first { it.lapNumber == 1 }

        // The lap opens at 3_000_000_000 and this fix is at 3_000_000_000.
        assertEquals(0.0, inLap.lapTimeSeconds!!, 1e-6)
    }

    @Test
    fun `without a track frame the track columns are null, not zero`() {
        val rows = ExportBuilder.build(session(), laps(), null, "road.tdblog", null).rows

        assertTrue(rows.all { it.distanceAlongLapM == null }, "an s value appeared without a frame")
        assertTrue(rows.all { it.offsetFromCentrelineM == null })
    }

    @Test
    fun `a missing track frame is stated in the notes`() {
        val export = ExportBuilder.build(session(), laps(), null, "road.tdblog", null)
        assertTrue(
            export.notes.any { it.lowercase().contains("centreline") || it.lowercase().contains("track") },
            "nothing says why s and n are empty: ${export.notes}",
        )
    }

    @Test
    fun `with a track frame every row carries a position along the lap`() {
        val rows = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows
        assertTrue(rows.all { it.distanceAlongLapM != null })
        assertTrue(rows.all { it.offsetFromCentrelineM != null })
    }

    @Test
    fun `the header carries the session, the track and the build`() {
        val export = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", "Test Oval")

        assertEquals("road.tdblog", export.sessionName)
        assertEquals("Test Oval", export.trackName)
        assertEquals("0.1.0-test", export.appVersion)
    }

    @Test
    fun `speed and its accuracy are passed through untouched`() {
        // These are the receiver's numbers. Nothing here filters, smooths or gates them
        // — an export is the measurement, not a finding.
        val first = ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null).rows.first()

        assertEquals(20.0, first.speedMps, 1e-9)
        assertEquals(0.4, first.speedAccuracyMps, 1e-9)
        assertEquals(22, first.satellitesUsed)
    }

    @Test
    fun `the same session exports the same rows`() {
        assertEquals(
            ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null),
            ExportBuilder.build(session(), laps(), frame(), "road.tdblog", null),
        )
    }

    // ---- fixtures -------------------------------------------------------------------

    private fun frame(): TrackFrame =
        TrackFrame.of(TrackGeometry.oval(straightM = 100.0, radiusM = 30.0))!!

    /** Five fixes, one of them unusable; one lap running from 3 s to 5 s. */
    private fun session(manifest: SessionManifest? = manifest()): Session {
        val origin = GeoPoint(12.877388, 77.743318, 900.0)
        val fixes = listOf(
            fix(2_000_000_000L, 0.0, FixQuality.GOOD),
            fix(2_500_000_000L, 10.0, FixQuality.REJECTED),
            fix(3_000_000_000L, 20.0, FixQuality.GOOD),
            fix(4_000_000_000L, 40.0, FixQuality.GOOD),
            fix(5_000_000_000L, 60.0, FixQuality.GOOD),
        )
        return Session(
            manifest = manifest,
            frame = EnuFrame(origin),
            fixes = fixes,
            ingest = IngestReport(
                totalFixes = 5,
                usableFixes = 4,
                rejectedFixes = mapOf("accuracy" to 1),
                outOfOrderDropped = 0,
                gaps = emptyList(),
                frameOriginFixIndex = 0,
            ),
        )
    }

    private fun fix(tNanos: Long, east: Double, quality: FixQuality) = FixSample(
        tNanos = tNanos,
        geo = GeoPoint(12.877388, 77.743318, 900.0),
        enu = Vec3(east, 0.0, 0.0),
        speedMps = 20.0,
        speedAccuracyMps = 0.4,
        bearingDeg = 90.0,
        bearingAccuracyDeg = 10.0,
        horizontalAccuracyM = if (quality.isUsable) 8.0 else 96.0,
        satellitesUsed = 22,
        quality = quality,
    )

    /**
     * Two laps, so the numbering is testable.
     *
     * One lap cannot tell `Lap.index` apart from a list position, and the two agree
     * only because `LapDetector` ends with `mapIndexed { i, lap -> copy(index = i+1) }`.
     * A second lap means a change to that would be caught here.
     */
    private fun laps() = LapSet(
        laps = listOf(
            Lap(
                index = 1,
                startTNanos = 3_000_000_000L,
                endTNanos = 4_000_000_000L,
                distanceM = 130.0,
                validity = LapValidity.CLEAN,
            ),
            Lap(
                index = 2,
                startTNanos = 4_000_000_000L,
                endTNanos = 5_000_000_000L,
                distanceM = 130.0,
                validity = LapValidity.CLEAN,
            ),
        ),
        crossings = emptyList(),
        sessionDistanceM = 260.0,
        note = "",
    )

    private fun manifest(): SessionManifest = SessionManifest(
        sessionId = "test",
        startedAtEpochMs = 1_700_000_000_000L,
        startedAtElapsedNanos = 1_000_000_000L,
        appVersion = "0.1.0-test",
        deviceProfile = DeviceProfile(
            capturedAtEpochMs = 1_700_000_000_000L,
            device = DeviceIdentity("samsung", "SM-N970F", "d1", "12", 31, "fingerprint"),
            sensors = emptyList(),
            gnss = GnssCapability(
                hasRawMeasurementSupport = true,
                measuredMeasurementRateHz = 1.0,
                measuredFixRateHz = 1.0,
                fullTrackingRequested = true,
                constellationsSeen = listOf("GPS"),
                carrierFrequenciesHz = listOf(1575.42e6),
                dualFrequency = false,
                accumulatedDeltaRangeAvailable = true,
                hardwareModelName = null,
                yearOfHardware = null,
                maxCn0DbHz = 46.3,
                satellitesSeen = 22,
                observationWindowSeconds = 30.0,
            ),
            thermal = null,
        ),
    )
}
