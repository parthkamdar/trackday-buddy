package com.trackdaybuddy.format

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream

class ManifestTest {

    private fun sampleManifest() = SessionManifest(
        sessionId = "2026-10-28T09-15-00Z-aruani-01",
        startedAtEpochMs = 1_793_000_000_000L,
        startedAtElapsedNanos = 123_456_789L,
        appVersion = "0.1.0-phase0",
        trackId = null,
        trackName = "Aruani Grid (unlearned)",
        vehicleId = "bike-1",
        mountNote = "subframe, rigid",
        deviceProfile = DeviceProfile(
            capturedAtEpochMs = 1_793_000_000_000L,
            device = DeviceIdentity(
                manufacturer = "samsung",
                model = "SM-N970F",
                device = "d1",
                androidRelease = "12",
                sdkInt = 31,
                buildFingerprint = "samsung/d1xx/d1:12/SP1A/x:user/release-keys",
            ),
            sensors = listOf(
                SensorCapability(
                    type = 1, stringType = "android.sensor.accelerometer",
                    name = "LSM6DSO Accelerometer", vendor = "STM",
                    version = 1, maxRateHz = 500.0, minDelayUs = 2000, maxDelayUs = 200_000,
                    resolution = 0.0023956f, maximumRange = 78.4532f, powerMa = 0.15f,
                    fifoReservedEventCount = 3000, fifoMaxEventCount = 6000,
                    supportsDirectChannel = true, highestDirectReportRateLevel = 3,
                ),
            ),
            gnss = GnssCapability(
                hasRawMeasurementSupport = true,
                measuredMeasurementRateHz = 1.0,
                measuredFixRateHz = 1.0,
                fullTrackingRequested = true,
                constellationsSeen = listOf("GPS", "GLONASS", "GALILEO"),
                carrierFrequenciesHz = listOf(1.57542e9, 1.17645e9),
                dualFrequency = true,
                accumulatedDeltaRangeAvailable = false,
                hardwareModelName = null,
                yearOfHardware = 2019,
                maxCn0DbHz = 44.5,
                satellitesSeen = 28,
                observationWindowSeconds = 30.0,
            ),
            thermal = ThermalSnapshot(0, 1, 0.3f, 0.55f),
        ),
    )

    @Test
    fun `manifest round trips through json`() {
        val original = sampleManifest()
        val decoded = SessionManifest.fromJson(original.toJson())
        assertEquals(original, decoded)
    }

    @Test
    fun `manifest round trips as the first record of a log`() {
        val manifest = sampleManifest()
        val out = ByteArrayOutputStream()
        LogWriter.create(out).use {
            it.writeManifest(manifest.toJson())
            it.writeAccel(1_000L, 0f, 0f, 9.81f)
        }

        val records = LogReader.open(ByteArrayInputStream(out.toByteArray())).records().toList()
        val first = records.first() as LogRecord.Manifest
        assertEquals(manifest, SessionManifest.fromJson(first.json))
    }

    @Test
    fun `an unknown field from a newer schema does not break decoding`() {
        val json = sampleManifest().toJson()
            .replaceFirst("{", """{"someFutureField": 42,""")
        val decoded = SessionManifest.fromJson(json)
        assertEquals("bike-1", decoded.vehicleId)
    }

    @Test
    fun `dual frequency is derivable from the observed carrier frequencies`() {
        val gnss = sampleManifest().deviceProfile.gnss
        assertTrue(gnss.carrierFrequenciesHz.size >= 2)
        assertTrue(gnss.dualFrequency)
    }
}
