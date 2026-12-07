package com.trackdaybuddy.app

import com.trackdaybuddy.format.DeviceProfile

/**
 * A device profile as plain engineering text, for the technical log in Settings.
 *
 * Lifted unchanged from the old `MainActivity`. It is output for the developer, not a
 * rider-facing string, so it stays in Kotlin and is not localised.
 */
internal object DeviceDescription {

    /**
     * The probe's findings in the terms that actually decide things. Everything here
     * maps to a question in handbook/11-engineering.html §3.1.
     */
    fun of(profile: DeviceProfile): String = buildString {
        val d = profile.device
        appendLine("DEVICE  ${d.manufacturer} ${d.model}  Android ${d.androidRelease} (API ${d.sdkInt})")
        appendLine()
        appendLine("SENSORS")
        if (!profile.highSamplingRateSensorsGranted) {
            appendLine("  ** rates clamped to 200 Hz: HIGH_SAMPLING_RATE_SENSORS not granted **")
        }
        for (s in profile.sensors) {
            appendLine(
                "  %-28s %6.0f Hz  fifo %5d  direct %s".format(
                    s.stringType.removePrefix("android.sensor."),
                    s.maxRateHz,
                    s.fifoMaxEventCount,
                    if (s.supportsDirectChannel) "yes" else "no",
                ),
            )
        }
        appendLine()
        val g = profile.gnss
        appendLine("GNSS")
        if (g.timeToFirstFixSeconds == null) {
            // Distinguish "we could not measure" from "the phone is slow". Treating the
            // first as the second is how a capable phone gets written off.
            appendLine("  ** NEVER ACQUIRED - every rate below is unmeasured, not low **")
        } else {
            appendLine("  time to first fix  %.1f s".format(g.timeToFirstFixSeconds))
        }
        appendLine("  raw measurements   ${if (g.hasRawMeasurementSupport) "YES" else "NO"}")
        appendLine("  full tracking      ${if (g.fullTrackingRequested) "requested" else "unavailable"}")
        appendLine("  measurement rate   ${g.measuredMeasurementRateHz?.let { "%.2f Hz".format(it) } ?: "-"}")
        appendLine("  fix rate           ${g.measuredFixRateHz?.let { "%.2f Hz".format(it) } ?: "-"}")
        appendLine("  constellations     ${g.constellationsSeen.joinToString().ifEmpty { "-" }}")
        appendLine("  bands              ${g.carrierFrequenciesHz.joinToString { "%.0f MHz".format(it / 1e6) }.ifEmpty { "-" }}")
        appendLine("  dual frequency     ${if (g.dualFrequency) "YES (L1+L5)" else "no"}")
        appendLine("  carrier phase      ${if (g.accumulatedDeltaRangeAvailable) "YES" else "no"}")
        appendLine("  satellites         ${g.satellitesSeen}   max C/N0 ${g.maxCn0DbHz?.let { "%.1f".format(it) } ?: "-"}")
        appendLine("  window             %.1f s".format(g.observationWindowSeconds))
        profile.thermal?.let {
            appendLine()
            appendLine("THERMAL  status ${it.statusAtStart} -> ${it.statusAtEnd}")
        }
        if (profile.notes.isNotBlank()) {
            appendLine()
            appendLine("NOTES  ${profile.notes}")
        }
    }
}
