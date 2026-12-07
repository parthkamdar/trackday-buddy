package com.trackdaybuddy.format

import kotlinx.serialization.Serializable
import kotlinx.serialization.json.Json

/**
 * What a specific phone can actually do, as measured rather than assumed.
 *
 * This is the output of the capability probe and it is committed alongside every
 * fixture. The pipeline reads it instead of guessing (handbook/11-engineering.html §3.1).
 *
 * Two uses that matter:
 *  - deciding whether the per-satellite raw-GNSS path is worth running at all;
 *  - carrying per-device sensor latency offsets, since a 20 ms error is 0.8 m of
 *    position error through the filter at speed.
 */
@Serializable
public data class DeviceProfile(
    val schemaVersion: Int = SCHEMA_VERSION,
    val capturedAtEpochMs: Long,
    val device: DeviceIdentity,
    val sensors: List<SensorCapability>,
    /**
     * Whether HIGH_SAMPLING_RATE_SENSORS was held when [sensors] was measured.
     *
     * This is not a detail. Without it Android 12+ clamps the `minDelay` it reports to
     * 5000 us, so a probe run without the permission under-reports a 500 Hz IMU as a
     * 200 Hz one — and the error is silent. A profile with this false has understated
     * rates and must be re-measured before anything is concluded from it.
     */
    val highSamplingRateSensorsGranted: Boolean = false,
    val gnss: GnssCapability,
    val thermal: ThermalSnapshot?,
    /**
     * Measured offsets applied to each sensor's reported timestamp, nanoseconds.
     * Empty until a calibration pass has run — never guessed, never defaulted.
     */
    val sensorLatencyOffsetNanos: Map<String, Long> = emptyMap(),
    val notes: String = "",
) {
    public companion object {
        public const val SCHEMA_VERSION: Int = 1

        public val json: Json = Json {
            prettyPrint = true
            encodeDefaults = true
            ignoreUnknownKeys = true
        }
    }
}

@Serializable
public data class DeviceIdentity(
    val manufacturer: String,
    val model: String,
    val device: String,
    val androidRelease: String,
    val sdkInt: Int,
    val buildFingerprint: String,
)

@Serializable
public data class SensorCapability(
    val type: Int,
    val stringType: String,
    val name: String,
    val vendor: String,
    val version: Int,
    /** Derived from minDelay; 0 means the sensor is event-driven rather than streaming. */
    val maxRateHz: Double,
    val minDelayUs: Int,
    val maxDelayUs: Int,
    val resolution: Float,
    val maximumRange: Float,
    val powerMa: Float,
    val fifoReservedEventCount: Int,
    val fifoMaxEventCount: Int,
    /**
     * Whether `SensorDirectChannel` is usable. Without it we rely on
     * SENSOR_DELAY_FASTEST plus batching, which has worse jitter.
     */
    val supportsDirectChannel: Boolean,
    val highestDirectReportRateLevel: Int,
)

/**
 * The GNSS questions the probe exists to answer. Every field is observed, not inferred
 * from the model name.
 */
@Serializable
public data class GnssCapability(
    val hasRawMeasurementSupport: Boolean,
    /** Measured, not requested — the chipset may deliver faster or slower than asked. */
    val measuredMeasurementRateHz: Double?,
    val measuredFixRateHz: Double?,
    /** Android 12+: whether duty cycling could actually be disabled. */
    val fullTrackingRequested: Boolean,
    val constellationsSeen: List<String>,
    /** Distinct carrier frequencies observed, Hz. Two entries means dual-band (L1+L5). */
    val carrierFrequenciesHz: List<Double>,
    val dualFrequency: Boolean,
    /** Carrier phase. Present on some chipsets only, and the ADR state must still be checked. */
    val accumulatedDeltaRangeAvailable: Boolean,
    val hardwareModelName: String?,
    val yearOfHardware: Int?,
    val maxCn0DbHz: Double?,
    val satellitesSeen: Int,
    /** Length of the measurement window, which starts only once GNSS has acquired. */
    val observationWindowSeconds: Double,
    /**
     * Seconds from registering to the first fix. Null means GNSS never acquired within
     * the timeout, which makes every rate below meaningless rather than merely low —
     * the two cases must not be confused.
     */
    val timeToFirstFixSeconds: Double? = null,
    /**
     * Whether the platform accepted a `GnssNavigationMessage` registration.
     *
     * Null in a profile measured before the probe asked. Separate from
     * [navigationMessagesSeen] on purpose: a device that refuses the registration and a
     * device that accepts it and then delivers nothing are different devices, and
     * collapsing them would make the second look like the first.
     */
    val navigationMessagesRegistered: Boolean? = null,
    /**
     * How many navigation messages arrived during the observation window.
     *
     * Zero with [navigationMessagesRegistered] true means the receiver will not hand
     * them over on this device — which decides whether raw-GNSS velocity is possible
     * here at all, so it is measured rather than assumed. Null means not asked.
     */
    val navigationMessagesSeen: Int? = null,
)

@Serializable
public data class ThermalSnapshot(
    val statusAtStart: Int,
    val statusAtEnd: Int,
    val headroomAtStart: Float?,
    val headroomAtEnd: Float?,
)

/**
 * Session metadata, written as the first record of every log.
 *
 * [trackId] may be null: the rider can record at a venue we have never seen and name it
 * afterwards, which is the primary track-creation path (handbook/10-product-spec.html §2.5).
 */
@Serializable
public data class SessionManifest(
    val schemaVersion: Int = SCHEMA_VERSION,
    val sessionId: String,
    val startedAtEpochMs: Long,
    /** Capture-clock reading at [startedAtEpochMs], the only link between the two clocks. */
    val startedAtElapsedNanos: Long,
    val appVersion: String,
    val logFormatVersion: Int = LogFormat.FORMAT_VERSION,
    val trackId: String? = null,
    val trackName: String? = null,
    val vehicleId: String? = null,
    val mountNote: String = "",
    val riderNote: String = "",
    val deviceProfile: DeviceProfile,
    /**
     * Whether capture got a `GnssNavigationMessage` registration for this session.
     *
     * Null means the question was not recorded: every log before v4, and any v4 log
     * whose closing manifest never got written because the session was cut short. Null
     * is "unknown", never "no".
     */
    val navigationMessagesRegistered: Boolean? = null,
    /**
     * How many navigation messages this session actually received.
     *
     * Availability is device-dependent and some phones never deliver these at all, so
     * this is the only honest way to know whether a given session can support
     * raw-GNSS velocity: count what arrived. Written into a second manifest record at
     * session end, because at session start the answer does not exist yet. Null means
     * unknown, as above — not zero.
     */
    val navigationMessagesSeen: Int? = null,
) {
    public fun toJson(): String = DeviceProfile.json.encodeToString(this)

    public companion object {
        public const val SCHEMA_VERSION: Int = 1

        public fun fromJson(text: String): SessionManifest =
            DeviceProfile.json.decodeFromString(text)
    }
}
