package com.trackdaybuddy.core.geo

import kotlin.math.sqrt

/** A 3-vector in metres (or m/s, or m/s^2 — the frame and unit come from context). */
public data class Vec3(val x: Double, val y: Double, val z: Double) {

    public operator fun plus(other: Vec3): Vec3 = Vec3(x + other.x, y + other.y, z + other.z)

    public operator fun minus(other: Vec3): Vec3 = Vec3(x - other.x, y - other.y, z - other.z)

    public operator fun times(scalar: Double): Vec3 = Vec3(x * scalar, y * scalar, z * scalar)

    public infix fun dot(other: Vec3): Double = x * other.x + y * other.y + z * other.z

    public val norm: Double get() = sqrt(x * x + y * y + z * z)

    /** Length in the horizontal plane. The one that matters for lap geometry. */
    public val horizontalNorm: Double get() = sqrt(x * x + y * y)

    public companion object {
        public val ZERO: Vec3 = Vec3(0.0, 0.0, 0.0)
    }
}
