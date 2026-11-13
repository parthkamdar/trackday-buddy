package com.trackdaybuddy.app

import android.app.ActivityManager
import android.content.Context
import android.content.Intent
import android.content.IntentFilter
import android.location.LocationManager
import android.os.BatteryManager
import android.os.Build
import android.os.PowerManager
import android.os.StatFs
import com.trackdaybuddy.app.ui.ProfileQuality
import com.trackdaybuddy.format.DeviceProfile
import java.io.File

/**
 * What to check before arming a session, and what to say when it is not right.
 *
 * The point is the twenty minutes you do not get back. A rider in the paddock has a few
 * seconds between sessions and no way to tell from the outside whether the phone is
 * about to record nothing — so every failure this can foresee, it names in one line,
 * with the fix.
 *
 * It never blocks. A rider who wants to record anyway is better served by a session with
 * a warning attached than by an app that refuses and records nothing at all.
 */
internal object PreflightCheck {

    /** Enough for a long session plus the rest of the day. 34 MB bought 21.7 minutes. */
    private const val MIN_FREE_MB = 2_048L

    /** A 20-30 minute session plus standing time. Below this, charge between runs. */
    private const val MIN_BATTERY_PERCENT = 40

    /** Below this the phone is already throttling and sample rates are not what they claim. */
    private const val THROTTLING_STATUS = 2

    /** Headroom runs 0..1; under this the phone is close enough to worry. */
    private const val LOW_HEADROOM = 0.25f

    enum class Level { OK, WARN, STOP }

    data class Item(val level: Level, val label: String, val detail: String)

    data class Report(val items: List<Item>) {
        /** What would stop a useful recording, for the screen. */
        val stops: List<Item> get() = items.filter { it.level == Level.STOP }

        val worst: Level
            get() = items.minByOrNull { -it.level.ordinal }?.level ?: Level.OK

        /** True when nothing would stop a useful recording. */
        val isGo: Boolean get() = items.none { it.level == Level.STOP }

        fun render(): String = buildString {
            for (item in items) {
                val mark = when (item.level) {
                    Level.OK -> "ok  "
                    Level.WARN -> "WARN"
                    Level.STOP -> "STOP"
                }
                appendLine("  $mark  ${item.label.padEnd(14)} ${item.detail}")
            }
            appendLine()
            appendLine(
                when {
                    !isGo -> "NOT READY — fix the STOP lines above, then check again."
                    worst == Level.WARN -> "GO, with warnings. The session will record."
                    else -> "GO."
                },
            )
        }
    }

    fun run(context: Context, sessionsDir: File, hasLocationPermission: Boolean): Report {
        val items = mutableListOf<Item>()
        items += location(context, hasLocationPermission)
        items += storage(context, sessionsDir)
        items += battery(context)
        items += thermal(context)
        items += profile(context)
        return Report(items)
    }

    // Every label and detail is a string resource: they are shown on the main screen
    // when something stops a recording, to a rider who has never seen this app, and
    // not only in the technical log.

    private fun location(context: Context, granted: Boolean): Item {
        val label = context.getString(R.string.pf_label_location)
        if (!granted) {
            return Item(Level.STOP, label, context.getString(R.string.pf_location_no_permission))
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val on = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        return if (on) {
            Item(Level.OK, label, context.getString(R.string.pf_location_ok))
        } else {
            Item(Level.STOP, label, context.getString(R.string.pf_location_off))
        }
    }

    private fun storage(context: Context, sessionsDir: File): Item {
        val label = context.getString(R.string.pf_label_storage)
        val free = runCatching {
            // The directory may not exist before the first session; its parent does.
            val probe = if (sessionsDir.exists()) sessionsDir else sessionsDir.parentFile ?: sessionsDir
            val stat = StatFs(probe.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong / (1024 * 1024)
        }.getOrDefault(-1L)

        return when {
            free < 0 -> Item(Level.WARN, label, context.getString(R.string.pf_storage_unknown))
            free < MIN_FREE_MB / 4 -> Item(Level.STOP, label, context.getString(R.string.pf_storage_stop, free))
            free < MIN_FREE_MB -> Item(Level.WARN, label, context.getString(R.string.pf_storage_warn, free))
            else -> Item(Level.OK, label, context.getString(R.string.pf_storage_ok, free))
        }
    }

    private fun battery(context: Context): Item {
        val label = context.getString(R.string.pf_label_battery)
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return Item(Level.WARN, label, context.getString(R.string.pf_battery_unknown))
        val percent = level * 100 / scale
        val charging = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

        return when {
            charging -> Item(Level.OK, label, context.getString(R.string.pf_battery_charging, percent))
            percent < MIN_BATTERY_PERCENT / 2 -> Item(Level.STOP, label, context.getString(R.string.pf_battery_stop, percent))
            percent < MIN_BATTERY_PERCENT -> Item(Level.WARN, label, context.getString(R.string.pf_battery_warn, percent))
            else -> Item(Level.OK, label, context.getString(R.string.pf_battery_ok, percent))
        }
    }

    private fun thermal(context: Context): Item {
        val label = context.getString(R.string.pf_label_thermal)
        val pm = context.getSystemService(Context.POWER_SERVICE) as PowerManager
        val status = runCatching { pm.currentThermalStatus }.getOrDefault(0)
        val headroom = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            runCatching { pm.getThermalHeadroom(0) }.getOrNull()?.takeIf { !it.isNaN() }
        } else {
            null
        }

        // Status is the authority because it is what the OS acts on; headroom is the
        // early warning. Reported together so a rider sees trouble coming rather than
        // discovering it in the data afterwards.
        val detail = buildString {
            append("status $status")
            headroom?.let { append(", headroom %.2f".format(it)) }
        }
        return when {
            status >= THROTTLING_STATUS ->
                Item(Level.WARN, label, context.getString(R.string.pf_thermal_hot, detail))
            headroom != null && headroom > 1f - LOW_HEADROOM ->
                Item(Level.WARN, label, context.getString(R.string.pf_thermal_close, detail))
            else -> Item(Level.OK, label, context.getString(R.string.pf_thermal_ok, detail))
        }
    }

    /**
     * Not just "the file exists": until 2026-11-13 that was the whole test, and a
     * profile with zero satellites passed it as "present" (see [ProfileQuality]). A
     * distrusted profile is a WARN, never a STOP — the session will still record, and
     * the rider is told to run the check again outside.
     */
    private fun profile(context: Context): Item {
        val label = context.getString(R.string.pf_label_profile)
        val file = File(context.getExternalFilesDir(null), "device-profile.json")
        if (!file.isFile || file.length() == 0L) {
            // Without it a session is data we cannot interpret later: which sensors, at
            // what rates, with which permissions held. CaptureService refuses to start.
            return Item(Level.STOP, label, context.getString(R.string.pf_profile_missing))
        }
        val profile = runCatching {
            DeviceProfile.json.decodeFromString(DeviceProfile.serializer(), file.readText())
        }.getOrNull() ?: return Item(Level.STOP, label, context.getString(R.string.pf_profile_unreadable))
        return when (ProfileQuality.assess(profile)) {
            ProfileQuality.Verdict.GOOD -> Item(Level.OK, label, context.getString(R.string.pf_profile_ok))
            ProfileQuality.Verdict.NO_FIX -> Item(Level.WARN, label, context.getString(R.string.pf_profile_no_fix))
            ProfileQuality.Verdict.NO_MEASUREMENTS ->
                Item(Level.WARN, label, context.getString(R.string.pf_profile_no_measurements))
        }
    }

    /** Unused today; kept so a later caller does not reach for a system service directly. */
    @Suppress("unused")
    fun isLowMemory(context: Context): Boolean {
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as ActivityManager
        val info = ActivityManager.MemoryInfo()
        am.getMemoryInfo(info)
        return info.lowMemory
    }
}
