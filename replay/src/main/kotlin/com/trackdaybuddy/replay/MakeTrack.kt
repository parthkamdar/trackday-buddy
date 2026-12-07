package com.trackdaybuddy.replay

import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.core.lap.LapDetector
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.StartFinishPlacement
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
 * handbook/10-product-spec.html §2.5 unchanged — an inferred start/finish produces lap times
 * that look reasonable and are measured from the wrong place. What is derived is the
 * things a rider has no way to judge: which way the line faces, and how wide it has to be.
 */
internal object MakeTrack {

    fun run(args: List<String>): Int {
        val parsed = Args.parse(args, valued = setOf("--at", "--at-seconds", "--width", "--name"))
        val path = parsed.first()
        if (path == null) {
            System.err.println("make-track needs a path to a .tdblog file")
            return 2
        }
        val file = File(path)
        if (!file.isFile) {
            System.err.println("not a file: $path")
            return 2
        }

        val at = parsed.value("--at")
        val atSeconds = parsed.double("--at-seconds")
        if (at == null && atSeconds == null) {
            System.err.println(
                "make-track needs to be told where the line goes:\n" +
                    "  --at <lat>,<lon>      a point on the loop (right-click it in Google Maps)\n" +
                    "  --at-seconds <t>      or a moment in the session, seconds from the start\n" +
                    "We do not infer a start/finish — a wrong guess gives plausible lap times\n" +
                    "measured from the wrong place (handbook/10 §2.5).",
            )
            return 2
        }

        val session = LogReader.open(file).use { SessionIngest.ingest(it.records()) }
        val fixes = session.usableFixes
        if (fixes.size < 10) {
            System.err.println("only ${fixes.size} usable fixes — nothing to build a track on")
            return 1
        }

        // The placing, the derivation and the self-check all live in :core, so a line
        // placed here and a line placed on the phone are the same line.
        val explicitWidth = parsed.double("--width")
        val placement = if (at != null) {
            val point = parsePoint(at) ?: run {
                System.err.println("could not read '--at $at' as <lat>,<lon>")
                return 2
            }
            StartFinishPlacement.at(session, point, explicitWidth)
        } else {
            StartFinishPlacement.atSeconds(session, atSeconds!!, explicitWidth)
        }
        if (placement == null) {
            System.err.println("the bike was not moving near that point — pick a spot on the loop, not the pit lane")
            return 1
        }

        val name = parsed.value("--name") ?: "Loop from ${file.nameWithoutExtension}"
        val track = TrackDefinition(
            id = slug(name),
            name = name,
            source = TrackSource.MANUAL,
            sourceDetail = "start/finish placed by hand on ${file.name}",
            startFinish = placement.line,
            notes = "Placed from a recorded ride. Not a surveyed circuit — a test loop.",
        )

        val out = File(parsed.positional.getOrNull(1) ?: "${file.nameWithoutExtension}.tdbtrack")
        out.writeText(track.toJson())

        print(report(track, placement, explicitWidth != null, out, session))

        // The only check that matters is whether the line you just placed actually times
        // the ride you placed it from. Writing the file and leaving the rider to discover
        // otherwise would make this a worse tool than no tool.
        return selfCheck(session, track, out)
    }

    /**
     * Direction of travel at the anchor, from the ground covered rather than the
     * receiver's heading.
     */
    private fun report(
        track: TrackDefinition,
        placement: StartFinishPlacement.Placement,
        widthWasGiven: Boolean,
        out: File,
        session: Session,
    ): String = buildString {
        val line = placement.line
        appendLine()
        appendLine("WROTE ${out.path}")
        appendLine("  track            ${track.name}")
        appendLine(
            "  start/finish     %.6f, %.6f".format(Locale.ROOT, line.centerLatDeg, line.centerLonDeg),
        )
        appendLine("  facing           ${fmt(line.bearingDeg ?: 0.0, 0)} deg, one-way")
        appendLine("  width            ${fmt(line.widthM, 0)} m")
        if (widthWasGiven) {
            appendLine("                   as given")
        } else {
            appendLine(
                "                   derived: ${fmt(placement.medianAccuracyM, 0)} m median " +
                    "reported accuracy x ${StartFinishPlacement.GATE_SIGMAS}, clamped to " +
                    "${StartFinishPlacement.MIN_GATE_M.toInt()}-${StartFinishPlacement.MAX_GATE_M.toInt()} m",
            )
        }
        for (warning in placement.warnings) {
            appendLine()
            appendLine("  $warning")
        }
        appendLine()
        appendLine("  from ${session.usableFixes.size} usable fixes over ${fmt(session.durationSeconds, 0)} s")
    }

    /** Times the ride the line was placed from, and says plainly whether it worked. */
    private fun selfCheck(session: Session, track: TrackDefinition, out: File): Int {
        val line = track.startFinish!!
        val check = StartFinishPlacement.verify(session, line)
        val result = LapDetector.detect(session, line)

        println()
        println("CHECK — timing the ride this line came from")
        if (check.verdict == StartFinishPlacement.Verdict.NO_LAPS) {
            println("  no laps, from ${result.crossings.size} crossing(s).")
            println("  ${check.verdict.riderFacing}.")
            println("  Draw it: tdb map <session> --track ${out.path} --satellite --out loop.svg")
            return 1
        }

        println("  ${check.lapCount} lap(s), median ${fmt(check.medianDistanceM, 0)} m")
        for (lap in result.laps) {
            println("    lap %2d  %8.3f s  %6.0f m".format(lap.index, lap.durationSeconds, lap.distanceM))
        }
        check.lapTimeSigmaSeconds?.let {
            println("  spread   sigma ${fmt(it, 3)} s over ${check.cleanLapCount} clean laps")
        }
        if (check.isGood) return 0

        println()
        println("  ${check.verdict.riderFacing}.")
        if (check.distanceSpread > StartFinishPlacement.DISTANCE_SPREAD_WARN) {
            println("  Lap distances disagree by ${fmt(check.distanceSpread * 100, 0)}%.")
        }

        val better = check.betterWidth ?: StartFinishPlacement.suggestWidth(session, line)
        if (better == null) {
            println()
            println("  No width between 20 and 120 m times this loop consistently.")
            println("  The line is probably in the wrong place. Draw it and look:")
            println("    tdb map <session> --track ${out.path} --satellite --out loop.svg")
            return 1
        }
        println()
        println("  ${better.laps} laps, consistently, at ${fmt(better.fromM, 0)}-${fmt(better.toM, 0)} m.")
        println("  Run it again with --width ${fmt(better.widthM, 0)}.")
        return 1
    }

    private fun parsePoint(text: String): GeoPoint? {
        val parts = text.split(',').map { it.trim() }
        if (parts.size != 2) return null
        val lat = parts[0].toDoubleOrNull() ?: return null
        val lon = parts[1].toDoubleOrNull() ?: return null
        if (abs(lat) > 90 || abs(lon) > 180) return null
        return GeoPoint(lat, lon)
    }

    private fun slug(name: String): String =
        name.lowercase().replace(Regex("[^a-z0-9]+"), "-").trim('-').ifEmpty { "loop" }

    private fun fmt(v: Double, dp: Int): String = String.format(Locale.ROOT, "%.${dp}f", v)
}
