package com.trackdaybuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.net.ConnectivityManager
import android.util.Log
import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.core.map.GeoBounds
import com.trackdaybuddy.core.map.MercatorView
import java.io.File
import java.net.HttpURLConnection
import java.net.URL
import java.util.Locale

/**
 * The satellite image behind the map, fetched once and then kept.
 *
 * ADR 0006 chose a satellite backdrop over an OSM data layer and set one hard rule:
 * **no value a rider is shown may be computed from, or blocked by, a tile.** The
 * desktop got this the day before `MapView` existed; the phone got only the degraded
 * fallback, which is why
 * a ride over unmapped tarmac has been a coloured squiggle on black. This is the other
 * half.
 *
 * Three things here are about the trackday rather than the code.
 *
 * **It caches to disk.** A paddock has one bar of signal if it has any. The first look
 * at a circuit with coverage puts the image on the device, and every look after that
 * is offline — including the one in the pits between sessions, which is when the map
 * is actually opened.
 *
 * **Failure is silent and total.** No token, no signal, a 429, a decoded bitmap that
 * came back null: all of them mean the map draws as it did yesterday. The rider is
 * told the backdrop is missing and nothing else changes, because the geometry, the
 * timing lines and the tap-to-place all work without it.
 *
 * **The token never appears in anything that leaves the phone.** It is compiled in
 * from a gitignored file, never logged, and never written into the cache's filename.
 *
 * **Away from a circuit the image is fetched when the map is opened**, framed on the
 * ride rather than a track, because there is no track to have fetched it for in
 * advance. That needs a connection at the moment the map is opened, so what happens on
 * mobile data is a decision, made in [com.trackdaybuddy.app.ui.Backdrops]: a rider is
 * asked before their data is spent, and nothing is fetched behind their back.
 */
internal object Backdrop {

    /** Raster-only style; returns JPEG. */
    private const val STYLE = "mapbox/satellite-v9"

    /** The API's hard ceiling per side, before the @2x density multiplier. Shared with `tdb map`. */
    private const val MAX_SIDE_PX = BackdropFrame.MAX_SIDE_PX

    private const val TAG = "tdb.backdrop"

    /**
     * How long a cached image stays good.
     *
     * Satellite imagery of a racetrack changes on a scale of years. The expiry exists
     * so a tile fetched while the track was being resurfaced is not kept forever, not
     * because anything moves.
     */
    private const val MAX_AGE_MS = 180L * 24 * 60 * 60 * 1000

    data class Image(val bitmap: Bitmap, val view: MercatorView, val fromCache: Boolean)

    /** Why there is no backdrop, in a sentence that goes under the map. */
    data class Missing(val reason: String)

    fun hasToken(): Boolean = BuildConfig.MAPBOX_TOKEN.isNotBlank()

    /**
     * The image covering [bounds], from disk if it is there.
     *
     * **The size is derived from the ground, not from the view it will be drawn in.**
     * That is what makes the cache useful: a request framed on a screen depends on the
     * phone, the orientation and the height of the caption above the map, so no two
     * looks ask for the same file. Framed on the ground, a track's imagery is one file
     * that is still there in a paddock with no signal
     * ([com.trackdaybuddy.core.map.BackdropFrame]).
     *
     * The zoom is capped at [MercatorView.SATELLITE_MAX_ZOOM] by `cover` itself, so
     * the phone and `tdb map --satellite` ask for the same thing. Above that ceiling
     * Mapbox upsamples rather than failing, which is why this was a blur and not an
     * error (handbook/17-first-trackday-rca.html §F7).
     *
     * Blocking. Call it off the main thread.
     */
    fun fetch(context: Context, bounds: GeoBounds): Result<Image> =
        fetch(context, MercatorView.cover(bounds, MAX_SIDE_PX))

    /**
     * The image for exactly [view], from disk if it is there.
     *
     * The form a map screen uses: the view comes from [BackdropFrame.plan], which is
     * the same call `tdb map --satellite` makes, so the two ask for the same file.
     *
     * Blocking. Call it off the main thread.
     */
    fun fetch(context: Context, view: MercatorView): Result<Image> {
        val cached = cacheFile(context, view)
        if (cached.isFile && System.currentTimeMillis() - cached.lastModified() < MAX_AGE_MS) {
            BitmapFactory.decodeFile(cached.path, decodeOptions())?.let {
                return Result.success(Image(it, view, fromCache = true))
            }
            // A truncated file from an interrupted write decodes to null. Drop it
            // rather than returning the same failure forever.
            cached.delete()
        }

        val token = BuildConfig.MAPBOX_TOKEN
        if (token.isBlank()) {
            return Result.failure(
                IllegalStateException(
                    "no Mapbox token was compiled into this build, so there is no backdrop",
                ),
            )
        }

        return runCatching {
            val bytes = download(url(view, token))
            // Write through a temporary file: a half-written cache entry that decodes
            // is worse than none, because it looks like a successful fetch.
            val tmp = File(cached.parentFile, cached.name + ".part")
            tmp.writeBytes(bytes)
            if (!tmp.renameTo(cached)) tmp.delete()
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size, decodeOptions())
                ?: error("Mapbox returned ${bytes.size} bytes that are not an image")
            // What was asked for, never the URL. Enough to compare against
            // `tdb map --satellite` on the same session, or to spot an upsampled zoom.
            Log.i(
                TAG,
                "fetched z${view.zoom} ${view.widthPx}x${view.heightPx}@${BackdropFrame.IMAGE_DENSITY}x, " +
                    "${bytes.size / 1024} KB, ${bitmap.width}x${bitmap.height} decoded",
            )
            Image(bitmap, view, fromCache = false)
        }.onFailure {
            // The message, never the URL: the URL carries the token.
            Log.w(TAG, "backdrop unavailable: ${it.message}")
        }
    }

    /**
     * Whether the image covering [bounds] is already on the device.
     *
     * Lets a screen say "no signal and nothing cached" rather than spending fifteen
     * seconds in a connect timeout before saying the same thing.
     */
    fun isCached(context: Context, bounds: GeoBounds): Boolean =
        isCached(context, MercatorView.cover(bounds, MAX_SIDE_PX))

    fun isCached(context: Context, view: MercatorView): Boolean = cacheFile(context, view).isFile

    /** What kind of connection a fetch would go over right now. */
    enum class Network { NONE, METERED, UNMETERED }

    /**
     * Read once, when the map opens, and not watched: a rider who walks into wifi can
     * reopen the map.
     *
     * `isActiveNetworkMetered` rather than "is this cellular": a phone tethered to
     * another phone's hotspot is on wifi and still metered, and that is the case where
     * someone else's data plan is being spent.
     */
    fun network(context: Context): Network {
        val cm = context.getSystemService(ConnectivityManager::class.java) ?: return Network.NONE
        if (cm.activeNetwork == null) return Network.NONE
        return if (cm.isActiveNetworkMetered) Network.METERED else Network.UNMETERED
    }

    /**
     * RGB_565, which halves what a backdrop costs in memory.
     *
     * The image is an opaque JPEG, so there is no alpha channel to keep, and at
     * 1280x1280 fetched at @2x the bitmap is 2560 px on a side — 26 MB in ARGB_8888
     * and 13 MB here. The map holds one of these while a lap detail screen may hold
     * another, and a satellite photograph loses nothing a rider can see at 16-bit
     * colour.
     */
    private fun decodeOptions() = BitmapFactory.Options().apply {
        inPreferredConfig = Bitmap.Config.RGB_565
    }

    /**
     * One file per framing.
     *
     * Keyed on everything that changes the pixels — style, centre, zoom, size — and on
     * nothing that does not. The centre is rounded to five decimal places, about a
     * metre, so that two sessions framed a hand's width apart share one image instead
     * of fetching twice.
     */
    private fun cacheFile(context: Context, view: MercatorView): File {
        val dir = File(context.getExternalFilesDir(null), "backdrops").apply { mkdirs() }
        val key = "%s_%.5f_%.5f_z%d_%dx%d".format(
            Locale.ROOT,
            STYLE.substringAfter('/'),
            view.center.latDeg,
            view.center.lonDeg,
            view.zoom,
            view.widthPx,
            view.heightPx,
        )
        return File(dir, "$key.jpg")
    }

    private fun url(view: MercatorView, token: String): String = buildString {
        append("https://api.mapbox.com/styles/v1/").append(STYLE).append("/static/")
        append("%.6f,%.6f,%d".format(Locale.ROOT, view.center.lonDeg, view.center.latDeg, view.zoom))
        append("/").append(view.widthPx).append("x").append(view.heightPx)
        append("@").append(BackdropFrame.IMAGE_DENSITY).append("x")
        // attribution=false is only lawful because the credit is drawn in the map's
        // footer on every frame. See MapActivity.
        append("?attribution=false&logo=false&access_token=").append(token)
    }

    /**
     * `HttpURLConnection`, not `java.net.http.HttpClient`.
     *
     * The latter is Java 11 and reaches Android only at API 34; this app runs on an
     * API 31 Note 10. That is the same mistake as `InputStream.readNBytes`, which
     * meant reading a session on the phone had never once worked (ADR 0009), so it is
     * worth naming rather than discovering again.
     */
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
                    "Mapbox returned HTTP $code. " + when (code) {
                        401 -> "The token was rejected — it must be a public pk.... token."
                        403 -> "The token may not use the Static Images API."
                        422 -> "The request was out of range (zoom or image size)."
                        429 -> "Rate limited; try again shortly."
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
