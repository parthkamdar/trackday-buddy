package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.atan
import kotlin.math.floor
import kotlin.math.ln
import kotlin.math.log2
import kotlin.math.sinh
import kotlin.math.tan

/**
 * Web Mercator (EPSG:3857), the projection every tile and static-image provider uses.
 *
 * We do all our own geometry in local ENU metres ([com.trackdaybuddy.core.geo.EnuFrame]),
 * and that does not change. This exists for one job: when a trajectory is drawn *over a
 * satellite image*, the image is in Mercator, so the overlay has to be too, or the line
 * sits next to the track instead of on it. Over a kilometre the two projections differ
 * by centimetres — far below GNSS noise — but they differ in a way that **grows with
 * distance from the centre**, which is exactly the look of a map that is subtly wrong.
 *
 * Positions are expressed as a fraction of the world square, 0..1, east from the
 * antimeridian and south from the top. Multiply by the world size in pixels at a given
 * zoom to get pixels.
 */
public object WebMercator {

    /** Tile edge in pixels. 256 is the universal convention, Mapbox included. */
    public const val TILE_SIZE: Int = 256

    /** The latitude where the Mercator square closes. Beyond it, y runs away to infinity. */
    public const val MAX_LATITUDE_DEG: Double = 85.05112878

    /** World fraction east, 0 at -180 degrees, 1 at +180. */
    public fun xFraction(lonDeg: Double): Double = (lonDeg + 180.0) / 360.0

    /** World fraction south, 0 at the top of the square. */
    public fun yFraction(latDeg: Double): Double {
        val lat = latDeg.coerceIn(-MAX_LATITUDE_DEG, MAX_LATITUDE_DEG)
        val rad = Math.toRadians(lat)
        return (1.0 - ln(tan(rad) + 1.0 / kotlin.math.cos(rad)) / PI) / 2.0
    }

    public fun lonDegrees(xFraction: Double): Double = xFraction * 360.0 - 180.0

    public fun latDegrees(yFraction: Double): Double =
        Math.toDegrees(atan(sinh(PI * (1.0 - 2.0 * yFraction))))

    /** World square size in pixels at [zoom]. */
    public fun worldPixels(zoom: Int): Double = TILE_SIZE.toDouble() * Math.pow(2.0, zoom.toDouble())

    /**
     * The largest integer zoom at which [bounds] still fits inside [widthPx] x [heightPx].
     *
     * Integer because a static-image request may only ask for a whole zoom level, and
     * rounding *down* because rounding up would crop the track rather than pad it.
     */
    public fun zoomToFit(bounds: GeoBounds, widthPx: Int, heightPx: Int, maxZoom: Int = 22): Int {
        val xSpan = abs(xFraction(bounds.maxLonDeg) - xFraction(bounds.minLonDeg))
        val ySpan = abs(yFraction(bounds.minLatDeg) - yFraction(bounds.maxLatDeg))
        if (xSpan <= 0.0 && ySpan <= 0.0) return maxZoom
        val zx = if (xSpan > 0) log2(widthPx / (xSpan * TILE_SIZE)) else Double.MAX_VALUE
        val zy = if (ySpan > 0) log2(heightPx / (ySpan * TILE_SIZE)) else Double.MAX_VALUE
        return floor(minOf(zx, zy)).toInt().coerceIn(0, maxZoom)
    }

    /**
     * Where a point lands in an image of [widthPx] x [heightPx] centred on [center] at
     * [zoom], in image pixels with y downward.
     *
     * This is the function that has to agree with the provider exactly. If it is wrong,
     * nothing errors — the map just quietly lies.
     */
    public fun toImagePixels(
        point: GeoPoint,
        center: GeoPoint,
        zoom: Int,
        widthPx: Int,
        heightPx: Int,
    ): Pair<Double, Double> {
        val world = worldPixels(zoom)
        val cx = xFraction(center.lonDeg) * world
        val cy = yFraction(center.latDeg) * world
        val px = xFraction(point.lonDeg) * world
        val py = yFraction(point.latDeg) * world
        return (px - cx + widthPx / 2.0) to (py - cy + heightPx / 2.0)
    }

    /** Ground resolution in metres per pixel, which sets the scale bar. */
    public fun metresPerPixel(latDeg: Double, zoom: Int): Double {
        val equatorial = 2.0 * PI * EARTH_RADIUS_M / worldPixels(zoom)
        return equatorial * kotlin.math.cos(Math.toRadians(latDeg))
    }

    /** The sphere Web Mercator is defined on. Not the WGS84 ellipsoid, deliberately. */
    public const val EARTH_RADIUS_M: Double = 6_378_137.0
}

/** A latitude/longitude bounding box. */
public data class GeoBounds(
    val minLatDeg: Double,
    val minLonDeg: Double,
    val maxLatDeg: Double,
    val maxLonDeg: Double,
) {
    public val centerLatDeg: Double get() = (minLatDeg + maxLatDeg) / 2.0
    public val centerLonDeg: Double get() = (minLonDeg + maxLonDeg) / 2.0
    public val center: GeoPoint get() = GeoPoint(centerLatDeg, centerLonDeg)

    /**
     * Whether every edge is a real coordinate.
     *
     * A NaN anywhere here does not fail: `zoomToFit` falls through to its maximum zoom
     * and `MercatorView.cover` to its minimum size, and the result is a 64-pixel
     * request centred on NaN that the provider rejects or, worse, a stub that gets
     * cached. So it is checked before anything is fetched.
     */
    public val isFinite: Boolean
        get() = minLatDeg.isFinite() && minLonDeg.isFinite() &&
            maxLatDeg.isFinite() && maxLonDeg.isFinite() &&
            minLatDeg in -90.0..90.0 && maxLatDeg in -90.0..90.0 &&
            minLonDeg in -180.0..180.0 && maxLonDeg in -180.0..180.0

    /** North-south extent in metres, on the sphere. Good to well under a percent at ride scale. */
    public val heightM: Double
        get() = Math.toRadians(maxLatDeg - minLatDeg) * WebMercator.EARTH_RADIUS_M

    /** East-west extent in metres at the box's middle latitude. */
    public val widthM: Double
        get() = Math.toRadians(maxLonDeg - minLonDeg) * WebMercator.EARTH_RADIUS_M *
            kotlin.math.cos(Math.toRadians(centerLatDeg))

    /** Whether [point] is inside the box. Used to decide whether an image still frames a ride. */
    public fun contains(point: GeoPoint): Boolean =
        point.latDeg in minLatDeg..maxLatDeg && point.lonDeg in minLonDeg..maxLonDeg

    /** The same box grown by [fraction] of its own span on every side. */
    public fun padded(fraction: Double): GeoBounds {
        val padLat = (maxLatDeg - minLatDeg) * fraction
        val padLon = (maxLonDeg - minLonDeg) * fraction
        return GeoBounds(
            minLatDeg - padLat, minLonDeg - padLon, maxLatDeg + padLat, maxLonDeg + padLon,
        )
    }

    public companion object {
        public fun of(points: List<GeoPoint>, padFraction: Double = 0.06): GeoBounds {
            require(points.isNotEmpty()) { "cannot bound an empty set of points" }
            var minLat = Double.MAX_VALUE
            var maxLat = -Double.MAX_VALUE
            var minLon = Double.MAX_VALUE
            var maxLon = -Double.MAX_VALUE
            for (p in points) {
                if (p.latDeg < minLat) minLat = p.latDeg
                if (p.latDeg > maxLat) maxLat = p.latDeg
                if (p.lonDeg < minLon) minLon = p.lonDeg
                if (p.lonDeg > maxLon) maxLon = p.lonDeg
            }
            val padLat = (maxLat - minLat) * padFraction
            val padLon = (maxLon - minLon) * padFraction
            return GeoBounds(minLat - padLat, minLon - padLon, maxLat + padLat, maxLon + padLon)
        }
    }
}
