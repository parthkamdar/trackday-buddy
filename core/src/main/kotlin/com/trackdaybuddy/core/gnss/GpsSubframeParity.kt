package com.trackdaybuddy.core.gnss

/**
 * The six parity bits IS-GPS-200 appends to every 30-bit navigation word.
 *
 * A (32, 26) extended Hamming code over the word's 24 data bits plus the last two bits
 * of the **previous** word, which is why a single word cannot be checked alone and why
 * word 1 of a subframe is never checkable from one message: its predecessor is the
 * previous subframe's word 10, which the platform hands over separately or not at all.
 *
 * ## The equations are measured, not just transcribed
 *
 * [expectedParity] is IS-GPS-200 Table 20-XIV. The term lists were originally
 * transcribed from the standard, and on 2026-11-08 they were **recovered independently
 * from real data**: a GF(2) linear fit over 3 915 navigation words from four Galaxy
 * Note 10 sessions, solving each parity bit as an unknown linear combination of the 24
 * data bits and the previous word's last two bits. The fit is exact — zero mismatches —
 * and its data-bit terms are character for character the lists below. So these six
 * equations are now established against a real GPS signal rather than against a reading
 * of a document.
 *
 * ## Two conventions, because the platform does not use the wire form
 *
 * The same fit settled a question the Android documentation does not answer. It returned
 * seeds differing from the standard's by exactly `D30*` in all six equations, which is
 * the algebraic signature of a word whose **whole 30 bits** — parity included — have
 * been complemented. Complementing all thirty undoes §20.3.5's data-bit inversion and
 * carries the parity bits along with it.
 *
 * So there are two shapes a payload can arrive in, and [GpsSubframe] decides which by
 * trying both:
 *
 * - [checksWire] — the air interface as IS-GPS-200 transmits it. The 24 data bits are
 *   complemented when the previous word's bit 30 is set; the parity bits are not.
 * - [checksPreDeinverted] — what the Note 10 actually delivers. The whole word is
 *   complemented when the previous word's bit 30 is set, so the **data bits read true as
 *   given** and the parity bits are the transmitted ones complemented. Reconstructing
 *   that complement and applying the standard equations holds on **3 915 of 3 915 words
 *   across 435 of 435 real subframes**.
 *
 * Measured, not assumed: reading the subframe ID straight out of the given bits agrees
 * with Android's own `getSubmessageId()` on **435 of 435** messages, and agrees on
 * **0 of 435** after applying the wire form's data-bit inversion.
 */
public object GpsSubframeParity {

    /** Bit 1 is the most significant of a 30-bit word, as the standard numbers them. */
    private fun bit(word: Int, index: Int): Int = (word shr (30 - index)) and 1

    private val D25_TERMS = intArrayOf(1, 2, 3, 5, 6, 10, 11, 12, 13, 14, 17, 18, 20, 23)
    private val D26_TERMS = intArrayOf(2, 3, 4, 6, 7, 11, 12, 13, 14, 15, 18, 19, 21, 24)
    private val D27_TERMS = intArrayOf(1, 3, 4, 5, 7, 8, 12, 13, 14, 15, 16, 19, 20, 22)
    private val D28_TERMS = intArrayOf(2, 4, 5, 6, 8, 9, 13, 14, 15, 16, 17, 20, 21, 23)
    private val D29_TERMS = intArrayOf(1, 3, 5, 6, 7, 9, 10, 14, 15, 16, 17, 18, 21, 22, 24)
    private val D30_TERMS = intArrayOf(3, 5, 6, 8, 9, 10, 11, 13, 15, 19, 22, 23, 24)

    /** Which of the previous word's last two bits seeds each parity bit. */
    private const val SEED_D29 = 29
    private const val SEED_D30 = 30

    private val TERMS = arrayOf(D25_TERMS, D26_TERMS, D27_TERMS, D28_TERMS, D29_TERMS, D30_TERMS)
    private val SEEDS = intArrayOf(SEED_D29, SEED_D30, SEED_D29, SEED_D30, SEED_D30, SEED_D29)

    /** All thirty bits of a navigation word. */
    public const val WORD_MASK: Int = (1 shl 30) - 1

    /**
     * The six parity bits [word] should carry, given [previousWord], for a word in the
     * **wire** form — data bits complemented, parity bits not.
     *
     * @return bits 25..30 packed into the low six bits, bit 25 highest.
     */
    public fun expectedParity(word: Int, previousWord: Int): Int {
        val d29Star = bit(previousWord, 29)
        val d30Star = bit(previousWord, 30)
        var packed = 0
        for (p in 0 until 6) {
            var value = if (SEEDS[p] == SEED_D29) d29Star else d30Star
            for (index in TERMS[p]) {
                value = value xor (bit(word, index) xor d30Star)
            }
            packed = (packed shl 1) or value
        }
        return packed
    }

    /** Whether [word], in the wire form, carries its own correct parity. */
    public fun wordChecksWire(word: Int, previousWord: Int): Boolean =
        (word and 0x3F) == expectedParity(word, previousWord)

    /**
     * Whether [word] checks out as a **pre-de-inverted** word: one whose whole thirty
     * bits were complemented to undo the data-bit inversion.
     *
     * The complement is put back and the standard equations applied. Nothing else
     * differs, which is the point — the code is the standard's; only the shape the
     * payload arrives in is the platform's.
     */
    public fun wordChecksPreDeinverted(word: Int, previousWord: Int): Boolean {
        val reconstructed = reconstructWireWord(word, previousWord)
        return (reconstructed and 0x3F) == expectedParity(reconstructed, previousWord)
    }

    /** [word] with the whole-word complement put back, if the previous word called for it. */
    public fun reconstructWireWord(word: Int, previousWord: Int): Int =
        if (previousWord and 1 == 1) word xor WORD_MASK else word

    /**
     * Whether words 2..10 all check out in the wire form.
     *
     * Word 1 is skipped: checking it needs the last two bits of the previous subframe's
     * word 10, which one navigation message does not carry. Nine words is 54 bits of
     * check — a reading that is wrong about the convention passes with probability 2⁻⁵⁴.
     */
    public fun checksWire(words: IntArray): Boolean = checks(words, ::wordChecksWire)

    /** Whether words 2..10 all check out in the pre-de-inverted form. */
    public fun checksPreDeinverted(words: IntArray): Boolean =
        checks(words, ::wordChecksPreDeinverted)

    private inline fun checks(words: IntArray, word: (Int, Int) -> Boolean): Boolean {
        require(words.size == 10) { "a subframe has ten words, got ${words.size}" }
        for (w in 1 until 10) {
            if (!word(words[w], words[w - 1])) return false
        }
        return true
    }

    /**
     * [dataBits] with its correct wire-form parity attached, for tests and fixtures.
     *
     * @param dataBits the 24 true data bits, right-aligned.
     * @param previousWord the complete 30-bit word that precedes it.
     * @param invertDataBits whether to transmit the data bits inverted, as the standard
     *   requires when the previous word's bit 30 is set. Passed rather than derived so
     *   that a test can build a stream which breaks the rule.
     */
    public fun encodeWord(dataBits: Int, previousWord: Int, invertDataBits: Boolean): Int {
        val data = if (invertDataBits) (dataBits.inv() and 0xFFFFFF) else (dataBits and 0xFFFFFF)
        val withoutParity = data shl 6
        return withoutParity or expectedParity(withoutParity, previousWord)
    }
}
