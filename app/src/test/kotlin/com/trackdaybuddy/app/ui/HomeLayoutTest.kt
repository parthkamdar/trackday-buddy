package com.trackdaybuddy.app.ui

import org.junit.jupiter.api.Test
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull

class HomeLayoutTest {

    private fun inputs(
        location: Readiness.LocationAccess = Readiness.LocationAccess.PRECISE,
        services: Boolean = true,
        notifications: Readiness.Notifications = Readiness.Notifications.GRANTED,
        check: Readiness.PhoneCheck = Readiness.PhoneCheck.PASSED,
        battery: Readiness.Battery = Readiness.Battery.UNRESTRICTED,
        rider: Readiness.Rider = Readiness.Rider.GIVEN,
    ) = Readiness.Inputs(
        location = location,
        locationAskBlocked = false,
        locationServicesOn = services,
        notifications = notifications,
        phoneCheck = check,
        battery = battery,
        rider = rider,
    )

    @Test
    fun `a phone that can record shows the record screen`() {
        assertEquals(HomeLayout.Mode.RECORD, HomeLayout.mode(inputs()))
    }

    @Test
    fun `no precise location is the checklist`() {
        val i = inputs(location = Readiness.LocationAccess.APPROXIMATE_ONLY)
        assertEquals(HomeLayout.Mode.SETUP, HomeLayout.mode(i))
    }

    @Test
    fun `a phone check in progress keeps the checklist, because it is the thing happening`() {
        assertEquals(
            HomeLayout.Mode.SETUP,
            HomeLayout.mode(inputs(check = Readiness.PhoneCheck.RUNNING)),
        )
    }

    @Test
    fun `a suspect phone check still records, with the warning on the record screen`() {
        assertEquals(
            HomeLayout.Mode.RECORD,
            HomeLayout.mode(inputs(check = Readiness.PhoneCheck.NO_FIX)),
        )
    }

    @Test
    fun `an optional step never stands in front of the record action`() {
        val i = inputs(
            notifications = Readiness.Notifications.NOT_ASKED,
            battery = Readiness.Battery.NOT_ASKED,
            rider = Readiness.Rider.NOT_ASKED,
        )
        assertEquals(HomeLayout.Mode.RECORD, HomeLayout.mode(i))
        // Offered one at a time, in the order the checklist has them.
        assertEquals(Readiness.Step.NOTIFICATIONS, HomeLayout.nudge(i))
    }

    @Test
    fun `nothing is offered once every optional step is answered, either way`() {
        val i = inputs(
            notifications = Readiness.Notifications.REFUSED,
            battery = Readiness.Battery.DECLINED,
            rider = Readiness.Rider.SKIPPED,
        )
        assertNull(HomeLayout.nudge(i))
    }

    @Test
    fun `no nudge while the checklist is the screen`() {
        val i = inputs(
            location = Readiness.LocationAccess.NONE,
            notifications = Readiness.Notifications.NOT_ASKED,
        )
        assertNull(HomeLayout.nudge(i))
    }

    @Test
    fun `progress counts only the steps that must be done`() {
        val i = inputs(
            check = Readiness.PhoneCheck.NOT_RUN,
            notifications = Readiness.Notifications.NOT_ASKED,
        )
        val p = HomeLayout.progress(i)
        assertEquals(2, p.done)
        assertEquals(3, p.total)
    }
}
