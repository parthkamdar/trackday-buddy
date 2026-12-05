package com.trackdaybuddy.app.theme

import androidx.compose.material3.Typography
import androidx.compose.ui.text.PlatformTextStyle
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontFamily
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.LineHeightStyle
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp

/**
 * Type, with one rule that matters more than the rest: **numbers are tabular.**
 *
 * A lap time that shifts sideways as its digits change reads as sloppy, and a column of
 * them that does not line up cannot be compared down the page, which is the whole job of
 * a lap list. `tnum` gives every digit the same advance width. The system sans on a
 * Pixel does not do that by default, so this is a feature setting and not a font choice;
 * [Figures] is where it is applied and nothing else should hand-roll it.
 *
 * Text stays on the platform font. A bundled face would make the Note 10 and the Pixel
 * look identical, which is worth having, but it is a binary the APK carries for taste
 * alone; revisit it only if the platform fonts disagree about tabular figures in
 * practice (see RESULT.md).
 */
private val tabular = "tnum"

private val trim = LineHeightStyle(
    alignment = LineHeightStyle.Alignment.Center,
    trim = LineHeightStyle.Trim.None,
)

/** The M3 type scale, unchanged in size, with line-height trimmed for even rows. */
internal val TdbTypography: Typography = Typography().let { base ->
    fun TextStyle.tidy() = copy(lineHeightStyle = trim)
    base.copy(
        displayLarge = base.displayLarge.tidy(),
        displayMedium = base.displayMedium.tidy(),
        displaySmall = base.displaySmall.tidy(),
        headlineLarge = base.headlineLarge.tidy(),
        headlineMedium = base.headlineMedium.tidy(),
        headlineSmall = base.headlineSmall.tidy(),
        titleLarge = base.titleLarge.copy(fontWeight = FontWeight.Medium).tidy(),
        titleMedium = base.titleMedium.tidy(),
        titleSmall = base.titleSmall.tidy(),
        bodyLarge = base.bodyLarge.tidy(),
        bodyMedium = base.bodyMedium.tidy(),
        bodySmall = base.bodySmall.tidy(),
        labelLarge = base.labelLarge.tidy(),
        labelMedium = base.labelMedium.tidy(),
        labelSmall = base.labelSmall.tidy(),
    )
}

/**
 * Text styles for figures: times, speeds, distances, counts.
 *
 * Every one is tabular and none is monospace. Monospace is a different thing — it
 * also fixes letter widths, which is why the old developer screens looked like a
 * terminal — and it is not wanted here.
 */
internal object Figures {

    private fun figure(size: Int, weight: FontWeight, tracking: Double = 0.0) = TextStyle(
        fontFamily = FontFamily.Default,
        fontWeight = weight,
        fontSize = size.sp,
        lineHeight = (size * 1.15).sp,
        letterSpacing = tracking.em,
        fontFeatureSettings = tabular,
        lineHeightStyle = trim,
        platformStyle = PlatformTextStyle(includeFontPadding = false),
    )

    /** The one number a screen is about: a lap time, a session clock. */
    val Hero = figure(64, FontWeight.Light, tracking = -0.02)

    /** A lap time in a list or a stat that leads a card. */
    val Large = figure(28, FontWeight.Medium, tracking = -0.01)

    /** A figure in a row or a table cell. */
    val Body = figure(16, FontWeight.Normal)

    /** The same, in a table cell that should read before its neighbours. */
    val BodyStrong = figure(16, FontWeight.SemiBold)

    /** A secondary figure: a delta, a unit beside a number. */
    val Small = figure(13, FontWeight.Normal)
}
