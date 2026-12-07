package com.trackdaybuddy.replay

import com.trackdaybuddy.format.track.TrackDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import kotlin.math.abs

/**
 * Placing a start/finish on a loop the rider has already ridden.
 *
 * This is the command that makes road testing possible, so it is worth a test: a trip to
 * a real circuit is a half-day, and the alternative to this working is finding out at the
 * track that it does not.
 */
class MakeTrackTest {

    @TempDir
    lateinit var dir: File

    private fun loop(laps: Int = 6): File {
        val log = File(dir, "loop.tdblog")
        SyntheticSession.write(
            target = log,
            laps = laps,
            injectGnssGap = false,
            injectDroppedSamples = false,
            seed = 3,
        )
        return log
    }

    @Test
    fun `places a line that then times the ride it came from`() {
        val log = loop()
        val out = File(dir, "loop.tdbtrack")
        val exit = MakeTrack.run(listOf(log.path, out.path, "--at-seconds", "30"))

        assertEquals(0, exit, "the line it placed did not time the ride it was placed from")
        val track = TrackDefinition.fromJson(out.readText())
        val line = requireNotNull(track.startFinish) { "no start/finish written" }
        assertTrue(line.uniDirectional, "a test loop is ridden one way; the gate should say so")
        assertNotNull(line.bearingDeg, "a gate without a bearing cannot reject a wrong-way crossing")

    }

    @Test
    fun `the gate is sized from the receiver, not guessed`() {
        val out = File(dir, "loop.tdbtrack")
        MakeTrack.run(listOf(loop().path, out.path, "--at-seconds", "30"))
        val width = TrackDefinition.fromJson(out.readText()).startFinish!!.widthM

        // Five sigmas of the synthetic session's reported accuracy, clamped. The exact
        // number matters less than it being in the window measured in
        // handbook/16-what-we-measured.html —
        // below about 30 m a real gate starts missing crossings.
        assertTrue(width in 25.0..60.0, "derived width $width m is outside the working window")
    }

    @Test
    fun `an explicit width overrides the derived one`() {
        val out = File(dir, "loop.tdbtrack")
        MakeTrack.run(listOf(loop().path, out.path, "--at-seconds", "30", "--width", "33"))
        assertEquals(33.0, TrackDefinition.fromJson(out.readText()).startFinish!!.widthM)
    }

    @Test
    fun `the line faces the way the bike was going`() {
        val out = File(dir, "loop.tdbtrack")
        MakeTrack.run(listOf(loop().path, out.path, "--at-seconds", "30"))
        val bearing = TrackDefinition.fromJson(out.readText()).startFinish!!.bearingDeg!!

        // The circle's analytic tangent at t = 30 s, reached without going through any
        // of the code under test: position is (R sin t', R(1 - cos t')), so the heading
        // is atan2(cos t', sin t') = 90 deg - t', where t' is the angle round the lap.
        val lapAngle = 360.0 * 30.0 / 55.0
        val expected = (90.0 - lapAngle + 720.0) % 360.0
        val gap = abs(((bearing - expected + 540.0) % 360.0) - 180.0)
        assertTrue(gap < 20.0, "gate faces $bearing deg, bike was going $expected deg")
    }

    @Test
    fun `refuses to invent a place for the line`() {
        val exit = MakeTrack.run(listOf(loop().path, File(dir, "x.tdbtrack").path))
        assertEquals(2, exit, "with no --at it should refuse, not guess a start/finish")
    }

    @Test
    fun `says so when the ride is not a loop`() {
        // One lap of a circle crosses any line once, which is not a lap time.
        val out = File(dir, "once.tdbtrack")
        val exit = MakeTrack.run(listOf(loop(laps = 1).path, out.path, "--at-seconds", "20"))
        assertEquals(1, exit, "a single pass should report no laps rather than succeed quietly")
    }
}
