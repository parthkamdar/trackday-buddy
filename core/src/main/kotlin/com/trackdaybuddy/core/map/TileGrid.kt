package com.trackdaybuddy.core.map

import kotlin.math.floor
import kotlin.math.max
import kotlin.math.min

/**
 * One raster tile in the Web Mercator pyramid.
 *
 * `x` runs east from the antimeridian and `y` south from the top, which is the
 * convention every raster provider uses, Mapbox included. There are `2^zoom` of each.
 */
public data class Tile(
    public val zoom: Int,
    public val x: Int,
    public val y: Int,
)

/**
 * Where one tile lands inside a [MercatorView], in that view's logical pixels.
 *
 * [left] and [top] may be negative, and the tile may extend past the view's far edge:
 * a tile is 256 pixels wherever its corner happens to fall, and cropping is the
 * renderer's business, not the grid's.
 */
public data class TilePlacement(
    public val tile: Tile,
    public val left: Double,
    public val top: Double,
) {
    public val sizePx: Int get() = WebMercator.TILE_SIZE
}

/**
 * Which tiles cover a [MercatorView], and where each one sits in it.
 *
 * This is what replaces the single static image. A static image is one request that
 * answers one framing: it cannot be zoomed into, because the pixels for a closer look
 * were never in the file. Tiles are the same Web Mercator pyramid the static endpoint
 * renders from, addressed directly, so a closer look is a different set of requests
 * rather than a different picture of the same resolution.
 *
 * **What this costs, and it is deliberate.** ADR 0006 and 0012 chose one image per
 * track precisely so a backdrop is one file, fetched once, and still present in a
 * paddock with no signal. A tiled backdrop is many files whose set changes as the
 * rider zooms, so "already downloaded" stops being a single yes or no. The rule those
 * ADRs made load-bearing is untouched and still is: no value a rider is shown may be
 * computed from, or blocked by, a tile. A view with no tiles draws the geometry on its
 * own ENU bounds, exactly as before.
 *
 * Everything here is integer pyramid arithmetic with no provider in it, so it is the
 * same grid for satellite imagery, a street style, or anything else served as 256-pixel
 * tiles.
 */
public object TileGrid {

    /**
     * The tiles covering [view], in reading order, each with its offset in the view.
     *
     * Out-of-range rows are dropped rather than clamped: above the top of the Mercator
     * square and below its bottom there is no imagery, and asking for `y = -1` returns
     * an error page that would be cached as though it were a picture. Columns wrap
     * instead, because longitude does.
     *
     * Returns an empty list for a view with no area, or one whose zoom is negative.
     */
    public fun cover(view: MercatorView): List<TilePlacement> {
        if (view.widthPx <= 0 || view.heightPx <= 0 || view.zoom < 0) return emptyList()
        val size = WebMercator.TILE_SIZE
        val span = 1 shl view.zoom
        val world = WebMercator.worldPixels(view.zoom)
        val centreX = WebMercator.xFraction(view.center.lonDeg) * world
        val centreY = WebMercator.yFraction(view.center.latDeg) * world
        if (!centreX.isFinite() || !centreY.isFinite()) return emptyList()
        val originX = centreX - view.widthPx / 2.0
        val originY = centreY - view.heightPx / 2.0

        val firstCol = floor(originX / size).toInt()
        val lastCol = floor((originX + view.widthPx - 1.0) / size).toInt()
        val firstRow = max(0, floor(originY / size).toInt())
        val lastRow = min(span - 1, floor((originY + view.heightPx - 1.0) / size).toInt())
        if (lastRow < firstRow) return emptyList()

        val out = ArrayList<TilePlacement>()
        for (row in firstRow..lastRow) {
            for (col in firstCol..lastCol) {
                out += TilePlacement(
                    tile = Tile(view.zoom, wrapColumn(col, span), row),
                    left = col.toDouble() * size - originX,
                    top = row.toDouble() * size - originY,
                )
            }
        }
        return out
    }

    /**
     * How many tiles [cover] would return. Cheap enough to ask before fetching.
     *
     * A view the size of a phone screen is four to twelve tiles; one pinched out to a
     * whole city is hundreds. The caller decides what it is willing to pay for.
     */
    public fun tileCount(view: MercatorView): Int = cover(view).size

    /**
     * Longitude wraps, so a column off one edge is a real tile on the other.
     *
     * `Math.floorMod` would say this in one line and is Java 8, but [TileGrid] is read
     * by people checking the arithmetic, and the explicit form is the one they can
     * check. A negative `col` from a view straddling the antimeridian is the only case
     * that exercises it.
     */
    private fun wrapColumn(col: Int, span: Int): Int {
        val m = col % span
        return if (m < 0) m + span else m
    }
}
