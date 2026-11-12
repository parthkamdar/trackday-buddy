package com.trackdaybuddy.app

import android.content.Context

/**
 * What setup remembers between launches, and nothing else.
 *
 * Five flags: whether location and notifications have been asked for (Android cannot
 * tell an app "never asked" from "refused for good", so the app has to), and how the
 * battery suggestion went. Every one is about the phone, none is about a session.
 *
 * **Kept out of `MainActivity` on purpose.** `MountChoiceTest` reads that file's source
 * and fails if it can persist anything, because a persisted mount answer is how all
 * three Aruani sessions of 2026-11-01 came to claim the wrong placement. This class has
 * no way to store a mount note, and the guard on the Record screen stays as strict as
 * it was.
 */
internal class SetupMemory(context: Context) {

    private val store = context.getSharedPreferences("onboarding", Context.MODE_PRIVATE)

    var locationAsked: Boolean
        get() = store.getBoolean(KEY_LOCATION_ASKED, false)
        set(value) = store.edit().putBoolean(KEY_LOCATION_ASKED, value).apply()

    var notificationsAsked: Boolean
        get() = store.getBoolean(KEY_NOTIFICATIONS_ASKED, false)
        set(value) = store.edit().putBoolean(KEY_NOTIFICATIONS_ASKED, value).apply()

    /** The system's battery dialog is open; read the answer on return. */
    var batteryPending: Boolean
        get() = store.getBoolean(KEY_BATTERY_PENDING, false)
        set(value) = store.edit().putBoolean(KEY_BATTERY_PENDING, value).apply()

    var batteryDeclined: Boolean
        get() = store.getBoolean(KEY_BATTERY_DECLINED, false)
        set(value) = store.edit().putBoolean(KEY_BATTERY_DECLINED, value).apply()

    /** This phone offers neither the dialog nor the settings list. */
    var batteryUnavailable: Boolean
        get() = store.getBoolean(KEY_BATTERY_UNAVAILABLE, false)
        set(value) = store.edit().putBoolean(KEY_BATTERY_UNAVAILABLE, value).apply()

    private companion object {
        const val KEY_LOCATION_ASKED = "locationAsked"
        const val KEY_NOTIFICATIONS_ASKED = "notificationsAsked"
        const val KEY_BATTERY_PENDING = "batteryPending"
        const val KEY_BATTERY_DECLINED = "batteryDeclined"
        const val KEY_BATTERY_UNAVAILABLE = "batteryUnavailable"
    }
}
