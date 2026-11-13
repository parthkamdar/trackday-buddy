package com.trackdaybuddy.app

import com.trackdaybuddy.core.debrief.DebriefPipeline
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.track.TrackMatch

/**
 * The last session read, kept so the next screen does not read it again.
 *
 * A thirteen-megabyte log is several seconds of ingest. The debrief pays that once and
 * is expected to; a rider tapping lap 4, reading it, going back and tapping lap 5 must
 * not pay it five more times, because that is the one interaction this app has that
 * happens between sessions with a helmet in the other hand.
 *
 * One entry, held strongly, replaced whenever a different session is opened. Not a
 * cache in the general sense and deliberately not: a map keyed by path would grow until
 * the process died, and the only locality that exists here is "the session I am
 * currently looking at".
 *
 * **Every reader must handle a miss.** Android can kill and restart the process between
 * two activities, so an empty cache is an ordinary state and not an error.
 */
internal object SessionCache {

    data class Entry(
        val path: String,
        val session: Session,
        val match: TrackMatch.Match?,
        val result: DebriefPipeline.Result,
    )

    private var entry: Entry? = null

    @Synchronized
    fun get(path: String): Entry? = entry?.takeIf { it.path == path }

    @Synchronized
    fun put(value: Entry) {
        entry = value
    }

    /** Drops the entry if it is [path] — called when that session file is deleted. */
    @Synchronized
    fun forget(path: String) {
        if (entry?.path == path) entry = null
    }
}
