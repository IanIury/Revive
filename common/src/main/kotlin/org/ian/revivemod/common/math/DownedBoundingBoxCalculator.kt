package org.ian.revivemod.common.math

import org.ian.revivemod.common.model.DownedPosture
import kotlin.math.abs

enum class CardinalAxis {
    NORTH_SOUTH,
    EAST_WEST
}

/**
 * Pure Kotlin axis-aligned bounding box representing a downed player's hitbox.
 */
data class BoundingBox3d(
    val minX: Double,
    val minY: Double,
    val minZ: Double,
    val maxX: Double,
    val maxY: Double,
    val maxZ: Double,
    val alignedAxis: CardinalAxis
) {
    val sizeX: Double get() = maxX - minX
    val sizeY: Double get() = maxY - minY
    val sizeZ: Double get() = maxZ - minZ
    val centerX: Double get() = (minX + maxX) * 0.5
    val centerZ: Double get() = (minZ + maxZ) * 0.5
}

/**
 * Calculates downed player AABBs:
 * - Lying flat (`SUPINE`/`PRONE`): ~1.65 long x 0.60 wide x 0.50 tall aligned to nearest cardinal axis of [bodyYaw].
 * - `CRAMPED` (1x1 pit): compact 0.60 x 0.85 x 0.60 box to prevent suffocation/clipping in tight shafts.
 * - `HALF_KNEELING` (LIGHT 50% checkpoint): 0.60 x 1.15 x 0.60 box.
 */
object DownedBoundingBoxCalculator {
    const val BODY_LENGTH: Double = 1.65
    const val BODY_WIDTH: Double = 0.60
    const val BODY_HEIGHT: Double = 0.50

    const val CRAMPED_WIDTH: Double = 0.60
    const val CRAMPED_HEIGHT: Double = 0.85

    const val HALF_KNEELING_WIDTH: Double = 0.60
    const val HALF_KNEELING_HEIGHT: Double = 1.15

    fun axisForYaw(bodyYaw: Double): CardinalAxis {
        val forward = Vec3d.fromYawDegrees(bodyYaw)
        return if (abs(forward.z) >= abs(forward.x)) {
            CardinalAxis.NORTH_SOUTH
        } else {
            CardinalAxis.EAST_WEST
        }
    }

    fun calculate(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double,
        length: Double = BODY_LENGTH,
        width: Double = BODY_WIDTH,
        height: Double = BODY_HEIGHT,
        scale: Double = 1.0
    ): BoundingBox3d {
        val s = ScaleAwareMetrics.clampScale(scale)
        val scaledLength = length * s
        val scaledWidth = width * s
        val scaledHeight = height * s
        val axis = axisForYaw(bodyYaw)
        val halfX = (if (axis == CardinalAxis.NORTH_SOUTH) scaledWidth else scaledLength) * 0.5
        val halfZ = (if (axis == CardinalAxis.NORTH_SOUTH) scaledLength else scaledWidth) * 0.5

        return BoundingBox3d(
            minX = centerX - halfX,
            minY = centerY,
            minZ = centerZ - halfZ,
            maxX = centerX + halfX,
            maxY = centerY + scaledHeight,
            maxZ = centerZ + halfZ,
            alignedAxis = axis
        )
    }

    fun calculateForPosture(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double,
        posture: DownedPosture,
        scale: Double = 1.0
    ): BoundingBox3d {
        val s = ScaleAwareMetrics.clampScale(scale)
        return when (posture) {
            DownedPosture.CRAMPED -> calculateCompact(centerX, centerY, centerZ, CRAMPED_WIDTH * s, CRAMPED_HEIGHT * s, bodyYaw)
            DownedPosture.HALF_KNEELING -> calculateCompact(centerX, centerY, centerZ, HALF_KNEELING_WIDTH * s, HALF_KNEELING_HEIGHT * s, bodyYaw)
            DownedPosture.SUPINE, DownedPosture.PRONE -> calculate(centerX, centerY, centerZ, bodyYaw, scale = s)
        }
    }

    fun calculateCramped(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        bodyYaw: Double = 0.0,
        scale: Double = 1.0
    ): BoundingBox3d {
        val s = ScaleAwareMetrics.clampScale(scale)
        return calculateCompact(centerX, centerY, centerZ, CRAMPED_WIDTH * s, CRAMPED_HEIGHT * s, bodyYaw)
    }

    /**
     * Computes the exact centered block coordinates `(floor(x) + 0.5, floor(z) + 0.5)` for a
     * `CRAMPED` player inside a 1x1 shaft so the `0.6 x 0.85 x 0.6` hitbox sits cleanly away from all 4 walls.
     */
    fun crampedBlockCenter(x: Double, z: Double): Pair<Double, Double> =
        (kotlin.math.floor(x) + 0.5) to (kotlin.math.floor(z) + 0.5)

    private fun calculateCompact(
        centerX: Double,
        centerY: Double,
        centerZ: Double,
        width: Double,
        height: Double,
        bodyYaw: Double
    ): BoundingBox3d {
        val half = width * 0.5
        return BoundingBox3d(
            minX = centerX - half,
            minY = centerY,
            minZ = centerZ - half,
            maxX = centerX + half,
            maxY = centerY + height,
            maxZ = centerZ + half,
            alignedAxis = axisForYaw(bodyYaw)
        )
    }
}
