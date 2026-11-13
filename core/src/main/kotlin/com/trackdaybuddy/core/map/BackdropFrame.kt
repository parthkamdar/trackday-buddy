package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.session.Session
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

    /**
     * The Static Images API's ceiling per side, in logical pixels, before the density
     * multiplier. Mapbox rejects anything larger with a 422.
     */
    public const val MAX_SIDE_PX: Int = 1280

    /**
     * Pixels delivered per logical pixel: the request asks for `@2x`.
     *
     * The image that arrives is therefore up to 2560 px on a side, which is what the
     * phone decodes — 13 MB at RGB_565, the figure `Backdrop`'s KDoc sizes memory by.
     */
    public const val IMAGE_DENSITY: Int = 2

    /**
     * The coarsest delivered pixel worth fetching, in metres.
     *
     * **A backdrop is for recognising where the line went** — this road, not the one
     * beside it. That needs the road to be at least one pixel of the image, and the
     * narrowest thing a rider steers along is a carriageway about as wide as the
     * track this project assumes when no source says otherwise
     * ([MapScene.ASSUMED_TRACK_WIDTH_M]). So: derived, not tuned.
     *
     * At 13° north this fetches zoom 14 and above (4.6 m per delivered pixel) and
     * suppresses zoom 13 and below (9.3 m). In ground terms a ride is drawn over
     * imagery while its padded frame is at most 1280 x 9.31 m, about 11.9 km, on its
     * longer side, and plain past that with the reason in the footnote. Every trackday
     * sits far inside it: Aruani is fetched at zoom 17, where this is not approached.
     */
    public const val MAX_DELIVERED_METRES_PER_PIXEL: Double = MapScene.ASSUMED_TRACK_WIDTH_M

    /**
     * What to do about a backdrop for a map: fetch this exact view, or say why not.
     *
     * One answer for the phone and for `tdb map --satellite`. They used to share the
     * two functions underneath and disagree about what to feed them — the phone bounded
     * the fixes it drew (the usable ones), `tdb map` every record of the provider, so
     * on the Pixel walk of 2026-11-08 one asked Mapbox for 240x462 and the other for
     * 242x465, two different images of the same ride.
     */
    public sealed class Plan {
        public data class Fetch(
            public val bounds: GeoBounds,
            public val view: MercatorView,
            /** True when framed on the track, so the file is the one "Download track maps" fetched. */
            public val trackFramed: Boolean,
        ) : Plan()

        public data class Suppressed(public val reason: String) : Plan()
    }

    /**
     * The plan for a whole session's map: every usable fix, and the track when the map
     * draws it.
     *
     * This is the entry point both renderers use. It rebuilds the scene the phone
     * draws — [MapScene.of] over [Session.usableFixes] in the session's own frame —
     * so that the track is dropped exactly when the picture drops it
     * ([MapScene.TRACK_TOO_FAR_M]), and then delegates to [plan] on that scene.
     */
    public fun plan(session: Session, track: TrackDefinition?): Plan {
        val usable = session.usableFixes
        if (usable.isEmpty()) {
            return Plan.Suppressed("no usable GNSS fixes, so there is no ground to fetch imagery for")
        }
        val t0 = usable.first().tNanos
        val scene = MapScene.of(
            usable.map {
                MapFix(
                    it.geo.latDeg,
                    it.geo.lonDeg,
                    it.speedMps,
                    (it.tNanos - t0) / 1e9,
                    it.speedAccuracyMps,
                )
            },
            track,
            session.frame,
        )
        return plan(scene, session.frame, track)
    }

    /**
     * The plan for exactly what [scene] draws: its trajectory, and the centreline when
     * the scene kept the track.
     *
     * A track the scene dropped for being kilometres away is absent from the picture
     * and so from the imagery; bounding it anyway would frame a city ride and a circuit
     * 16 km off together, and the ride would be a few pixels in a corner.
     */
    public fun plan(scene: MapScene, frame: EnuFrame, track: TrackDefinition?): Plan {
        val ride = scene.trajectory.map { frame.toGeo(it.enu) } +
            scene.centreline.map { frame.toGeo(it) }
        return plan(ride, if (scene.centreline.isEmpty()) null else track)
    }

    /**
     * The plan for [ride], framed as [of] frames it.
     *
     * Suppressed, with the reason in a sentence, when there is nothing to frame or when the frame is too large for one image to show a road
     * ([MAX_DELIVERED_METRES_PER_PIXEL]). A picture that cannot show which road the
     * line is on is a picture we cannot stand behind, and fetching it would still cost
     * the rider up to a couple of megabytes of their data.
     */
    public fun plan(ride: List<GeoPoint>, track: TrackDefinition?): Plan {
        if (ride.isEmpty()) {
            return Plan.Suppressed("no usable GNSS fixes, so there is no ground to fetch imagery for")
        }
        // A GeoPoint cannot hold a NaN or out-of-range coordinate (its init refuses
        // one), so the ride's own positions are always finite. The bounds are still
        // checked: they are what reaches the request, and a NaN there is a 64-pixel
        // image of nowhere rather than an error.
        val bounds = of(ride, track)
        if (!bounds.isFinite) {
            return Plan.Suppressed("this session's positions do not bound a real area")
        }
        val view = MercatorView.cover(bounds, MAX_SIDE_PX)
        val delivered = view.metresPerPixel / IMAGE_DENSITY
        if (delivered > MAX_DELIVERED_METRES_PER_PIXEL) {
            return Plan.Suppressed(
                (
                    "this ride covers %.1f by %.1f km, and one image of that much ground " +
                        "puts %.0f m in each pixel — wider than a road — so none was fetched"
                    ).format(bounds.widthM / 1000.0, bounds.heightM / 1000.0, delivered),
            )
        }
        return Plan.Fetch(bounds, view, trackFramed = isTrackFramed(ride, track))
    }

    /** True when [of] would use the track's own frame, and so a cached image is reusable. */
    public fun isTrackFramed(ride: List<GeoPoint>, track: TrackDefinition?): Boolean =
        track != null && trackBounds(track)?.let { bounds ->
            ride.isNotEmpty() && ride.count { bounds.contains(it) } >= ride.size * MIN_RIDE_INSIDE_FRACTION
        } == true
}
