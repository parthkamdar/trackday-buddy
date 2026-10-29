package com.trackdaybuddy.app.ui

/**
 * What a step on the Actions screen is doing right now.
 *
 * The screen this replaces was seven buttons in a column with a shared text area below
 * them, which gave no answer to the two questions a tester actually has: is it working,
 * and did it work. A button that has been pressed looks exactly like one that has not.
 *
 * Deliberately free of any Android type, so the behaviour can be tested without a
 * device. The views read this; they do not define it.
 */
public sealed interface StepState {

    /** Not started, or reset. The button is enabled and says what it will do. */
    public data object Idle : StepState

    /**
     * Working. The button is disabled.
     *
     * [note] is optional progress a step can report while it runs — the probe takes up
     * to two and a half minutes waiting to acquire satellites, and a dead-looking
     * button for that long is indistinguishable from a crash.
     */
    public data class Running(val note: String = "") : StepState

    /** Finished, and the result is worth reading. */
    public data class Done(val message: String) : StepState

    /**
     * Finished badly.
     *
     * Separate from [Done] rather than a flag on it, because the two must never be
     * able to render the same way by accident — the whole point of the state is to be
     * visible across a paddock in sunlight.
     */
    public data class Failed(val message: String) : StepState

    public val isRunning: Boolean get() = this is Running

    /**
     * Whether the step may be started. A step that is working may not be re-entered.
     *
     * Note this is about *starting*, not about whether the button is live. Capture is
     * stopped by its own button, so while it runs the button is enabled and does the
     * opposite thing — see `MainActivity.applyRecordState`. Reading this as "the button
     * is disabled" is what left a running capture with no way to stop it.
     */
    public val isActionable: Boolean get() = !isRunning
}

/**
 * Elapsed capture time, as `HH:MM:SS`.
 *
 * Always three fields, including the hours: a trackday session runs twenty minutes and
 * a long one runs over an hour, and a label that changes shape partway through is one a
 * glance cannot read. Negative input is clamped — the clock is
 * `SystemClock.elapsedRealtimeNanos`, which cannot go backwards, but a caller that
 * subtracts in the wrong order should produce a wrong time rather than a broken one.
 */
public fun elapsedLabel(millis: Long): String {
    // Negative means the caller subtracted in the wrong order; clamp rather than crash.
    val clamped = maxOf(0L, millis)
    val totalSeconds = clamped / 1_000L
    val hours = totalSeconds / 3600L
    val minutes = (totalSeconds % 3600L) / 60L
    val seconds = totalSeconds % 60L
    return "%02d:%02d:%02d".format(hours, minutes, seconds)
}
