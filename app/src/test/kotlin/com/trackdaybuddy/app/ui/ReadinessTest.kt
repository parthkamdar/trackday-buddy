package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.ui.Readiness.Banner
import com.trackdaybuddy.app.ui.Readiness.Battery
import com.trackdaybuddy.app.ui.Readiness.Inputs
import com.trackdaybuddy.app.ui.Readiness.LocationAccess
import com.trackdaybuddy.app.ui.Readiness.Notifications
import com.trackdaybuddy.app.ui.Readiness.PhoneCheck
import com.trackdaybuddy.app.ui.Readiness.Step
import com.trackdaybuddy.app.ui.Readiness.StepStatus
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/** First run on a phone that has never had the app, held apart from its views. */
class ReadinessTest {

    private val freshInstall = Inputs(
        location = LocationAccess.NONE,
        locationAskBlocked = false,
        locationServicesOn = true,
        notifications = Notifications.NOT_ASKED,
        phoneCheck = PhoneCheck.NOT_RUN,
        battery = Battery.NOT_ASKED,
    )

    private val allDone = freshInstall.copy(
        location = LocationAccess.PRECISE,
        notifications = Notifications.GRANTED,
        phoneCheck = PhoneCheck.PASSED,
        battery = Battery.UNRESTRICTED,
        rider = Readiness.Rider.GIVEN,
    )

    @Test
    fun `a fresh install starts at location and cannot record`() {
        assertEquals(Step.LOCATION, Readiness.next(freshInstall))
        assertFalse(Readiness.canRecord(freshInstall))
        assertEquals(Step.LOCATION, Readiness.whyCannotRecord(freshInstall))
        assertEquals(Banner.SETUP, Readiness.banner(freshInstall, false, false, false))
    }

    @Test
    fun `the steps come in the order they depend on each other`() {
        var i = freshInstall
        assertEquals(Step.LOCATION, Readiness.next(i))
        i = i.copy(location = LocationAccess.PRECISE)
        assertEquals(Step.NOTIFICATIONS, Readiness.next(i))
        i = i.copy(notifications = Notifications.GRANTED)
        assertEquals(Step.PHONE_CHECK, Readiness.next(i))
        i = i.copy(phoneCheck = PhoneCheck.PASSED)
        assertEquals(Step.RIDER, Readiness.next(i))
        i = i.copy(rider = Readiness.Rider.SKIPPED)
        assertEquals(Step.BATTERY, Readiness.next(i))
        i = i.copy(battery = Battery.UNRESTRICTED)
        assertNull(Readiness.next(i))
        assertTrue(Readiness.isSetUp(i))
    }

    @Test
    fun `exactly one step is next and everything after it waits`() {
        val steps = Readiness.steps(freshInstall)
        assertEquals(1, steps.count { it.second == StepStatus.NEXT })
        assertEquals(StepStatus.NEXT, steps.first().second)
        // Location services are already on, so that step is done; every unfinished step
        // after the first waits for it.
        assertEquals(StepStatus.DONE, steps.first { it.first == Step.LOCATION_SERVICES }.second)
        assertTrue(
            steps.drop(1).filter { it.first != Step.LOCATION_SERVICES }
                .all { it.second == StepStatus.WAITING },
        )
    }

    @Test
    fun `approximate location is not enough`() {
        val i = allDone.copy(location = LocationAccess.APPROXIMATE_ONLY)
        assertFalse(Readiness.canRecord(i), "approximate location is useless for this app")
        assertEquals(Step.LOCATION, Readiness.next(i))
        assertEquals(Banner.SETUP, Readiness.banner(i, false, false, false))
    }

    @Test
    fun `location switched off blocks recording even with permission`() {
        val i = allDone.copy(locationServicesOn = false)
        assertFalse(Readiness.canRecord(i))
        assertEquals(Step.LOCATION_SERVICES, Readiness.whyCannotRecord(i))
    }

    @Test
    fun `refusing notifications or battery never blocks a recording`() {
        val i = allDone.copy(notifications = Notifications.REFUSED, battery = Battery.DECLINED)
        assertTrue(Readiness.canRecord(i))
        assertTrue(Readiness.isSetUp(i), "a declined suggestion is not asked again as a wall")
        assertEquals(Banner.READY, Readiness.banner(i, false, false, false))
    }

    @Test
    fun `the battery question does not stand between setup and the first recording`() {
        val i = allDone.copy(battery = Battery.NOT_ASKED)
        assertEquals(Step.BATTERY, Readiness.next(i))
        assertTrue(Readiness.canRecord(i))
    }

    @Test
    fun `notifications are not a step before Android 13`() {
        val i = freshInstall.copy(location = LocationAccess.PRECISE, notifications = Notifications.NOT_NEEDED)
        assertEquals(Step.PHONE_CHECK, Readiness.next(i))
        assertEquals(
            StepStatus.NOT_NEEDED,
            Readiness.steps(i).first { it.first == Step.NOTIFICATIONS }.second,
        )
    }

    @Test
    fun `no phone check means no recording, which is what silently failed on 2026-11-08`() {
        val i = allDone.copy(phoneCheck = PhoneCheck.NOT_RUN)
        assertFalse(Readiness.canRecord(i))
        assertEquals(Step.PHONE_CHECK, Readiness.whyCannotRecord(i))
    }

    @Test
    fun `a distrusted phone check is the next thing to do, but recording stays possible`() {
        for (verdict in listOf(PhoneCheck.NO_FIX, PhoneCheck.NO_MEASUREMENTS)) {
            val i = allDone.copy(phoneCheck = verdict)
            assertTrue(Readiness.canRecord(i), "a friend whose phone never passes must still record")
            assertFalse(Readiness.startIsPrimary(i), "the check, not Start, is the primary action")
            assertEquals(Step.PHONE_CHECK, Readiness.next(i))
            assertEquals(Banner.CHECK_AGAIN, Readiness.banner(i, false, false, false))
        }
        assertTrue(Readiness.startIsPrimary(allDone))
    }

    @Test
    fun `the rider label is optional`() {
        val i = allDone.copy(rider = Readiness.Rider.NOT_ASKED)
        assertTrue(Readiness.canRecord(i))
        assertEquals(Step.RIDER, Readiness.next(i))
        assertTrue(Readiness.isSetUp(allDone.copy(rider = Readiness.Rider.SKIPPED)))
    }

    @Test
    fun `a running phone check is not finished`() {
        val i = allDone.copy(phoneCheck = PhoneCheck.RUNNING)
        assertFalse(Readiness.canRecord(i))
        assertEquals(Banner.CHECKING_PHONE, Readiness.banner(i, false, false, false))
    }

    @Test
    fun `recording outranks every other banner`() {
        assertEquals(Banner.RECORDING, Readiness.banner(freshInstall, true, true, true))
        assertEquals(Banner.RECORDING, Readiness.banner(allDone, true, false, false))
    }

    @Test
    fun `a failed capture is said before ready`() {
        assertEquals(Banner.FAILED, Readiness.banner(allDone, false, true, false))
        assertEquals(Banner.SAVED, Readiness.banner(allDone, false, false, true))
        assertEquals(Banner.READY, Readiness.banner(allDone, false, false, false))
    }
}
