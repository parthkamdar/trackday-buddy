package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.Vec3
import kotlin.math.PI
import kotlin.math.cos
import kotlin.math.sin

/**
 * Centrelines whose exact geometry is known, so a test can check an answer rather than
 * a shape.
 *
 * Everything here is analytic: a circle's curvature is `1/R` and nothing else, an
 * oval's total length is `2L + 2πR`. A test over a recorded ride can only say the
 * output looks plausible; these say it is right.
 *
 * ENU, so `x` is east and `y` is north.
 */
internal object TrackGeometry {

    /** A straight line east from the origin. */
    fun straightEast(lengthM: Double, step: Double = 5.0): List<Vec3> {
        val n = (lengthM / step).toInt()
        return (0..n).map { Vec3(it * step, 0.0, 0.0) }
    }

    /**
     * A circle of [radiusM], ridden anticlockwise from its southernmost point.
     *
     * Anticlockwise is a continuous left turn, so every curvature in it should come
     * back positive — which is the sign convention `n` and `turnDeg` both use.
     */
    fun circle(radiusM: Double, points: Int = 180): List<Vec3> =
        (0..points).map { i ->
            val theta = 2 * PI * i / points
            Vec3(radiusM * sin(theta), radiusM * (1 - cos(theta)), 0.0)
        }

    /**
     * Two straights of [straightM] joined by two left-hand semicircles of [radiusM].
     *
     * Starts at the origin heading east. Length is `2 * straightM + 2π * radiusM`.
     */
    fun oval(straightM: Double, radiusM: Double, step: Double = 2.0): List<Vec3> = buildList {
        val arcPoints = ((PI * radiusM) / step).toInt().coerceAtLeast(8)

        // South straight, west to east.
        var d = 0.0
        while (d < straightM) { add(Vec3(d, 0.0, 0.0)); d += step }

        // East semicircle, centre (straightM, radiusM), turning left.
        for (i in 0..arcPoints) {
            val theta = PI * i / arcPoints
            add(Vec3(straightM + radiusM * sin(theta), radiusM * (1 - cos(theta)), 0.0))
        }

        // North straight, east to west.
        d = straightM
        while (d > 0.0) { add(Vec3(d, 2 * radiusM, 0.0)); d -= step }

        // West semicircle, centre (0, radiusM), closing the loop.
        for (i in 0..arcPoints) {
            val theta = PI * i / arcPoints
            add(Vec3(-radiusM * sin(theta), radiusM * (1 + cos(theta)), 0.0))
        }
    }

    /**
     * A rounded rectangle: four straights and four left-hand 90° corners.
     *
     * The shape a sector test needs, because an oval has only two straights and can
     * therefore only ever justify two sectors.
     */
    fun roundedRectangle(
        sideM: Double,
        radiusM: Double,
        step: Double = 2.0,
    ): List<Vec3> = buildList {
        val run = sideM - 2 * radiusM
        val arcPoints = ((PI * radiusM / 2) / step).toInt().coerceAtLeast(6)
        // Corner centres, anticlockwise from the bottom-right.
        val centres = listOf(
            Vec3(sideM - radiusM, radiusM, 0.0),
            Vec3(sideM - radiusM, sideM - radiusM, 0.0),
            Vec3(radiusM, sideM - radiusM, 0.0),
            Vec3(radiusM, radiusM, 0.0),
        )
        // Outward angle at the start of each corner: east, north, west, south.
        val startAngle = listOf(-PI / 2, 0.0, PI / 2, PI)

        for (side in 0..3) {
            val from = when (side) {
                0 -> Vec3(radiusM, 0.0, 0.0)
                1 -> Vec3(sideM, radiusM, 0.0)
                2 -> Vec3(sideM - radiusM, sideM, 0.0)
                else -> Vec3(0.0, sideM - radiusM, 0.0)
            }
            val along = when (side) {
                0 -> Vec3(1.0, 0.0, 0.0)
                1 -> Vec3(0.0, 1.0, 0.0)
                2 -> Vec3(-1.0, 0.0, 0.0)
                else -> Vec3(0.0, -1.0, 0.0)
            }
            var d = 0.0
            while (d < run) { add(from + along * d); d += step }
            for (i in 0..arcPoints) {
                val theta = startAngle[side] + (PI / 2) * i / arcPoints
                add(centres[side] + Vec3(radiusM * cos(theta), radiusM * sin(theta), 0.0))
            }
        }
        add(Vec3(radiusM, 0.0, 0.0))
    }
}
