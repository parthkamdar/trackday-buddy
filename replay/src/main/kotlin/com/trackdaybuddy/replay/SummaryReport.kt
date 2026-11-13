package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.SessionSummary
import java.io.File
import java.util.Locale

/**
 * Renders a [SessionSummary] for a terminal.
 *
 * Deliberately blunt about problems: a session with dropped samples or a truncated tail
 * says so at the top, not in a footnote. The whole point of Phase 0 is finding out that
 * the capture is wrong before building six phases on top of it.
 */
internal object SummaryReport {

    /** PowerManager.THERMAL_STATUS_MODERATE — the point at which Android starts throttling. */
    private const val THROTTLING_STATUS = 2

    fun render(summary: SessionSummary, file: File): String = buildString {
        val sizeMb = file.length() / 1_048_576.0
        appendLine("=".repeat(72))
        appendLine("  ${file.name}   ${fmt(sizeMb, 1)} MB   ${fmt(summary.durationSeconds, 1)} s")
        appendLine("=".repeat(72))

        renderIntegrity(summary)
        renderManifest(summary)
        renderChannels(summary)
        renderGnss(summary)
        renderRawReadiness(summary)
        renderThermal(summary)
        renderMarkers(summary)
    }

    private fun StringBuilder.renderIntegrity(summary: SessionSummary) {
        val i = summary.integrity
        appendLine()
        if (i.isClean) {
            appendLine("INTEGRITY  clean - ${i.totalRecords} records, no losses")
        } else {
            appendLine("INTEGRITY  NOT CLEAN")
            if (i.truncated) {
                appendLine("  - log is truncated: capture was interrupted (crash, battery, kill)")
            }
            if (i.outOfOrderTimestamps > 0) {
                // Name the stream. The total on its own cannot be followed up: a sensor
                // channel stepping back and a fix stepping back against its own provider
                // read the same here and mean entirely different things.
                val where = i.outOfOrderByStream.entries
                    .sortedByDescending { it.value }
                    .joinToString { "${it.key} x${it.value}" }
                appendLine(
                    "  - ${i.outOfOrderTimestamps} out-of-order timestamps" +
                        if (where.isEmpty()) "" else " ($where)",
                )
            }
            for (e in i.captureErrors) {
                appendLine("  - ${e.kind} x${e.count}: ${e.firstDetail}")
            }
            appendLine("  total records: ${i.totalRecords}")
        }
        if (i.crossProviderReorders > 0) {
            // Not a defect — see IntegrityReport.outOfOrderTimestamps — but printed,
            // because a reorder far larger than delivery latency means something else.
            val worstMs = i.maxCrossProviderReorderNanos / 1_000_000.0
            appendLine(
                "  note: ${i.crossProviderReorders} cross-provider fix reorders, " +
                    "worst %.0f ms — expected, not a loss".format(worstMs),
            )
        }
        if (summary.unknownRecordTypes.isNotEmpty()) {
            val types = summary.unknownRecordTypes.entries.joinToString {
                "0x${it.key.toString(16)} x${it.value}"
            }
            appendLine("  note: unknown record types present (newer writer?): $types")
        }
    }

    private fun StringBuilder.renderManifest(summary: SessionSummary) {
        val m = summary.manifest
        appendLine()
        if (m == null) {
            appendLine("MANIFEST   absent or unreadable")
            return
        }
        val d = m.deviceProfile.device
        appendLine("MANIFEST")
        appendLine("  session    ${m.sessionId}")
        appendLine("  track      ${m.trackName ?: "(none)"}   vehicle ${m.vehicleId ?: "(none)"}")
        appendLine("  device     ${d.manufacturer} ${d.model}  Android ${d.androidRelease} (API ${d.sdkInt})")
        appendLine("  app        ${m.appVersion}   log format v${m.logFormatVersion}")
        if (m.mountNote.isNotBlank()) appendLine("  mount      ${m.mountNote}")

        val offsets = m.deviceProfile.sensorLatencyOffsetNanos
        if (offsets.isEmpty()) {
            appendLine("  latency    NOT CALIBRATED - timestamps are raw (expected before phase 2)")
        } else {
            appendLine("  latency    ${offsets.entries.joinToString { "${it.key}=${it.value / 1000}us" }}")
        }
    }

    private fun StringBuilder.renderChannels(summary: SessionSummary) {
        appendLine()
        appendLine("CHANNELS")
        appendLine(
            "  %-10s %10s %9s %10s %8s %10s %8s %s".format(
                "channel", "records", "epochs", "rate Hz", "jitter", "worst gap", "span s", "gaps",
            ),
        )
        for (c in summary.channels) {
            val gaps = when {
                c.gaps.isEmpty() -> "-"
                else -> "${c.gaps.size} (worst ${fmt(c.gaps.maxOf { it.durationSeconds }, 2)}s)"
            }
            appendLine(
                "  %-10s %10d %9s %10s %7s%% %9s %8s %s".format(
                    c.channel,
                    c.count,
                    if (c.epochCount == c.count) "-" else c.epochCount.toString(),
                    fmt(c.medianRateHz, 1),
                    fmt(c.jitterRatio * 100, 1),
                    "${fmt(c.maxIntervalSeconds * 1000, 1)}ms",
                    fmt(c.durationSeconds, 1),
                    gaps,
                ),
            )
        }
    }

    private fun StringBuilder.renderGnss(summary: SessionSummary) {
        val g = summary.gnss
        appendLine()
        appendLine("GNSS")
        appendLine("  fixes            ${g.fixCount} at ${fmt(g.medianFixRateHz, 2)} Hz")
        appendLine(
            "  raw measurements ${g.measurementCount} at ${fmt(g.medianMeasurementRateHz, 2)} Hz" +
                if (g.measurementCount == 0L) "   <- no raw GNSS: the per-satellite path is unavailable" else "",
        )
        appendLine("  constellations   ${g.constellationsSeen.map(::constellationName).sorted().joinToString().ifEmpty { "-" }}")
        appendLine(
            "  carrier bands    " +
                (g.carrierFrequenciesHz.sorted().joinToString { "${fmt(it / 1e6, 2)} MHz" }.ifEmpty { "-" }) +
                if (g.dualFrequency) "   DUAL-FREQUENCY" else "",
        )
        // Deliberately not a verdict any more. Until 2026-11-06 this line read
        // "available (ADR valid) - TDCP velocity is on the table" over every session we
        // hold, and it was false twice: ADR was one boolean OR'd over seventeen
        // minutes, and no session has ever carried the ephemeris that velocity needs.
        // The verdict lives in RAW GNSS PROCESSING below, where it can state what it
        // checked.
        appendLine(
            "  carrier phase    " +
                if (g.accumulatedDeltaRangeSeen) {
                    "ADR reported - see RAW GNSS PROCESSING for whether it is usable"
                } else {
                    "no valid ADR - Doppler velocity only"
                },
        )
        appendLine("  max sats used    ${g.maxSatellitesUsed}")
        // Over every fix in the log, including ones ingest rejects. `tdb providers`
        // medians the *usable* fixes and gets a different number for the same session —
        // 16.0 m against 24.00 m on Aruani S2 and S3, measured 2026-11-06 — because the
        // rejected fixes are the worst ones. Neither figure was wrong; they were both
        // labelled "median h-acc", which was. Each now says which population it means.
        g.medianHorizontalAccuracyM?.let {
            appendLine("  median h-acc     ${fmt(it, 2)} m   (all fixes)")
        }
        // Speed accuracy, not vertical: this is the receiver's own estimate of how good its
        // Doppler velocity is, and it is the number the filter will actually lean on.
        g.medianSpeedAccuracyMps?.let { appendLine("  median spd-acc   ${fmt(it, 3)} m/s") }
    }

    /**
     * Whether this session can ever support carrier-phase processing.
     *
     * Printed loudly when it cannot, because that is a property of the recording and
     * not of the code: no later work recovers it, and the only fix is to ride again.
     */
    private fun StringBuilder.renderRawReadiness(summary: SessionSummary) {
        val r = summary.rawProcessing
        val phase = r.carrierPhase
        val eph = r.ephemeris
        appendLine()
        appendLine("RAW GNSS PROCESSING")

        appendLine(
            "  satellite ephemeris      ${yesNo(eph.isPresent)}" +
                when {
                    eph.isPresent ->
                        "   (${eph.messageCount} nav messages, " +
                            "${eph.satellitesWithMessages} satellites)"
                    eph.registered == false -> "   (this device refused the registration)"
                    eph.registered == true -> "   (registered, none arrived)"
                    else -> "   (log predates v4 — no navigation messages were recorded)"
                },
        )
        appendLine("  satellite geometry       ${yesNo(r.satelliteGeometry)}" +
            if (r.maxSatellitesVisible > 0) "   (up to ${r.maxSatellitesVisible} visible)" else "")
        appendLine("  receiver clock           ${yesNo(r.receiverClock)}")

        // Numbers, not a boolean. A single valid measurement used to satisfy this.
        appendLine("  carrier phase (ADR)      ${yesNo(phase.anyValid)}")
        phase.validFraction?.let {
            appendLine(
                "    valid ADR              ${phase.validMeasurements}/${phase.measurements} " +
                    "measurements (${fmt(it * 100, 1)} %)",
            )
        }
        phase.validPerEpoch?.let {
            appendLine(
                "    per epoch              ${fmt(it, 1)} valid of " +
                    "${fmt(phase.measurements.toDouble() / phase.epochs, 1)} over " +
                    "${phase.epochs} epochs",
            )
        }
        if (phase.resets > 0 || phase.cycleSlips > 0) {
            appendLine(
                "    continuity broken      ${phase.resets} reset(s), " +
                    "${phase.cycleSlips} cycle slip(s)",
            )
        }
        if (r.clockDiscontinuities > 0) {
            appendLine(
                "  clock jumps              ${r.clockDiscontinuities} — phase is not " +
                    "continuous across these",
            )
        }

        appendLine(
            "  Doppler velocity path    ${yesNo(r.dopplerVelocityPossible)}" +
                "   (needs the ephemeris and the receiver clock, not the phase)",
        )

        if (r.isReady) {
            appendLine("  READY — this session can support TDCP.")
            // Present is not the same as usable, and the verdict above claims only
            // presence. Anything that will fight a solver is said here rather than
            // folded into a yes.
            for (limit in r.limits) appendLine("  CAVEAT — $limit")
        } else {
            appendLine("  NOT READY — missing ${r.missing.joinToString(", ")}.")
            appendLine("  This cannot be fixed later; the data is not in the file.")
        }
    }

    private fun yesNo(value: Boolean): String = if (value) "yes" else "NO"

    private fun StringBuilder.renderThermal(summary: SessionSummary) {
        val counts = summary.thermalStatusCounts
        if (counts.isEmpty()) return
        val total = counts.values.sum()
        val worst = counts.keys.max()
        appendLine()
        appendLine("THERMAL")
        for ((status, n) in counts) {
            val share = 100.0 * n / total
            appendLine("  %-22s %5d samples  %5.1f%%".format(thermalName(status), n, share))
        }
        summary.minThermalHeadroom?.let {
            appendLine("  %-22s %.2f  (0 = throttling)".format("closest to throttling", it))
        }
        if (worst >= THROTTLING_STATUS) {
            appendLine("  WARNING: the phone was throttling during this session.")
            appendLine("  Sample rates above are what survived throttling, not what the hardware can do.")
        }
    }

    /** android.os.PowerManager thermal status constants. */
    private fun thermalName(status: Int): String = when (status) {
        0 -> "0 none"
        1 -> "1 light"
        2 -> "2 moderate"
        3 -> "3 severe"
        4 -> "4 critical"
        5 -> "5 emergency"
        6 -> "6 shutdown"
        else -> "$status unknown"
    }

    private fun StringBuilder.renderMarkers(summary: SessionSummary) {
        if (summary.markers.isEmpty()) return
        appendLine()
        appendLine("MARKERS")
        val base = summary.markers.minOf { it.tNanos }
        for (m in summary.markers) {
            val note = if (m.note.isBlank()) "" else "  ${m.note}"
            appendLine("  %8ss  %-26s%s".format(fmt((m.tNanos - base) / 1e9, 1), m.kind, note))
        }
    }

    /** Android's GnssStatus constellation constants. */
    private fun constellationName(id: Int): String = when (id) {
        1 -> "GPS"
        2 -> "SBAS"
        3 -> "GLONASS"
        4 -> "QZSS"
        5 -> "BEIDOU"
        6 -> "GALILEO"
        7 -> "IRNSS"
        else -> "UNKNOWN($id)"
    }

    private fun fmt(value: Double, decimals: Int): String =
        String.format(Locale.ROOT, "%.${decimals}f", value)
}
