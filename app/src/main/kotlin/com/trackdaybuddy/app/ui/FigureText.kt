package com.trackdaybuddy.app.ui

/**
 * Splits a formatted figure into the number a rider reads and the error bar they may
 * want, so the screen can set the first large and the second small instead of one
 * undifferentiated string like "123 km/h ±4".
 *
 * [RiderUnits] writes the uncertainty as a trailing " ±…". Nothing is rounded or
 * reinterpreted here: the two halves joined back are the original string.
 */
internal data class FigureText(val value: String, val uncertainty: String?) {

    companion object {
        private const val MARK = " ±"

        fun of(text: String): FigureText {
            val at = text.indexOf(MARK)
            return if (at < 0) {
                FigureText(text, null)
            } else {
                FigureText(text.substring(0, at), "±" + text.substring(at + MARK.length))
            }
        }
    }
}
