package com.trackdaybuddy.core.geo

import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.sin
import kotlin.math.sqrt

/** A WGS84 geodetic position. Degrees and metres. */
public data class GeoPoint(
    val latDeg: Double,
    val lonDeg: Double,
    val altM: Double = 0.0,
) {
    init {
        require(latDeg in -90.0..90.0) { "latitude out of range: $latDeg" }
        require(lonDeg in -180.0..180.0) { "longitude out of range: $lonDeg" }
    }
}

/**
 * Local East-North-Up frame, metres, tangent to the ellipsoid at [origin].
 *
 * Every piece of geometry in this project happens here. Latitude and longitude exist
 * only at ingest and export (handbook/11-engineering.html §6) — a degree of longitude is not a
 * degree of latitude, and doing trigonometry on degrees is the classic way to produce
 * results that are subtly wrong everywhere except the equator.
 *
 * One frame is created per session, at the first good fix. Over the few kilometres of a
 * circuit the flat-tangent approximation costs far less than the GNSS noise does.
 */
public class EnuFrame(public val origin: GeoPoint) {

    private val originEcef = geodeticToEcef(origin)
    private val sinLat = sin(Math.toRadians(origin.latDeg))
    private val cosLat = cos(Math.toRadians(origin.latDeg))
    private val sinLon = sin(Math.toRadians(origin.lonDeg))
    private val cosLon = cos(Math.toRadians(origin.lonDeg))

    /** East, north, up in metres relative to [origin]. */
    public fun toEnu(point: GeoPoint): Vec3 {
        val p = geodeticToEcef(point)
        val dx = p.x - originEcef.x
        val dy = p.y - originEcef.y
        val dz = p.z - originEcef.z
        return Vec3(
            x = -sinLon * dx + cosLon * dy,
            y = -sinLat * cosLon * dx - sinLat * sinLon * dy + cosLat * dz,
            z = cosLat * cosLon * dx + cosLat * sinLon * dy + sinLat * dz,
        )
    }

    public fun toGeo(enu: Vec3): GeoPoint {
        val dx = -sinLon * enu.x - sinLat * cosLon * enu.y + cosLat * cosLon * enu.z
        val dy = cosLon * enu.x - sinLat * sinLon * enu.y + cosLat * sinLon * enu.z
        val dz = cosLat * enu.y + sinLat * enu.z
        return ecefToGeodetic(
            Vec3(originEcef.x + dx, originEcef.y + dy, originEcef.z + dz),
        )
    }

    public companion object {
        /** WGS84 semi-major axis, metres. */
        public const val WGS84_A: Double = 6_378_137.0

        /** WGS84 flattening. */
        public const val WGS84_F: Double = 1.0 / 298.257223563

        /** First eccentricity squared. */
        public const val WGS84_E2: Double = WGS84_F * (2.0 - WGS84_F)

        private val WGS84_B: Double = WGS84_A * (1.0 - WGS84_F)
        private val EP2: Double = (WGS84_A * WGS84_A - WGS84_B * WGS84_B) / (WGS84_B * WGS84_B)

        public fun geodeticToEcef(p: GeoPoint): Vec3 {
            val lat = Math.toRadians(p.latDeg)
            val lon = Math.toRadians(p.lonDeg)
            val sinLat = sin(lat)
            val cosLat = cos(lat)
            val n = WGS84_A / sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
            return Vec3(
                x = (n + p.altM) * cosLat * cos(lon),
                y = (n + p.altM) * cosLat * sin(lon),
                z = (n * (1.0 - WGS84_E2) + p.altM) * sinLat,
            )
        }

        /**
         * Bowring's closed-form inverse. Accurate to well under a millimetre for any
         * altitude we will ever see, and without the iteration a Newton solve needs.
         */
        public fun ecefToGeodetic(ecef: Vec3): GeoPoint {
            val p = hypot(ecef.x, ecef.y)
            if (p < 1e-9) {
                // On the polar axis: longitude is undefined, latitude is +/-90.
                val lat = if (ecef.z >= 0) 90.0 else -90.0
                return GeoPoint(lat, 0.0, abs(ecef.z) - WGS84_B)
            }
            val theta = atan2(ecef.z * WGS84_A, p * WGS84_B)
            val sinTheta = sin(theta)
            val cosTheta = cos(theta)
            val lat = atan2(
                ecef.z + EP2 * WGS84_B * sinTheta * sinTheta * sinTheta,
                p - WGS84_E2 * WGS84_A * cosTheta * cosTheta * cosTheta,
            )
            val lon = atan2(ecef.y, ecef.x)
            val sinLat = sin(lat)
            val n = WGS84_A / sqrt(1.0 - WGS84_E2 * sinLat * sinLat)
            val alt = p / cos(lat) - n
            return GeoPoint(Math.toDegrees(lat), Math.toDegrees(lon), alt)
        }
    }
}
