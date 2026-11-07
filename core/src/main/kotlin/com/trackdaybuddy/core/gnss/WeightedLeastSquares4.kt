package com.trackdaybuddy.core.gnss

import kotlin.math.sqrt

/**
 * Weighted least squares over exactly four unknowns.
 *
 * Four, because the Doppler observation equation has four: the receiver's velocity in
 * three axes and its clock drift. Fixing the size is the point rather than a shortcut —
 * a general matrix library in `:core` would be a dependency, an allocation pattern and
 * a numerical-stability question that this project has no second use for, and the whole
 * solve is twenty lines of Cholesky when the size is known.
 *
 * Observations are accumulated into the normal equations as they arrive, so nothing is
 * held per epoch beyond a 4x4 and two 4-vectors.
 *
 * ## Why normal equations rather than QR
 *
 * Forming `HᵀWH` squares the condition number, which for a badly posed problem is a
 * real objection. It does not bite here: the rows are unit line-of-sight vectors and a
 * 1, so the matrix is dimensionless and well scaled by construction, and the condition
 * number is the geometry's — exactly the quantity reported as DOP and gated on. A
 * geometry bad enough for the squaring to matter is a geometry already rejected.
 */
public class WeightedLeastSquares4 {

    /** Upper triangle of HᵀWH, row-major 4x4 (the lower half is mirrored on solve). */
    private val normal = DoubleArray(16)
    private val rhs = DoubleArray(4)
    private var observations = 0
    private var weightedSquareSum = 0.0

    public val observationCount: Int get() = observations

    /**
     * Adds one observation.
     *
     * @param row the four partial derivatives of the modelled observation with respect
     *   to the unknowns.
     * @param observation the measured value minus everything already modelled.
     * @param weight `1 / sigma^2`. Must be finite and positive; an observation whose
     *   uncertainty the receiver did not report has no weight and is not an observation.
     */
    public fun add(row: DoubleArray, observation: Double, weight: Double) {
        require(row.size == 4) { "design row must have four terms, had ${row.size}" }
        require(weight.isFinite() && weight > 0.0) { "weight must be positive, was $weight" }
        require(observation.isFinite()) { "observation must be finite, was $observation" }
        for (i in 0 until 4) {
            require(row[i].isFinite()) { "design row term $i is not finite" }
        }
        for (i in 0 until 4) {
            rhs[i] += weight * row[i] * observation
            for (j in i until 4) {
                normal[i * 4 + j] += weight * row[i] * row[j]
            }
        }
        weightedSquareSum += weight * observation * observation
        observations++
    }

    /**
     * The estimate and its covariance, or null if the geometry is singular.
     *
     * Null means the four unknowns are not separable from the observations given — four
     * satellites in a line, or fewer than four altogether. It is not an error condition
     * to be retried; it is the honest answer that this epoch does not contain a
     * velocity.
     */
    public fun solve(): Solution? {
        if (observations < 4) return null
        val l = cholesky(normal) ?: return null
        val estimate = forwardThenBackSubstitute(l, rhs)
        val covariance = inverseFromCholesky(l)

        // Weighted sum of squared residuals, without re-walking the observations:
        //   r'Wr = y'Wy - x'(H'Wy)
        // which is exact for the least-squares solution.
        var chiSquare = weightedSquareSum
        for (i in 0 until 4) chiSquare -= estimate[i] * rhs[i]
        return Solution(
            estimate = estimate,
            covariance = covariance,
            observationCount = observations,
            weightedResidualSumOfSquares = if (chiSquare > 0.0) chiSquare else 0.0,
        )
    }

    public class Solution(
        /** The four unknowns, in the order the design rows used. */
        public val estimate: DoubleArray,
        /** `(H'WH)^-1`, row-major 4x4. Variances on the diagonal. */
        public val covariance: DoubleArray,
        public val observationCount: Int,
        /** `r'Wr`. Distributed as chi-square on [degreesOfFreedom] if the sigmas are right. */
        public val weightedResidualSumOfSquares: Double,
    ) {
        public val degreesOfFreedom: Int get() = observationCount - 4

        public fun variance(index: Int): Double = covariance[index * 4 + index]

        public fun covariance(i: Int, j: Int): Double = covariance[i * 4 + j]

        /**
         * One sigma on a scalar `d . x`, from the full covariance.
         *
         * Speed is the length of a velocity, so its uncertainty is the velocity
         * covariance projected onto the direction of travel — not the quadrature sum of
         * the three axis sigmas, which ignores the correlations and in this geometry
         * they are large.
         */
        public fun sigmaAlong(direction: DoubleArray): Double {
            require(direction.size == 4) { "direction must have four terms" }
            var variance = 0.0
            for (i in 0 until 4) {
                for (j in 0 until 4) {
                    variance += direction[i] * covariance(i, j) * direction[j]
                }
            }
            return if (variance > 0.0) sqrt(variance) else 0.0
        }
    }

    public companion object {
        /** Lower-triangular Cholesky factor of a symmetric 4x4, or null if not positive definite. */
        private fun cholesky(upper: DoubleArray): DoubleArray? {
            val l = DoubleArray(16)
            for (i in 0 until 4) {
                for (j in 0..i) {
                    var sum = upper[j * 4 + i] // j <= i, and only the upper triangle is filled
                    for (k in 0 until j) sum -= l[i * 4 + k] * l[j * 4 + k]
                    if (i == j) {
                        if (sum <= 0.0 || !sum.isFinite()) return null
                        l[i * 4 + j] = sqrt(sum)
                    } else {
                        l[i * 4 + j] = sum / l[j * 4 + j]
                    }
                }
            }
            return l
        }

        private fun forwardThenBackSubstitute(l: DoubleArray, b: DoubleArray): DoubleArray {
            val z = DoubleArray(4)
            for (i in 0 until 4) {
                var sum = b[i]
                for (k in 0 until i) sum -= l[i * 4 + k] * z[k]
                z[i] = sum / l[i * 4 + i]
            }
            val x = DoubleArray(4)
            for (i in 3 downTo 0) {
                var sum = z[i]
                for (k in i + 1 until 4) sum -= l[k * 4 + i] * x[k]
                x[i] = sum / l[i * 4 + i]
            }
            return x
        }

        /** `(L L')^-1`, from the factor. */
        private fun inverseFromCholesky(l: DoubleArray): DoubleArray {
            // Invert the lower triangle in place of a general inverse.
            val inv = DoubleArray(16)
            for (i in 0 until 4) {
                inv[i * 4 + i] = 1.0 / l[i * 4 + i]
                for (j in 0 until i) {
                    var sum = 0.0
                    for (k in j until i) sum -= l[i * 4 + k] * inv[k * 4 + j]
                    inv[i * 4 + j] = sum / l[i * 4 + i]
                }
            }
            // N^-1 = (L^-1)' (L^-1)
            val out = DoubleArray(16)
            for (i in 0 until 4) {
                for (j in 0 until 4) {
                    var sum = 0.0
                    for (k in kotlin.math.max(i, j) until 4) {
                        sum += inv[k * 4 + i] * inv[k * 4 + j]
                    }
                    out[i * 4 + j] = sum
                }
            }
            return out
        }
    }
}
