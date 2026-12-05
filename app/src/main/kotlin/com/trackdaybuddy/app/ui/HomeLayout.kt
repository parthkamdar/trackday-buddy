package com.trackdaybuddy.app.ui

/**
 * What the Record screen shows, decided here and only drawn by the screen.
 *
 * The screen has one job — press this, put the phone away — so the setup checklist is
 * not a section of it. It is a *mode*: the whole screen turns into the checklist while
 * something stops a recording, and gets out of the way the moment nothing does.
 */
internal object HomeLayout {

    enum class Mode {
        /** Something stops a recording. The screen is the checklist, one step in focus. */
        SETUP,

        /** Nothing does. The screen is a status line and the record action. */
        RECORD,
    }

    fun mode(i: Readiness.Inputs): Mode =
        if (!Readiness.canRecord(i) || i.phoneCheck == Readiness.PhoneCheck.RUNNING) {
            Mode.SETUP
        } else {
            Mode.RECORD
        }

    /**
     * The one optional step still worth offering once recording is possible, or null.
     *
     * Notifications, a rider name and the battery exemption never block a recording, so
     * they are not allowed to stand between a rider and START. They are offered quietly,
     * one at a time, and drop off the screen the moment they are answered either way.
     */
    fun nudge(i: Readiness.Inputs): Readiness.Step? {
        if (mode(i) != Mode.RECORD) return null
        return Readiness.steps(i)
            .firstOrNull { (step, status) ->
                Readiness.isOptional(step) && status == Readiness.StepStatus.NEXT
            }
            ?.first
    }

    /** "2 of 4": how far through the steps that must be done before recording. */
    data class Progress(val done: Int, val total: Int)

    fun progress(i: Readiness.Inputs): Progress {
        val required = Readiness.steps(i).filter { !Readiness.isOptional(it.first) }
        val done = required.count { it.second == Readiness.StepStatus.DONE }
        return Progress(done, required.size)
    }
}
