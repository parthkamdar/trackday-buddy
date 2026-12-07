package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.map.TrackMap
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

/**
 * The radius gate against the line gate, on the three sessions that broke the line one.
 *
 * Aruani Grid, 2026-11-01, **28 ridden laps** across three sessions (RaceChrono, on a
 * second phone, counted 6, 13 and 9). The line gate has zero depth along the track and
 * needs two fixes straddling it; it produced 5, 7 and 3 candidate crossings in total and
 * 3, 4 and 1 laps. TrackAddict's gate is a circle, which at our fix spacing is a zone
 * tens of metres deep (handbook/18-what-the-competitors-do.html §8.2), so B3 is to borrow
 * the shape and measure it rather than argue about it.
 *
 * **This file is the measurement.** Everything in it is what the two gates score on the
 * phone's own data, not a target, and the line gate's numbers are kept beside the radius
 * gate's so a change in either is visible. Nothing here decides which gate ships —
 * [GateMode.LINE] is still the default, and the counts below are what a decision would
 * be made from.
 *
 * The honest caveat, and it is the important one: **we do not know which crossings are
 * real.** A wider radius finds more candidates monotonically (see
 * `the lap count rises with the radius, which is why the radius is not tuned here`), and
 * without ground truth per lap there is nothing here that says the extra ones are
 * genuine rather than noise inside one pass. What was established is how many each finds
 * on the same data — and since 2026-12-05, that most of the circle's old lead over the
 * line was the line's moving test, not its geometry (see
 * `the line and the circle on the same data`).
 */
class AruaniRadiusGateTest {

    /** A lap of Aruani, as the committed track file's centreline measures it. */
    private val circuitM = 809.0

    @Test
    fun `the radius comes from the session's own fix spacing, not from the gate`() {
        for ((name, expected) in mapOf("s1" to 22.9, "s2" to 22.8, "s3" to 21.2)) {
            val session = ingest(name) ?: return
            val radius = RadiusGate.radiusFor(session.usableFixes, circuitM)
            assertTrue(radius != null, "$name: a moving session must yield a radius")
            assertEquals(expected, radius!!, 0.05, "$name: derived radius")

            // Two radii deep, against TrackAddict's 70 m. Ours is the narrower gate, and
            // it is narrower because it was derived rather than chosen.
            assertTrue(
                radius * 2 < 70.0,
                "$name: our derived zone is ${radius * 2} m deep, TrackAddict's is 70 m",
            )
            // The cap never binds at Aruani: a sixteenth of 809 m is 50.6 m.
            assertTrue(
                radius < circuitM * RadiusGate.MAX_GATE_LAP_FRACTION,
                "$name: the lap-fraction cap must not be what sets the radius here",
            )
        }
    }

    @Test
    fun `the line and the circle on the same data`() {
        val track = aruani() ?: return

        // Both gates, same sessions, same distance method, same debounce floor. 28 is
        // what was ridden.
        //
        // Until 2026-12-05 this read line 3/4/1 = 8 against radius 3/7/2 = 12, and was
        // called "the circle finds more laps than the line". Most of that difference was
        // not geometry. The line gate refused a crossing unless the speed beat three times
        // the fix's speed accuracy; the radius gate only asks for 1.0 m/s. With the line
        // gate asking the same question as PathLength, it finds 13 to the circle's 12
        // here, and 25 to 20 on the Pixel sessions of 2026-12-05, where RaceChrono's own
        // crossings say all 25 are right (AruaniPixelLapDetectionTest). ADR 0019 was
        // decided on the 8-against-12 figure.
        val expected = mapOf(
            //        line, radius
            "s1" to (4 to 3),
            "s2" to (8 to 7),
            "s3" to (1 to 2),
        )
        var lineTotal = 0
        var radiusTotal = 0
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val frame = TrackFrame.of(track, session.frame)
            val line = LapDetector.detect(session, track.startFinish!!, frame, GateMode.LINE)
            val radius = LapDetector.detect(session, track.startFinish!!, frame, GateMode.RADIUS)
            assertEquals(
                expected[name],
                line.laps.size to radius.laps.size,
                "$name: laps found by the line gate and by the radius gate",
            )
            lineTotal += line.laps.size
            radiusTotal += radius.laps.size

            // Neither gate makes a lap of this session clean, and neither should: the
            // GNSS is what it is and no gate geometry repairs that.
            assertEquals(0, line.cleanLaps.size, "$name: line gate clean laps")
            assertEquals(0, radius.cleanLaps.size, "$name: radius gate clean laps")
        }
        assertEquals(13, lineTotal, "line gate, three sessions, against 28 ridden laps")
        assertEquals(12, radiusTotal, "radius gate, three sessions, against 28 ridden laps")
    }

    @Test
    fun `the lap count rises with the radius, which is why the radius is not tuned here`() {
        val track = aruani() ?: return

        // Pinned because it is the reason GATE_DEPTH_FIXES is set from a stated argument
        // rather than from this table. If the radius were chosen to maximise the lap
        // count it would be chosen at the cap, and a gate a sixteenth of a lap wide is
        // not a gate. Depth 6 is where TrackAddict's own 35 m sits.
        val expected = mapOf(
            2.0 to listOf(1, 3, 1),
            4.0 to listOf(3, 7, 2),
            6.0 to listOf(4, 9, 4),
            8.0 to listOf(4, 10, 7),
            10.0 to listOf(4, 10, 8),
        )
        for ((depth, counts) in expected) {
            val found = SESSIONS.map { name ->
                val session = ingest(name) ?: return
                val frame = TrackFrame.of(track, session.frame)!!
                lapsAtDepth(session, track, frame, depth)
            }
            assertEquals(counts, found, "laps per session at a gate ${depth} fixes deep")
        }

        val totals = expected.toSortedMap().map { (_, v) -> v.sum() }
        assertEquals(
            listOf(5, 12, 17, 21, 22),
            totals,
            "the total rises monotonically with the radius, against 28 ridden laps",
        )
    }

    @Test
    fun `a missed gate is reported, never absorbed into a long lap`() {
        val track = aruani() ?: return

        // B3's other half, and a P4 requirement: a lap built over a crossing we did not
        // see has a time that is the sum of two laps, and nothing used to say so. The
        // spans below are 2.2 to 4.6 laps of an 809 m circuit — not long laps by any
        // reading.
        // Line column 4/4/2 until 2026-12-05, when the line gate stopped refusing slow
        // crossings and found three of the ones it used to report missed.
        val expected = mapOf(
            //        line, radius  — crossings the span implies were missed
            "s1" to (3 to 5),
            "s2" to (2 to 3),
            "s3" to (2 to 2),
        )
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val frame = TrackFrame.of(track, session.frame)
            val line = LapDetector.detect(session, track.startFinish!!, frame, GateMode.LINE)
            val radius = LapDetector.detect(session, track.startFinish!!, frame, GateMode.RADIUS)

            assertEquals(
                expected[name],
                line.missedGates.sumOf { it.gatesMissed } to
                    radius.missedGates.sumOf { it.gatesMissed },
                "$name: crossings reported missed",
            )
            for (set in listOf(line, radius)) {
                assertTrue(
                    set.note.contains("MISSED"),
                    "$name: the note must say so out loud, got '${set.note}'",
                )
                assertTrue(
                    set.missedGates.all { it.laps >= 1.6 },
                    "$name: a span must hold at least 1.6 laps before it is called a miss",
                )
                assertTrue(!set.missedGatesUnknown, "$name: a centreline was supplied")
            }
        }
    }

    @Test
    fun `without a centreline a missed gate is unknown, not none`() {
        val track = aruani() ?: return
        val session = ingest("s2") ?: return

        // The distinction P4 turns on. No centreline means no lap length, and without a
        // lap length there is nothing to compare a span against — so the answer is "we
        // cannot tell", which an empty list on its own would read as "none were missed".
        val set = LapDetector.detect(session, track.startFinish!!, null, GateMode.RADIUS)
        assertTrue(set.missedGatesUnknown, "no centreline: whether a gate was missed is unknown")
        assertEquals(emptyList<MissedGate>(), set.missedGates)
    }

    @Test
    fun `the crossing time is extrapolated from one fix, inside the sampling it can support`() {
        val track = aruani() ?: return
        val session = ingest("s2") ?: return
        val fixes = session.usableFixes
        val gate = TrackMap.lineGeometry(track.startFinish!!, session.frame)
        val radius = RadiusGate.radiusFor(fixes, circuitM)!!
        val crossings = RadiusGate.crossings(
            fixes = fixes,
            gate = gate,
            uniDirectional = track.startFinish!!.uniDirectional,
            radiusM = radius,
            cumulativeDistanceM = cumulative(fixes),
            medianFixIntervalSeconds = 1.0,
        )
        assertTrue(crossings.isNotEmpty(), "s2 must produce candidates to extrapolate from")

        // Every crossing lands within the two fix intervals the extrapolation is allowed,
        // measured from the fix it was extrapolated from. This is what makes a single
        // fix useful rather than merely suggestive, and the bound is what stops it being
        // a guess.
        val limitNanos = (RadiusGate.MAX_EXTRAPOLATION_INTERVALS * 1e9).toLong()
        for (c in crossings) {
            val from = fixes[c.fixIndex].tNanos
            assertTrue(
                kotlin.math.abs(c.tNanos - from) <= limitNanos,
                "crossing at ${c.tNanos} extrapolated ${(c.tNanos - from) / 1e9} s from its fix",
            )
        }
        // Crossings come out in time order, because they come out in fix order.
        assertEquals(
            crossings.map { it.tNanos }.sorted(),
            crossings.map { it.tNanos },
            "candidates must be in time order",
        )
    }

    /** Lap count with the gate zone [depth] fix spacings deep, debounce unchanged. */
    private fun lapsAtDepth(
        session: Session,
        track: TrackDefinition,
        frame: TrackFrame,
        depth: Double,
    ): Int {
        val fixes = session.usableFixes
        val spacings = (0 until fixes.size - 1).mapNotNull { i ->
            val a = fixes[i]
            val b = fixes[i + 1]
            if (a.speedMps >= 1.0 && b.speedMps >= 1.0) {
                (b.enu - a.enu).horizontalNorm
            } else {
                null
            }
        }.sorted()
        val radius = minOf(
            spacings[spacings.size / 2] * depth / 2.0,
            frame.lengthM * RadiusGate.MAX_GATE_LAP_FRACTION,
        )
        val candidates = RadiusGate.crossings(
            fixes = fixes,
            gate = TrackMap.lineGeometry(track.startFinish!!, session.frame),
            uniDirectional = track.startFinish!!.uniDirectional,
            radiusM = radius,
            cumulativeDistanceM = cumulative(fixes),
            medianFixIntervalSeconds = 1.0,
        )
        val kept = mutableListOf<Crossing>()
        val floor = frame.lengthM * LapDetector.MIN_LAP_DISTANCE_FRACTION
        for (c in candidates) {
            if (kept.isEmpty() || c.distanceM - kept.last().distanceM >= floor) kept += c
        }
        return (kept.size - 1).coerceAtLeast(0)
    }

    private fun cumulative(fixes: List<com.trackdaybuddy.core.session.FixSample>): DoubleArray {
        val out = DoubleArray(fixes.size)
        var travelled = 0.0
        for (i in 0 until fixes.size - 1) {
            travelled += PathLength.between(fixes[i], fixes[i + 1])
            out[i + 1] = travelled
        }
        return out
    }

    private fun aruani(): TrackDefinition? {
        val f = findUp("tracks/aruani-grid.tdbtrack")
        assumeTrue(f != null, "tracks/aruani-grid.tdbtrack not found — run from inside the repository")
        return TrackDefinition.fromJson(f!!.readText())
    }

    private fun ingest(name: String): Session? {
        val f = findUp("tests/fixtures/sessions/track-aruani-$name-20261101.tdblog")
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

        /** An LFS pointer file is a few lines of text; a real session is megabytes. */
        const val LFS_POINTER_MAX_BYTES = 1024L

        /** Three 25 MB sessions, ingested once for the whole class. */
        val ingested = mutableMapOf<String, Session>()
    }
}
