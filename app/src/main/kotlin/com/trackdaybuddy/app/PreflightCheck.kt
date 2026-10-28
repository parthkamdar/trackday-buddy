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
                appendLine("  $mark  ${item.label.padEnd(18)} ${item.detail}")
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
        items += storage(sessionsDir)
        items += battery(context)
        items += thermal(context)
        items += profile(context)
        return Report(items)
    }

    private fun location(context: Context, granted: Boolean): Item {
        if (!granted) {
            return Item(Level.STOP, "location", "permission not granted — tap Start and allow Precise")
        }
        val lm = context.getSystemService(Context.LOCATION_SERVICE) as LocationManager
        val on = runCatching { lm.isProviderEnabled(LocationManager.GPS_PROVIDER) }.getOrDefault(false)
        return if (on) {
            Item(Level.OK, "location", "GPS provider enabled")
        } else {
            Item(Level.STOP, "location", "GPS is switched off — turn on Location in settings")
        }
    }

    private fun storage(sessionsDir: File): Item {
        val free = runCatching {
            val stat = StatFs(sessionsDir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong / (1024 * 1024)
        }.getOrDefault(-1L)

        return when {
            free < 0 -> Item(Level.WARN, "storage", "could not read free space")
            free < MIN_FREE_MB / 4 -> Item(Level.STOP, "storage", "${free} MB free — a session needs ~100 MB")
            free < MIN_FREE_MB -> Item(Level.WARN, "storage", "${free} MB free — enough for a session or two")
            else -> Item(Level.OK, "storage", "${free} MB free (~${free / 100} sessions)")
        }
    }

    private fun battery(context: Context): Item {
        val intent = context.registerReceiver(null, IntentFilter(Intent.ACTION_BATTERY_CHANGED))
        val level = intent?.getIntExtra(BatteryManager.EXTRA_LEVEL, -1) ?: -1
        val scale = intent?.getIntExtra(BatteryManager.EXTRA_SCALE, -1) ?: -1
        if (level < 0 || scale <= 0) return Item(Level.WARN, "battery", "could not read level")
        val percent = level * 100 / scale
        val charging = intent?.getIntExtra(BatteryManager.EXTRA_PLUGGED, 0) != 0

        return when {
            charging -> Item(Level.OK, "battery", "$percent%, charging")
            percent < MIN_BATTERY_PERCENT / 2 -> Item(Level.STOP, "battery", "$percent% — will not survive a session")
            percent < MIN_BATTERY_PERCENT -> Item(Level.WARN, "battery", "$percent% — charge between runs")
            else -> Item(Level.OK, "battery", "$percent%")
        }
    }

    private fun thermal(context: Context): Item {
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
                Item(Level.WARN, "thermal", "$detail — already throttling, let it cool")
            headroom != null && headroom > 1f - LOW_HEADROOM ->
                Item(Level.WARN, "thermal", "$detail — close to throttling")
            else -> Item(Level.OK, "thermal", detail)
        }
    }

    private fun profile(context: Context): Item {
        val file = File(context.getExternalFilesDir(null), "device-profile.json")
        return if (file.isFile && file.length() > 0) {
            Item(Level.OK, "device profile", "present")
        } else {
            // Without it a session is data we cannot interpret later: which sensors, at
            // what rates, with which permissions held.
            Item(Level.STOP, "device profile", "missing — run the capability probe first")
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
