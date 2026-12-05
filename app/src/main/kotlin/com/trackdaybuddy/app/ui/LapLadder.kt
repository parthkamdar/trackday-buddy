package com.trackdaybuddy.app.ui

/**
 * How long each lap's bar is in the lap list, so a rider sees the spread at a glance.
 *
 * Each bar is a lap's gap to the best lap as a share of the largest gap in the session.
 * It restates numbers already in the row and invents none. A lap that is the best has no
 * bar; if every lap is the same time there are no bars at all, because a bar length with
 * nothing to compare against would be decoration pretending to be data.
 */
internal object LapLadder {

    /** 0..1 per row, in order. Rows with no delta get 0. */
    fun fractions(rows: List<DebriefScreen.LapRow>): List<Float> {
        val deltas = rows.map { it.deltaSeconds?.takeIf { d -> d.isFinite() && d > 0.0 } ?: 0.0 }
        val widest = deltas.maxOrNull() ?: 0.0
        if (widest <= 0.0) return rows.map { 0f }
        return deltas.map { (it / widest).toFloat().coerceIn(0f, 1f) }
    }
}
