package com.trackdaybuddy.app

import android.content.Context
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue

/**
 * Preferences about the app's own look. Nothing about a ride, a rider or a placement:
 * the rider-and-phone memory lives in [SetupMemory], and the trackday checklist ticks in
 * the checklist screen's own store.
 */
internal class AppPrefs(context: Context) {

    private val store = context.getSharedPreferences("appearance", Context.MODE_PRIVATE)

    /** Wallpaper colours on Android 12+. On by default; below 12 it has no effect. */
    var dynamicColour: Boolean by mutableStateOf(store.getBoolean(KEY_DYNAMIC, true))
        private set

    fun useDynamicColour(value: Boolean) {
        dynamicColour = value
        store.edit().putBoolean(KEY_DYNAMIC, value).apply()
    }

    private companion object {
        const val KEY_DYNAMIC = "dynamicColour"
    }
}
