package com.trackdaybuddy.app.theme

import androidx.compose.runtime.Immutable
import androidx.compose.runtime.staticCompositionLocalOf
import androidx.compose.ui.graphics.Color

/**
 * Colours that carry meaning and so must not change with the rider's wallpaper.
 *
 * Dynamic colour (Android 12+) replaces the whole [androidx.compose.material3.ColorScheme]
 * with hues taken from the wallpaper. That is right for surfaces and for the accent, and
 * wrong for a warning: amber that turns blue on someone's blue wallpaper is no longer a
 * warning. So caution lives here, outside the scheme, and is the same amber everywhere.
 *
 * Caution is the colour of a **withheld** metric too. A suppressed number is not an
 * error and must not look like one, but it must not look like a number either, so it
 * borrows the quiet end of this pair (see `Withheld`).
 */
@Immutable
internal data class Semantic(
    /** Text and icons that say "look at this before you go on". */
    val caution: Color,
    /** Fill behind caution content. */
    val cautionContainer: Color,
    /** Text on [cautionContainer]. */
    val onCautionContainer: Color,
)

internal val DarkSemantic = Semantic(
    caution = Color(0xFFF0C25A),
    cautionContainer = Color(0xFF332A10),
    onCautionContainer = Color(0xFFFFE2A0),
)

internal val LightSemantic = Semantic(
    caution = Color(0xFF7A5600),
    cautionContainer = Color(0xFFFFE9B0),
    onCautionContainer = Color(0xFF2A1D00),
)

internal val LocalSemantic = staticCompositionLocalOf { LightSemantic }
