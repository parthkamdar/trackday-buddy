package com.trackdaybuddy.replay

/**
 * Command-line arguments, with a flag's value never mistaken for a positional one.
 *
 * Every command here used to find its file with
 * `args.firstOrNull { !it.startsWith("--") }`, which picks the *value of the first
 * option* whenever an option comes first. So
 *
 * ```
 * tdb synth --track tracks/aruani-grid.tdbtrack --laps 7 out.tdblog
 * ```
 *
 * took the track file as the output path and wrote a session log over a committed
 * track definition. It is a quiet failure in the worst place: the argument that gets
 * eaten is a path, and the thing that happens to it is a write.
 *
 * The fix is that a parser has to be told which options take a value. There is no way
 * to infer it — `--satellite out.svg` is a boolean flag followed by a path, and
 * `--track out.svg` is an option and its value, and they are the same two tokens.
 */
internal class Args private constructor(
    /** Arguments that are not an option and not an option's value, in order. */
    val positional: List<String>,
    private val values: Map<String, String>,
    private val present: Set<String>,
) {

    /** The value given to [option], or null if it was not given one. */
    fun value(option: String): String? = values[option]

    /** Whether [option] appeared at all, with or without a value. */
    fun has(option: String): Boolean = option in present

    fun int(option: String): Int? = values[option]?.toIntOrNull()

    fun double(option: String): Double? = values[option]?.toDoubleOrNull()

    /** The first positional argument — usually the input file. */
    fun first(): String? = positional.firstOrNull()

    companion object {
        /**
         * @param valued the options that consume the token after them. An option named
         *   here but given no following token is recorded as present with no value, so
         *   a command can tell "not asked for" from "asked for and left blank".
         */
        fun parse(args: List<String>, valued: Set<String> = emptySet()): Args {
            val positional = mutableListOf<String>()
            val values = mutableMapOf<String, String>()
            val present = mutableSetOf<String>()

            var i = 0
            while (i < args.size) {
                val token = args[i]
                if (token.startsWith("-") && token.length > 1) {
                    present += token
                    if (token in valued) {
                        val next = args.getOrNull(i + 1)
                        // A following option is the next option, not this one's value:
                        // `--track --laps 7` is a missing track, not a track named
                        // "--laps".
                        if (next != null && !next.startsWith("-")) {
                            values[token] = next
                            i++
                        }
                    }
                } else {
                    positional += token
                }
                i++
            }
            return Args(positional, values, present)
        }
    }
}
