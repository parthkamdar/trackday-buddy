package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint

/**
 * A fixed window onto the Web Mercator world: a centre, a zoom and a size in pixels.
 *
 * This is what a satellite image *is*. Every static-image provider returns exactly
 * this, and an overlay drawn in anything else sits beside the track rather than on it.
 *
 * Centre-and-zoom rather than a bounding box, and that is not a preference. A bbox
 * request is refitted to the image's aspect ratio by the server, which may widen the
 * area it returns — the overlay would then be drawn for the box we asked for instead
 * of the box we got, and nothing would indicate anything was wrong. A centre and an
 * integer zoom are exactly reproducible on our side.
 *
 * Holding it as a type, rather than passing four numbers around, is what stops the
 * phone and `tdb map` from each deciding their own framing. They already share
 * [MapScene] for everything drawn in ENU; this is the same argument for everything
 * drawn over a tile (docs/10-product-spec.md §2.6).
 */
public data class MercatorView(
    public val center: GeoPoint,
    public val zoom: Int,
    public val widthPx: Int,
    public val heightPx: Int,
) {

    /** Ground metres per image pixel at the centre latitude. Sets the scale bar. */
    public val metresPerPixel: Double
        get() = WebMercator.metresPerPixel(center.latDeg, zoom)

    /** Where [point] lands in the image, pixels from the top-left, y downward. */
    public fun project(point: GeoPoint): Pair<Double, Double> =
        WebMercator.toImagePixels(point, center, zoom, widthPx, heightPx)

    /**
     * The inverse of [project].
     *
     * Needed because the rider places a start/finish by touching the picture, and a
     * touch over a backdrop has to resolve to the same ground position the line is
     * then drawn at. A forward projection without its inverse is a map you can look
     * at but not use.
     */
    public fun unproject(x: Double, y: Double): GeoPoint {
        val world = WebMercator.worldPixels(zoom)
        val cx = WebMercator.xFraction(center.lonDeg) * world
        val cy = WebMercator.yFraction(center.latDeg) * world
        val px = x - widthPx / 2.0 + cx
        val py = y - heightPx / 2.0 + cy
        return GeoPoint(
            WebMercator.latDegrees((py / world).coerceIn(0.0, 1.0)),
            WebMercator.lonDegrees(px / world),
        )
    }

    public companion object {

        /**
         * The largest view of [bounds] that still fits inside [widthPx] x [heightPx].
         *
         * Zoom rounds down, so the subject is padded rather than cropped. A map that
         * cuts off the corner the rider opened it to look at is worse than one with a
         * margin.
         */
        public fun fit(bounds: GeoBounds, widthPx: Int, heightPx: Int, maxZoom: Int = 22): MercatorView =
            MercatorView(
                center = bounds.center,
                zoom = WebMercator.zoomToFit(bounds, widthPx, heightPx, maxZoom),
                widthPx = widthPx,
                heightPx = heightPx,
            )
    }
}
