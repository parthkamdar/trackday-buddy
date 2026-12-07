package com.trackdaybuddy.app

import android.annotation.SuppressLint
import android.content.Context
import android.hardware.Sensor
import android.hardware.SensorDirectChannel
import android.hardware.SensorManager
import android.location.GnssMeasurementRequest
import android.location.GnssMeasurementsEvent
import android.location.LocationListener
import android.location.LocationManager
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.PowerManager
import android.os.SystemClock
import com.trackdaybuddy.format.DeviceIdentity
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.GnssCapability
import com.trackdaybuddy.format.SensorCapability
import com.trackdaybuddy.format.ThermalSnapshot
import kotlin.math.abs

/**
 * Measures what this phone can actually do.
 *
 * Built first on purpose (handbook/11-engineering.html §3.1): the accuracy targets in the
 * product spec are provisional until this has run on the Galaxy Note 10. Nothing here
 * infers capability from a model name — every field is observed.
 *
 * It is a shipped diagnostic rather than a one-off script, because its output is the
 * device profile the pipeline reads at every stage, and because per-device sensor
 * latency offsets live in the same structure.
 */
public class CapabilityProbe(private val context: Context) {

    public interface Listener {
        /** An engineer's line for the technical log. */
        public fun onProgress(message: String)
        public fun onComplete(profile: DeviceProfile)

        /**
         * The same progress as [onProgress], as facts rather than prose, so a screen
         * can say it in a stranger's words without parsing a log line. Called from the
         * probe's own thread, every few seconds. Reporting only: nothing the probe
         * measures or writes depends on it.
         *
         * @param elapsedSeconds since [run] was called.
         * @param satellitesVisible the most seen in any one measurement epoch so far.
         */
        public fun onPhase(phase: Phase, elapsedSeconds: Long, satellitesVisible: Int) {}
    }

    /** Waiting for the first fix, then the fixed measurement window after it. */
    public enum class Phase { ACQUIRING, MEASURING }

    private val sensorManager =
        context.getSystemService(Context.SENSOR_SERVICE) as SensorManager
    private val locationManager =
        context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
    private val powerManager =
        context.getSystemService(Context.POWER_SERVICE) as PowerManager

    private var thread: HandlerThread? = null
    private var finishRunnable: Runnable? = null

    // Observations accumulated over the GNSS window.
    private val constellations = linkedSetOf<Int>()
    private val carrierFrequencies = linkedSetOf<Long>()
    private var adrSeen = false
    private var maxCn0 = 0.0
    private var satellitesSeen = 0
    private var fullTrackingRequested = false
    private var rawSupported = false

    /**
     * Whether this device will hand over navigation messages, and how many it did.
     *
     * The probe asks because the answer decides whether raw-GNSS velocity is possible
     * on a given phone at all, and it is device-dependent: some phones never deliver
     * these. Two values rather than one, because "the platform refused the
     * registration" and "the platform accepted it and delivered nothing" are different
     * devices and a single boolean would make the second look like the first.
     */
    private var navMessagesRegistered = false
    private var navMessagesSeen = 0

    // Acquisition is tracked separately from measurement. Rates measured across a cold
    // start would be averaged over a period when the chipset was producing nothing.
    //
    // Fixes and measurement epochs get a window each, because they do not start
    // together: a receiver tracks satellites, and so emits raw measurements, for some
    // seconds before it has enough of them to solve a position. Sharing one window
    // divides the fix count by a span that began before the first fix existed, which on
    // the Note 10 reported a true 1 Hz receiver as 0.48 Hz.
    private var probeStartNanos = 0L
    private var firstFixNanos = 0L
    private var fixFirstNanos = 0L
    private var fixLastNanos = 0L
    private var fixCount = 0
    private var epochFirstNanos = 0L
    private var epochLastNanos = 0L
    private var epochCount = 0
    private var observing = false

    /**
     * Runs in two phases, which matters more than it looks.
     *
     * A cold GNSS start outdoors routinely takes 30-60 seconds — no almanac, no
     * ephemeris. A fixed 30-second window started at launch would frequently expire
     * before the chipset produced anything, and report "no raw measurements, single
     * band, no carrier phase" about a phone that is perfectly capable. That is the
     * worst possible failure for this tool, because it answers the question wrongly
     * rather than refusing to answer, and the accuracy targets in
     * handbook/10-product-spec.html would then be revised down against a phantom.
     *
     * So: wait for acquisition first (up to [firstFixTimeoutSeconds]), then measure for
     * [observationSeconds]. Time to first fix is reported in its own right, and if
     * acquisition never happens the rates come back null rather than zero.
     *
     * @param observationSeconds measurement window, starting at the first fix. Thirty
     *   seconds with a clear sky view is enough to see every constellation and both
     *   bands.
     * @param firstFixTimeoutSeconds give up waiting to acquire after this.
     */
    @SuppressLint("MissingPermission")
    public fun run(
        observationSeconds: Int,
        firstFixTimeoutSeconds: Int,
        listener: Listener,
    ) {
        val thermalAtStart = currentThermalStatus()
        val headroomAtStart = currentThermalHeadroom()

        val sensors = probeSensors()
        listener.onProgress("Found ${sensors.size} sensors.")
        listener.onProgress("Waiting for GNSS to acquire (up to ${firstFixTimeoutSeconds}s)...")
        listener.onPhase(Phase.ACQUIRING, 0L, 0)

        val worker = HandlerThread("capability-probe").also { it.start() }
        thread = worker
        val handler = Handler(worker.looper)
        probeStartNanos = SystemClock.elapsedRealtimeNanos()

        val locationListener = LocationListener { location ->
            onAcquired(handler, observationSeconds, listener)
            // A fix carries its own elapsedRealtime stamp, which beats arrival time.
            if (firstFixNanos == 0L) firstFixNanos = location.elapsedRealtimeNanos
            if (fixFirstNanos == 0L) fixFirstNanos = location.elapsedRealtimeNanos
            fixLastNanos = location.elapsedRealtimeNanos
            fixCount++
        }

        val measurementCallback = object : GnssMeasurementsEvent.Callback() {
            override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
                // Constellations, bands and ADR are "ever seen" facts, so they are
                // collected from the moment we register — seeing them during
                // acquisition still means the chipset can see them.
                satellitesSeen = maxOf(satellitesSeen, event.measurements.size)
                for (m in event.measurements) {
                    constellations += m.constellationType
                    maxCn0 = maxOf(maxCn0, m.cn0DbHz)
                    if (m.hasCarrierFrequencyHz()) {
                        carrierFrequencies += m.carrierFrequencyHz.toLong()
                    }
                    // Bit 0 of the ADR state is "valid". A non-zero range with an
                    // invalid state is not carrier phase, however promising it looks.
                    if (m.accumulatedDeltaRangeState and 0x1 != 0) adrSeen = true
                }

                onAcquired(handler, observationSeconds, listener)
                val now = SystemClock.elapsedRealtimeNanos()
                if (epochFirstNanos == 0L) epochFirstNanos = now
                epochLastNanos = now
                epochCount++
            }
        }

        val navMessageCallback =
            object : android.location.GnssNavigationMessage.Callback() {
                override fun onGnssNavigationMessageReceived(
                    event: android.location.GnssNavigationMessage,
                ) {
                    navMessagesSeen++
                }
            }

        val finish = Runnable {
            runCatching { locationManager.removeUpdates(locationListener) }
            runCatching { locationManager.unregisterGnssMeasurementsCallback(measurementCallback) }
            runCatching {
                locationManager.unregisterGnssNavigationMessageCallback(navMessageCallback)
            }

            val fixWindow = span(fixFirstNanos, fixLastNanos)
            val epochWindow = span(epochFirstNanos, epochLastNanos)
            val ttff = if (firstFixNanos > 0) (firstFixNanos - probeStartNanos) / 1e9 else null

            listener.onComplete(
                DeviceProfile(
                    capturedAtEpochMs = System.currentTimeMillis(),
                    device = identity(),
                    sensors = sensors,
                    highSamplingRateSensorsGranted = highSamplingRateGranted(),
                    gnss = GnssCapability(
                        hasRawMeasurementSupport = rawSupported,
                        measuredMeasurementRateHz = rate(epochCount, epochWindow),
                        measuredFixRateHz = rate(fixCount, fixWindow),
                        fullTrackingRequested = fullTrackingRequested,
                        constellationsSeen = constellations.map(::constellationName).sorted(),
                        carrierFrequenciesHz = carrierFrequencies.map { it.toDouble() }.sorted(),
                        dualFrequency = distinctBands() >= 2,
                        accumulatedDeltaRangeAvailable = adrSeen,
                        hardwareModelName = gnssHardwareModelName(),
                        yearOfHardware = gnssYearOfHardware(),
                        maxCn0DbHz = maxCn0.takeIf { it > 0 },
                        satellitesSeen = satellitesSeen,
                        observationWindowSeconds = epochWindow,
                        timeToFirstFixSeconds = ttff,
                        navigationMessagesRegistered = navMessagesRegistered,
                        navigationMessagesSeen = navMessagesSeen,
                    ),
                    thermal = ThermalSnapshot(
                        statusAtStart = thermalAtStart,
                        statusAtEnd = currentThermalStatus(),
                        headroomAtStart = headroomAtStart,
                        headroomAtEnd = currentThermalHeadroom(),
                    ),
                    notes = buildNotes(epochWindow, ttff, firstFixTimeoutSeconds),
                ),
            )
            worker.quitSafely()
            thread = null
        }
        finishRunnable = finish

        try {
            locationManager.requestLocationUpdates(
                LocationManager.GPS_PROVIDER, 0L, 0f, locationListener, worker.looper,
            )
        } catch (e: SecurityException) {
            listener.onProgress("Location permission missing: ${e.message}")
        }

        rawSupported = registerMeasurements(measurementCallback, handler)
        if (!rawSupported) {
            listener.onProgress("Raw GNSS measurements unavailable on this device.")
        }

        navMessagesRegistered = registerNavigationMessages(navMessageCallback, handler)
        if (!navMessagesRegistered) {
            listener.onProgress(
                "Navigation messages unavailable on this device - no satellite ephemeris, " +
                    "so no raw-GNSS velocity here.",
            )
        }

        // Give up if the sky never shows up.
        handler.postDelayed(finish, firstFixTimeoutSeconds * 1000L)

        // Keep the screen honest about what it is waiting for.
        val ticker = object : Runnable {
            override fun run() {
                if (thread == null) return
                val elapsed = (SystemClock.elapsedRealtimeNanos() - probeStartNanos) / 1_000_000_000
                if (observing) {
                    listener.onProgress("Measuring... $epochCount epochs, $fixCount fixes")
                } else {
                    listener.onProgress("Acquiring... ${elapsed}s, ${satellitesSeen} satellites visible")
                }
                listener.onPhase(
                    if (observing) Phase.MEASURING else Phase.ACQUIRING,
                    elapsed,
                    satellitesSeen,
                )
                handler.postDelayed(this, TICK_MS)
            }
        }
        handler.postDelayed(ticker, TICK_MS)
    }

    /** Idempotent: the first fix or measurement epoch flips us into the measuring phase. */
    private fun onAcquired(handler: Handler, observationSeconds: Int, listener: Listener) {
        if (observing) return
        observing = true
        // Whichever channel woke first starts the observation clock; each channel's own
        // rate is still measured over its own first-to-last span.
        val since = (SystemClock.elapsedRealtimeNanos() - probeStartNanos) / 1e9
        listener.onProgress("Acquired after %.1fs. Measuring for ${observationSeconds}s...".format(since))
        listener.onPhase(Phase.MEASURING, since.toLong(), satellitesSeen)

        finishRunnable?.let {
            handler.removeCallbacks(it)
            handler.postDelayed(it, observationSeconds * 1000L)
        }
    }

    public fun cancel() {
        thread?.quitSafely()
        thread = null
    }

    @SuppressLint("MissingPermission")
    /**
     * Full tracking turns off duty cycling, which is what otherwise makes a phone
     * behave like a 1 Hz logger (handbook/03-accuracy-playbook.html §2).
     *
     * Three API levels matter here and they are not the same:
     *  - API 31 added `GnssMeasurementRequest` and `setFullTracking`;
     *  - API 33 added `setIntervalMillis`;
     *  - below 31 only the deprecated callback registration exists.
     *
     * The Galaxy Note 10 — the primary capture device — ends at API 31, so these have
     * to be branched separately. The version check wraps the call itself rather than
     * the request construction, both because that is what lint can verify and because
     * it keeps the guard next to the thing being guarded.
     */
    private fun registerMeasurements(
        callback: GnssMeasurementsEvent.Callback,
        handler: Handler,
    ): Boolean = try {
        when {
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU -> {
                fullTrackingRequested = true
                locationManager.registerGnssMeasurementsCallback(
                    GnssMeasurementRequest.Builder()
                        .setFullTracking(true)
                        .setIntervalMillis(0)
                        .build(),
                    { it.run() },
                    callback,
                )
            }

            Build.VERSION.SDK_INT >= Build.VERSION_CODES.S -> {
                fullTrackingRequested = true
                locationManager.registerGnssMeasurementsCallback(
                    GnssMeasurementRequest.Builder().setFullTracking(true).build(),
                    { it.run() },
                    callback,
                )
            }

            else -> {
                @Suppress("DEPRECATION")
                locationManager.registerGnssMeasurementsCallback(callback, handler)
            }
        }
    } catch (_: Exception) {
        false
    }

    /**
     * Ask whether this device will give us the broadcast navigation messages.
     *
     * Returns false rather than throwing, for the same reason as
     * [registerMeasurements]: the probe's job is to report what the device can do, and
     * a probe that dies on a device that cannot do something reports nothing at all.
     * The executor overload arrived at API 30 and minSdk is 29, so both are here.
     *
     * Why the probe asks at all: without ephemeris there is no satellite velocity, and
     * without satellite velocity neither Doppler nor carrier phase can be inverted for
     * the motorcycle's own velocity. A phone that will not hand these over cannot
     * support that work, and finding out before a session is recorded is the whole
     * purpose of this tool.
     */
    @SuppressLint("MissingPermission")
    private fun registerNavigationMessages(
        callback: android.location.GnssNavigationMessage.Callback,
        handler: Handler,
    ): Boolean = try {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            locationManager.registerGnssNavigationMessageCallback({ it.run() }, callback)
        } else {
            @Suppress("DEPRECATION")
            locationManager.registerGnssNavigationMessageCallback(callback, handler)
        }
    } catch (_: Exception) {
        false
    }

    private fun probeSensors(): List<SensorCapability> =
        sensorManager.getSensorList(Sensor.TYPE_ALL)
            .filter { it.type in INTERESTING_SENSOR_TYPES }
            .map { s ->
                SensorCapability(
                    type = s.type,
                    stringType = s.stringType ?: "",
                    name = s.name,
                    vendor = s.vendor,
                    version = s.version,
                    // minDelay is microseconds between samples at the fastest rate.
                    maxRateHz = if (s.minDelay > 0) 1_000_000.0 / s.minDelay else 0.0,
                    minDelayUs = s.minDelay,
                    maxDelayUs = s.maxDelay,
                    resolution = s.resolution,
                    maximumRange = s.maximumRange,
                    powerMa = s.power,
                    fifoReservedEventCount = s.fifoReservedEventCount,
                    fifoMaxEventCount = s.fifoMaxEventCount,
                    supportsDirectChannel =
                        s.isDirectChannelTypeSupported(SensorDirectChannel.TYPE_MEMORY_FILE) ||
                            s.isDirectChannelTypeSupported(SensorDirectChannel.TYPE_HARDWARE_BUFFER),
                    highestDirectReportRateLevel = s.highestDirectReportRateLevel,
                )
            }

    /**
     * Android 12+ clamps the reported `minDelay` to 5000 us without this permission,
     * so whether we held it decides whether the sensor table above is true.
     */
    private fun highSamplingRateGranted(): Boolean =
        context.checkSelfPermission("android.permission.HIGH_SAMPLING_RATE_SENSORS") ==
            android.content.pm.PackageManager.PERMISSION_GRANTED

    private fun identity() = DeviceIdentity(
        manufacturer = Build.MANUFACTURER,
        model = Build.MODEL,
        device = Build.DEVICE,
        androidRelease = Build.VERSION.RELEASE,
        sdkInt = Build.VERSION.SDK_INT,
        buildFingerprint = Build.FINGERPRINT,
    )

    private fun rate(count: Int, windowSeconds: Double): Double? =
        if (count > 1 && windowSeconds > 0) (count - 1) / windowSeconds else null

    /** Seconds between the first and last sample of a channel, or 0 if it never ran. */
    private fun span(firstNanos: Long, lastNanos: Long): Double =
        if (firstNanos > 0 && lastNanos > firstNanos) (lastNanos - firstNanos) / 1e9 else 0.0

    /**
     * GPS L1 and Galileo E1 are both near 1575 MHz; counting them separately would
     * wrongly report dual-frequency and promise L5 multipath resistance we do not have.
     */
    private fun distinctBands(): Int {
        val sorted = carrierFrequencies.sorted()
        var bands = 0
        var last = Long.MIN_VALUE
        for (f in sorted) {
            if (abs(f - last) > BAND_SEPARATION_HZ) {
                bands++
                last = f
            }
        }
        return bands
    }

    private fun buildNotes(window: Double, ttff: Double?, timeoutSeconds: Int): String =
        buildString {
            if (ttff == null) {
                append(
                    "GNSS never acquired in ${timeoutSeconds}s, so every rate here is " +
                        "unmeasured rather than low. Re-run outdoors with a clear sky view " +
                        "before drawing any conclusion from this profile. ",
                )
                return@buildString
            }
            if (ttff > 45) {
                append("Slow cold start (%.0fs to first fix). ".format(ttff))
            }
            if (!rawSupported) {
                append("Raw GNSS measurements unavailable: the per-satellite path is off the table. ")
            } else if (epochCount == 0) {
                append("Raw GNSS registered but produced nothing in ${window.toInt()}s. ")
            }
            if (!adrSeen) {
                append("No valid carrier phase: Doppler velocity only, no TDCP. ")
            }
            if (distinctBands() < 2) {
                append("Single band only: expect more multipath than a dual-band phone. ")
            }
            if (!highSamplingRateGranted()) {
                append(
                    "HIGH_SAMPLING_RATE_SENSORS not granted: the IMU rates above are " +
                        "clamped to 200 Hz by the OS and may understate the hardware. ",
                )
            }
        }.trim()

    private fun gnssHardwareModelName(): String? = locationManager.gnssHardwareModelName

    private fun gnssYearOfHardware(): Int = locationManager.gnssYearOfHardware

    private fun currentThermalStatus(): Int = powerManager.currentThermalStatus

    /** Thermal headroom is API 30; unlike the calls above, this guard is real. */
    private fun currentThermalHeadroom(): Float? =
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { powerManager.getThermalHeadroom(0) }
                .getOrNull()
                ?.takeIf { !it.isNaN() }
        } else {
            null
        }

    private fun constellationName(id: Int): String = when (id) {
        1 -> "GPS"
        2 -> "SBAS"
        3 -> "GLONASS"
        4 -> "QZSS"
        5 -> "BEIDOU"
        6 -> "GALILEO"
        7 -> "IRNSS"
        else -> "UNKNOWN($id)"
    }

    private companion object {
        const val BAND_SEPARATION_HZ = 50_000_000L
        const val TICK_MS = 5_000L

        val INTERESTING_SENSOR_TYPES = setOf(
            Sensor.TYPE_ACCELEROMETER,
            Sensor.TYPE_ACCELEROMETER_UNCALIBRATED,
            Sensor.TYPE_GYROSCOPE,
            Sensor.TYPE_GYROSCOPE_UNCALIBRATED,
            Sensor.TYPE_MAGNETIC_FIELD,
            Sensor.TYPE_MAGNETIC_FIELD_UNCALIBRATED,
            Sensor.TYPE_PRESSURE,
            Sensor.TYPE_ROTATION_VECTOR,
            Sensor.TYPE_GAME_ROTATION_VECTOR,
        )
    }
}
