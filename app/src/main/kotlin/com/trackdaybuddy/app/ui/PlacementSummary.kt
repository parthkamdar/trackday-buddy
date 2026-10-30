package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.track.StartFinishPlacement
import java.util.Locale

/**
 * What a rider is shown after touching the map to place a start/finish.
 *
 * The decision they are being asked to make is "is this line right", and the only
 * evidence that answers it is whether the line times the ride it was just placed from.
 * So the panel leads with the lap count and the verdict, not with the coordinates.
 *
 * Held apart from the views so the wording can be tested without a phone.
 */
internal object PlacementSummary {

    data class Panel(
        /** One line, large: the answer. */
        val headline: String,
        /** The derived numbers a rider may want to check. */
        val detail: String,
        /** Everything wrong or worth knowing. Empty when there is nothing. */
        val warnings: List<String>,
        /** Whether saving this line is a reasonable thing to do. */
        val worthSaving: Boolean,
    )

    fun of(
        placement: StartFinishPlacement.Placement,
        check: StartFinishPlacement.Verification,
    ): Panel {
        val line = placement.line
        val headline = when (check.verdict) {
            StartFinishPlacement.Verdict.WORKS ->
                "%d laps, %.0f m each".format(check.lapCount, check.medianDistanceM)
            StartFinishPlacement.Verdict.NO_LAPS -> "No laps from this line"
            else -> "%d laps, but something is off".format(check.lapCount)
        }

        val detail = buildString {
            append("facing %.0f deg · %.0f m wide".format(
                Locale.ROOT, line.bearingDeg ?: 0.0, line.widthM,
            ))
            // The width is derived from the receiver, and a rider who does not know
            // that will think we picked it arbitrarily.
            append("\nwidth from this session's own %.0f m GPS accuracy".format(
                Locale.ROOT, placement.medianAccuracyM,
            ))
            check.lapTimeSigmaSeconds?.let {
                append("\nlap times vary by %.2f s over %d clean laps".format(
                    Locale.ROOT, it, check.cleanLapCount,
                ))
            }
        }

        val warnings = buildList {
            addAll(placement.warnings)
            if (check.verdict != StartFinishPlacement.Verdict.WORKS) {
                add(check.verdict.riderFacing.replaceFirstChar { it.uppercase() } + ".")
            }
            check.betterWidth?.let {
                add(
                    "A %.0f m gate finds %d laps instead of %d. Tap again to try it."
                        .format(Locale.ROOT, it.widthM, it.laps, check.lapCount),
                )
            }
        }

        // A line that times no laps is not worth keeping, whatever else is true of it.
        // Anything else is the rider's call: they can see the circuit and we cannot.
        return Panel(
            headline = headline,
            detail = detail,
            warnings = warnings,
            worthSaving = check.verdict != StartFinishPlacement.Verdict.NO_LAPS,
        )
    }
}
