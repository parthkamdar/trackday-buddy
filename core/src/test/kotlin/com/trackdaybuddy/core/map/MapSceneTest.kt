package com.trackdaybuddy.core.map

import com.trackdaybuddy.core.geo.EnuFrame
import com.trackdaybuddy.core.geo.GeoPoint
import com.trackdaybuddy.format.track.TrackDefinition
import com.trackdaybuddy.format.track.TrackLine
import com.trackdaybuddy.format.track.TrackPoint
import com.trackdaybuddy.format.track.TrackSource
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * What a map draws, decided once for both renderers.
 *
 * The phone and `tdb map` draw the same scene. If either worked out its own projection,
 * track width or speed scale, the two would eventually disagree — and a map that
 * disagrees with the timing looks authoritative while being wrong
 * (handbook/10-product-spec.html §2.6). So what is pinned here is the deciding, not the
 * drawing.
 */
class MapSceneTest {

    private val originLat = 12.877388
    private val originLon = 77.743318
    private val frame = EnuFrame(GeoPoint(originLat, originLon, 900.0))

    @Test
    fun `speed is coloured relative to this session, never on an absolute scale`() {
        // A 40 km/h session must not render as a failure next to a 160 km/h one.
        val slow = scene(speeds = listOf(2.0, 6.0, 11.0))
        val fast = scene(speeds = listOf(20.0, 60.0, 110.0))

        assertEquals(
            slow.trajectory.map { it.speedFraction },
            fast.trajectory.map { it.speedFraction },
        )
        assertEquals(1.0, slow.trajectory.last().speedFraction, 1e-9)
    }

    @Test
    fun `a stationary session does not divide by zero or colour everything fast`() {
        val scene = scene(speeds = listOf(0.0, 0.0, 0.0))
        assertTrue(scene.trajectory.all { it.speedFraction <= 1.0 })
        assertTrue(scene.trajectory.all { it.speedFraction.isFinite() })
    }

    @Test
    fun `the top speed reported is this session's own`() {
        assertEquals(11.0, scene(speeds = listOf(2.0, 6.0, 11.0)).topSpeedMps, 1e-9)
    }

    @Test
    fun `the track and the trajectory are projected into the same frame`() {
        // TrackMap.lineGeometry once projected timing lines at sea level while the
        // session frame sat at 900 m. The lever arm moved a gate sideways, which loses
        // a lap the once a fix lands on the line. Everything goes through one frame.
        val scene = scene()
        val trackEast = scene.centreline.map { it.x }
        val rideEast = scene.trajectory.map { it.enu.x }

        assertTrue(trackEast.isNotEmpty() && rideEast.isNotEmpty())
        assertTrue(
            scene.bounds.minEastM <= minOf(trackEast.min(), rideEast.min()),
            "the bounds do not contain both the track and the ride",
        )
        assertTrue(scene.bounds.maxEastM >= maxOf(trackEast.max(), rideEast.max()))
    }

    @Test
    fun `the bounds cover the track even where the rider never went`() {
        // A session that only used half the circuit must still draw the whole circuit,
        // or a rider cannot tell which half they are looking at.
        val scene = scene(rideMetres = listOf(0.0 to 0.0, 10.0 to 0.0))
        assertTrue(scene.bounds.widthM > 100.0, "the track was cropped to the ride")
    }

    @Test
    fun `a track kilometres from the ride is dropped, not framed alongside it`() {
        // 2026-10-30: a commute 15 km from Aruani produced a scene 11.8 km across. On
        // a phone that is the whole ride as a 140-pixel squiggle beside a 70-pixel
        // blob, with empty black between them — the map read as blank, and Parth
        // reported it as not drawing. It was drawing; it was drawing two subjects.
        val faraway = trackWithCentreline().copy(
            startFinish = startFinish().copy(centerLatDeg = originLat + 0.14),
            centerline = trackWithCentreline().centerline.map {
                it.copy(latDeg = it.latDeg + 0.14)
            },
        )
        val scene = scene(track = faraway)

        assertTrue(scene.centreline.isEmpty(), "the distant track was still drawn")
        assertTrue(scene.timingLines.isEmpty(), "its gates were still drawn")
        assertTrue(
            scene.bounds.widthM < 1_000 && scene.bounds.heightM < 1_000,
            "the scene is still framed on the track: " +
                "${scene.bounds.widthM.toInt()} x ${scene.bounds.heightM.toInt()} m",
        )
    }

    @Test
    fun `dropping a distant track says which track and how far`() {
        val faraway = trackWithCentreline().copy(
            centerline = trackWithCentreline().centerline.map {
                it.copy(latDeg = it.latDeg + 0.14)
            },
            startFinish = startFinish().copy(centerLatDeg = originLat + 0.14),
        )
        val notes = scene(track = faraway).notes

        assertTrue(notes.any { it.contains("Aruani Grid") }, notes.toString())
        assertTrue(notes.any { it.contains("km away") }, notes.toString())
        assertTrue(notes.any { it.contains("only your own line") }, notes.toString())
    }

    @Test
    fun `a track at the circuit is kept, however the ride wandered`() {
        // The threshold must not fire on the ordinary case: a rider in the paddock, or
        // one who rode out of the gate and back, is still at that track.
        val scene = scene()

        assertTrue(scene.centreline.isNotEmpty(), "the real track was dropped")
        assertTrue(scene.notes.none { it.contains("km away") }, scene.notes.toString())
    }

    @Test
    fun `a gate off the track is still kept, which is the case this must not break`() {
        // Aruani's import carries a trap 24.7 m off the circuit. Dropping distant
        // things must not drop that — finding it is why the map exists.
        val stray = startFinish().copy(
            name = "New trap (1)",
            centerLatDeg = originLat + 0.0002,
            centerLonDeg = originLon + 0.0002,
        )
        val scene = scene(track = trackWithCentreline().copy(unclassifiedLines = listOf(stray)))

        assertTrue(scene.timingLines.any { it.geometry.name == "New trap (1)" })
    }

    @Test
    fun `an assumed track width is stated as an assumption`() {
        val notes = scene().notes
        assertTrue(
            notes.any { it.contains("assumed") && it.contains("width") },
            "the width is presented as a measurement: $notes",
        )
    }

    @Test
    fun `the sampling caveat is always present`() {
        // At 1 Hz and 100 km/h consecutive fixes are 28 m apart. Without this note the
        // picture implies a smooth path nobody observed.
        assertTrue(scene().notes.contains(MapScene.SAMPLING_NOTE))
        assertTrue(scene(track = null).notes.contains(MapScene.SAMPLING_NOTE))
    }

    @Test
    fun `a track with no centreline says so instead of drawing nothing`() {
        val scene = scene(track = trackWithoutCentreline())

        assertTrue(scene.centreline.isEmpty())
        assertTrue(scene.trajectory.isNotEmpty(), "the ride was lost with the centreline")
        assertTrue(scene.notes.any { it.contains("no centreline") }, scene.notes.toString())
    }

    @Test
    fun `a gate with no bearing is flagged, because its drawn angle is a guess`() {
        val track = trackWithCentreline().copy(
            startFinish = startFinish().copy(bearingDeg = null),
        )
        val scene = scene(track = track)

        assertFalse(scene.timingLines.single().geometry.bearingKnown)
        assertTrue(scene.timingLines.single().label.contains("no bearing"))
        assertTrue(scene.notes.any { it.contains("dashed") }, scene.notes.toString())
    }

    @Test
    fun `the start finish is distinguishable from every other gate`() {
        val track = trackWithCentreline().copy(
            sectors = listOf(startFinish().copy(name = "sector 1")),
        )
        val scene = scene(track = track)

        assertEquals(2, scene.timingLines.size)
        assertEquals(1, scene.timingLines.count { it.isStartFinish })
        assertEquals("start/finish", scene.timingLines.first { it.isStartFinish }.geometry.name)
    }

    @Test
    fun `an unclassified line is drawn, not quietly dropped`() {
        // RaceChrono imports arrive with traps nobody has assigned a role to. A trap
        // in the infield is exactly the thing a rider needs to see.
        val track = trackWithCentreline().copy(
            unclassifiedLines = listOf(startFinish().copy(name = "New trap (1)")),
        )
        assertEquals(2, scene(track = track).timingLines.size)
    }

    @Test
    fun `ODbL attribution travels with the scene`() {
        // The obligation is in the track file, and a renderer that does not carry it
        // through cannot discharge it.
        val track = trackWithCentreline().copy(attribution = "© OpenStreetMap contributors")
        assertEquals("© OpenStreetMap contributors", scene(track = track).attribution)
    }

    @Test
    fun `a session with no fixes and no track is empty rather than a crash`() {
        val scene = MapScene.of(emptyList(), null, frame)
        assertTrue(scene.isEmpty)
        assertTrue(scene.notes.isNotEmpty(), "even an empty map explains itself")
    }

    @Test
    fun `a gate far from the circuit is inside the bounds, not cropped out`() {
        // Aruani's RaceChrono import carried a second trap 24.7 m off the track, in
        // the infield. Finding that is one of the reasons the map exists; a scene that
        // frames only the ride would hide it.
        val stray = startFinish().copy(
            name = "New trap (1)",
            centerLatDeg = originLat + 0.01,
            centerLonDeg = originLon + 0.01,
        )
        val scene = scene(track = trackWithCentreline().copy(unclassifiedLines = listOf(stray)))

        val strayLine = scene.timingLines.first { it.geometry.name == "New trap (1)" }
        assertTrue(scene.bounds.maxEastM >= strayLine.geometry.centre.x, "the stray gate was cropped")
        assertTrue(scene.bounds.maxNorthM >= strayLine.geometry.centre.y)
    }

    // ---- the scale bar ----------------------------------------------------------------

    @Test
    fun `a scale bar is labelled with a number a rider can read a distance off`() {
        assertEquals(100.0, MapScene.niceScaleMetres(137.0), 1e-9)
        assertEquals(50.0, MapScene.niceScaleMetres(44.0), 1e-9)
        assertEquals(1000.0, MapScene.niceScaleMetres(900.0), 1e-9)
        assertEquals(2.0, MapScene.niceScaleMetres(2.4), 1e-9)
    }

    @Test
    fun `a nonsense scale does not produce a nonsense bar`() {
        assertEquals(1.0, MapScene.niceScaleMetres(0.0), 1e-9)
        assertEquals(1.0, MapScene.niceScaleMetres(-5.0), 1e-9)
        assertEquals(1.0, MapScene.niceScaleMetres(Double.NaN), 1e-9)
    }

    // ---- placing a point by touching the map -----------------------------------------

    @Test
    fun `unproject is the exact inverse of project`() {
        // A rider places a start/finish by touching the map. A tap that lands a few
        // metres from where the finger went is a gate a few metres from where they
        // meant it, and the metres are the whole point of placing it by hand.
        val bounds = scene().bounds
        val w = 1080.0
        val h = 1400.0

        for (p in scene().centreline + scene().trajectory.map { it.enu }) {
            val (x, y) = bounds.project(p, w, h)
            val back = bounds.unproject(x, y, w, h)
            assertEquals(p.x, back.x, 1e-6, "east drifted")
            assertEquals(p.y, back.y, 1e-6, "north drifted")
        }
    }

    @Test
    fun `unproject puts the top of the screen to the north`() {
        val bounds = scene().bounds
        val high = bounds.unproject(500.0, 100.0, 1080.0, 1400.0)
        val low = bounds.unproject(500.0, 1300.0, 1080.0, 1400.0)

        assertTrue(high.y > low.y, "the map is drawn upside down")
    }

    // ---- the colour ramp ----------------------------------------------------------------

    @Test
    fun `the colour ramp runs blue to yellow and the two renderers agree on it`() {
        val slow = SpeedScale.rgb(0.0)
        val fast = SpeedScale.rgb(1.0)

        // Blue at rest: more blue than red. Yellow flat out: more red than blue.
        assertTrue((slow and 0xff) > (slow shr 16 and 0xff), "slow is not blue")
        assertTrue((fast shr 16 and 0xff) > (fast and 0xff), "fast is not yellow")
        assertEquals("#%06x".format(slow), SpeedScale.hex(0.0))
        assertEquals("#%06x".format(fast), SpeedScale.hex(1.0))
    }

    @Test
    fun `the ramp clamps rather than wrapping`() {
        assertEquals(SpeedScale.rgb(0.0), SpeedScale.rgb(-1.0))
        assertEquals(SpeedScale.rgb(1.0), SpeedScale.rgb(5.0))
    }

    // ---- fixtures -----------------------------------------------------------------------

    // ── fixes the receiver reported no speed for ─────────────────────────────────────

    /**
     * One missing speed used to make the whole scene unusable: `maxOfOrNull` returns
     * NaN if any element is NaN, every fraction became NaN, and `SpeedScale.rgb` threw
     * "Cannot round NaN value" on the first fix. 49 of 2907 records on
     * road-bangalore-pocket-r3 and 9 of 800 on the Pixel walk carry no speed, so this
     * is what an ordinary session looks like.
     */
    @Test
    fun `one missing speed does not poison the top speed or the colours`() {
        val scene = scene(speeds = listOf(10.0, Double.NaN, 30.0))

        assertEquals(30.0, scene.topSpeedMps, 1e-9)
        assertTrue(scene.topSpeedKnown)
        assertEquals(1.0 / 3.0, scene.trajectory[0].speedFraction, 1e-9)
        assertEquals(1.0, scene.trajectory[2].speedFraction, 1e-9)
        // Every fix is coloured without throwing.
        scene.trajectory.forEach { SpeedScale.rgb(it.speedFraction) }
    }

    @Test
    fun `a fix with no speed is not given one`() {
        val missing = scene(speeds = listOf(10.0, Double.NaN, 30.0)).trajectory[1]

        assertFalse(missing.speedKnown)
        // Not 0 ("slowest") and not 1: a number here would be a measurement nobody made.
        assertTrue(missing.speedFraction.isNaN())
        assertEquals(SpeedScale.NO_SPEED_RGB, SpeedScale.rgb(missing.speedFraction))
    }

    @Test
    fun `grey is outside the ramp, so it cannot be read as a speed`() {
        val ramp = (0..100).map { SpeedScale.rgb(it / 100.0) }.toSet()
        assertFalse(SpeedScale.NO_SPEED_RGB in ramp)
        assertEquals(SpeedScale.NO_SPEED_RGB, SpeedScale.rgb(Double.POSITIVE_INFINITY))
    }

    @Test
    fun `missing speeds are counted and said next to the picture`() {
        val scene = scene(speeds = listOf(10.0, Double.NaN, Double.NaN, 30.0))

        assertEquals(2, scene.fixesWithoutSpeed)
        assertTrue(scene.notes.any { it.contains("no speed reported for 2 of 4 fixes") }, "${scene.notes}")
    }

    @Test
    fun `a scene with every speed present says nothing about missing ones`() {
        val scene = scene()
        assertEquals(0, scene.fixesWithoutSpeed)
        assertFalse(scene.notes.any { it.contains("no speed") })
    }

    @Test
    fun `a session with no speed at all does not claim a top speed`() {
        // It used to print "top 0 km/h": the ramp's floor, presented as a measurement.
        val scene = scene(speeds = listOf(Double.NaN, Double.NaN, Double.NaN))

        assertFalse(scene.topSpeedKnown)
        assertTrue(scene.topSpeedMps.isFinite())
        assertTrue(scene.trajectory.all { it.speedFraction.isNaN() })
    }

    private fun scene(
        speeds: List<Double> = listOf(10.0, 20.0, 30.0),
        rideMetres: List<Pair<Double, Double>>? = null,
        track: TrackDefinition? = trackWithCentreline(),
    ): MapScene {
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * Math.cos(Math.toRadians(originLat)))
        val ride = rideMetres ?: speeds.indices.map { it * 20.0 to 0.0 }
        val fixes = ride.mapIndexed { i, (east, north) ->
            MapFix(
                latDeg = originLat + north * latPerM,
                lonDeg = originLon + east * lonPerM,
                speedMps = speeds.getOrElse(i) { speeds.lastOrNull() ?: 0.0 },
                tSeconds = i.toDouble(),
                // No reported speed accuracy, so every phase is UNKNOWN and these
                // scenes keep the plain speed ramp. RidePhaseTest covers the
                // classification itself; this helper is about framing and colour.
                speedAccuracyMps = Double.NaN,
            )
        }
        return MapScene.of(fixes, track, frame)
    }

    private fun startFinish() = TrackLine(
        name = "start/finish",
        centerLatDeg = originLat,
        centerLonDeg = originLon,
        bearingDeg = 271.0,
        widthM = 42.0,
        uniDirectional = true,
    )

    private fun trackWithoutCentreline() = TrackDefinition(
        id = "aruani",
        name = "Aruani Grid",
        source = TrackSource.LEARNED_FROM_RIDING,
        startFinish = startFinish(),
    )

    /** A 200 m square, so the bounds are easy to reason about. */
    private fun trackWithCentreline(): TrackDefinition {
        val latPerM = 1.0 / 110_574.0
        val lonPerM = 1.0 / (111_320.0 * Math.cos(Math.toRadians(originLat)))
        val corners = listOf(
            0.0 to 0.0, 200.0 to 0.0, 200.0 to 200.0, 0.0 to 200.0, 0.0 to 0.0,
        )
        return trackWithoutCentreline().copy(
            centerline = corners.mapIndexed { i, (east, north) ->
                TrackPoint(
                    sM = i * 200.0,
                    latDeg = originLat + north * latPerM,
                    lonDeg = originLon + east * lonPerM,
                    headingDeg = 0.0,
                    curvaturePerM = 0.0,
                )
            },
        )
    }
}
