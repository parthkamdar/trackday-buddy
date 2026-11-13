package com.trackdaybuddy.app.ui

import com.trackdaybuddy.app.R
import com.trackdaybuddy.core.session.AttemptFailure
import com.trackdaybuddy.core.session.AttemptStage
import com.trackdaybuddy.core.session.CaptureAttempt
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Test

/**
 * What the rider reads on a recording that saved nothing.
 *
 * The two cases at the bottom are the ones that matter: a failure nobody named still
 * has to say something, and it has to say the right one of two different things.
 */
class AttemptTextTest {

    private fun attempt(
        stage: AttemptStage = AttemptStage.REQUESTED,
        failure: AttemptFailure? = null,
        detail: String = "",
    ) = CaptureAttempt("20261113-091500", 1L, stage, failure, detail)

    @Test
    fun `every failure has words of its own`() {
        val said = AttemptFailure.entries.map { AttemptText.reason(attempt(failure = it)) }
        assertEquals(AttemptFailure.entries.size, said.toSet().size, "two failures share a sentence")
        assertEquals(0, said.count { it == R.string.attempt_unknown })
    }

    @Test
    fun `a named failure wins over the stage`() {
        assertEquals(
            R.string.attempt_writer_failed,
            AttemptText.reason(attempt(AttemptStage.CAPTURING, AttemptFailure.WRITER_FAILED)),
        )
    }

    @Test
    fun `a recording that never began and one that was cut off read differently`() {
        val neverBegan = AttemptText.reason(attempt(AttemptStage.REQUESTED))
        val cutOff = AttemptText.reason(attempt(AttemptStage.CAPTURING))
        assertEquals(R.string.attempt_unknown, neverBegan)
        assertEquals(R.string.attempt_interrupted, cutOff)
        assertNotEquals(neverBegan, cutOff)
    }

    @Test
    fun `a row with no attempt behind it still has a sentence`() {
        assertEquals(R.string.attempt_unknown, AttemptText.reason(null))
    }

    @Test
    fun `the technical half is shown only when there is one`() {
        assertNull(AttemptText.detail(null))
        assertNull(AttemptText.detail(attempt(detail = "   ")))
        assertEquals("IOException: no space", AttemptText.detail(attempt(detail = "IOException: no space")))
    }

    // ── Which refusal the marker records ──────────────────────────────────────────────

    private val ready = Readiness.Inputs(
        location = Readiness.LocationAccess.PRECISE,
        locationAskBlocked = false,
        locationServicesOn = true,
        notifications = Readiness.Notifications.GRANTED,
        phoneCheck = Readiness.PhoneCheck.PASSED,
        battery = Readiness.Battery.UNRESTRICTED,
        rider = Readiness.Rider.GIVEN,
    )

    @Test
    fun `a refusal names the same thing the screen told the rider to fix`() {
        assertEquals(
            AttemptFailure.LOCATION_PERMISSION,
            AttemptText.refusal(ready.copy(location = Readiness.LocationAccess.NONE)),
        )
        assertEquals(
            AttemptFailure.LOCATION_OFF,
            AttemptText.refusal(ready.copy(locationServicesOn = false)),
        )
        assertEquals(
            AttemptFailure.NO_DEVICE_PROFILE,
            AttemptText.refusal(ready.copy(phoneCheck = Readiness.PhoneCheck.NOT_RUN)),
        )
    }

    @Test
    fun `permission comes before Location being off, as it does on the screen`() {
        val both = ready.copy(location = Readiness.LocationAccess.NONE, locationServicesOn = false)
        assertEquals(AttemptFailure.LOCATION_PERMISSION, AttemptText.refusal(both))
        assertEquals(Readiness.Step.LOCATION, Readiness.whyCannotRecord(both))
    }

    @Test
    fun `a phone that could record falls back to something honest`() {
        // Reachable when the check is still running: nothing is wrong, it is just not
        // the moment. The marker must still say something rather than nothing.
        assertEquals(
            AttemptFailure.NOT_READY,
            AttemptText.refusal(ready.copy(phoneCheck = Readiness.PhoneCheck.RUNNING)),
        )
    }
}
