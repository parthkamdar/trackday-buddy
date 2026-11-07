package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.format.LogRecord
import kotlin.math.floor

/**
 * An instant on the GPS timescale: a week number and a time of week.
 *
 * The ephemeris is parameterised in GPS time and nothing else — `toe`, `toc` and the
 * mean anomaly reference are all seconds of a GPS week — so this is the clock the orbit
 * model speaks. It is **not** UTC and must never be corrected towards it: GPS time has
 * no leap seconds, and subtracting one here would displace every satellite by 3.87 km.
 *
 * [weekNumber] is the full, unrolled week count since 1980-01-06, not the 10-bit
 * number the broadcast carries. A subframe says "week 395"; which 1024-week era that
 * belongs to is not in the message, and resolving it is [GpsLnavDecoder]'s job rather
 * than this type's.
 */
public data class GpsTime(
    val weekNumber: Int,
    val towSeconds: Double,
) {
    init {
        require(weekNumber >= 0) { "GPS week must not be negative, was $weekNumber" }
        require(towSeconds.isFinite()) { "time of week must be finite, was $towSeconds" }
    }

    /**
     * Seconds from [reference] to this instant, with the week boundary taken out.
     *
     * Every use of a broadcast ephemeris needs `t - toe`, and `toe` is a time of week,
     * so a satellite whose ephemeris was uploaded at 23:50 on Saturday is still being
     * used at 00:10 on Sunday with a raw difference of -604 000 s. IS-GPS-200 §20.3.3.3.3.1
     * states the correction: fold the difference into the half-week either side of zero.
     * Without it the orbit is evaluated a week away and the satellite comes out on the
     * far side of the earth.
     */
    public fun secondsSince(reference: GpsTime): Double {
        val weeks = (weekNumber - reference.weekNumber).toLong()
        val raw = towSeconds - reference.towSeconds + weeks * SECONDS_PER_WEEK
        return foldToHalfWeek(raw)
    }

    /** This instant moved by [deltaSeconds], rolling the week over if it has to. */
    public fun plusSeconds(deltaSeconds: Double): GpsTime {
        val shifted = towSeconds + deltaSeconds
        val weeksMoved = floor(shifted / SECONDS_PER_WEEK).toInt()
        return GpsTime(weekNumber + weeksMoved, shifted - weeksMoved * SECONDS_PER_WEEK)
    }

    public companion object {
        public const val SECONDS_PER_WEEK: Double = 604_800.0

        private const val NANOS_PER_SECOND = 1_000_000_000.0
        private const val NANOS_PER_WEEK = 604_800L * 1_000_000_000L

        /** IS-GPS-200 §20.3.3.3.3.1: `t - toe` is only meaningful inside a half week. */
        public fun foldToHalfWeek(seconds: Double): Double = when {
            seconds > SECONDS_PER_WEEK / 2.0 -> seconds - SECONDS_PER_WEEK
            seconds < -SECONDS_PER_WEEK / 2.0 -> seconds + SECONDS_PER_WEEK
            else -> seconds
        }

        /**
         * Absolute GPS time at a measurement epoch, or null if the clock cannot give it.
         *
         * `GPS time = timeNanos - (fullBiasNanos + biasNanos)` is the platform's own
         * definition of its raw clock, and the *full* bias is what makes it absolute —
         * it carries the whole offset back to 1980, so the week number comes out of it
         * rather than having to be guessed from the broadcast's 10 bits. That is why
         * `inspect` reports "receiver clock yes" as a precondition for this path at all.
         *
         * Returns null when [LogRecord.GnssClock.HAS_FULL_BIAS] is clear. A receiver
         * that has not resolved its own full bias cannot place the ephemeris in time,
         * and defaulting the missing term to zero would put the epoch in 1980.
         * [LogRecord.GnssClock.HAS_BIAS] being clear is survivable — the sub-nanosecond
         * term is dropped and the epoch is then good to a nanosecond, which moves a
         * satellite by 4 µm.
         */
        public fun fromClock(clock: LogRecord.GnssClock): GpsTime? {
            if (!clock.has(LogRecord.GnssClock.HAS_FULL_BIAS)) return null
            val bias = if (clock.has(LogRecord.GnssClock.HAS_BIAS)) clock.biasNanos else 0.0
            if (!bias.isFinite()) return null

            val wholeNanos = clock.timeNanos - clock.fullBiasNanos
            if (wholeNanos < 0L) return null

            // The week is taken from the integer nanoseconds before anything becomes a
            // Double: 1.5e18 ns does not fit in a Double's mantissa, and rounding it
            // first would quantise the epoch to tens of nanoseconds for no reason.
            val week = wholeNanos / NANOS_PER_WEEK
            val towNanos = wholeNanos - week * NANOS_PER_WEEK
            val tow = towNanos / NANOS_PER_SECOND - bias / NANOS_PER_SECOND
            if (week > Int.MAX_VALUE) return null
            return GpsTime(week.toInt(), tow).normalized()
        }
    }

    /** Folds a time of week that [fromClock]'s bias subtraction pushed outside the week. */
    private fun normalized(): GpsTime = when {
        towSeconds < 0.0 -> GpsTime(weekNumber - 1, towSeconds + SECONDS_PER_WEEK)
        towSeconds >= SECONDS_PER_WEEK -> GpsTime(weekNumber + 1, towSeconds - SECONDS_PER_WEEK)
        else -> this
    }
}
