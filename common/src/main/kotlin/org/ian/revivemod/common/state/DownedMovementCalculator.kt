package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import kotlin.math.sqrt

/**
 * Pure horizontal velocity/displacement vector in world XZ space (blocks per tick).
 */
data class MovementVector(
    val x: Double,
    val z: Double
) {
    fun length(): Double = sqrt(x * x + z * z)

    fun isNearZero(epsilon: Double = Vec3d.DEFAULT_EPSILON): Boolean =
        x * x + z * z <= epsilon * epsilon

    companion object {
        val ZERO = MovementVector(0.0, 0.0)

        fun of(x: Double, z: Double): MovementVector =
            MovementVector(if (x == 0.0) 0.0 else x, if (z == 0.0) 0.0 else z)
    }
}

/**
 * Pure Kotlin horizontal movement calculator for downed players.
 *
 * Rules:
 * - [DownedStage.SEVERE], [DownedPosture.CRAMPED], [DownedPosture.HALF_KNEELING], or while rolling/falling: `(0, 0)`.
 * - [DownedStage.LIGHT] + [DownedPosture.SUPINE]: projects input onto the body's longitudinal
 *   head axis ([bodyYaw]). Allows slow dragging toward the head, drastically reduces lateral
 *   strafing, and blocks/near-zeroes movement toward the feet.
 * - [DownedStage.LIGHT] + [DownedPosture.PRONE]: 100% of [ReviveConfigData.lightProneSpeed] forward
 *   along [bodyYaw], and [ReviveConfigData.proneSideBackSpeedFactor] (default 50%) sideways and backward.
 * - [DownedStage.MEDIUM]: reduced crawl/drag speed at [ReviveConfigData.mediumCrawlSpeed] with the
 *   same directional rules per posture.
 */
object DownedMovementCalculator {

    fun calculate(
        stage: DownedStage,
        posture: DownedPosture,
        bodyYaw: Double,
        desiredMoveX: Double,
        desiredMoveZ: Double,
        config: ReviveConfigData,
        isRolling: Boolean = false,
        crawlSpeedMultiplier: Double = 1.0
    ): MovementVector {
        if (stage == DownedStage.ALIVE) {
            return MovementVector.of(desiredMoveX, desiredMoveZ)
        }
        if (stage == DownedStage.SEVERE || isRolling || posture == DownedPosture.CRAMPED || posture == DownedPosture.HALF_KNEELING) {
            return MovementVector.ZERO
        }

        val rawInput = Vec3d(desiredMoveX, 0.0, desiredMoveZ)
        val inputLen = rawInput.horizontalLength()
        if (inputLen <= Vec3d.DEFAULT_EPSILON) {
            return MovementVector.ZERO
        }

        val clampedInput = if (inputLen > 1.0) {
            Vec3d(desiredMoveX / inputLen, 0.0, desiredMoveZ / inputLen)
        } else {
            rawInput
        }

        val sideBackFactor = config.proneSideBackSpeedFactor.coerceIn(0.0, 1.0)
        val speedMult = crawlSpeedMultiplier.coerceIn(0.1, 3.0)

        return when (stage) {
            DownedStage.LIGHT -> when (posture) {
                DownedPosture.SUPINE -> calculateSupineDrag(
                    input = clampedInput,
                    bodyYaw = bodyYaw,
                    maxSpeed = config.lightSupineSpeed.coerceAtLeast(0.0) * speedMult,
                    strafeFactor = config.lightSupineStrafeFactor.coerceIn(0.0, 1.0),
                    feetFactor = config.lightSupineFeetFactor.coerceIn(0.0, 1.0)
                )

                DownedPosture.PRONE -> calculateProneCrawl(
                    input = clampedInput,
                    bodyYaw = bodyYaw,
                    maxSpeed = config.lightProneSpeed.coerceAtLeast(0.0) * speedMult,
                    sideBackFactor = sideBackFactor
                )

                DownedPosture.CRAMPED, DownedPosture.HALF_KNEELING -> MovementVector.ZERO
            }

            DownedStage.MEDIUM -> {
                val speed = config.mediumCrawlSpeed.coerceAtLeast(0.0) * speedMult
                when (posture) {
                    DownedPosture.SUPINE -> calculateSupineDrag(
                        input = clampedInput,
                        bodyYaw = bodyYaw,
                        maxSpeed = speed,
                        strafeFactor = config.lightSupineStrafeFactor.coerceIn(0.0, 1.0),
                        feetFactor = config.lightSupineFeetFactor.coerceIn(0.0, 1.0)
                    )

                    DownedPosture.PRONE -> calculateProneCrawl(
                        input = clampedInput,
                        bodyYaw = bodyYaw,
                        maxSpeed = speed,
                        sideBackFactor = sideBackFactor
                    )

                    DownedPosture.CRAMPED, DownedPosture.HALF_KNEELING -> MovementVector.ZERO
                }
            }

            DownedStage.SEVERE, DownedStage.ALIVE -> MovementVector.ZERO
        }
    }

    fun maxAllowedSpeed(
        stage: DownedStage,
        posture: DownedPosture,
        config: ReviveConfigData,
        isRolling: Boolean = false,
        crawlSpeedMultiplier: Double = 1.0
    ): Double {
        if (isRolling || posture == DownedPosture.CRAMPED || posture == DownedPosture.HALF_KNEELING) return 0.0
        val speedMult = crawlSpeedMultiplier.coerceIn(0.1, 3.0)
        return when (stage) {
            DownedStage.ALIVE -> Double.POSITIVE_INFINITY
            DownedStage.SEVERE -> 0.0
            DownedStage.MEDIUM -> (config.mediumCrawlSpeed.coerceAtLeast(0.0) * speedMult * ProneCrawlController.PEAK_SPEED_FACTOR)
            DownedStage.LIGHT -> when (posture) {
                DownedPosture.SUPINE -> {
                    val pushPeak = (config.backCrawlPulseDistance.coerceAtLeast(0.0) * speedMult * 2.0) /
                        config.backCrawlPushTicks.coerceAtLeast(4).toDouble()
                    maxOf(config.lightSupineSpeed.coerceAtLeast(0.0) * speedMult, pushPeak)
                }
                DownedPosture.PRONE -> config.lightProneSpeed.coerceAtLeast(0.0) * speedMult * ProneCrawlController.PEAK_SPEED_FACTOR
                DownedPosture.CRAMPED, DownedPosture.HALF_KNEELING -> 0.0
            }
        }
    }

    private fun calculateProneCrawl(
        input: Vec3d,
        bodyYaw: Double,
        maxSpeed: Double,
        sideBackFactor: Double
    ): MovementVector {
        if (maxSpeed <= 0.0) return MovementVector.ZERO

        val forwardAxis = Vec3d.fromYawDegrees(bodyYaw)
        val sideAxis = forwardAxis.horizontalRight()

        val forwardProj = input.dot(forwardAxis)
        val sideProj = input.dot(sideAxis)

        val forwardSpeed = if (forwardProj >= 0.0) {
            forwardProj * maxSpeed
        } else {
            forwardProj * maxSpeed * sideBackFactor
        }
        val sideSpeed = sideProj * maxSpeed * sideBackFactor

        val combined = forwardAxis * forwardSpeed + sideAxis * sideSpeed
        val combinedLen = combined.horizontalLength()
        return if (combinedLen > maxSpeed && combinedLen > Vec3d.DEFAULT_EPSILON) {
            val scale = maxSpeed / combinedLen
            MovementVector.of(combined.x * scale, combined.z * scale)
        } else {
            MovementVector.of(combined.x, combined.z)
        }
    }

    private fun calculateSupineDrag(
        input: Vec3d,
        bodyYaw: Double,
        maxSpeed: Double,
        strafeFactor: Double,
        feetFactor: Double
    ): MovementVector {
        if (maxSpeed <= 0.0) return MovementVector.ZERO

        val headAxis = Vec3d.fromYawDegrees(bodyYaw)
        val sideAxis = headAxis.horizontalRight()

        val headProjection = input.dot(headAxis)
        val sideProjection = input.dot(sideAxis)

        val headSpeed = if (headProjection >= 0.0) {
            headProjection * maxSpeed
        } else {
            headProjection * maxSpeed * feetFactor
        }
        val sideSpeed = sideProjection * maxSpeed * strafeFactor

        val combined = headAxis * headSpeed + sideAxis * sideSpeed
        val combinedLen = combined.horizontalLength()
        return if (combinedLen > maxSpeed && combinedLen > Vec3d.DEFAULT_EPSILON) {
            val scale = maxSpeed / combinedLen
            MovementVector.of(combined.x * scale, combined.z * scale)
        } else {
            MovementVector.of(combined.x, combined.z)
        }
    }
}
