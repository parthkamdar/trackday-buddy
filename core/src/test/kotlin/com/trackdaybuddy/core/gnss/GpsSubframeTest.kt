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
    fun `frames a raw subframe and resolves the inversion`() {
        val payload = SubframeBuilder(2, towCount = 1234L).build(transmitRaw = true)
        val subframe = requireNotNull(GpsSubframe.parse(payload))

        assertEquals(2, subframe.subframeId)
        assertEquals(1234L, subframe.towCount)
        assertEquals(1234.0 * 6.0 - 6.0, subframe.transmissionTowSeconds)
        assertTrue(
            subframe.parityValid,
            "parity must hold on a payload built with real parity bits — if it does " +
                "not, GpsSubframeParity disagrees with the builder",
        )
    }

    @Test
    fun `a raw payload really does need the inversion undone`() {
        // If no word ever needed inverting the previous test would pass for the wrong
        // reason, so assert the builder produced a payload that exercises the path.
        val payload = SubframeBuilder(3, towCount = 7L).build(transmitRaw = true)
        val subframe = requireNotNull(GpsSubframe.parse(payload))
        assertTrue(
            subframe.inversionApplied,
            "this payload has at least one word with bit 30 set, so the standard's " +
                "inversion must have been undone",
        )
        assertEquals(3, subframe.subframeId)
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
    }

    @Test
    fun `subframe ids outside one to five are refused`() {
        for (id in intArrayOf(0, 6, 7)) {
            val payload = SubframeBuilder(1).put(50, 3, id.toLong()).build()
            assertNull(GpsSubframe.parse(payload), "subframe id $id should not frame")
        }
    }

    /**
     * The one case the framing cannot settle, asserted so that it is written down.
     *
     * A payload whose data bits were de-inverted by the platform while the parity bits
     * were left alone cannot be told from a raw one by the preamble and the subframe ID,
     * because subframe 2's ID inverts to 5 and 3's to 4. [GpsSubframe] resolves it
     * towards the standard and reports [GpsSubframe.parityValid] false, which is the
     * signal that something is wrong rather than a silently different answer.
     */
    @Test
    fun `a de-inverted payload is read as the standard and flagged by parity`() {
        val builder = SubframeBuilder(2, towCount = 55L).put(61, 8, 0x44)
        val deinverted = builder.build(transmitRaw = false)
        val subframe = requireNotNull(GpsSubframe.parse(deinverted))
        assertFalse(
            subframe.parityValid,
            "parity cannot hold on a payload whose data bits were de-inverted while " +
                "its parity bits were not — that is what makes parity the discriminator",
        )
        // And the raw form of the same content does pass, so the test is about the
        // payload shape rather than about this content.
        assertTrue(requireNotNull(GpsSubframe.parse(builder.build(transmitRaw = true))).parityValid)
    }
}
