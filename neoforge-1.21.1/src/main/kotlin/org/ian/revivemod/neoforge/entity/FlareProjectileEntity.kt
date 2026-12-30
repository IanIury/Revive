package org.ian.revivemod.neoforge.entity

import net.minecraft.core.Direction
import net.minecraft.nbt.CompoundTag
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.EntityType
import net.minecraft.world.level.ClipContext
import net.minecraft.world.level.Level
import net.minecraft.world.phys.HitResult
import net.minecraft.world.phys.Vec3
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.flare.FlareMode
import org.ian.revivemod.neoforge.flare.FlareLightManager

/**
 * Physical Distress Flare projectile / lit flare cartridge (`revivemod:flare_projectile`) for Phase 7.9:
 * - `DIRECTIONAL_STICKY`: ballistic flare (works in air AND underwater) that adheres firmly to walls,
 *   ceilings, or floors on impact and illuminates the surrounding area with vanilla-compatible `Blocks.LIGHT`.
 * - `GROUND_DROP`: lit ground/water flare dropped beside the player (either directly via `Shift+RMB` or as
 *   a companion ground flare alongside a sky beacon / sticky shot).
 * - Automatically restores any placed dynamic light block on move, expire, discard, unload, or server shutdown.
 */
class FlareProjectileEntity(
    entityType: EntityType<out FlareProjectileEntity>,
    level: Level
) : Entity(entityType, level) {

    init {
        noCulling = true
    }

    var flareMode: FlareMode
        get() = FlareMode.entries.getOrElse(entityData.get(DATA_MODE)) { FlareMode.GROUND_DROP }
        set(value) {
            entityData.set(DATA_MODE, value.ordinal)
        }

    var isStuck: Boolean
        get() = entityData.get(DATA_STUCK)
        set(value) {
            entityData.set(DATA_STUCK, value)
        }

    var stuckFace: Direction
        get() = Direction.from3DDataValue(entityData.get(DATA_STUCK_FACE))
        set(value) {
            entityData.set(DATA_STUCK_FACE, value.get3DDataValue())
        }

    var remainingTicks: Int
        get() = entityData.get(DATA_REMAINING_TICKS)
        set(value) {
            entityData.set(DATA_REMAINING_TICKS, value.coerceAtLeast(0))
        }

    var maxTicks: Int
        get() = entityData.get(DATA_MAX_TICKS).coerceAtLeast(1)
        set(value) {
            entityData.set(DATA_MAX_TICKS, value.coerceAtLeast(1))
        }

    var colorArgb: Int
        get() = entityData.get(DATA_COLOR_ARGB)
        set(value) {
            entityData.set(DATA_COLOR_ARGB, value)
        }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        builder.define(DATA_MODE, FlareMode.GROUND_DROP.ordinal)
        builder.define(DATA_STUCK, false)
        builder.define(DATA_STUCK_FACE, Direction.UP.get3DDataValue())
        builder.define(DATA_REMAINING_TICKS, 600)
        builder.define(DATA_MAX_TICKS, 600)
        builder.define(DATA_COLOR_ARGB, ActiveFlare.DEFAULT_CRIMSON_COLOR)
    }

    override fun tick() {
        super.tick()

        if (!level().isClientSide) {
            val serverLevel = level() as ServerLevel
            val left = remainingTicks - 1
            remainingTicks = left
            if (left <= 0) {
                FlareLightManager.removeLight(uuid)
                discard()
                return
            }

            // Subtle periodic burning sizzle sound
            if (tickCount % 32 == 0) {
                val sound = if (isInWater) SoundEvents.BUBBLE_COLUMN_BUBBLE_POP else SoundEvents.CAMPFIRE_CRACKLE
                serverLevel.playSound(null, x, y, z, sound, SoundSource.AMBIENT, 0.35f, 1.35f)
            }
        }

        if (isStuck) {
            val supportPos = blockPosition().relative(stuckFace.opposite)
            val supportState = level().getBlockState(supportPos)
            if (supportState.isAir || supportState.getCollisionShape(level(), supportPos).isEmpty) {
                isStuck = false
            } else {
                setDeltaMovement(Vec3.ZERO)
                if (!level().isClientSide) {
                    FlareLightManager.updateLight(uuid, level() as ServerLevel, blockPosition())
                }
                return
            }
        }

        val curPos = position()
        val vel = deltaMovement
        val nextPos = curPos.add(vel)

        val hit = level().clip(
            ClipContext(curPos, nextPos, ClipContext.Block.COLLIDER, ClipContext.Fluid.NONE, this)
        )

        if (hit.type == HitResult.Type.BLOCK) {
            val face = hit.direction
            val impactPos = hit.location.add(
                face.stepX * 0.08,
                face.stepY * 0.08,
                face.stepZ * 0.08
            )
            setPos(impactPos.x, impactPos.y, impactPos.z)
            if (flareMode == FlareMode.DIRECTIONAL_STICKY || face == Direction.UP) {
                isStuck = true
                stuckFace = face
                setDeltaMovement(Vec3.ZERO)
                if (!level().isClientSide) {
                    val serverLevel = level() as ServerLevel
                    serverLevel.playSound(null, x, y, z, SoundEvents.FIRE_EXTINGUISH, SoundSource.PLAYERS, 0.40f, 1.65f)
                    FlareLightManager.updateLight(uuid, serverLevel, blockPosition())
                }
            } else {
                // Gentle wall deflection for ground-dropped flares until they settle on the floor
                val bounceX = if (face.axis == Direction.Axis.X) -vel.x * 0.25 else vel.x * 0.55
                val bounceY = if (face.axis == Direction.Axis.Y) -vel.y * 0.20 else vel.y * 0.70
                val bounceZ = if (face.axis == Direction.Axis.Z) -vel.z * 0.25 else vel.z * 0.55
                setDeltaMovement(bounceX, bounceY, bounceZ)
            }
        } else {
            setPos(nextPos.x, nextPos.y, nextPos.z)
            val drag = if (isInWater) 0.94 else 0.985
            val gravity = when {
                isInWater && flareMode == FlareMode.DIRECTIONAL_STICKY -> 0.012
                isInWater -> 0.016
                else -> 0.032
            }
            setDeltaMovement(vel.x * drag, vel.y * drag - gravity, vel.z * drag)
            if (!level().isClientSide && tickCount % 3 == 0) {
                FlareLightManager.updateLight(uuid, level() as ServerLevel, blockPosition())
            }
        }
    }

    override fun remove(reason: RemovalReason) {
        if (!level().isClientSide) {
            FlareLightManager.removeLight(uuid)
        }
        super.remove(reason)
    }

    override fun onRemovedFromLevel() {
        if (!level().isClientSide) {
            FlareLightManager.removeLight(uuid)
        }
        super.onRemovedFromLevel()
    }

    override fun shouldRenderAtSqrDistance(distance: Double): Boolean = distance < 256.0 * 256.0

    override fun readAdditionalSaveData(tag: CompoundTag) {
        if (tag.contains("FlareMode")) {
            flareMode = FlareMode.entries.getOrElse(tag.getInt("FlareMode")) { FlareMode.GROUND_DROP }
        }
        isStuck = tag.getBoolean("Stuck")
        if (tag.contains("StuckFace")) {
            stuckFace = Direction.from3DDataValue(tag.getInt("StuckFace"))
        }
        if (tag.contains("RemainingTicks")) remainingTicks = tag.getInt("RemainingTicks")
        if (tag.contains("MaxTicks")) maxTicks = tag.getInt("MaxTicks")
        if (tag.contains("ColorArgb")) colorArgb = tag.getInt("ColorArgb")
    }

    override fun addAdditionalSaveData(tag: CompoundTag) {
        tag.putInt("FlareMode", flareMode.ordinal)
        tag.putBoolean("Stuck", isStuck)
        tag.putInt("StuckFace", stuckFace.get3DDataValue())
        tag.putInt("RemainingTicks", remainingTicks)
        tag.putInt("MaxTicks", maxTicks)
        tag.putInt("ColorArgb", colorArgb)
    }

    companion object {
        private val DATA_MODE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.INT)
        private val DATA_STUCK: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.BOOLEAN)
        private val DATA_STUCK_FACE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.INT)
        private val DATA_REMAINING_TICKS: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.INT)
        private val DATA_MAX_TICKS: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.INT)
        private val DATA_COLOR_ARGB: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(FlareProjectileEntity::class.java, EntityDataSerializers.INT)
    }
}
