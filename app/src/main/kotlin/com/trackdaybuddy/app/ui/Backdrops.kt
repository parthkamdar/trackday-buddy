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
     * Returns the worker so the caller can interrupt it on destroy, or null when
     * nothing was started. The view's size is deliberately not consulted: the image is
     * framed on the ground, so there is nothing to wait for layout for.
     *
     * The order of the checks is the policy:
     *
     * 1. **[BackdropFrame.plan] first.** A ride too large for one image to show a road
     *    is drawn without one, and the footnote says why, before any network is
     *    considered. The same call decides for `tdb map --satellite`, so the phone
     *    and the desktop ask for the same image.
     * 2. **A cached image is used whatever the connection**, including in a build with
     *    no token: the file is already on the phone and costs nothing to open.
     * 3. **No connection, no wait.** Said at once instead of after a ten-second
     *    connect timeout.
     * 4. **On a metered connection, ask.** A friend lent this app is spending their own
     *    data plan, and may be on a 20 MB month; a map opened to look at a line must
     *    not quietly pull an image of up to a couple of megabytes. With [offer], the
     *    screen shows a button and the fetch starts on the tap; without one, the
     *    footnote says so. Unmetered connections fetch straight away.
     *
     * **Lazily, and only from here.** Nothing fetches a ride's imagery when a session
     * ends or in the background; the image is requested when someone opens the map,
     * which is the only moment anyone has shown they want a picture. That is the
     * cheapest policy and the easiest to defend on a phone whose owner did not choose
     * this app's costs: the token ships in builds handed to other riders, so the
     * person paying for the data is often not the person who installed the app. The
     * price is that a city ride first opened without signal has no backdrop; reopening
     * the map with a connection fixes that, and the footnote says so.
     *
     * Shipping the token does not make it guaranteed. A developer build without
     * `.mapbox-token`, a 429, a dead connection and an undecodable response all still
     * end in a footnote and a complete map, never in a missing number (ADR 0006).
     *
     * "Download track maps" on the main screen is not routed through here: pressing it
     * is already the rider asking, on whatever connection they are on.
     *
     * @param offer shows a way to start the download, labelled with the sentence it is
     *   given, and calls the function it is given when the rider asks. Null where a
     *   screen has no room for one.
     */
    fun bind(
        activity: Activity,
        mapView: MapView,
        ride: List<GeoPoint>,
        track: TrackDefinition?,
        frame: EnuFrame,
        note: (String) -> Unit,
        offer: ((String, () -> Thread) -> Unit)? = null,
    ): Thread? {
        if (ride.isEmpty()) return null
        val plan = when (val p = BackdropFrame.plan(ride, track)) {
            is BackdropFrame.Plan.Suppressed -> {
                Log.i(TAG, "no backdrop: ${p.reason}")
                note("No satellite backdrop: ${p.reason}.")
                return null
            }
            is BackdropFrame.Plan.Fetch -> p
        }

        val cached = Backdrop.isCached(activity, plan.view)
        if (!cached) {
            if (!Backdrop.hasToken()) {
                note("No satellite backdrop: this build has no Mapbox token.")
                return null
            }
            when (Backdrop.network(activity)) {
                Backdrop.Network.NONE -> {
                    note(offline(track, plan.trackFramed))
                    return null
                }
                Backdrop.Network.METERED -> {
                    if (offer == null) {
                        note(
                            "No satellite backdrop: this phone is on mobile data and the " +
                                "image is not on it yet. Open the session's map to download it.",
                        )
                    } else {
                        offer(
                            "On mobile data, so the satellite image was not downloaded. " +
                                "It is one image, kept on this phone afterwards.",
                        ) { start(activity, mapView, plan, track, frame, note, cached) }
                    }
                    return null
                }
                Backdrop.Network.UNMETERED -> Unit
            }
        }
        return start(activity, mapView, plan, track, frame, note, cached)
    }

    private fun start(
        activity: Activity,
        mapView: MapView,
        plan: BackdropFrame.Plan.Fetch,
        track: TrackDefinition?,
        frame: EnuFrame,
        note: (String) -> Unit,
        cached: Boolean,
    ): Thread = thread(name = "backdrop") {
        val result = Backdrop.fetch(activity, plan.view)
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
                    note(explain(why, track, plan.trackFramed, cached))
                }
        }
    }

    /** Offline before anything was tried. */
    private fun offline(track: TrackDefinition?, trackFramed: Boolean): String =
        if (track != null && trackFramed) {
            "No satellite backdrop: this phone is offline and ${track.name}'s " +
                "imagery was never downloaded. Download it from the Actions tab " +
                "while you have signal — once it is on the phone it works in the " +
                "paddock."
        } else {
            "No satellite backdrop: this phone is offline and nothing is cached " +
                "for here. Open this map again with a connection to fetch it; the " +
                "map below is complete without it."
        }

    /**
     * Why there is no backdrop, said so the rider knows whether to do anything.
     *
     * "Unable to resolve host api.mapbox.com" is true and useless. The thing a rider
     * needs to know in a paddock is that this is fixable at home and not at the
     * circuit, so that is what it says.
     */
    private fun explain(
        why: Throwable,
        track: TrackDefinition?,
        trackFramed: Boolean,
        wasCached: Boolean,
    ): String {
        val message = why.message ?: why::class.simpleName.orEmpty()
        val offline = message.contains("Unable to resolve host") ||
            message.contains("Failed to connect") ||
            message.contains("Network is unreachable") ||
            message.contains("timeout", ignoreCase = true)
        return when {
            offline && !wasCached -> offline(track, trackFramed)
            offline -> "No satellite backdrop: offline, and the cached image would not open."
            else -> "No satellite backdrop: $message"
        }
    }
}
