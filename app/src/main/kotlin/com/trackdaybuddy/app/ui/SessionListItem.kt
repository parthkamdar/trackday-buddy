package com.trackdaybuddy.app.ui

import com.trackdaybuddy.core.session.SessionEntry
import java.time.Instant
import java.time.ZoneId
import java.time.format.TextStyle
import java.util.Locale

/**
 * One row of the Sessions list, as the screen draws it.
 *
 * A row used to be a filename and a size in megabytes. A rider scanning for last
 * Saturday's ride wants where, when, how many laps and the best one; size and filename
 * are for the detail and the share sheet. This is that decision, in one place, so it can
 * be tested without a screen.
 */
internal data class SessionListItem(
    val fileName: String,
    val kind: Kind,
    /** Where: the track's name, or a plain word when none is near. */
    val title: String,
    /** When: "Sat 5 Dec · 10:42". */
    val whenText: String,
    /** How long the ride was, "20 min", or null when unknown. */
    val durationText: String?,
    /** "5 laps", "No laps timed", or null while the summary is still being worked out. */
    val lapsText: String?,
    /** The best clean lap, formatted, or null. The one figure on this row that is accented. */
    val bestLap: String?,
    /** Why a ride that was started left nothing, when [kind] says it did. */
    val problemText: String?,
    /** Time of day: "10:42", shown inside a day group whose header already carries the date. */
    val timeText: String = whenText.substringAfter(" · ", whenText),
) {
    enum class Kind {
        /** A recording with data. */
        RIDE,

        /** A file that holds nothing. */
        EMPTY,

        /** A START with no recording behind it: the attempt marker alone. */
        ATTEMPT,
    }

    companion object {

        const val UNNAMED_RIDE: String = "Ride"
        const val NOTHING_RECORDED: String = "Nothing recorded"

        fun of(
            entry: SessionEntry,
            summary: SessionSummary?,
            zone: ZoneId,
            attemptReason: String?,
        ): SessionListItem {
            val whenText = whenText(entry.startedAtMs, zone)
            val timeText = timeText(entry.startedAtMs, zone)
            if (entry.attempt != null || entry.isAttemptOnly) {
                return SessionListItem(
                    fileName = entry.fileName,
                    kind = Kind.ATTEMPT,
                    title = NOTHING_RECORDED,
                    whenText = whenText,
                    durationText = null,
                    lapsText = null,
                    bestLap = null,
                    problemText = attemptReason,
                    timeText = timeText,
                )
            }
            if (entry.isEmpty) {
                return SessionListItem(
                    fileName = entry.fileName,
                    kind = Kind.EMPTY,
                    title = NOTHING_RECORDED,
                    whenText = whenText,
                    durationText = null,
                    lapsText = null,
                    bestLap = null,
                    problemText = null,
                    timeText = timeText,
                )
            }
            val seconds = summary?.rideSeconds?.takeIf { it > 0.0 } ?: entry.durationSeconds.toDouble()
            return SessionListItem(
                fileName = entry.fileName,
                kind = Kind.RIDE,
                title = summary?.place ?: UNNAMED_RIDE,
                whenText = whenText,
                durationText = minutes(seconds),
                lapsText = summary?.let {
                    when (it.lapCount) {
                        0 -> "No laps timed"
                        1 -> "1 lap"
                        else -> "${it.lapCount} laps"
                    }
                },
                bestLap = summary?.bestLapSeconds?.let { RiderUnits.lapClock(it) },
                problemText = null,
                timeText = timeText,
            )
        }

        internal fun dateText(startedAtMs: Long, zone: ZoneId): String {
            val start = Instant.ofEpochMilli(startedAtMs).atZone(zone)
            val day = start.dayOfWeek.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            val month = start.month.getDisplayName(TextStyle.SHORT, Locale.ENGLISH)
            return "%s %d %s".format(Locale.ROOT, day, start.dayOfMonth, month)
        }

        internal fun timeText(startedAtMs: Long, zone: ZoneId): String {
            val start = Instant.ofEpochMilli(startedAtMs).atZone(zone)
            return "%02d:%02d".format(Locale.ROOT, start.hour, start.minute)
        }

        internal fun whenText(startedAtMs: Long, zone: ZoneId): String =
            "${dateText(startedAtMs, zone)} · ${timeText(startedAtMs, zone)}"

        internal fun minutes(seconds: Double): String? {
            if (!seconds.isFinite() || seconds < 1.0) return null
            val m = Math.round(seconds / 60.0).toInt()
            return if (m < 1) "<1 min" else "$m min"
        }
    }
}
