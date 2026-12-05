package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.ui.Readiness.Step
import com.trackdaybuddy.app.ui.Readiness.StepStatus

/**
 * What one setup step says and offers, decided here so the screen only draws it.
 *
 * This is the part of the old `MainActivity.renderSetup` that was a *decision* rather
 * than a view: which words, which buttons, whether the button is live, whether the step
 * is shown as asking for attention. It moved out of the activity unchanged in meaning
 * and gained tests; the Compose screen does no deciding of its own.
 *
 * Strings are resource ids, not text, because they are localisable and the formatted
 * ones need arguments the screen supplies ([StepCard.titleArg], [StepCard.bodyArg]).
 */
internal object SetupSteps {

    /** How the step reads: drives its colour and weight, never its behaviour. */
    enum class Tone {
        /** Finished. Quiet. */
        DONE,

        /** The step to do now. */
        ACTIVE,

        /** Not yet reachable, or a quiet optional. */
        MUTED,

        /** Needs another look: declined, or a check that did not measure. */
        ATTENTION,
    }

    data class StepCard(
        val step: Step,
        val status: StepStatus,
        val tone: Tone,
        val titleRes: Int,
        /** Argument for [titleRes] when it takes one (the rider's label). */
        val titleArg: String? = null,
        val bodyRes: Int? = null,
        /** True when [bodyRes] takes the phone check's progress line. */
        val bodyTakesProgress: Boolean = false,
        val primaryRes: Int? = null,
        val primaryEnabled: Boolean = true,
        val secondaryRes: Int? = null,
        val showsInput: Boolean = false,
    )

    fun describe(
        step: Step,
        rawStatus: StepStatus,
        i: Readiness.Inputs,
        editingRider: Boolean,
        riderLabel: String?,
        phoneCheckRunning: Boolean,
        recording: Boolean,
    ): StepCard {
        // Editing a finished rider name reopens it as the step to do now.
        val status = if (step == Step.RIDER && editingRider) StepStatus.NEXT else rawStatus
        // A check that did not measure is shown as a fresh step, with a warning tone.
        val content = if (status == StepStatus.REDO) StepStatus.NEXT else status

        var tone = when (status) {
            StepStatus.DONE, StepStatus.NOT_NEEDED -> Tone.DONE
            StepStatus.NEXT -> Tone.ACTIVE
            StepStatus.DECLINED, StepStatus.REDO -> Tone.ATTENTION
            StepStatus.WAITING -> Tone.MUTED
        }

        var titleArg: String? = null
        val titleRes = when (content) {
            StepStatus.DONE -> when (step) {
                Step.RIDER -> {
                    titleArg = riderLabel.orEmpty()
                    R.string.step_rider_done
                }
                else -> doneText(step)
            }
            StepStatus.NOT_NEEDED -> notNeededText(step)
            StepStatus.DECLINED -> if (step == Step.RIDER) R.string.step_rider_skipped else titleText(step)
            else -> titleText(step)
        }

        var body: Int? = null
        var bodyTakesProgress = false
        var primary: Int? = null
        var secondary: Int? = null
        var primaryEnabled = true
        var showsInput = false

        when (content) {
            StepStatus.WAITING -> body = R.string.step_waiting
            StepStatus.DONE -> if (step == Step.RIDER) primary = R.string.step_rider_change
            StepStatus.NOT_NEEDED, StepStatus.REDO -> Unit
            StepStatus.DECLINED -> when (step) {
                Step.NOTIFICATIONS -> {
                    body = R.string.step_notifications_refused
                    primary = R.string.open_settings
                }
                Step.RIDER -> primary = R.string.step_rider_change
                Step.BATTERY -> {
                    body = R.string.step_battery_declined
                    primary = R.string.step_battery_ask_again
                }
                else -> Unit
            }
            StepStatus.NEXT -> when (step) {
                Step.LOCATION -> {
                    body = when {
                        i.locationAskBlocked -> R.string.step_location_refused
                        i.location == Readiness.LocationAccess.APPROXIMATE_ONLY ->
                            R.string.step_location_approximate
                        else -> R.string.step_location_why
                    }
                    primary = if (i.locationAskBlocked) R.string.open_settings else R.string.step_location_button
                }
                Step.LOCATION_SERVICES -> {
                    body = R.string.step_services_why
                    primary = R.string.step_services_button
                }
                Step.NOTIFICATIONS -> {
                    body = R.string.step_notifications_why
                    primary = R.string.step_notifications_button
                    secondary = R.string.step_battery_decline
                }
                Step.PHONE_CHECK -> when {
                    phoneCheckRunning -> {
                        body = R.string.step_check_running
                        bodyTakesProgress = true
                        primary = R.string.step_check_button
                        primaryEnabled = false
                    }
                    i.phoneCheck == Readiness.PhoneCheck.NO_FIX -> {
                        body = R.string.step_check_no_fix
                        primary = R.string.step_check_again
                        tone = Tone.ATTENTION
                    }
                    i.phoneCheck == Readiness.PhoneCheck.NO_MEASUREMENTS -> {
                        body = R.string.step_check_no_measurements
                        primary = R.string.step_check_again
                        tone = Tone.ATTENTION
                    }
                    else -> {
                        body = R.string.step_check_why
                        primary = R.string.step_check_button
                    }
                }
                Step.RIDER -> {
                    body = R.string.step_rider_why
                    primary = R.string.step_rider_save
                    secondary = R.string.step_rider_skip
                    showsInput = true
                }
                Step.BATTERY -> {
                    body = R.string.step_battery_why
                    primary = R.string.step_battery_button
                    secondary = R.string.step_battery_decline
                }
            }
        }

        return StepCard(
            step = step,
            status = status,
            tone = tone,
            titleRes = titleRes,
            titleArg = titleArg,
            bodyRes = body,
            bodyTakesProgress = bodyTakesProgress,
            primaryRes = primary,
            primaryEnabled = primaryEnabled && !recording,
            secondaryRes = secondary,
            showsInput = showsInput,
        )
    }

    private fun titleText(step: Step) = when (step) {
        Step.LOCATION -> R.string.step_location_title
        Step.LOCATION_SERVICES -> R.string.step_services_title
        Step.NOTIFICATIONS -> R.string.step_notifications_title
        Step.PHONE_CHECK -> R.string.step_check_title
        Step.RIDER -> R.string.step_rider_title
        Step.BATTERY -> R.string.step_battery_title
    }

    private fun doneText(step: Step) = when (step) {
        Step.LOCATION -> R.string.step_location_done
        Step.LOCATION_SERVICES -> R.string.step_services_done
        Step.NOTIFICATIONS -> R.string.step_notifications_done
        Step.PHONE_CHECK -> R.string.step_check_done
        Step.RIDER -> R.string.step_rider_title
        Step.BATTERY -> R.string.step_battery_done
    }

    private fun notNeededText(step: Step) = when (step) {
        Step.BATTERY -> R.string.step_battery_unavailable
        else -> R.string.step_notifications_not_needed
    }

    /** The title resource for a step, for "finish the setup first: …" messages. */
    fun titleRes(step: Step): Int = titleText(step)
}
