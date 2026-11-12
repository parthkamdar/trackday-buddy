package com.trackdaybuddy.app.ui

/**
 * Whether this phone can record, and if not, the one thing to do next.
 *
 * Written for the person the rider hands the phone to: someone who has never seen this
 * app and is told nothing but "press start". On 2026-11-08 three of four installs had
 * no device profile, and pressing Record did nothing with no explanation. Location had
 * been granted by `adb pm grant`, which a friend cannot do. This is the order those
 * things have to happen in, held apart from the views so it can be tested.
 *
 * **The order, and why.**
 *  1. [Step.LOCATION] — without precise location nothing can be recorded, and the
 *     phone check cannot see a satellite. Approximate is refused: it is useless for
 *     anything this app measures, and Android 12+ offers it on the same dialog.
 *  2. [Step.LOCATION_SERVICES] — permission is not the same as Location being on.
 *  3. [Step.NOTIFICATIONS] — API 33+ only. Optional: recording works without it, but
 *     then the "Recording" notification and its Stop button are hidden, so it is asked
 *     before the ride rather than discovered during it.
 *  4. [Step.PHONE_CHECK] — the capability probe. Needs location, so it comes after it.
 *     It writes the device profile capture refuses to start without.
 *  5. [Step.BATTERY] — optional, a suggestion the rider can decline. Last because it is
 *     the only one that is not about whether recording can start.
 *
 * Optional steps that were declined count as finished: a declined suggestion is
 * remembered, never re-asked as a wall.
 */
internal object Readiness {

    enum class Step { LOCATION, LOCATION_SERVICES, NOTIFICATIONS, PHONE_CHECK, BATTERY }

    enum class LocationAccess { PRECISE, APPROXIMATE_ONLY, NONE }

    enum class Notifications { NOT_NEEDED, GRANTED, NOT_ASKED, REFUSED }

    /**
     * The capability probe's state.
     *
     * [NO_SKY] is its own state, not a failure and not a pass: the probe ran and wrote a
     * profile, but never acquired a satellite, so every GNSS rate in it is unmeasured.
     * Capture will accept that profile and the session it records is still raw data
     * worth having — so recording is allowed — but the screen says to re-run it outdoors.
     */
    enum class PhoneCheck { NOT_RUN, RUNNING, PASSED, NO_SKY }

    enum class Battery { UNRESTRICTED, NOT_ASKED, DECLINED, UNAVAILABLE }

    data class Inputs(
        val location: LocationAccess,
        /** True once Android will no longer show the dialog; the fix is then in Settings. */
        val locationAskBlocked: Boolean,
        val locationServicesOn: Boolean,
        val notifications: Notifications,
        val phoneCheck: PhoneCheck,
        val battery: Battery,
    )

    /** How one setup step stands. */
    enum class StepStatus {
        /** Finished. */
        DONE,

        /** The one to do now. */
        NEXT,

        /** Optional, and the rider said no. Finished as far as setup is concerned. */
        DECLINED,

        /** Waiting for an earlier step. */
        WAITING,

        /** Not needed on this phone (notifications before API 33). */
        NOT_NEEDED,
    }

    fun isOptional(step: Step): Boolean = step == Step.NOTIFICATIONS || step == Step.BATTERY

    private fun rawStatus(step: Step, i: Inputs): StepStatus = when (step) {
        Step.LOCATION ->
            if (i.location == LocationAccess.PRECISE) StepStatus.DONE else StepStatus.NEXT
        Step.LOCATION_SERVICES ->
            if (i.locationServicesOn) StepStatus.DONE else StepStatus.NEXT
        Step.NOTIFICATIONS -> when (i.notifications) {
            Notifications.NOT_NEEDED -> StepStatus.NOT_NEEDED
            Notifications.GRANTED -> StepStatus.DONE
            Notifications.REFUSED -> StepStatus.DECLINED
            Notifications.NOT_ASKED -> StepStatus.NEXT
        }
        Step.PHONE_CHECK -> when (i.phoneCheck) {
            PhoneCheck.PASSED, PhoneCheck.NO_SKY -> StepStatus.DONE
            PhoneCheck.NOT_RUN, PhoneCheck.RUNNING -> StepStatus.NEXT
        }
        Step.BATTERY -> when (i.battery) {
            Battery.UNRESTRICTED -> StepStatus.DONE
            Battery.DECLINED -> StepStatus.DECLINED
            Battery.UNAVAILABLE -> StepStatus.NOT_NEEDED
            Battery.NOT_ASKED -> StepStatus.NEXT
        }
    }

    /**
     * Every step's status, in order. Exactly one step is [StepStatus.NEXT] while setup
     * is unfinished, and none once it is; the ones after it are [StepStatus.WAITING].
     */
    fun steps(i: Inputs): List<Pair<Step, StepStatus>> {
        var nextSeen = false
        return Step.entries.map { step ->
            val raw = rawStatus(step, i)
            val status = when {
                raw != StepStatus.NEXT -> raw
                nextSeen -> StepStatus.WAITING
                else -> {
                    nextSeen = true
                    StepStatus.NEXT
                }
            }
            step to status
        }
    }

    /** The step to do now, or null once setup is finished. */
    fun next(i: Inputs): Step? = steps(i).firstOrNull { it.second == StepStatus.NEXT }?.first

    fun isSetUp(i: Inputs): Boolean = next(i) == null

    /**
     * Whether Start may be pressed. Not the same as [isSetUp]: the battery suggestion
     * and the notification question must never stand between a rider and a recording.
     */
    fun canRecord(i: Inputs): Boolean =
        i.location == LocationAccess.PRECISE &&
            i.locationServicesOn &&
            (i.phoneCheck == PhoneCheck.PASSED || i.phoneCheck == PhoneCheck.NO_SKY)

    /**
     * The first thing stopping a recording, or null. What the Start area says instead of
     * a blank, disabled button.
     */
    fun whyCannotRecord(i: Inputs): Step? = when {
        i.location != LocationAccess.PRECISE -> Step.LOCATION
        !i.locationServicesOn -> Step.LOCATION_SERVICES
        i.phoneCheck == PhoneCheck.NOT_RUN || i.phoneCheck == PhoneCheck.RUNNING -> Step.PHONE_CHECK
        else -> null
    }

    /** What the big banner at the top says. One of these, always. */
    enum class Banner { SETUP, CHECKING_PHONE, READY, RECORDING, SAVED, FAILED }

    /**
     * @param recording the capture service is running.
     * @param captureFailed the last capture died; the reason is the service's.
     * @param justStopped a capture ended cleanly since this screen last started one.
     */
    fun banner(i: Inputs, recording: Boolean, captureFailed: Boolean, justStopped: Boolean): Banner = when {
        // Recording outranks everything: it is the state the phone is put in a pocket in.
        recording -> Banner.RECORDING
        i.phoneCheck == PhoneCheck.RUNNING -> Banner.CHECKING_PHONE
        captureFailed -> Banner.FAILED
        !canRecord(i) -> Banner.SETUP
        justStopped -> Banner.SAVED
        else -> Banner.READY
    }
}
