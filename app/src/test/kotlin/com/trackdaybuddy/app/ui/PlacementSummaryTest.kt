package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.track.StartFinishPlacement
import com.trackdaybuddy.format.track.TrackLine
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What the phone shows after a rider touches the map to place a start/finish.
 *
 * The decision being asked for is "is this line right", and the only evidence that
 * answers it is whether the line times the ride it was placed from. These tests are
 * about the panel leading with that rather than with coordinates.
 */
class PlacementSummaryTest {

    @Test
    fun `the headline is the lap count, because that is the answer`() {
        val panel = PlacementSummary.of(placement(), works())

        assertTrue(panel.headline.contains("7 laps"), panel.headline)
        assertTrue(panel.headline.contains("809 m"), panel.headline)
    }

    @Test
    fun `a line that times nothing says so and is not worth saving`() {
        val panel = PlacementSummary.of(placement(), noLaps())

        assertTrue(panel.headline.contains("No laps"), panel.headline)
        assertFalse(panel.worthSaving)
    }

    @Test
    fun `a line that works carries no warnings`() {
        assertTrue(PlacementSummary.of(placement(), works()).warnings.isEmpty())
    }

    @Test
    fun `an inconsistent line is still saveable, because the rider can see the circuit`() {
        // We know the laps disagree; we do not know whether the rider took a different
        // route on one of them. Refusing to save would be us overruling the only
        // person who can see the track.
        val panel = PlacementSummary.of(placement(), rideVaried())

        assertTrue(panel.worthSaving)
        assertTrue(panel.warnings.isNotEmpty())
    }

    @Test
    fun `the verdict reaches the rider in plain words`() {
        val panel = PlacementSummary.of(placement(), rideVaried())

        assertTrue(
            panel.warnings.any { it.contains("ride rather than the line") },
            panel.warnings.toString(),
        )
        assertTrue(panel.warnings.none { it.contains("_") }, "an enum name leaked")
    }

    @Test
    fun `a better width is offered with the laps it would find`() {
        val panel = PlacementSummary.of(placement(), missesLaps())

        assertTrue(panel.warnings.any { it.contains("45 m") }, panel.warnings.toString())
        assertTrue(panel.warnings.any { it.contains("7 laps instead of 3") }, panel.warnings.toString())
    }

    @Test
    fun `the placement's own warnings are carried through`() {
        val panel = PlacementSummary.of(
            placement(warnings = listOf("That point is 200 m from anywhere you rode")),
            works(),
        )
        assertTrue(panel.warnings.any { it.contains("200 m") }, panel.warnings.toString())
    }

    @Test
    fun `the detail says where the width came from`() {
        // A rider who does not know the width is derived from their own receiver will
        // think we picked 40 m arbitrarily.
        val detail = PlacementSummary.of(placement(), works()).detail

        assertTrue(detail.contains("GPS accuracy"), detail)
        assertTrue(detail.contains("8 m"), detail)
        assertTrue(detail.contains("40 m wide"), detail)
        assertTrue(detail.contains("271 deg"), detail)
    }

    @Test
    fun `numbers read the same whatever the machine's locale is`() {
        val original = java.util.Locale.getDefault()
        try {
            java.util.Locale.setDefault(java.util.Locale.GERMANY)
            val panel = PlacementSummary.of(placement(), works())
            assertTrue(panel.detail.contains("0.15 s"), panel.detail)
        } finally {
            java.util.Locale.setDefault(original)
        }
    }

    private fun placement(warnings: List<String> = emptyList()) =
        StartFinishPlacement.Placement(
            line = TrackLine(
                name = "start/finish",
                centerLatDeg = 12.877388,
                centerLonDeg = 77.743318,
                bearingDeg = 271.0,
                widthM = 40.0,
                uniDirectional = true,
            ),
            anchorIndex = 42,
            snappedByM = 3.0,
            medianAccuracyM = 8.0,
            worstHeadingDisagreementDeg = 4.0,
            warnings = warnings,
        )

    private fun works() = StartFinishPlacement.Verification(
        verdict = StartFinishPlacement.Verdict.WORKS,
        lapCount = 7, cleanLapCount = 7,
        medianDistanceM = 809.0, distanceSpread = 0.01, lapTimeSigmaSeconds = 0.15,
    )

    private fun noLaps() = StartFinishPlacement.Verification(
        verdict = StartFinishPlacement.Verdict.NO_LAPS,
        lapCount = 0, cleanLapCount = 0,
        medianDistanceM = 0.0, distanceSpread = 0.0, lapTimeSigmaSeconds = null,
    )

    private fun rideVaried() = works().copy(
        verdict = StartFinishPlacement.Verdict.RIDE_VARIED,
        distanceSpread = 0.2,
    )

    private fun missesLaps() = works().copy(
        verdict = StartFinishPlacement.Verdict.MISSES_LAPS,
        lapCount = 3,
        betterWidth = StartFinishPlacement.WidthSuggestion(45.0, 40.0, 50.0, 7),
    )
}
