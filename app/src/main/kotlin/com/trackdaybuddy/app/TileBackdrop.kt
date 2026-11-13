package com.trackdaybuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.Rect
import android.graphics.RectF
import android.util.Log
import android.util.LruCache
import com.trackdaybuddy.core.map.MercatorView
import com.trackdaybuddy.core.map.Tile
import com.trackdaybuddy.core.map.TileGrid
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.Executors
import java.util.concurrent.ThreadFactory
import java.util.concurrent.atomic.AtomicInteger

/**
 * The backdrop as tiles, so the rider can zoom.
 *
 * [Backdrop] fetches one static image framed on the whole ride. That answers exactly
 * one framing and cannot be zoomed into, because the pixels for a closer look were
 * never in the file: a 6.75 km city ride resolves at 3.7 m per pixel, measured
 * 2026-11-13. This asks the same Web Mercator pyramid for whatever the rider is
 * currently looking at instead.
 *
 * **What this gives up.** ADR 0006 and 0012 chose one image per track precisely so a
 * backdrop is one file, fetched once, and still present in a paddock with no signal.
 * A tiled backdrop is many files whose set changes as the rider zooms, so "already
 * downloaded" stops being a single yes or no. [Backdrop] is deliberately left in place
 * and still used for the one-image path; this is the zoomable one.
 *
 * **What is unchanged, and is structural rather than promised.** No value a rider is
 * shown is computed from, or blocked by, a tile. Every tile may fail, and the map then
 * draws the geometry on its own ENU bounds exactly as it did before any of this
 * existed. Nothing here returns an error to the caller at all: a missing tile is a
 * blank square, not a failure.
 *
 * **The token** is compiled in from a gitignored file, never logged, and never written
 * into a cache path. Only the message of a failure is logged, never the URL.
 */
internal object TileBackdrop {

    private const val TAG = "tdb.tiles"

    /**
     * Which pyramid to draw.
     *
     * Satellite for a track — a rider wants their line on visible asphalt. A street
     * style for a city ride, where what matters is which roads were taken and tarmac
     * from 500 m up is an undifferentiated grey mat.
     */
    enum class Style(
        private val styleId: String,
        /** Highest zoom with real imagery; above it the provider upsamples silently. */
        val maxZoom: Int,
        val extension: String,
    ) {
        /**
         * Satellite, for a track: a rider wants their line on visible asphalt.
         *
         * 18, not [MercatorView.SATELLITE_MAX_ZOOM]'s old 17. That 17 came from a note
         * saying Aruani has no imagery above it; measured 2026-11-13, Aruani and
         * Bangalore are both sharp at 18 and visibly upsampled at 19 — a z19 tile of
         * the same ground comes back at a third of the bytes.
         */
        SATELLITE("satellite-v9", maxZoom = 18, extension = "jpg"),

        /**
         * Dark, named roads, legible at speed. Vector-rendered, so it stays sharp
         * wherever the rider zooms — there is no imagery to run out of.
         */
        STREETS("navigation-night-v1", maxZoom = 20, extension = "png"),
        ;

        /**
         * Both styles go through the Styles tile endpoint, including satellite.
         *
         * The raster source `v4/mapbox.satellite` is the more direct route and this
         * token cannot use it: checked 2026-11-13, it answered 429 on four attempts
         * over two minutes while the Styles endpoint served the same ground from the
         * same token in the same minute. A 429 rather than a 403 makes that look like
         * rate limiting, which is why it is written down here — the next person will
         * otherwise retry it for an hour.
         */
        fun url(tile: Tile, token: String): String =
            "https://api.mapbox.com/styles/v1/mapbox/$styleId/tiles/256/" +
                "${tile.zoom}/${tile.x}/${tile.y}@2x?access_token=$token"
    }

    /**
     * Tiles at @2x, so one 256-unit tile is 512 real pixels.
     *
     * The same convention [com.trackdaybuddy.core.map.BackdropFrame.IMAGE_DENSITY]
     * uses for the static image, so a mosaic drops into `MapView.Overlay` without the
     * projection or the fit changing.
     */
    const val DENSITY: Int = 2

    /** `MapView`'s own background, so a tile in flight looks like empty map. */
    private const val PENDING_COLOUR: Int = 0xff111318.toInt()

    /**
     * How much decoded imagery to keep in memory.
     *
     * One @2x tile is 512x512 in RGB_565, half a megabyte. A phone screen needs twelve
     * to twenty of them, and a pinch wants the level above and below as well, so this
     * holds a few screens' worth and no more.
     */
    private const val MEMORY_BYTES = 48 * 1024 * 1024

    private val memory = object : LruCache<String, Bitmap>(MEMORY_BYTES) {
        override fun sizeOf(key: String, value: Bitmap): Int = value.byteCount
    }

    /**
     * Four threads.
     *
     * Enough to fill a screen quickly over a paddock's one bar, few enough that a
     * pinch-and-fling does not open fifty sockets. Daemon threads: a half-finished
     * tile must never keep the process alive after the rider leaves the map.
     */
    private val pool = Executors.newFixedThreadPool(4, ThreadFactory { r ->
        Thread(r, "tdb-tile").apply { isDaemon = true; priority = Thread.MIN_PRIORITY }
    })

    /** Tiles already queued or in flight, so a redraw does not ask twice. */
    private val inFlight = ConcurrentHashMap.newKeySet<String>()

    /**
     * Bumped whenever the camera moves. Work for an older generation is dropped before
     * the socket is opened, which is how a fling does not spend the next minute
     * fetching ground nobody is looking at any more.
     */
    private val generation = AtomicInteger(0)

    /** Call when the camera changes: everything already queued is now stale. */
    fun invalidateGeneration(): Int = generation.incrementAndGet()

    /**
     * A bitmap for [view], with whatever tiles are already decoded drawn into it.
     *
     * Returns immediately. Tiles that are missing are requested in the background, and
     * [onTileReady] is called on a background thread each time one lands so the caller
     * can ask for another mosaic and redraw. Tiles that fail are simply never drawn.
     *
     * The bitmap is [DENSITY] times the view's logical size, matching the static
     * image's convention.
     */
    fun mosaic(
        context: Context,
        view: MercatorView,
        style: Style,
        onTileReady: () -> Unit,
    ): Mosaic = Mosaic(view, style).also { it.fill(context, onTileReady) }

    /**
     * A composed backdrop for one camera position, and the tiles it is still missing.
     *
     * It owns its bitmap for its whole life and draws arriving tiles into it. Composing
     * a fresh bitmap per arrival would allocate a screen-sized RGB_565 surface — about
     * 19 MB at @2x on a Pixel 10 — once per tile, twenty times over for one screen.
     */
    class Mosaic(val view: MercatorView, val style: Style) {

        val bitmap: Bitmap = Bitmap.createBitmap(
            (view.widthPx * DENSITY).coerceAtLeast(1),
            (view.heightPx * DENSITY).coerceAtLeast(1),
            Bitmap.Config.RGB_565,
        )

        private val canvas = Canvas(bitmap).apply {
            // A tile still in flight would otherwise be solid black — an RGB_565
            // bitmap has no alpha and starts at zero. Seen on the Pixel 10 on
            // 2026-11-13: one slow tile read as a rectangular hole punched in the
            // map, which looks like a rendering fault rather than like waiting.
            drawColor(PENDING_COLOUR)
        }
        private val paint = Paint(Paint.FILTER_BITMAP_FLAG)
        private val missing = TileGrid.cover(view).toMutableList()
        private val wanted = missing.size

        val tilesDrawn: Int get() = wanted - missing.size
        val tilesWanted: Int get() = wanted
        val isComplete: Boolean get() = missing.isEmpty()
        val isEmpty: Boolean get() = tilesDrawn == 0

        /**
         * Draw whatever is decoded already, and ask for the rest.
         *
         * **Memory only.** This runs on the main thread from `onDraw`, and decoding a
         * 512-pixel JPEG off the SD card there is a dropped frame per tile. Anything
         * not in memory goes to the pool, which reads the disk cache or the network and
         * calls back. Returns true if anything was drawn, so the caller only redraws
         * when the picture actually changed.
         */
        @Synchronized
        fun fill(context: Context, onTileReady: () -> Unit): Boolean {
            if (missing.isEmpty()) return false
            val gen = generation.get()
            var drew = false
            val each = missing.iterator()
            while (each.hasNext()) {
                val p = each.next()
                val tile = memory.get(key(style, p.tile))
                if (tile == null) {
                    request(context, style, p.tile, gen, onTileReady)
                    continue
                }
                val left = (p.left * DENSITY).toFloat()
                val top = (p.top * DENSITY).toFloat()
                canvas.drawBitmap(
                    tile,
                    Rect(0, 0, tile.width, tile.height),
                    RectF(left, top, left + p.sizePx * DENSITY, top + p.sizePx * DENSITY),
                    paint,
                )
                each.remove()
                drew = true
            }
            return drew
        }
    }

    /** Whether every tile for [view] is already decoded or on disk. */
    fun isCached(context: Context, view: MercatorView, style: Style): Boolean =
        TileGrid.cover(view).all { p ->
            memory.get(key(style, p.tile)) != null || cacheFile(context, style, p.tile).isFile
        }

    private fun request(
        context: Context,
        style: Style,
        tile: Tile,
        gen: Int,
        onTileReady: () -> Unit,
    ) {
        val key = key(style, tile)
        if (!inFlight.add(key)) return
        val token = BuildConfig.MAPBOX_TOKEN
        if (token.isBlank()) {
            inFlight.remove(key)
            return
        }
        pool.execute {
            try {
                // Dropped before the socket opens, not after: this is the whole point
                // of the generation counter.
                if (generation.get() != gen) return@execute
                // The disk cache is read here rather than on the main thread, because
                // decoding a 512-pixel JPEG costs a frame and a screen needs twenty.
                decodeFromDisk(context, style, tile)?.let {
                    memory.put(key, it)
                    onTileReady()
                    return@execute
                }
                val bytes = download(style.url(tile, token))
                val file = cacheFile(context, style, tile)
                file.parentFile?.mkdirs()
                // Through a temporary name: a half-written tile that still decodes is
                // worse than none, because it looks like a successful fetch.
                val tmp = File(file.parentFile, file.name + ".part")
                tmp.writeBytes(bytes)
                if (!tmp.renameTo(file)) tmp.delete()
                val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, options())
                if (bitmap != null) {
                    memory.put(key, bitmap)
                    onTileReady()
                }
            } catch (t: Throwable) {
                // The message, never the URL: the URL carries the token. A failed tile
                // is a blank square and nothing else changes.
                Log.w(TAG, "tile ${tile.zoom}/${tile.x}/${tile.y} unavailable: ${t.message}")
            } finally {
                inFlight.remove(key)
            }
        }
    }

    private fun decodeFromDisk(context: Context, style: Style, tile: Tile): Bitmap? {
        val file = cacheFile(context, style, tile)
        if (!file.isFile) return null
        val bitmap = BitmapFactory.decodeFile(file.path, options())
        // A truncated file from an interrupted write decodes to null. Drop it rather
        // than returning the same nothing forever.
        if (bitmap == null) file.delete()
        return bitmap
    }

    private fun key(style: Style, tile: Tile) =
        "${style.name}/${tile.zoom}/${tile.x}/${tile.y}"

    /**
     * One file per tile, under a directory per style and zoom.
     *
     * The token is not part of this and must never be: a cache path is written to
     * disk, listed by `adb`, and read in bug reports.
     */
    private fun cacheFile(context: Context, style: Style, tile: Tile): File =
        File(
            File(context.getExternalFilesDir(null), "tiles/${style.name}/${tile.zoom}"),
            "${tile.x}_${tile.y}.${style.extension}",
        )

    /** RGB_565, which halves what a screen of imagery costs. See [Backdrop]. */
    private fun options() = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.RGB_565
    }

    /** `HttpURLConnection`, not `java.net.http.HttpClient` — see [Backdrop.download]. */
    private fun download(url: String): ByteArray {
        val connection = (URL(url).openConnection() as HttpURLConnection).apply {
            connectTimeout = 10_000
            readTimeout = 20_000
            instanceFollowRedirects = true
            setRequestProperty("User-Agent", "trackday-buddy/0.1")
        }
        try {
            val code = connection.responseCode
            if (code != HttpURLConnection.HTTP_OK) {
                error(
                    "HTTP $code. " + when (code) {
                        401 -> "The token was rejected — it must be a public pk.... token."
                        403 -> "The token may not use the Tiles API."
                        404 -> "No tile there at this zoom."
                        429 -> "Rate limited."
                        else -> "Unexpected."
                    },
                )
            }
            return connection.inputStream.use { it.readBytes() }
        } finally {
            connection.disconnect()
        }
    }
}
