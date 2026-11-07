package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.random.Random

/**
 * The parity code, checked for the properties a Hamming code must have.
 *
 * None of this establishes that the equations are IS-GPS-200 Table 20-XIV — only a real
 * subframe does that, and this repository has none. What it establishes is that they are
 * *a* single-error-detecting code with the inversion property the standard's framing
 * depends on, so a transcription slip that broke either is caught here.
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
                GpsSubframeParity.wordChecks(word, previous),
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
                GpsSubframeParity.wordChecks(corrupted, previous),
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
                    GpsSubframeParity.wordChecks(word xor (1 shl a) xor (1 shl b), previous),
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

        assertTrue(GpsSubframeParity.wordChecks(plain, previousZero))
        assertTrue(GpsSubframeParity.wordChecks(inverted, previousOne))
        assertEquals(
            data,
            (inverted shr 6).inv() and 0xFFFFFF,
            "the inverted form must carry the complement of the data bits",
        )
    }

    @Test
    fun `the check spans words two to ten and skips the first`() {
        val payload = SubframeBuilder(1).build(transmitRaw = true)
        val subframe = requireNotNull(GpsSubframe.parse(payload))
        assertTrue(subframe.parityValid)

        // Corrupting word 1's data must not be noticed, because its parity needs the
        // previous subframe's last word, which one message does not carry.
        val words = subframe.wordsCopy()
        words[0] = words[0] xor (1 shl 10)
        assertTrue(GpsSubframeParity.checks(words))

        // Corrupting any later word must be.
        for (w in 1 until 10) {
            val broken = subframe.wordsCopy()
            broken[w] = broken[w] xor (1 shl 10)
            assertFalse(GpsSubframeParity.checks(broken), "word ${w + 1} must be checked")
        }
    }
}
