package com.trackdaybuddy.core.corner

import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.track.AutoSectors
import com.trackdaybuddy.core.track.LapTrace
import com.trackdaybuddy.core.track.SegmentKind
import com.trackdaybuddy.core.track.TracePoint
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.core.track.TrackGeometry
import com.trackdaybuddy.core.track.TrackSegmentation
import com.trackdaybuddy.core.track.TrackTrace
import kotlin.random.Random

/**
 * A lap ridden to order: a speed profile laid over a known track, sampled at 1 Hz.
 *
 * Built directly as a trace rather than through a log and the whole pipeline, because
 * what is under test here is what happens *after* stage 8. Driving it from a speed
 * profile means the brake point and the minimum speed are known before the code runs,
 * which is the only way to tell a brake-point detector from a plausible-looking one.
 */
internal object RiddenLap {

    val frame: TrackFrame = TrackFrame.of(
        TrackGeometry.roundedRectangle(200.0, 30.0),
        startFinish = Vec3(100.0, 0.0, 0.0),
    )!!

    val segmentation: TrackSegmentation = AutoSectors.segment(frame)

    const val STRAIGHT_MPS: Double = 30.0
    const val CORNER_MPS: Double = 12.0
    const val BRAKE_ZONE_M: Double = 60.0
    const val SPEED_SIGMA: Double = 0.3

    /**
     * @param cornerSpeed speed through every corner, in m/s.
     * @param rightHandPenalty subtracted from [cornerSpeed] in right-hand corners, so a
     *   rider who is shy on one side can be simulated.
     * @param noise one-sigma of speed noise, reported honestly in [TracePoint.speedAccuracyMps].
     */
    fun lap(
        lapIndex: Int = 0,
        startSeconds: Double = 0.0,
        cornerSpeed: Double = CORNER_MPS,
        rightHandPenalty: Double = 0.0,
        flatOut: Boolean = false,
        noise: Double = 0.0,
        seed: Int = 1,
    ): LapTrace {
        val random = Random(seed)
        val length = frame.lengthM
        val sampleStep = 1.0 // metres at which the profile is integrated
        var s = 0.0
        var t = startSeconds
        val points = mutableListOf<TracePoint>()
        var nextSampleAt = startSeconds

        while (s < length) {
            val v = if (flatOut) STRAIGHT_MPS else speedAt(s, cornerSpeed, rightHandPenalty)
            if (t >= nextSampleAt) {
                val observed = v + if (noise > 0) random.nextDouble(-noise, noise) else 0.0
                points += TracePoint(
                    tNanos = (t * 1e9).toLong(),
                    sM = s,
                    nM = 0.0,
                    speedMps = observed,
                    speedAccuracyMps = if (noise > 0) noise else SPEED_SIGMA,
                )
                nextSampleAt += 1.0
            }
            t += sampleStep / v
            s += sampleStep
        }

        return LapTrace(
            lapIndex = lapIndex,
            points = points,
            startSeconds = startSeconds,
            endSeconds = t,
        )
    }

    fun trace(laps: List<LapTrace>): TrackTrace = TrackTrace(laps, frame, "")

    /** Flat out on the straights, a linear ramp down into each corner, steady through it. */
    private fun speedAt(s: Double, cornerSpeed: Double, rightHandPenalty: Double): Double {
        val corners = segmentation.segments.filter { it.kind == SegmentKind.CORNER }
        val inside = corners.firstOrNull { s >= it.startSM && s < it.endSM }
        if (inside != null) return cornerSpeed - if (inside.isLeft) 0.0 else rightHandPenalty

        val next = corners.firstOrNull { it.startSM > s } ?: return STRAIGHT_MPS
        val toGo = next.startSM - s
        if (toGo > BRAKE_ZONE_M) return STRAIGHT_MPS
        val target = cornerSpeed - if (next.isLeft) 0.0 else rightHandPenalty
        return target + (STRAIGHT_MPS - target) * (toGo / BRAKE_ZONE_M)
    }
}
