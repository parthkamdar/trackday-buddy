package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.gnss.DopplerEpoch
import com.trackdaybuddy.core.gnss.DopplerObservation
import com.trackdaybuddy.core.gnss.DopplerSuppression
import com.trackdaybuddy.core.gnss.DopplerVelocitySolver
import com.trackdaybuddy.core.gnss.GpsEphemerisStore
import com.trackdaybuddy.core.gnss.GpsLnavDecoder
import com.trackdaybuddy.core.gnss.GpsTime
import com.trackdaybuddy.core.metric.Metric
import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.LogRecord
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Our own velocity, from raw Doppler, next to the one the vendor engine reported.
 *
 * This is the readout for ADR 0018. At Aruani on 2026-11-01 the Note 10's vendor
 * position engine returned 63-84 % of the true distance and an attenuated speed while
 * RaceChrono on a Pixel got 101-104 % on the same day, and the raw measurement stream
 * was clean throughout. If the method was never the variable, then computing the
 * velocity ourselves from the raw measurements should disagree with the vendor's — and
 * this command is where that disagreement becomes a number.
 *
 * Three distances are printed because they fail differently:
 *
 *  - **chord** sums the straight lines between vendor positions. It is what the product
 *    currently ships ([PathLength]) and what both competitors do.
 *  - **vendor Doppler** integrates the speed the vendor engine reported. At Aruani it
 *    read 11-14 % short of the chord, which is how we know its speed channel collapses.
 *  - **raw Doppler** integrates the speed solved here, from the satellites' own
 *    measurements, with the vendor fix used only to point at them.
 *
 * Every number carries a suppression rule and none of them is validated. Nothing here
 * ships to a rider until a fixture does that; the banner at the end of the output says
 * so, and it is not decoration.
 */
internal object Doppler {

    private const val LINE = 76

    fun run(args: List<String>): Int {
        val parsed = Args.parse(
            args,
            valued = setOf("--ephemeris", "--every", "--max-epochs"),
        )
        val path = parsed.first()
        if (path == null) {
            System.err.println(
                "usage: tdb doppler <session.tdblog> [--ephemeris <nav.rnx[.gz]>] " +
                    "[--csv] [--every N] [--max-epochs N]",
            )
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val gnss = readGnssRecords(file)
        val store = GpsEphemerisStore()

        // The ephemeris: from the log if it carries navigation messages, otherwise from
        // a file the caller names. The two are reported differently on purpose.
        var externalSource: String? = null
        if (gnss.navMessages.isNotEmpty()) {
            for ((record, clock) in gnss.navMessagesWithClock) {
                val time = GpsTime.fromClock(clock) ?: continue
                store.offer(record, time)
            }
        }
        val ephemerisPath = parsed.value("--ephemeris")
        if (ephemerisPath != null) {
            val navFile = File(ephemerisPath)
            if (!navFile.isFile) {
                System.err.println("not a file: $ephemerisPath")
                return 2
            }
            val read = RinexNav.read(navFile)
            var added = 0
            for (ephemeris in read.ephemerides) if (store.put(ephemeris)) added++
            externalSource = "${navFile.name}: ${read.ephemerides.size} GPS element sets, " +
                "$added new (${read.nonGpsRecords} non-GPS records skipped)"
        }

        val epochs = solveEpochs(
            gnss,
            store,
            every = parsed.int("--every") ?: 1,
            maxEpochs = parsed.int("--max-epochs") ?: Int.MAX_VALUE,
        )

        if (parsed.has("--csv")) {
            printCsv(epochs)
            return 0
        }

        report(file, gnss, store, epochs, externalSource, ephemerisPath != null)
        return if (epochs.any { it.isSolved }) 0 else 1
    }

    // ---------------------------------------------------------------------------------
    // Reading
    // ---------------------------------------------------------------------------------

    /** Just the GNSS records, so a 27 MB session does not become a list of 1.2 M objects. */
    internal class GnssRecords {
        val clocks = mutableListOf<LogRecord.GnssClock>()
        val measurementsByEpoch = LinkedHashMap<Long, MutableList<LogRecord.GnssMeasurement>>()
        val fixes = mutableListOf<LogRecord.GnssFix>()
        val navMessages = mutableListOf<LogRecord.GnssNavigationMessage>()
        val navMessagesWithClock =
            mutableListOf<Pair<LogRecord.GnssNavigationMessage, LogRecord.GnssClock>>()
        val statusByEpoch = LinkedHashMap<Long, LogRecord.GnssStatus>()
        var formatVersion = 0
    }

    internal fun readGnssRecords(file: File): GnssRecords {
        val out = GnssRecords()
        LogReader.open(file).use { reader ->
            out.formatVersion = reader.formatVersion
            var lastClock: LogRecord.GnssClock? = null
            for (record in reader.records()) {
                when (record) {
                    is LogRecord.GnssClock -> {
                        out.clocks += record
                        lastClock = record
                    }
                    is LogRecord.GnssMeasurement ->
                        out.measurementsByEpoch.getOrPut(record.tNanos) { mutableListOf() } += record
                    is LogRecord.GnssFix -> if (record.provider == FixProvider.GNSS) {
                        out.fixes += record
                    }
                    is LogRecord.GnssStatus -> out.statusByEpoch[record.tNanos] = record
                    is LogRecord.GnssNavigationMessage -> {
                        out.navMessages += record
                        // A navigation message needs an absolute time only to unroll the
                        // broadcast's ten-bit week, so the most recent clock is plenty.
                        lastClock?.let { out.navMessagesWithClock += record to it }
                    }
                    else -> Unit
                }
            }
        }
        return out
    }

    // ---------------------------------------------------------------------------------
    // Solving
    // ---------------------------------------------------------------------------------

    /**
     * Solves a whole session, which is what a test wants and what [run] does the
     * reporting around.
     *
     * @param ephemerisFile broadcast navigation from outside the log. Diagnostic only —
     *   see [RinexNav] for why that distinction is kept at the type level.
     */
    internal fun solveSession(
        session: File,
        ephemerisFile: File? = null,
        every: Int = 1,
        maxEpochs: Int = Int.MAX_VALUE,
    ): Pair<GnssRecords, List<DopplerEpoch>> {
        val gnss = readGnssRecords(session)
        val store = GpsEphemerisStore()
        for ((record, clock) in gnss.navMessagesWithClock) {
            val time = GpsTime.fromClock(clock) ?: continue
            store.offer(record, time)
        }
        if (ephemerisFile != null) {
            for (ephemeris in RinexNav.read(ephemerisFile).ephemerides) store.put(ephemeris)
        }
        return gnss to solveEpochs(gnss, store, every, maxEpochs)
    }

    internal fun solveEpochs(
        gnss: GnssRecords,
        store: GpsEphemerisStore,
        every: Int,
        maxEpochs: Int,
    ): List<DopplerEpoch> {
        val clocksByEpoch = gnss.clocks.associateBy { it.tNanos }
        val out = mutableListOf<DopplerEpoch>()
        var index = 0
        for ((tNanos, measurements) in gnss.measurementsByEpoch) {
            if (out.size >= maxEpochs) break
            if (index++ % every != 0) continue
            val clock = clocksByEpoch[tNanos] ?: continue
            val time = GpsTime.fromClock(clock) ?: continue
            val anchor = nearestFix(gnss.fixes, tNanos) ?: continue

            val observations = measurements.mapNotNull { measurement ->
                if (measurement.constellation != GpsLnavDecoder.CONSTELLATION_GPS) return@mapNotNull null
                val ephemeris = store.bestFor(measurement.svid, time) ?: return@mapNotNull null
                DopplerObservation(
                    svid = measurement.svid,
                    pseudorangeRateMps = measurement.pseudorangeRateMps,
                    uncertaintyMps = measurement.pseudorangeRateUncertaintyMps.toDouble(),
                    ephemeris = ephemeris,
                    cn0DbHz = measurement.cn0DbHz,
                )
            }
            out += DopplerVelocitySolver.solve(
                tNanos = tNanos,
                time = time,
                receiverPosition = GeoPoint(anchor.latDeg, anchor.lonDeg, anchor.altM),
                observations = observations,
            )
        }
        return out
    }

    /**
     * The vendor fix nearest in time, which is the coarse anchor of ADR 0018.
     *
     * Nearest rather than interpolated, and the reason is the error budget rather than
     * laziness: a second of fix age moves the receiver by at most 60 m, which moves the
     * line of sight by 3 microradians, which is 0.01 m/s. Interpolating would be free
     * and would also be pretending the position matters more than it does.
     */
    private fun nearestFix(fixes: List<LogRecord.GnssFix>, tNanos: Long): LogRecord.GnssFix? {
        if (fixes.isEmpty()) return null
        var best = fixes[0]
        var bestGap = abs(fixes[0].tNanos - tNanos)
        for (fix in fixes) {
            val gap = abs(fix.tNanos - tNanos)
            if (gap < bestGap) {
                bestGap = gap
                best = fix
            }
        }
        return best
    }

    // ---------------------------------------------------------------------------------
    // Reporting
    // ---------------------------------------------------------------------------------

    private fun report(
        file: File,
        gnss: GnssRecords,
        store: GpsEphemerisStore,
        epochs: List<DopplerEpoch>,
        externalSource: String?,
        externalAsked: Boolean,
    ) {
        println("=".repeat(LINE))
        println("  ${file.name}   raw-Doppler velocity")
        println("=".repeat(LINE))
        println()

        println("EPHEMERIS")
        if (gnss.navMessages.isEmpty()) {
            println(
                "  in the log            none (log format v${gnss.formatVersion}; " +
                    "navigation messages arrived in v4)",
            )
        } else {
            val counts = store.counts
            println("  in the log            ${gnss.navMessages.size} navigation messages")
            println(
                "    framed as GPS       ${counts.bySubframeId.drop(1).sum()}" +
                    "   (sf1 ${counts.bySubframeId[1]}, sf2 ${counts.bySubframeId[2]}, " +
                    "sf3 ${counts.bySubframeId[3]}, sf4 ${counts.bySubframeId[4]}, " +
                    "sf5 ${counts.bySubframeId[5]})",
            )
            println(
                "    convention          " +
                    if (counts.byConvention.isEmpty()) {
                        "(none framed)"
                    } else {
                        counts.byConvention.entries.joinToString(", ") { "${it.key} x${it.value}" }
                    },
            )
            println(
                "    wrong message type  ${counts.wrongType}, wrong length " +
                    "${counts.wrongLength}, no preamble ${counts.notASubframe}",
            )
            println(
                "    receiver lost a word ${counts.unrecoverableWord}   " +
                    "(handed over as a 0x_BADC0DE sentinel; the receiver's loss, not ours)",
            )
            println(
                "    parity did not hold ${counts.parityFailed}" +
                    if (counts.parityFailed > 0 &&
                        counts.parityFailed >= counts.bySubframeId.drop(1).sum()
                    ) {
                        "   <-- MORE FAILURES THAN SUCCESSES. The framing is wrong; see" +
                            " GpsSubframe and GpsSubframeRealDataTest."
                    } else {
                        ""
                    },
            )
            println("    element sets built  ${counts.setsCompleted}, inconsistent ${counts.setsInconsistent}")
        }
        if (externalSource != null) {
            println("  from a file           $externalSource")
            println(
                "    NOTE                this is a third party's decode of the same " +
                    "broadcast, fetched after",
            )
            println(
                "                        the ride. It exercises the orbit model and the " +
                    "solve. It does NOT",
            )
            println(
                "                        exercise the on-device path: no subframe here " +
                    "was framed or decoded.",
            )
        } else if (gnss.navMessages.isEmpty()) {
            println()
            println("  Nothing to solve with. Either record a v4 log, or pass --ephemeris <nav.rnx>.")
            if (!externalAsked) return
        }
        println("  satellites held       ${store.satellites().sorted()}")
        println()

        if (epochs.isEmpty()) {
            println("No epoch had a receiver clock and a vendor fix to anchor it. Nothing solved.")
            return
        }

        println("EPOCHS")
        val solved = epochs.filter { it.isSolved }
        println("  measurement epochs    ${epochs.size}")
        println(
            "  solved                ${solved.size}" +
                "   (${percent(solved.size, epochs.size)})",
        )
        val bySuppression = epochs.mapNotNull { it.suppression }.groupingBy { it }.eachCount()
        for (reason in DopplerSuppression.entries) {
            val count = bySuppression[reason] ?: continue
            println(
                "    ${reason.name.lowercase(Locale.ROOT).replace('_', ' ').padEnd(24)}" +
                    "$count   ${reason.detail}",
            )
        }
        val offered = epochs.sumOf { it.observationsOffered }
        val used = epochs.sumOf { it.observationsUsed }
        val noSigma = epochs.sumOf { it.observationsWithoutUsableUncertainty }
        println()
        println("  GPS measurements offered  $offered")
        println(
            "  used                      $used" +
                "   (${format(used.toDouble() / epochs.size, 2)} per epoch)",
        )
        println(
            "  no usable uncertainty     $noSigma   (${percent(noSigma, offered)}) " +
                "— above ${format(DopplerVelocitySolver.MAX_USABLE_RATE_UNCERTAINTY_MPS, 1)} m/s, " +
                "so not counted",
        )
        println()

        if (solved.isEmpty()) {
            println("Nothing solved, so there is no speed and no distance to compare.")
            return
        }

        println("RESIDUALS AND GEOMETRY   (over the ${solved.size} solved epochs)")
        printQuantiles("  normalised residual RMS", solved.map { it.normalisedResidualRms })
        printQuantiles("  residual RMS, m/s     ", solved.map { it.residualRmsMps })
        printQuantiles("  velocity DOP          ", solved.map { it.velocityDop })
        printQuantiles("  clock drift, m/s      ", solved.map { it.clockDriftMps })
        println(
            "  A normalised residual RMS near 1 means the receiver's own stated Doppler",
        )
        println(
            "  accuracies are honest. Far above 1 and either they are optimistic or the",
        )
        println("  model is wrong; far below and they are pessimistic and the gate is loose.")
        println()

        println("SPEED")
        printQuantiles(
            "  raw Doppler, m/s      ",
            solved.mapNotNull { (it.groundSpeedMps as? Metric.Known)?.value },
        )
        printQuantiles(
            "  its uncertainty, m/s  ",
            solved.mapNotNull { (it.groundSpeedMps as? Metric.Known)?.uncertainty },
        )
        println()

        printDistances(file, gnss, solved)

        println()
        println("-".repeat(LINE))
        println("  NOT VALIDATED. No fixture has ever compared a raw-Doppler speed from this")
        println("  code against a reference at a track, so every number above is a diagnostic")
        println("  and none of it is fit to show a rider (handbook/decisions/0008).")
        println("-".repeat(LINE))
    }

    private fun printDistances(file: File, gnss: GnssRecords, solved: List<DopplerEpoch>) {
        // The vendor side comes from the **ingested** session, not from the raw fix
        // records, and the distances come from PathLength. Both matter. Ingest drops the
        // fixes the pipeline does not trust — including, since log v3, the ones whose
        // speed the receiver never reported and which arrive as NaN — so comparing
        // against raw records would be comparing against fixes the product itself
        // discards. And PathLength is the one definition of distance in this project
        // (its own KDoc says why); a chord computed here instead would be a second one,
        // and the two would disagree about a standstill.
        val records = LogReader.open(file).use { it.records().toList() }
        val session = SessionIngest.ingest(records.asSequence(), FixProvider.GNSS)
        val samples = session.fixes

        var chord = 0.0
        var vendorDoppler = 0.0
        var sessionSeconds = 0.0
        for (i in 1 until samples.size) {
            chord += PathLength.between(samples[i - 1], samples[i])
            vendorDoppler += PathLength.dopplerBetween(samples[i - 1], samples[i])
            sessionSeconds += (samples[i].tNanos - samples[i - 1].tNanos) / 1e9
        }

        println("SPEED, PAIRED WITH THE VENDOR FIX ON THE SAME EPOCHS")
        val pairs = solved.mapNotNull { epoch ->
            val ours = (epoch.groundSpeedMps as? Metric.Known)?.value ?: return@mapNotNull null
            val sample = nearestSample(samples, epoch.tNanos) ?: return@mapNotNull null
            ours to sample.speedMps
        }
        if (pairs.isEmpty()) {
            println("  no solved epoch had a usable vendor fix beside it")
        } else {
            printQuantiles("  raw Doppler, m/s      ", pairs.map { it.first })
            printQuantiles("  vendor fix, m/s       ", pairs.map { it.second })
            val moving = pairs.filter { it.second > PathLength.STANDSTILL_SPEED_MPS }
            if (moving.isNotEmpty()) {
                printQuantiles("  ratio while moving    ", moving.map { it.first / it.second })
                println(
                    "  Over ${moving.size} epochs where the vendor said the motorcycle was moving.",
                )
                println(
                    "  The median is the one to read: the ratio's denominator can be small, so",
                )
                println("  its upper tail says more about slow epochs than about the channel.")
            }
        }
        println()

        // Ours: integrate the solved speed across consecutive solved epochs, and measure
        // the vendor's two ways over the *same* intervals so the three cover the same
        // riding. A gap is left a gap — nothing is interpolated across a suppressed
        // epoch, because the point of suppressing it was that we do not know.
        var ourDistance = 0.0
        var ourVariance = 0.0
        var vendorOverSameIntervals = 0.0
        var chordOverSameIntervals = 0.0
        var secondsIntegrated = 0.0
        var integrated = 0
        var skipped = 0
        for (i in 1 until solved.size) {
            val a = solved[i - 1]
            val b = solved[i]
            val dt = (b.tNanos - a.tNanos) / 1e9
            if (dt <= 0.0 || dt > MAX_INTEGRATION_GAP_SECONDS) {
                skipped++
                continue
            }
            val sa = a.groundSpeedMps as? Metric.Known ?: continue
            val sb = b.groundSpeedMps as? Metric.Known ?: continue
            val fa = nearestSample(samples, a.tNanos)
            val fb = nearestSample(samples, b.tNanos)
            if (fa == null || fb == null || fa.tNanos == fb.tNanos) {
                skipped++
                continue
            }
            ourDistance += (sa.value + sb.value) / 2.0 * dt
            val step = (sa.uncertainty + sb.uncertainty) / 2.0 * dt
            ourVariance += step * step
            secondsIntegrated += dt
            integrated++
            vendorOverSameIntervals += PathLength.dopplerBetween(fa, fb)
            chordOverSameIntervals += PathLength.between(fa, fb)
        }

        println("DISTANCE")
        println("  Over the whole session (${format(sessionSeconds, 0)} s of usable fixes):")
        println(
            "    vendor chord        ${format(chord, 1)} m   " +
                "(${samples.size} usable fixes, what the product ships today)",
        )
        println("    vendor Doppler      ${format(vendorDoppler, 1)} m   (integrating the fix speed)")
        println()
        println(
            "  Over only the ${format(secondsIntegrated, 0)} s this solve covers " +
                "($integrated intervals, $skipped gaps left as gaps):",
        )
        println(
            "    raw Doppler         ${format(ourDistance, 1)} m " +
                "+/- ${format(sqrt(ourVariance), 1)}",
        )
        println("    vendor Doppler      ${format(vendorOverSameIntervals, 1)} m")
        println("    vendor chord        ${format(chordOverSameIntervals, 1)} m")
        if (vendorOverSameIntervals > 0.0 && chordOverSameIntervals > 0.0) {
            println()
            println(
                "    raw Doppler / vendor Doppler   ${format(ourDistance / vendorOverSameIntervals, 3)}",
            )
            println(
                "    raw Doppler / vendor chord     ${format(ourDistance / chordOverSameIntervals, 3)}",
            )
            println(
                "  Only these three are comparable. The whole-session figures above cover",
            )
            println(
                "  ${format(sessionSeconds, 0)} s and this solve covers " +
                    "${format(secondsIntegrated, 0)} s, so dividing one by the other would",
            )
            println("  measure how many epochs solved and nothing about distance.")
            if (secondsIntegrated < 0.5 * sessionSeconds) {
                println()
                println(
                    "  COVERAGE IS ${format(100.0 * secondsIntegrated / sessionSeconds, 0)} % " +
                        "OF THE SESSION. These ratios are a sample of $integrated intervals",
                )
                println(
                    "  chosen by satellite availability, not by anything about the riding, so",
                )
                println("  they do not extrapolate to the session's distance.")
            }
        }
    }

    /**
     * The nearest **ingested** fix to [tNanos], which is the coarse anchor of ADR 0018.
     *
     * Nearest rather than interpolated, and the reason is the error budget rather than
     * laziness: a second of fix age moves the receiver by at most 60 m, which moves the
     * line of sight by 3 microradians, which is 0.01 m/s.
     */
    private fun nearestSample(
        samples: List<com.trackdaybuddy.core.session.FixSample>,
        tNanos: Long,
    ): com.trackdaybuddy.core.session.FixSample? {
        if (samples.isEmpty()) return null
        var best = samples[0]
        var bestGap = abs(samples[0].tNanos - tNanos)
        for (sample in samples) {
            val gap = abs(sample.tNanos - tNanos)
            if (gap < bestGap) {
                bestGap = gap
                best = sample
            }
        }
        return best
    }

    private fun printCsv(epochs: List<DopplerEpoch>) {
        println(
            "tNanos,gpsWeek,gpsTow,used,noSigma,speedMps,speedSigmaMps," +
                "eastMps,northMps,upMps,clockDriftMps,residualRmsMps," +
                "normalisedResidualRms,velocityDop,suppression",
        )
        for (epoch in epochs) {
            val speed = epoch.groundSpeedMps as? Metric.Known
            val v = epoch.velocityEnuMps
            println(
                listOf(
                    epoch.tNanos,
                    epoch.time.weekNumber,
                    format(epoch.time.towSeconds, 3),
                    epoch.observationsUsed,
                    epoch.observationsWithoutUsableUncertainty,
                    speed?.let { format(it.value, 4) } ?: "",
                    speed?.let { format(it.uncertainty, 4) } ?: "",
                    v?.let { format(it.x, 4) } ?: "",
                    v?.let { format(it.y, 4) } ?: "",
                    v?.let { format(it.z, 4) } ?: "",
                    format(epoch.clockDriftMps, 3),
                    format(epoch.residualRmsMps, 4),
                    format(epoch.normalisedResidualRms, 4),
                    format(epoch.velocityDop, 3),
                    epoch.suppression?.name ?: "",
                ).joinToString(","),
            )
        }
    }

    private fun printQuantiles(label: String, values: List<Double>) {
        val clean = values.filter { it.isFinite() }.sorted()
        if (clean.isEmpty()) {
            println("$label  (none)")
            return
        }
        fun at(fraction: Double) = clean[(fraction * (clean.size - 1)).toInt()]
        println(
            "$label  p10 ${format(at(0.1), 3)}   median ${format(at(0.5), 3)}   " +
                "p90 ${format(at(0.9), 3)}   max ${format(clean.last(), 3)}",
        )
    }

    private fun percent(part: Int, whole: Int): String =
        if (whole == 0) "n/a" else "${format(100.0 * part / whole, 1)} %"

    private fun format(value: Double, decimals: Int): String =
        if (!value.isFinite()) "n/a" else String.format(Locale.ROOT, "%.${decimals}f", value)

    /**
     * Beyond this, two solved epochs are not consecutive and the trapezoid between them
     * is an invention. One and a half seconds at a nominal 1 Hz: enough to ride out
     * ordinary jitter, not enough to bridge a dropped epoch.
     */
    private const val MAX_INTEGRATION_GAP_SECONDS = 1.5
}
