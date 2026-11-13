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
 *     It writes the device profile capture refuses to start without. Never started by
 *     itself: it takes up to two and a half minutes outdoors and the rider must know it
 *     is running. A profile [ProfileQuality] distrusts leaves this step offered
 *     again ([StepStatus.REDO]) without holding up steps 5 and 6.
 *  5. [Step.RIDER] — optional: a short label (a name, a bike) passed into every session
 *     manifest, so logs from three friends can be told apart by who rode, not only by
 *     which phone. Not an account; nothing leaves the phone except in a shared file.
 *  6. [Step.BATTERY] — optional, a suggestion the rider can decline. Last because it is
 *     the only one that is not about whether recording can start.
 *
 * Optional steps that were declined count as finished: a declined suggestion is
 * remembered, never re-asked as a wall.
 */
internal object Readiness {

    enum class Step { LOCATION, LOCATION_SERVICES, NOTIFICATIONS, PHONE_CHECK, RIDER, BATTERY }

    enum class LocationAccess { PRECISE, APPROXIMATE_ONLY, NONE }

    enum class Notifications { NOT_NEEDED, GRANTED, NOT_ASKED, REFUSED }

    /**
     * The capability probe's state.
     *
     * [NO_FIX] and [NO_MEASUREMENTS] are [ProfileQuality]'s two distrusted verdicts:
     * the probe ran and wrote a profile, but it is not one to believe. Capture accepts
     * that profile and the session it records is still data worth having, so recording
     * stays possible — as a secondary "record anyway" — while running the check again,
     * outside, is the one primary action offered.
     */
    enum class PhoneCheck { NOT_RUN, RUNNING, PASSED, NO_FIX, NO_MEASUREMENTS }

    enum class Rider { GIVEN, SKIPPED, NOT_ASKED }

    enum class Battery { UNRESTRICTED, NOT_ASKED, DECLINED, UNAVAILABLE }

    data class Inputs(
        val location: LocationAccess,
        /** True once Android will no longer show the dialog; the fix is then in Settings. */
        val locationAskBlocked: Boolean,
        val locationServicesOn: Boolean,
        val notifications: Notifications,
        val phoneCheck: PhoneCheck,
        val battery: Battery,
        val rider: Rider = Rider.NOT_ASKED,
    ) {
        /** The profile exists but [ProfileQuality] does not believe it. */
        val phoneCheckSuspect: Boolean
            get() = phoneCheck == PhoneCheck.NO_FIX || phoneCheck == PhoneCheck.NO_MEASUREMENTS
    }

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

        /**
         * Done enough to move on, and still worth doing again.
         *
         * Only the phone check, and only when [ProfileQuality] distrusts the profile it
         * wrote. The step keeps a live button, but it does **not** consume the one
         * [NEXT] slot, so the steps after it stay reachable.
         *
         * Found on a Pixel 10 on 2026-11-13. Indoors the check can never pass — there is
         * no sky — so the check stayed [NEXT] for ever and held [Step.RIDER] and
         * [Step.BATTERY] at [WAITING] behind it. A friend handed the phone indoors could
         * not put their name on their recordings at all, which is most of why the label
         * exists. Recording was never blocked (see [canRecord]); reaching the rest of
         * setup was.
         */
        REDO,

        /** Not needed on this phone (notifications before API 33). */
        NOT_NEEDED,
    }

    fun isOptional(step: Step): Boolean =
        step == Step.NOTIFICATIONS || step == Step.RIDER || step == Step.BATTERY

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
        // A distrusted profile is REDO, not NEXT: the check is offered again, but it
        // stops blocking the optional steps after it. See [StepStatus.REDO].
        Step.PHONE_CHECK -> when {
            i.phoneCheck == PhoneCheck.PASSED -> StepStatus.DONE
            i.phoneCheckSuspect -> StepStatus.REDO
            else -> StepStatus.NEXT
        }
        Step.RIDER -> when (i.rider) {
            Rider.GIVEN -> StepStatus.DONE
            Rider.SKIPPED -> StepStatus.DECLINED
            Rider.NOT_ASKED -> StepStatus.NEXT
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
            (i.phoneCheck == PhoneCheck.PASSED || i.phoneCheck == PhoneCheck.NO_FIX ||
                i.phoneCheck == PhoneCheck.NO_MEASUREMENTS)

    /**
     * Whether START is the one dominant action. False while a distrusted profile makes
     * the phone check the thing to do — START then stays available, as a secondary
     * "record anyway", because a friend whose phone never passes must still be able to
     * record.
     */
    fun startIsPrimary(i: Inputs): Boolean = canRecord(i) && !i.phoneCheckSuspect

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
    enum class Banner { SETUP, CHECK_AGAIN, CHECKING_PHONE, READY, RECORDING, SAVED, FAILED }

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
        i.phoneCheckSuspect -> Banner.CHECK_AGAIN
        else -> Banner.READY
    }
}
