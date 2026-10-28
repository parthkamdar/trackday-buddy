package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.map.GeoBounds
import com.trackdaybuddy.core.map.WebMercator
import java.io.File
import java.net.URI
import java.net.http.HttpClient
import java.net.http.HttpRequest
import java.net.http.HttpResponse
import java.time.Duration
import java.util.Base64

/**
 * Fetches a Mapbox satellite image to sit behind a track map.
 *
 * Two things here are deliberate and both are about not leaking the token.
 *
 * It is never passed on the command line, because arguments are visible to every process
 * on the machine and land in shell history. It comes from `MAPBOX_TOKEN` or from a
 * gitignored `.mapbox-token` file.
 *
 * And the rendered SVG embeds the **image bytes**, never the request URL — a URL would
 * carry the token inside a file that exists to be looked at and sent to people.
 */
internal object Satellite {

    /** Raster-only style; returns JPEG. */
    private const val STYLE = "mapbox/satellite-v9"

    /** The API's hard ceiling per side, before the 2x density multiplier. */
    private const val MAX_SIDE_PX = 1280

    private const val TOKEN_ENV = "MAPBOX_TOKEN"
    private const val TOKEN_FILE = ".mapbox-token"

    data class Request(
        val url: String,
        val center: GeoPoint,
        val zoom: Int,
        val widthPx: Int,
        val heightPx: Int,
    )

    data class Image(val request: Request, val dataUri: String, val bytes: Int)

    /**
     * Builds the request for a view that contains [bounds].
     *
     * Centre-and-zoom, not a bounding box. A bbox request is fitted to the image's aspect
     * ratio by the server, which may widen the area it returns — and the overlay would
     * then be drawn for the box we asked for rather than the one we got, so the
     * trajectory would sit beside the track instead of on it, with nothing to indicate
     * anything went wrong. Centre and zoom are exactly reproducible on our side.
     */
    fun request(bounds: GeoBounds, widthPx: Int, heightPx: Int, token: String): Request {
        val w = widthPx.coerceAtMost(MAX_SIDE_PX)
        val h = heightPx.coerceAtMost(MAX_SIDE_PX)
        val zoom = WebMercator.zoomToFit(bounds, w, h)
        val c = bounds.center
        val url = buildString {
            append("https://api.mapbox.com/styles/v1/").append(STYLE).append("/static/")
            append("%.6f,%.6f,%d".format(c.lonDeg, c.latDeg, zoom))
            append("/").append(w).append("x").append(h).append("@2x")
            // attribution=false is only lawful when the credit appears elsewhere; the
            // renderer puts it in the footer of every map it draws.
            append("?attribution=false&logo=false&access_token=").append(token)
        }
        return Request(url, c, zoom, w, h)
    }

    /** Token from the environment, else a gitignored file, else null. Never from argv. */
    fun token(repoRoot: File): String? {
        System.getenv(TOKEN_ENV)?.trim()?.takeIf { it.isNotEmpty() }?.let { return it }
        val file = File(repoRoot, TOKEN_FILE)
        if (file.isFile) {
            file.readText().trim().takeIf { it.isNotEmpty() }?.let { return it }
        }
        return null
    }

    fun missingTokenHelp(): String =
        """
        No Mapbox token found, so the satellite backdrop was skipped.

        Put it in either place — never on the command line, where it would be visible to
        other processes and saved into shell history:

          export $TOKEN_ENV='pk....'
          echo 'pk....' > $TOKEN_FILE     # already gitignored

        The map still drew without it. That is the point of the fallback.
        """.trimIndent()

    fun fetch(request: Request): Result<Image> = runCatching {
        val client = HttpClient.newBuilder()
            .connectTimeout(Duration.ofSeconds(15))
            .followRedirects(HttpClient.Redirect.NORMAL)
            .build()
        val http = HttpRequest.newBuilder(URI.create(request.url))
            .timeout(Duration.ofSeconds(60))
            .header("User-Agent", "trackday-buddy/0.1")
            .GET()
            .build()
        val response = client.send(http, HttpResponse.BodyHandlers.ofByteArray())
        if (response.statusCode() != 200) {
            // Never echo the body or the URL: both can contain the token.
            error(
                "Mapbox returned HTTP ${response.statusCode()}. " +
                    when (response.statusCode()) {
                        401 -> "The token was rejected — check it is a public (pk....) token."
                        403 -> "The token is not allowed to use the Static Images API."
                        422 -> "The request was out of range (zoom or image size)."
                        429 -> "Rate limited; try again shortly."
                        else -> "Unexpected."
                    },
            )
        }
        val bytes = response.body()
        val mime = response.headers().firstValue("content-type").orElse("image/jpeg")
        Image(
            request = request,
            dataUri = "data:$mime;base64," + Base64.getEncoder().encodeToString(bytes),
            bytes = bytes.size,
        )
    }
}
