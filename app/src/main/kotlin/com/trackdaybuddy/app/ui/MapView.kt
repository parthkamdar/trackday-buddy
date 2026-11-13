package com.trackdaybuddy.app.ui

import android.content.Context
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.graphics.Rect
import android.graphics.RectF
import android.view.View
import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.MapLine
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.MercatorView
import com.trackdaybuddy.core.map.PhaseScale
import kotlin.math.roundToInt

/**
 * A [MapScene], drawn.
 *
 * It decides nothing. Where the track is, how wide to draw it, what counts as fast and
 * what caveats must appear are all settled in `:core` and shared with `tdb map`, so the
 * picture on the phone and the picture on the desktop cannot drift apart
 * (docs/10-product-spec.html §2.6).
 *
 * A satellite backdrop is drawn when one is available and the map is complete without
 * it. That is ADR 0006's rule, and it is structural here rather than a promise: with a
 * backdrop the geometry is projected through Web Mercator so it lands on the imagery;
 * without one it is projected through the scene's own ENU bounds. Both paths draw the
 * same [MapScene], the second needs no network, and no number anywhere in this app is
 * computed from a tile.
 */
internal class MapView(context: Context) : View(context) {

    var scene: MapScene? = null
        set(value) {
            field = value
            invalidate()
        }

    /**
     * A line the rider is placing but has not saved.
     *
     * Drawn differently from a saved one on purpose: a proposal that looks identical
     * to a committed gate is a proposal a rider thinks they have already saved.
     */
    var proposed: MapLine? = null
        set(value) {
            field = value
            invalidate()
        }

    /**
     * The satellite image behind the geometry, and the frame it is registered in.
     *
     * [frame] is the *session's* frame — the one the scene's ENU points were built in.
     * Making a new one here would shift every point by the distance between the two
     * origins, which on a map looks like a plausible ride in the wrong place.
     */
    class Overlay(
        val bitmap: Bitmap,
        val view: MercatorView,
        val frame: EnuFrame,
    )

    var overlay: Overlay? = null
        set(value) {
            field = value
            invalidate()
        }

    /** Called with the ground position of a tap, when the scene can place one. */
    var onTap: ((Vec3) -> Unit)? = null

    /**
     * How a ground position becomes a pixel, and back.
     *
     * Two of these exist and the difference matters. Over a backdrop, points go
     * through Web Mercator, because that is the projection the imagery is in — at 13°
     * north the Mercator scale factor is 1.027, so drawing ENU metres straight onto a
     * satellite tile would stretch a 1 km track by about 27 m, growing with distance
     * from the centre. That is exactly the look of a map that is subtly and
     * invisibly wrong. Without a backdrop there is nothing to agree with, and the
     * scene's own ENU bounds give a truer picture of the ground.
     */
    private class Projection(
        val toPixels: (Vec3) -> Pair<Float, Float>,
        val toGround: (Float, Float) -> Vec3,
        val metresPerPx: Double,
    )

    /**
     * Where the backdrop sits in the view: scale, and the offset of its top-left.
     *
     * **One scale, not two.** The image is shaped by the ground it covers, not by this
     * rectangle, so the two shapes rarely agree — and stretching the image to fill the
     * view would stretch one axis more than the other. The geometry would follow it and
     * still land on the right tarmac, so nothing would look broken; the scale bar would
     * simply be wrong in one direction and right in the other, which is the sort of
     * error that survives for months. Fitting it isotropically costs two black bands
     * and keeps every distance on the picture true.
     */
    private fun backdropFit(over: Overlay, w: Int, h: Int): Triple<Double, Double, Double> {
        val scale = minOf(w.toDouble() / over.view.widthPx, h.toDouble() / over.view.heightPx)
        val left = MARGIN + (w - over.view.widthPx * scale) / 2.0
        val top = MARGIN + (h - over.view.heightPx * scale) / 2.0
        return Triple(scale, left, top)
    }

    private fun projection(scene: MapScene, w: Int, h: Int): Projection {
        val over = overlay
        if (over != null) {
            val (scale, left, top) = backdropFit(over, w, h)
            return Projection(
                toPixels = { p ->
                    val (ix, iy) = over.view.project(over.frame.toGeo(p))
                    (ix * scale + left).toFloat() to (iy * scale + top).toFloat()
                },
                toGround = { x, y ->
                    over.frame.toEnu(over.view.unproject((x - left) / scale, (y - top) / scale))
                },
                metresPerPx = over.view.metresPerPixel / scale,
            )
        }
        return Projection(
            toPixels = { p ->
                val (x, y) = scene.bounds.project(p, w.toDouble(), h.toDouble())
                (x + MARGIN).toFloat() to (y + MARGIN).toFloat()
            },
            toGround = { x, y ->
                scene.bounds.unproject(
                    (x - MARGIN).toDouble(), (y - MARGIN).toDouble(), w.toDouble(), h.toDouble(),
                )
            },
            metresPerPx = scene.bounds.metresPerUnit(w.toDouble(), h.toDouble()),
        )
    }

    @Suppress("ClickableViewAccessibility")
    override fun onTouchEvent(event: android.view.MotionEvent): Boolean {
        if (event.action != android.view.MotionEvent.ACTION_UP) {
            return event.action == android.view.MotionEvent.ACTION_DOWN
        }
        val scene = scene ?: return false
        val handler = onTap ?: return false
        val w = width - 2 * MARGIN
        val h = height - 2 * MARGIN
        if (w <= 0 || h <= 0) return false

        performClick()
        handler(projection(scene, w, h).toGround(event.x, event.y))
        return true
    }

    override fun performClick(): Boolean {
        super.performClick()
        return true
    }

    private val ribbon = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeJoin = Paint.Join.ROUND
        strokeCap = Paint.Cap.ROUND
        color = Color.argb(56, 255, 255, 255)
    }
    private val centreline = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 1.5f
        color = Color.argb(76, 255, 255, 255)
        pathEffect = android.graphics.DashPathEffect(floatArrayOf(5f, 14f), 0f)
    }
    /**
     * Density, so the line is the same thickness on every phone.
     *
     * The old widths were raw pixels, which on a 2.6x Pixel 10 drew a line a third the
     * intended thickness of the one on a 1x screen. "The line is barely visible" was
     * partly this.
     */
    private val density = context.resources.displayMetrics.density

    private val trace = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 3.2f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
    }

    /**
     * A dark casing under the line.
     *
     * Any colour at any width disappears into a photograph of tarmac somewhere, and
     * the green of [PhaseScale] over sunlit grass is the worst case. The casing is what
     * keeps the rider's line the brightest thing on the map, which is the rule
     * [drawBackdrop] dims the imagery for.
     */
    private val traceCasing = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5.4f * density
        strokeCap = Paint.Cap.ROUND
        strokeJoin = Paint.Join.ROUND
        color = Color.argb(150, 5, 7, 11)
    }
    private val fixDot = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.argb(190, 255, 255, 255)
    }
    private val gate = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
    }
    private val label = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        textSize = 26f
        typeface = android.graphics.Typeface.MONOSPACE
    }
    private val chrome = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        color = Color.WHITE
        strokeWidth = 3f
        textSize = 24f
        typeface = android.graphics.Typeface.MONOSPACE
    }

    private val imagery = Paint(Paint.FILTER_BITMAP_FLAG)

    /** Holds the backdrop back so the rider's line stays the brightest thing drawn. */
    private val dim = Paint().apply { color = Color.argb(96, 8, 10, 14) }

    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        val scene = scene ?: return
        if (scene.isEmpty) return

        val w = width - 2 * MARGIN
        val h = height - 2 * MARGIN
        if (w <= 0 || h <= 0) return

        val projection = projection(scene, w, h)
        val metresPerPx = projection.metresPerPx
        val project = projection.toPixels

        drawBackdrop(canvas, w, h)
        drawTrack(canvas, scene, metresPerPx, project)
        drawTrajectory(canvas, scene, project)
        drawGates(canvas, scene, project)
        proposed?.let { drawProposed(canvas, it, project) }
        drawScaleBar(canvas, metresPerPx)
    }

    /**
     * The imagery, under everything.
     *
     * Dimmed, because the point of the picture is the rider's line and a satellite
     * photograph at full brightness competes with it. A map where the data is harder
     * to read than the backdrop has made itself prettier and less useful.
     */
    private fun drawBackdrop(canvas: Canvas, w: Int, h: Int) {
        val over = overlay ?: return
        val (scale, left, top) = backdropFit(over, w, h)
        val dst = RectF(
            left.toFloat(),
            top.toFloat(),
            (left + over.view.widthPx * scale).toFloat(),
            (top + over.view.heightPx * scale).toFloat(),
        )
        canvas.drawBitmap(
            over.bitmap,
            Rect(0, 0, over.bitmap.width, over.bitmap.height),
            dst,
            imagery,
        )
        canvas.drawRect(dst, dim)
    }

    /**
     * The track at its width, not as a hairline.
     *
     * A centreline tells a rider nothing about whether they used the track; a surface
     * with their line inside it does.
     */
    private fun drawTrack(
        canvas: Canvas,
        scene: MapScene,
        metresPerPx: Double,
        project: (Vec3) -> Pair<Float, Float>,
    ) {
        if (scene.centreline.size < 2) return
        // Over imagery the faint ribbon disappears into the photograph. It exists to
        // show whether the rider used the track, so it has to stay readable.
        ribbon.color = if (overlay != null) {
            Color.argb(90, 255, 255, 255)
        } else {
            Color.argb(56, 255, 255, 255)
        }
        path.reset()
        scene.centreline.forEachIndexed { i, p ->
            val (x, y) = project(p)
            if (i == 0) path.moveTo(x, y) else path.lineTo(x, y)
        }
        ribbon.strokeWidth = (scene.trackWidthM / metresPerPx).toFloat().coerceAtLeast(2f)
        canvas.drawPath(path, ribbon)
        canvas.drawPath(path, centreline)
    }

    /**
     * The ride: a segment per pair of fixes, coloured by speed, and **every fix as a
     * dot**.
     *
     * At 1 Hz and 100 km/h consecutive fixes are ~28 m apart. The dots make the real
     * sampling visible rather than implying a smooth path nobody observed
     * (docs/10-product-spec.html §2.6).
     */
    private fun drawTrajectory(
        canvas: Canvas,
        scene: MapScene,
        project: (Vec3) -> Pair<Float, Float>,
    ) {
        val points = scene.trajectory.map { project(it.enu) }
        // The casing in one pass under everything, so it can never land on top of a
        // neighbouring segment's colour.
        path.reset()
        points.forEachIndexed { i, (x, y) -> if (i == 0) path.moveTo(x, y) else path.lineTo(x, y) }
        canvas.drawPath(path, traceCasing)
        for (i in 0 until points.size - 1) {
            val (x1, y1) = points[i]
            val (x2, y2) = points[i + 1]
            // Green on the throttle, red on the brakes, blue in between — and the old
            // speed ramp wherever this receiver's own speed accuracy cannot support
            // the call. PhaseScale makes that choice, not this view.
            // The scales pack 0xRRGGBB; Android wants alpha in the top byte.
            trace.color = OPAQUE or PhaseScale.rgb(
                scene.trajectory[i].phase,
                scene.trajectory[i].speedFraction,
            )
            canvas.drawLine(x1, y1, x2, y2, trace)
        }
        for ((x, y) in points) canvas.drawCircle(x, y, 1.5f * density, fixDot)
    }

    private fun drawGates(
        canvas: Canvas,
        scene: MapScene,
        project: (Vec3) -> Pair<Float, Float>,
    ) {
        for (line in scene.timingLines) {
            val (ax, ay) = project(line.geometry.a)
            val (bx, by) = project(line.geometry.b)
            gate.color = if (line.isStartFinish) START_FINISH else OTHER_GATE
            // A gate whose bearing the source never set is drawn dashed, because its
            // angle is a guess and a solid line would not say so.
            gate.pathEffect = if (line.geometry.bearingKnown) {
                null
            } else {
                android.graphics.DashPathEffect(floatArrayOf(10f, 7f), 0f)
            }
            canvas.drawLine(ax, ay, bx, by, gate)

            label.color = gate.color
            drawLabel(canvas, line.label, bx, by)
        }
    }

    /**
     * The line being placed, drawn so it cannot be mistaken for a saved one.
     *
     * Brighter, thicker, with an arrow along the direction of travel — the direction
     * is derived rather than chosen, and a rider has to be able to see that we got it
     * right before they keep the line.
     */
    private fun drawProposed(
        canvas: Canvas,
        line: MapLine,
        project: (Vec3) -> Pair<Float, Float>,
    ) {
        val (ax, ay) = project(line.geometry.a)
        val (bx, by) = project(line.geometry.b)
        gate.color = PROPOSED
        gate.pathEffect = null
        gate.strokeWidth = 8f
        canvas.drawLine(ax, ay, bx, by, gate)
        gate.strokeWidth = 5f

        val (cx, cy) = project(line.geometry.centre)
        val arrow = 46f
        val tipX = cx + (line.geometry.travelEast * arrow).toFloat()
        val tipY = cy - (line.geometry.travelNorth * arrow).toFloat()
        canvas.drawLine(cx, cy, tipX, tipY, gate)
        canvas.drawCircle(tipX, tipY, 7f, fixDot.apply { color = PROPOSED })
        fixDot.color = Color.argb(190, 255, 255, 255)

        label.color = PROPOSED
        drawLabel(canvas, "placing", bx, by)
    }

    /**
     * A gate's name, kept on screen.
     *
     * It used to be drawn to the right of the line unconditionally, so a start/finish
     * near the right edge — which at a circuit is wherever the main straight happens to
     * point — had its name running off the picture. The rider then sees an unlabelled
     * line, which is the one thing a timing line must never be.
     */
    private fun drawLabel(canvas: Canvas, text: String, x: Float, y: Float) {
        val width = label.measureText(text)
        val left = if (x + 8f + width > this.width - MARGIN) x - 8f - width else x + 8f
        canvas.drawText(text, left.coerceAtLeast(MARGIN.toFloat()), y - 6f, label)
    }

    private fun drawScaleBar(canvas: Canvas, metresPerPx: Double) {
        val metres = MapScene.niceScaleMetres(width / 4.0 * metresPerPx)
        val px = (metres / metresPerPx).toFloat()
        val y = height - MARGIN / 2f
        canvas.drawLine(MARGIN.toFloat(), y, MARGIN + px, y, chrome)
        canvas.drawText("${metres.roundToInt()} m", MARGIN.toFloat(), y - 10f, chrome)
        canvas.drawText("N ↑", (width - MARGIN - 50).toFloat(), y, chrome)
    }

    private companion object {
        const val OPAQUE = 0xff000000.toInt()
        const val MARGIN = 28
        const val BACKGROUND = 0xff111318.toInt()
        const val START_FINISH = 0xffff4d4d.toInt()
        const val OTHER_GATE = 0xffffc44d.toInt()
        const val PROPOSED = 0xff4dff9b.toInt()
    }
}
