package com.trackdaybuddy.core.session

import java.io.File
import java.time.Instant
import java.time.ZoneId
import java.time.format.DateTimeFormatter
import java.time.LocalDateTime

/**
 * The list of sessions on a device, newest first, labelled the way a rider reads them.
 *
 * Deliberately cheap. The obvious implementation opens each file and asks the
 * summariser when it started and stopped, which is correct and unusable — one of the
 * sessions already on the Note 10 is 34 MB, and a list screen that parses it has to
 * parse it again every time the screen opens. Everything here comes from the filename
 * and the directory entry, so listing a hundred sessions costs one `listFiles()`.
 *
 * **The end time is the file's last-modified stamp**, because the writer closes the file
 * when the session ends. That is an assumption about the writer rather than a fact in
 * the data, and it is wrong by however long a copy or a restore takes — which is why
 * [SessionEntry.endedAtMs] is never used for anything but a label. Any number a rider
 * acts on comes from the session itself.
 */
public object SessionCatalog {

    /** Session logs are named for the moment capture started, in local time. */
    public const val NAME_PATTERN: String = "yyyyMMdd-HHmmss"

    public const val EXTENSION: String = ".tdblog"

    private val nameFormatter: DateTimeFormatter = DateTimeFormatter.ofPattern(NAME_PATTERN)

    /**
     * Builds the catalog from directory entries.
     *
     * Takes the three facts it needs rather than a directory, so it can be tested
     * without a filesystem and so the Android side can hand it whatever it already has.
     *
     * [attempts] are the markers written when the rider pressed START
     * ([CaptureAttempts]). Each one is resolved against the logs:
     *
     *  - a log with bytes carries the same id → the attempt did what it was for, and its
     *    marker is named in [Catalog.staleAttempts] for the caller to delete;
     *  - an empty log carries the same id → the marker's reason is attached to that row,
     *    because "Empty: nothing was recorded" is better with the because;
     *  - no log at all → the attempt becomes a row of its own, which is the whole point.
     *    A rider who pressed START must never again find nothing.
     */
    public fun of(
        files: List<SessionFile>,
        zone: ZoneId,
        attempts: List<CaptureAttempt> = emptyList(),
    ): Catalog {
        val entries = mutableListOf<SessionEntry>()
        val unreadable = mutableListOf<String>()

        for (file in files) {
            // Markers are not sessions and are not noise either; they are handled below.
            if (CaptureAttempts.isAttempt(file.name)) continue
            val entry = tryParse(file, zone)
            if (entry != null) entries += entry else unreadable += file.name
        }

        val stale = mutableListOf<String>()
        for (attempt in attempts) {
            val startedAtMs = startOf(attempt, zone)
            val match = entries.indexOfFirst { it.fileName == attempt.id + EXTENSION }
            when {
                match < 0 -> entries += SessionEntry(
                    fileName = CaptureAttempts.fileName(attempt.id),
                    startedAtMs = startedAtMs,
                    // No end: nothing closed, because nothing opened. [SessionEntry.label]
                    // shows one time rather than inventing a range of zero length.
                    endedAtMs = startedAtMs,
                    sizeBytes = 0L,
                    attempt = attempt,
                )
                entries[match].sizeBytes == 0L ->
                    entries[match] = entries[match].copy(attempt = attempt)
                else -> stale += CaptureAttempts.fileName(attempt.id)
            }
        }

        // Newest first: the one you just recorded is the one you want at the top.
        entries.sortByDescending { it.startedAtMs }
        return Catalog(entries, unreadable, stale)
    }

    /**
     * When the attempt says it began, falling back to its own name.
     *
     * A marker whose body was lost — a process killed between the rename and the write,
     * a truncated file — still has a filename, and the filename is the stamp.
     */
    private fun startOf(attempt: CaptureAttempt, zone: ZoneId): Long {
        if (attempt.startedAtMs > 0L) return attempt.startedAtMs
        return runCatching {
            LocalDateTime.parse(attempt.id, nameFormatter).atZone(zone).toInstant().toEpochMilli()
        }.getOrDefault(0L)
    }

    /** Convenience over [of] for a real directory. A missing directory is empty, not an error. */
    public fun ofDirectory(directory: File, zone: ZoneId): Catalog {
        val files = directory.listFiles()?.map { f ->
            SessionFile(f.name, f.lastModified(), f.length())
        } ?: return Catalog(emptyList(), emptyList())
        return of(files, zone, CaptureAttempts.inDirectory(directory))
    }

    /**
     * Returns null for any name that is not a valid session filename — wrong extension,
     * wrong date format, anything that would let us produce a garbage timestamp.
     */
    private fun tryParse(file: SessionFile, zone: ZoneId): SessionEntry? {
        if (!file.name.endsWith(EXTENSION)) return null
        val stem = file.name.removeSuffix(EXTENSION)
        val startedAtMs = runCatching {
            LocalDateTime.parse(stem, nameFormatter).atZone(zone).toInstant().toEpochMilli()
        }.getOrNull() ?: return null
        return SessionEntry(
            fileName = file.name,
            startedAtMs = startedAtMs,
            endedAtMs = file.lastModifiedMs,
            sizeBytes = file.sizeBytes,
        )
    }
}

/** One directory entry, before it is understood. */
public data class SessionFile(
    val name: String,
    val lastModifiedMs: Long,
    val sizeBytes: Long,
)

/**
 * @property entries newest first.
 * @property unreadable names that are not sessions, or whose timestamp could not be
 *   read. Reported rather than dropped: a session the rider recorded and cannot see is
 *   worse than a line of noise on the screen.
 * @property staleAttempts marker files whose recording exists and holds data. Safe to
 *   delete, and only once no capture is running — the marker of a capture in progress
 *   is the only thing that will survive the phone being killed mid-ride.
 */
public data class Catalog(
    val entries: List<SessionEntry>,
    val unreadable: List<String>,
    val staleAttempts: List<String> = emptyList(),
)

/**
 * @property attempt set when this row came from, or is explained by, a START the rider
 *   pressed. Non-null with a zero [sizeBytes] is a recording that produced nothing.
 */
public data class SessionEntry(
    val fileName: String,
    val startedAtMs: Long,
    val endedAtMs: Long,
    val sizeBytes: Long,
    val attempt: CaptureAttempt? = null,
) {
    /**
     * What the rider sees in the list: `29 Oct | 21:55 - 22:01`.
     *
     * A 24-hour clock because a trackday runs through the middle of the day and am/pm
     * is one more thing to read. No year: a list of your own sessions is read in
     * relation to today, and the year is in the filename if it is ever needed.
     */
    public fun label(zone: ZoneId): String {
        val start = Instant.ofEpochMilli(startedAtMs).atZone(zone)
        val end = Instant.ofEpochMilli(endedAtMs).atZone(zone)
        // Day and month without year — a rider reads their own list in relation to today.
        // 24-hour clock: a trackday runs through midday and am/pm is one more thing to parse.
        val dayMonth = "%d %s".format(
            start.dayOfMonth,
            start.month.getDisplayName(
                java.time.format.TextStyle.SHORT,
                java.util.Locale.ENGLISH,
            ),
        )
        val startTime = "%02d:%02d".format(start.hour, start.minute)
        // Nothing ever closed this one, so there is no second time to show. A range of
        // zero length would read as a recording that lasted no time, which is a
        // different thing from a recording that never happened.
        if (endedAtMs == startedAtMs) return "$dayMonth | $startTime"
        val endTime = "%02d:%02d".format(end.hour, end.minute)
        return "$dayMonth | $startTime - $endTime"
    }

    /**
     * How long the file was open, seconds.
     *
     * Zero when the stamps disagree — a copied or restored file can carry a
     * last-modified older than its own name, and a negative duration on screen is
     * worse than an obviously missing one.
     */
    public val durationSeconds: Long get() {
        val diffMs = endedAtMs - startedAtMs
        // A copied or restored file can carry a last-modified older than its own name.
        // Negative duration on screen is worse than obviously-missing, so clamp to zero.
        return if (diffMs < 0L) 0L else diffMs / 1_000L
    }

    /**
     * A capture that produced no bytes at all.
     *
     * Six of these exist on the Note 10 from the `SecurityException` crash of
     * 2026-10-28. They are listed rather than hidden, because an empty session is
     * evidence of a bug and hiding it is how the bug survived eight attempts.
     *
     * True as well for a row that is only an attempt ([attempt] with no log behind it),
     * which is what gates it out of SEND, MAP and the debrief: there is nothing to open.
     */
    public val isEmpty: Boolean get() = sizeBytes == 0L

    /** True when this row is a marker with no log file of its own behind it. */
    public val isAttemptOnly: Boolean get() = CaptureAttempts.isAttempt(fileName)
}
