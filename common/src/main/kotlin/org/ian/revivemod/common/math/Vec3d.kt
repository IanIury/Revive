package org.ian.revivemod.common.math

import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.sin
import kotlin.math.sqrt

/**
 * Pure Kotlin 3D vector to keep domain math decoupled from Minecraft vector classes.
 */
data class Vec3d(
    val x: Double,
    val y: Double,
    val z: Double
) {
    fun horizontal(): Vec3d = Vec3d(x, 0.0, z)

    fun lengthSquared(): Double = x * x + y * y + z * z

    fun length(): Double = sqrt(lengthSquared())

    fun horizontalLengthSquared(): Double = x * x + z * z

    fun horizontalLength(): Double = sqrt(horizontalLengthSquared())

    fun normalized(epsilon: Double = DEFAULT_EPSILON): Vec3d {
        val len = length()
        return if (len <= epsilon) ZERO else Vec3d(cleanZero(x / len), cleanZero(y / len), cleanZero(z / len))
    }

    fun horizontalNormalized(epsilon: Double = DEFAULT_EPSILON): Vec3d {
        val len = horizontalLength()
        return if (len <= epsilon) ZERO else Vec3d(cleanZero(x / len), 0.0, cleanZero(z / len))
    }

    fun dot(other: Vec3d): Double = x * other.x + y * other.y + z * other.z

    /**
     * 2D horizontal cross product (XZ plane): positive means `other` is to the right or left
     * depending on handedness. In Minecraft's right-handed XZ plane (forward = +Z, right = -X,
     * i.e. right = forward x up(0,1,0) = (-z, 0, x) or up x forward = (z, 0, -x)).
     * Here we compute `right = Vec3d(-z, 0.0, x)` for a normalized horizontal forward vector:
     * - Forward (0, 0, 1) [South] -> Right (-1, 0, 0) [West]
     * - Forward (1, 0, 0) [East]  -> Right (0, 0, 1) [South]
     * - Forward (0, 0, -1) [North] -> Right (1, 0, 0) [East]
     * - Forward (-1, 0, 0) [West] -> Right (0, 0, -1) [North]
     * Matches Minecraft yaw/orientation exactly!
     */
    fun horizontalRight(): Vec3d = Vec3d(cleanZero(-z), 0.0, cleanZero(x))

    operator fun unaryMinus(): Vec3d = Vec3d(cleanZero(-x), cleanZero(-y), cleanZero(-z))

    operator fun plus(other: Vec3d): Vec3d = Vec3d(cleanZero(x + other.x), cleanZero(y + other.y), cleanZero(z + other.z))

    operator fun minus(other: Vec3d): Vec3d = Vec3d(cleanZero(x - other.x), cleanZero(y - other.y), cleanZero(z - other.z))

    operator fun times(scalar: Double): Vec3d = Vec3d(cleanZero(x * scalar), cleanZero(y * scalar), cleanZero(z * scalar))

    fun isNearZero(epsilon: Double = DEFAULT_EPSILON): Boolean = lengthSquared() <= epsilon * epsilon

    fun isHorizontalNearZero(epsilon: Double = DEFAULT_EPSILON): Boolean =
        horizontalLengthSquared() <= epsilon * epsilon

    /**
     * Converts this vector's horizontal (XZ) direction into Minecraft yaw in degrees [-180, 180).
     * Convention: (0, +1) South = 0°, (-1, 0) West = 90°, (0, -1) North = -180°/180°, (+1, 0) East = -90°.
     */
    fun toYawDegrees(): Double {
        if (isHorizontalNearZero()) return 0.0
        return normalizeYawDegrees(Math.toDegrees(atan2(-x, z)))
    }

    companion object {
        const val DEFAULT_EPSILON = 1e-6
        val ZERO = Vec3d(0.0, 0.0, 0.0)

        /**
         * Builds a horizontal unit vector from a Minecraft yaw angle in degrees.
         */
        fun fromYawDegrees(yawDegrees: Double): Vec3d {
            val rad = Math.toRadians(yawDegrees)
            return Vec3d(cleanZero(-sin(rad)), 0.0, cleanZero(cos(rad)))
        }

        /**
         * Wraps any angle in degrees into [-180.0, 180.0).
         */
        fun normalizeYawDegrees(yawDegrees: Double): Double {
            var wrapped = yawDegrees % 360.0
            if (wrapped >= 180.0) wrapped -= 360.0
            if (wrapped < -180.0) wrapped += 360.0
            return cleanZero(wrapped)
        }

        private fun cleanZero(value: Double): Double = if (value == 0.0) 0.0 else value
    }
}
