package com.trackdaybuddy.core.session

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.gnss.FixQuality
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.metric.MetricExposure
import com.trackdaybuddy.core.metric.SuppressionReason
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * What a ride contained, with no laps to hang it on.
 *
 * The arithmetic is checked against rides whose answer is known by construction,
 * because the whole argument for shipping these figures while the corner table stays
 * suppressed (ADR 0010) is that they are checkable. A test that only asserted they
 * were non-null would be making the opposite case.
 */
class SessionDigestTest {

    private val frame = EnuFrame(GeoPoint(12.9716, 77.5946))

    @Test
    fun `a constant speed for a known time gives the distance it must have covered`() {
        // 20 m/s for 100 s is 2 km, and there is no arithmetic that makes it anything
        // else. This is the figure a rider checks against an odometer.
        val digest = SessionDigest.of(straight(seconds = 100, speedMps = 20.0))
        val distance = digest.distanceM as Metric.Known

        assertEquals(2_000.0, distance.value, 1.0)
    }

    @Test
    fun `distance carries the receiver's own position error, not a guess`() {
        // The distance is the sum of the chords between positions, so its uncertainty is
        // the position channel's and not the speed channel's. It was the speed
        // channel's until 2026-11-06, when the chord became the primary figure — at
        // which point reporting a speed-accuracy sigma would have been the uncertainty
        // of a quantity no longer being returned.
        //
        // 5 m of horizontal accuracy at each end gives sqrt(5^2 + 5^2) = 7.07 m per
        // chord, and 100 chords summed in quadrature give 7.07 * 10 = 70.7 m on 2 km.
        // Deliberately not a tight band: adjacent chords share an endpoint, so the real
        // spread is smaller than this and the figure is the conservative one. See
        // PathLength for what it does and does not express — in particular that it says
        // nothing about the systematic inflation position noise puts into a summed path.
        val digest = SessionDigest.of(straight(seconds = 100, speedMps = 20.0))
        val distance = digest.distanceM as Metric.Known

        assertEquals(70.7, distance.uncertainty, 0.1)
        assertTrue(
            distance.uncertainty > 0.0,
            "a distance with no uncertainty is a guess dressed as a measurement",
        )
    }

    @Test
    fun `an isolated spurious fix does not become the top speed`() {
        // The maximum of a noisy series is biased upward by construction: it selects
        // the sample whose error was most positive. One bad fix must not become the
        // headline number of a session, so the top speed comes off a 3-sample median.
        val fixes = straight(seconds = 60, speedMps = 20.0).toMutableList()
        fixes[30] = fixes[30].copy(speedMps = 95.0)

        val top = SessionDigest.of(fixes).topSpeedMps as Metric.Known
        assertTrue(top.value < 25.0, "a single 95 m/s spike became the top speed: ${top.value}")
    }

    @Test
    fun `a sustained top speed survives the median`() {
        // The filter must not flatten a real one. Three seconds at 30 m/s is a
        // straight, not a glitch.
        val fixes = straight(seconds = 60, speedMps = 20.0).toMutableList()
        for (i in 30..33) fixes[i] = fixes[i].copy(speedMps = 30.0)

        val top = SessionDigest.of(fixes).topSpeedMps as Metric.Known
        assertEquals(30.0, top.value, 0.5)
    }

    @Test
    fun `a bike standing still has no average speed, and says so`() {
        // Position noise walks a parked bike about. Reporting the resulting drift as
        // riding is the failure that gave RaceChrono a 32-second best lap over five
        // metres of travel, so the test is that we refuse rather than round down.
        val digest = SessionDigest.of(straight(seconds = 60, speedMps = 0.05, speedAccuracy = 0.4))

        val average = digest.meanMovingSpeedMps
        assertTrue(average is Metric.Suppressed, "a parked bike was given an average speed")
        assertEquals(SuppressionReason.NOT_ENOUGH_DATA, (average as Metric.Suppressed).reason)
    }

    @Test
    fun `braking is found and reported as a positive deceleration`() {
        // 20 m/s to 10 m/s over two seconds is 5 m/s². Reported positive, because a
        // rider asks how hard they braked and not how negative their acceleration was.
        val fixes = straight(seconds = 20, speedMps = 20.0).toMutableList()
        fixes[10] = fixes[10].copy(speedMps = 15.0)
        fixes[11] = fixes[11].copy(speedMps = 10.0)

        val braking = SessionDigest.of(fixes).hardestBrakingMps2 as Metric.Known
        assertEquals(5.0, braking.value, 0.6)
    }

    @Test
    fun `a rate is not taken across a dropout`() {
        // Forty seconds either side of a gap divided into a speed change is not a
        // braking event, it is two unrelated moments subtracted. At 1 Hz the figure
        // would look small and plausible, which is worse than looking wrong.
        val before = straight(seconds = 10, speedMps = 30.0)
        val after = straight(
            seconds = 10,
            speedMps = 2.0,
            startNanos = before.last().tNanos + 40_000_000_000L,
        )

        val braking = SessionDigest.of(before + after).hardestBrakingMps2
        assertTrue(
            braking is Metric.Suppressed,
            "a 40-second gap was differentiated into a braking event",
        )
    }

    @Test
    fun `a slow wobble is not reported as hard cornering`() {
        // Below MIN_BEARING_SPEED_MPS the reported direction of travel is mostly
        // noise. Dividing it by a one-second interval manufactures a cornering figure
        // out of nothing, which is exactly the kind of number this project exists not
        // to print.
        val fixes = straight(seconds = 40, speedMps = 1.5).mapIndexed { i, fix ->
            fix.copy(bearingDeg = if (i % 2 == 0) 10.0 else 80.0, bearingAccuracyDeg = 12.0)
        }

        val lateral = SessionDigest.of(fixes).peakLateralMps2
        assertTrue(lateral is Metric.Suppressed, "a 1.5 m/s wobble became a cornering figure")
    }

    @Test
    fun `a figure whose error bar swallowed it is withheld`() {
        // At 1 Hz with a bearing accurate to 15 degrees, the turn rate is noise. The
        // digest must not print "0.2 g" with a tolerance of 1.5 g beside it, because
        // a rider reads the first number and not the second.
        val fixes = straight(seconds = 40, speedMps = 12.0).mapIndexed { i, fix ->
            fix.copy(bearingDeg = 90.0 + i * 0.7, bearingAccuracyDeg = 15.0)
        }

        val lateral = SessionDigest.of(fixes).peakLateralMps2
        assertTrue(lateral is Metric.Suppressed, "a figure smaller than its own error was shown")
        assertEquals(SuppressionReason.UNCERTAIN, (lateral as Metric.Suppressed).reason)
    }

    @Test
    fun `the cornering figure is computed and then withheld, because it is not an observation`() {
        // ADR 0013. 20 m/s round a 100 m radius is 4 m/s², and the arithmetic is right
        // — but it is a derivative of a derivative, built on a bearing channel the
        // receiver often does not supply, so it is not an observation and does not
        // ship. The figure that reached a rider at Aruani was 2.65 g (17 F5).
        val digest = SessionDigest.of(circle(radiusM = 100.0, speedMps = 20.0, seconds = 40))
        val lateral = digest.peakLateralMps2

        assertTrue(lateral is Metric.Suppressed, "lateral acceleration reached a rider: $lateral")
        assertEquals(SuppressionReason.NOT_VALIDATED, (lateral as Metric.Suppressed).reason)
    }

    @Test
    fun `with the exposure open the cornering figure is shown, at the arithmetic's value`() {
        val digest = SessionDigest.of(
            circle(radiusM = 100.0, speedMps = 20.0, seconds = 40),
            null,
            MetricExposure.SHOW_UNVALIDATED,
        )
        val lateral = digest.peakLateralMps2 as Metric.Known

        // v^2/r = 400/100 = 4 m/s^2. Under strict this is suppressed, so this pins the
        // arithmetic directly for the first time.
        assertEquals(4.0, lateral.value, 0.4)
    }

    @Test
    fun `no exposure setting can show a value over the physical ceiling`() {
        // 900/58 = 15.5 m/s^2 is 1.59 g. Opening the gate waives NOT_VALIDATED only;
        // the ceiling is a claim about the ride, and it still wins.
        val over = SessionDigest.of(
            circle(radiusM = 58.0, speedMps = 30.0, seconds = 40),
            null,
            MetricExposure.SHOW_UNVALIDATED,
        ).peakLateralMps2

        assertEquals(
            SuppressionReason.ABOVE_PHYSICAL_LIMIT,
            (over as Metric.Suppressed).reason,
            "the open gate let an impossible 1.59 g through",
        )
    }

    @Test
    fun `the six observations do not depend on the exposure`() {
        val fixes = circle(radiusM = 100.0, speedMps = 20.0, seconds = 40)
        val strict = SessionDigest.of(fixes)
        val open = SessionDigest.of(fixes, null, MetricExposure.SHOW_UNVALIDATED)

        assertEquals(strict.distanceM, open.distanceM)
        assertEquals(strict.movingSeconds, open.movingSeconds)
        assertEquals(strict.topSpeedMps, open.topSpeedMps)
        assertEquals(strict.meanMovingSpeedMps, open.meanMovingSpeedMps)
        assertEquals(strict.hardestBrakingMps2, open.hardestBrakingMps2)
        assertEquals(strict.hardestAccelerationMps2, open.hardestAccelerationMps2)
    }

    @Test
    fun `the physical ceiling brackets the cornering arithmetic from both sides`() {
        // The arithmetic can no longer be read off the metric, because the metric is
        // suppressed either way — so it is pinned by *which* suppression comes back.
        // 900/64 = 14.1 m/s² is 1.44 g, under the ceiling; 900/58 = 15.5 m/s² is
        // 1.59 g, over it. Two circles whose geometric answers straddle 1.5 g by 5 %
        // therefore pin v²/r to within 5 % without showing anybody the number.
        val under = SessionDigest.of(circle(radiusM = 64.0, speedMps = 30.0, seconds = 40))
            .peakLateralMps2 as Metric.Suppressed
        val over = SessionDigest.of(circle(radiusM = 58.0, speedMps = 30.0, seconds = 40))
            .peakLateralMps2 as Metric.Suppressed

        assertEquals(
            SuppressionReason.NOT_VALIDATED,
            under.reason,
            "1.44 g was called impossible, so the turn rate is over-reading",
        )
        assertEquals(
            SuppressionReason.ABOVE_PHYSICAL_LIMIT,
            over.reason,
            "1.59 g passed the ceiling, so the turn rate is under-reading",
        )
    }

    @Test
    fun `an impossible braking figure is refused by name, and the name says the ceiling`() {
        // Guard 2 of ADR 0013, and the point of it: braking is an observation and does
        // ship, so the ceiling is the only thing between a broken speed channel and a
        // rider reading 1.8 g off his debrief. 40 m/s to 22 m/s in one second is
        // -18 m/s², which no motorcycle does.
        val fixes = straight(seconds = 10, speedMps = 30.0).mapIndexed { i, fix ->
            when (i) {
                4 -> fix.copy(speedMps = 40.0)
                5 -> fix.copy(speedMps = 22.0)
                else -> fix
            }
        }

        val braking = SessionDigest.of(fixes).hardestBrakingMps2
        assertTrue(braking is Metric.Suppressed, "1.8 g of braking was printed: $braking")
        val suppressed = braking as Metric.Suppressed
        assertEquals(SuppressionReason.ABOVE_PHYSICAL_LIMIT, suppressed.reason)
        assertTrue(
            suppressed.detail.contains("1.5 g"),
            "the suppression does not say what the ceiling is: ${suppressed.detail}",
        )
    }

    @Test
    fun `braking a motorcycle can actually do is still shown`() {
        // The ceiling must not quietly swallow hard riding. 30 m/s to 22 m/s in a
        // second is -8 m/s², 0.82 g — a hard stop, and a real one.
        val fixes = straight(seconds = 10, speedMps = 30.0).mapIndexed { i, fix ->
            if (i >= 5) fix.copy(speedMps = 22.0) else fix
        }

        val braking = SessionDigest.of(fixes).hardestBrakingMps2 as Metric.Known
        assertTrue(abs(braking.value - 8.0) < 0.5, "0.82 g came back as ${braking.value} m/s²")
    }

    @Test
    fun `one fix is not a ride`() {
        val digest = SessionDigest.of(straight(seconds = 0, speedMps = 20.0))

        assertTrue(digest.distanceM is Metric.Suppressed)
        assertTrue(digest.notes.any { it.contains("two usable fixes") }, digest.notes.toString())
    }

    @Test
    fun `one lap out of a session is digested on its own`() {
        // The point of ADR 0010's second half: a rider who completes one lap has a
        // benchmark, and under the old wiring they were shown nothing until three.
        val fixes = straight(seconds = 120, speedMps = 20.0)
        val start = fixes[30].tNanos
        val end = fixes[60].tNanos

        val lap = SessionDigest.forSpan(fixes, start, end)
        val distance = lap.distanceM as Metric.Known

        assertEquals(600.0, distance.value, 25.0)
        assertTrue(lap.fixCount in 29..32, "the span picked up ${lap.fixCount} fixes")
    }

    @Test
    fun `every figure is either a number with an error or a sentence saying why not`() {
        // P4 as a type, checked on a real shape of digest rather than asserted in
        // prose. There is no third state and no nullable double.
        val digest = SessionDigest.of(straight(seconds = 30, speedMps = 18.0))
        val all = listOf(
            digest.distanceM,
            digest.topSpeedMps,
            digest.movingSeconds,
            digest.meanMovingSpeedMps,
            digest.hardestBrakingMps2,
            digest.hardestAccelerationMps2,
            digest.peakLateralMps2,
        )

        for (metric in all) {
            when (metric) {
                is Metric.Known -> assertTrue(
                    metric.uncertainty >= 0.0 && metric.uncertainty < abs(metric.value),
                    "$metric claims an uncertainty that is not smaller than its value",
                )
                is Metric.Suppressed -> assertTrue(
                    metric.reason.riderFacing.isNotBlank(),
                    "$metric suppresses without a sentence",
                )
            }
        }
    }

    /**
     * The digest says which method its distance came from as a fact, not a sentence.
     *
     * Until 2026-11-13 every digest carried "Distance and speed come from the
     * receiver's Doppler channel, not from differencing positions" — false since
     * 2026-11-06, and on the phone's debrief. The figures are built so the two methods
     * give different answers: a speed channel reading 10 m/s while the positions move
     * 20 m a second. The distance must be the chord, the method must say so, and no
     * note may name a method at all.
     */
    @Test
    fun `the digest names the method its distance actually used, and no note claims one`() {
        val fixes = (0..100).map { i ->
            fix(
                tNanos = i * 1_000_000_000L,
                north = 20.0 * i,
                east = 0.0,
                speedMps = 10.0,
                speedAccuracy = 0.2,
                bearingDeg = 0.0,
            )
        }
        val digest = SessionDigest.of(fixes)
        val distance = digest.distanceM as Metric.Known

        assertEquals(DistanceMethod.CHORD_SUM, digest.distanceMethod)
        val chord = (0 until fixes.size - 1).sumOf { PathLength.between(fixes[it], fixes[it + 1]) }
        assertEquals(chord, distance.value, 1e-9)
        assertEquals(2_000.0, distance.value, 1.0)
        assertTrue(
            abs(distance.value - PathLength.dopplerDistance(fixes).distanceM) > 900.0,
            "the fixture must make the two methods disagree, or this pins nothing",
        )
        for (note in digest.notes) {
            assertTrue(!note.contains("Doppler", ignoreCase = true), "a note claims a method: $note")
            assertTrue(!note.contains("differencing", ignoreCase = true), "a note claims a method: $note")
        }
    }

    @Test
    fun `the Doppler sum's gate is a stated parameter, and zero turns it off`() {
        // 60 s walking at 0.8 m/s, then 60 s riding at 20 m/s.
        val slow = straight(seconds = 60, speedMps = 0.8)
        val fast = straight(seconds = 60, speedMps = 20.0, startNanos = 61_000_000_000L)
        val fixes = slow + fast

        val gated = PathLength.dopplerDistance(fixes)
        val ungated = PathLength.dopplerDistance(fixes, standstillSpeedMps = 0.0)

        assertEquals(PathLength.STANDSTILL_SPEED_MPS, gated.standstillSpeedMps)
        assertEquals(DistanceMethod.DOPPLER_INTEGRAL, gated.method)
        assertEquals(60, gated.standstillPairs)
        assertEquals(0, ungated.standstillPairs)
        // The 60 walking seconds are the whole difference: 0.8 * 60 = 48 m.
        assertEquals(48.0, ungated.distanceM - gated.distanceM, 1e-6)
        // The one pair straddling the two halves is (0.8 + 20) / 2 for one second.
        assertEquals(20.0 * 60 + 10.4, gated.distanceM, 1e-6)
        assertEquals(fixes.size - 1, gated.pairs)
        assertEquals(0, gated.nonFiniteSpeedPairs)

        // The sum is exactly the per-pair primitive, so no caller can drift from it.
        val summed = (0 until fixes.size - 1).sumOf { PathLength.dopplerBetween(fixes[it], fixes[it + 1]) }
        assertEquals(summed, gated.distanceM, 1e-9)
    }

    @Test
    fun `the Doppler sum's sigma is the speed channel's, and only over counted steps`() {
        // 0.2 m/s at both ends of every 1 s step: dt/2 * sqrt(0.04 + 0.04) = 0.1414 m per
        // step, 100 steps in quadrature = 1.414 m.
        val d = PathLength.dopplerDistance(straight(seconds = 100, speedMps = 20.0, speedAccuracy = 0.2))
        assertEquals(2_000.0, d.distanceM, 1e-6)
        assertEquals(1.4142, d.sigmaM, 1e-3)

        val still = PathLength.dopplerDistance(straight(seconds = 100, speedMps = 0.3, speedAccuracy = 0.2))
        assertEquals(0.0, still.distanceM)
        assertEquals(0.0, still.sigmaM, "no error on distance that was not counted")
    }

    @Test
    fun `a missing speed is counted, not integrated as zero in silence`() {
        val fixes = straight(seconds = 10, speedMps = 20.0).toMutableList()
        fixes[5] = fixes[5].copy(speedMps = Double.NaN)
        val d = PathLength.dopplerDistance(fixes)
        assertEquals(2, d.nonFiniteSpeedPairs)
        assertEquals(20.0 * 8, d.distanceM, 1e-6)
    }

    // ---- fixtures ---------------------------------------------------------------------

    /** A ride in a straight line at one speed, one fix a second. */
    private fun straight(
        seconds: Int,
        speedMps: Double,
        speedAccuracy: Double = 0.2,
        startNanos: Long = 0L,
    ): List<FixSample> = (0..seconds).map { i ->
        val north = speedMps * i
        fix(
            tNanos = startNanos + i * 1_000_000_000L,
            north = north,
            east = 0.0,
            speedMps = speedMps,
            speedAccuracy = speedAccuracy,
            bearingDeg = 0.0,
        )
    }

    /** A steady circle, so lateral acceleration has an answer the geometry fixes. */
    private fun circle(
        radiusM: Double,
        speedMps: Double,
        seconds: Int,
    ): List<FixSample> {
        val omega = speedMps / radiusM
        return (0..seconds).map { i ->
            val theta = omega * i
            fix(
                tNanos = i * 1_000_000_000L,
                north = radiusM * kotlin.math.cos(theta),
                east = radiusM * kotlin.math.sin(theta),
                speedMps = speedMps,
                speedAccuracy = 0.1,
                bearingDeg = (Math.toDegrees(theta) + 90.0).mod(360.0),
                bearingAccuracy = 0.5,
            )
        }
    }

    private fun fix(
        tNanos: Long,
        north: Double,
        east: Double,
        speedMps: Double,
        speedAccuracy: Double,
        bearingDeg: Double,
        bearingAccuracy: Double = 2.0,
    ): FixSample {
        val geo = frame.toGeo(com.trackdaybuddy.core.geo.Vec3(east, north, 0.0))
        return FixSample(
            tNanos = tNanos,
            geo = geo,
            enu = frame.toEnu(geo),
            speedMps = speedMps,
            speedAccuracyMps = speedAccuracy,
            bearingDeg = bearingDeg,
            bearingAccuracyDeg = bearingAccuracy,
            horizontalAccuracyM = 5.0,
            satellitesUsed = 20,
            quality = FixQuality.GOOD,
        )
    }
}
