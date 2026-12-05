package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.R
import com.trackdaybuddy.app.ui.Readiness.Step
import com.trackdaybuddy.app.ui.Readiness.StepStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class SetupStepsTest {

    private fun inputs(
        location: Readiness.LocationAccess = Readiness.LocationAccess.PRECISE,
        blocked: Boolean = false,
        check: Readiness.PhoneCheck = Readiness.PhoneCheck.PASSED,
    ) = Readiness.Inputs(
        location = location,
        locationAskBlocked = blocked,
        locationServicesOn = true,
        notifications = Readiness.Notifications.GRANTED,
        phoneCheck = check,
        battery = Readiness.Battery.UNRESTRICTED,
    )

    private fun describe(
        step: Step,
        status: StepStatus,
        i: Readiness.Inputs = inputs(),
        editing: Boolean = false,
        label: String? = null,
        running: Boolean = false,
        recording: Boolean = false,
    ) = SetupSteps.describe(step, status, i, editing, label, running, recording)

    @Test
    fun `a refused location that Android will not ask again sends the rider to settings`() {
        val i = inputs(location = Readiness.LocationAccess.NONE, blocked = true)
        val card = describe(Step.LOCATION, StepStatus.NEXT, i)
        assertEquals(R.string.step_location_refused, card.bodyRes)
        assertEquals(R.string.open_settings, card.primaryRes)
        assertEquals(SetupSteps.Tone.ACTIVE, card.tone)
    }

    @Test
    fun `approximate location says it is too coarse`() {
        val i = inputs(location = Readiness.LocationAccess.APPROXIMATE_ONLY)
        assertEquals(R.string.step_location_approximate, describe(Step.LOCATION, StepStatus.NEXT, i).bodyRes)
    }

    @Test
    fun `a phone check that never found a position is shown as attention, with a re-run`() {
        val i = inputs(check = Readiness.PhoneCheck.NO_FIX)
        val card = describe(Step.PHONE_CHECK, StepStatus.REDO, i)
        assertEquals(SetupSteps.Tone.ATTENTION, card.tone)
        assertEquals(R.string.step_check_no_fix, card.bodyRes)
        assertEquals(R.string.step_check_again, card.primaryRes)
    }

    @Test
    fun `while the check runs its button is dead and the body takes the progress line`() {
        val i = inputs(check = Readiness.PhoneCheck.RUNNING)
        val card = describe(Step.PHONE_CHECK, StepStatus.NEXT, i, running = true)
        assertFalse(card.primaryEnabled)
        assertTrue(card.bodyTakesProgress)
    }

    @Test
    fun `no setup button is live while a recording is running`() {
        assertFalse(describe(Step.LOCATION, StepStatus.NEXT, recording = true).primaryEnabled)
    }

    @Test
    fun `a given rider name is shown as done and offers a change`() {
        val card = describe(Step.RIDER, StepStatus.DONE, label = "Arjun")
        assertEquals(SetupSteps.Tone.DONE, card.tone)
        assertEquals("Arjun", card.titleArg)
        assertEquals(R.string.step_rider_change, card.primaryRes)
        assertFalse(card.showsInput)
    }

    @Test
    fun `changing the rider name reopens it as the step to do now`() {
        val card = describe(Step.RIDER, StepStatus.DONE, editing = true, label = "Arjun")
        assertEquals(SetupSteps.Tone.ACTIVE, card.tone)
        assertTrue(card.showsInput)
        assertEquals(R.string.step_rider_skip, card.secondaryRes)
    }

    @Test
    fun `a declined battery step comes back as attention, not as done`() {
        val card = describe(Step.BATTERY, StepStatus.DECLINED)
        assertEquals(SetupSteps.Tone.ATTENTION, card.tone)
        assertEquals(R.string.step_battery_ask_again, card.primaryRes)
    }

    @Test
    fun `a step that has to wait for the one above says so and offers nothing`() {
        val card = describe(Step.NOTIFICATIONS, StepStatus.WAITING)
        assertEquals(SetupSteps.Tone.MUTED, card.tone)
        assertEquals(R.string.step_waiting, card.bodyRes)
        assertNull(card.primaryRes)
    }
}
