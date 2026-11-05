package com.trackdaybuddy.app

import android.annotation.SuppressLint
import android.app.Notification
import android.app.NotificationChannel
import android.app.NotificationManager
import android.app.PendingIntent
import android.app.Service
import android.content.Context
import android.content.Intent
import android.hardware.Sensor
import android.hardware.SensorEvent
import android.hardware.SensorEventListener
import android.hardware.SensorManager
import android.location.GnssMeasurementRequest
import android.location.GnssMeasurementsEvent
import android.location.LocationListener
import android.location.LocationManager
import android.location.LocationRequest
import com.trackdaybuddy.format.FixProvider
import android.os.Build
import android.os.Handler
import android.os.HandlerThread
import android.os.IBinder
import android.os.PowerManager
import android.os.SystemClock
import android.util.Log
import com.trackdaybuddy.format.CaptureErrorKind
import com.trackdaybuddy.format.DeviceProfile
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.MarkerKind
import com.trackdaybuddy.format.SessionManifest
import java.io.File
import java.text.SimpleDateFormat
import java.util.Locale
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Records a session. Raw only — no analysis, no smoothing, no timestamp correction.
 *
 * Three things this is built around, all from docs/11-engineering.html §3:
 *  - `SystemClock.elapsedRealtimeNanos()` is the only clock, and sensor timestamps go in
 *    exactly as reported so that per-device latency stays a downstream decision.
 *  - Sensor callbacks never touch the disk. They push to a bounded queue; one writer
 *    thread drains it.
 *  - No screen, no analysis, no network during capture. The thermal budget is a feature,
 *    and an Indian trackday in direct sun is where it gets tested.
 */
public class CaptureService : Service(), SensorEventListener {

    private lateinit var sensorManager: SensorManager
    private lateinit var locationManager: LocationManager
    private lateinit var powerManager: PowerManager

    private val queue = RecordQueue()
    private val running = AtomicBoolean(false)

    private val writerFailure = AtomicReference<String?>(null)

    private var sensorThread: HandlerThread? = null
    private var writerThread: Thread? = null
    private var wakeLock: PowerManager.WakeLock? = null
    private var sessionFile: File? = null
    private var startElapsedNanos = 0L

    override fun onCreate() {
        super.onCreate()
        sensorManager = getSystemService(Context.SENSOR_SERVICE) as SensorManager
        locationManager = getSystemService(Context.LOCATION_SERVICE) as LocationManager
        powerManager = getSystemService(Context.POWER_SERVICE) as PowerManager
        createNotificationChannel()
    }

    override fun onStartCommand(intent: Intent?, flags: Int, startId: Int): Int {
        when (intent?.action) {
            ACTION_STOP -> {
                stopCapture()
                return START_NOT_STICKY
            }
            else -> startCapture(intent)
        }
        return START_STICKY
    }

    @SuppressLint("MissingPermission")
    private fun startCapture(intent: Intent?) {
        if (!running.compareAndSet(false, true)) return

        writerFailure.set(null)
        lastWriterFailure = null
        getSystemService(NotificationManager::class.java).cancel(FAILURE_NOTIFICATION_ID)

        startForeground(
            NOTIFICATION_ID,
            buildNotification("Recording"),
            android.content.pm.ServiceInfo.FOREGROUND_SERVICE_TYPE_LOCATION,
        )

        wakeLock = powerManager.newWakeLock(
            PowerManager.PARTIAL_WAKE_LOCK, "trackday-buddy:capture",
        ).also { it.acquire(MAX_SESSION_MS) }

        val stamp = SimpleDateFormat("yyyyMMdd-HHmmss", Locale.ROOT).format(System.currentTimeMillis())
        val dir = File(getExternalFilesDir(null), "sessions").apply { mkdirs() }
        val file = File(dir, "$stamp.tdblog")
        sessionFile = file
        startElapsedNanos = SystemClock.elapsedRealtimeNanos()
        captureStartElapsedNanos = startElapsedNanos

        val profileJson = intent?.getStringExtra(EXTRA_DEVICE_PROFILE)
        val manifest = buildManifest(stamp, profileJson, intent)
        if (manifest == null) {
            // A session whose device profile we cannot read is a session we cannot
            // interpret later, so refuse rather than record something unusable.
            Log.e(TAG, "no usable device profile — run the capability probe first")
            running.set(false)
            stopSelf()
            return
        }

        // Process.THREAD_PRIORITY_* — not java.lang.Thread priorities, which this
        // constructor silently would not understand.
        val worker = HandlerThread(
            "capture-sensors",
            android.os.Process.THREAD_PRIORITY_URGENT_AUDIO,
        ).also { it.start() }
        sensorThread = worker
        val handler = Handler(worker.looper)

        writerThread = Thread({ writerLoop(file, manifest) }, "capture-writer").apply {
            priority = Thread.NORM_PRIORITY + 1
            start()
        }

        // Accelerometer and gyroscope are not optional: without both there is no
        // attitude solution and therefore no lean angle, and a GNSS-only log would be
        // a worse version of what the apps we are replacing already do. Magnetometer
        // and barometer are nice to have, so their absence is logged and survived.
        val haveAccel = registerSensor(Sensor.TYPE_ACCELEROMETER, handler)
        val haveGyro = registerSensor(Sensor.TYPE_GYROSCOPE, handler)
        registerSensor(Sensor.TYPE_MAGNETIC_FIELD, handler)
        registerSensor(Sensor.TYPE_PRESSURE, handler)

        if (!haveAccel || !haveGyro) {
            Log.e(TAG, "aborting: accelerometer=$haveAccel gyroscope=$haveGyro")
            queue.offer(
                LogRecord.Marker(
                    SystemClock.elapsedRealtimeNanos(),
                    MarkerKind.SESSION_END,
                    "aborted: required IMU sensors unavailable",
                ),
            )
            stopCapture()
            return
        }

        registerGnss(worker, handler)
        queue.offer(LogRecord.Marker(startElapsedNanos, MarkerKind.SESSION_START, file.name))
    }

    /**
     * Returns false if the sensor could not be registered at all.
     *
     * Two things learned the hard way on the Note 10:
     *
     *  - **Never pass SENSOR_DELAY_FASTEST (0).** Android 12 treats 0 as a request for
     *    more than 200 Hz and throws SecurityException without
     *    HIGH_SAMPLING_RATE_SENSORS. We declare that permission, but we also ask for
     *    the sensor's own `minDelay`, which is both explicit and exactly what the
     *    capability probe reports — no magic constant standing in for "as fast as
     *    possible".
     *  - **Registration must not throw out of here.** This ran on the main thread
     *    inside onStartCommand, so a SecurityException killed the whole process after
     *    the writer thread had already opened the log. The result was eight session
     *    files, six of them zero bytes. A sensor we cannot register is a logged
     *    capture error, like every other kind of data loss.
     */
    private fun registerSensor(type: Int, handler: Handler): Boolean {
        val sensor = sensorManager.getDefaultSensor(type)
        if (sensor == null) {
            recordError(CaptureErrorKind.SENSOR_UNAVAILABLE, "sensor type $type not present")
            return false
        }

        // minDelay is microseconds between samples at the sensor's maximum rate.
        // Zero means event-driven rather than streaming, in which case the slowest
        // normal delay is the honest request.
        val periodUs = if (sensor.minDelay > 0) sensor.minDelay else SensorManager.SENSOR_DELAY_GAME

        // Batching only does anything where the sensor has a hardware FIFO. The Note
        // 10's gyro reports fifoMaxEventCount = 0, so its samples arrive one at a time
        // with no buffer to absorb a scheduling stall - which is why the writer thread
        // must never block.
        val batchUs = if (sensor.fifoMaxEventCount > 0) BATCH_LATENCY_US else 0

        return try {
            val ok = sensorManager.registerListener(this, sensor, periodUs, batchUs, handler)
            if (!ok) {
                recordError(
                    CaptureErrorKind.SENSOR_UNAVAILABLE,
                    "${sensor.stringType} refused registration at ${periodUs}us",
                )
            }
            ok
        } catch (e: SecurityException) {
            recordError(
                CaptureErrorKind.SENSOR_UNAVAILABLE,
                "${sensor.stringType} denied at ${periodUs}us: ${e.message}",
            )
            false
        } catch (e: Exception) {
            recordError(
                CaptureErrorKind.SENSOR_UNAVAILABLE,
                "${sensor.stringType} failed to register: ${e.message}",
            )
            false
        }
    }

    private fun recordError(kind: CaptureErrorKind, detail: String) {
        Log.e(TAG, "$kind: $detail")
        queue.offer(LogRecord.CaptureError(SystemClock.elapsedRealtimeNanos(), kind, detail))
    }

    @SuppressLint("MissingPermission")
    private fun registerGnss(worker: HandlerThread, handler: Handler) {
        try {
            locationManager.registerGnssStatusCallback(statusCallback, handler)
            requestFixes(LocationManager.GPS_PROVIDER, gnssListener, worker, handler, GNSS_INTERVAL_MS)
        } catch (e: SecurityException) {
            recordError(CaptureErrorKind.GNSS_UNAVAILABLE, "location permission: ${e.message}")
        }

        // The second stream (ADR 0014). Best-effort in every direction: a device
        // without it, or a refusal, costs the comparison and nothing else — the GNSS
        // stream above is still the one the whole pipeline reads.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            try {
                requestFixes(LocationManager.FUSED_PROVIDER, fusedListener, worker, handler, FUSED_INTERVAL_MS)
            } catch (e: SecurityException) {
                recordError(CaptureErrorKind.GNSS_UNAVAILABLE, "fused permission: ${e.message}")
            } catch (e: IllegalArgumentException) {
                recordError(CaptureErrorKind.GNSS_UNAVAILABLE, "no fused provider: ${e.message}")
            }
        }

        // See CapabilityProbe.registerMeasurements for why these three branches
        // exist: API 31 added setFullTracking, API 33 added setIntervalMillis, and the
        // Note 10 sits at 31.
        try {
            when {
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU ->
                    locationManager.registerGnssMeasurementsCallback(
                        GnssMeasurementRequest.Builder()
                            .setFullTracking(true)
                            .setIntervalMillis(0)
                            .build(),
                        { it.run() },
                        measurementCallback,
                    )

                Build.VERSION.SDK_INT >= Build.VERSION_CODES.S ->
                    locationManager.registerGnssMeasurementsCallback(
                        GnssMeasurementRequest.Builder().setFullTracking(true).build(),
                        { it.run() },
                        measurementCallback,
                    )

                else -> {
                    @Suppress("DEPRECATION")
                    locationManager.registerGnssMeasurementsCallback(
                        measurementCallback, handler,
                    )
                }
            }
        } catch (e: Exception) {
            recordError(CaptureErrorKind.GNSS_UNAVAILABLE, "raw measurements unavailable: ${e.message}")
        }
    }

    /**
     * Ask a provider for fixes as fast as it will give them.
     *
     * API 31 added a `LocationRequest` overload, and it is worth using rather than the
     * old `minTime = 0`: it states the quality we want explicitly, and it asks for
     * 100 ms. The Note 10's GNSS engine answers at 1 Hz regardless — but *whether* a
     * higher request keeps the engine out of duty cycling is one of the three
     * candidates in docs/17-first-trackday-rca.html §4, and this is what lets the next
     * ride answer it. The pre-31 path is the old call unchanged.
     */
    @SuppressLint("MissingPermission")
    private fun requestFixes(
        provider: String,
        listener: LocationListener,
        worker: HandlerThread,
        handler: Handler,
        intervalMs: Long,
    ) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            locationManager.requestLocationUpdates(
                provider,
                LocationRequest.Builder(intervalMs)
                    .setMinUpdateIntervalMillis(0L)
                    .setQuality(LocationRequest.QUALITY_HIGH_ACCURACY)
                    .build(),
                { it.run() },
                listener,
            )
        } else {
            locationManager.requestLocationUpdates(provider, 0L, 0f, listener, worker.looper)
        }
        Log.i(TAG, "requested $provider at ${intervalMs}ms")
    }

    private val gnssListener = LocationListener { location -> recordFix(location, FixProvider.GNSS) }

    private val fusedListener =
        LocationListener { location -> recordFix(location, FixProvider.FUSED) }

    private val fixCounts = java.util.concurrent.ConcurrentHashMap<FixProvider, java.util.concurrent.atomic.AtomicInteger>()

    private fun recordFix(location: android.location.Location, provider: FixProvider) {
        val n = fixCounts.computeIfAbsent(provider) { java.util.concurrent.atomic.AtomicInteger() }
            .incrementAndGet()
        // The first fix from each provider, named. A second stream that silently
        // delivers nothing is the failure this whole change exists to avoid.
        if (n == 1) Log.i(TAG, "first fix from $provider")
        queue.offer(
            LogRecord.GnssFix(
                tNanos = location.elapsedRealtimeNanos,
                latDeg = location.latitude,
                lonDeg = location.longitude,
                altM = location.altitude,
                // hasSpeed()/hasBearing() are checked because Android returns 0.0f for
                // an absent channel, so "unknown" would be logged as "stationary" —
                // exactly the nullable-double-pretending-to-be-a-value that
                // docs/00-principles.html P4 forbids. 210 fixes in one Aruani session
                // carried no bearing at all (docs/17 §F4).
                speedMps = if (location.hasSpeed()) location.speed else Float.NaN,
                bearingDeg = if (location.hasBearing()) location.bearing else Float.NaN,
                horizontalAccuracyM = location.accuracy,
                speedAccuracyMps =
                    if (location.hasSpeedAccuracy()) location.speedAccuracyMetersPerSecond else -1f,
                bearingAccuracyDeg =
                    if (location.hasBearingAccuracy()) location.bearingAccuracyDegrees else -1f,
                verticalAccuracyM =
                    if (location.hasVerticalAccuracy()) location.verticalAccuracyMeters else -1f,
                satellitesUsed = location.extras?.getInt("satellites", 0) ?: 0,
                provider = provider,
            ),
        )
    }

    /**
     * Where every satellite is in the sky, once per epoch.
     *
     * The receiver has already solved this from its own ephemeris, so logging azimuth
     * and elevation is far cheaper than decoding navigation messages ourselves — and it
     * is the piece that turns carrier phase into a velocity rather than a number.
     */
    private val statusCallback = object : android.location.GnssStatus.Callback() {
        override fun onSatelliteStatusChanged(status: android.location.GnssStatus) {
            val satellites = ArrayList<LogRecord.GnssSatellite>(status.satelliteCount)
            for (i in 0 until status.satelliteCount) {
                satellites += LogRecord.GnssSatellite(
                    constellation = status.getConstellationType(i),
                    svid = status.getSvid(i),
                    azimuthDeg = status.getAzimuthDegrees(i),
                    elevationDeg = status.getElevationDegrees(i),
                    cn0DbHz = status.getCn0DbHz(i),
                    usedInFix = status.usedInFix(i),
                    hasEphemeris = status.hasEphemerisData(i),
                    hasAlmanac = status.hasAlmanacData(i),
                )
            }
            queue.offer(LogRecord.GnssStatus(SystemClock.elapsedRealtimeNanos(), satellites))
        }
    }

    private val measurementCallback = object : GnssMeasurementsEvent.Callback() {
        override fun onGnssMeasurementsReceived(event: GnssMeasurementsEvent) {
            // The GNSS clock runs on its own timebase. Only elapsedRealtimeNanos puts
            // measurements on the same clock as the IMU, which is the whole point.
            val clock = event.clock
            val tNanos = if (clock.hasElapsedRealtimeNanos()) {
                clock.elapsedRealtimeNanos
            } else {
                SystemClock.elapsedRealtimeNanos()
            }

            // The clock, once per epoch. Without it the phase measurements below cannot
            // be aligned, and the discontinuity count is the only warning that the
            // receiver's clock jumped and phase is no longer continuous across it.
            var present = 0
            if (clock.hasFullBiasNanos()) present = present or LogRecord.GnssClock.HAS_FULL_BIAS
            if (clock.hasBiasNanos()) present = present or LogRecord.GnssClock.HAS_BIAS
            if (clock.hasDriftNanosPerSecond()) present = present or LogRecord.GnssClock.HAS_DRIFT
            if (clock.hasLeapSecond()) present = present or LogRecord.GnssClock.HAS_LEAP_SECOND
            queue.offer(
                LogRecord.GnssClock(
                    tNanos = tNanos,
                    timeNanos = clock.timeNanos,
                    fullBiasNanos = if (clock.hasFullBiasNanos()) clock.fullBiasNanos else 0L,
                    biasNanos = if (clock.hasBiasNanos()) clock.biasNanos else 0.0,
                    driftNanosPerSecond =
                        if (clock.hasDriftNanosPerSecond()) clock.driftNanosPerSecond else 0.0,
                    hardwareClockDiscontinuityCount = clock.hardwareClockDiscontinuityCount,
                    leapSecond = if (clock.hasLeapSecond()) clock.leapSecond else 0,
                    presentFields = present,
                ),
            )

            for (m in event.measurements) {
                queue.offer(
                    LogRecord.GnssMeasurement(
                        tNanos = tNanos,
                        constellation = m.constellationType,
                        svid = m.svid,
                        cn0DbHz = m.cn0DbHz.toFloat(),
                        pseudorangeRateMps = m.pseudorangeRateMetersPerSecond,
                        pseudorangeRateUncertaintyMps =
                            m.pseudorangeRateUncertaintyMetersPerSecond.toFloat(),
                        accumulatedDeltaRangeM = m.accumulatedDeltaRangeMeters,
                        adrState = m.accumulatedDeltaRangeState,
                        carrierFrequencyHz =
                            if (m.hasCarrierFrequencyHz()) m.carrierFrequencyHz else 0f,
                    ),
                )
            }
        }
    }

    override fun onSensorChanged(event: SensorEvent) {
        val t = event.timestamp
        val v = event.values
        val record = when (event.sensor.type) {
            Sensor.TYPE_ACCELEROMETER -> LogRecord.Accel(t, v[0], v[1], v[2])
            Sensor.TYPE_GYROSCOPE -> LogRecord.Gyro(t, v[0], v[1], v[2])
            Sensor.TYPE_MAGNETIC_FIELD -> LogRecord.Mag(t, v[0], v[1], v[2])
            Sensor.TYPE_PRESSURE -> LogRecord.Baro(t, v[0])
            else -> return
        }
        queue.offer(record)
    }

    override fun onAccuracyChanged(sensor: Sensor?, accuracy: Int) = Unit

    private fun writerLoop(file: File, manifest: SessionManifest) {
        val batch = ArrayList<LogRecord>(BATCH_SIZE)
        var lastFlush = SystemClock.elapsedRealtime()
        var lastThermal = 0L

        try {
            LogWriter.create(file).use { writer ->
                writer.writeManifest(manifest.toJson())

                while (running.get() || queue.size() > 0) {
                    batch.clear()
                    val n = queue.drainTo(batch, BATCH_SIZE)

                    for (i in 0 until n) {
                        write(writer, batch[i])
                    }

                    // Any overrun becomes a record in the log itself, so the summary
                    // reports it even if the app never gets a chance to.
                    val dropped = queue.resetDropped()
                    if (dropped > 0) {
                        writer.writeCaptureError(
                            SystemClock.elapsedRealtimeNanos(),
                            CaptureErrorKind.BUFFER_OVERRUN,
                            "queue full, dropped $dropped records",
                        )
                    }

                    val now = SystemClock.elapsedRealtime()
                    if (now - lastThermal > THERMAL_INTERVAL_MS) {
                        lastThermal = now
                        writer.writeThermal(
                            SystemClock.elapsedRealtimeNanos(),
                            powerManager.currentThermalStatus,
                            thermalHeadroom(),
                        )
                    }

                    // Bounded flush interval bounds what a crash can lose.
                    if (now - lastFlush > FLUSH_INTERVAL_MS) {
                        writer.flush()
                        lastFlush = now
                    }
                }

                writer.writeMarker(SystemClock.elapsedRealtimeNanos(), MarkerKind.SESSION_END, "")
            }
        } catch (e: Exception) {
            // A dead writer is the end of the session, not an event inside it. On
            // 2026-10-29 this caught an 8 KiB frame limit, logged, and returned — and
            // the service went on for sixty-eight minutes holding a wake lock and a
            // notification that said "Recording" over a file nothing was writing to.
            // Logging a fault nobody is reading is the same as hiding it.
            Log.e(TAG, "writer failed", e)
            val why = "${e.javaClass.simpleName}: ${e.message ?: "no detail"}"
            writerFailure.set(why)
            lastWriterFailure = why
            stopBecauseWriterDied()
        }
    }

    /**
     * Ends the capture from the writer thread, which is where the failure is noticed.
     *
     * [stopCapture] joins this very thread, so it cannot run here. The service's own
     * main thread does it, through the same stop path a rider's tap takes.
     */
    private fun stopBecauseWriterDied() {
        Handler(mainLooper).post {
            stopCapture()
            // A separate, dismissible notification rather than an edit of the ongoing
            // one, which stopCapture has just removed. The phone is in a pocket and
            // the rider is on track: this is the only way they find out today's
            // session is not being recorded before they get back and look.
            getSystemService(NotificationManager::class.java).notify(
                FAILURE_NOTIFICATION_ID,
                Notification.Builder(this, CHANNEL_ID)
                    .setContentTitle("Capture stopped — nothing is being recorded")
                    .setContentText(writerFailure.get() ?: "the writer stopped")
                    .setStyle(
                        Notification.BigTextStyle()
                            .bigText(writerFailure.get() ?: "the writer stopped"),
                    )
                    .setSmallIcon(android.R.drawable.stat_notify_error)
                    .setAutoCancel(true)
                    .build(),
            )
        }
    }

    /**
     * How close the phone is to throttling, 0..1, or NaN when the platform will not say.
     *
     * NaN rather than a number: a fabricated 0.0 reads as "about to throttle" and a
     * fabricated 1.0 as "plenty of room", and both would be a guess dressed as a
     * measurement. The reader already treats a missing value as missing.
     */
    private fun thermalHeadroom(): Float =
        // API 30, and minSdk is 29. The guard wraps the call itself so lint can verify
        // it — the last time an unguarded API slipped through here it killed the process
        // on the primary device (docs/16-what-we-measured.html).
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { powerManager.getThermalHeadroom(THERMAL_FORECAST_SECONDS) }
                .getOrDefault(Float.NaN)
        } else {
            Float.NaN
        }

    private fun write(writer: LogWriter, record: LogRecord) {
        when (record) {
            is LogRecord.Accel -> writer.writeAccel(record.tNanos, record.xMps2, record.yMps2, record.zMps2)
            is LogRecord.Gyro -> writer.writeGyro(record.tNanos, record.xRadps, record.yRadps, record.zRadps)
            is LogRecord.Mag -> writer.writeMag(record.tNanos, record.xUt, record.yUt, record.zUt)
            is LogRecord.Baro -> writer.writeBaro(record.tNanos, record.pressureHpa)
            is LogRecord.GnssFix -> writer.writeGnssFix(
                record.tNanos, record.latDeg, record.lonDeg, record.altM,
                record.speedMps, record.bearingDeg, record.horizontalAccuracyM,
                record.speedAccuracyMps, record.bearingAccuracyDeg,
                record.verticalAccuracyM, record.satellitesUsed, record.provider,
            )
            is LogRecord.GnssMeasurement -> writer.writeGnssMeasurement(
                record.tNanos, record.constellation, record.svid, record.cn0DbHz,
                record.pseudorangeRateMps, record.pseudorangeRateUncertaintyMps,
                record.accumulatedDeltaRangeM, record.adrState, record.carrierFrequencyHz,
            )
            is LogRecord.Thermal ->
                writer.writeThermal(record.tNanos, record.status, record.headroom ?: Float.NaN)
            is LogRecord.GnssStatus -> writer.writeGnssStatus(record.tNanos, record.satellites)
            is LogRecord.GnssClock -> writer.writeGnssClock(
                record.tNanos, record.timeNanos, record.fullBiasNanos, record.biasNanos,
                record.driftNanosPerSecond, record.hardwareClockDiscontinuityCount,
                record.leapSecond, record.presentFields,
            )
            is LogRecord.Marker -> writer.writeMarker(record.tNanos, record.kind, record.note)
            is LogRecord.CaptureError ->
                writer.writeCaptureError(record.tNanos, record.kind, record.detail)
            is LogRecord.Manifest, is LogRecord.Unknown -> Unit
        }
    }

    private fun stopCapture() {
        if (!running.compareAndSet(true, false)) return
        captureStartElapsedNanos = 0L
        sensorManager.unregisterListener(this)
        runCatching { locationManager.removeUpdates(gnssListener) }
        runCatching { locationManager.removeUpdates(fusedListener) }
        runCatching { locationManager.unregisterGnssMeasurementsCallback(measurementCallback) }
        runCatching { locationManager.unregisterGnssStatusCallback(statusCallback) }
        writerThread?.join(WRITER_JOIN_MS)
        sensorThread?.quitSafely()
        wakeLock?.takeIf { it.isHeld }?.release()
        wakeLock = null
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            stopForeground(STOP_FOREGROUND_REMOVE)
        } else {
            @Suppress("DEPRECATION")
            stopForeground(true)
        }
        stopSelf()
    }

    override fun onDestroy() {
        stopCapture()
        super.onDestroy()
    }

    override fun onBind(intent: Intent?): IBinder? = null

    /** Null when no usable device profile was supplied — the caller must then abort. */
    private fun buildManifest(
        sessionId: String,
        profileJson: String?,
        intent: Intent?,
    ): SessionManifest? {
        val profile = profileJson?.let {
            runCatching {
                DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), it)
            }.getOrNull()
        } ?: return null

        return SessionManifest(
            sessionId = sessionId,
            startedAtEpochMs = System.currentTimeMillis(),
            startedAtElapsedNanos = startElapsedNanos,
            appVersion = BuildConfig.VERSION_NAME,
            trackName = intent?.getStringExtra(EXTRA_TRACK_NAME),
            vehicleId = intent?.getStringExtra(EXTRA_VEHICLE_ID),
            mountNote = intent?.getStringExtra(EXTRA_MOUNT_NOTE).orEmpty(),
            deviceProfile = profile,
        )
    }

    private fun createNotificationChannel() {
        val manager = getSystemService(NotificationManager::class.java)
        manager.createNotificationChannel(
            NotificationChannel(
                CHANNEL_ID, "Session capture", NotificationManager.IMPORTANCE_LOW,
            ).apply { description = "Shown while a session is being recorded." },
        )
    }

    /**
     * The notification, which carries the only stop control that is always reachable.
     *
     * The service is not exported, the activity can be swiped away, and a foreground
     * service survives both — so without an action here a capture that has lost its
     * screen can only be ended by force-stopping the app from Settings. A rider who
     * has just come off track should not have to know that.
     */
    private fun buildNotification(text: String): Notification {
        val stop = PendingIntent.getService(
            this,
            0,
            Intent(this, CaptureService::class.java).setAction(ACTION_STOP),
            PendingIntent.FLAG_IMMUTABLE or PendingIntent.FLAG_UPDATE_CURRENT,
        )
        return Notification.Builder(this, CHANNEL_ID)
            .setContentTitle("trackday-buddy")
            .setContentText(text)
            .setSmallIcon(android.R.drawable.ic_menu_compass)
            .setOngoing(true)
            .addAction(
                Notification.Action.Builder(null, "Stop capture", stop).build(),
            )
            .build()
    }


    public companion object {
        private const val TAG = "CaptureService"
        private const val CHANNEL_ID = "capture"
        private const val NOTIFICATION_ID = 1

        /** Separate from [NOTIFICATION_ID] so stopping the service does not clear it. */
        private const val FAILURE_NOTIFICATION_ID = 2

        public const val ACTION_STOP: String = "com.trackdaybuddy.app.STOP"
        public const val EXTRA_DEVICE_PROFILE: String = "deviceProfile"
        public const val EXTRA_TRACK_NAME: String = "trackName"
        public const val EXTRA_VEHICLE_ID: String = "vehicleId"
        public const val EXTRA_MOUNT_NOTE: String = "mountNote"

        /**
         * When the current capture started, as `SystemClock.elapsedRealtimeNanos()`.
         *
         * Zero when no capture is running. Written here rather than in an Intent extra
         * because an Activity can be destroyed and recreated (rotation, memory reclaim)
         * while a capture is in progress, and a timer that restarts at zero while the
         * session is still recording is worse than no timer. A static field on the
         * Service survives the Activity lifecycle; it does not survive the process being
         * killed, but neither does the Service itself.
         */
        @Volatile public var captureStartElapsedNanos: Long = 0L
            private set

        /**
         * Why the last capture ended by itself, or null if none has.
         *
         * Here for the same reason as [captureStartElapsedNanos]: the screen that has
         * to report it may not exist at the moment the writer dies, and a failure the
         * rider never sees is the failure that cost a session on 2026-10-29.
         */
        @Volatile public var lastWriterFailure: String? = null
            internal set

        /** Batch sensor events in the FIFO rather than waking per sample. */
        private const val BATCH_LATENCY_US = 100_000

        private const val BATCH_SIZE = 2048
        /**
         * What we ask each provider for. What we get is the measurement (ADR 0014).
         *
         * GNSS is asked for 100 ms deliberately: whether a faster request keeps the
         * engine out of duty cycling is one of the three candidates in
         * docs/17-first-trackday-rca.html §4, and the Note 10 answering at 1 Hz anyway
         * is itself the answer to that one.
         *
         * The fused provider is asked for 1 Hz, not 100 ms, because it throttles. A
         * 50-second bench capture on 2026-11-02 asked it for 100 ms and received
         * nothing at all, while the system log showed its own engine reporting
         * "location delivery blocked - too fast". A stream we never receive measures
         * nothing.
         */
        private const val GNSS_INTERVAL_MS = 100L
        private const val FUSED_INTERVAL_MS = 1_000L

        private const val FLUSH_INTERVAL_MS = 1_000L
        private const val THERMAL_INTERVAL_MS = 10_000L

        /**
         * How far ahead to ask the platform to forecast thermal headroom.
         *
         * Zero means "right now". Ten seconds matches the sampling interval, so each
         * sample covers the gap to the next one rather than leaving it unobserved.
         */
        private const val THERMAL_FORECAST_SECONDS = 10
        private const val WRITER_JOIN_MS = 5_000L
        private const val MAX_SESSION_MS = 90 * 60 * 1000L
    }
}
