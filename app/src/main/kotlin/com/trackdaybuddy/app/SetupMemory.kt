package com.trackdaybuddy.app

import android.content.Context

/**
 * What setup remembers between launches, and nothing else.
 *
 * Whether location and notifications have been asked for (Android cannot tell an app
 * "never asked" from "refused for good", so the app has to), how the battery suggestion
 * went, and the rider label. Every one is about the phone or its rider, none is about a
 * session — in particular the mount answer is never kept anywhere.
 *
 * **The rider label** is a short free-text "who rides this phone, on what", asked once
 * during setup and passed into every session as `vehicleId` (CaptureService's
 * `EXTRA_VEHICLE_ID`, the only manifest field the phone can set; `riderNote` has no
 * extra). It is a name for a log file, not an account: it stays on this phone and leaves
 * it only inside a file the rider chooses to send.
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

    /** Who rides this phone, on what. Null until given; trimmed and capped. */
    var riderLabel: String?
        get() = store.getString(KEY_RIDER_LABEL, null)?.takeIf { it.isNotBlank() }
        set(value) {
            val clean = value?.trim()?.take(RIDER_LABEL_MAX)?.takeIf { it.isNotEmpty() }
            store.edit().putString(KEY_RIDER_LABEL, clean).apply()
        }

    var riderSkipped: Boolean
        get() = store.getBoolean(KEY_RIDER_SKIPPED, false)
        set(value) = store.edit().putBoolean(KEY_RIDER_SKIPPED, value).apply()

    companion object {
        /** Enough for "Arjun, KTM Duke 390 (blue)"; short enough to stay a label. */
        const val RIDER_LABEL_MAX: Int = 60
        private const val KEY_RIDER_LABEL = "riderLabel"
        private const val KEY_RIDER_SKIPPED = "riderSkipped"

        private const val KEY_LOCATION_ASKED = "locationAsked"
        private const val KEY_NOTIFICATIONS_ASKED = "notificationsAsked"
        private const val KEY_BATTERY_PENDING = "batteryPending"
        private const val KEY_BATTERY_DECLINED = "batteryDeclined"
        private const val KEY_BATTERY_UNAVAILABLE = "batteryUnavailable"
    }
}
