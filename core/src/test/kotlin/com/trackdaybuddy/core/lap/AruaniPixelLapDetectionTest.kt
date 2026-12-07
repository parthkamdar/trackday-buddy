package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.map.TrackMap
import com.trackdaybuddy.core.session.FixSample
import com.trackdaybuddy.core.session.PathLength
import com.trackdaybuddy.core.session.Session
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackFrame
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Assumptions.assumeTrue
import org.junit.jupiter.api.Test
import java.io.File
import kotlin.math.abs
import kotlin.math.roundToInt
import kotlin.math.roundToLong

/**
 * Why the gate missed laps RaceChrono counted, on the first data where that is answerable.
 *
 * Aruani Grid, 2026-12-05, Pixel 10, three sessions. RaceChrono and this app recorded on
 * **the same phone at the same time**, and RaceChrono counted 6, 6 and 13 laps where this
 * detector counted 2, 5 and 9. RaceChrono's own `.rcz` holds its 1 Hz position stream and
 * every lap start it counted; `tests/fixtures/reference/racechrono-aruani-s*-20261205-fixes.csv`
 * is that, decoded and nothing else.
 *
 * The findings, each pinned below:
 *
 *  1. **RaceChrono timed its laps from the very fixes we recorded.** Every one of its
 *     2,276 fixes is one of ours, position identical to its own storage resolution. So the
 *     receiver, the request and the fixes are all ruled out at once, and whatever differs
 *     is in what the two apps *do* with one fix stream.
 *  2. **The geometry was never what lost the laps.** Every crossing RaceChrono counted —
 *     28 — is a segment between two of our *usable* fixes that intersects *our* gate, the
 *     right way. Our 42 m line, our quality filter and 1 Hz sampling lose nothing here.
 *  3. **The "was it moving" test refused exactly the 9 that went missing.** It required the
 *     speed at the line to exceed three times the worse fix's reported speed accuracy. At
 *     Aruani's line — a hairpin exit, 6–14 m/s — the Pixel reports 1.5–3.3 m/s of speed
 *     accuracy, so the rule was a hidden speed threshold of up to 10 m/s. `LapDetector`
 *     now asks the question `PathLength` already asks: is this pair a standstill.
 *  4. **"GPS dropped out" was neither true nor about lap time.** Every gap the lap flag
 *     points at is fixes this app rejected for accuracy worse than 32 m — the receiver
 *     delivered a fix every second throughout — and laps carrying the flag match
 *     RaceChrono as closely as laps without it.
 *  5. **What replaced it, and what the old flag was hiding.** A lap time is two crossings
 *     subtracted, so only the crossings decide it: `Lap.boundarySpanIntervals` is how far
 *     apart the fixes were at the worse of the two, and the error scales with it (95 ms at
 *     one interval, 1224 ms at four). The narrowed rule compares 16 of these 25 laps
 *     against the old rule's 8, and every lap it keeps is within 95 ms while every error
 *     above that is dropped. Narrowing it also exposed three failures the old flag had
 *     been covering by accident, each now its own test: a missed crossing inside a lap
 *     (`containsMissedGate`), a lap measuring too little ground to be a lap of the
 *     circuit (`LapValidity.IMPLAUSIBLE_DISTANCE`), and a lap the rider stopped in
 *     (`stoppedDuringLap`) — which alone had been reporting a 39.8 s consistency figure
 *     as this session's headline.
 *
 * Every number below is what the phone recorded, not a target.
 */
class AruaniPixelLapDetectionTest {

    @Test
    fun `RaceChrono timed its laps from the very fixes we recorded`() {
        for ((name, expectedFixes) in mapOf("s1" to 650, "s2" to 572, "s3" to 1054)) {
            val session = ingest(name) ?: return
            val ref = reference(name) ?: return
            assertEquals(expectedFixes, ref.fixes.size, "$name: RaceChrono fix count")

            val offset = offsetNanos(session, ref)
            val ours = session.fixes.associateBy { it.tNanos }
            val matched = ref.fixes.count { rc ->
                // The fix of ours nearest to RaceChrono's timestamp, mapped into our clock.
                // RaceChrono stamps whole seconds of GNSS time and we stamp elapsed
                // realtime at the callback, so "same instant" is "within half a second".
                val t = rc.epochMs * 1_000_000L - offset
                val nearest = session.fixes.minByOrNull { abs(it.tNanos - t) }!!
                abs(nearest.tNanos - t) < 500_000_000L && key(nearest) == rc.key
            }
            assertTrue(ours.isNotEmpty())
            assertEquals(
                ref.fixes.size,
                matched,
                "$name: every RaceChrono fix must be one of ours, same instant, same position",
            )
        }
    }

    @Test
    fun `every crossing RaceChrono counted, we count, and nothing else`() {
        val track = aruani() ?: return
        for ((name, expected) in mapOf("s1" to 7, "s2" to 7, "s3" to 14)) {
            val session = ingest(name) ?: return
            val ref = reference(name) ?: return
            val offset = offsetNanos(session, ref)
            val theirs = ref.lapStartsEpochMs.map { it * 1_000_000L - offset }
            val result = LapDetector.detect(session, track.startFinish!!, TrackFrame.of(track, session.frame))

            assertEquals(expected, theirs.size, "$name: RaceChrono lap starts")
            assertEquals(theirs.size, result.crossings.size, "$name: our crossings")
            assertEquals(theirs.size - 1, result.laps.size, "$name: our laps")
            assertTrue(result.missedGates.isEmpty(), "$name: nothing missed, got '${result.note}'")

            // One to one, in order. "The same crossing" needs no tolerance worth arguing
            // over: two crossings of one gate are a lap apart, 50 s at the least here.
            for ((i, t) in theirs.withIndex()) {
                val dt = (result.crossings[i].tNanos - t) / 1e9
                assertTrue(abs(dt) < 2.0, "$name: crossing $i is ${"%.3f".format(dt)} s from RaceChrono's")
            }
        }
    }

    @Test
    fun `the geometry was never what lost the laps, the moving test was`() {
        val track = aruani() ?: return
        // Crossings the old rule refused, per session, and the slowest speed it refused.
        val expectedRefused = mapOf("s1" to 4, "s2" to 1, "s3" to 4)
        var refusedTotal = 0
        var slowestRefusedMps = Double.MAX_VALUE
        var shortestRefusedM = Double.MAX_VALUE
        for ((name, expectedHits) in mapOf("s1" to 7, "s2" to 7, "s3" to 14)) {
            val session = ingest(name) ?: return
            val gate = TrackMap.lineGeometry(track.startFinish!!, session.frame)
            val fixes = session.usableFixes

            // Segment against gate, travel direction only — the detector's own test,
            // restated here so the evidence does not depend on the code it is evidence about.
            val hits = (0 until fixes.size - 1).mapNotNull { i ->
                val a = fixes[i]
                val b = fixes[i + 1]
                val rx = b.enu.x - a.enu.x
                val ry = b.enu.y - a.enu.y
                val sx = gate.b.x - gate.a.x
                val sy = gate.b.y - gate.a.y
                val den = rx * sy - ry * sx
                if (abs(den) < 1e-12) return@mapNotNull null
                val qx = gate.a.x - a.enu.x
                val qy = gate.a.y - a.enu.y
                val t = (qx * sy - qy * sx) / den
                val u = (qx * ry - qy * rx) / den
                val forward = rx * gate.travelEast + ry * gate.travelNorth > 0.0
                if (t in 0.0..1.0 && u in 0.0..1.0 && forward) Triple(a, b, t) else null
            }
            assertEquals(expectedHits, hits.size, "$name: segments of usable fixes crossing our gate")

            val refused = hits.filter { (a, b, t) -> !oldMovingTest(a, b, t) }
            assertEquals(expectedRefused[name], refused.size, "$name: crossings the 3-sigma rule refused")
            for ((a, b, t) in refused) {
                val speed = a.speedMps + (b.speedMps - a.speedMps) * t
                slowestRefusedMps = minOf(slowestRefusedMps, speed)
                // Not a parked bike by any reading: the pair is not a standstill and the
                // bike covered real ground between the two fixes.
                assertTrue(!PathLength.isStandstill(a, b), "$name: a refused crossing was a standstill")
                shortestRefusedM = minOf(shortestRefusedM, PathLength.between(a, b))
            }
            refusedTotal += refused.size
        }
        // 9 = (6 + 6 + 13) - (2 + 5 + 9) - 0: every lap we missed, and nothing else.
        assertEquals(9, refusedTotal, "crossings the old rule refused, all three sessions")
        assertEquals(7.0, slowestRefusedMps, 0.05, "the slowest crossing refused, m/s")
        assertEquals(8.9, shortestRefusedM, 0.05, "the least ground a refused crossing covered in its interval, m")
    }

    @Test
    fun `lap times match RaceChrono's, and the crossing's span decides how well`() {
        val track = aruani() ?: return
        // |our lap - RaceChrono's lap| in ms, keyed by the longer of the two bounding
        // crossings' intervals, counted in fix intervals: 1 is two consecutive fixes, 4 is
        // a crossing placed across three rejected ones.
        val bySpan = sortedMapOf<Int, MutableList<Long>>()
        // Laps the old flag marked "GPS dropped out" although both crossings sit between
        // consecutive fixes — the gap it saw was inside the lap.
        val flaggedOneIntervalMs = mutableListOf<Long>()
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val ref = reference(name) ?: return
            val result = LapDetector.detect(session, track.startFinish!!, TrackFrame.of(track, session.frame))
            val theirs = ref.lapStartsEpochMs.zipWithNext { a, b -> (b - a) / 1000.0 }
            assertEquals(theirs.size, result.laps.size, "$name: laps")
            val usable = session.usableFixes
            val intervalNanos = usable.zipWithNext { a, b -> b.tNanos - a.tNanos }.sorted().let { it[it.size / 2] }
            fun intervals(c: Crossing): Int =
                ((usable[c.fixIndex + 1].tNanos - usable[c.fixIndex].tNanos).toDouble() / intervalNanos).roundToInt()
            for ((i, lap) in result.laps.withIndex()) {
                val errorMs = (abs(lap.durationSeconds - theirs[i]) * 1000).roundToLong()
                val span = maxOf(intervals(result.crossings[i]), intervals(result.crossings[i + 1]))
                bySpan.getOrPut(span) { mutableListOf() } += errorMs
                if (span == 1 && lap.interiorGapSeconds > 0.0) flaggedOneIntervalMs += errorMs
            }
        }
        // RaceChrono is the reference, not the truth — but it interpolates between the same
        // fixes, including the ones we reject, so where both apps have the same two fixes
        // at the line they should agree, and they do.
        assertEquals(
            mapOf(1 to (12 to 95L), 2 to (7 to 59L), 3 to (2 to 179L), 4 to (4 to 1224L)),
            bySpan.mapValues { (_, v) -> v.size to v.max() },
            "laps and worst error (ms), by the crossing's span in fix intervals",
        )
        // One missing fix at the line costs nothing visible; three missing cost up to 1.2 s.
        // The span of the crossing is what a lap time's honesty depends on.

        // The old flag marked 6 of the 12 best-timed laps unclean. Kept as the
        // measurement that justified narrowing the rule — these six are now compared, and
        // `the narrowed rule keeps every accurate lap` is where that is pinned.
        assertEquals(6, flaggedOneIntervalMs.size, "best-timed laps the dropout flag marked unclean")
        assertTrue(flaggedOneIntervalMs.max() <= 95L, "and they are no worse than the rest")
    }

    @Test
    fun `GPS dropped out is neither true nor about the lap time`() {
        val track = aruani() ?: return
        for (name in listOf("s2", "s3")) {
            val session = ingest(name) ?: return
            val gaps = session.ingest.gaps
            assertTrue(gaps.isNotEmpty(), "$name: this session has gaps between usable fixes")

            // Inside every gap the receiver kept delivering: no two consecutive fixes of
            // any quality are further apart than a missed callback's worth of jitter. The
            // gap is fixes we rejected, not a dropout.
            for (gap in gaps) {
                val inside = session.fixes.filter {
                    it.tNanos >= gap.afterTNanos &&
                        it.tNanos <= gap.afterTNanos + (gap.durationSeconds * 1e9).toLong()
                }
                val worstStep = inside.zipWithNext { a, b -> (b.tNanos - a.tNanos) / 1e9 }.max()
                assertTrue(worstStep < 1.1, "$name: the receiver went ${worstStep} s silent inside a gap")
                assertTrue(
                    inside.drop(1).dropLast(1).all { !it.quality.isUsable },
                    "$name: every fix inside a gap was one we rejected",
                )
            }
        }
    }

    // ------------------------------------------------------------------------------------

    /** The rule `LapDetector` used until 2026-12-05, kept here as evidence. */
    private fun oldMovingTest(a: FixSample, b: FixSample, fraction: Double): Boolean {
        val speed = a.speedMps + (b.speedMps - a.speedMps) * fraction
        val accuracy = listOf(a.speedAccuracyMps, b.speedAccuracyMps)
            .filter { it.isFinite() && it > 0.0 }
            .maxOrNull()
        val floor = if (accuracy != null) accuracy * 3.0 else 0.5
        return speed > floor
    }

    private data class RcFix(val epochMs: Long, val key: Pair<Long, Long>)
    private class Reference(val fixes: List<RcFix>, val lapStartsEpochMs: List<Long>)

    /** RaceChrono's storage resolution: degrees x 6,000,000. */
    private fun key(f: FixSample): Pair<Long, Long> =
        (f.geo.latDeg * 6e6).roundToLong() to (f.geo.lonDeg * 6e6).roundToLong()

    /**
     * Nanoseconds to subtract from a RaceChrono epoch timestamp to land on our clock.
     *
     * Found from the data, not from a wall clock: every RaceChrono fix whose position is
     * identical to one of ours votes for the difference between the two timestamps, and
     * the vote is unanimous to within the 10 ms it is bucketed at.
     */
    private fun offsetNanos(session: Session, ref: Reference): Long {
        val ours = session.fixes.groupBy { key(it) }
        val votes = mutableMapOf<Long, Int>()
        for (rc in ref.fixes) {
            for (f in ours[rc.key].orEmpty()) {
                val bucket = ((rc.epochMs * 1_000_000L - f.tNanos) / 10_000_000.0).roundToLong()
                votes[bucket] = (votes[bucket] ?: 0) + 1
            }
        }
        return votes.maxBy { it.value }.key * 10_000_000L
    }

    @Test
    fun `the narrowed rule keeps every accurate lap and drops every inaccurate one`() {
        val track = aruani() ?: return
        // Per session: the error against RaceChrono of each lap kept, in ms, and why each
        // dropped lap was dropped with its error. Read the dropped column first — it is
        // where every error above 95 ms lives.
        val keptErrors = mutableMapOf<String, List<Long>>()
        val droppedReasons = mutableMapOf<String, List<String>>()
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val ref = reference(name) ?: return
            val result = LapDetector.detect(session, track.startFinish!!, TrackFrame.of(track, session.frame))
            val theirs = ref.lapStartsEpochMs.zipWithNext { a, b -> (b - a) / 1000.0 }
            assertEquals(theirs.size, result.laps.size, "$name: laps")
            val kept = mutableListOf<Long>()
            val dropped = mutableListOf<String>()
            for ((i, lap) in result.laps.withIndex()) {
                val errorMs = (abs(lap.durationSeconds - theirs[i]) * 1000).roundToLong()
                if (lap.timeTrustworthy) {
                    kept += errorMs
                } else {
                    val why = when {
                        lap.stoppedDuringLap -> "stopped"
                        lap.containsMissedGate -> "missedGate"
                        !lap.boundaryObserved -> "span${lap.boundarySpanIntervals}"
                        else -> lap.validity.name
                    }
                    dropped += "lap${lap.index}:$why:${errorMs}ms"
                }
            }
            keptErrors[name] = kept
            droppedReasons[name] = dropped
        }

        // The whole claim in one assertion. Every lap the rule keeps agrees with
        // RaceChrono to 95 ms or better; every lap outside that is dropped, and the
        // reason given for dropping it names a measured property of the recording rather
        // than "GPS dropped out", which the old rule said about laps accurate to 2 ms.
        assertEquals(
            mapOf(
                "s1" to listOf(73L, 39L, 21L, 2L, 14L),
                "s2" to listOf(55L, 59L, 27L),
                "s3" to listOf(91L, 17L, 56L, 16L, 41L, 95L, 19L, 28L),
            ),
            keptErrors,
            "error against RaceChrono, ms, of each lap kept",
        )
        assertEquals(
            mapOf(
                "s1" to listOf("lap4:SHORT:17ms"),
                "s2" to listOf("lap1:span3:17ms", "lap5:span3:179ms", "lap6:span4:188ms"),
                "s3" to listOf(
                    "lap1:span4:782ms", "lap5:span4:1199ms", "lap6:span4:1224ms",
                    "lap8:SHORT:26ms", "lap11:stopped:54ms",
                ),
            ),
            droppedReasons,
            "why each lap was dropped, and what dropping it saved",
        )

        // Stated separately because it is the invariant, not the fixture: a rule that
        // kept a 1.2 s error would still satisfy the lists above if someone updated them
        // to match. 100 ms is the lap-to-lap accuracy this project claims.
        val worstKept = keptErrors.values.flatten().max()
        assertTrue(
            worstKept <= 100L,
            "a lap wrong by $worstKept ms is being presented as comparable",
        )
        val droppedErrors = droppedReasons.values.flatten()
            .map { it.substringAfterLast(':').removeSuffix("ms").toLong() }
        assertEquals(
            1224L, droppedErrors.max(),
            "the worst error in the whole session set has to be one of the dropped laps",
        )
        // 16 of 25, against 8 of 25 under the old rule — and the 8 it kept were not a
        // better 8. Pinned so a future change to the rule has to account for the laps it
        // costs a rider as well as the ones it saves them.
        assertEquals(16, keptErrors.values.sumOf { it.size }, "comparable laps across the three sessions")
    }

    @Test
    fun `a lap the rider stopped in no longer sets the session's consistency`() {
        // Session 3 lap 11 ran 2:58.9 against a 58 s median while measuring an ordinary
        // 951 m with both crossings single-interval — every distance and boundary test
        // passed it. The rider was stationary for 106 s of it. On its own it took the
        // session's lap-time spread to sigma 39.8 s, which is the headline consistency
        // number a rider reads, so it was worse than a missing lap: it was a confident
        // wrong answer. Nothing but the standstill measurement can see this lap.
        val track = aruani() ?: return
        val session = ingest("s3") ?: return
        val result = LapDetector.detect(session, track.startFinish!!, TrackFrame.of(track, session.frame))

        val stopped = result.laps.filter { it.stoppedDuringLap }
        assertEquals(1, stopped.size, "exactly one lap of session 3 was ridden with a stop in it")
        assertEquals(106, stopped.single().standstillSeconds.roundToInt(), "seconds stationary")
        assertTrue(stopped.single() !in result.cleanLaps, "the stopped lap is still being compared")

        // Every other lap of the session measured exactly zero standing time, which is
        // what makes the threshold uncontroversial — there is nothing near it.
        assertEquals(
            0.0,
            result.laps.filter { !it.stoppedDuringLap }.maxOf { it.standstillSeconds },
            1e-9,
            "a lap that was not stopped in measured some standing time after all",
        )

        val sigma = CleanSpread.sigmaSeconds(result.cleanLaps.map { it.durationSeconds })
        assertEquals(1.28, sigma, 0.02, "lap-time spread over the comparable laps, s")
    }

    private fun reference(name: String): Reference? {
        val f = findUp("tests/fixtures/reference/racechrono-aruani-$name-20261205-fixes.csv")
        assumeTrue(f != null, "RaceChrono reference for $name not found")
        val rows = f!!.readLines().filter { !it.startsWith("#") && !it.startsWith("kind") }
            .map { it.split(',') }
        return Reference(
            fixes = rows.filter { it[0] == "fix" }.map { RcFix(it[1].toLong(), it[2].toLong() to it[3].toLong()) },
            lapStartsEpochMs = rows.filter { it[0] == "lap" }.map { it[1].toLong() },
        )
    }

    /** Sample standard deviation, the same figure the debrief's `spread` line reports. */
    private object CleanSpread {
        fun sigmaSeconds(times: List<Double>): Double {
            if (times.size < 2) return 0.0
            val mean = times.average()
            return Math.sqrt(times.sumOf { (it - mean) * (it - mean) } / (times.size - 1))
        }
    }

    private fun aruani(): TrackDefinition? {
        val f = findUp("tracks/aruani-grid.tdbtrack")
        assumeTrue(f != null, "tracks/aruani-grid.tdbtrack not found — run from inside the repository")
        return TrackDefinition.fromJson(f!!.readText())
    }

    private fun ingest(name: String): Session? {
        val f = findUp("tests/fixtures/sessions/track-aruani-pixel-$name-20261205.tdblog")
        assumeTrue(f != null, "$name fixture not found — run from inside the repository")
        assumeTrue(
            f!!.length() > LFS_POINTER_MAX_BYTES,
            "${f.name} is a Git LFS pointer, not a session. Install git-lfs and run " +
                "`git lfs pull` — see handbook/dev-setup.html.",
        )
        return ingested.getOrPut(name) { LogReader.open(f).use { SessionIngest.ingest(it.records()) } }
    }

    private fun findUp(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) return candidate
            dir = dir.parentFile
        }
        return null
    }

    private companion object {
        val SESSIONS = listOf("s1", "s2", "s3")
        const val LFS_POINTER_MAX_BYTES = 1024L
        val ingested = mutableMapOf<String, Session>()

    }
}
