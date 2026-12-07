package com.trackdaybuddy.app.ui

import androidx.annotation.StringRes
import com.trackdaybuddy.app.R
import com.trackdaybuddy.format.track.TrackLine

/**
 * Which action the map's start/finish button performs and what the confirmation says after
 * saving.
 *
 * Held apart from [com.trackdaybuddy.app.MapController] and the composables so the wording
 * choices can be tested on the JVM without a phone.
 */
internal object StartFinishText {

    @StringRes
    fun button(existing: TrackLine?, placing: Boolean): Int = when {
        placing -> R.string.map_place_cancel
        existing == null -> R.string.map_place
        else -> R.string.map_move
    }

    @StringRes
    fun savedTitle(existing: TrackLine?): Int =
        if (existing == null) R.string.map_place_saved else R.string.map_move_saved

    @StringRes
    fun savedNote(existing: TrackLine?): Int =
        if (existing == null) R.string.map_place_saved_note else R.string.map_move_saved_note
}
