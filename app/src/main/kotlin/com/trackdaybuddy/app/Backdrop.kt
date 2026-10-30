package com.trackdaybuddy.app

import android.content.Context
import android.graphics.Bitmap
import android.graphics.BitmapFactory
import android.util.Log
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
 */
internal object Backdrop {

    /** Raster-only style; returns JPEG. */
    private const val STYLE = "mapbox/satellite-v9"

    /** The API's hard ceiling per side, before the @2x density multiplier. */
    private const val MAX_SIDE_PX = 1280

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
     * The image for [bounds] at [widthPx] x [heightPx], from disk if it is there.
     *
     * Blocking. Call it off the main thread.
     */
    fun fetch(context: Context, bounds: GeoBounds, widthPx: Int, heightPx: Int): Result<Image> {
        val w = widthPx.coerceIn(1, MAX_SIDE_PX)
        val h = heightPx.coerceIn(1, MAX_SIDE_PX)
        val view = MercatorView.fit(bounds, w, h)

        val cached = cacheFile(context, view)
        if (cached.isFile && System.currentTimeMillis() - cached.lastModified() < MAX_AGE_MS) {
            BitmapFactory.decodeFile(cached.path)?.let {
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
            val bitmap = BitmapFactory.decodeByteArray(bytes, 0, bytes.size)
                ?: error("Mapbox returned ${bytes.size} bytes that are not an image")
            Image(bitmap, view, fromCache = false)
        }.onFailure {
            // The message, never the URL: the URL carries the token.
            Log.w(TAG, "backdrop unavailable: ${it.message}")
        }
    }

    /**
     * Whether an image for this view is already on the device.
     *
     * Lets the map say "no signal and nothing cached" rather than spending fifteen
     * seconds in a connect timeout before saying the same thing.
     */
    fun isCached(context: Context, bounds: GeoBounds, widthPx: Int, heightPx: Int): Boolean {
        val view = MercatorView.fit(
            bounds, widthPx.coerceIn(1, MAX_SIDE_PX), heightPx.coerceIn(1, MAX_SIDE_PX),
        )
        return cacheFile(context, view).isFile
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
        append("/").append(view.widthPx).append("x").append(view.heightPx).append("@2x")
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
