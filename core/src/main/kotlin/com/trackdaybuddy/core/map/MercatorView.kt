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
 * drawn over a tile (handbook/10-product-spec.html §2.6).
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

        /**
         * The smallest view that covers [bounds], at the largest zoom fitting in
         * [maxSidePx].
         *
         * Unlike [fit], the image's shape comes from the subject rather than from
         * whatever rectangle it is going to be drawn in, and that is the whole point.
         * A view-shaped request makes the image depend on the phone, the orientation
         * and the height of the caption above the map, so two looks at the same
         * circuit ask for two different images and neither can be reused. A
         * subject-shaped request is a pure function of the ground, so the imagery for
         * a track is **one file, fetched once, and still there in a paddock with no
         * signal** — which is the only condition under which a backdrop is worth
         * having at all.
         *
         * The renderer is then responsible for fitting a differently-shaped image
         * into its rectangle without distorting it.
         *
         * [maxZoom] defaults to [SATELLITE_MAX_ZOOM], because asking for more than the
         * imagery holds buys nothing and costs sharpness.
         */
        public fun cover(
            bounds: GeoBounds,
            maxSidePx: Int,
            maxZoom: Int = SATELLITE_MAX_ZOOM,
        ): MercatorView {
            val side = maxSidePx.coerceAtLeast(MIN_SIDE_PX)
            val zoom = WebMercator.zoomToFit(bounds, side, side, maxZoom)
            val world = WebMercator.worldPixels(zoom)
            val wPx = kotlin.math.abs(
                WebMercator.xFraction(bounds.maxLonDeg) - WebMercator.xFraction(bounds.minLonDeg),
            ) * world
            val hPx = kotlin.math.abs(
                WebMercator.yFraction(bounds.minLatDeg) - WebMercator.yFraction(bounds.maxLatDeg),
            ) * world
            return MercatorView(
                center = bounds.center,
                zoom = zoom,
                widthPx = ceilToInt(wPx).coerceIn(MIN_SIDE_PX, side),
                heightPx = ceilToInt(hPx).coerceIn(MIN_SIDE_PX, side),
            )
        }

        private fun ceilToInt(value: Double): Int =
            if (value.isFinite()) kotlin.math.ceil(value).toInt() else MIN_SIDE_PX

        /** Below this a static image is too small to be worth drawing, or to request. */
        public const val MIN_SIDE_PX: Int = 64

        /**
         * The highest zoom the satellite style has real imagery at.
         *
         * **This limit is the imagery's, not ours.** A static-image request above the
         * provider's coverage does not fail — it returns an upsampled blur at the size
         * asked for, which on the phone looks exactly like a rendering bug. That is
         * what happened on 2026-11-01: the 215 m frame around Aruani fits zoom 19,
         * [cover] asked for zoom 19, and the backdrop came back soft
         * (handbook/17-first-trackday-rca.html §F7, item D1).
         *
         * **18, corrected 2026-11-13.** This was 17, from a note that Aruani has no
         * imagery above 17. That was wrong. Fetched and compared at the same centre:
         * Aruani and Bangalore are both sharp at zoom 18 — kerbs, cars and road
         * markings — and visibly upsampled at 19. Capping at 17 threw away four times
         * the pixels everywhere, which is most of why the map read as vague.
         *
         * So this is a ceiling on *what we request*, not a judgement about what is
         * useful to see. Raise it only when there is imagery to raise it to, which is
         * a per-provider fact rather than anything about this code. The tiled backdrop
         * keeps its own per-style ceiling, because a vector street style has no such
         * limit at all (`TileBackdrop.Style.maxZoom`).
         */
        public const val SATELLITE_MAX_ZOOM: Int = 18
    }
}
