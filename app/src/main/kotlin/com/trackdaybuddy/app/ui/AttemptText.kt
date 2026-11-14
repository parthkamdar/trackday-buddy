package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.R
import com.trackdaybuddy.core.session.AttemptFailure
import com.trackdaybuddy.core.session.AttemptStage
import com.trackdaybuddy.core.session.CaptureAttempt

/**
 * What a row says about a recording that saved nothing, decided without a view.
 *
 * The service knows the cause as an [AttemptFailure]; the rider needs a sentence. The
 * mapping lives here rather than in the row-building code so that every branch of it is
 * pinned by a test — including the two that matter most, which are the ones where
 * nobody managed to say what went wrong.
 */
internal object AttemptText {

    /**
     * The sentence after "No data recorded."
     *
     * With no stated failure the stage is all there is, and the two stages mean
     * genuinely different things to a rider: [AttemptStage.REQUESTED] is a recording
     * that never began, [AttemptStage.CAPTURING] is one that began and was cut off
     * before anything reached the file — a phone killed mid-ride, which is what a
     * pocket and an OEM battery manager do together.
     */
    fun reason(attempt: CaptureAttempt?): Int = when (attempt?.failure) {
        AttemptFailure.NO_DEVICE_PROFILE -> R.string.attempt_no_profile
        AttemptFailure.LOCATION_PERMISSION -> R.string.attempt_location_permission
        AttemptFailure.LOCATION_OFF -> R.string.attempt_location_off
        AttemptFailure.SENSORS_UNAVAILABLE -> R.string.attempt_sensors
        AttemptFailure.SERVICE_NOT_STARTED -> R.string.attempt_service_not_started
        AttemptFailure.SERVICE_RESTARTED -> R.string.attempt_service_restarted
        AttemptFailure.WRITER_FAILED -> R.string.attempt_writer_failed
        AttemptFailure.NOT_READY -> R.string.attempt_not_ready
        null -> when (attempt?.stage) {
            AttemptStage.CAPTURING, AttemptStage.FAILED -> R.string.attempt_interrupted
            else -> R.string.attempt_unknown
        }
    }

    /**
     * Whether the technical half is worth showing under the sentence.
     *
     * Only when it adds something. "IOException: no space left on device" earns its
     * line; an empty detail does not, and neither does one that only repeats the
     * category the rider has already read.
     */
    fun detail(attempt: CaptureAttempt?): String? =
        attempt?.detail?.trim()?.takeIf { it.isNotEmpty() }

    /**
     * Why a START that the screen refused was refused.
     *
     * The same order as [Readiness.whyCannotRecord], because the rider is told to fix
     * these one at a time and the marker should name the one they were told about. A
     * refusal is reachable mostly when the phone changed under the screen — Location
     * switched off in the shade while the app was open, permission withdrawn by the
     * system — which is exactly when a row saying so is worth having.
     */
    fun refusal(i: Readiness.Inputs): AttemptFailure = when {
        i.location != Readiness.LocationAccess.PRECISE -> AttemptFailure.LOCATION_PERMISSION
        !i.locationServicesOn -> AttemptFailure.LOCATION_OFF
        i.phoneCheck == Readiness.PhoneCheck.NOT_RUN -> AttemptFailure.NO_DEVICE_PROFILE
        else -> AttemptFailure.NOT_READY
    }
}
