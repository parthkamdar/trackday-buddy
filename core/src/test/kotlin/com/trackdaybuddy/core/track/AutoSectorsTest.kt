package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.Vec3
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * Cutting a lap into corners and straights from the shape of the track alone.
 *
 * The test that matters most here is the last one. Every threshold in `AutoSectors` is
 * supposed to be derived from the track rather than tuned to one, and the only way to
 * know is to run the same shape at two sizes and check the answer does not change.
 */
class AutoSectorsTest {

    @Test
    fun `an oval is two corners and two straights`() {
        val seg = AutoSectors.segment(ovalFrame())

        assertEquals(2, seg.corners.size, "two semicircles")
        // Three straight segments, not two: the start/finish line is halfway down one
        // of them, so the lap begins on its second half and ends on its first. A
        // segment that wrapped s=0 would have to start after it ended, which every
        // consumer downstream would then have to special-case.
        assertEquals(3, seg.straights.size)
        assertEquals(
            seg.straights.first().lengthM + seg.straights.last().lengthM,
            seg.straights[1].lengthM,
            4.0,
            "the first and last straights are the two halves of the start/finish straight",
        )
        for (corner in seg.corners) {
            assertEquals(180.0, corner.turnDeg, 12.0, "each semicircle turns 180° left")
            assertEquals(50.0, corner.minRadiusM, 8.0)
        }
    }

    @Test
    fun `the segments cover the lap exactly once, in order`() {
        val seg = AutoSectors.segment(ovalFrame())

        assertEquals(0.0, seg.segments.first().startSM, 1e-9)
        assertEquals(seg.lapLengthM, seg.segments.last().endSM, 1.0)
        for ((a, b) in seg.segments.zipWithNext()) {
            assertEquals(a.endSM, b.startSM, 1e-9, "a gap or an overlap between segments")
        }
        assertTrue(seg.segments.all { it.lengthM > 0.0 })
    }

    @Test
    fun `a rounded rectangle is four corners of ninety degrees`() {
        val seg = AutoSectors.segment(rectangleFrame())

        assertEquals(4, seg.corners.size)
        assertEquals(5, seg.straights.size, "four sides, one of them split by the line")
        for (corner in seg.corners) {
            assertEquals(90.0, corner.turnDeg, 10.0)
            assertTrue(corner.isLeft, "the shape is ridden anticlockwise")
        }
    }

    @Test
    fun `riding the same shape the other way makes every corner a right`() {
        val frame = requireNotNull(
            TrackFrame.of(TrackGeometry.roundedRectangle(200.0, 30.0).reversed()),
        )
        val seg = AutoSectors.segment(frame)

        assertEquals(4, seg.corners.size)
        for (corner in seg.corners) {
            assertEquals(-90.0, corner.turnDeg, 10.0)
            assertTrue(!corner.isLeft)
        }
    }

    @Test
    fun `a kink is not a corner`() {
        // 300 m east, a tight little 15° bend, then 300 m on. It is sharp enough to
        // beat the curvature threshold at a point, and it turns too little to be
        // somewhere a rider brakes, so it belongs to the straight.
        val points = buildList {
            var d = 0.0
            while (d <= 300.0) { add(Vec3(d, 0.0, 0.0)); d += 5.0 }
            val r = 20.0
            for (i in 1..10) {
                val theta = Math.toRadians(15.0) * i / 10
                add(Vec3(300.0 + r * Math.sin(theta), -r * (1 - Math.cos(theta)), 0.0))
            }
            val last = last()
            for (i in 1..60) {
                add(
                    Vec3(
                        last.x + 5.0 * i * Math.cos(Math.toRadians(15.0)),
                        last.y - 5.0 * i * Math.sin(Math.toRadians(15.0)),
                        0.0,
                    ),
                )
            }
        }
        val seg = AutoSectors.segment(requireNotNull(TrackFrame.of(points)))

        assertTrue(
            seg.corners.isEmpty(),
            "a 15° bend was reported as ${seg.corners.map { it.description }}",
        )
    }

    @Test
    fun `a circle sits exactly on the threshold by construction`() {
        // The threshold is the curvature of a circle with this lap's circumference, so
        // a circle is the one shape the rule cannot decide about: it is either all
        // corner or all straight, and both are honest answers. What it must never be
        // is a sequence of imaginary corners alternating with imaginary straights.
        val seg = AutoSectors.segment(requireNotNull(TrackFrame.of(TrackGeometry.circle(100.0))))

        assertTrue(
            seg.segments.size <= 1,
            "a circle came back as ${seg.segments.size} segments: " +
                "${seg.segments.map { it.description }}",
        )
    }

    @Test
    fun `sectors begin at the start finish line`() {
        val seg = AutoSectors.segment(rectangleFrame())
        val sectors = AutoSectors.sectors(seg)

        assertEquals(0.0, sectors.first().sM, 1e-9)
        assertEquals("start/finish", sectors.first().reason)
    }

    @Test
    fun `a four sided track supports three sectors, each boundary on a straight`() {
        val seg = AutoSectors.segment(rectangleFrame())
        val sectors = AutoSectors.sectors(seg, count = 3)

        assertEquals(3, sectors.size)
        for (boundary in sectors.drop(1)) {
            val host = seg.segments.first { boundary.sM >= it.startSM && boundary.sM < it.endSM }
            assertEquals(
                SegmentKind.STRAIGHT, host.kind,
                "a sector boundary inside a corner makes the sector time depend on the line taken",
            )
        }
    }

    @Test
    fun `an oval only justifies two sectors however many are asked for`() {
        // Two straights, and the one carrying the start/finish line is already a
        // boundary. Inventing a third would put it in a corner.
        val sectors = AutoSectors.sectors(AutoSectors.segment(ovalFrame()), count = 3)
        assertEquals(2, sectors.size)
    }

    @Test
    fun `asking for one sector gives the start finish line alone`() {
        assertEquals(1, AutoSectors.sectors(AutoSectors.segment(rectangleFrame()), count = 1).size)
    }

    @Test
    fun `sectors come back in order along the lap`() {
        val sectors = AutoSectors.sectors(AutoSectors.segment(rectangleFrame()), count = 3)
        assertEquals(sectors.map { it.sM }.sorted(), sectors.map { it.sM })
    }

    @Test
    fun `the same track segments the same way twice`() {
        assertEquals(AutoSectors.segment(rectangleFrame()), AutoSectors.segment(rectangleFrame()))
    }

    @Test
    fun `the same shape at kart track and circuit scale segments identically`() {
        // This is the claim in handbook/10-product-spec.html §2.5.1 — short tracks are the
        // harder case and every track-scale parameter is derived, never hard-coded.
        // A 1 km kart track and a 5.5 km circuit of the same shape must come back with
        // the same corners, or something in here is tuned to one of them.
        val small = AutoSectors.segment(
            requireNotNull(TrackFrame.of(TrackGeometry.roundedRectangle(200.0, 30.0))),
        )
        val large = AutoSectors.segment(
            requireNotNull(TrackFrame.of(TrackGeometry.roundedRectangle(1200.0, 180.0, step = 6.0))),
        )

        assertEquals(small.corners.size, large.corners.size, "corner count changed with scale")
        assertEquals(small.straights.size, large.straights.size, "straight count changed with scale")
        for ((s, l) in small.corners.zip(large.corners)) {
            assertEquals(s.turnDeg, l.turnDeg, 12.0, "the same corner turned differently")
        }
        // And the radius scales with the track, as geometry demands.
        for ((s, l) in small.corners.zip(large.corners)) {
            assertEquals(6.0, l.minRadiusM / s.minRadiusM, 1.0)
        }

        assertTrue(large.lapLengthM / small.lapLengthM > 5.0, "the two tracks must differ in size")
    }

    @Test
    fun `a centreline shorter than the curvature window is refused, with a reason`() {
        val stub = requireNotNull(TrackFrame.of(TrackGeometry.straightEast(40.0)))
        val seg = AutoSectors.segment(stub)

        assertTrue(seg.segments.isEmpty())
        assertTrue(seg.note.isNotBlank(), "a refusal has to say why")
    }

    @Test
    fun `the curvature threshold is the equivalent circle of this lap`() {
        val seg = AutoSectors.segment(ovalFrame())
        assertEquals(2 * Math.PI / seg.lapLengthM, seg.curvatureThresholdPerM, 1e-12)
        assertTrue(
            abs(seg.curvatureThresholdPerM - 1 / 50.0) > 1e-6,
            "the threshold must not coincidentally equal the corner radius",
        )
    }

    private fun ovalFrame() = requireNotNull(
        TrackFrame.of(
            TrackGeometry.oval(straightM = 200.0, radiusM = 50.0),
            startFinish = Vec3(100.0, 0.0, 0.0),
        ),
    )

    private fun rectangleFrame() = requireNotNull(
        TrackFrame.of(
            TrackGeometry.roundedRectangle(200.0, 30.0),
            startFinish = Vec3(100.0, 0.0, 0.0),
        ),
    )
}
