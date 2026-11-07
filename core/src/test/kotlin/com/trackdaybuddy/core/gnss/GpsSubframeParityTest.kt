package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The parity code, checked for the properties a Hamming code must have.
 *
 * These properties do not by themselves say the equations are IS-GPS-200 Table 20-XIV.
 * What says that is `GpsSubframeRealDataTest` and the GF(2) fit recorded in
 * [GpsSubframeParity]'s own documentation: the six equations were recovered from 3 915
 * real navigation words and came back identical to these term lists. What this file
 * adds is the structural properties — single- and double-error detection, and the
 * inversion identity the framing rests on — so that a later transcription slip is
 * caught here rather than on a trackday.
 */
class GpsSubframeParityTest {

    @Test
    fun `an encoded word checks out`() {
        val random = Random(20261106)
        repeat(500) {
            val previous = random.nextInt(1 shl 30)
            val data = random.nextInt(1 shl 24)
            val word = GpsSubframeParity.encodeWord(data, previous, (previous and 1) == 1)
            assertTrue(
                GpsSubframeParity.wordChecksWire(word, previous),
                "word encoded with its own parity must check out",
            )
        }
    }

    @Test
    fun `any single bit flipped in a word breaks the check`() {
        val previous = 0x2AAAAAAA
        val data = 0x5A5A5A
        val word = GpsSubframeParity.encodeWord(data, previous, (previous and 1) == 1)
        for (bit in 0 until 30) {
            val corrupted = word xor (1 shl bit)
            assertFalse(
                GpsSubframeParity.wordChecksWire(corrupted, previous),
                "flipping bit $bit must be detected",
            )
        }
    }

    @Test
    fun `any two bits flipped in a word break the check`() {
        val previous = 0x15555555
        val word = GpsSubframeParity.encodeWord(0x123456, previous, (previous and 1) == 1)
        var checked = 0
        for (a in 0 until 30) {
            for (b in a + 1 until 30) {
                assertFalse(
                    GpsSubframeParity.wordChecksWire(word xor (1 shl a) xor (1 shl b), previous),
                    "flipping bits $a and $b must be detected",
                )
                checked++
            }
        }
        assertEquals(435, checked)
    }

    /**
     * The property the whole inversion scheme rests on.
     *
     * Each data bit enters the equations as `d(i) = D(i) XOR D30*`. So the same content,
     * transmitted inverted after a word whose bit 30 is a one, must satisfy parity just
     * as well as the uninverted form does after a word whose bit 30 is a zero. If this
     * failed, the standard's framing would be impossible and the transcription would be
     * wrong.
     */
    @Test
    fun `inverted data after a set D30 satisfies parity just as well`() {
        val data = 0xABCDEF
        val previousZero = 0x3FFFFFFE // bit 30 clear
        val previousOne = 0x3FFFFFFF // bit 30 set
        val plain = GpsSubframeParity.encodeWord(data, previousZero, invertDataBits = false)
        val inverted = GpsSubframeParity.encodeWord(data, previousOne, invertDataBits = true)

        assertTrue(GpsSubframeParity.wordChecksWire(plain, previousZero))
        assertTrue(GpsSubframeParity.wordChecksWire(inverted, previousOne))
        assertEquals(
            data,
            (inverted shr 6).inv() and 0xFFFFFF,
            "the inverted form must carry the complement of the data bits",
        )
    }

    @Test
    fun `the check spans words two to ten and skips the first`() {
        val payload = SubframeBuilder(1).build(NavMessageConvention.WIRE)
        val words = IntArray(10) { w ->
            ((payload[w * 4].toInt() and 0xFF) shl 24) or
                ((payload[w * 4 + 1].toInt() and 0xFF) shl 16) or
                ((payload[w * 4 + 2].toInt() and 0xFF) shl 8) or
                (payload[w * 4 + 3].toInt() and 0xFF)
        }
        assertTrue(GpsSubframeParity.checksWire(words))

        // Corrupting word 1's data must not be noticed, because its parity needs the
        // previous subframe's last word, which one message does not carry.
        val firstCorrupted = words.copyOf()
        firstCorrupted[0] = firstCorrupted[0] xor (1 shl 10)
        assertTrue(GpsSubframeParity.checksWire(firstCorrupted))

        // Corrupting any later word must be.
        for (w in 1 until 10) {
            val broken = words.copyOf()
            broken[w] = broken[w] xor (1 shl 10)
            assertFalse(GpsSubframeParity.checksWire(broken), "word ${w + 1} must be checked")
        }
    }

    /**
     * The two conventions are told apart by the parity, which is what [GpsSubframe]
     * relies on to decide which shape a payload arrived in.
     */
    @Test
    fun `each convention's parity holds only for its own shape`() {
        val builder = SubframeBuilder(2, towCount = 909L).put(61, 8, 0x5C)
        fun wordsOf(payload: ByteArray) = IntArray(10) { w ->
            (((payload[w * 4].toInt() and 0xFF) shl 24) or
                ((payload[w * 4 + 1].toInt() and 0xFF) shl 16) or
                ((payload[w * 4 + 2].toInt() and 0xFF) shl 8) or
                (payload[w * 4 + 3].toInt() and 0xFF)) and GpsSubframeParity.WORD_MASK
        }
        val wire = wordsOf(builder.build(NavMessageConvention.WIRE))
        val platform = wordsOf(builder.build(NavMessageConvention.PRE_DEINVERTED))

        assertTrue(GpsSubframeParity.checksWire(wire), "the wire shape must pass the wire check")
        assertTrue(
            GpsSubframeParity.checksPreDeinverted(platform),
            "the platform shape must pass the pre-de-inverted check",
        )
        // And the two payloads really are different, or the test proves nothing.
        assertFalse(wire.contentEquals(platform), "the two conventions must differ here")
        assertFalse(
            GpsSubframeParity.checksWire(platform),
            "the wire check must reject the platform shape, or it cannot discriminate",
        )
    }
}
