package com.trackdaybuddy.core.session

import java.io.File

/**
 * A recording the rider started, written the moment they press START.
 *
 * **An attempt is data.** On 2026-11-13 the owner pressed START twice, rode two
 * sessions, and found nothing afterwards: no file, no row, no error — `dumpsys`
 * later showed no capture service had ever run. The absence of a recording was
 * itself the finding and it did not survive to be read.
 *
 * So the durable record is created where the rider acts, not where capture succeeds.
 * [SessionCatalog] folds these into the session list, and the capture service takes
 * ownership of one by writing a log beside it with the same [id]; an attempt whose log
 * never appeared, or appeared empty, stays on the screen saying so.
 *
 * The file is a handful of `key=value` lines rather than JSON. It is written on the
 * main thread at the instant of a tap, read by a list screen, and must survive being
 * half-written by a process that died — three reasons to keep the parser something that
 * cannot itself fail.
 *
 * @property id the same stamp the session log is named for, [SessionCatalog.NAME_PATTERN].
 * @property startedAtMs when START was pressed, wall clock. Stored rather than parsed
 *   back out of [id] so a timezone cannot move a row a day.
 * @property stage how far the attempt got. See [AttemptStage].
 * @property failure why it produced nothing, or null when nothing has said why.
 * @property detail the technical half of [failure] — an exception, a provider name.
 *   Never shown as the whole explanation; it goes after the rider's words.
 */
public data class CaptureAttempt(
    val id: String,
    val startedAtMs: Long,
    val stage: AttemptStage,
    val failure: AttemptFailure? = null,
    val detail: String = "",
)

/**
 * How far a recording got before it stopped being one.
 *
 * The distinction that matters to a rider is between a recording that never began and
 * one that began and then died: the first is a phone that refused, the second is a ride
 * that was being written and then was not.
 */
public enum class AttemptStage {
    /** START was pressed. Nothing has confirmed that capture came up. */
    REQUESTED,

    /** The capture service opened the log and is writing to it. */
    CAPTURING,

    /** It ended without usable data, and [CaptureAttempt.failure] says what we know. */
    FAILED,
    ;

    public companion object {
        /** Unknown names decode to [REQUESTED] — a marker we cannot read is still an attempt. */
        public fun parse(text: String): AttemptStage =
            entries.firstOrNull { it.name == text } ?: REQUESTED
    }
}

/**
 * Why an attempt recorded nothing, in categories a screen can put words to.
 *
 * An enum rather than a string because the rider's sentence belongs in the app's
 * string resources, and because a free-text reason cannot be tested for.
 */
public enum class AttemptFailure {
    /** The capability probe has not run, so there is no device profile to record against. */
    NO_DEVICE_PROFILE,

    /** Location permission was missing or withdrawn. */
    LOCATION_PERMISSION,

    /** Location is switched off on the phone. */
    LOCATION_OFF,

    /** The phone would not give us the accelerometer or the gyroscope. */
    SENSORS_UNAVAILABLE,

    /** Android refused to start, or restarted, the foreground service. */
    SERVICE_NOT_STARTED,

    /** The service was asked to record with no instructions — an OEM kill and restart. */
    SERVICE_RESTARTED,

    /** The log could not be written: storage, a frame limit, a dead writer thread. */
    WRITER_FAILED,

    /** Setup was not complete at the moment of the tap. */
    NOT_READY,
    ;

    public companion object {
        /** Unknown names decode to null, which reads as "no one said why". */
        public fun parse(text: String): AttemptFailure? = entries.firstOrNull { it.name == text }
    }
}

/**
 * Reads and writes attempt markers in the sessions directory.
 *
 * Every write is a whole file written to a temporary name and renamed over the target,
 * so a reader never sees half a marker and a process killed mid-write leaves the
 * previous one intact.
 */
public object CaptureAttempts {

    public const val EXTENSION: String = ".tdbattempt"

    public fun fileName(id: String): String = id + EXTENSION

    public fun isAttempt(name: String): Boolean = name.endsWith(EXTENSION)

    /** The id a marker file is named for, or null if the name is not a marker. */
    public fun idOf(name: String): String? =
        if (isAttempt(name)) name.substring(0, name.length - EXTENSION.length) else null

    /**
     * Records that a recording was asked for. Call this before anything that can fail.
     *
     * Returns the attempt it wrote, or null if the directory would not take it — in
     * which case the caller has already learned something worth telling the rider.
     */
    public fun begin(directory: File, id: String, startedAtMs: Long): CaptureAttempt? {
        val attempt = CaptureAttempt(id, startedAtMs, AttemptStage.REQUESTED)
        return if (write(directory, attempt)) attempt else null
    }

    /**
     * Moves an existing attempt on. Never creates one: a marker the rider has deleted
     * must stay deleted, and a session that has already been taken over has no marker.
     *
     * The **first** failure wins. A capture that dies takes several things with it and
     * each of them has an opinion; the earliest one is the cause and the rest are
     * consequences.
     */
    public fun update(
        directory: File,
        id: String,
        stage: AttemptStage,
        failure: AttemptFailure? = null,
        detail: String = "",
    ): CaptureAttempt? {
        val current = read(directory, id) ?: return null
        val updated = current.copy(
            stage = stage,
            failure = current.failure ?: failure,
            detail = if (current.failure != null) current.detail else detail,
        )
        return if (write(directory, updated)) updated else null
    }

    /** Removes the marker. Called when a log with real bytes has taken its place. */
    public fun discard(directory: File, id: String): Boolean =
        File(directory, fileName(id)).delete()

    public fun read(directory: File, id: String): CaptureAttempt? {
        val file = File(directory, fileName(id))
        if (!file.isFile) return null
        val text = try {
            file.readText()
        } catch (e: Exception) {
            return null
        }
        return parse(id, text)
    }

    /** Every marker in the directory, unordered. A directory that is not there is empty. */
    public fun inDirectory(directory: File): List<CaptureAttempt> {
        val files = directory.listFiles() ?: return emptyList()
        val attempts = mutableListOf<CaptureAttempt>()
        for (file in files) {
            val id = idOf(file.name) ?: continue
            val text = try {
                file.readText()
            } catch (e: Exception) {
                continue
            }
            attempts += parse(id, text)
        }
        return attempts
    }

    public fun write(directory: File, attempt: CaptureAttempt): Boolean = try {
        directory.mkdirs()
        val temp = File(directory, fileName(attempt.id) + ".part")
        temp.writeText(encode(attempt))
        val target = File(directory, fileName(attempt.id))
        // renameTo does not replace on every filesystem, so clear the way first. A
        // crash between the two leaves no marker rather than a stale one, which is the
        // lesser of the two lies.
        target.delete()
        if (temp.renameTo(target)) {
            true
        } else {
            temp.delete()
            false
        }
    } catch (e: Exception) {
        false
    }

    public fun encode(attempt: CaptureAttempt): String = buildString {
        append("id=").append(attempt.id).append('\n')
        append("startedAtMs=").append(attempt.startedAtMs).append('\n')
        append("stage=").append(attempt.stage.name).append('\n')
        attempt.failure?.let { append("failure=").append(it.name).append('\n') }
        if (attempt.detail.isNotEmpty()) {
            // One line, always: the reader is line-oriented and a stack trace would
            // otherwise become four unparseable keys.
            append("detail=").append(attempt.detail.replace('\n', ' ').replace('\r', ' ')).append('\n')
        }
    }

    /**
     * Never fails. A marker we cannot read is still an attempt that was made, and the
     * only thing worse than a row with a missing reason is no row at all.
     *
     * [id] comes from the filename, so a marker whose body was lost still carries a
     * time: the name is the stamp.
     */
    public fun parse(id: String, text: String): CaptureAttempt {
        var startedAtMs = 0L
        var stage = AttemptStage.REQUESTED
        var failure: AttemptFailure? = null
        var detail = ""
        for (line in text.split('\n')) {
            val cut = line.indexOf('=')
            if (cut <= 0) continue
            val key = line.substring(0, cut).trim()
            val value = line.substring(cut + 1).trim()
            when (key) {
                "startedAtMs" -> startedAtMs = value.toLongOrNull() ?: 0L
                "stage" -> stage = AttemptStage.parse(value)
                "failure" -> failure = AttemptFailure.parse(value)
                "detail" -> detail = value
            }
        }
        return CaptureAttempt(id, startedAtMs, stage, failure, detail)
    }
}
