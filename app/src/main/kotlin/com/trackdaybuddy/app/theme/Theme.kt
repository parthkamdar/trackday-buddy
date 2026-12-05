package com.trackdaybuddy.app.theme

import android.os.Build
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.dynamicDarkColorScheme
import androidx.compose.material3.dynamicLightColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.LocalContext

/**
 * The theme every screen sits in.
 *
 * Follows the system's light/dark setting; there is no in-app toggle, because a rider
 * who wants it dark in the evening already has a phone that does that on a schedule.
 *
 * **Dynamic colour is an enhancement.** On Android 12+ it is on by default and the
 * scheme comes from the wallpaper; below that, or when the rider turns it off in
 * Settings, [DarkScheme] / [LightScheme] apply. The fallback is not a degraded path:
 * the Galaxy Note 10 is a test device and it ends at API 31, so
 * much of the testing will see it. Meaning-carrying colours stay fixed either way
 * ([Semantic]).
 */
@Composable
internal fun TrackdayTheme(
    dynamicColor: Boolean = true,
    darkTheme: Boolean = isSystemInDarkTheme(),
    content: @Composable () -> Unit,
) {
    val context = LocalContext.current
    val useDynamic = dynamicColor && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S
    val colours = when {
        useDynamic && darkTheme -> dynamicDarkColorScheme(context)
        useDynamic -> dynamicLightColorScheme(context)
        darkTheme -> DarkScheme
        else -> LightScheme
    }
    CompositionLocalProvider(LocalSemantic provides if (darkTheme) DarkSemantic else LightSemantic) {
        MaterialTheme(
            colorScheme = colours,
            typography = TdbTypography,
            content = content,
        )
    }
}

/** Fixed-meaning colours for the current theme. */
internal val semantic: Semantic
    @Composable get() = LocalSemantic.current
