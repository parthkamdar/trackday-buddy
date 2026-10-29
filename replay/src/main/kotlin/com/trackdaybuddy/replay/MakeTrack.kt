package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackSource
import java.io.File
import java.util.Locale
import kotlin.math.abs
import kotlin.math.atan2
import kotlin.math.sqrt

/**
 * Turns a loop you have ridden into a track file with a start/finish line on it.
 *
 * The product's two track-creation paths both assume a circuit: import one, or learn one
 * from laps. Neither helps you test lap detection on a roundabout at 11 p.m., and a trip
 * to a real track is a half-day — so the thing that most needs frequent testing was the
 * thing hardest to test. This closes that: ride any closed loop, point at one spot on it,
 * get a timing line.
 *
 * **It does not guess where the line goes.** The rider says where, which is
 * docs/10-product-spec.md §2.5 unchanged — an inferred start/finish produces lap times
 * that look reasonable and are measured from the wrong place. What is derived is the
 * things a rider has no way to judge: which way the line faces, and how wide it has to be.
 */
internal object MakeTrack {

    /**
     * Gate half-width as a multiple of the receiver's own reported position accuracy.
     *
     * From the measurement in docs/STATUS.md: at the 8 m accuracy the Note 10 reports
     * while moving, gates below ~30 m start missing crossings and merging laps. Five
     * sigmas of the session's own median puts 8 m at 40 m wide, which is the middle of
     * the window that detected 7 of 7 laps at every noise level tested.
     */
    private const val GATE_SIGMAS = 5.0

    /** Narrower than this and the line is inside the noise whatever the track is like. */
    private const val MIN_GATE_M = 25.0

    /** Wider than this and a gate starts catching the loop somewhere else. */
    private const val MAX_GATE_M = 60.0

    /**
     * How far either side of the anchor the direction of travel is measured over.
     *
     * Not one fix's reported bearing: heading accuracy was a 10 deg median on this
     * receiver, and a gate 10 deg out is a gate that misses. A chord over several
     * seconds of travel averages that down, at the cost of cutting a corner if the
     * anchor sits in one — which is why the spread is reported rather than hidden.
     */
    private const val BEARING_WINDOW_SECONDS = 2.5

    /** The range searched when the derived width does not work out. */
    private const val SWEEP_FROM_M = 20
    private const val SWEEP_TO_M = 120
    private const val SWEEP_STEP_M = 5

    /** Lap distances varying by more than this suggest the gate is catching two places. */
    private const val DISTANCE_SPREAD_WARN = 0.10

    fun run(args: List<String>): Int {
        val positional = args.filterIndexed { i, a ->
            !a.startsWith("--") && (i == 0 || !args[i - 1].startsWith("--"))
        }
        val path = positional.firstOrNull()
        if (path == null) {
            System.err.println("make-track needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val at = flag(args, "--at")
        val atSeconds = flag(args, "--at-seconds")?.toDoubleOrNull()
        if (at == null && atSeconds == null) {
            System.err.println(
                "make-track needs to be told where the line goes:\n" +
                    "  --at <lat>,<lon>      a point on the loop (right-click it in Google Maps)\n" +
                    "  --at-seconds <t>      or a moment in the session, seconds from the start\n" +
                    "We do not infer a start/finish — a wrong guess gives plausible lap times\n" +
                    "measured from the wrong place (docs/10 §2.5).",
            )
            return 2
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val fixes = session.usableFixes
        if (fixes.size < 10) {
            System.err.println("only ${fixes.size} usable fixes — nothing to build a track on")
            return 1
        }

        val anchor = if (at != null) {
            val point = parsePoint(at) ?: run {
                System.err.println("could not read '--at $at' as <lat>,<lon>")
                return 2
            }
            nearestInSpace(session, fixes, point)
        } else {
            nearestInTime(fixes, atSeconds!!)
        }

        val bearing = travelDirection(fixes, anchor)
        if (bearing == null) {
            System.err.println("the bike was not moving near that point — pick a spot on the loop, not the pit lane")
            return 1
        }

        val medianAccuracy = fixes.map { it.horizontalAccuracyM }.sorted()[fixes.size / 2]
        val width = flag(args, "--width")?.toDoubleOrNull()
            ?: (medianAccuracy * GATE_SIGMAS).coerceIn(MIN_GATE_M, MAX_GATE_M)

        val name = flag(args, "--name") ?: "Loop from ${file.nameWithoutExtension}"
        val anchorFix = fixes[anchor]

        val track = TrackDefinition(
            id = slug(name),
            name = name,
            source = TrackSource.MANUAL,
            sourceDetail = "start/finish placed by hand on ${file.name}",
            startFinish = TrackLine(
                name = "start/finish",
                centerLatDeg = anchorFix.geo.latDeg,
                centerLonDeg = anchorFix.geo.lonDeg,
                bearingDeg = bearing.degrees,
                widthM = width,
                uniDirectional = true,
            ),
            notes = "Placed from a recorded ride. Not a surveyed circuit — a test loop.",
        )

        val out = File(positional.getOrNull(1) ?: "${file.nameWithoutExtension}.tdbtrack")
        out.writeText(track.toJson())

        print(report(track, bearing, medianAccuracy, width, args, out, session))

        // The only check that matters is whether the line you just placed actually times
        // the ride you placed it from. Writing the file and leaving the rider to discover
        // otherwise would make this a worse tool than no tool.
        return selfCheck(session, track, out)
    }

    /**
     * Direction of travel at the anchor, from the ground covered rather than the
     * receiver's heading.
     */
    private fun travelDirection(fixes: List<FixSample>, anchor: Int): Bearing? {
        val t = fixes[anchor].tNanos
        val window = (BEARING_WINDOW_SECONDS * 1e9).toLong()
        val before = fixes.lastOrNull { it.tNanos <= t - window } ?: fixes.first()
        val after = fixes.firstOrNull { it.tNanos >= t + window } ?: fixes.last()
        val delta = after.enu - before.enu
        if (delta.horizontalNorm < 1.0) return null

        val chord = (Math.toDegrees(atan2(delta.x, delta.y)) + 360.0) % 360.0

        // The receiver's own heading over the same stretch, as a second opinion. A large
        // disagreement means the anchor sits in a corner and the chord is cutting it.
        val reported = fixes
            .filter { it.tNanos in (t - window)..(t + window) && it.bearingAccuracyDeg >= 0 }
            .map { it.bearingDeg }
        val disagreement = reported
            .map { abs(((it - chord + 540.0) % 360.0) - 180.0) }
            .maxOrNull()

        return Bearing(chord, disagreement, reported.size)
    }

    private data class Bearing(
        val degrees: Double,
        /** Worst gap between the chord and a reported heading in the window, degrees. */
        val worstDisagreementDeg: Double?,
        val samples: Int,
    )

    private fun nearestInSpace(session: Session, fixes: List<FixSample>, point: GeoPoint): Int {
        val target = session.frame.toEnu(point)
        return fixes.indices.minByOrNull { (fixes[it].enu - target).horizontalNorm }!!
    }

    private fun nearestInTime(fixes: List<FixSample>, seconds: Double): Int {
        val t = fixes.first().tNanos + (seconds * 1e9).toLong()
        return fixes.indices.minByOrNull { abs(fixes[it].tNanos - t) }!!
    }

    private fun report(
        track: TrackDefinition,
        bearing: Bearing,
        medianAccuracy: Double,
        width: Double,
        args: List<String>,
        out: File,
        session: Session,
    ): String = buildString {
        val line = track.startFinish!!
        appendLine()
        appendLine("WROTE ${out.path}")
        appendLine("  track            ${track.name}")
        appendLine(
            "  start/finish     %.6f, %.6f".format(Locale.ROOT, line.centerLatDeg, line.centerLonDeg),
        )
        appendLine("  facing           ${fmt(bearing.degrees, 0)} deg, one-way")
        appendLine("  width            ${fmt(width, 0)} m")
        if (flag(args, "--width") == null) {
            appendLine(
                "                   derived: ${fmt(medianAccuracy, 0)} m median reported accuracy " +
                    "x $GATE_SIGMAS, clamped to $MIN_GATE_M-$MAX_GATE_M m",
            )
        } else {
            appendLine("                   as given")
        }
        val disagreement = bearing.worstDisagreementDeg
        if (disagreement != null && disagreement > 30.0) {
            appendLine()
            appendLine("  CHECK THE DIRECTION. Over the ${fmt(BEARING_WINDOW_SECONDS * 2, 0)} s used to")
            appendLine("  measure it, the receiver's own heading differs from the path by up to")
            appendLine("  ${fmt(disagreement, 0)} deg — the anchor is probably inside a corner. Pick a point")
            appendLine("  on a straight part of the loop instead.")
        }
        appendLine()
        appendLine("  from ${session.usableFixes.size} usable fixes over ${fmt(session.durationSeconds, 0)} s")
    }

    /** Times the ride the line was placed from, and says plainly whether it worked. */
    private fun selfCheck(session: Session, track: TrackDefinition, out: File): Int {
        val result = LapDetector.detect(session, track.startFinish!!)
        println()
        println("CHECK — timing the ride this line came from")
        if (result.laps.isEmpty()) {
            println("  no laps, from ${result.crossings.size} crossing(s).")
            println("  Either the loop was ridden once, or the line is not where you meant it.")
            println("  Draw it: tdb map <session> --track ${out.path} --satellite --out loop.svg")
            return 1
        }

        val distances = result.laps.map { it.distanceM }
        val median = distances.sorted()[distances.size / 2]
        val spread = distances.maxOf { abs(it - median) } / median
        val times = result.cleanLaps.map { it.durationSeconds }

        println("  ${result.laps.size} lap(s), median ${fmt(median, 0)} m")
        for (lap in result.laps) {
            println("    lap %2d  %8.3f s  %6.0f m".format(lap.index, lap.durationSeconds, lap.distanceM))
        }
        if (times.size >= 2) {
            val mean = times.average()
            val sd = sqrt(times.sumOf { (it - mean) * (it - mean) } / (times.size - 1))
            println("  spread   sigma ${fmt(sd, 3)} s over ${times.size} clean laps")
        }
        if (spread <= DISTANCE_SPREAD_WARN) return 0

        // Both failures look the same in the spread and need opposite fixes, so say
        // which one this is rather than listing both and leaving the rider to guess.
        println()
        println("  LAP DISTANCES DISAGREE by ${fmt(spread * 100, 0)}%. On a loop ridden the same way")
        println("  every time they should not.")
        val tooLong = distances.count { it > median * 1.5 }
        val tooShort = distances.count { it < median * 0.7 }
        when {
            tooLong > 0 -> {
                println("  $tooLong lap(s) came out roughly double: a crossing was MISSED and two laps")
                println("  were counted as one. The gate is too narrow for the position noise here.")
            }
            tooShort > 0 -> {
                println("  $tooShort lap(s) came out roughly half: the gate is being crossed TWICE a lap,")
                println("  so it is wide enough to catch the loop somewhere else as well.")
            }
            else -> {
                println("  No lap is near double or half, so this is the ride rather than the line —")
                println("  a different route taken on one lap will do it. Draw it and look:")
                println("    tdb map <session> --track <track> --satellite --out loop.svg")
                return 1
            }
        }
        suggestWidth(session, track, out)
        return 1
    }

    /**
     * Finds a gate width that times this loop consistently, by trying them.
     *
     * The default width is derived from the receiver and that is the right default,
     * because a width fitted to one ride is a width that works on one ride. But when the
     * derived one fails, the rider needs a number rather than "try wider" — and the
     * session in hand can simply be re-timed at each candidate, which costs milliseconds
     * and beats any formula.
     */
    private fun suggestWidth(session: Session, track: TrackDefinition, out: File) {
        val line = track.startFinish!!

        // Consistency alone is not enough to judge a width by: a gate so narrow it sees
        // two crossings all session reports two beautifully consistent laps and has lost
        // most of the ride. So a candidate has to find the most laps anyone found *and*
        // keep them consistent.
        val tried = (SWEEP_FROM_M..SWEEP_TO_M step SWEEP_STEP_M).map { candidate ->
            val laps = LapDetector.detect(session, line.copy(widthM = candidate.toDouble())).laps
            val consistent = if (laps.size < 2) {
                false
            } else {
                val d = laps.map { it.distanceM }
                val mid = d.sorted()[d.size / 2]
                d.maxOf { abs(it - mid) } / mid <= DISTANCE_SPREAD_WARN
            }
            Candidate(candidate, laps.size, consistent)
        }
        val mostLaps = tried.filter { it.consistent }.maxOfOrNull { it.laps }
        println()
        if (mostLaps == null) {
            println("  No width between $SWEEP_FROM_M and $SWEEP_TO_M m times this loop consistently.")
            println("  The line is probably in the wrong place. Draw it and look:")
            println("    tdb map <session> --track ${out.path} --satellite --out loop.svg")
            return
        }

        // The unbroken run of widths that all work, not every width that happens to:
        // a width is only trustworthy if its neighbours work too, or it is a coincidence
        // of this one ride.
        val works = tried.map { it.consistent && it.laps == mostLaps }
        var from = tried.indexOfFirst { it.consistent && it.laps == mostLaps }
        var to = from
        while (from > 0 && works[from - 1]) from--
        while (to < works.size - 1 && works[to + 1]) to++
        val best = tried[(from + to) / 2].widthM

        println("  $mostLaps laps, consistently, at ${tried[from].widthM}-${tried[to].widthM} m.")
        println("  Run it again with --width $best.")
    }

    private data class Candidate(val widthM: Int, val laps: Int, val consistent: Boolean)

    private fun parsePoint(text: String): GeoPoint? {
        val parts = text.split(',').map { it.trim() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        if (abs(lat) > 90 || abs(lon) > 180) return null
        return GeoPoint(lat, lon)
    }

    private fun flag(args: List<String>, name: String): String? =
        args.indexOf(name).takeIf { it >= 0 }?.let { args.getOrNull(it + 1) }

    private fun slug(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "loop" }

    private fun fmt(v: Double, dp: Int): String = String.format(Locale.ROOT, "%.${dp}f", v)
}
