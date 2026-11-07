package com.trackdaybuddy.core.gnss

/**
 * The six parity bits IS-GPS-200 appends to every 30-bit navigation word.
 *
 * It is a (32, 26) extended Hamming code computed over the word's 24 data bits plus the
 * last two bits of the **previous** word, which is why a single word cannot be checked
 * on its own and why word 1 of a subframe is never checkable from one message: its
 * predecessor is the previous subframe's word 10, which the platform hands over
 * separately or not at all.
 *
 * ## What this is for here
 *
 * Not error correction — a failed word is simply not used. It is here to answer a
 * question the Android documentation does not: whether `GnssNavigationMessage.getData()`
 * returns the subframe's bits as transmitted, or with §20.3.5's data-bit inversion
 * already undone. The two differ on about half the words of a subframe and the decoded
 * orbit is quietly wrong either way round.
 *
 * Parity answers it, because the equations below contain the inversion. Each data bit
 * enters as `d(i) = D(i) XOR D30*`, so a payload whose data bits have been de-inverted
 * while the parity bits were left alone **cannot** satisfy them. Parity holding on the
 * bytes as handed over therefore means those bytes are raw, and the standard's
 * de-inversion is the correct reading. See [GpsSubframe.parse].
 *
 * The equations are IS-GPS-200 Table 20-XIV. They are transcribed as bit-index lists
 * rather than as hex masks so that they can be read against the table.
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

    /**
     * The six parity bits [word]'s data bits should carry, given [previousWord].
     *
     * @return bits 25..30 packed into the low six bits of the result, bit 25 highest.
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

    /** Whether [word]'s own parity bits match [expectedParity]. */
    public fun wordChecks(word: Int, previousWord: Int): Boolean =
        (word and 0x3F) == expectedParity(word, previousWord)

    /**
     * Whether words 2..10 of a subframe all check out.
     *
     * Word 1 is skipped: checking it needs the last two bits of the previous subframe's
     * word 10, which one navigation message does not carry. Nine words is 54 bits of
     * check, which is enough for any purpose here.
     */
    public fun checks(words: IntArray): Boolean {
        require(words.size == 10) { "a subframe has ten words, got ${words.size}" }
        for (w in 1 until 10) {
            if (!wordChecks(words[w], words[w - 1])) return false
        }
        return true
    }

    /**
     * [word]'s 24 data bits with its correct parity attached, for tests and fixtures.
     *
     * @param dataBits the 24 true data bits, right-aligned.
     * @param previousWord the complete 30-bit word that precedes it.
     * @param invertDataBits whether to transmit the data bits inverted, as the standard
     *   requires when the previous word's bit 30 is a one. Passing this as a parameter
     *   rather than deriving it lets a test build a stream that breaks the rule.
     */
    public fun encodeWord(dataBits: Int, previousWord: Int, invertDataBits: Boolean): Int {
        val data = if (invertDataBits) (dataBits.inv() and 0xFFFFFF) else (dataBits and 0xFFFFFF)
        val withoutParity = data shl 6
        return withoutParity or expectedParity(withoutParity, previousWord)
    }
}
