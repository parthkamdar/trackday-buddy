package com.trackdaybuddy.app.ui

import android.content.Context
import android.graphics.Canvas
import android.graphics.Color
import android.graphics.Paint
import android.graphics.Path
import android.view.View
import com.trackdaybuddy.core.geo.Vec3
import com.trackdaybuddy.core.map.MapLine
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.SpeedScale
import kotlin.math.roundToInt

/**
 * A [MapScene], drawn.
 *
 * It decides nothing. Where the track is, how wide to draw it, what counts as fast and
 * what caveats must appear are all settled in `:core` and shared with `tdb map`, so the
 * picture on the phone and the picture on the desktop cannot drift apart
 * (docs/10-product-spec.md §2.6).
 *
 * No tiles, no backdrop, no network. ADR 0006 allows a satellite layer later and
 * requires that nothing a rider is shown depends on one — this is that requirement
 * taken literally: the width ribbon is the whole map, and it works in a paddock with
 * no signal.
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

    /** Called with the ground position of a tap, when the scene can place one. */
    var onTap: ((Vec3) -> Unit)? = null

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
        handler(
            scene.bounds.unproject(
                (event.x - MARGIN).toDouble(),
                (event.y - MARGIN).toDouble(),
                w.toDouble(),
                h.toDouble(),
            ),
        )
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
    private val trace = Paint(Paint.ANTI_ALIAS_FLAG).apply {
        style = Paint.Style.STROKE
        strokeWidth = 5f
        strokeCap = Paint.Cap.ROUND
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

    private val path = Path()

    override fun onDraw(canvas: Canvas) {
        canvas.drawColor(BACKGROUND)
        val scene = scene ?: return
        if (scene.isEmpty) return

        val w = width - 2 * MARGIN
        val h = height - 2 * MARGIN
        if (w <= 0 || h <= 0) return

        val metresPerPx = scene.bounds.metresPerUnit(w.toDouble(), h.toDouble())
        fun project(p: Vec3): Pair<Float, Float> {
            val (x, y) = scene.bounds.project(p, w.toDouble(), h.toDouble())
            return (x + MARGIN).toFloat() to (y + MARGIN).toFloat()
        }

        drawTrack(canvas, scene, metresPerPx, ::project)
        drawTrajectory(canvas, scene, ::project)
        drawGates(canvas, scene, ::project)
        proposed?.let { drawProposed(canvas, it, ::project) }
        drawScaleBar(canvas, metresPerPx)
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
     * (docs/10-product-spec.md §2.6).
     */
    private fun drawTrajectory(
        canvas: Canvas,
        scene: MapScene,
        project: (Vec3) -> Pair<Float, Float>,
    ) {
        val points = scene.trajectory.map { project(it.enu) }
        for (i in 0 until points.size - 1) {
            val (x1, y1) = points[i]
            val (x2, y2) = points[i + 1]
            // SpeedScale packs 0xRRGGBB; Android wants alpha in the top byte.
            trace.color = OPAQUE or SpeedScale.rgb(scene.trajectory[i].speedFraction)
            canvas.drawLine(x1, y1, x2, y2, trace)
        }
        for ((x, y) in points) canvas.drawCircle(x, y, 2.6f, fixDot)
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
            canvas.drawText(line.label, bx + 8f, by - 6f, label)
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
        canvas.drawText("placing", bx + 8f, by - 6f, label)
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
