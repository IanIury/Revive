package org.ian.revivemod.common.revive

import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import kotlin.math.atan2

enum class HelperSlotSide {
    FRONT,
    FRONT_RIGHT,
    RIGHT,
    LEFT,
    REAR_SUPPORT
}

/**
 * Target world XZ position and facing yaw for a helper aligned to a downed player's anchor.
 */
data class HelperSlot(
    val x: Double,
    val z: Double,
    val yawDegrees: Double,
    val side: HelperSlotSide
)

/**
 * Computes ideal world-space positions and orientations for 1..N helpers reviving a downed player.
 *
 * Conventions:
 * - `anchorYaw` points along the downed player's head/longitudinal axis (`Vec3d.fromYawDegrees(anchorYaw)`).
 * - In `SUPINE`, the player's feet/sitting-up front face `-forward(anchorYaw)`, so `HAND_PULL`
 *   positions the primary helper **in front of** the sitting-up player (`-forward * 0.92 + right * 0.18`).
 * - For lateral lifts (`SIDE_ARM_LIFT`, `HEAVY_TWO_HAND_LIFT`, `DUAL_ASSIST`), `calculateSmartSlot`
 *   picks the closest unobstructed, unoccupied side relative to the helper's current position.
 */
object ReviveSlotCalculator {

    fun calculateSlot(
        anchorX: Double,
        anchorZ: Double,
        anchorYaw: Double,
        animationType: ReviveAnimationType,
        helperIndex: Int,
        preferredSide: HelperSlotSide? = null,
        helperScale: Double = 1.0,
        downedScale: Double = 1.0
    ): HelperSlot {
        val forward = Vec3d.fromYawDegrees(anchorYaw)
        val right = forward.horizontalRight()
        val slotScale = ScaleAwareMetrics.reviveSlotScaleFactor(helperScale, downedScale)

        if (preferredSide != null) {
            return buildSlotForSide(anchorX, anchorZ, forward, right, preferredSide, helperIndex, slotScale)
        }

        val defaultSide = when (animationType) {
            ReviveAnimationType.HAND_PULL,
            ReviveAnimationType.GENTLE_PICKUP_AND_DUST -> when (helperIndex) {
                0 -> HelperSlotSide.FRONT
                1 -> HelperSlotSide.LEFT
                else -> HelperSlotSide.REAR_SUPPORT
            }

            ReviveAnimationType.SIDE_ARM_LIFT,
            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            ReviveAnimationType.DUAL_ASSIST,
            ReviveAnimationType.TWO_HAND_BRACED_LIFT -> when (helperIndex) {
                0 -> HelperSlotSide.RIGHT
                1 -> HelperSlotSide.LEFT
                else -> HelperSlotSide.REAR_SUPPORT
            }
        }
        return buildSlotForSide(anchorX, anchorZ, forward, right, defaultSide, helperIndex, slotScale)
    }

    /**
     * Automatically selects the closest unoccupied, unobstructed slot to `(helperX, helperZ)`.
     * - For `HAND_PULL` / `GENTLE_PICKUP_AND_DUST`: prefers `FRONT`, falling back to `RIGHT` / `LEFT` only if blocked.
     * - For lateral lifts (`SIDE_ARM_LIFT`, `HEAVY_TWO_HAND_LIFT`, `DUAL_ASSIST`, `TWO_HAND_BRACED_LIFT`):
     *   compares `RIGHT` vs `LEFT` and picks whichever is closer and clear.
     * - Slot distances scale proportionally to `(helperScale + downedScale) * 0.5`.
     */
    fun calculateSmartSlot(
        anchorX: Double,
        anchorZ: Double,
        anchorYaw: Double,
        animationType: ReviveAnimationType,
        helperIndex: Int,
        helperX: Double,
        helperZ: Double,
        occupiedSides: Set<HelperSlotSide> = emptySet(),
        isBlocked: (Double, Double) -> Boolean = { _, _ -> false },
        helperScale: Double = 1.0,
        downedScale: Double = 1.0
    ): HelperSlot {
        val forward = Vec3d.fromYawDegrees(anchorYaw)
        val right = forward.horizontalRight()
        val slotScale = ScaleAwareMetrics.reviveSlotScaleFactor(helperScale, downedScale)

        val candidates: List<HelperSlot> = when (animationType) {
            ReviveAnimationType.HAND_PULL,
            ReviveAnimationType.GENTLE_PICKUP_AND_DUST -> {
                if (helperIndex == 0) {
                    val frontSlot = buildSlotForSide(anchorX, anchorZ, forward, right, HelperSlotSide.FRONT, 0, slotScale)
                    val lateral = lateralCandidatesSortedByDistance(anchorX, anchorZ, forward, right, 0, helperX, helperZ, slotScale)
                    val frontDistSq = distSq(helperX, helperZ, frontSlot.x, frontSlot.z)
                    val closestLatDistSq = distSq(helperX, helperZ, lateral.first().x, lateral.first().z)
                    val threshold = 1.35 * slotScale
                    if (frontDistSq > threshold * threshold && closestLatDistSq + 0.15 < frontDistSq) {
                        lateral + frontSlot
                    } else {
                        listOf(frontSlot) + lateral
                    }
                } else {
                    lateralCandidatesSortedByDistance(anchorX, anchorZ, forward, right, helperIndex, helperX, helperZ, slotScale)
                }
            }

            ReviveAnimationType.SIDE_ARM_LIFT,
            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            ReviveAnimationType.DUAL_ASSIST,
            ReviveAnimationType.TWO_HAND_BRACED_LIFT -> {
                if (helperIndex <= 1) {
                    lateralCandidatesSortedByDistance(anchorX, anchorZ, forward, right, helperIndex, helperX, helperZ, slotScale) +
                        buildSlotForSide(anchorX, anchorZ, forward, right, HelperSlotSide.FRONT, helperIndex, slotScale)
                } else {
                    listOf(buildSlotForSide(anchorX, anchorZ, forward, right, HelperSlotSide.REAR_SUPPORT, helperIndex, slotScale))
                }
            }
        }

        // Prefer first candidate that is neither occupied nor blocked
        candidates.firstOrNull { it.side !in occupiedSides && !isBlocked(it.x, it.z) }?.let { return it }
        // Fallback: unoccupied even if tight
        candidates.firstOrNull { it.side !in occupiedSides }?.let { return it }
        return candidates.first()
    }

    private fun lateralCandidatesSortedByDistance(
        anchorX: Double,
        anchorZ: Double,
        forward: Vec3d,
        right: Vec3d,
        helperIndex: Int,
        helperX: Double,
        helperZ: Double,
        slotScale: Double = 1.0
    ): List<HelperSlot> {
        val rightSlot = buildSlotForSide(anchorX, anchorZ, forward, right, HelperSlotSide.RIGHT, helperIndex, slotScale)
        val leftSlot = buildSlotForSide(anchorX, anchorZ, forward, right, HelperSlotSide.LEFT, helperIndex, slotScale)
        val rightDistSq = distSq(helperX, helperZ, rightSlot.x, rightSlot.z)
        val leftDistSq = distSq(helperX, helperZ, leftSlot.x, leftSlot.z)
        return if (rightDistSq <= leftDistSq) listOf(rightSlot, leftSlot) else listOf(leftSlot, rightSlot)
    }

    private fun buildSlotForSide(
        anchorX: Double,
        anchorZ: Double,
        forward: Vec3d,
        right: Vec3d,
        side: HelperSlotSide,
        helperIndex: Int,
        slotScale: Double = 1.0
    ): HelperSlot {
        val rawOffset = when (side) {
            // Lateral shift (-right * 0.56) & close reach (-forward * 0.72) align the helper's right
            // hand directly onto the sitting-up supine target's right hand throughout HAND_PULL!
            HelperSlotSide.FRONT -> (-forward * 0.72 - right * 0.56)
            HelperSlotSide.FRONT_RIGHT -> (-forward * 0.72 + right * 0.55)
            HelperSlotSide.RIGHT -> (right * 0.82 + forward * 0.08)
            HelperSlotSide.LEFT -> (-right * 0.82 + forward * 0.08)
            HelperSlotSide.REAR_SUPPORT -> {
                val extraIdx = (helperIndex - 2).coerceAtLeast(0)
                val lateralSign = if (extraIdx % 2 == 0) 1.0 else -1.0
                val ring = 1 + (extraIdx / 2)
                (forward * (0.90 + ring * 0.25)) + (right * (lateralSign * 0.60))
            }
        }
        val offsetVec = rawOffset * slotScale

        val slotX = anchorX + offsetVec.x
        val slotZ = anchorZ + offsetVec.z
        val facingYaw = calculateFacingYawTowardTarget(slotX, slotZ, anchorX, anchorZ)
        return HelperSlot(
            x = slotX,
            z = slotZ,
            yawDegrees = facingYaw,
            side = side
        )
    }

    /**
     * Computes exact Minecraft facing yaw in degrees from `(fromX, fromZ)` looking directly
     * toward `(targetX, targetZ)` using `atan2(targetZ - fromZ, targetX - fromX)`.
     * Guarantees `Vec3d.fromYawDegrees(yaw)` always points straight at the downed player's chest.
     */
    fun calculateFacingYawTowardTarget(
        fromX: Double,
        fromZ: Double,
        targetX: Double,
        targetZ: Double,
        fallbackYaw: Double = 0.0
    ): Double {
        val dx = targetX - fromX
        val dz = targetZ - fromZ
        if (dx * dx + dz * dz <= 1e-8) return Vec3d.normalizeYawDegrees(fallbackYaw)
        return Vec3d.normalizeYawDegrees(Math.toDegrees(atan2(dz, dx)) - 90.0)
    }

    private fun distSq(x1: Double, z1: Double, x2: Double, z2: Double): Double {
        val dx = x1 - x2
        val dz = z1 - z2
        return dx * dx + dz * dz
    }
}
