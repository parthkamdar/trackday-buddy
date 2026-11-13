package com.trackdaybuddy.replay

import com.trackdaybuddy.core.map.BackdropFrame
import com.trackdaybuddy.core.map.MapFix
import com.trackdaybuddy.core.map.MapScene
import com.trackdaybuddy.core.map.MercatorView
import com.trackdaybuddy.core.session.SessionIngest
import com.trackdaybuddy.core.track.TrackMatch
import com.trackdaybuddy.format.FixProvider
import com.trackdaybuddy.format.LogReader
import com.trackdaybuddy.format.track.TrackDefinition
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.io.TempDir
import java.io.File
import java.nio.file.Path

/**
 * The map, away from Aruani, over the committed city sessions.
 *
 * Two properties, both over real logs rather than synthetic ones, because the failures
 * they guard against were only ever visible on real logs:
 *
 * - **The phone and `tdb map --satellite` ask for the same image.** They did not: the
 *   phone framed the usable fixes and `tdb map` every record, and on the Pixel walk of
 *   2026-11-08 that was 240x462 against 242x465.
 * - **`tdb map` opens every committed session with every provider.** A single fix with
 *   no speed used to make it throw.
 *
 * The phone's side is reproduced here step for step — `MapActivity.build` and
 * `requestBackdrop` — because `:app` cannot be driven from a JVM test. If either
 * changes how it frames, this test has to change with it, which is the point.
 *
 * Skips when git-lfs has not been pulled, like `AruaniDopplerClosureTest`.
 */
class MapAnywhereTest {

    private val cityRides = listOf(
        "walk-twoapp-pixel-main-20261108.tdblog",
        "road-bangalore-pocket-r3-20261106.tdblog",
    )

    @Test
    fun `the phone and tdb map ask for the same image of a city ride`() {
        val tracks = bundledTracks() ?: return
        for (name in cityRides) {
            val log = findUp("tests/fixtures/sessions/$name") ?: return

            val phone = phonePlan(log, tracks)
            val tdb = MapSvg.satellitePlan(log, overlay = null, provider = FixProvider.GNSS, track = null)

            assertTrue(phone is BackdropFrame.Plan.Fetch, "$name: $phone")
            assertEquals(phone, tdb, name)
        }
    }

    /**
     * What the two city fixtures actually ask for. Pinned because each number is a
     * fact about a picture someone has looked at; if a fixture or the framing changes,
     * look at the new picture before changing these.
     */
    @Test
    fun `a city walk and a city ride are framed on themselves at a zoom that shows a road`() {
        val tracks = bundledTracks() ?: return
        // The walk was 17 until 2026-11-13, when MercatorView.SATELLITE_MAX_ZOOM was
        // corrected from 17 to 18: the note claiming no imagery above 17 was wrong,
        // and Bangalore and Aruani are both sharp at 18. The 6.75 km ride is still 15,
        // because what limits it is BackdropFrame.MAX_SIDE_PX and not the ceiling.
        val expected = mapOf(
            "walk-twoapp-pixel-main-20261108.tdblog" to 18,
            "road-bangalore-pocket-r3-20261106.tdblog" to 15,
        )
        for ((name, zoom) in expected) {
            val log = findUp("tests/fixtures/sessions/$name") ?: return
            val plan = phonePlan(log, tracks) as BackdropFrame.Plan.Fetch

            assertFalse(plan.trackFramed, name)
            assertEquals(zoom, plan.view.zoom, name)
            // Ground-shaped, not squared: both rides run north-south.
            assertTrue(plan.view.heightPx > plan.view.widthPx, "$name: ${plan.view}")
            assertTrue(plan.view.widthPx > MercatorView.MIN_SIDE_PX, "$name: ${plan.view}")
            assertTrue(plan.view.heightPx <= BackdropFrame.MAX_SIDE_PX, "$name: ${plan.view}")
        }
    }

    @Test
    fun `an Aruani session is still framed on the track the rider downloaded at home`() {
        val tracks = bundledTracks() ?: return
        val log = findUp("tests/fixtures/sessions/track-aruani-s1-20261107.tdblog") ?: return
        val aruani = tracks.single()

        val plan = phonePlan(log, tracks) as BackdropFrame.Plan.Fetch
        assertTrue(plan.trackFramed)
        // The file "Download track maps" fetched: same bounds, so same view, so same name.
        assertEquals(MercatorView.cover(BackdropFrame.trackBounds(aruani)!!, BackdropFrame.MAX_SIDE_PX), plan.view)
    }

    @Test
    fun `tdb map opens every committed session with every provider`(@TempDir dir: Path) {
        val sessions = findUp("tests/fixtures/sessions/README.md")?.parentFile ?: return
        val logs = sessions.listFiles { f -> f.name.endsWith(".tdblog") }!!.sorted()
        var drawnWithoutSpeed = 0
        for (log in logs) {
            for (provider in listOf("gps", "fused")) {
                val out = File(dir.toFile(), "${log.nameWithoutExtension}-$provider.svg")
                val code = MapSvg.run(listOf(log.path, "--provider", provider, "--out", out.path))
                // 1 is "this log holds no fixes for that provider", which is an answer.
                assertTrue(code == 0 || code == 1, "${log.name} --provider $provider exited $code")
                if (code != 0) continue
                val svg = out.readText()
                assertFalse(svg.contains("NaN"), "${log.name} --provider $provider drew a NaN")
                if (svg.contains("those are grey, not slow")) drawnWithoutSpeed++
            }
        }
        // Not vacuous: some of these logs really do carry fixes with no speed.
        assertTrue(drawnWithoutSpeed > 0, "no committed session exercised a missing speed")
    }

    /** `MapActivity.build` then `requestBackdrop`, minus the views. */
    private fun phonePlan(log: File, tracks: List<TrackDefinition>): BackdropFrame.Plan {
        val session = LogReader.open(log).use { SessionIngest.ingest(it.records()) }
        val usable = session.usableFixes
        val match = TrackMatch.nearest(tracks, usable.first().geo)
        val scene = MapScene.of(
            usable.first().tNanos.let { t0 ->
                usable.map {
                    MapFix(
                        it.geo.latDeg,
                        it.geo.lonDeg,
                        it.speedMps,
                        (it.tNanos - t0) / 1e9,
                        it.speedAccuracyMps,
                    )
                }
            },
            match?.track,
            session.frame,
        )
        val frame = session.frame
        val geo = scene.trajectory.map { frame.toGeo(it.enu) } + scene.centreline.map { frame.toGeo(it) }
        return BackdropFrame.plan(geo, if (scene.centreline.isEmpty()) null else match?.track)
    }

    /** The tracks the APK ships, as `TrackStore` reads them on a phone with none of its own. */
    private fun bundledTracks(): List<TrackDefinition>? {
        val dir = findUp("app/src/main/assets/tracks/aruani-grid.tdbtrack")?.parentFile ?: return null
        return dir.listFiles { f -> f.name.endsWith(".tdbtrack") }!!.map { TrackDefinition.fromJson(it.readText()) }
    }

    private fun findUp(relative: String): File? {
        var dir: File? = File(System.getProperty("user.dir"))
        while (dir != null) {
            val candidate = File(dir, relative)
            if (candidate.isFile) {
                // An LFS pointer is a few hundred bytes of text, not a log.
                if (candidate.name.endsWith(".tdblog") && candidate.length() < 1024) return null
                return candidate
            }
            dir = dir.parentFile
        }
        return null
    }
}
