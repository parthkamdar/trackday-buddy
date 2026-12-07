package com.trackdaybuddy.replay

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.DeviceIdentity
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.GnssCapability
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.MarkerKind
import com.trackdaybuddy.format.SessionManifest
import java.io.File
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin
import kotlin.random.Random

/**
 * Generates a plausible raw log without a bike.
 *
 * This exists to exercise the plumbing - writer, reader, summariser, CLI - before the
 * first real fixture exists, and afterwards to produce the deliberately-degraded cases
 * the accuracy gates need (handbook/11-engineering.html §5): GNSS gaps, dropped samples, a
 * truncated tail.
 *
 * It is **not** a vehicle model and nothing about its physics should be trusted. A
 * constant-speed circle is enough to check that bytes survive the trip; it is not
 * enough to validate a filter, and no accuracy claim may ever rest on it.
 */
internal object SyntheticSession {

    /** Aruani Grid, roughly. Short loop, which is the harder case (handbook/10 §2.5.1). */
    private const val ORIGIN_LAT = 12.9716
    private const val ORIGIN_LON = 77.5946
    private const val ORIGIN_ALT = 900.0

    private const val LAP_SECONDS = 55.0
    private const val RADIUS_M = 160.0

    private const val ACCEL_HZ = 200
    private const val GYRO_HZ = 200
    private const val BARO_HZ = 25
    private const val GNSS_HZ = 1

    fun write(
        target: File,
        laps: Int,
        injectGnssGap: Boolean,
        injectDroppedSamples: Boolean,
        seed: Int,
        /**
         * Where the outage starts, in seconds from the session's first sample.
         *
         * Null keeps the historical 40 %-of-the-way placement, which lands mid-lap by
         * accident rather than by choice. Given a value, the gap can be put exactly where
         * a question needs it — on the start/finish crossing at `LAP_SECONDS * n`, or
         * halfway between two — which is what turns this from a plumbing fixture into a
         * controlled experiment: the true lap times are known by construction, so what a
         * gap costs can be measured rather than argued about.
         */
        gapAtSeconds: Double? = null,
    ): Long {
        val random = Random(seed)
        val durationSeconds = LAP_SECONDS * laps
        val speedMps = 2 * PI * RADIUS_M / LAP_SECONDS
        val yawRateRadps = 2 * PI / LAP_SECONDS
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(ORIGIN_LAT)))

        // A single GNSS outage, as a pit building or a tree line would cause.
        val gapStart = gapAtSeconds ?: (durationSeconds * 0.4)
        val gapEnd = gapStart + 6.0
        fun inGap(t: Double) = injectGnssGap && t in gapStart..gapEnd

        val startEpochMs = System.currentTimeMillis()
        val t0 = 1_000_000_000L

        LogWriter.create(target).use { w ->
            w.writeManifest(manifest(startEpochMs, t0, laps).toJson())
            w.writeMarker(t0, MarkerKind.SESSION_START, "synthetic - not a real ride")

            val totalAccel = (durationSeconds * ACCEL_HZ).toInt()
            for (i in 0 until totalAccel) {
                val t = i.toDouble() / ACCEL_HZ
                // A dropped burst, as a buffer overrun would produce.
                if (injectDroppedSamples && t > durationSeconds * 0.7 &&
                    t < durationSeconds * 0.7 + 0.5
                ) {
                    continue
                }
                val tn = t0 + (t * 1e9).toLong()
                val lateral = speedMps * yawRateRadps
                w.writeAccel(
                    tn,
                    (lateral + random.nextDouble(-0.08, 0.08)).toFloat(),
                    (random.nextDouble(-0.08, 0.08)).toFloat(),
                    (9.81 + random.nextDouble(-0.12, 0.12)).toFloat(),
                )
            }

            for (i in 0 until (durationSeconds * GYRO_HZ).toInt()) {
                val t = i.toDouble() / GYRO_HZ
                w.writeGyro(
                    t0 + (t * 1e9).toLong(),
                    random.nextDouble(-0.01, 0.01).toFloat(),
                    random.nextDouble(-0.01, 0.01).toFloat(),
                    (yawRateRadps + random.nextDouble(-0.005, 0.005)).toFloat(),
                )
            }

            for (i in 0 until (durationSeconds * BARO_HZ).toInt()) {
                val t = i.toDouble() / BARO_HZ
                w.writeBaro(
                    t0 + (t * 1e9).toLong(),
                    (908.0 + random.nextDouble(-0.05, 0.05)).toFloat(),
                )
            }

            for (i in 0 until (durationSeconds * GNSS_HZ).toInt()) {
                val t = i.toDouble()
                if (inGap(t)) continue
                val tn = t0 + (t * 1e9).toLong()
                val theta = 2 * PI * t / LAP_SECONDS
                val east = RADIUS_M * sin(theta)
                val north = RADIUS_M * (1 - cos(theta))

                w.writeGnssFix(
                    tNanos = tn,
                    latDeg = ORIGIN_LAT + north * latPerM,
                    lonDeg = ORIGIN_LON + east * lonPerM,
                    altM = ORIGIN_ALT + random.nextDouble(-1.5, 1.5),
                    speedMps = (speedMps + random.nextDouble(-0.1, 0.1)).toFloat(),
                    // Tangent to the circle, not the angle round it. These differ by
                    // 90 deg at the start and the field held the wrong one until
                    // 2026-10-29, which nothing noticed because nothing read it until
                    // a gate had to be pointed along the direction of travel.
                    bearingDeg = ((90.0 - Math.toDegrees(theta)) % 360.0 + 360.0).toFloat() % 360f,
                    horizontalAccuracyM = (2.4 + random.nextDouble(-0.4, 0.8)).toFloat(),
                    speedAccuracyMps = (0.08 + random.nextDouble(-0.02, 0.04)).toFloat(),
                    bearingAccuracyDeg = 1.5f,
                    verticalAccuracyM = 4.2f,
                    satellitesUsed = random.nextInt(18, 27),
                    provider = FixProvider.GNSS,
                )

                // The receiver clock, once per epoch, as a real measurement callback gives.
                w.writeGnssClock(
                    tNanos = tn,
                    timeNanos = 1_000_000_000L * i,
                    fullBiasNanos = -1_300_000_000_000_000_000L,
                    biasNanos = 0.5,
                    driftNanosPerSecond = -9.0,
                    hardwareClockDiscontinuityCount = 0,
                    leapSecond = 18,
                    presentFields = LogRecord.GnssClock.HAS_FULL_BIAS or
                        LogRecord.GnssClock.HAS_BIAS or
                        LogRecord.GnssClock.HAS_DRIFT or
                        LogRecord.GnssClock.HAS_LEAP_SECOND,
                )

                // A plausible sky. Azimuths rotate slowly and elevations are fixed per
                // satellite — enough to exercise the channel, nowhere near orbital truth,
                // which is why no accuracy claim may rest on this (P4).
                w.writeGnssStatus(
                    tNanos = tn,
                    satellites = (1..8).map { sv ->
                        LogRecord.GnssSatellite(
                            constellation = when (sv % 3) { 0 -> 6; 1 -> 1; else -> 3 },
                            svid = sv,
                            azimuthDeg = ((sv * 45.0 + t * 0.01) % 360.0).toFloat(),
                            elevationDeg = (15.0 + sv * 8.0).toFloat(),
                            cn0DbHz = (38.0 + random.nextDouble(-6.0, 7.0)).toFloat(),
                            usedInFix = sv <= 6,
                            hasEphemeris = true,
                            hasAlmanac = true,
                        )
                    },
                )

                // L1 and L5 across GPS, GLONASS and Galileo, as a dual-band phone gives.
                for (sv in 1..8) {
                    val l5 = sv % 3 == 0
                    w.writeGnssMeasurement(
                        tNanos = tn,
                        constellation = when (sv % 3) { 0 -> 6; 1 -> 1; else -> 3 },
                        svid = sv,
                        cn0DbHz = (38.0 + random.nextDouble(-6.0, 7.0)).toFloat(),
                        pseudorangeRateMps = random.nextDouble(-800.0, 800.0),
                        pseudorangeRateUncertaintyMps = 0.06f,
                        accumulatedDeltaRangeM = t * 20.0 + sv,
                        // Bit 0 is "valid". Set here so the raw-processing readiness
                        // path is exercised; the values themselves are not physical.
                        adrState = 1,
                        carrierFrequencyHz = if (l5) 1.17645e9f else 1.57542e9f,
                    )
                }
            }

            var thermalT = 0.0
            while (thermalT < durationSeconds) {
                val hot = thermalT > durationSeconds * 0.6
                w.writeThermal(
                    t0 + (thermalT * 1e9).toLong(),
                    if (hot) 2 else 0,
                    // Headroom falls as the session goes on, which is the shape a real
                    // phone shows. Synthetic, so it proves plumbing and nothing else.
                    if (hot) 0.15f else 0.7f,
                )
                thermalT += 10.0
            }

            if (injectDroppedSamples) {
                w.writeCaptureError(
                    t0 + (durationSeconds * 0.7 * 1e9).toLong(),
                    com.trackdaybuddy.format.CaptureErrorKind.BUFFER_OVERRUN,
                    "synthetic: dropped 100 accel samples",
                )
            }

            w.writeMarker(t0 + (durationSeconds * 1e9).toLong(), MarkerKind.SESSION_END, "")
            return w.recordsWritten
        }
    }

    private fun manifest(startEpochMs: Long, t0: Long, laps: Int) = SessionManifest(
        sessionId = "synthetic-${laps}laps",
        startedAtEpochMs = startEpochMs,
        startedAtElapsedNanos = t0,
        appVersion = "0.1.0-phase0-synthetic",
        trackName = "Synthetic oval (NOT a real track)",
        vehicleId = "synthetic",
        mountNote = "synthetic",
        riderNote = "Generated by `tdb synth`. Not a real ride. Never use for accuracy claims.",
        deviceProfile = DeviceProfile(
            capturedAtEpochMs = startEpochMs,
            device = DeviceIdentity(
                manufacturer = "synthetic",
                model = "synthetic",
                device = "synthetic",
                androidRelease = "0",
                sdkInt = 0,
                buildFingerprint = "synthetic",
            ),
            sensors = emptyList(),
            gnss = GnssCapability(
                hasRawMeasurementSupport = true,
                measuredMeasurementRateHz = 1.0,
                measuredFixRateHz = 1.0,
                fullTrackingRequested = true,
                constellationsSeen = listOf("GPS", "GLONASS", "GALILEO"),
                carrierFrequenciesHz = listOf(1.57542e9, 1.17645e9),
                dualFrequency = true,
                accumulatedDeltaRangeAvailable = false,
                hardwareModelName = "synthetic",
                yearOfHardware = null,
                maxCn0DbHz = 45.0,
                satellitesSeen = 8,
                observationWindowSeconds = 0.0,
            ),
            thermal = null,
        ),
    )
}
