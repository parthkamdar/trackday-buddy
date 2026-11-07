package com.trackdaybuddy.core.gnss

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
 * parity and a field that appears to span them is a transcription error in the caller's
 * offsets, not a field. The split parameters — `M0`, `e`, `sqrtA`, `OMEGA0`, `i0`,
 * `omega` — are genuinely sent in two pieces either side of a parity group, and
 * [splitBits] joins those two pieces explicitly. A mistyped offset therefore throws
 * here instead of returning a number wrong by a factor of two.
 *
 * ## Data-bit inversion, decided rather than assumed
 *
 * IS-GPS-200 §20.3.5 sends a word's 24 data bits inverted when bit 30 of the preceding
 * word is a one. Whether the Android platform undoes that before `getData()` is **not
 * stated in its documentation**, and the two readings differ on about half the words of
 * a subframe — which decodes to an orbit that is wrong by hundreds of metres without
 * looking wrong at all. The preamble and the subframe ID cannot settle it: subframe 2's
 * ID inverts to 5 and subframe 3's to 4, both inside the valid range, so for exactly
 * the two subframes this project needs, both readings frame.
 *
 * What settles it is the parity, because the inversion is inside the parity equations
 * (see [GpsSubframeParity]). Parity holding on the bytes as handed over means those
 * bytes are raw, and the standard's de-inversion is the right reading.
 *
 * So [parse] applies the standard de-inversion, and reports in [parityValid] whether
 * the parity agreed. Two things follow, and both matter more than they look:
 *
 * - **[parityValid] true** is a positive confirmation that the payload is raw and this
 *   decode is reading it as the standard says. Fifty-four bits of Hamming check; a
 *   wrong reading passes with probability 2⁻⁵⁴.
 * - **[parityValid] false** means one of three things, and the first v4 log will say
 *   which: the message is corrupt, or the platform de-inverted the data bits before
 *   handing them over, or the parity table here is wrong. It is not used to reject the
 *   message, because rejecting on an unvalidated table would discard an entire session
 *   silently. [GpsEphemerisStore.Counts] carries the tally instead, and a session where
 *   parity never once holds is the signal to look here.
 *
 * Where the standard reading does not frame at all but the bytes as given do, the bytes
 * as given are used: that is the one case where the "platform already de-inverted"
 * reading is unambiguous.
 *
 */
public class GpsSubframe private constructor(
    /** Ten words, each the true 30 bits with any data-bit inversion already undone. */
    private val words: IntArray,
    /** True when the standard's D30*-driven inversion had to be undone here. */
    public val inversionApplied: Boolean,
    /** True when the six parity bits of words 2..10 check out against the data. */
    public val parityValid: Boolean,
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

    /** The ten 30-bit words, for the parity check and for tests. */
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
         * The subframe in [data], or null if these 40 bytes are not one this can read.
         *
         * Null rather than an exception: a session holds thousands of navigation
         * messages, many from a constellation or message family this decoder does not
         * handle, so a payload that is not a GPS subframe is the normal case.
         */
        public fun parse(data: ByteArray): GpsSubframe? {
            if (data.size != PAYLOAD_BYTES) return null
            val transmitted = IntArray(10)
            for (w in 0 until 10) {
                val b0 = data[w * 4].toInt() and 0xFF
                val b1 = data[w * 4 + 1].toInt() and 0xFF
                val b2 = data[w * 4 + 2].toInt() and 0xFF
                val b3 = data[w * 4 + 3].toInt() and 0xFF
                transmitted[w] = ((b0 shl 24) or (b1 shl 16) or (b2 shl 8) or b3) and WORD_MASK
            }

            // Parity is computed over the bits **as transmitted** and the inversion
            // is inside its equations, so it answers which reading these bytes are:
            // see GpsSubframeParity. It is the same answer for both candidates, which
            // is the point — it says whether the payload is raw.
            val parityValid = GpsSubframeParity.checks(transmitted)

            // The standard reading: undo §20.3.5's inversion. Word 1 is anchored by the
            // preamble; after that a word's data bits are inverted exactly when bit 30
            // of the word before it — as transmitted — is a one.
            val deinverted = IntArray(10)
            var previousD30 = if (preambleOf(transmitted[0]) == PREAMBLE) 0 else 1
            for (w in 0 until 10) {
                deinverted[w] = if (previousD30 == 1) invertDataBits(transmitted[w]) else transmitted[w]
                previousD30 = transmitted[w] and 1
            }

            val standard = GpsSubframe(
                words = deinverted,
                inversionApplied = !deinverted.contentEquals(transmitted),
                parityValid = parityValid,
            )
            if (standard.isStructurallyValid()) return standard

            // The standard reading does not frame. The remaining possibility is that
            // the platform de-inverted the data bits before handing them over, in
            // which case the bytes as given are already true. Parity cannot hold in
            // that case, so this branch is only ever reached with parityValid false.
            val asGiven = GpsSubframe(transmitted, inversionApplied = false, parityValid = parityValid)
            return if (asGiven.isStructurallyValid()) asGiven else null
        }

        private const val WORD_MASK = (1 shl 30) - 1

        /** Flips the 24 data bits and leaves the 6 parity bits alone. */
        private fun invertDataBits(word: Int): Int = word xor (0xFFFFFF shl 6)

        private fun preambleOf(word: Int): Int = (word shr 22) and 0xFF

        private fun signExtend(value: Long, length: Int): Long {
            val signBit = 1L shl (length - 1)
            return if (value and signBit != 0L) value - (1L shl length) else value
        }
    }

    private fun isStructurallyValid(): Boolean =
        preambleOf(words[0]) == PREAMBLE && subframeId in 1..5

    override fun toString(): String =
        "GpsSubframe(id=$subframeId, tow=${transmissionTowSeconds}s, " +
            "inversionApplied=$inversionApplied, parityValid=$parityValid)"
}
