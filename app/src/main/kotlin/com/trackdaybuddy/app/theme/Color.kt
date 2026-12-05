package com.trackdaybuddy.app.theme

import androidx.compose.material3.ColorScheme
import androidx.compose.material3.darkColorScheme
import androidx.compose.material3.lightColorScheme
import androidx.compose.ui.graphics.Color

/**
 * The app's own colours: the scheme every phone without dynamic colour shows, which
 * includes the Galaxy Note 10 (API 31 is its ceiling, and it gets none).
 *
 * **One accent, and it is green.** It is spent twice and only twice: the record action
 * and the best lap. Green is the colour of "go" and of a personal best on every timing
 * screen a rider has seen, so the same hue honestly says both. Everything else is a
 * neutral with a trace of the same green in it, so the accent sits in the palette
 * rather than on top of it.
 *
 * **Dark was designed first**, and light derived from it. A rider opens this in a
 * paddock in direct sun and again in the evening; contrast outranks mood. Checked
 * (WCAG 2.x, computed rather than eyeballed): body text 15.2:1 dark and 16.1:1 light,
 * secondary text 8.7:1 and 8.5:1, the accent against its own background 10.7:1 and
 * 6.2:1, text on the accent 7.5:1 and 6.6:1. The weakest pair is the outline, at about
 * 4:1, which only draws borders and never carries text.
 *
 * Caution and error are deliberately not part of [ColorScheme]: see [Semantic].
 */
internal object Palette {

    // ---- Dark ---------------------------------------------------------------------
    val darkBackground = Color(0xFF0F1210)
    val darkSurfaceLowest = Color(0xFF0B0E0C)
    val darkSurfaceLow = Color(0xFF151916)
    val darkSurface = Color(0xFF191E1B)
    val darkSurfaceHigh = Color(0xFF1F2521)
    val darkSurfaceHighest = Color(0xFF272E29)
    val darkOnSurface = Color(0xFFE3E8E3)
    val darkOnSurfaceVariant = Color(0xFFA9B3AB)
    val darkOutline = Color(0xFF6E7A71)
    val darkOutlineVariant = Color(0xFF2F3832)

    val darkPrimary = Color(0xFF5ADB8A)
    val darkOnPrimary = Color(0xFF00391B)
    val darkPrimaryContainer = Color(0xFF0A4F2A)
    val darkOnPrimaryContainer = Color(0xFFB6F5CB)

    val darkSecondary = Color(0xFFA9C9B3)
    val darkOnSecondary = Color(0xFF14291C)
    val darkSecondaryContainer = Color(0xFF2B3D31)
    val darkOnSecondaryContainer = Color(0xFFCBE8D4)

    val darkError = Color(0xFFFFB4AB)
    val darkOnError = Color(0xFF690005)
    val darkErrorContainer = Color(0xFF93000A)
    val darkOnErrorContainer = Color(0xFFFFDAD6)

    // ---- Light --------------------------------------------------------------------
    val lightBackground = Color(0xFFF6F8F5)
    val lightSurfaceLowest = Color(0xFFFFFFFF)
    val lightSurfaceLow = Color(0xFFF0F3EF)
    val lightSurface = Color(0xFFEBEFEA)
    val lightSurfaceHigh = Color(0xFFE5E9E4)
    val lightSurfaceHighest = Color(0xFFDFE4DE)
    val lightOnSurface = Color(0xFF181C19)
    val lightOnSurfaceVariant = Color(0xFF424B44)
    val lightOutline = Color(0xFF717B73)
    val lightOutlineVariant = Color(0xFFC3CBC4)

    val lightPrimary = Color(0xFF0A6B37)
    val lightOnPrimary = Color(0xFFFFFFFF)
    val lightPrimaryContainer = Color(0xFFBDF2CF)
    val lightOnPrimaryContainer = Color(0xFF00210F)

    val lightSecondary = Color(0xFF4F6354)
    val lightOnSecondary = Color(0xFFFFFFFF)
    val lightSecondaryContainer = Color(0xFFD2E8D6)
    val lightOnSecondaryContainer = Color(0xFF0D1F14)

    val lightError = Color(0xFFBA1A1A)
    val lightOnError = Color(0xFFFFFFFF)
    val lightErrorContainer = Color(0xFFFFDAD6)
    val lightOnErrorContainer = Color(0xFF410002)
}

internal val DarkScheme: ColorScheme = darkColorScheme(
    primary = Palette.darkPrimary,
    onPrimary = Palette.darkOnPrimary,
    primaryContainer = Palette.darkPrimaryContainer,
    onPrimaryContainer = Palette.darkOnPrimaryContainer,
    inversePrimary = Palette.lightPrimary,
    secondary = Palette.darkSecondary,
    onSecondary = Palette.darkOnSecondary,
    secondaryContainer = Palette.darkSecondaryContainer,
    onSecondaryContainer = Palette.darkOnSecondaryContainer,
    tertiary = Palette.darkSecondary,
    onTertiary = Palette.darkOnSecondary,
    tertiaryContainer = Palette.darkSecondaryContainer,
    onTertiaryContainer = Palette.darkOnSecondaryContainer,
    background = Palette.darkBackground,
    onBackground = Palette.darkOnSurface,
    surface = Palette.darkBackground,
    onSurface = Palette.darkOnSurface,
    surfaceVariant = Palette.darkSurfaceHigh,
    onSurfaceVariant = Palette.darkOnSurfaceVariant,
    surfaceTint = Palette.darkPrimary,
    inverseSurface = Palette.lightSurfaceLow,
    inverseOnSurface = Palette.lightOnSurface,
    error = Palette.darkError,
    onError = Palette.darkOnError,
    errorContainer = Palette.darkErrorContainer,
    onErrorContainer = Palette.darkOnErrorContainer,
    outline = Palette.darkOutline,
    outlineVariant = Palette.darkOutlineVariant,
    scrim = Color(0xFF000000),
    surfaceBright = Palette.darkSurfaceHighest,
    surfaceDim = Palette.darkSurfaceLowest,
    surfaceContainerLowest = Palette.darkSurfaceLowest,
    surfaceContainerLow = Palette.darkSurfaceLow,
    surfaceContainer = Palette.darkSurface,
    surfaceContainerHigh = Palette.darkSurfaceHigh,
    surfaceContainerHighest = Palette.darkSurfaceHighest,
)

internal val LightScheme: ColorScheme = lightColorScheme(
    primary = Palette.lightPrimary,
    onPrimary = Palette.lightOnPrimary,
    primaryContainer = Palette.lightPrimaryContainer,
    onPrimaryContainer = Palette.lightOnPrimaryContainer,
    inversePrimary = Palette.darkPrimary,
    secondary = Palette.lightSecondary,
    onSecondary = Palette.lightOnSecondary,
    secondaryContainer = Palette.lightSecondaryContainer,
    onSecondaryContainer = Palette.lightOnSecondaryContainer,
    tertiary = Palette.lightSecondary,
    onTertiary = Palette.lightOnSecondary,
    tertiaryContainer = Palette.lightSecondaryContainer,
    onTertiaryContainer = Palette.lightOnSecondaryContainer,
    background = Palette.lightBackground,
    onBackground = Palette.lightOnSurface,
    surface = Palette.lightBackground,
    onSurface = Palette.lightOnSurface,
    surfaceVariant = Palette.lightSurfaceHigh,
    onSurfaceVariant = Palette.lightOnSurfaceVariant,
    surfaceTint = Palette.lightPrimary,
    inverseSurface = Palette.darkSurface,
    inverseOnSurface = Palette.darkOnSurface,
    error = Palette.lightError,
    onError = Palette.lightOnError,
    errorContainer = Palette.lightErrorContainer,
    onErrorContainer = Palette.lightOnErrorContainer,
    outline = Palette.lightOutline,
    outlineVariant = Palette.lightOutlineVariant,
    scrim = Color(0xFF000000),
    surfaceBright = Palette.lightSurfaceLowest,
    surfaceDim = Palette.lightSurfaceHighest,
    surfaceContainerLowest = Palette.lightSurfaceLowest,
    surfaceContainerLow = Palette.lightSurfaceLow,
    surfaceContainer = Palette.lightSurface,
    surfaceContainerHigh = Palette.lightSurfaceHigh,
    surfaceContainerHighest = Palette.lightSurfaceHighest,
)
