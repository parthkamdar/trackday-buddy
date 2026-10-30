package com.trackdaybuddy.replay

/**
 * `tdb export` — a session in a format something else can open.
 *
 * ```
 * tdb export <session.tdblog> --format csv|vbo [--track <file.tdbtrack>] [-o <out>]
 * ```
 *
 * With no `-o`, the file is written next to the session with the matching extension
 * and the path is printed. With no `--track`, the lap, `s` and `n` columns are empty
 * and the file says why in its own comments — an export without a track is still
 * useful, and refusing to produce one would be worse.
 */
internal object Export {

    fun run(args: List<String>): Int {
        TODO("packet 0003")
    }

    /**
     * Render the report a run prints to stdout: what was written, where, how many rows.
     *
     * Held apart from [run] so it can be tested without a file system.
     */
    fun summary(path: String, format: String, rowCount: Int, notes: List<String>): String {
        TODO("packet 0003")
    }
}
