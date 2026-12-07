package com.trackdaybuddy.app

import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackSource

/**
 * Pure state transition for saving a placed start/finish line onto the matched track (or
 * a synthetic manual track when none was matched).
 *
 * Kept free of Android dependencies and clock calls so the pre-save vs. post-save state
 * can be verified on the JVM without a device.
 */
internal object StartFinishSave {

    data class Result(val track: TrackDefinition, val existing: TrackLine?)

    fun apply(matched: TrackDefinition?, line: TrackLine, newTrackId: String): Result {
        val base = matched ?: TrackDefinition(
            id = newTrackId,
            name = "Loop from this ride",
            source = TrackSource.MANUAL,
            notes = "Placed by hand on the phone. Not a surveyed circuit.",
        )
        val track = base.copy(
            startFinish = line,
            sourceDetail = "start/finish placed by hand on the phone",
        )
        return Result(track = track, existing = matched?.startFinish)
    }
}
