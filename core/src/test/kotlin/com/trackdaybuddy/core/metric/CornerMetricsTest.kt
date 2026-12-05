package com.trackdaybuddy.core.metric

import com.trackdaybuddy.core.corner.RiddenLap
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.sqrt

/**
 * The corner × lap table, and the summaries over it.
 *
 * Two things are under test and they pull in opposite directions. The table has to
 * carry real measurements, because the replay harness develops against them and a
 * fixture will one day validate them. And none of those measurements may leave as a
 * [Metric] a rider could read, because none of them has been checked at a track.
 */
class CornerMetricsTest {

    private fun table(laps: Int = 6, rightHandPenalty: Double = 0.0) =
        CornerMetrics.build(
            RiddenLap.trace(
                (0 until laps).map {
                    RiddenLap.lap(
                        lapIndex = it,
                        startSeconds = it * 100.0,
                        rightHandPenalty = rightHandPenalty,
                    )
                },
            ),
            RiddenLap.segmentation,
        )

    @Test
    fun `there is a row for every corner on every lap`() {
        val t = table(laps = 6)
        assertEquals(6 * RiddenLap.segmentation.corners.size, t.rows.size)
        assertEquals(RiddenLap.segmentation.corners.size, t.corners.size)
    }

    @Test
    fun `the raw measurements are there`() {
        // The harness needs these to develop against, and a fixture will one day
        // validate them. They are measurements, not metrics, and nothing shows them
        // to a rider.
        for (row in table().rows) {
            assertEquals(RiddenLap.CORNER_MPS, row.raw.minSpeedMps, 1.5)
            assertTrue(row.raw.brakePointSM != null, "corner ${row.cornerIndex} lost its braking")
            assertTrue(row.radiusM > 0 && row.radiusM.isFinite())
        }
    }

    @Test
    fun `not one metric in the table can be shown`() {
        val t = table()
        val shown = t.rows.flatMap {
            listOf(it.minSpeed, it.exitSpeed, it.brakePoint, it.brakeDistance, it.meanDeceleration)
        }.filterIsInstance<Metric.Known>()

        assertTrue(
            shown.isEmpty(),
            "${shown.size} metrics would reach a rider without ever being checked at a track",
        )
    }

    @Test
    fun `nor can the summaries or the asymmetry`() {
        val t = table()
        for (corner in t.corners) {
            assertTrue(corner.minSpeedConsistency is Metric.Suppressed)
            assertTrue(corner.brakePointConsistency is Metric.Suppressed)
        }
        assertTrue(t.leftRightAsymmetry is Metric.Suppressed)
    }

    @Test
    fun `a metric that could be computed is suppressed for not being validated`() {
        // As opposed to a metric that could not be computed, which keeps its own more
        // useful reason. The difference matters: one is waiting on a trackday, the
        // other is waiting on the rider.
        val row = table().rows.first()
        assertEquals(
            SuppressionReason.NOT_VALIDATED,
            (row.minSpeed as Metric.Suppressed).reason,
        )
    }

    @Test
    fun `a corner that was never braked for keeps the reason it could not be measured`() {
        val flatOut = CornerMetrics.build(
            RiddenLap.trace((0 until 6).map {
                RiddenLap.lap(lapIndex = it, startSeconds = it * 100.0, flatOut = true)
            }),
            RiddenLap.segmentation,
        )

        for (row in flatOut.rows) {
            assertEquals(
                SuppressionReason.CORNER_NOT_SEGMENTED,
                (row.brakePoint as Metric.Suppressed).reason,
                "corner ${row.cornerIndex} blamed validation for a brake point that does not exist",
            )
        }
    }

    @Test
    fun `sigma needs five passes before it describes the rider`() {
        val four = CornerMetrics.sigmaOf(listOf(1.0, 2.0, 3.0, 4.0))
        assertEquals(SuppressionReason.INSUFFICIENT_LAPS, (four as Metric.Suppressed).reason)

        val five = CornerMetrics.sigmaOf(listOf(10.0, 12.0, 14.0, 16.0, 18.0))
        val known = five as Metric.Known
        // 10, 12, 14, 16, 18: mean 14, squared deviations 16+4+0+4+16 = 40, sample
        // variance 40/4 = 10, so σ = sqrt(10) = 3.162.
        assertEquals(sqrt(10.0), known.value, 1e-9)
        // And σ's own standard error is σ/sqrt(2(n-1)) — on five laps that is a third
        // of σ, which is why "your brake point varies by 18 m" needs five laps.
        assertEquals(sqrt(10.0) / sqrt(8.0), known.uncertainty, 1e-9)
    }

    @Test
    fun `identical passes have no scatter`() {
        val same = CornerMetrics.sigmaOf(List(6) { 12.0 }) as Metric.Known
        assertEquals(0.0, same.value, 1e-12)
    }

    @Test
    fun `asymmetry needs three laps`() {
        val two = CornerMetrics.asymmetryOf(summaries(), lapCount = 2)
        assertEquals(SuppressionReason.INSUFFICIENT_LAPS, (two as Metric.Suppressed).reason)
    }

    @Test
    fun `a track that turns only one way has no asymmetry to report`() {
        // The rounded rectangle is four left-handers. There is nothing to compare the
        // rider's lefts against, and inventing a number here would be worse than none.
        val oneWay = summaries().filter { it.isLeft }
        val result = CornerMetrics.asymmetryOf(oneWay, lapCount = 6)

        assertEquals(SuppressionReason.CORNER_NOT_SEGMENTED, (result as Metric.Suppressed).reason)
        assertTrue(result.detail.contains("only one way"), result.detail)
    }

    @Test
    fun `asymmetry is positive when the rider carries more speed through the lefts`() {
        // Lefts at 15.0 and 16.0 m/s, rights at 12.0, all on a 25 m radius.
        // Normalised by sqrt(25) = 5: lefts 3.0 and 3.2, rights 2.4.
        // (3.1 - 2.4) * 5 = 3.5 m/s at a typical corner of this track.
        val known = CornerMetrics.asymmetryOf(summaries(), lapCount = 6) as Metric.Known

        assertEquals(3.5, known.value, 1e-9)
        // Standard error: the lefts vary, the rights do not.
        // var(3.0, 3.2) = 0.02, se² = 0.01, sigma = sqrt(0.01) * 5 = 0.5.
        assertEquals(0.5, known.uncertainty, 1e-9)
    }

    @Test
    fun `asymmetry removes the geometry, not just the speed`() {
        // The same rider, on a track whose lefts happen to be far faster corners than
        // its rights. Raw minimum speeds would call that a huge asymmetry; after
        // dividing by sqrt(R) there is none, because the rider did nothing different.
        val geometryOnly = listOf(
            summary(0, isLeft = true, radiusM = 100.0, speed = 30.0),
            summary(1, isLeft = false, radiusM = 25.0, speed = 15.0),
            summary(2, isLeft = true, radiusM = 100.0, speed = 30.0),
            summary(3, isLeft = false, radiusM = 25.0, speed = 15.0),
        )
        val known = CornerMetrics.asymmetryOf(geometryOnly, lapCount = 6) as Metric.Known

        assertEquals(0.0, known.value, 1e-9)
    }

    @Test
    fun `a difference smaller than its own uncertainty is not meaningful`() {
        assertFalse(CornerMetrics.isMeaningful(Metric.known(0.2, 0.5)))
        assertTrue(CornerMetrics.isMeaningful(Metric.known(3.5, 0.5)))
        assertFalse(CornerMetrics.isMeaningful(Metric.suppressed(SuppressionReason.GNSS_GAP)))
    }

    @Test
    fun `the same session builds the same table`() {
        assertEquals(table(), table())
    }

    private fun summaries() = listOf(
        summary(0, isLeft = true, radiusM = 25.0, speed = 15.0),
        summary(1, isLeft = true, radiusM = 25.0, speed = 16.0),
        summary(2, isLeft = false, radiusM = 25.0, speed = 12.0),
        summary(3, isLeft = false, radiusM = 25.0, speed = 12.0),
    )

    private fun summary(index: Int, isLeft: Boolean, radiusM: Double, speed: Double) =
        CornerSummary(
            cornerIndex = index,
            isLeft = isLeft,
            radiusM = radiusM,
            passes = 6,
            minSpeedConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
            brakePointConsistency = Metric.suppressed(SuppressionReason.NOT_VALIDATED),
            meanMinSpeedMps = speed,
        )

    // ---- MetricExposure --------------------------------------------------------

    private fun tableShown(laps: Int = 6, flatOut: Boolean = false): MetricTable =
        CornerMetrics.build(
            RiddenLap.trace(
                (0 until laps).map {
                    RiddenLap.lap(lapIndex = it, startSeconds = it * 100.0, flatOut = flatOut)
                },
            ),
            RiddenLap.segmentation,
            MetricExposure.SHOW_UNVALIDATED,
        )

    @Test
    fun `with the exposure open the table carries the computed values, and only those`() {
        val t = tableShown()
        for (row in t.rows) {
            val min = row.minSpeed as Metric.Known
            assertEquals(row.raw.minSpeedMps, min.value, 0.0)
            assertEquals(row.raw.speedAccuracyMps, min.uncertainty, 0.0)
            assertTrue(row.exitSpeed is Metric.Known)
        }
        for (corner in t.corners) {
            assertTrue(corner.minSpeedConsistency is Metric.Known)
            assertTrue(corner.brakePointConsistency is Metric.Known)
        }
        // The synthetic circuit turns only left, so there is nothing to compare, and
        // that is a statement about the ride that the open gate has to leave alone.
        assertEquals(
            SuppressionReason.CORNER_NOT_SEGMENTED,
            (t.leftRightAsymmetry as Metric.Suppressed).reason,
        )
    }

    @Test
    fun `with the exposure open a corner that was not braked for still says so`() {
        for (row in tableShown(flatOut = true).rows) {
            assertEquals(
                SuppressionReason.CORNER_NOT_SEGMENTED,
                (row.brakePoint as Metric.Suppressed).reason,
                "corner ${row.cornerIndex}: opening the gate replaced a real reason",
            )
        }
    }

    @Test
    fun `with the exposure open too few laps is still too few laps`() {
        // Two laps: sigma needs five passes and the asymmetry needs three laps.
        val t = tableShown(laps = 2)
        for (corner in t.corners) {
            assertEquals(
                SuppressionReason.INSUFFICIENT_LAPS,
                (corner.minSpeedConsistency as Metric.Suppressed).reason,
            )
        }
        assertEquals(
            SuppressionReason.INSUFFICIENT_LAPS,
            (t.leftRightAsymmetry as Metric.Suppressed).reason,
        )
    }

    @Test
    fun `the open table never hides what the strict table showed or explained`() {
        // The seam test. For each scenario build both tables from the same ride and
        // compare every metric slot: whatever strict suppressed for a reason other than
        // NOT_VALIDATED must be identical in the open one, and whatever strict showed
        // must still be shown, equal.
        for ((laps, flatOut) in listOf(6 to false, 6 to true, 2 to false, 1 to true)) {
            val ridden = RiddenLap.trace(
                (0 until laps).map {
                    RiddenLap.lap(lapIndex = it, startSeconds = it * 100.0, flatOut = flatOut)
                },
            )
            val strict = CornerMetrics.build(ridden, RiddenLap.segmentation)
            val open = CornerMetrics.build(ridden, RiddenLap.segmentation, MetricExposure.SHOW_UNVALIDATED)

            fun check(what: String, s: Metric, o: Metric) {
                if (s is Metric.Suppressed && s.reason == SuppressionReason.NOT_VALIDATED) {
                    assertTrue(o is Metric.Known, "$what: strict said NOT_VALIDATED, open gave $o")
                } else {
                    assertEquals(s, o, "$what (laps=$laps flatOut=$flatOut) differs between settings")
                }
            }
            assertEquals(strict.rows.size, open.rows.size)
            for ((a, b) in strict.rows.zip(open.rows)) {
                check("minSpeed", a.minSpeed, b.minSpeed)
                check("exitSpeed", a.exitSpeed, b.exitSpeed)
                check("brakePoint", a.brakePoint, b.brakePoint)
                check("brakeDistance", a.brakeDistance, b.brakeDistance)
                check("meanDeceleration", a.meanDeceleration, b.meanDeceleration)
                assertEquals(a.raw, b.raw, "the raw measurement must not depend on exposure")
            }
            for ((a, b) in strict.corners.zip(open.corners)) {
                check("minSpeedConsistency", a.minSpeedConsistency, b.minSpeedConsistency)
                check("brakePointConsistency", a.brakePointConsistency, b.brakePointConsistency)
            }
            check("asymmetry", strict.leftRightAsymmetry, open.leftRightAsymmetry)
        }
    }
}
