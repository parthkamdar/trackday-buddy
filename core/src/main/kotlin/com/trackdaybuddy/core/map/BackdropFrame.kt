package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackDefinition

/**
 * What ground a satellite backdrop should cover.
 *
 * This exists because of where the map is actually looked at. **A paddock has no
 * signal.** The backdrop is fetched over the network, so the only version of this
 * feature that works at a trackday is one where the image is already on the phone
 * before the rider leaves the house — and that is impossible if the image is framed on
 * the session, because the session does not exist yet.
 *
 * So the framing is taken from the *track* whenever the ride is a ride of that track.
 * The track is a fixed object: the same bounds, the same zoom, the same file, for every
 * session anyone ever records there. One fetch at home covers the whole day.
 *
 * It falls back to the ride's own bounds when there is no track, or when the ride
 * wandered outside the one we hold — a commute past a circuit must not be framed on the
 * circuit.
 */
public object BackdropFrame {

    /**
     * How much ground around the track to include.
     *
     * A quarter of the track's own extent, which at a 1 km kart circuit is about 250 m
     * — enough to hold the paddock, the access road and the bit of scrub a rider rolls
     * through on an out lap. The cost of too little is a line running off the image
     * into black; the cost of too much is a slightly coarser image.
     */
    public const val TRACK_PADDING_FRACTION: Double = 0.25

    /** Breathing room around a ride framed on itself. */
    public const val RIDE_PADDING_FRACTION: Double = 0.08

    /**
     * How much of the ride must fall inside the track's frame for that frame to be used.
     *
     * Not all of it, because an out lap from a paddock a hundred metres outside the
     * circuit is exactly the case the padding is for, and insisting on every point
     * would throw away the cached image over one fix. Not a simple majority either: a
     * ride that half agrees with the track is a ride to somewhere else that happened
     * to start here.
     */
    public const val MIN_RIDE_INSIDE_FRACTION: Double = 0.9

    /**
     * Everything a track draws, bounded: centreline, start/finish, every other line.
     *
     * Null when the track carries no geometry at all, which is an ordinary state for a
     * track whose only content so far is a name.
     */
    public fun trackBounds(track: TrackDefinition): GeoBounds? {
        val points = buildList {
            track.centerline.forEach { add(GeoPoint(it.latDeg, it.lonDeg)) }
            track.startFinish?.let { add(GeoPoint(it.centerLatDeg, it.centerLonDeg)) }
            track.sectors.forEach { add(GeoPoint(it.centerLatDeg, it.centerLonDeg)) }
            track.unclassifiedLines.forEach { add(GeoPoint(it.centerLatDeg, it.centerLonDeg)) }
        }
        if (points.isEmpty()) return null
        return GeoBounds.of(points, padFraction = 0.0).padded(TRACK_PADDING_FRACTION)
    }

    /**
     * The bounds to fetch imagery for.
     *
     * @param ride every point the map will draw, in the order ridden.
     * @param track the matched track, or null.
     */
    public fun of(ride: List<GeoPoint>, track: TrackDefinition?): GeoBounds {
        require(ride.isNotEmpty()) { "a backdrop needs something to frame" }
        val onTrack = track?.let { trackBounds(it) }?.takeIf { bounds ->
            ride.count { bounds.contains(it) } >= ride.size * MIN_RIDE_INSIDE_FRACTION
        }
        return onTrack ?: GeoBounds.of(ride, padFraction = RIDE_PADDING_FRACTION)
    }

    /** True when [of] would use the track's own frame, and so a cached image is reusable. */
    public fun isTrackFramed(ride: List<GeoPoint>, track: TrackDefinition?): Boolean =
        track != null && trackBounds(track)?.let { bounds ->
            ride.isNotEmpty() && ride.count { bounds.contains(it) } >= ride.size * MIN_RIDE_INSIDE_FRACTION
        } == true
}
