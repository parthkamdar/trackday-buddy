package com.trackdaybuddy.core.gnss

import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import org.junit.jupiter.api.assertThrows
import kotlin.math.abs
import kotlin.math.sqrt
import kotlin.random.Random

/** The four-unknown solve, against cases whose answers are known without it. */
class WeightedLeastSquares4Test {

    @Test
    fun `an exactly determined system is solved exactly`() {
        val truth = doubleArrayOf(1.5, -2.25, 0.75, 400.0)
        val lsq = WeightedLeastSquares4()
        val rows = listOf(
            doubleArrayOf(1.0, 0.0, 0.0, 1.0),
            doubleArrayOf(0.0, 1.0, 0.0, 1.0),
            doubleArrayOf(0.0, 0.0, 1.0, 1.0),
            doubleArrayOf(1.0, 1.0, 1.0, 1.0),
        )
        for (row in rows) lsq.add(row, dot(row, truth), 1.0)
        val solution = requireNotNull(lsq.solve())
        for (i in 0 until 4) assertEquals(truth[i], solution.estimate[i], 1e-9, "unknown $i")
        assertEquals(0, solution.degreesOfFreedom)
        assertEquals(0.0, solution.weightedResidualSumOfSquares, 1e-9)
    }

    @Test
    fun `fewer than four observations has no solution and says so`() {
        val lsq = WeightedLeastSquares4()
        for (i in 0 until 3) {
            lsq.add(doubleArrayOf(1.0, i.toDouble(), 0.0, 1.0), 1.0, 1.0)
            assertNull(lsq.solve(), "${i + 1} observations cannot fix four unknowns")
        }
    }

    @Test
    fun `a singular system has no solution rather than a wrong one`() {
        val lsq = WeightedLeastSquares4()
        // Four copies of one row: rank 1.
        repeat(6) { lsq.add(doubleArrayOf(0.3, 0.4, 0.5, 1.0), 2.0, 1.0) }
        assertNull(lsq.solve())
    }

    @Test
    fun `weights shift the answer towards the trusted observation`() {
        // Two contradictory observations of the same quantity, one trusted ten times
        // more. The answer must land ten times nearer it.
        fun solveWith(weightA: Double, weightB: Double): Double {
            val lsq = WeightedLeastSquares4()
            lsq.add(doubleArrayOf(1.0, 0.0, 0.0, 0.0), 10.0, weightA)
            lsq.add(doubleArrayOf(1.0, 0.0, 0.0, 0.0), 20.0, weightB)
            lsq.add(doubleArrayOf(0.0, 1.0, 0.0, 0.0), 0.0, 1.0)
            lsq.add(doubleArrayOf(0.0, 0.0, 1.0, 0.0), 0.0, 1.0)
            lsq.add(doubleArrayOf(0.0, 0.0, 0.0, 1.0), 0.0, 1.0)
            return requireNotNull(lsq.solve()).estimate[0]
        }
        assertEquals(15.0, solveWith(1.0, 1.0), 1e-9)
        assertEquals(10.909, solveWith(100.0, 10.0), 1e-3)
        assertEquals(19.091, solveWith(10.0, 100.0), 1e-3)
    }

    @Test
    fun `the residual sum of squares matches a direct recomputation`() {
        // The solve derives r'Wr algebraically rather than re-walking the observations,
        // which is the kind of shortcut that is right until it is not.
        val random = Random(7)
        val lsq = WeightedLeastSquares4()
        val rows = mutableListOf<DoubleArray>()
        val values = mutableListOf<Double>()
        val weights = mutableListOf<Double>()
        repeat(12) {
            val row = DoubleArray(4) { random.nextDouble() * 2.0 - 1.0 }
            row[3] = 1.0
            val value = random.nextDouble() * 10.0
            val weight = 1.0 / (0.2 + random.nextDouble())
            rows += row
            values += value
            weights += weight
            lsq.add(row, value, weight)
        }
        val solution = requireNotNull(lsq.solve())
        var direct = 0.0
        for (i in rows.indices) {
            val residual = values[i] - dot(rows[i], solution.estimate)
            direct += weights[i] * residual * residual
        }
        assertEquals(direct, solution.weightedResidualSumOfSquares, direct * 1e-9)
        assertEquals(8, solution.degreesOfFreedom)
    }

    @Test
    fun `the covariance is the inverse of the normal matrix`() {
        val random = Random(11)
        val lsq = WeightedLeastSquares4()
        val rows = mutableListOf<DoubleArray>()
        val weights = mutableListOf<Double>()
        repeat(9) {
            val row = DoubleArray(4) { random.nextDouble() * 2.0 - 1.0 }
            row[3] = 1.0
            val weight = 0.5 + random.nextDouble()
            rows += row
            weights += weight
            lsq.add(row, random.nextDouble(), weight)
        }
        val solution = requireNotNull(lsq.solve())

        // Rebuild H'WH here and require covariance x normal = identity.
        val normal = Array(4) { DoubleArray(4) }
        for (k in rows.indices) {
            for (i in 0 until 4) {
                for (j in 0 until 4) {
                    normal[i][j] += weights[k] * rows[k][i] * rows[k][j]
                }
            }
        }
        for (i in 0 until 4) {
            for (j in 0 until 4) {
                var product = 0.0
                for (k in 0 until 4) product += solution.covariance(i, k) * normal[k][j]
                assertEquals(if (i == j) 1.0 else 0.0, product, 1e-9, "($i,$j)")
            }
        }
    }

    @Test
    fun `sigma along a direction accounts for the correlations`() {
        // Two unknowns made nearly degenerate by the geometry: their difference is well
        // determined and each alone is not. A quadrature sum of the axis sigmas would
        // say the difference is badly known, and it is not.
        val lsq = WeightedLeastSquares4()
        lsq.add(doubleArrayOf(1.0, 1.0, 0.0, 0.0), 10.0, 1.0)
        lsq.add(doubleArrayOf(1.0, 1.0001, 0.0, 0.0), 10.0, 1.0)
        lsq.add(doubleArrayOf(1.0, -1.0, 0.0, 0.0), 0.0, 1.0)
        lsq.add(doubleArrayOf(0.0, 0.0, 1.0, 0.0), 0.0, 1.0)
        lsq.add(doubleArrayOf(0.0, 0.0, 0.0, 1.0), 0.0, 1.0)
        val solution = requireNotNull(lsq.solve())

        val alongSum = solution.sigmaAlong(doubleArrayOf(1.0, 1.0, 0.0, 0.0))
        val axisQuadrature = sqrt(solution.variance(0) + solution.variance(1))
        assertTrue(
            alongSum < axisQuadrature,
            "the well-determined combination ($alongSum) must be tighter than the " +
                "quadrature sum of the axes ($axisQuadrature)",
        )
    }

    @Test
    fun `a weight or an observation that is not a number is refused at the door`() {
        val lsq = WeightedLeastSquares4()
        val row = doubleArrayOf(1.0, 0.0, 0.0, 1.0)
        assertThrows<IllegalArgumentException> { lsq.add(row, 1.0, 0.0) }
        assertThrows<IllegalArgumentException> { lsq.add(row, 1.0, -1.0) }
        assertThrows<IllegalArgumentException> { lsq.add(row, 1.0, Double.NaN) }
        assertThrows<IllegalArgumentException> { lsq.add(row, Double.NaN, 1.0) }
        assertThrows<IllegalArgumentException> { lsq.add(doubleArrayOf(1.0, 2.0), 1.0, 1.0) }
        assertThrows<IllegalArgumentException> {
            lsq.add(doubleArrayOf(1.0, Double.POSITIVE_INFINITY, 0.0, 1.0), 1.0, 1.0)
        }
        assertEquals(0, lsq.observationCount, "nothing refused may have been accumulated")
    }

    @Test
    fun `an over-determined noisy system converges on the truth`() {
        val truth = doubleArrayOf(24.0, -9.0, 0.3, -388.0)
        val random = Random(99)
        var worst = 0.0
        repeat(50) {
            val lsq = WeightedLeastSquares4()
            repeat(20) {
                val row = doubleArrayOf(
                    random.nextDouble() * 2.0 - 1.0,
                    random.nextDouble() * 2.0 - 1.0,
                    random.nextDouble() * 2.0 - 1.0,
                    1.0,
                )
                val noise = (random.nextDouble() * 2.0 - 1.0) * 0.5
                lsq.add(row, dot(row, truth) + noise, 1.0 / (0.3 * 0.3))
            }
            val solution = requireNotNull(lsq.solve())
            for (i in 0 until 4) {
                worst = maxOf(worst, abs(solution.estimate[i] - truth[i]))
            }
        }
        assertTrue(worst < 1.5, "worst error across 50 trials was $worst")
    }

    private fun dot(row: DoubleArray, x: DoubleArray): Double {
        var sum = 0.0
        for (i in 0 until 4) sum += row[i] * x[i]
        return sum
    }
}
