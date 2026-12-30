package org.ian.revivemod.neoforge.event

import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.damagesource.DamageTypes
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.LivingEntity
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d

/**
 * Translates Minecraft [DamageSource] data into pure `:common` domain types
 * ([DamageCategory], directional [Vec3d], bypass flags).
 */
object DamageSourceMapper {

    fun categorize(source: DamageSource, victim: LivingEntity): DamageCategory {
        if (source.`is`(DamageTypeTags.IS_EXPLOSION)) {
            return DamageCategory.EXPLOSION
        }
        if (source.`is`(DamageTypeTags.IS_FIRE) ||
            source.`is`(DamageTypes.ON_FIRE) ||
            source.`is`(DamageTypes.IN_FIRE) ||
            source.`is`(DamageTypes.LAVA) ||
            source.`is`(DamageTypes.HOT_FLOOR)
        ) {
            return DamageCategory.FIRE
        }
        if (source.`is`(DamageTypeTags.IS_FALL) || source.`is`(DamageTypes.FALL) || source.`is`(DamageTypes.STALAGMITE)) {
            return DamageCategory.FALL
        }
        if (source.`is`(DamageTypes.WITHER) ||
            source.msgId.contains("poison", ignoreCase = true) ||
            source.msgId.contains("wither", ignoreCase = true) ||
            (source.`is`(DamageTypes.MAGIC) && victim.hasEffect(MobEffects.POISON))
        ) {
            return DamageCategory.POISON
        }
        if (source.`is`(DamageTypes.MAGIC) ||
            source.`is`(DamageTypes.INDIRECT_MAGIC) ||
            source.`is`(DamageTypes.SONIC_BOOM) ||
            source.`is`(DamageTypes.DRAGON_BREATH) ||
            source.`is`(DamageTypeTags.WITCH_RESISTANT_TO)
        ) {
            return DamageCategory.MAGIC
        }
        if (source.`is`(DamageTypeTags.IS_PROJECTILE) ||
            source.`is`(DamageTypes.PLAYER_ATTACK) ||
            source.`is`(DamageTypes.MOB_ATTACK) ||
            source.`is`(DamageTypes.MOB_ATTACK_NO_AGGRO) ||
            source.`is`(DamageTypes.TRIDENT) ||
            source.`is`(DamageTypes.THORNS) ||
            source.`is`(DamageTypes.CACTUS) ||
            source.`is`(DamageTypes.SWEET_BERRY_BUSH) ||
            source.`is`(DamageTypes.STING) ||
            source.`is`(DamageTypes.FALLING_ANVIL) ||
            source.`is`(DamageTypes.FALLING_BLOCK) ||
            source.`is`(DamageTypes.CRAMMING) ||
            source.`is`(DamageTypes.FLY_INTO_WALL) ||
            source.directEntity != null ||
            source.entity != null
        ) {
            return DamageCategory.PHYSICAL
        }
        return DamageCategory.OTHER
    }

    /**
     * Computes vector pointing FROM [victim] TOWARD the origin of [source].
     * Returns [Vec3d.ZERO] if the damage has no spatial origin (environmental damage).
     */
    fun computeDamageOriginDirection(source: DamageSource, victim: LivingEntity): Vec3d {
        val originPos = source.sourcePosition
            ?: source.directEntity?.position()
            ?: source.entity?.position()
            ?: return Vec3d.ZERO

        return Vec3d(
            originPos.x - victim.x,
            originPos.y - victim.y,
            originPos.z - victim.z
        )
    }

    data class HitRegionHints(
        val relativeY: Double?,
        val isLateral: Boolean,
        val lateralSide: Int // -1 = left, +1 = right, 0 = centered/unknown
    )

    /**
     * Extracts `(hitRelativeY, isLateralHit, lateralSide)` hints from [source] relative to [victim]'s
     * bounding box and facing vector so `BodyRegionCalculator` can classify all 6 body parts
     * (`HEAD`, `TORSO`, `LEFT_ARM`, `RIGHT_ARM`, `LEFT_LEG`, `RIGHT_LEG`).
     */
    fun extractHitRegionHints(source: DamageSource, victim: LivingEntity): HitRegionHints {
        val originPos = source.sourcePosition
            ?: source.directEntity?.let { it.position().add(0.0, it.bbHeight * 0.5, 0.0) }
            ?: source.entity?.eyePosition
            ?: return HitRegionHints(null, false, 0)

        val height = victim.bbHeight.toDouble().coerceAtLeast(0.5)
        val relY = ((originPos.y - victim.y) / height).coerceIn(0.0, 1.0)

        val toOrigin = Vec3d(originPos.x - victim.x, 0.0, originPos.z - victim.z).horizontalNormalized()
        val lookHoriz = Vec3d(victim.lookAngle.x, 0.0, victim.lookAngle.z).horizontalNormalized()
        if (toOrigin.isHorizontalNearZero() || lookHoriz.isHorizontalNearZero()) {
            return HitRegionHints(relY, false, 0)
        }
        val rightVec = lookHoriz.horizontalRight()
        val rightDot = rightVec.dot(toOrigin)
        val lateralSide = when {
            rightDot > 0.12 -> 1
            rightDot < -0.12 -> -1
            else -> 0
        }
        val isLateral = kotlin.math.abs(lookHoriz.dot(toOrigin)) < 0.55
        return HitRegionHints(relY, isLateral, lateralSide)
    }

    /**
     * Returns true for unblockable kill sources such as `/kill` or falling into the void.
     */
    fun isBypassingDowned(source: DamageSource): Boolean =
        source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY) ||
            source.`is`(DamageTypes.GENERIC_KILL) ||
            source.`is`(DamageTypes.FELL_OUT_OF_WORLD)
}
