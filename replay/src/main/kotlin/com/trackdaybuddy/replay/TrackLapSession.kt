package com.trackdaybuddy.replay

import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.LogRecord
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.MarkerKind
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import kotlin.math.abs
import kotlin.math.hypot
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * Rides a real track's centreline, at a speed the corners allow.
 *
 * A circle is a fine model for checking arithmetic and a poor one for checking that lap
 * detection survives a real circuit — Aruani Grid has a hairpin of about 5 m radius and
 * a start/finish line on a curve, neither of which a circle ever produces. This rides
 * the geometry OSM actually has.
 *
 * **Still synthetic, and still forbidden from backing an accuracy claim** (P4). Speed
 * comes from a cornering limit rather than from a rider, there is no suspension, no
 * line choice and no mistakes. What it tests is whether the pipeline copes with the
 * *shape* of a real track.
 */
internal object TrackLapSession {

    /** Lateral acceleration a mid-pack trackday rider uses. Not a limit, a habit. */
    private const val LATERAL_G = 0.9

    private const val GRAVITY = 9.81

    /**
     * What a trackday rider actually uses on a kart circuit: about 80 km/h.
     *
     * Not a physical limit — 0.9 g over Aruani's longest straight would reach far more.
     * It is gearing, track width and a rider who wants to make the next corner, and
     * without it the simulation produces lap times that are right for reasons that are
     * wrong.
     */
    private const val MAX_SPEED_MPS = 22.0

    private const val GNSS_HZ = 1

    /**
     * How finely the motion is integrated, against the 1 Hz it is sampled at.
     *
     * The rider's speed changes by a factor of three around a kart lap, so stepping
     * once per sample would put the overshoot at every corner entry straight into the
     * lap time.
     */
    private const val INTEGRATION_HZ = 50

    fun write(
        target: File,
        track: TrackDefinition,
        laps: Int,
        seed: Int,
        gnssHz: Int = GNSS_HZ,
        /**
         * Standard deviation of position noise, metres.
         *
         * Zero makes a flattering test. The Note 10 reports an 8-24 m accuracy bucket
         * while moving, and noise does not cancel when distances are summed — it adds
         * length, because a random walk is longer than the line through it. Any claim
         * about how to measure distance has to survive it.
         */
        positionNoiseM: Double = 0.0,
        /**
         * An outage: no GNSS fix is written between these two times, in seconds from
         * the session's start. Null writes an unbroken stream.
         *
         * Here so a gap can be put somewhere chosen rather than somewhere convenient.
         * The rider's true lap times are known by construction in this generator, so
         * placing an outage **on** a start/finish crossing and then **between** two of
         * them measures what each costs, instead of reasoning about it. That is the
         * difference between a hypothesis about `LapDetector` and a result.
         */
        gapSeconds: ClosedFloatingPointRange<Double>? = null,
    ): Long {
        val centerline = track.centerline
        require(centerline.size >= 4) { "track has no usable centreline" }

        val frame = EnuFrame(GeoPoint(centerline[0].latDeg, centerline[0].lonDeg))
        val points = centerline.map { frame.toEnu(GeoPoint(it.latDeg, it.lonDeg)) }
        val lapLength = centerline.last().sM

        // Speed each point allows, from its own curvature: v = sqrt(a_lat / |k|).
        // Straights are capped rather than unbounded, and the result is smoothed both
        // ways so the rider is not asked to brake instantly at a corner entry.
        val raw = centerline.map { p ->
            val k = abs(p.curvaturePerM)
            if (k < 1e-6) MAX_SPEED_MPS else sqrt(LATERAL_G * GRAVITY / k).coerceAtMost(MAX_SPEED_MPS)
        }
        val speeds = smoothBothWays(raw, centerline.map { it.sM })

        val random = Random(seed)
        val t0 = 1_000_000_000L
        var tSeconds = 0.0
        var records = 0L

        LogWriter.create(target).use { w ->
            w.writeMarker(t0, MarkerKind.SESSION_START, "synthetic on ${track.name} - not a real ride")
            records++

            // Integrate the motion far finer than we sample it. Stepping distance by
            // speed * 1 s would make the rider overshoot every corner entry by however
            // far they were going when they reached it, which showed up as nearly a
            // second of lap-to-lap variation that had nothing to do with the detector.
            // Separating the two is the only way to know which one a spread came from.
            val integrationDt = 1.0 / INTEGRATION_HZ
            val sampleEvery = (INTEGRATION_HZ / gnssHz).coerceAtLeast(1)
            var step = 0L
            var distance = 0.0
            val total = lapLength * laps

            while (distance < total) {
                val along = distance % lapLength
                val i = indexAt(centerline.map { it.sM }, along)
                val next = (i + 1) % points.size
                val segment = centerline[next].sM - centerline[i].sM
                val f = if (segment <= 0.0) 0.0 else (along - centerline[i].sM) / segment
                val speed = speeds[i] + (speeds[next] - speeds[i]) * f

                if (step % sampleEvery == 0L) {
                    val east = points[i].x + (points[next].x - points[i].x) * f
                    val north = points[i].y + (points[next].y - points[i].y) * f
                    // Drawn before the gap is applied, and deliberately. Skipping the
                    // draw as well would shift the noise sequence for every later fix,
                    // so two runs differing only in *where* the gap is would also
                    // differ in the noise everywhere after it — and the comparison
                    // those two runs exist to make would be measuring the wrong thing.
                    val noisyEast = east + gaussian(random) * positionNoiseM
                    val noisyNorth = north + gaussian(random) * positionNoiseM
                    if (gapSeconds != null && tSeconds in gapSeconds) {
                        // Burn exactly the draws a written fix would have made. Without
                        // this the gap's *position* changes the noise everywhere after
                        // it, and two runs that differ only in where the outage falls
                        // would differ in the noise too — measuring the wrong thing.
                        // Mirrors the calls below; `a gap late in the session leaves
                        // every lap time untouched` in TrackLapGapTest proves it still
                        // does.
                        listOf(4f, 6f, 6f, 8f, 8f, 12f).random(random)
                        random.nextDouble(-0.1, 0.3)
                        random.nextInt(18, 32)
                        repeat(10) { random.nextDouble(-5.0, 8.0) }
                        tSeconds += integrationDt
                        distance += speed * integrationDt
                        step++
                        continue
                    }
                    val geo = frame.toGeo(
                        com.trackdaybuddy.core.geo.Vec3(noisyEast, noisyNorth, 0.0),
                    )
                    val heading = Math.toDegrees(
                        kotlin.math.atan2(points[next].x - points[i].x, points[next].y - points[i].y),
                    )
                    val tNanos = t0 + (tSeconds * 1e9).toLong()

                    w.writeGnssFix(
                        tNanos = tNanos,
                        latDeg = geo.latDeg,
                        lonDeg = geo.lonDeg,
                        altM = 900.0,
                        speedMps = speed.toFloat(),
                        bearingDeg = ((heading + 360.0) % 360.0).toFloat(),
                        // The quantised ladder the Note 10 reports, not a smooth number.
                        horizontalAccuracyM = listOf(4f, 6f, 6f, 8f, 8f, 12f).random(random),
                        speedAccuracyMps = (0.4 + random.nextDouble(-0.1, 0.3)).toFloat(),
                        bearingAccuracyDeg = 10f,
                        verticalAccuracyM = 3f,
                        satellitesUsed = random.nextInt(18, 32),
                        provider = FixProvider.GNSS,
                    )
                    records++

                    w.writeGnssClock(
                        tNanos = tNanos,
                        timeNanos = (tSeconds * 1e9).toLong(),
                        fullBiasNanos = -1_300_000_000_000_000_000L,
                        biasNanos = 0.5,
                        driftNanosPerSecond = -9.0,
                        hardwareClockDiscontinuityCount = 0,
                        leapSecond = 18,
                        presentFields = LogRecord.GnssClock.HAS_FULL_BIAS or
                            LogRecord.GnssClock.HAS_BIAS or LogRecord.GnssClock.HAS_DRIFT,
                    )
                    records++

                    w.writeGnssStatus(
                        tNanos = tNanos,
                        satellites = (1..10).map { sv ->
                            LogRecord.GnssSatellite(
                                constellation = when (sv % 3) { 0 -> 6; 1 -> 1; else -> 3 },
                                svid = sv,
                                azimuthDeg = ((sv * 36.0 + tSeconds * 0.004) % 360.0).toFloat(),
                                elevationDeg = (12.0 + sv * 7.0).toFloat(),
                                cn0DbHz = (36.0 + random.nextDouble(-5.0, 8.0)).toFloat(),
                                usedInFix = sv <= 8,
                                hasEphemeris = true,
                                hasAlmanac = true,
                            )
                        },
                    )
                    records++
                }

                distance += speed * integrationDt
                tSeconds += integrationDt
                step++
            }

            w.writeThermal(t0 + (tSeconds * 1e9).toLong(), 0, 0.62f)
            w.writeMarker(t0 + (tSeconds * 1e9).toLong(), MarkerKind.SESSION_END, "")
            records += 2
        }
        return records
    }

    /**
     * A rider cannot change speed instantly, so a corner's limit has to reach back into
     * the straight before it as braking and forward as drive.
     *
     * Two passes over the same longitudinal limit — backwards for braking, forwards for
     * acceleration — which is the standard way to turn a per-corner speed limit into a
     * speed a vehicle could actually hold.
     */
    private fun smoothBothWays(limits: List<Double>, distances: List<Double>): List<Double> {
        val longitudinal = LATERAL_G * GRAVITY
        val v = limits.toDoubleArray()
        for (pass in 0 until 2) {
            for (i in v.indices.reversed()) {
                val next = (i + 1) % v.size
                val ds = abs(distances[next] - distances[i]).coerceAtLeast(0.5)
                v[i] = minOf(v[i], sqrt(v[next] * v[next] + 2 * longitudinal * ds))
            }
            for (i in v.indices) {
                val previous = (i - 1 + v.size) % v.size
                val ds = abs(distances[i] - distances[previous]).coerceAtLeast(0.5)
                v[i] = minOf(v[i], sqrt(v[previous] * v[previous] + 2 * longitudinal * ds))
            }
        }
        return v.toList()
    }

    /** Box-Muller, so the noise is actually Gaussian rather than merely random. */
    private fun gaussian(random: Random): Double {
        val u1 = random.nextDouble().coerceAtLeast(1e-12)
        val u2 = random.nextDouble()
        return sqrt(-2.0 * kotlin.math.ln(u1)) * kotlin.math.cos(2.0 * Math.PI * u2)
    }

    private fun indexAt(distances: List<Double>, along: Double): Int {
        val i = distances.indexOfFirst { it > along }
        return if (i <= 0) 0 else i - 1
    }

    @Suppress("unused")
    private fun distance(a: GeoPoint, b: GeoPoint): Double =
        hypot((a.latDeg - b.latDeg) * 111_320, (a.lonDeg - b.lonDeg) * 111_320)
}
