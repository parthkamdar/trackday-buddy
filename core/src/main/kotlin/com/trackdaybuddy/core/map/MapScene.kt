package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.format.track.TrackDefinition
import kotlin.math.abs
import kotlin.math.log10
import kotlin.math.pow
import kotlin.math.roundToInt

/**
 * Everything a map draws, worked out once.
 *
 * Two renderers draw this: the phone's `MapView`, with a `Canvas`, and `tdb map`, with
 * SVG. **A map that disagrees with the timing is worse than no map, because it looks
 * authoritative** (handbook/10-product-spec.html §2.6) — and two renderers that each decide
 * for themselves where the track is, how wide to draw it and what counts as fast are
 * two maps that will eventually disagree with each other as well.
 *
 * So the decisions live here and the renderers only know about pixels: the projection,
 * the width to draw a track that does not state one, the speed normalisation, and the
 * sentences that have to appear next to the picture for it to be honest.
 */
public data class MapScene(
    public val bounds: MapBounds,
    /** The track outline in ENU metres. Empty when the track has no centreline. */
    public val centreline: List<Vec3>,
    public val trackWidthM: Double,
    /** One entry per GNSS fix, in time order. */
    public val trajectory: List<MapPoint>,
    public val timingLines: List<MapLine>,
    public val topSpeedMps: Double,
    public val trackName: String?,
    /** ODbL credit owed by the track file, or empty. Must be drawn when it is not. */
    public val attribution: String,
    /**
     * What a rider must be told for the picture not to mislead.
     *
     * Always carries the sampling caveat: at 1 Hz and 100 km/h consecutive fixes are
     * ~28 m apart, so the line between two dots is drawn and not measured.
     */
    public val notes: List<String>,
    /**
     * Fixes the receiver reported no speed for. They are drawn, in
     * [SpeedScale.NO_SPEED_RGB], because their positions are real; their colour is not
     * a speed, and [notes] says so whenever this is not zero.
     */
    public val fixesWithoutSpeed: Int = 0,
) {
    /**
     * Whether [topSpeedMps] is a speed anyone measured.
     *
     * False when not one fix carried a speed. [topSpeedMps] is then only the floor the
     * colour ramp divides by, and printing it as "top 0 km/h" would state a
     * measurement nobody made.
     */
    public val topSpeedKnown: Boolean get() = fixesWithoutSpeed < trajectory.size
    public val isEmpty: Boolean get() = trajectory.isEmpty() && centreline.isEmpty()

    public companion object {

        /**
         * How wide to draw a track that does not say how wide it is.
         *
         * An assumption, stated rather than hidden: OSM carries no width for Aruani,
         * and a kart circuit runs 6-8 m. Once a centreline is averaged from the
         * rider's own laps the width can be measured from how much of it they actually
         * use, which is both real and more useful (handbook/10-product-spec.html §2.6).
         */
        public const val ASSUMED_TRACK_WIDTH_M: Double = 7.0

        /** Below this, every fix is effectively stationary and the colour means nothing. */
        public const val MIN_MEANINGFUL_TOP_SPEED_MPS: Double = 0.1

        public const val SAMPLING_NOTE: String =
            "dots are fixes; the line between them is drawn, not measured"

        /**
         * How far a track may sit from the ride before drawing both is useless.
         *
         * Bounding the track and the ride together is right when they are tens of
         * metres apart — a gate in the infield is exactly what a rider opens the map
         * to find. It is catastrophic when they are kilometres apart: a commute 15 km
         * from the nearest circuit produced a scene 11.8 km across, where on a phone
         * the whole ride is a 140-pixel squiggle beside a 70-pixel blob and the map
         * reads as blank. Past this, the ride is drawn alone and a note says why.
         */
        public const val TRACK_TOO_FAR_M: Double = 3_000.0

        /**
         * @param fixes in time order, as recorded.
         * @param frame the session frame. Everything is projected into it, including
         *   the track, so the two cannot be a lever arm apart.
         */
        public fun of(
            fixes: List<MapFix>,
            track: TrackDefinition?,
            frame: EnuFrame,
            paddingM: Double = 20.0,
        ): MapScene {
            val points = fixes.map { frame.toEnu(GeoPoint(it.latDeg, it.lonDeg)) }

            // A track kilometres from where the rider went is not context, it is a
            // second subject — and framing both shrinks the one they came to look at
            // until it is invisible. Drop it, and say so.
            val rideCentre = centreOf(points)
            val farAwayM = track?.let { distanceToRide(it, frame, rideCentre) }
            val tooFar = farAwayM != null && farAwayM > TRACK_TOO_FAR_M
            val drawnTrack = if (tooFar) null else track

            val centreline = drawnTrack?.centerline.orEmpty()
                .map { frame.toEnu(GeoPoint(it.latDeg, it.lonDeg)) }

            // The top speed in THIS session, never an absolute scale: a slow session
            // must not render as a failure (handbook/10-product-spec.html §2.6).
            //
            // Over the speeds the receiver reported, and only those. A fix with no
            // speed is NaN from log v3 on, and `maxOfOrNull` returns NaN if any element
            // is NaN — so one unreported speed used to make the whole session's top
            // speed NaN, every colour NaN, and `SpeedScale.rgb` threw on the first
            // fix. That was 49 of 2907 records on road-bangalore-pocket-r3 and 9 of
            // 800 on the Pixel walk: the ordinary case, not an edge.
            // Throttle and brakes, where the receiver's own figures support saying so.
            val samples = fixes.map {
                RideDynamics.Sample(it.tSeconds, it.speedMps, it.speedAccuracyMps)
            }
            val phases = RideDynamics.classify(samples)
            val withoutPhase = phases.count { it == RidePhase.UNKNOWN }
            val phaseResolutionMps2 = RideDynamics.resolutionMps2(samples)

            val withoutSpeed = fixes.count { !it.speedMps.isFinite() }
            val top = fixes.asSequence()
                .map { it.speedMps }
                .filter { it.isFinite() }
                .maxOrNull()
                ?.takeIf { it > MIN_MEANINGFUL_TOP_SPEED_MPS }
                ?: MIN_MEANINGFUL_TOP_SPEED_MPS

            val lines = buildList {
                drawnTrack?.startFinish?.let {
                    add(MapLine(TrackMap.lineGeometry(it, frame), isStartFinish = true))
                }
                drawnTrack?.sectors.orEmpty().forEach {
                    add(MapLine(TrackMap.lineGeometry(it, frame), isStartFinish = false))
                }
                drawnTrack?.unclassifiedLines.orEmpty().forEach {
                    add(MapLine(TrackMap.lineGeometry(it, frame), isStartFinish = false))
                }
            }

            val notes = buildList {
                add(SAMPLING_NOTE)
                if (tooFar) {
                    add(
                        ("%s is %.0f km away, so only your own line is drawn")
                            .format(track?.name ?: "the nearest track", farAwayM!! / 1000.0),
                    )
                }
                if (centreline.size < 2) {
                    add("no centreline for this track, so only your own line is drawn")
                } else {
                    add(
                        "track drawn at an assumed %.0f m wide; no source states its width"
                            .format(ASSUMED_TRACK_WIDTH_M),
                    )
                }
                if (lines.any { !it.geometry.bearingKnown }) {
                    add("a dashed gate has no bearing, so its drawn angle is a guess")
                }
                if (withoutSpeed > 0) {
                    add(
                        "no speed reported for %d of %d fixes; those are grey, not slow"
                            .format(withoutSpeed, fixes.size),
                    )
                }
                // Said out loud rather than left to be inferred from a map with no red
                // on it. On a receiver whose speed uncertainty is the size of ordinary
                // braking this is most of the ride, and that is the honest result.
                if (withoutPhase > fixes.size / 2 && fixes.isNotEmpty()) {
                    add(
                        ("throttle and braking colours need speed accuracy this receiver " +
                            "did not give for %d of %d fixes; those keep the speed colours")
                            .format(withoutPhase, fixes.size),
                    )
                } else if (phaseResolutionMps2.isFinite()) {
                    // The sensitivity, not just the colours. Blue is "no change this
                    // receiver could see", which is a limit of the measurement and not
                    // a description of the riding — and a rider reading a blue line
                    // through a corner deserves to know which of the two it is.
                    add(
                        ("green is on the throttle and red on the brakes; this receiver " +
                            "resolves about %.1f m/s\u00b2, so gentler than that reads as steady")
                            .format(phaseResolutionMps2),
                    )
                }
            }

            return MapScene(
                // Lines are bounded too: an imported gate sitting 25 m off the
                // circuit, or in another field entirely, is exactly the thing a rider
                // opens the map to find, and cropping it out hides it.
                bounds = boundsOf(
                    points + centreline + lines.flatMap { listOf(it.geometry.a, it.geometry.b) },
                    paddingM,
                ),
                centreline = centreline,
                trackWidthM = ASSUMED_TRACK_WIDTH_M,
                trajectory = points.mapIndexed { i, enu ->
                    MapPoint(
                        enu = enu,
                        speedMps = fixes[i].speedMps,
                        phase = phases[i],
                        // NaN for a fix with no speed, deliberately: `coerceIn` would
                        // pass a NaN through anyway, and any finite stand-in would be a
                        // speed nobody measured. SpeedScale turns it into grey.
                        speedFraction = fixes[i].speedMps.let { v ->
                            if (v.isFinite()) (v / top).coerceIn(0.0, 1.0) else Double.NaN
                        },
                    )
                },
                timingLines = lines,
                topSpeedMps = top,
                trackName = drawnTrack?.name,
                attribution = drawnTrack?.attribution.orEmpty(),
                notes = notes,
                fixesWithoutSpeed = withoutSpeed,
            )
        }

        private fun centreOf(points: List<Vec3>): Vec3 =
            if (points.isEmpty()) {
                Vec3(0.0, 0.0, 0.0)
            } else {
                Vec3(points.sumOf { it.x } / points.size, points.sumOf { it.y } / points.size, 0.0)
            }

        /** Nearest part of the track to the middle of the ride, metres. */
        private fun distanceToRide(
            track: TrackDefinition,
            frame: EnuFrame,
            rideCentre: Vec3,
        ): Double? {
            val anchors = track.centerline.map { GeoPoint(it.latDeg, it.lonDeg) } +
                listOfNotNull(track.startFinish).map { GeoPoint(it.centerLatDeg, it.centerLonDeg) }
            if (anchors.isEmpty()) return null
            return anchors.minOf { (frame.toEnu(it) - rideCentre).horizontalNorm }
        }

        /**
         * Bounds, or a degenerate square when there is nothing to bound.
         *
         * A session with no usable fixes and a track with no centreline is a real
         * case — it is what a log recorded indoors looks like. The screen that opens
         * on it must say so, which it cannot do if building the scene threw.
         */
        private fun boundsOf(points: List<Vec3>, paddingM: Double): MapBounds =
            if (points.isEmpty()) {
                MapBounds(-paddingM, paddingM, -paddingM, paddingM)
            } else {
                TrackMap.bounds(points, paddingM)
            }

        /**
         * A round number of metres for a scale bar about [roughM] long.
         *
         * 1, 2, 5 or 10 times a power of ten. A bar labelled "137 m" is a bar nobody
         * reads a distance off.
         */
        public fun niceScaleMetres(roughM: Double): Double {
            if (roughM <= 0 || !roughM.isFinite()) return 1.0
            val magnitude = 10.0.pow(log10(roughM).toInt().toDouble())
            return listOf(1.0, 2.0, 5.0, 10.0)
                .map { it * magnitude }
                .minByOrNull { abs(it - roughM) }
                ?: roughM
        }
    }
}

/**
 * The only thing a map needs from a GNSS fix.
 *
 * [tSeconds] and [speedAccuracyMps] are here for [RideDynamics], which colours the
 * line by what the rider was doing to the brakes. Both are required rather than
 * defaulted: a caller that silently passed neither would get a map that quietly never
 * showed a brake point, and nothing would say why. Pass `Double.NaN` where the source
 * genuinely has no figure — the phase is then [RidePhase.UNKNOWN] and the segment
 * falls back to the speed gradient.
 */
public data class MapFix(
    public val latDeg: Double,
    public val lonDeg: Double,
    public val speedMps: Double,
    /** Seconds from the session start. NaN if the source carries no time. */
    public val tSeconds: Double,
    /** The receiver's 1-sigma speed uncertainty, or NaN if it reported none. */
    public val speedAccuracyMps: Double,
)

/** One fix, placed and coloured. */
public data class MapPoint(
    public val enu: Vec3,
    /** The receiver's speed, or NaN when it reported none. */
    public val speedMps: Double,
    /**
     * Throttle, brakes or neither, as far as this receiver's own uncertainty allows.
     *
     * [RidePhase.UNKNOWN] is common and is not a defect — see [RideDynamics]. Hand it
     * to [PhaseScale], which falls back to the speed ramp for it.
     */
    public val phase: RidePhase = RidePhase.UNKNOWN,
    /**
     * 0 at a standstill, 1 at this session's top speed. Relative, never absolute.
     *
     * NaN when [speedKnown] is false. Hand it to [SpeedScale], which draws that as
     * grey; never coerce it to a number.
     */
    public val speedFraction: Double,
) {
    public val speedKnown: Boolean get() = speedMps.isFinite()
}

public data class MapLine(
    public val geometry: LineGeometry,
    public val isStartFinish: Boolean,
) {
    /** What is written beside it, including the caveat when there is one. */
    public val label: String
        get() = if (geometry.bearingKnown) geometry.name else "${geometry.name} (no bearing)"
}

/**
 * Speed as colour: blue at a standstill through to yellow at this session's fastest.
 *
 * Packed 0xRRGGBB so both renderers can use the same ramp — Android wants an int,
 * SVG wants six hex digits, and a ramp written twice is a ramp that drifts.
 */
public object SpeedScale {

    /**
     * A fix whose speed was never reported: neutral grey, outside the ramp.
     *
     * Not the ramp's slow end. Drawing an unreported speed as "slowest" would be a
     * measurement nobody made, and on a pocket ride that is mostly the stretches the
     * receiver struggled on — exactly where a false "slow" would be believed.
     */
    public const val NO_SPEED_RGB: Int = 0x9aa4b4

    /**
     * The colour for [fraction] of this session's top speed.
     *
     * Total: a non-finite fraction is [NO_SPEED_RGB] rather than an exception.
     * `coerceIn` passes NaN straight through, because every comparison against NaN is
     * false, and `roundToInt` then throws — which is how one missing speed used to
     * stop `tdb map` drawing anything at all.
     */
    public fun rgb(fraction: Double): Int {
        if (!fraction.isFinite()) return NO_SPEED_RGB
        val t = fraction.coerceIn(0.0, 1.0)
        val r = (60 + 195 * t).roundToInt()
        val g = (110 + 100 * t).roundToInt()
        val b = (230 - 150 * t).roundToInt()
        return (r shl 16) or (g shl 8) or b
    }

    /** The same colour as `#rrggbb`, for SVG and anything else that wants text. */
    public fun hex(fraction: Double): String = "#%06x".format(rgb(fraction))
}
