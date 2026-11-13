package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.GeoPoint
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

/**
 * The tile grid has to agree with the provider exactly, for the same reason
 * [WebMercator.toImagePixels] does: nothing errors when it is wrong, the backdrop
 * simply sits a little way from the track.
 */
class TileGridTest {

    private fun view(lat: Double, lon: Double, zoom: Int, w: Int, h: Int) =
        MercatorView(GeoPoint(lat, lon), zoom, w, h)

    @Test
    fun `a view exactly one tile wide at the origin is that one tile`() {
        // Zoom 0 is a single 256-pixel tile holding the whole world, centred at 0,0.
        val tiles = TileGrid.cover(view(0.0, 0.0, 0, 256, 256))
        assertEquals(1, tiles.size)
        assertEquals(Tile(0, 0, 0), tiles[0].tile)
        assertEquals(0.0, tiles[0].left, 1e-9)
        assertEquals(0.0, tiles[0].top, 1e-9)
    }

    @Test
    fun `placements reconstruct the projection of their own corner`() {
        // The load-bearing property: drawing a tile at its placement puts the ground it
        // covers where MercatorView.project would have put it. If these two ever
        // disagree the imagery slides out from under the line.
        val v = view(12.8768, 77.7427, 17, 640, 480)
        for (p in TileGrid.cover(v)) {
            val world = WebMercator.worldPixels(p.tile.zoom)
            val cornerLon = WebMercator.lonDegrees(p.tile.x * 256.0 / world)
            val cornerLat = WebMercator.latDegrees(p.tile.y * 256.0 / world)
            val (px, py) = v.project(GeoPoint(cornerLat, cornerLon))
            assertTrue(
                abs(px - p.left) < 1e-6 && abs(py - p.top) < 1e-6,
                "tile ${p.tile} placed at (${p.left}, ${p.top}) but its corner projects to ($px, $py)",
            )
        }
    }

    @Test
    fun `a view covers its whole area with no hole`() {
        val v = view(12.8768, 77.7427, 16, 500, 300)
        val tiles = TileGrid.cover(v)
        assertTrue(tiles.isNotEmpty())
        // Every pixel of the view falls inside some tile.
        for (x in 0 until v.widthPx step 17) {
            for (y in 0 until v.heightPx step 17) {
                val hit = tiles.any {
                    x >= it.left && x < it.left + it.sizePx && y >= it.top && y < it.top + it.sizePx
                }
                assertTrue(hit, "pixel ($x, $y) is covered by no tile")
            }
        }
    }

    @Test
    fun `tiles are not repeated`() {
        val v = view(12.8768, 77.7427, 16, 900, 700)
        val tiles = TileGrid.cover(v)
        assertEquals(tiles.size, tiles.map { it.tile }.toSet().size, "a tile was fetched twice")
    }

    @Test
    fun `rows above and below the square are dropped, columns wrap`() {
        // Near the pole the view runs off the top of the pyramid. Asking for y = -1
        // returns an error page, which would then be cached as if it were imagery.
        val polar = TileGrid.cover(view(85.0, 0.0, 2, 512, 512))
        assertTrue(polar.all { it.tile.y in 0 until 4 }, "a row outside the square was requested")

        // Longitude wraps, so a view straddling the antimeridian is served by real
        // tiles on both edges of the pyramid.
        val wrapped = TileGrid.cover(view(0.0, 179.9, 2, 512, 256))
        assertTrue(wrapped.all { it.tile.x in 0 until 4 }, "a column outside the square was requested")
        assertTrue(wrapped.map { it.tile.x }.toSet().size > 1)
    }

    @Test
    fun `zooming in buys more tiles over the same ground, not a blurrier picture`() {
        // The reason for going tiled at all. The counts are not exactly 4x because a
        // view straddles tile edges by an amount that depends on where its centre
        // falls, so this asserts the direction and the rough factor, not an identity.
        val near = TileGrid.cover(view(12.8768, 77.7427, 17, 512, 512)).size
        val closer = TileGrid.cover(view(12.8768, 77.7427, 18, 1024, 1024)).size
        assertTrue(closer > near * 2, "expected roughly 4x the tiles, got $near then $closer")
        assertTrue(closer < near * 6, "expected roughly 4x the tiles, got $near then $closer")
    }

    @Test
    fun `a degenerate view asks for nothing`() {
        // A non-finite centre cannot reach here: GeoPoint refuses to hold one, which is
        // why cover's own finiteness check is belt and braces rather than the guard.
        assertTrue(TileGrid.cover(view(0.0, 0.0, 5, 0, 100)).isEmpty())
        assertTrue(TileGrid.cover(view(0.0, 0.0, -1, 100, 100)).isEmpty())
        assertEquals(0, TileGrid.tileCount(view(0.0, 0.0, 5, 100, 0)))
    }
}
