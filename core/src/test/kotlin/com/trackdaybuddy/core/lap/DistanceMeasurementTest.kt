package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogWriter
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.io.ByteArrayInputStream
import java.io.ByteArrayOutputStream
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.ln
import kotlin.math.sin
import kotlin.math.sqrt
import kotlin.random.Random

/**
 * How far the motorcycle went, and the simulation that got it wrong for a fortnight.
 *
 * **This file used to argue the opposite, and how it did so is the point.** It asserted
 * that summing chords between positions "overstates the distance by about a third once
 * positions carry the 8 m of noise the Note 10 reports", with a passing assertion to
 * prove it, and `PathLength` cited that number in its KDoc. The number was real; it was
 * a property of [noisyWhite] below, which draws its position error **independently per
 * fix**. The receiver's error is strongly time-correlated, and a slowly wandering bias
 * does not accumulate the way an independent one does.
 *
 * What the phone says, 2026-11-06 road ride, three trips, same device, same 8.00 m
 * reported accuracy, against an external reference:
 *
 * | | chord | Doppler |
 * |---|---|---|
 * | trip 1 | -6.4 % | -16.8 % |
 * | trip 2 | -5.9 % | -10.5 % |
 * | trip 3 | +5.0 % |  -5.4 % |
 *
 * Chord beat Doppler on all three, and Doppler was short every time. So the chords are
 * the primary figure now and Doppler is the cross-check.
 *
 * **Every noise test below is labelled as a model and none of them is evidence about
 * this receiver.** A simulation can show that a method behaves a certain way *under a
 * stated noise model*; the committed fixtures and the ride are what say which model the
 * phone resembles. That distinction is the whole lesson of the figure this file used to
 * assert, so the tests are written to make it impossible to read one as the other.
 */
class DistanceMeasurementTest {

    private val originLat = 12.9716
    private val originLon = 77.5946
    private val radiusM = 160.0
    private val lapSeconds = 55.0
    private val lapLengthM = 2 * PI * radiusM

    private val startFinish = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 90.0,
        // Wide enough that noise cannot make the rider miss it, which is a separate
        // finding with its own test below.
        widthM = 60.0,
        uniDirectional = true,
    )

    /**
     * A circle at 1 Hz with **white** position noise: a fresh draw at every fix.
     *
     * **A model, and the wrong one for this phone.** Kept because the claim it produces
     * is what this file used to assert as fact about the receiver, and deleting it would
     * remove the evidence that the claim came from here.
     */
    private fun noisyWhite(laps: Int, noiseM: Double, seed: Int = 7) =
        circle(laps, seed) { gaussian -> gaussian() * noiseM }

    /**
     * The same circle with **time-correlated** position noise.
     *
     * A first-order autoregressive walk: each fix's error is [CORRELATION] of the last
     * one plus a fresh draw, scaled so the long-run spread is still [noiseM]. At 1 Hz
     * and 0.9 the error decorrelates over about ten seconds, which is the character a
     * GNSS multipath and ionospheric error has — a bias that wanders rather than a
     * fresh mistake each second.
     *
     * **Also a model.** It is a better-shaped one than [noisyWhite], and that is all. It
     * is here to show that the +31 % was a statement about independence and not about
     * metres; the figures that say what this receiver does are in the class KDoc and in
     * `tdb providers` over the committed fixtures.
     */
    private fun noisyCorrelated(laps: Int, noiseM: Double, seed: Int = 7) = run {
        // One state per axis. [circle] calls this twice per fix, east then north, so the
        // axis alternates and each keeps its own walk — sharing one would correlate east
        // with north, which no receiver error does.
        val error = doubleArrayOf(0.0, 0.0)
        var axis = 0
        circle(laps, seed) { gaussian ->
            val next = CORRELATION * error[axis] +
                sqrt(1 - CORRELATION * CORRELATION) * gaussian() * noiseM
            error[axis] = next
            axis = 1 - axis
            next
        }
    }

    private fun circle(laps: Int, seed: Int, error: (() -> Double) -> Double) = run {
        val random = Random(seed)
        val out = ByteArrayOutputStream()
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * cos(Math.toRadians(originLat)))
        val speed = lapLengthM / lapSeconds

        fun gaussian(): Double {
            val u1 = random.nextDouble().coerceAtLeast(1e-12)
            val u2 = random.nextDouble()
            return sqrt(-2.0 * ln(u1)) * cos(2.0 * PI * u2)
        }

        LogWriter.create(out).use { w ->
            for (i in 0 until (lapSeconds * laps).toInt()) {
                val theta = 2 * PI * i / lapSeconds
                val east = radiusM * sin(theta) + error(::gaussian)
                val north = radiusM * (1 - cos(theta)) + error(::gaussian)
                w.writeGnssFix(
                    tNanos = (i * 1e9).toLong(),
                    latDeg = originLat + north * latPerM,
                    lonDeg = originLon + east * lonPerM,
                    altM = 900.0,
                    speedMps = speed.toFloat(),
                    bearingDeg = (Math.toDegrees(theta) % 360.0).toFloat(),
                    horizontalAccuracyM = 8f,
                    speedAccuracyMps = 0.5f,
                    bearingAccuracyDeg = 10f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
    }

    @Test
    fun `the plus thirty-one per cent was a property of white noise, not of the receiver`() {
        // The claim this file used to make, reproduced and labelled. Under independent
        // per-fix error, chord-summing really does overstate badly — a random walk is
        // longer than the line through it, and the error does not cancel when lengths
        // are added. This is a true statement about the model on the left of the
        // assertion and says nothing about the phone.
        val white = perLapChord(noisyWhite(laps = 6, noiseM = 8.0), laps = 6)
        assertTrue(
            white > lapLengthM * 1.15,
            "white noise at 8 m must still inflate the chords; it gave $white against " +
                "$lapLengthM",
        )

        // The same 8 m, correlated over about ten seconds. The inflation largely goes
        // away, which is the whole explanation: the figure measured independence, not
        // metres. Which model the Note 10 resembles was settled by the road ride, where
        // chords came in at -6.4 / -5.9 / +5.0 % against an external reference.
        val correlated = perLapChord(noisyCorrelated(laps = 6, noiseM = 8.0), laps = 6)
        assertTrue(
            correlated < white,
            "correlated error must inflate less than independent error: " +
                "$correlated against $white",
        )
        assertTrue(
            correlated < lapLengthM * 1.10,
            "under a correlated model the chords should be close; got $correlated " +
                "against $lapLengthM",
        )
    }

    @Test
    fun `lap distance holds up under a correlated noise model`() {
        // The model that resembles this receiver, across the range of accuracies it
        // reports. A model test, so the tolerance is loose on purpose: what is being
        // pinned is that the primary distance method does not fall apart as the noise
        // grows, not a figure anyone should quote.
        for (noise in listOf(0.0, 3.0, 8.0, 12.0)) {
            val session = noisyCorrelated(laps = 6, noiseM = noise)
            val laps = LapDetector.detect(session, startFinish)
            assertTrue(laps.laps.isNotEmpty(), "no laps found at $noise m noise")
            val mean = laps.laps.map { it.distanceM }.average()
            assertEquals(
                lapLengthM, mean, lapLengthM * 0.10,
                "at $noise m correlated noise the measured lap was $mean m against $lapLengthM m",
            )
        }
    }

    @Test
    fun `Doppler is kept as the cross-check and the two are allowed to disagree`() {
        // Both are computed through PathLength so there is one implementation of each,
        // and the ratio between them is itself a measurement: where Doppler reads far
        // short of the chords, the receiver's speed solution has collapsed. On the
        // Aruani fixtures that ratio is 1.13, 1.13 and 1.00
        // (AruaniRadiusGateTest's fixtures, and `tdb providers` prints it).
        val session = noisyCorrelated(laps = 4, noiseM = 8.0)
        val fixes = session.usableFixes
        var chord = 0.0
        var doppler = 0.0
        for (i in 0 until fixes.size - 1) {
            chord += PathLength.between(fixes[i], fixes[i + 1])
            doppler += PathLength.dopplerBetween(fixes[i], fixes[i + 1])
        }
        // This synthetic ride has a perfect speed channel, so the two must agree here.
        // A disagreement in a *real* session is the finding, not a fault in the method.
        assertEquals(1.0, chord / doppler, 0.10, "chord $chord against Doppler $doppler")
    }

    @Test
    fun `a standstill contributes nothing, however much the position wanders`() {
        // TrackAddict's gate, and the reason to borrow it: RaceChrono has none, and in
        // its own shipped example the steps where both fixes were under 0.5 m/s
        // contribute 52 m of pure position noise
        // (handbook/18-what-the-competitors-do.html §8.3, answer 6).
        val out = ByteArrayOutputStream()
        val random = Random(11)
        LogWriter.create(out).use { w ->
            for (i in 0 until 120) {
                // Parked, with 8 m of position noise walking the fix around.
                w.writeGnssFix(
                    tNanos = (i * 1e9).toLong(),
                    latDeg = originLat + (random.nextDouble() - 0.5) * 16.0 / 110_574.0,
                    lonDeg = originLon + (random.nextDouble() - 0.5) * 16.0 /
                        (111_320.0 * cos(Math.toRadians(originLat))),
                    altM = 900.0,
                    speedMps = 0.2f,
                    bearingDeg = 0f,
                    horizontalAccuracyM = 8f,
                    speedAccuracyMps = 0.5f,
                    bearingAccuracyDeg = 10f,
                    verticalAccuracyM = 3f,
                    satellitesUsed = 22,
                    provider = FixProvider.GNSS,
                )
            }
        }
        val session =
            SessionIngest.ingest(LogReader.open(ByteArrayInputStream(out.toByteArray())).records())
        val fixes = session.usableFixes
        assertTrue(fixes.size > 100, "the parked fixes must all be usable")

        var distance = 0.0
        var rawChords = 0.0
        for (i in 0 until fixes.size - 1) {
            distance += PathLength.between(fixes[i], fixes[i + 1])
            rawChords += (fixes[i + 1].enu - fixes[i].enu).horizontalNorm
        }
        assertEquals(0.0, distance, 0.0, "two minutes parked must contribute no distance")
        assertTrue(
            rawChords > 300.0,
            "without the gate this noise would read as $rawChords m of riding",
        )
    }

    @Test
    fun `a gate must be wide enough that noise cannot make the rider miss it`() {
        // Measured on a simulated session: a narrow line gate at 8 m noise misses
        // crossings and merges two laps into one. This is why the trap width in a track
        // file has to account for the receiver, not only for the width of the tarmac —
        // and it is the failure the radius gate exists to attack from the other side
        // (see RadiusGate).
        val session = noisyCorrelated(laps = 8, noiseM = 8.0)
        val narrow = LapDetector.detect(session, startFinish.copy(widthM = 10.0))
        val wide = LapDetector.detect(session, startFinish.copy(widthM = 60.0))
        assertTrue(wide.laps.size > narrow.laps.size,
            "a wider gate should catch more crossings: narrow=${narrow.laps.size} wide=${wide.laps.size}")
        assertEquals(7, wide.laps.size, "eight laps bound seven complete ones")
    }

    /** Raw chord sum per lap — no standstill gate, so it is the bare method. */
    private fun perLapChord(
        session: com.trackdaybuddy.core.session.Session,
        laps: Int,
    ): Double {
        val fixes = session.usableFixes
        var sum = 0.0
        for (i in 0 until fixes.size - 1) {
            sum += (fixes[i + 1].enu - fixes[i].enu).horizontalNorm
        }
        return sum / laps
    }

    private companion object {
        /** AR(1) coefficient: at 1 Hz, about a ten-second decorrelation time. */
        const val CORRELATION = 0.9
    }
}
