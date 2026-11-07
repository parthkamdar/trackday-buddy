package com.trackdaybuddy.core.gnss

/**
 * Builds a GPS L1 C/A subframe payload, for tests.
 *
 * Fields go in by IS-GPS-200 subframe-bit number, exactly as [GpsLnavDecoder] takes them
 * out, so a round trip through this builder proves the two sides agree. It does **not**
 * prove either side agrees with IS-GPS-200 — both are this repository's own reading of
 * the same table. What it does prove is that nothing is lost between them: sign
 * extension, split fields and the 2's-complement boundaries all have to survive.
 *
 * The parity bits are real, from [GpsSubframeParity], and the data bits are transmitted
 * inverted wherever the standard requires it — so a payload from here is what a receiver
 * handing over raw bits would hand over, and [GpsSubframe.parse] has to resolve the
 * inversion rather than being handed the answer.
 */
internal class SubframeBuilder(subframeId: Int, towCount: Long = 100L) {

    /** 24 true data bits per word, right-aligned. */
    private val data = IntArray(10)

    init {
        put(1, 8, GpsSubframe.PREAMBLE.toLong())
        put(31, 17, towCount)
        put(50, 3, subframeId.toLong())
    }

    /** Writes [length] bits of [value] starting at IS-GPS-200 bit [startBit]. */
    fun put(startBit: Int, length: Int, value: Long): SubframeBuilder {
        for (i in 0 until length) {
            val bitNumber = startBit + i
            val word = (bitNumber - 1) / GpsSubframe.BITS_PER_WORD
            val position = (bitNumber - 1) % GpsSubframe.BITS_PER_WORD
            require(position < 24) {
                "bit $bitNumber is a parity bit of word ${word + 1}, not a data bit"
            }
            val value1 = ((value shr (length - 1 - i)) and 1L).toInt()
            val mask = 1 shl (23 - position)
            data[word] = if (value1 == 1) data[word] or mask else data[word] and mask.inv()
        }
        return this
    }

    /** The two-piece form: high bits in one word, low bits in another. */
    fun putSplit(
        msbStart: Int,
        msbLength: Int,
        lsbStart: Int,
        lsbLength: Int,
        value: Long,
    ): SubframeBuilder {
        val total = msbLength + lsbLength
        val unsigned = value and ((1L shl total) - 1L)
        put(msbStart, msbLength, unsigned shr lsbLength)
        put(lsbStart, lsbLength, unsigned and ((1L shl lsbLength) - 1L))
        return this
    }

    /**
     * The 40-byte payload: ten 30-bit words, each right-aligned in a big-endian 4-byte
     * group, as `GnssNavigationMessage.getData()` delivers them.
     *
     * **A payload from here cannot establish which convention a real platform uses.**
     * That is the whole lesson of the framing defect: this builder and [GpsSubframe]
     * once shared a wrong assumption about it, so every synthetic test passed while no
     * real subframe decoded. What settles the convention is
     * `GpsSubframeRealDataTest`, which reads bytes off an actual phone. This builder's
     * job is narrower and still worth doing — proving the field offsets, the sign
     * extension and the split fields survive a round trip, in **both** conventions.
     *
     * @param convention which shape to emit. [NavMessageConvention.WIRE] is the air
     *   interface as IS-GPS-200 transmits it; [NavMessageConvention.PRE_DEINVERTED] is
     *   what the Galaxy Note 10 delivers, with the whole thirty bits complemented where
     *   the standard would have inverted only the data.
     */
    fun build(
        convention: NavMessageConvention = NavMessageConvention.PRE_DEINVERTED,
    ): ByteArray {
        val words = IntArray(10)
        var previous = 0
        for (w in 0 until 10) {
            val inverted = (previous and 1) == 1
            // Parity is always computed over the form the air interface carries, which
            // is the inverted one when the previous word's bit 30 is set.
            val wire = GpsSubframeParity.encodeWord(data[w], previous, inverted)
            words[w] = when {
                convention == NavMessageConvention.WIRE || !inverted -> wire
                // The platform's shape: complement all thirty bits, which puts the data
                // bits back to true and takes the parity along with them.
                else -> wire xor GpsSubframeParity.WORD_MASK
            }
            // The chain runs on the word as the reader will see it, which is what the
            // decoder uses to decide whether a complement was applied.
            previous = words[w]
        }
        val out = ByteArray(GpsSubframe.PAYLOAD_BYTES)
        for (w in 0 until 10) {
            out[w * 4] = ((words[w] shr 24) and 0xFF).toByte()
            out[w * 4 + 1] = ((words[w] shr 16) and 0xFF).toByte()
            out[w * 4 + 2] = ((words[w] shr 8) and 0xFF).toByte()
            out[w * 4 + 3] = (words[w] and 0xFF).toByte()
        }
        return out
    }

    companion object {
        /** Subframe 1 carrying [ints]' clock half. */
        fun subframe1(ints: BroadcastIntegers, towCount: Long = 100L): SubframeBuilder =
            SubframeBuilder(1, towCount)
                .put(61, 10, (ints.weekNumber % 1024).toLong())
                .put(73, 4, ints.uraIndex.toLong())
                .put(77, 6, ints.svHealth.toLong())
                .put(83, 2, (ints.iodc shr 8).toLong())
                .put(197, 8, ints.tgd)
                .put(211, 8, (ints.iodc and 0xFF).toLong())
                .put(219, 16, ints.toc)
                .put(241, 8, ints.af2)
                .put(249, 16, ints.af1)
                .put(271, 22, ints.af0)

        /** Subframe 2 carrying [ints]' first orbit half. */
        fun subframe2(ints: BroadcastIntegers, towCount: Long = 101L): SubframeBuilder =
            SubframeBuilder(2, towCount)
                .put(61, 8, ints.iode.toLong())
                .put(69, 16, ints.crs)
                .put(91, 16, ints.deltaN)
                .putSplit(107, 8, 121, 24, ints.m0)
                .put(151, 16, ints.cuc)
                .putSplit(167, 8, 181, 24, ints.e)
                .put(211, 16, ints.cus)
                .putSplit(227, 8, 241, 24, ints.sqrtA)
                .put(271, 16, ints.toe)

        /** Subframe 3 carrying [ints]' second orbit half. */
        fun subframe3(ints: BroadcastIntegers, towCount: Long = 102L): SubframeBuilder =
            SubframeBuilder(3, towCount)
                .put(61, 16, ints.cic)
                .putSplit(77, 8, 91, 24, ints.omega0)
                .put(121, 16, ints.cis)
                .putSplit(137, 8, 151, 24, ints.i0)
                .put(181, 16, ints.crc)
                .putSplit(197, 8, 211, 24, ints.omega)
                .put(241, 24, ints.omegaDot)
                .put(271, 8, ints.iode.toLong())
                .put(279, 14, ints.idot)
    }
}
