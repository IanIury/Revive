package org.ian.revivemod.common.state

import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.FallResult
import org.ian.revivemod.common.model.HitSide
import kotlin.math.abs
import kotlin.math.sqrt

/**
 * Calculates directional fall posture and horizontal fall vector when a player is downed.
 *
 * Vector conventions:
 * - [look]: player's look direction (forward).
 * - [velocity]: player's movement velocity vector.
 * - [damageSourceDir]: horizontal/3D vector pointing FROM the player TOWARD the damage origin
 *   (i.e. `damageOriginPos - playerPos`).
 *
 * Rules:
 * - Frontal damage (`dot(forward, toDamage) > threshold`) -> [DownedPosture.SUPINE].
 * - Back damage (`dot(forward, toDamage) < -threshold`) -> [DownedPosture.PRONE].
 * - Lateral damage (left/right):
 *   - Moving forward -> [DownedPosture.PRONE].
 *   - Moving backward -> [DownedPosture.SUPINE].
 *   - Stationary tie-breaker -> [DownedPosture.SUPINE] if slightly frontal/neutral, [DownedPosture.PRONE] if slightly rear.
 * - Fall vector is always horizontal and opposite to [damageSourceDir] when a horizontal damage direction exists.
 * - When damage has no horizontal direction (e.g. poison, direct vertical fall), posture and fall vector
 *   follow player movement direction (moving backward -> SUPINE/-forward; moving forward or stationary -> PRONE/+forward).
 */
object FallDirectionCalculator {
    /** cos(45°) = sqrt(2)/2: splits horizontal circle into four equal 90° quadrants (FRONT, BACK, LEFT, RIGHT). */
    private val FRONT_BACK_THRESHOLD: Double = sqrt(2.0) / 2.0

    /** Minimum horizontal forward/backward speed to be considered actively moving along the look axis. */
    private const val MOVEMENT_EPSILON: Double = 0.01

    private val DEFAULT_FORWARD = Vec3d(0.0, 0.0, 1.0)

    fun calculate(
        look: Vec3d,
        velocity: Vec3d,
        damageSourceDir: Vec3d
    ): FallResult {
        val forward = look.horizontalNormalized().let { if (it.isHorizontalNearZero()) DEFAULT_FORWARD else it }
        val right = forward.horizontalRight()
        val horizontalVelocity = velocity.horizontal()
        val forwardSpeed = horizontalVelocity.dot(forward)

        // Environmental or purely vertical damage with no horizontal origin direction
        if (damageSourceDir.isHorizontalNearZero()) {
            return if (forwardSpeed < -MOVEMENT_EPSILON) {
                FallResult(
                    posture = DownedPosture.SUPINE,
                    fallDirection = -forward,
                    hitSide = HitSide.ENVIRONMENTAL
                )
            } else {
                val fallbackDir = if (!horizontalVelocity.isHorizontalNearZero(MOVEMENT_EPSILON)) {
                    horizontalVelocity.horizontalNormalized()
                } else {
                    forward
                }
                FallResult(
                    posture = DownedPosture.PRONE,
                    fallDirection = fallbackDir,
                    hitSide = HitSide.ENVIRONMENTAL
                )
            }
        }

        val toDamage = damageSourceDir.horizontalNormalized()
        val fallDirection = (-toDamage).horizontalNormalized()
        val forwardDot = forward.dot(toDamage)
        val rightDot = right.dot(toDamage)

        return when {
            forwardDot > FRONT_BACK_THRESHOLD -> FallResult(
                posture = DownedPosture.SUPINE,
                fallDirection = fallDirection,
                hitSide = HitSide.FRONT
            )

            forwardDot < -FRONT_BACK_THRESHOLD -> FallResult(
                posture = DownedPosture.PRONE,
                fallDirection = fallDirection,
                hitSide = HitSide.BACK
            )

            else -> {
                val side = if (rightDot >= 0.0) HitSide.RIGHT else HitSide.LEFT
                val posture = when {
                    forwardSpeed > MOVEMENT_EPSILON -> DownedPosture.PRONE
                    forwardSpeed < -MOVEMENT_EPSILON -> DownedPosture.SUPINE
                    abs(forwardDot) > Vec3d.DEFAULT_EPSILON && forwardDot < 0.0 -> DownedPosture.PRONE
                    else -> DownedPosture.SUPINE
                }
                FallResult(
                    posture = posture,
                    fallDirection = fallDirection,
                    hitSide = side
                )
            }
        }
    }
}
