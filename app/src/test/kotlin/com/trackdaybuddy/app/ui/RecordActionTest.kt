package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.ui.RecordAction.Kind
import com.trackdaybuddy.app.ui.Readiness.Battery
import com.trackdaybuddy.app.ui.Readiness.Inputs
import com.trackdaybuddy.app.ui.Readiness.LocationAccess
import com.trackdaybuddy.app.ui.Readiness.Notifications
import com.trackdaybuddy.app.ui.Readiness.PhoneCheck
import com.trackdaybuddy.app.ui.Readiness.Step
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * The resolution the rider asked for: pre-flight runs by itself, and the button is
 * either START or the one thing blocking it. Three outcomes, plus recording and waiting.
 */
class RecordActionTest {

    private val ready = Inputs(
        location = LocationAccess.PRECISE,
        locationAskBlocked = false,
        locationServicesOn = true,
        notifications = Notifications.GRANTED,
        phoneCheck = PhoneCheck.PASSED,
        battery = Battery.UNRESTRICTED,
        rider = Readiness.Rider.GIVEN,
    )

    private fun resolve(
        i: Inputs = ready,
        recording: Boolean = false,
        checking: Boolean = false,
        problems: List<String>? = emptyList(),
        slow: Boolean = false,
        mount: Boolean = true,
    ) = RecordAction.resolve(i, recording, checking, problems, slow, mount)

    @Test
    fun `everything passes, so START is the one action`() {
        val r = resolve()
        assertEquals(Kind.START, r.kind)
        assertTrue(r.enabled)
    }

    @Test
    fun `START waits for the placement answer`() {
        assertFalse(resolve(mount = false).enabled)
        assertEquals(Kind.START, resolve(mount = false).kind)
    }

    @Test
    fun `no phone check yet blocks, naming the step`() {
        val r = resolve(i = ready.copy(phoneCheck = PhoneCheck.NOT_RUN))
        assertEquals(Kind.BLOCKED, r.kind)
        assertFalse(r.enabled)
        assertEquals(Step.PHONE_CHECK, r.blockingStep)
    }

    @Test
    fun `location refused or switched off blocks and is not overridable`() {
        assertEquals(Step.LOCATION, resolve(i = ready.copy(location = LocationAccess.NONE)).blockingStep)
        assertEquals(Step.LOCATION, resolve(i = ready.copy(location = LocationAccess.APPROXIMATE_ONLY)).blockingStep)
        val off = resolve(i = ready.copy(locationServicesOn = false), problems = listOf("x"))
        assertEquals(Kind.BLOCKED, off.kind)
        assertEquals(Step.LOCATION_SERVICES, off.blockingStep)
    }

    @Test
    fun `a pre-flight problem offers START ANYWAY with the one thing to fix`() {
        val r = resolve(problems = listOf("Battery at 8%", "Only 300 MB free"))
        assertEquals(Kind.START_ANYWAY, r.kind)
        assertTrue(r.enabled, "pre-flight warns, never stops you")
        assertEquals("Battery at 8%", r.problem, "the first problem, not a list")
    }

    @Test
    fun `a distrusted phone check offers START ANYWAY, not START`() {
        for (verdict in listOf(PhoneCheck.NO_FIX, PhoneCheck.NO_MEASUREMENTS)) {
            val r = resolve(i = ready.copy(phoneCheck = verdict))
            assertEquals(Kind.START_ANYWAY, r.kind)
            assertTrue(r.enabled)
            assertTrue(r.suspectProfile)
        }
    }

    @Test
    fun `before pre-flight lands the button is disabled, and says so only when slow`() {
        val quick = resolve(problems = null)
        assertEquals(Kind.WAITING_FOR_PREFLIGHT, quick.kind)
        assertFalse(quick.enabled)
        assertFalse(quick.sayChecking, "no flicker for a check that takes milliseconds")
        assertTrue(resolve(problems = null, slow = true).sayChecking)
    }

    @Test
    fun `a running phone check is not a moment to record`() {
        assertEquals(Kind.BLOCKED, resolve(checking = true).kind)
    }

    @Test
    fun `recording always shows STOP, whatever else is true`() {
        val r = resolve(i = ready.copy(location = LocationAccess.NONE), recording = true, problems = null, mount = false)
        assertEquals(Kind.STOP, r.kind)
        assertTrue(r.enabled, "a running capture must always be stoppable")
    }
}
