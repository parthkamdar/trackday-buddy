package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.format.track.TrackLine
import kotlin.math.cos
import kotlin.math.max
import kotlin.math.sin

/**
 * The geometry behind a track map, with no drawing in it.
 *
 * Deliberately separate from any renderer. The desktop harness draws SVG and the phone
 * will draw a Canvas, and both must agree about where things are — that is the "one
 * implementation of the maths" rule (CLAUDE.md), and a map that disagrees with the
 * timing is worse than no map, because it looks authoritative.
 *
 * Everything here is in the session's ENU frame, metres. Latitude and longitude come in
 * at the edge and do not travel further.
 */
public object TrackMap {

    /**
     * The two endpoints of a timing line, in ENU metres.
     *
     * A [TrackLine] is stored as a centre, a direction of travel and a width, because
     * that is how RaceChrono stores one. The drawn line is **perpendicular** to the
     * direction of travel — it is the gate you ride through, not the path you ride along,
     * and getting that ninety degrees wrong produces a map that looks plausible and is
     * useless.
     *
     * With no bearing recorded we cannot know which way the gate faces, so the line is
     * drawn east-west and [LineGeometry.bearingKnown] says so. A renderer should show
     * that differently rather than implying a direction the file never carried.
     */
    public fun lineGeometry(line: TrackLine, frame: EnuFrame): LineGeometry {
        // At the frame's own altitude, not at sea level. A `.tdbtrack` carries no
        // altitude for a timing line, and defaulting to zero puts the gate 900 m below
        // Bangalore — which tilts the ENU conversion just enough to shift the line
        // sideways by ~1.4e-10 m. That is nothing, until a fix lands exactly on the gate
        // and ends up on the wrong side of it, losing a real crossing.
        val centre = frame.toEnu(
            GeoPoint(line.centerLatDeg, line.centerLonDeg, frame.origin.altM),
        )
        val bearingKnown = line.bearingDeg != null
        val travelRad = Math.toRadians(line.bearingDeg ?: 0.0)
        // Bearing is clockwise from north; ENU x is east and y is north. The gate runs
        // across the direction of travel, so rotate by a further 90 degrees.
        val acrossRad = travelRad + Math.PI / 2
        val half = line.widthM / 2.0
        val dx = half * sin(acrossRad)
        val dy = half * cos(acrossRad)
        return LineGeometry(
            name = line.name,
            centre = centre,
            a = Vec3(centre.x - dx, centre.y - dy, centre.z),
            b = Vec3(centre.x + dx, centre.y + dy, centre.z),
            travelEast = sin(travelRad),
            travelNorth = cos(travelRad),
            bearingKnown = bearingKnown,
            widthM = line.widthM,
        )
    }

    /** Bounds of a set of ENU points, expanded by [paddingM] on every side. */
    public fun bounds(points: List<Vec3>, paddingM: Double = 20.0): MapBounds {
        require(points.isNotEmpty()) { "cannot bound an empty set of points" }
        var minX = Double.MAX_VALUE
        var maxX = -Double.MAX_VALUE
        var minY = Double.MAX_VALUE
        var maxY = -Double.MAX_VALUE
        for (p in points) {
            if (p.x < minX) minX = p.x
            if (p.x > maxX) maxX = p.x
            if (p.y < minY) minY = p.y
            if (p.y > maxY) maxY = p.y
        }
        return MapBounds(
            minEastM = minX - paddingM,
            maxEastM = maxX + paddingM,
            minNorthM = minY - paddingM,
            maxNorthM = maxY + paddingM,
        )
    }
}

public data class LineGeometry(
    val name: String,
    val centre: Vec3,
    /** One end of the gate. */
    val a: Vec3,
    /** The other end. */
    val b: Vec3,
    /** Unit direction of travel through the gate, east component. */
    val travelEast: Double,
    /** Unit direction of travel through the gate, north component. */
    val travelNorth: Double,
    /** False when the source file recorded no bearing, so the drawn angle is a guess. */
    val bearingKnown: Boolean,
    val widthM: Double,
)

public data class MapBounds(
    val minEastM: Double,
    val maxEastM: Double,
    val minNorthM: Double,
    val maxNorthM: Double,
) {
    public val widthM: Double get() = maxEastM - minEastM
    public val heightM: Double get() = maxNorthM - minNorthM

    /**
     * Metres per drawn unit, so that the whole extent fits inside [viewWidth] x
     * [viewHeight] **at equal scale on both axes**.
     *
     * Equal scale is not a nicety. A track stretched to fill a viewport has corners that
     * are the wrong shape, and a rider reading their own line off it would be looking at
     * a lie.
     */
    public fun metresPerUnit(viewWidth: Double, viewHeight: Double): Double =
        max(widthM / viewWidth, heightM / viewHeight)

    /** Projects an ENU point into view coordinates, y growing downward as screens do. */
    public fun project(point: Vec3, viewWidth: Double, viewHeight: Double): Pair<Double, Double> {
        val scale = metresPerUnit(viewWidth, viewHeight)
        // Centre the drawing in whichever axis has slack.
        val offsetX = (viewWidth - widthM / scale) / 2.0
        val offsetY = (viewHeight - heightM / scale) / 2.0
        val x = (point.x - minEastM) / scale + offsetX
        val y = viewHeight - ((point.y - minNorthM) / scale + offsetY)
        return x to y
    }

    /**
     * The inverse of [project]: where on the ground a point on the screen is.
     *
     * This is how a rider places a start/finish by touching the map, so it has to be
     * the exact inverse — a tap that lands a few metres from where the finger went is
     * a gate a few metres from where they meant it, and the whole reason the line is
     * placed by hand is that those metres matter (handbook/10-product-spec.html §2.5).
     */
    public fun unproject(
        viewX: Double,
        viewY: Double,
        viewWidth: Double,
        viewHeight: Double,
    ): Vec3 {
        val scale = metresPerUnit(viewWidth, viewHeight)
        val offsetX = (viewWidth - widthM / scale) / 2.0
        val offsetY = (viewHeight - heightM / scale) / 2.0
        val east = (viewX - offsetX) * scale + minEastM
        val north = (viewHeight - viewY - offsetY) * scale + minNorthM
        return Vec3(east, north, 0.0)
    }
}
