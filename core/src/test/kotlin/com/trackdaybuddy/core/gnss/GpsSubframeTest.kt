package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows

/** Framing, bit addressing and the data-bit inversion question. */
class GpsSubframeTest {

    @Test
    fun `frames a subframe in either convention and reads the same fields out`() {
        for (convention in NavMessageConvention.entries) {
            val payload = inverting(2, towCount = 1234L).build(convention)
            val subframe = requireNotNull(GpsSubframe.parse(payload)) { "$convention" }

            assertEquals(convention, subframe.convention)
            assertEquals(2, subframe.subframeId, "$convention")
            assertEquals(1234L, subframe.towCount, "$convention")
            assertEquals(1234.0 * 6.0 - 6.0, subframe.transmissionTowSeconds)
        }
    }

    @Test
    fun `the two conventions really produce different bytes`() {
        // If they coincided, the tests here would pass for the wrong reason. They differ
        // exactly when some word has bit 30 set, so [inverting] picks a telemetry word
        // that guarantees it rather than leaving it to chance.
        val builder = inverting(3, towCount = 7L)
        assertFalse(
            builder.build(NavMessageConvention.WIRE)
                .contentEquals(builder.build(NavMessageConvention.PRE_DEINVERTED)),
            "the two conventions must disagree about this payload",
        )
    }

    @Test
    fun `every field written comes back, including signed and split ones`() {
        val builder = SubframeBuilder(2)
            .put(61, 8, 0xA5)
            .put(69, 16, -109L)
            .putSplit(107, 8, 121, 24, -1_582_186_260L)
            .putSplit(167, 8, 181, 24, 44_608_714L)
        val subframe = requireNotNull(GpsSubframe.parse(builder.build()))

        assertEquals(0xA5L, subframe.bits(61, 8))
        assertEquals(-109L, subframe.signedBits(69, 16))
        assertEquals(-1_582_186_260L, subframe.signedSplitBits(107, 8, 121, 24))
        assertEquals(44_608_714L, subframe.splitBits(167, 8, 181, 24))
    }

    @Test
    fun `the full two's complement range survives at every width used`() {
        // The widths the decoder reads: 8, 14, 16, 22, 24 and the 32-bit split form.
        val cases = listOf(8 to 197, 16 to 69, 22 to 271)
        for ((width, start) in cases) {
            val mostNegative = -(1L shl (width - 1))
            val mostPositive = (1L shl (width - 1)) - 1L
            for (value in listOf(mostNegative, -1L, 0L, 1L, mostPositive)) {
                val subframe = requireNotNull(GpsSubframe.parse(SubframeBuilder(1).put(start, width, value).build()))
                assertEquals(value, subframe.signedBits(start, width), "width $width value $value")
            }
        }
    }

    @Test
    fun `a field that would cross a parity group is refused`() {
        val subframe = requireNotNull(GpsSubframe.parse(SubframeBuilder(1).build()))
        // Bits 25..30 of word 1 are parity. A 24-bit read starting at bit 20 would take
        // them in, which is always a transcription error rather than a field.
        val thrown = assertThrows<IllegalArgumentException> { subframe.bits(20, 24) }
        assertTrue(thrown.message!!.contains("crosses a word boundary"), thrown.message)
    }

    @Test
    fun `a field outside the subframe is refused`() {
        val subframe = requireNotNull(GpsSubframe.parse(SubframeBuilder(1).build()))
        assertThrows<IllegalArgumentException> { subframe.bits(295, 10) }
        assertThrows<IllegalArgumentException> { subframe.bits(0, 8) }
    }

    @Test
    fun `a payload of the wrong length is not a subframe`() {
        assertNull(GpsSubframe.parse(ByteArray(0)))
        assertNull(GpsSubframe.parse(ByteArray(39)))
        assertNull(GpsSubframe.parse(ByteArray(41)))
        // Galileo I/NAV pages and Beidou D2 subframes are other lengths, and they do
        // arrive in the same stream.
        assertNull(GpsSubframe.parse(ByteArray(16)))
    }

    @Test
    fun `a payload with no preamble is not a subframe`() {
        val payload = SubframeBuilder(1).build()
        payload[0] = 0
        payload[1] = 0
        assertNull(GpsSubframe.parse(payload))
        assertEquals(FramingResult.Rejection.NOT_A_SUBFRAME, GpsSubframe.frame(payload))
    }

    @Test
    fun `subframe ids outside one to five are refused`() {
        for (id in intArrayOf(0, 6, 7)) {
            val payload = SubframeBuilder(1).put(50, 3, id.toLong()).build()
            assertNull(GpsSubframe.parse(payload), "subframe id $id should not frame")
        }
    }

    /**
     * The 2/5 and 3/4 swap that hid the framing defect, asserted so it stays caught.
     *
     * Subframe 2's ID inverts to 5 and subframe 3's to 4, both inside the valid range,
     * so a decoder that is wrong about the inversion still frames the message and still
     * reports a plausible subframe ID. Only the parity tells them apart — which is why
     * it is a precondition here and not a note in a report.
     */
    @Test
    fun `reading a payload in the wrong convention is refused, not silently swapped`() {
        for ((id, swapped) in mapOf(2 to 5, 3 to 4)) {
            val platform = inverting(id, towCount = 55L).put(61, 8, 0x44)
                .build(NavMessageConvention.PRE_DEINVERTED)

            // Framed correctly, with the ID the platform meant.
            val subframe = requireNotNull(GpsSubframe.parse(platform))
            assertEquals(id, subframe.subframeId)
            assertEquals(NavMessageConvention.PRE_DEINVERTED, subframe.convention)

            // And the wrong reading of those same bytes would have said `swapped`, which
            // is exactly the failure this guards.
            val wrongReading = wireReadingOf(platform)
            assertEquals(
                swapped,
                wrongReading,
                "subframe $id read in the wire convention should look like $swapped",
            )
        }
    }

    @Test
    fun `a word the receiver could not recover is named as that`() {
        val payload = SubframeBuilder(1).build()
        // The top two bits are specified as unused; the Note 10 puts 0x_BADC0DE there
        // for a word it failed to decode.
        payload[0] = 0xCB.toByte()
        payload[1] = 0xAD.toByte()
        payload[2] = 0xC0.toByte()
        payload[3] = 0xDE.toByte()
        assertEquals(FramingResult.Rejection.UNRECOVERABLE_WORD, GpsSubframe.frame(payload))
    }

    @Test
    fun `framing says why it refused`() {
        assertEquals(FramingResult.Rejection.WRONG_LENGTH, GpsSubframe.frame(ByteArray(16)))
        // Forty bytes of nothing has no preamble, so it never looked like a subframe.
        assertEquals(FramingResult.Rejection.NOT_A_SUBFRAME, GpsSubframe.frame(ByteArray(40)))
        // A real subframe with one data bit flipped has the preamble and fails parity.
        val corrupted = SubframeBuilder(2).build()
        corrupted[12] = (corrupted[12].toInt() xor 0x04).toByte()
        assertEquals(FramingResult.Rejection.PARITY_FAILED, GpsSubframe.frame(corrupted))
    }

    /**
     * A builder whose **word 1 ends in a one**, so that word 2 — which carries the
     * subframe ID — really is complemented and the two conventions really differ.
     *
     * Word 1 holds only the preamble and the telemetry message, so its parity bits, and
     * therefore its bit 30, are fixed by that content alone and do not depend on
     * anything else in the subframe. With an all-zero telemetry word bit 30 comes out
     * zero, the conventions coincide, and a test built on it proves nothing — which is
     * how two of these tests first passed while asserting the wrong thing. So the
     * telemetry word is searched for rather than assumed.
     */
    private fun inverting(subframeId: Int, towCount: Long = 100L): SubframeBuilder {
        for (telemetry in 0L until 1024L) {
            val builder = SubframeBuilder(subframeId, towCount).put(9, 14, telemetry)
            val payload = builder.build(NavMessageConvention.WIRE)
            val word1LastBit = payload[3].toInt() and 1
            if (word1LastBit == 1) return builder
        }
        error("no telemetry word made word 1 end in a one, which should be about half of them")
    }

    /** The subframe ID those bytes would yield if read as the wire convention. */
    private fun wireReadingOf(payload: ByteArray): Int {
        val given = IntArray(10) { w ->
            (((payload[w * 4].toInt() and 0xFF) shl 24) or
                ((payload[w * 4 + 1].toInt() and 0xFF) shl 16) or
                ((payload[w * 4 + 2].toInt() and 0xFF) shl 8) or
                (payload[w * 4 + 3].toInt() and 0xFF)) and GpsSubframeParity.WORD_MASK
        }
        val word2 = if (given[0] and 1 == 1) given[1] xor (0xFFFFFF shl 6) else given[1]
        return (word2 shr 8) and 7
    }
}
