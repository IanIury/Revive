package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.damage.DamageCategory

/**
 * Pure Kotlin 6-region anatomical inference from relative hit height (`0.0` feet -> `1.0` head),
 * lateral impact side (`lateralSide < 0` = LEFT, `> 0` = RIGHT, `0` = balanced deterministic fallback),
 * and fallback [DamageCategory].
 */
object BodyRegionCalculator {
    const val HEAD_HEIGHT_THRESHOLD: Double = 0.72
    const val LEGS_HEIGHT_THRESHOLD: Double = 0.36

    fun inferRegion(
        hitRelativeY: Double? = null,
        isLateralHit: Boolean = false,
        category: DamageCategory = DamageCategory.OTHER,
        lateralSide: Int = 0,
        tieBreakerSeed: Long = 0L
    ): BodyRegion {
        val pickLeft = when {
            lateralSide < 0 -> true
            lateralSide > 0 -> false
            else -> (tieBreakerSeed and 1L) != 0L
        }

        // Inherently regional environmental/biomechanical causes always map cleanly
        when (category) {
            DamageCategory.FALL -> return if (pickLeft) BodyRegion.LEFT_LEG else BodyRegion.RIGHT_LEG
            DamageCategory.POISON, DamageCategory.FIRE -> return BodyRegion.TORSO
            else -> {}
        }

        if (hitRelativeY != null && !hitRelativeY.isNaN()) {
            val y = hitRelativeY.coerceIn(0.0, 1.0)
            return when {
                y >= HEAD_HEIGHT_THRESHOLD -> BodyRegion.HEAD
                y <= LEGS_HEIGHT_THRESHOLD -> if (pickLeft) BodyRegion.LEFT_LEG else BodyRegion.RIGHT_LEG
                isLateralHit -> if (pickLeft) BodyRegion.LEFT_ARM else BodyRegion.RIGHT_ARM
                else -> BodyRegion.TORSO
            }
        }

        // Clean category fallback when no spatial hit height is available
        return when (category) {
            DamageCategory.EXPLOSION, DamageCategory.MAGIC -> BodyRegion.HEAD
            DamageCategory.FALL -> if (pickLeft) BodyRegion.LEFT_LEG else BodyRegion.RIGHT_LEG
            DamageCategory.POISON, DamageCategory.FIRE -> BodyRegion.TORSO
            DamageCategory.PHYSICAL, DamageCategory.OTHER -> if (isLateralHit) {
                if (pickLeft) BodyRegion.LEFT_ARM else BodyRegion.RIGHT_ARM
            } else {
                BodyRegion.TORSO
            }
        }
    }
}
