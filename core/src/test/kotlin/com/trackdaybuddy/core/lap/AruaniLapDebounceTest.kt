package com.trackdaybuddy.core.lap

import com.trackdaybuddy.core.geo.Vec3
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
import kotlin.math.roundToInt

/**
 * The re-trigger floor, against the three sessions that exposed it.
 *
 * Aruani Grid, 2026-11-01. The detector reported 3, 4 and 1 laps where RaceChrono on the
 * same phone reported 6, 13 and 9, and the reports blamed the debounce:
 *
 * > S1: "1 re-trigger rejected below 857 m" — S3: "1 re-trigger rejected below 1069 m"
 *
 * A lap of this circuit is 809 m, so both floors stood above a lap, and
 * `handbook/17-first-trackday-rca.html` F3 concluded that genuine crossings were being thrown
 * away. **They were not** — see `the floor was never what lost the laps` below, which
 * pins the real candidate gaps. The floor is derived from the circuit now because the old
 * rule was self-reinforcing by construction, which is a defect whether or not it had
 * fired yet (ADR 0015).
 *
 * Every number below is what the phone recorded, not a target.
 */
class AruaniLapDebounceTest {

    /** A lap of Aruani, as the committed track file's centreline measures it. */
    private val circuitM = 809

    @Test
    fun `the floor is one number from the circuit, the same in all three sessions`() {
        val track = aruani() ?: return
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val frame = TrackFrame.of(track, session.frame)!!
            assertTrue(frame.isClosed, "$name: Aruani's centreline must close, or there is no lap length")
            assertEquals(circuitM, frame.lengthM.roundToInt(), "$name: circuit length")

            val result = LapDetector.detect(session, track.startFinish!!, frame)

            // Half a lap of the circuit, and identical across three sessions that found
            // 5, 7 and 3 candidate crossings. Under the old median-gap rule these same
            // three sessions produced 857 m, 395 m and 1069 m.
            assertTrue(
                result.note.contains("below ${(circuitM * LapDetector.MIN_LAP_DISTANCE_FRACTION).toInt()} m"),
                "$name: floor must be half a lap of the circuit, got '${result.note}'",
            )
            assertTrue(
                result.note.contains("$circuitM m circuit"),
                "$name: the note must say where the floor came from, got '${result.note}'",
            )
        }
    }

    @Test
    fun `a missed crossing cannot raise the floor`() {
        val track = aruani() ?: return

        // This is F3's mechanism, measured rather than argued. The old rule's floor was
        // half the median gap between the crossings *found*, so the fewer it found the
        // higher the bar for the next one. Session 3 found three candidates over nine
        // ridden laps and set itself a floor of 1069 m — above a lap of the circuit, so
        // in that state no genuine lap could ever have been admitted again.
        val oldFloors = SESSIONS.map { name ->
            val session = ingest(name) ?: return
            name to halfMedianGap(session, track)
        }
        // 857, 395 and 1069 m when these were first measured. Every number here is a
        // distance along the ridden path, and on 2026-11-06 the path length stopped
        // integrating Doppler speed and started summing chords (see PathLength), which
        // moved all of them — chords read 12-14 % longer than Doppler on S1 and S2 and
        // the same on S3. The mechanism this test pins is unaffected: two of the three
        // still stand above a whole lap of the circuit, which is the point.
        // 2026-12-05: 813, 303 and 1065 m, from 879, 378 and 1065. The gate stopped
        // refusing crossings the bike made at 6-10 m/s (AruaniPixelLapDetectionTest), so
        // S1 and S2 found more candidates and their median gaps shrank. S1's old floor
        // still stands above a lap — by 4 m now — so the mechanism is unchanged.
        assertEquals(
            listOf("s1" to 813, "s2" to 303, "s3" to 1065),
            oldFloors,
            "the old median-gap floors, over chord-summed distance",
        )
        assertTrue(
            oldFloors.count { it.second > circuitM } == 2,
            "two of the three old floors stood above a whole lap of the circuit",
        )

        // The new floor is a property of the track, so it cannot be moved by anything the
        // detector failed to see.
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val frame = TrackFrame.of(track, session.frame)!!
            assertEquals(
                404,
                (frame.lengthM * LapDetector.MIN_LAP_DISTANCE_FRACTION).toInt(),
                "$name: floor",
            )
        }
    }

    @Test
    fun `the floor was never what lost the laps`() {
        val track = aruani() ?: return

        // Every candidate crossing the gate test produced, with no debounce at all, and
        // the gaps between them. Against RaceChrono's 6, 13 and 9 laps there are 5, 7 and
        // 3 candidates in the whole of the three sessions — the gate is simply not being
        // crossed (17 §F2). Not one rejected candidate sits anywhere near a lap: the
        // largest is 357 m, and a real lap of this circuit measured about 500 m even with
        // the 30-40 % distance shortfall of §4. Lowering the floor from 1069 m to 404 m
        // therefore recovers nothing, and that is the honest result of this change.
        // Chord-summed, 2026-11-06. Under Doppler integration these read
        // s1 [917, 1715, 3038, 135], s2 [357, 1848, 554, 792, 230, 2129] and
        // s3 [346, 2140]; the crossings are the same crossings, measured along a path
        // that is now 12-14 % longer on S1 and S2. The conclusion does not move: the
        // largest candidate the floor rejects is 358 m against a 404 m floor and an
        // 809 m lap, so lowering the floor still recovers nothing.
        //
        // 2026-12-05: 6, 11 and 3 candidates, from 5, 7 and 3. The "was it moving" test
        // had been refusing crossings made at walking-pace-plus — 1 in S1, 4 in S2 — so
        // "the gate is simply not being crossed" was too strong: the gate was crossed 20
        // times for 28 laps, and the moving test refused 5 of those. 17 F2 still holds for
        // this phone — 20 is not 28 — but the candidate counts above it were not the
        // geometry alone. Every gap the floor rejects is still under 360 m.
        val expected = mapOf(
            "s1" to listOf(1039, 1759, 1626, 1895, 164),
            "s2" to listOf(358, 1563, 606, 687, 549, 208, 205, 600, 1876, 608),
            "s3" to listOf(349, 2131),
        )
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val gaps = allCandidates(session, track)
                .zipWithNext { a, b -> (b.distanceM - a.distanceM).roundToInt() }
            assertEquals(expected[name], gaps, "$name: gaps between every candidate crossing")
            assertTrue(
                gaps.filter { it < 404 }.all { it < 360 },
                "$name: every candidate the floor rejects is far below a lap, not near one",
            )
            // A missed crossing is now reported rather than absorbed, which is B3's
            // other half and a P4 requirement. These spans are 2.2 to 4.6 laps of an
            // 809 m circuit; AruaniRadiusGateTest holds the counts per session.
            val withFloor = LapDetector.detect(
                session,
                track.startFinish!!,
                TrackFrame.of(track, session.frame),
            )
            assertTrue(
                withFloor.note.contains("MISSED"),
                "$name: the gate crossings this session missed must be said out loud, " +
                    "got '${withFloor.note}'",
            )
        }
    }

    @Test
    fun `the lap counts, as they actually are`() {
        val track = aruani() ?: return

        // Pinned so that the velocity work (roadmap B1/B2) shows up here as the
        // improvement it is, and so nobody reads 3/4/1 as fixed. RaceChrono, same phone,
        // same sessions: 6, 13 and 9.
        //
        // 2026-12-05: 4, 8 and 1, from 3, 4 and 1, when the gate's moving test changed.
        // Not all of the new laps are right. S2 now holds a 50.5 s lap and a 58.6 s lap
        // where RaceChrono's best that session was 1:00.24 — crossings placed across 6-8 s
        // of rejected fixes on a receiver reporting 32 m. The old rule refused some of
        // those by accident, not by design: it also admitted two crossings 30 s apart.
        // Nothing here is clean, and that is the part that has to stay true.
        val expected = mapOf("s1" to 4, "s2" to 8, "s3" to 1)
        for (name in SESSIONS) {
            val session = ingest(name) ?: return
            val frame = TrackFrame.of(track, session.frame)
            val result = LapDetector.detect(session, track.startFinish!!, frame)
            assertEquals(expected[name], result.laps.size, "$name: laps")
            assertEquals(0, result.cleanLaps.size, "$name: no lap of this session is clean, and none should be")
        }
    }

    /** What the old rule computed: half the median gap between the crossings it found. */
    private fun halfMedianGap(session: Session, track: TrackDefinition): Int {
        val gaps = allCandidates(session, track)
            .zipWithNext { a, b -> b.distanceM - a.distanceM }
            .sorted()
        return (gaps[gaps.size / 2] * LapDetector.MIN_LAP_DISTANCE_FRACTION).toInt()
    }

    /**
     * Every deduped candidate crossing, before any debounce.
     *
     * A 4 m "circuit" puts the floor at 2 m, which rejects nothing that
     * [LapDetector.SAME_CROSSING_M] has not already merged.
     */
    private fun allCandidates(session: Session, track: TrackDefinition): List<Crossing> {
        val tiny = TrackFrame.of(listOf(Vec3(0.0, 0.0, 0.0), Vec3(4.0, 0.0, 0.0)))
        return LapDetector.detect(session, track.startFinish!!, tiny).crossings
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
