package com.trackdaybuddy.app.components

import android.content.Context
import android.view.View
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.Composable
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clipToBounds
import androidx.compose.ui.viewinterop.AndroidView

/**
 * The only way a framework [View] goes into a Compose screen.
 *
 * **Why this exists.** A Compose `AndroidView` draws its view into the canvas of the
 * surrounding layout, and a View that fills with `Canvas.drawColor` (as `MapView` does for
 * its dark ground) paints *the canvas's current clip*, not the view's own rectangle. In a
 * plain View hierarchy the parent clips each child to its bounds, so nobody notices. Here
 * nothing does: inside a `verticalScroll` column the clip is the whole scrolling body, so the
 * map's `#111318` covered the page behind every figure — near-black text on near-black — and
 * kept covering it after the map itself had scrolled away. The page that put the map at the
 * bottom of a non-scrolling column looked fine only because later siblings happened to paint
 * over the spill.
 *
 * So the rectangle is enforced here, once, for every embedded view: a [Box] sized by
 * [modifier] that clips to its bounds, with the view filling it. Nothing else in `:app` may
 * call `AndroidView` directly; `EmbeddedViewGuardTest` fails the build if it does.
 *
 * This does not depend on the theme: the spill was the same in light and dark, it just was
 * not visible against a dark page.
 */
@Composable
internal fun <T : View> EmbeddedView(
    factory: (Context) -> T,
    modifier: Modifier = Modifier,
) {
    Box(modifier.clipToBounds()) {
        AndroidView(factory = factory, modifier = Modifier.fillMaxSize())
    }
}
