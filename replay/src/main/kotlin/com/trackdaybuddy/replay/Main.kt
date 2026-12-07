package com.trackdaybuddy.replay

import com.trackdaybuddy.core.session.SessionSummarizer
import com.trackdaybuddy.format.track.TrackDefinition
import java.io.File
import kotlin.system.exitProcess

/**
 * The desktop replay harness.
 *
 * This is how phases 1-5 get built: run the same `:core` code the phone runs, over a
 * recorded ride, in a loop measured in seconds (handbook/11-engineering.html §1). For Phase 0
 * it answers one question — did the capture actually produce what we think it did.
 */
private const val USAGE = """
tdb - trackday-buddy replay harness

usage:
  tdb inspect <session.tdblog>    summarise a raw session log
  tdb fixes   <session.tdblog>    dump the GNSS fixes as CSV, for diagnosis
                                  [--provider gps|fused|gps-legacy]  default: every
                                                 stream, each row saying which
  tdb imu     <session.tdblog>    dump accel and gyro as CSV   [--every N]
  tdb laps    <session.tdblog>    ingest and time laps   --track <t.tdbtrack>
  tdb compare <session.tdblog>    our lap times against another system's
                                  --track <t.tdbtrack> --reference <export.csv>
  tdb versus  <a.tdblog> <b.tdblog>
                                  two of our own logs of one ride, side by side -
                                  usually one phone each. Whole-session totals only
                                  [--provider gps|fused|gps-legacy]  default gps
  tdb map     <session.tdblog>    draw the ridden trajectory as SVG
                                  [--track <t.tdbtrack>] [--out <map.svg>]
                                  [--overlay <b.tdblog>]  draw a second ride over the
                                                 first, in its own colour
                                  [--provider gps|fused|gps-legacy]  default gps; a v3
                                                 log holds one stream per provider and
                                                 only one of them is drawn
                                  [--satellite]  Mapbox backdrop; needs MAPBOX_TOKEN
                                                 or a .mapbox-token file
  tdb synth   <out.tdblog> [opts] write a synthetic log (plumbing tests only)
                                  --laps N  --gnss-gap  --drop-samples  --truncate
                                  [--gap-at <seconds>]  put the outage exactly there,
                                                 so what it costs can be measured
                                  --track <t.tdbtrack>  ride a real centreline
                                  [--hz N] [--noise <metres>]
  tdb import-track <in.rcz> [out.tdbtrack] [--start-finish "<line name>"]
                                  convert a RaceChrono track share to .tdbtrack
  tdb import-osm <lat>,<lon> [out.tdbtrack] [--radius <m>] [--name <name>]
                                  pull a circuit outline from OpenStreetMap
  tdb make-track <session.tdblog> [out.tdbtrack]
                                  place a start/finish on a loop you have ridden
                                  --at <lat>,<lon> | --at-seconds <t>
                                  [--name "<name>"] [--width <m>]
  tdb doppler <session.tdblog>    our own velocity from raw Doppler, against the
                                  vendor engine's, on the same ride
                                  [--ephemeris <nav.rnx[.gz]>]  broadcast nav from
                                      outside the log: a diagnostic, not the product path
                                  [--csv] [--every N] [--max-epochs N]
  tdb providers <session.tdblog>  GPS_PROVIDER against FUSED_PROVIDER, same ride,
                                  same pipeline. Needs a log recorded by a v3 build
  tdb ride    <session.tdblog>    what a ride contained: distance, top speed, braking.
                                  No track and no laps needed, so it works on a commute
  tdb debrief <session.tdblog>    three things and the session card
                                  --track <t.tdbtrack>
  tdb corners <session.tdblog>    the corner x lap table  --track <t.tdbtrack>
                                  every metric is suppressed until a fixture validates it
  tdb track   <file.tdbtrack>     corners, straights and sectors, from the centreline
                                  [--sectors N]
  tdb export  <session.tdblog>    CSV or Racelogic VBO, for any other tool
                                  --format csv|vbo [--track <t.tdbtrack>] [-o <out>]
  tdb help

"""

public fun main(args: Array<String>) {
    if (args.isEmpty()) {
        println(USAGE.trim())
        exitProcess(2)
    }
    when (val command = args[0]) {
        "inspect" -> exitProcess(inspect(args.drop(1)))
        "fixes" -> exitProcess(Fixes.run(args.drop(1)))
        "imu" -> exitProcess(Imu.run(args.drop(1)))
        "laps" -> exitProcess(Laps.run(args.drop(1)))
        "compare" -> exitProcess(Compare.run(args.drop(1)))
        "versus" -> exitProcess(Versus.run(args.drop(1)))
        "map" -> exitProcess(MapSvg.run(args.drop(1)))
        "synth" -> exitProcess(synth(args.drop(1)))
        "import-track" -> exitProcess(ImportTrack.run(args.drop(1)))
        "import-osm" -> exitProcess(ImportOsm.run(args.drop(1)))
        "make-track" -> exitProcess(MakeTrack.run(args.drop(1)))
        "ride" -> exitProcess(RideReport.run(args.drop(1)))
        "doppler" -> exitProcess(Doppler.run(args.drop(1)))
        "providers" -> exitProcess(Providers.run(args.drop(1)))
        "debrief" -> exitProcess(DebriefReport.run(args.drop(1)))
        "corners" -> exitProcess(Corners.run(args.drop(1)))
        "track" -> exitProcess(TrackReport.run(args.drop(1)))
        "export" -> exitProcess(Export.run(args.drop(1)))
        "help", "--help", "-h" -> {
            println(USAGE.trim())
            exitProcess(0)
        }
        else -> {
            System.err.println("unknown command: $command")
            println(USAGE.trim())
            exitProcess(2)
        }
    }
}

private fun inspect(args: List<String>): Int {
    val path = args.firstOrNull()
    if (path == null) {
        System.err.println("inspect needs a path to a .tdblog file")
        return 2
    }
    val file = File(path)
    if (!file.isFile) {
        System.err.println("not a file: $path")
        return 2
    }

    val summary = try {
        SessionSummarizer.summarize(file)
    } catch (e: Exception) {
        System.err.println("could not read $path: ${e.message}")
        return 1
    }

    print(SummaryReport.render(summary, file))

    // Exit non-zero when the session is not clean, so CI and scripts can gate on it.
    return if (summary.integrity.isClean) 0 else 1
}

private fun synth(args: List<String>): Int {
    val parsed = Args.parse(args, valued = setOf("--track", "--laps", "--hz", "--noise", "--gap-at", "--gap-for"))
    val path = parsed.first()
    if (path == null) {
        System.err.println("synth needs an output path")
        return 2
    }
    val laps = parsed.int("--laps") ?: 6

    val file = File(path)
    // `tdb synth --track tracks/aruani-grid.tdbtrack out.tdblog` once wrote a session
    // log straight over that track file, because the positional scan took the option's
    // value. The parser above is the fix; this is the second line of defence, because
    // what synth does to a path it has been handed is overwrite it.
    refuseToClobber(file)?.let { System.err.println(it); return 2 }

    // Riding a real centreline tests the pipeline against the shape of an actual
    // circuit — a hairpin, a start/finish on a curve — which a circle never produces.
    val trackPath = parsed.value("--track")
    if (trackPath != null) {
        val trackFile = File(trackPath)
        if (!trackFile.isFile) {
            System.err.println("not a file: $trackPath")
            return 2
        }
        val track = TrackDefinition.fromJson(trackFile.readText())
        if (track.centerline.size < 4) {
            System.err.println("${track.name} has no centreline — import one: tdb import-osm <lat>,<lon> --merge-into $trackPath")
            return 2
        }
        // --hz exists to separate the simulator's error from the pipeline's: raising
        // the sample rate must shrink the lap-time spread, and if it does not then the
        // spread is coming from somewhere else.
        val hz = parsed.int("--hz") ?: 1
        val noise = parsed.double("--noise") ?: 0.0
        // --gap-at puts the outage exactly where a question needs it; --gap-for sets
        // how long it lasts. Six seconds by default, which is the order of the real
        // dropouts in the 2026-12-05 Aruani logs.
        val gapAt = parsed.double("--gap-at")
        val gapFor = parsed.double("--gap-for") ?: 6.0
        val records = TrackLapSession.write(
            file, track, laps, seed = 1, gnssHz = hz, positionNoiseM = noise,
            gapSeconds = gapAt?.let { it..(it + gapFor) },
        )
        println("wrote ${file.path}: $records records on ${track.name}, ${file.length() / 1024} KiB")
        println("NOTE: synthetic data. Plumbing tests only - never an accuracy claim.")
        return 0
    }
    val records = SyntheticSession.write(
        target = file,
        laps = laps,
        injectGnssGap = parsed.has("--gnss-gap") || parsed.value("--gap-at") != null,
        gapAtSeconds = parsed.value("--gap-at")?.toDoubleOrNull(),
        injectDroppedSamples = parsed.has("--drop-samples"),
        seed = 1,
    )

    if (parsed.has("--truncate")) {
        // Simulate a dead battery: lop off part of the final frame.
        val bytes = file.readBytes()
        file.writeBytes(bytes.copyOfRange(0, bytes.size - 9))
    }

    println("wrote ${file.path}: $records records, ${file.length() / 1024} KiB")
    println("NOTE: synthetic data. Plumbing tests only - never an accuracy claim.")
    return 0
}

/**
 * Why [target] must not be written to, or null if it may be.
 *
 * `synth` writes a `.tdblog`. If it has been pointed at an existing file of any other
 * kind, the path is wrong — and the cost of being wrong is a destroyed file, since the
 * first thing that happens is a truncating write. A committed track definition was
 * lost this way; `git checkout` brought it back, and nothing should need to.
 */
internal fun refuseToClobber(target: File): String? {
    if (!target.exists()) return null
    if (target.extension.equals("tdblog", ignoreCase = true)) return null
    return "refusing to overwrite ${target.path}: synth writes .tdblog files, and that " +
        "is a .${target.extension} — check the argument order"
}
