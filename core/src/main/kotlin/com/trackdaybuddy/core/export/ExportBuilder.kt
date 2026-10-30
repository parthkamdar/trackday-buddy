package com.trackdaybuddy.core.export

import com.trackdaybuddy.core.lap.LapSet
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.export.ExportSession

/**
 * Stage 13: the session as a table somebody else can read.
 *
 * Everything the pipeline has worked out about each fix, flattened. The one piece of
 * judgement here is **which fixes go in**: only `Session.usableFixes`, because a fix
 * that ingest rejected at 96 m of reported accuracy is not a position, and putting it
 * in an export hands a third-party tool a spike we already decided not to believe.
 * How many were left out goes in `ExportSession.notes`, so the omission is visible.
 */
public object ExportBuilder {

    /**
     * @param frame null when no centreline exists for this venue; the `s` and `n`
     *   columns are then null throughout and a note says so.
     * @param trackName the venue, for the file header. Null is allowed.
     */
    public fun build(
        session: Session,
        laps: LapSet,
        frame: TrackFrame?,
        sessionName: String,
        trackName: String?,
    ): ExportSession {
        TODO("packet 0003")
    }
}
