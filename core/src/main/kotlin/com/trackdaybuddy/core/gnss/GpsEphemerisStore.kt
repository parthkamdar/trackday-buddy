package com.trackdaybuddy.core.gnss

import com.trackdaybuddy.format.LogRecord
import kotlin.math.abs

/**
 * Collects broadcast subframes into complete element sets, and hands out the set that
 * was current at a given epoch.
 *
 * A GPS satellite sends subframes 1, 2 and 3 once every thirty seconds, one every six
 * seconds, so a complete set takes at least eighteen seconds of listening and arrives
 * in pieces that must be matched by issue of data rather than by arrival order. That
 * matching is the whole job here; the arithmetic is in [GpsEphemeris].
 *
 * [counts] is not decoration. On a log that turns out to produce no solved epochs, the
 * question is always *which stage dropped the data*, and the alternative to a counter
 * is re-riding.
 */
public class GpsEphemerisStore {

    /** What happened to the navigation messages offered, stage by stage. */
    public data class Counts(
        /** Nav messages handed to [offer], whatever their constellation. */
        var offered: Long = 0,
        /** Skipped because the message type is not one this decoder reads. */
        var wrongType: Long = 0,
        /** Not forty bytes, so not a GPS L1 C/A payload. */
        var wrongLength: Long = 0,
        /**
         * Carried a word the receiver could not recover.
         *
         * See [FramingResult.Rejection.UNRECOVERABLE_WORD]. About 3 % of GPS payloads on
         * the 2026-11-07 sessions. Counted apart from [parityFailed] so that the
         * receiver's own failures are not read as the decoder's.
         */
        var unrecoverableWord: Long = 0,
        /** Forty bytes with no GPS preamble in either convention. */
        var notASubframe: Long = 0,
        /**
         * Looked like a GPS subframe and the parity held in neither convention.
         *
         * **This is the counter that catches a broken decoder.** It read 436 of 436 on
         * the first v4 logs, which is how the framing defect was found; it reads 15 of
         * 450 now, and those fifteen are [unrecoverableWord] cases counted here before
         * the sentinel check existed. A handful is ordinary. All of them means the
         * framing is wrong, and [GpsSubframe] says how to tell.
         */
        var parityFailed: Long = 0,
        /** Framed subframes by the convention their parity proved them to be. */
        val byConvention: MutableMap<NavMessageConvention, Long> = LinkedHashMap(),
        /** Framed subframes by id 1..5, index 0 unused. */
        val bySubframeId: LongArray = LongArray(6),
        /** Complete, self-consistent element sets produced. */
        var setsCompleted: Long = 0,
        /** Three halves were present and their IODE/IODC did not agree. */
        var setsInconsistent: Long = 0,
    )

    public val counts: Counts = Counts()

    private class Partial {
        var clock: GpsLnavDecoder.ClockParameters? = null
        var orbitA: GpsLnavDecoder.OrbitParametersA? = null
        var orbitB: GpsLnavDecoder.OrbitParametersB? = null
        var orbitATowSeconds: Double = 0.0
    }

    private val partials = LinkedHashMap<Int, Partial>()

    /** svid -> every complete set seen, keyed by (week, toe) so a re-upload is distinct. */
    private val complete = LinkedHashMap<Int, MutableList<GpsEphemeris>>()

    /**
     * Takes one navigation message in.
     *
     * @param receiverTime the receiver's own GPS time when the message was logged, used
     *   only to resolve the broadcast's 10-bit week number into a full one.
     * @return the element set this message completed, or null — which is the normal
     *   result, since two messages in three complete nothing.
     */
    public fun offer(
        record: LogRecord.GnssNavigationMessage,
        receiverTime: GpsTime,
    ): GpsEphemeris? {
        counts.offered++
        if (!GpsLnavDecoder.handlesType(record.type)) {
            counts.wrongType++
            return null
        }
        val subframe = when (val framing = GpsSubframe.frame(record.data)) {
            is FramingResult.Framed -> framing.subframe
            FramingResult.Rejection.WRONG_LENGTH -> {
                counts.wrongLength++
                return null
            }
            FramingResult.Rejection.UNRECOVERABLE_WORD -> {
                counts.unrecoverableWord++
                return null
            }
            FramingResult.Rejection.NOT_A_SUBFRAME -> {
                counts.notASubframe++
                return null
            }
            FramingResult.Rejection.PARITY_FAILED -> {
                counts.parityFailed++
                return null
            }
        }
        counts.byConvention[subframe.convention] =
            (counts.byConvention[subframe.convention] ?: 0L) + 1L
        counts.bySubframeId[subframe.subframeId]++

        val partial = partials.getOrPut(record.svid) { Partial() }
        when (subframe.subframeId) {
            1 -> partial.clock = GpsLnavDecoder.decodeSubframe1(subframe, receiverTime.weekNumber)
            2 -> {
                partial.orbitA = GpsLnavDecoder.decodeSubframe2(subframe)
                partial.orbitATowSeconds = subframe.transmissionTowSeconds
            }
            3 -> partial.orbitB = GpsLnavDecoder.decodeSubframe3(subframe)
            else -> return null // 4 and 5 carry almanac and ionosphere, not this orbit.
        }

        val clock = partial.clock ?: return null
        val orbitA = partial.orbitA ?: return null
        val orbitB = partial.orbitB ?: return null

        val ephemeris = GpsLnavDecoder.assemble(
            svid = record.svid,
            clock = clock,
            orbitA = orbitA,
            orbitB = orbitB,
            transmissionTowSeconds = partial.orbitATowSeconds,
        )
        if (ephemeris == null) {
            counts.setsInconsistent++
            return null
        }
        return if (put(ephemeris)) {
            counts.setsCompleted++
            ephemeris
        } else {
            null
        }
    }

    /**
     * Stores an element set that did not come from a subframe.
     *
     * The one caller is the replay harness reading a RINEX navigation file, which is a
     * diagnostic path: it proves the orbit model and the velocity solve on a real day's
     * orbits without proving anything at all about the on-device decode. Keeping it to
     * this one entry point is what keeps the two apart.
     *
     * @return false when an identical set was already held, so a caller can tell a new
     *   upload from a repeat.
     */
    public fun put(ephemeris: GpsEphemeris): Boolean {
        val held = complete.getOrPut(ephemeris.svid) { mutableListOf() }
        val existing = held.firstOrNull {
            it.weekNumber == ephemeris.weekNumber &&
                it.toeSeconds == ephemeris.toeSeconds &&
                it.iode == ephemeris.iode
        }
        if (existing != null) return false
        held += ephemeris
        return true
    }

    /**
     * The element set to use for [svid] at [time], or null if none is fit to use.
     *
     * "Fit to use" is two things. The set must be *healthy* — a satellite the control
     * segment has flagged is excluded, because a flagged satellite's orbit can be wrong
     * by kilometres and it is the one case where the broadcast tells you in advance.
     * And the set must be *current*: the broadcast parameters are a four-hour
     * least-squares fit, so beyond [GpsEphemeris.MAX_AGE_SECONDS] either side of `toe`
     * they are extrapolation. Of the sets that qualify, the youngest wins.
     */
    public fun bestFor(svid: Int, time: GpsTime): GpsEphemeris? =
        complete[svid]
            ?.filter { it.healthBits == 0 && abs(it.ageSeconds(time)) <= GpsEphemeris.MAX_AGE_SECONDS }
            ?.minByOrNull { abs(it.ageSeconds(time)) }

    /** Every complete set held, for reporting. */
    public fun all(): List<GpsEphemeris> = complete.values.flatten()

    /** Satellites for which at least one complete set is held. */
    public fun satellites(): Set<Int> = complete.keys.toSet()
}
