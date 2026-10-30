package com.trackdaybuddy.app.ui

import android.app.Activity
import android.util.Log
import com.trackdaybuddy.app.Backdrop
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.format.track.TrackDefinition
import kotlin.concurrent.thread

/**
 * Putting a satellite backdrop behind a [MapView], wired once.
 *
 * Two screens draw a map now — the whole session and a single lap — and a third will.
 * The decisions are all in [BackdropFrame] and [Backdrop]; what is left is the order of
 * events, and duplicating that is how one screen ends up framing its imagery on the
 * ride while another frames it on the track, with the same two maps looking subtly
 * different for no reason a rider could ever work out.
 *
 * Everything here is best-effort by design. No token, no signal, nothing cached: the
 * map draws exactly as it did before, and a footnote says which of those it was rather
 * than leaving the rider to wonder whether the screen is broken (ADR 0006, ADR 0011).
 */
internal object Backdrops {

    private const val TAG = "tdb.map"

    /**
     * Fetch and attach the imagery for [ride], and report what happened in a sentence.
     *
     * Returns the worker so the caller can interrupt it on destroy. The view's size is
     * deliberately not consulted: the image is framed on the ground, so there is
     * nothing to wait for layout for.
     */
    fun bind(
        activity: Activity,
        mapView: MapView,
        ride: List<GeoPoint>,
        track: TrackDefinition?,
        frame: EnuFrame,
        note: (String) -> Unit,
    ): Thread? {
        if (ride.isEmpty()) return null
        if (!Backdrop.hasToken()) {
            note("No satellite backdrop: this build has no Mapbox token.")
            return null
        }
        val bounds = BackdropFrame.of(ride, track)
        val cached = Backdrop.isCached(activity, bounds)

        return thread(name = "backdrop") {
            val result = Backdrop.fetch(activity, bounds)
            activity.runOnUiThread {
                if (activity.isFinishing) return@runOnUiThread
                result
                    .onSuccess {
                        mapView.overlay = MapView.Overlay(it.bitmap, it.view, frame)
                        note(
                            "satellite © Mapbox © OpenStreetMap © Maxar" +
                                if (it.fromCache) " (cached on this phone)" else "",
                        )
                    }
                    .onFailure { why ->
                        Log.w(TAG, "no backdrop: ${why.message}")
                        note(explain(why, track, cached))
                    }
            }
        }
    }

    /**
     * Why there is no backdrop, said so the rider knows whether to do anything.
     *
     * "Unable to resolve host api.mapbox.com" is true and useless. The thing a rider
     * needs to know in a paddock is that this is fixable at home and not at the
     * circuit, so that is what it says.
     */
    private fun explain(why: Throwable, track: TrackDefinition?, wasCached: Boolean): String {
        val message = why.message ?: why::class.simpleName.orEmpty()
        val offline = message.contains("Unable to resolve host") ||
            message.contains("Failed to connect") ||
            message.contains("Network is unreachable") ||
            message.contains("timeout", ignoreCase = true)
        return when {
            offline && !wasCached && track != null ->
                "No satellite backdrop: this phone is offline and ${track.name}'s " +
                    "imagery was never downloaded. Download it from the Actions tab " +
                    "while you have signal — once it is on the phone it works in the " +
                    "paddock."
            offline && !wasCached ->
                "No satellite backdrop: this phone is offline and nothing is cached " +
                    "for here. The map below is complete without it."
            offline -> "No satellite backdrop: offline, and the cached image would not open."
            else -> "No satellite backdrop: $message"
        }
    }
}
