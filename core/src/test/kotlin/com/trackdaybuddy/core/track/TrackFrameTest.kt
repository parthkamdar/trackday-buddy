package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs

/**
 * Stage 8 of the pipeline: where a point is on the track, rather than on the Earth.
 *
 * Checked against geometry whose answer is known in closed form — a circle's curvature
 * is `1/R`, an oval's length is `2L + 2πR` — because a test over a recorded ride can
 * only say the output looks plausible.
 */
class TrackFrameTest {

    @Test
    fun `a centreline needs at least two points`() {
        assertNull(TrackFrame.of(emptyList()))
        assertNull(TrackFrame.of(listOf(Vec3(0.0, 0.0, 0.0))))
    }

    @Test
    fun `s runs along the line and n is positive to the left`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.straightEast(100.0)))

        // Heading east, so north is the rider's left.
        val left = frame.project(Vec3(50.0, 5.0, 0.0))
        assertEquals(50.0, left.sM, 0.01)
        assertEquals(5.0, left.nM, 0.01)

        val right = frame.project(Vec3(50.0, -5.0, 0.0))
        assertEquals(-5.0, right.nM, 0.01)
    }

    @Test
    fun `heading is degrees clockwise from north`() {
        val east = requireNotNull(TrackFrame.of(TrackGeometry.straightEast(100.0)))
        assertEquals(90.0, east.headingAt(50.0), 0.01)

        val north = requireNotNull(
            TrackFrame.of((0..20).map { Vec3(0.0, it * 5.0, 0.0) }),
        )
        assertEquals(0.0, north.headingAt(50.0), 0.01)
    }

    @Test
    fun `a line that does not return to its start is open`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.straightEast(100.0)))
        assertFalse(frame.isClosed)
        // Open means s is clamped, not wrapped: past the end of the line there is no
        // more track, and pretending there is would put a rider back at the start.
        assertEquals(100.0, frame.normalise(150.0), 0.5)
        assertEquals(0.0, frame.normalise(-10.0), 1e-9)
    }

    @Test
    fun `a loop that comes back to its start is closed, and s wraps`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.circle(100.0)))
        assertTrue(frame.isClosed)

        val length = frame.lengthM
        assertEquals(2 * PI * 100.0, length, 1.0, "a circle of r=100 is 628.3 m round")
        assertEquals(10.0, frame.normalise(length + 10.0), 1e-6)
        assertEquals(length - 10.0, frame.normalise(-10.0), 1e-6)
    }

    @Test
    fun `the short way round is the distance between two points on a loop`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.circle(100.0)))
        val length = frame.lengthM

        // Five metres before the line and five after are ten metres apart, not a lap
        // minus ten. Getting this wrong makes the last corner of a lap look like the
        // first one of the next.
        assertEquals(10.0, frame.deltaS(length - 5.0, 5.0), 0.01)
        assertEquals(-10.0, frame.deltaS(5.0, length - 5.0), 0.01)
    }

    @Test
    fun `curvature on a circle is one over the radius, and left is positive`() {
        // The circle is ridden anticlockwise, which is a continuous left turn.
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.circle(100.0)))

        for (s in listOf(0.0, 100.0, 300.0, 500.0)) {
            assertEquals(
                0.01, frame.curvatureAt(s), 0.0005,
                "curvature at s=$s on a 100 m radius should be 1/100",
            )
        }
    }

    @Test
    fun `curvature is negative on a right-hand turn`() {
        val clockwise = TrackGeometry.circle(100.0).reversed()
        val frame = requireNotNull(TrackFrame.of(clockwise))

        assertEquals(-0.01, frame.curvatureAt(200.0), 0.0005)
    }

    @Test
    fun `points on the centreline project to no offset`() {
        val centreline = TrackGeometry.circle(100.0)
        val frame = requireNotNull(TrackFrame.of(centreline))

        for (point in centreline) {
            assertTrue(
                frame.project(point).offsetM < 0.1,
                "a point of the centreline projected ${frame.project(point).offsetM} m off it",
            )
        }
    }

    @Test
    fun `the start finish line is where s is zero`() {
        val centreline = TrackGeometry.circle(100.0)
        // A quarter of the way round: east of the circle's centre.
        val line = Vec3(100.0, 100.0, 0.0)
        val frame = requireNotNull(TrackFrame.of(centreline, startFinish = line))

        val at = frame.project(line)
        val fromZero = minOf(at.sM, frame.lengthM - at.sM)
        assertTrue(fromZero < 1.0, "the line projected to s=${at.sM}, not to zero")
    }

    @Test
    fun `rotating to the start finish line does not change the length`() {
        val centreline = TrackGeometry.circle(100.0)
        val plain = requireNotNull(TrackFrame.of(centreline))
        val rotated = requireNotNull(
            TrackFrame.of(centreline, startFinish = Vec3(100.0, 100.0, 0.0)),
        )
        assertEquals(plain.lengthM, rotated.lengthM, 0.5)
    }

    @Test
    fun `two stretches of track running side by side are told apart`() {
        // An oval with a 3 m radius is a hairpin: its two straights are six metres
        // apart, which is less than a lap is wide. A projection that stops at the
        // first close segment puts the second straight at the first one's s, and the
        // rider appears to teleport backwards halfway round the lap.
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.oval(straightM = 100.0, radiusM = 3.0)))

        val onTheSouthStraight = frame.project(Vec3(50.0, 0.0, 0.0))
        val onTheNorthStraight = frame.project(Vec3(50.0, 6.0, 0.0))

        assertEquals(50.0, onTheSouthStraight.sM, 1.0)
        // 100 m of straight, then π·3 m of semicircle, then 50 m back along the top.
        assertEquals(100.0 + PI * 3.0 + 50.0, onTheNorthStraight.sM, 2.0)
    }

    @Test
    fun `an oval is as long as its geometry says`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.oval(straightM = 200.0, radiusM = 50.0)))
        assertEquals(2 * 200.0 + 2 * PI * 50.0, frame.lengthM, 2.0)
    }

    @Test
    fun `resampling leaves the points evenly spaced`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.oval(straightM = 200.0, radiusM = 50.0)))
        val gaps = frame.points.zipWithNext { a, b -> (b - a).horizontalNorm }

        // All but the last, which is whatever is left over when the lap closes.
        for (gap in gaps.dropLast(1)) {
            assertEquals(frame.stepM, gap, 0.01)
        }
        assertTrue(frame.stepM in TrackFrame.MIN_STEP_M..TrackFrame.MAX_STEP_M)
    }

    @Test
    fun `heading differences wrap at north`() {
        // Going from 350° to 10° is a ten degree right turn, not a 340° left one.
        assertEquals(20.0, TrackFrame.signedHeadingDelta(350.0, 10.0), 1e-9)
        assertEquals(-20.0, TrackFrame.signedHeadingDelta(10.0, 350.0), 1e-9)
        assertEquals(180.0, TrackFrame.signedHeadingDelta(0.0, 180.0), 1e-9)
    }

    @Test
    fun `the same point always projects to the same place`() {
        // handbook/11-engineering.html §5, determinism.
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.oval(straightM = 200.0, radiusM = 50.0)))
        val point = Vec3(120.0, 7.0, 0.0)
        assertEquals(frame.project(point), frame.project(point))
    }

    @Test
    fun `a point far off the track is reported as far off, not snapped`() {
        val frame = requireNotNull(TrackFrame.of(TrackGeometry.oval(straightM = 200.0, radiusM = 50.0)))
        val inThePaddock = frame.project(Vec3(100.0, -200.0, 0.0))

        assertTrue(
            abs(inThePaddock.nM) > 150.0,
            "a point 200 m off the track came back ${inThePaddock.nM} m off it",
        )
    }
}
