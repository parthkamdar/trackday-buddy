package com.trackdaybuddy.core.track

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackDefinition
import kotlin.math.cos
import kotlin.math.sqrt

/**
 * Which of the tracks we hold is the one this session was ridden at.
 *
 * Proximity to the first fix, which is right nearly always and silently wrong the once
 * it is not: the nearest track to a session recorded in a car park is still a track,
 * and timing against it produces plausible lap times measured from the wrong place.
 * So the match always carries [Match.distanceKm] and says when it is implausible, and
 * nothing here decides on the rider's behalf to proceed.
 *
 * It lives in `:core` because the phone and the replay harness must agree about which
 * track a session belongs to. They did not: the same proximity arithmetic was written
 * twice, once in `MainActivity` and once at the command line.
 */
public object TrackMatch {

    /**
     * Beyond this, the match is almost certainly wrong.
     *
     * Five kilometres is further than any circuit is long, so a first fix this far from
     * a start/finish was not taken on that track. Not a hard limit — a rider who knows
     * better can overrule it — but it is always said out loud.
     */
    public const val IMPLAUSIBLE_KM: Double = 5.0

    public data class Match(
        public val track: TrackDefinition,
        public val distanceKm: Double,
    ) {
        public val isPlausible: Boolean get() = distanceKm <= IMPLAUSIBLE_KM

        /** What a rider is told about the choice. Empty when there is nothing to warn about. */
        public val warning: String
            get() = if (isPlausible) {
                ""
            } else {
                "That is %.0f km away — this session was probably not ridden there."
                    .format(distanceKm)
            }
    }

    /**
     * The nearest track with a start/finish line, or null if we hold none.
     *
     * A track without a start/finish cannot time anything, so it is not a candidate.
     */
    public fun nearest(tracks: List<TrackDefinition>, from: GeoPoint): Match? =
        tracks
            .mapNotNull { track ->
                val sf = track.startFinish ?: return@mapNotNull null
                Match(track, kilometresBetween(from, sf.centerLatDeg, sf.centerLonDeg))
            }
            .minByOrNull { it.distanceKm }

    /**
     * Flat-earth distance in kilometres.
     *
     * Good to well under a percent at the ranges this is used over, and this number is
     * only ever compared against a five-kilometre threshold or printed to one decimal.
     * Nothing downstream computes from it.
     */
    private fun kilometresBetween(from: GeoPoint, latDeg: Double, lonDeg: Double): Double {
        val dLatM = (latDeg - from.latDeg) * METRES_PER_DEGREE
        val dLonM = (lonDeg - from.lonDeg) * METRES_PER_DEGREE * cos(Math.toRadians(from.latDeg))
        return sqrt(dLatM * dLatM + dLonM * dLonM) / 1000.0
    }

    private const val METRES_PER_DEGREE = 111_320.0
}
