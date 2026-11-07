package com.trackdaybuddy.core.gnss

/**
 * Which shape a navigation message payload arrived in.
 *
 * Both are the same subframe; they differ in what the platform did to it before handing
 * it over. [GpsSubframe.frame] determines which by parity rather than assuming, and the
 * answer is reported per message so a session can be asked rather than argued about.
 */
public enum class NavMessageConvention {
    /**
     * The air interface as IS-GPS-200 §20.3.5 transmits it: the 24 data bits are
     * complemented when the previous word's bit 30 is set, the 6 parity bits are not.
     *
     * No log this project holds arrives this way. It is supported because it is what the
     * standard specifies, and because a different chipset may well deliver it.
     */
    WIRE,

    /**
     * What the Galaxy Note 10 delivers: the **whole thirty bits** complemented when the
     * previous word's bit 30 is set.
     *
     * Complementing all thirty undoes the data-bit inversion and takes the parity bits
     * along with it, so the data bits read true exactly as given and the parity bits are
     * the transmitted ones complemented. Measured on four sessions from 2026-11-07:
     * 3 915 of 3 915 words and 435 of 435 subframes.
     */
    PRE_DEINVERTED,
}

/** What [GpsSubframe.frame] made of forty bytes. */
public sealed interface FramingResult {

    /** The subframe, in whichever convention its parity proved it to be. */
    public data class Framed(val subframe: GpsSubframe) : FramingResult

    /** Why these bytes are not a GPS subframe this decoder can read. */
    public enum class Rejection : FramingResult {
        /** Not forty bytes. Galileo I/NAV and BeiDou D2 pages are other lengths. */
        WRONG_LENGTH,

        /**
         * A word the receiver could not recover, handed over as a sentinel.
         *
         * The Note 10 writes `0x8BADC0DE` or `0xCBADC0DE` into a word it failed to
         * decode — "bad code", and the top two bits give it away, because
         * `GnssNavigationMessage.getData()` specifies those two bits as unused. 15 of
         * 450 GPS payloads across the 2026-11-07 sessions carry one. Parity would
         * reject them anyway; naming them separately keeps a corrupt word from being
         * counted as a decoder failure.
         */
        UNRECOVERABLE_WORD,

        /** No preamble in either convention, so not a GPS L1 C/A subframe at all. */
        NOT_A_SUBFRAME,

        /**
         * A GPS subframe by its preamble, and the parity did not hold in either
         * convention. One message is ordinary; all of them means the framing is wrong.
         */
        PARITY_FAILED,
    }
}

/**
 * One GPS L1 C/A subframe, framed and bit-addressable in IS-GPS-200 numbering.
 *
 * Android hands a GPS L1 C/A navigation message over as 40 bytes: ten 30-bit words,
 * each right-aligned in a big-endian 4-byte group with the top two bits unused
 * (`GnssNavigationMessage.getData()`, `TYPE_GPS_L1CA`). A 30-bit word is 24 data bits
 * followed by 6 parity bits. IS-GPS-200 numbers the subframe's bits 1..300 straight
 * across those words, parity included, and every field table in the standard is written
 * in that numbering — so that is the numbering [bits] takes, and no offset arithmetic
 * happens at the call sites.
 *
 * ## Why a field may not cross a word boundary
 *
 * [bits] refuses a run that spans two words, because bits 25..30 of every word are
 * parity and a field appearing to span them is a transcription error in the caller's
 * offsets, not a field. The split parameters — `M0`, `e`, `sqrtA`, `OMEGA0`, `i0`,
 * `omega` — are genuinely sent in two pieces either side of a parity group, and
 * [splitBits] joins those explicitly.
 *
 * ## The convention is decided by parity, and that cost a round
 *
 * Whether the platform undoes §20.3.5's data-bit inversion before `getData()` is not
 * stated in its documentation. This class first guessed — it applied the standard's
 * de-inversion — and **every real subframe failed**: 0 of 436 passed parity on the first
 * four v4 logs, and not one element set was built. The guess was wrong in a way no
 * synthetic test could catch, because the test builder and the decoder shared it.
 *
 * What the real payloads say, and it is not ambiguous:
 *
 * - The subframe ID read straight out of the given bits matches Android's own
 *   `getSubmessageId()` on **435 of 435** messages. After the standard's data-bit
 *   de-inversion it matches **0 of 435**. The data bits arrive true.
 * - Putting back a complement of the **whole thirty bits** and applying Table 20-XIV
 *   then holds on **3 915 of 3 915 words**, 435 of 435 subframes. See
 *   [NavMessageConvention.PRE_DEINVERTED].
 *
 * So [frame] tries both conventions and lets the parity choose. Parity is now a
 * **precondition** rather than a report, which it could not be while the table itself
 * was unvalidated: 54 bits of Hamming check per subframe means a reading that is wrong
 * about the convention is accepted with probability 2⁻⁵⁴. The lesson is recorded in
 * `GpsSubframeRealDataTest`, which decodes committed payloads from an actual phone —
 * a synthetic round-trip has been shown not to be enough.
 */
public class GpsSubframe private constructor(
    /** Ten words, each holding the **true** 24 data bits in its top 24. */
    private val words: IntArray,
    /** Which shape the payload arrived in. Decided by parity, never assumed. */
    public val convention: NavMessageConvention,
) {

    /** 1..5 — which of the five subframes this is. Bits 50..52. */
    public val subframeId: Int get() = bits(50, 3).toInt()

    /**
     * Seconds of the GPS week at the **start of the next** subframe.
     *
     * The handover word carries the 17 most significant bits of the 19-bit, 1.5-second
     * Z-count, so it counts in sixes, and IS-GPS-200 §20.3.3.2 defines it as the epoch
     * of the *following* subframe. [transmissionTowSeconds] is the start of this one.
     */
    public val towCount: Long get() = bits(31, 17)

    /** Seconds of week at the start of this subframe. See [towCount]. */
    public val transmissionTowSeconds: Double get() = towCount * 6.0 - 6.0

    /**
     * [length] bits starting at [startBit], IS-GPS-200 numbering, unsigned.
     *
     * @throws IllegalArgumentException if the run leaves the subframe or crosses a word
     *   boundary — see the class note on why that is a caller error and not a field.
     */
    public fun bits(startBit: Int, length: Int): Long {
        require(length in 1..24) { "field length out of range: $length" }
        require(startBit >= 1 && startBit + length - 1 <= TOTAL_BITS) {
            "field $startBit..${startBit + length - 1} leaves the subframe"
        }
        val word = (startBit - 1) / BITS_PER_WORD
        val lastWord = (startBit + length - 2) / BITS_PER_WORD
        require(word == lastWord) {
            "field $startBit..${startBit + length - 1} crosses a word boundary, so it " +
                "would take in parity bits — use splitBits for a genuinely split field"
        }
        val offsetInWord = (startBit - 1) % BITS_PER_WORD
        val shift = BITS_PER_WORD - offsetInWord - length
        val mask = (1L shl length) - 1L
        return (words[word].toLong() shr shift) and mask
    }

    /** [bits], read as two's complement over the same [length]. */
    public fun signedBits(startBit: Int, length: Int): Long =
        signExtend(bits(startBit, length), length)

    /**
     * A parameter sent as [msbLength] high bits in one word and [lsbLength] low bits in
     * another, joined. Unsigned.
     */
    public fun splitBits(
        msbStart: Int,
        msbLength: Int,
        lsbStart: Int,
        lsbLength: Int,
    ): Long = (bits(msbStart, msbLength) shl lsbLength) or bits(lsbStart, lsbLength)

    /** [splitBits], read as two's complement over the joined length. */
    public fun signedSplitBits(
        msbStart: Int,
        msbLength: Int,
        lsbStart: Int,
        lsbLength: Int,
    ): Long = signExtend(
        splitBits(msbStart, msbLength, lsbStart, lsbLength),
        msbLength + lsbLength,
    )

    /** The ten words as this subframe holds them, for tests. */
    internal fun wordsCopy(): IntArray = words.copyOf()

    public companion object {
        /** Ten 30-bit words. */
        public const val TOTAL_BITS: Int = 300
        public const val BITS_PER_WORD: Int = 30

        /** Bytes in a GPS L1 C/A `GnssNavigationMessage` payload: 10 words of 4 bytes. */
        public const val PAYLOAD_BYTES: Int = 40

        /** IS-GPS-200 §20.3.3.1: the 8-bit preamble that opens the telemetry word. */
        public const val PREAMBLE: Int = 0x8B

        /**
         * The subframe in [data], or null if these forty bytes are not one.
         *
         * A session holds thousands of navigation messages, most from a constellation or
         * message family this decoder does not handle, so "not a GPS subframe" is the
         * normal case rather than an error. [frame] gives the reason.
         */
        public fun parse(data: ByteArray): GpsSubframe? =
            (frame(data) as? FramingResult.Framed)?.subframe

        /** [parse], with the reason when it comes to nothing. */
        public fun frame(data: ByteArray): FramingResult {
            if (data.size != PAYLOAD_BYTES) return FramingResult.Rejection.WRONG_LENGTH

            val given = IntArray(10)
            for (w in 0 until 10) {
                val b0 = data[w * 4].toInt() and 0xFF
                val b1 = data[w * 4 + 1].toInt() and 0xFF
                val b2 = data[w * 4 + 2].toInt() and 0xFF
                val b3 = data[w * 4 + 3].toInt() and 0xFF
                val value = (b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3
                // The contract says the top two bits are unused. A set bit there is the
                // receiver's sentinel for a word it could not recover, not a word.
                if (value ushr 30 != 0) return FramingResult.Rejection.UNRECOVERABLE_WORD
                given[w] = value
            }

            // The platform's own shape first, because it is the one every log we hold
            // actually uses. Its data bits are already true, so the words go in as given.
            if (GpsSubframeParity.checksPreDeinverted(given)) {
                val subframe = GpsSubframe(given, NavMessageConvention.PRE_DEINVERTED)
                if (subframe.isStructurallyValid()) return FramingResult.Framed(subframe)
            }

            // The wire form, for a chipset that hands the air interface straight over.
            if (GpsSubframeParity.checksWire(given)) {
                val subframe = GpsSubframe(deinvertDataBits(given), NavMessageConvention.WIRE)
                if (subframe.isStructurallyValid()) return FramingResult.Framed(subframe)
            }

            // Neither convention's parity held. Say whether this even looked like a GPS
            // subframe, because most payloads in a multi-constellation stream do not.
            val preamble = preambleOf(given[0])
            val complementedPreamble = preambleOf(given[0] xor GpsSubframeParity.WORD_MASK)
            return if (preamble == PREAMBLE || complementedPreamble == PREAMBLE) {
                FramingResult.Rejection.PARITY_FAILED
            } else {
                FramingResult.Rejection.NOT_A_SUBFRAME
            }
        }

        /** The wire form's data-bit inversion undone, anchored on the preamble. */
        private fun deinvertDataBits(given: IntArray): IntArray {
            val out = IntArray(10)
            var previousD30 = if (preambleOf(given[0]) == PREAMBLE) 0 else 1
            for (w in 0 until 10) {
                out[w] = if (previousD30 == 1) given[w] xor (0xFFFFFF shl 6) else given[w]
                previousD30 = given[w] and 1
            }
            return out
        }

        private fun preambleOf(word: Int): Int = (word shr 22) and 0xFF

        private fun signExtend(value: Long, length: Int): Long {
            val signBit = 1L shl (length - 1)
            return if (value and signBit != 0L) value - (1L shl length) else value
        }
    }

    private fun isStructurallyValid(): Boolean =
        preambleOf(words[0]) == PREAMBLE && subframeId in 1..5

    override fun toString(): String =
        "GpsSubframe(id=$subframeId, tow=${transmissionTowSeconds}s, convention=$convention)"
}
