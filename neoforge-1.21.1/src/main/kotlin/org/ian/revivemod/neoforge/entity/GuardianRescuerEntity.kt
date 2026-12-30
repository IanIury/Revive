package org.ian.revivemod.neoforge.entity

import com.mojang.authlib.GameProfile
import net.minecraft.core.BlockPos
import net.minecraft.core.particles.ParticleTypes
import net.minecraft.nbt.CompoundTag
import net.minecraft.nbt.NbtOps
import net.minecraft.nbt.Tag
import net.minecraft.network.chat.Component
import net.minecraft.network.syncher.EntityDataAccessor
import net.minecraft.network.syncher.EntityDataSerializers
import net.minecraft.network.syncher.SynchedEntityData
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.tags.DamageTypeTags
import net.minecraft.world.damagesource.DamageSource
import net.minecraft.world.entity.EntityType
import net.minecraft.world.entity.PathfinderMob
import net.minecraft.world.entity.ai.attributes.AttributeSupplier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.item.component.ResolvableProfile
import net.minecraft.world.level.Level
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.rescue.GuardianAction
import org.ian.revivemod.common.rescue.GuardianRescueLogic
import org.ian.revivemod.common.rescue.GuardianRuntimeState
import org.ian.revivemod.common.rescue.GuardianState
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.revive.ServerReviveService
import java.util.UUID

/**
 * Phase 7.8: RP "Guardian Angel" rescuer NPC spawned by `/revivemod sendhelp <target> [skinNick]`:
 * - Driven by pure Kotlin [GuardianRescueLogic] (`APPROACHING` -> `REVIVING` -> `FLEEING` -> `DESPAWNING`)
 * - 100% invulnerable (except `/kill` / `BYPASSES_INVULNERABILITY`), unattackable, ignored by all mobs
 * - Teleports beside target with Ender Pearl portal particles + sound if blocked for 5s (100 ticks)
 * - Participates in a real [ServerReviveService] session with full articulated revive animations
 * - Flees out of sight after reviving (or aborting) and vanishes in a portal + poof burst!
 */
class GuardianRescuerEntity(
    entityType: EntityType<out GuardianRescuerEntity>,
    level: Level
) : PathfinderMob(entityType, level) {

    var targetPlayerUuid: UUID? = null
    private var runtimeState: GuardianRuntimeState = GuardianRuntimeState()
    private var fleeDirX: Double = 0.0
    private var fleeDirZ: Double = 1.0
    private var lastNavTick: Int = -100

    @Volatile
    private var cachedProfileTagHash: Int = 0
    @Volatile
    private var cachedResolvableProfile: ResolvableProfile? = null

    init {
        noCulling = true
        setPersistenceRequired()
    }

    var skinName: String
        get() = entityData.get(DATA_SKIN_NAME)
        set(value) {
            entityData.set(DATA_SKIN_NAME, value)
            if (showNametag && value.isNotBlank()) {
                customName = Component.literal(value)
                isCustomNameVisible = true
            }
        }

    var showNametag: Boolean
        get() = entityData.get(DATA_SHOW_NAMETAG)
        set(value) {
            entityData.set(DATA_SHOW_NAMETAG, value)
            isCustomNameVisible = value && skinName.isNotBlank()
        }

    var skinProfileTag: CompoundTag
        get() = entityData.get(DATA_PROFILE_TAG)
        set(value) {
            entityData.set(DATA_PROFILE_TAG, value)
            cachedResolvableProfile = null
            cachedProfileTagHash = 0
        }

    var guardianState: GuardianState
        get() = GuardianState.entries.getOrElse(entityData.get(DATA_GUARDIAN_STATE)) { GuardianState.APPROACHING }
        set(value) {
            entityData.set(DATA_GUARDIAN_STATE, value.ordinal)
        }

    fun setSkinGameProfile(profile: GameProfile) {
        skinName = profile.name
        val resolvable = ResolvableProfile(profile)
        val encoded = ResolvableProfile.CODEC.encodeStart(NbtOps.INSTANCE, resolvable).result().orElse(null)
        if (encoded is CompoundTag) {
            skinProfileTag = encoded
        }
    }

    fun getSkinResolvableProfile(): ResolvableProfile? {
        val tag = skinProfileTag
        if (tag.isEmpty) return null
        val hash = tag.hashCode()
        val cached = cachedResolvableProfile
        if (cached != null && hash == cachedProfileTagHash) return cached
        val parsed = ResolvableProfile.CODEC.parse(NbtOps.INSTANCE, tag).result().orElse(null)
        if (parsed != null) {
            cachedResolvableProfile = parsed
            cachedProfileTagHash = hash
            return parsed
        }
        return null
    }

    override fun defineSynchedData(builder: SynchedEntityData.Builder) {
        super.defineSynchedData(builder)
        builder.define(DATA_SKIN_NAME, "")
        builder.define(DATA_PROFILE_TAG, CompoundTag())
        builder.define(DATA_GUARDIAN_STATE, GuardianState.APPROACHING.ordinal)
        builder.define(DATA_SHOW_NAMETAG, true)
    }

    override fun registerGoals() {
        // Intentionally empty: 100% controlled by GuardianRescueLogic without interfering vanilla combat/wander AI!
    }

    override fun isInvulnerableTo(source: DamageSource): Boolean =
        !source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)

    override fun hurt(source: DamageSource, amount: Float): Boolean {
        if (!level().isClientSide && source.`is`(DamageTypeTags.BYPASSES_INVULNERABILITY)) {
            kill()
            return true
        }
        return false
    }

    override fun kill() {
        if (!level().isClientSide) {
            ServerReviveService.cancelNpcHelperRevive(this)
        }
        discard()
    }

    override fun isAttackable(): Boolean = false

    override fun canBeSeenAsEnemy(): Boolean = false

    override fun isPushable(): Boolean = false

    override fun removeWhenFarAway(distanceToClosestPlayer: Double): Boolean = false

    override fun aiStep() {
        super.aiStep()
        if (level().isClientSide) return
        val serverLevel = level() as? ServerLevel ?: return
        val server = serverLevel.server

        val targetUuid = targetPlayerUuid
        val target: ServerPlayer? = if (targetUuid != null) server.playerList.getPlayer(targetUuid) else null
        val targetValid = target != null && target.isAlive && !target.isSpectator && target.serverLevel() == serverLevel
        val targetDowned = targetValid && target!!.getReviveState().isDowned
        val distToTarget = if (targetValid) distanceTo(target!!).toDouble() else Double.MAX_VALUE
        val activelyReviving = ServerReviveService.getSessionForHelper(this.uuid) != null

        val visibleToTarget = if (targetValid) {
            val t = target!!
            val outsideFov = GuardianRescueLogic.isOutsidePlayerFov(
                playerPos = Vec3d(t.x, t.y, t.z),
                playerLook = Vec3d(t.lookAngle.x, t.lookAngle.y, t.lookAngle.z),
                point = Vec3d(this.x, this.y, this.z)
            )
            !outsideFov && t.hasLineOfSight(this)
        } else {
            false
        }

        val tickResult = GuardianRescueLogic.tick(
            current = runtimeState,
            targetPresentAndAlive = targetValid,
            targetStillDowned = targetDowned,
            distanceToTarget = distToTarget,
            isCurrentlyRevivingTarget = activelyReviving,
            isVisibleToTarget = visibleToTarget
        )
        runtimeState = tickResult.nextState
        if (guardianState != runtimeState.state) {
            guardianState = runtimeState.state
        }

        when (tickResult.action) {
            GuardianAction.TELEPORT_TO_TARGET -> {
                if (targetValid) {
                    performPortalTeleportBeside(serverLevel, target)
                    ServerReviveService.startNpcHelperRevive(this, target)
                }
            }

            GuardianAction.START_REVIVE -> {
                if (targetValid) {
                    navigation.stop()
                    ServerReviveService.startNpcHelperRevive(this, target)
                }
            }

            GuardianAction.BEGIN_FLEE -> {
                ServerReviveService.cancelNpcHelperRevive(this)
                if (targetValid) {
                    val flee = GuardianRescueLogic.computeFleeDirection(
                        playerPos = Vec3d(target.x, target.y, target.z),
                        playerLook = Vec3d(target.lookAngle.x, target.lookAngle.y, target.lookAngle.z),
                        guardianPos = Vec3d(this.x, this.y, this.z)
                    )
                    fleeDirX = flee.x
                    fleeDirZ = flee.z
                }
                lastNavTick = -100
            }

            GuardianAction.DESPAWN_PARTICLES -> {
                ServerReviveService.cancelNpcHelperRevive(this)
                spawnDespawnParticles(serverLevel)
                discard()
                return
            }

            GuardianAction.NONE -> {}
        }

        // Drive continuous movement for APPROACHING and FLEEING
        when (runtimeState.state) {
            GuardianState.APPROACHING -> {
                if (targetValid) {
                    lookControl.setLookAt(target, 35f, 35f)
                    if (tickCount - lastNavTick >= 6 || navigation.isDone) {
                        navigation.moveTo(target.x, target.y, target.z, 1.30)
                        lastNavTick = tickCount
                    }
                    // Gentle horizontal assist so minor ledges/carpets don't stall approach
                    if (horizontalCollision && onGround()) {
                        jumpControl.jump()
                    }
                }
            }

            GuardianState.REVIVING -> {
                navigation.stop()
                // ServerReviveService locks exact slot coordinates & yaw while actively reviving
                if (targetValid && !activelyReviving) {
                    lookControl.setLookAt(target, 40f, 40f)
                }
            }

            GuardianState.FLEEING -> {
                if (tickCount - lastNavTick >= 8 || navigation.isDone) {
                    val destX = x + fleeDirX * 16.0
                    val destZ = z + fleeDirZ * 16.0
                    navigation.moveTo(destX, y, destZ, 1.38)
                    lastNavTick = tickCount
                }
                if (horizontalCollision && onGround()) {
                    jumpControl.jump()
                }
            }

            GuardianState.DESPAWNING -> {
                ServerReviveService.cancelNpcHelperRevive(this)
                spawnDespawnParticles(serverLevel)
                discard()
            }
        }
    }

    private fun performPortalTeleportBeside(level: ServerLevel, target: ServerPlayer) {
        // Origin Ender Pearl portal burst + sound
        level.sendParticles(ParticleTypes.PORTAL, x, y + 1.0, z, 28, 0.35, 0.65, 0.35, 0.15)
        level.playSound(null, x, y, z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 1.0f)

        val dest = findSafeSpotBeside(level, target)
        navigation.stop()
        teleportTo(dest.first, dest.second, dest.third)
        setDeltaMovement(0.0, 0.0, 0.0)

        // Destination Ender Pearl portal burst + sound
        level.sendParticles(ParticleTypes.PORTAL, dest.first, dest.second + 1.0, dest.third, 32, 0.35, 0.65, 0.35, 0.15)
        level.playSound(null, dest.first, dest.second, dest.third, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.9f, 1.08f)
    }

    private fun findSafeSpotBeside(level: ServerLevel, target: ServerPlayer): Triple<Double, Double, Double> {
        val offsets = listOf(1.0 to 0.0, -1.0 to 0.0, 0.0 to 1.0, 0.0 to -1.0, 0.8 to 0.8, -0.8 to -0.8)
        for ((ox, oz) in offsets) {
            val cx = target.x + ox
            val cz = target.z + oz
            val bp = BlockPos.containing(cx, target.y, cz)
            val below = level.getBlockState(bp.below())
            val feet = level.getBlockState(bp)
            val head = level.getBlockState(bp.above())
            if (!below.getCollisionShape(level, bp.below()).isEmpty &&
                feet.getCollisionShape(level, bp).isEmpty &&
                head.getCollisionShape(level, bp.above()).isEmpty
            ) {
                return Triple(cx, bp.y.toDouble(), cz)
            }
        }
        return Triple(target.x, target.y, target.z)
    }

    private fun spawnDespawnParticles(level: ServerLevel) {
        level.sendParticles(ParticleTypes.PORTAL, x, y + 1.0, z, 36, 0.40, 0.70, 0.40, 0.18)
        level.sendParticles(ParticleTypes.POOF, x, y + 0.9, z, 16, 0.30, 0.55, 0.30, 0.04)
        level.playSound(null, x, y, z, SoundEvents.ENDERMAN_TELEPORT, SoundSource.PLAYERS, 0.55f, 1.35f)
    }

    override fun addAdditionalSaveData(tag: CompoundTag) {
        super.addAdditionalSaveData(tag)
        targetPlayerUuid?.let { tag.putUUID("TargetPlayerUuid", it) }
        tag.putString("SkinName", skinName)
        tag.putBoolean("ShowNametag", showNametag)
        if (!skinProfileTag.isEmpty) tag.put("SkinProfile", skinProfileTag.copy())
        tag.putString("GuardianState", runtimeState.state.serializedName)
        tag.putInt("StateTicks", runtimeState.stateTicks)
        tag.putInt("TeleportCount", runtimeState.teleportCount)
    }

    override fun readAdditionalSaveData(tag: CompoundTag) {
        super.readAdditionalSaveData(tag)
        if (tag.hasUUID("TargetPlayerUuid")) targetPlayerUuid = tag.getUUID("TargetPlayerUuid")
        if (tag.contains("ShowNametag")) showNametag = tag.getBoolean("ShowNametag")
        if (tag.contains("SkinName")) skinName = tag.getString("SkinName")
        if (tag.contains("SkinProfile", Tag.TAG_COMPOUND.toInt())) {
            skinProfileTag = tag.getCompound("SkinProfile").copy()
        }
        val st = GuardianState.fromName(tag.getString("GuardianState")) ?: GuardianState.APPROACHING
        runtimeState = GuardianRuntimeState(
            state = st,
            stateTicks = tag.getInt("StateTicks"),
            teleportCount = tag.getInt("TeleportCount")
        )
        guardianState = st
    }

    companion object {
        private val DATA_SKIN_NAME: EntityDataAccessor<String> =
            SynchedEntityData.defineId(GuardianRescuerEntity::class.java, EntityDataSerializers.STRING)
        private val DATA_PROFILE_TAG: EntityDataAccessor<CompoundTag> =
            SynchedEntityData.defineId(GuardianRescuerEntity::class.java, EntityDataSerializers.COMPOUND_TAG)
        private val DATA_GUARDIAN_STATE: EntityDataAccessor<Int> =
            SynchedEntityData.defineId(GuardianRescuerEntity::class.java, EntityDataSerializers.INT)
        private val DATA_SHOW_NAMETAG: EntityDataAccessor<Boolean> =
            SynchedEntityData.defineId(GuardianRescuerEntity::class.java, EntityDataSerializers.BOOLEAN)

        fun createAttributes(): AttributeSupplier.Builder =
            createMobAttributes()
                .add(Attributes.MAX_HEALTH, 20.0)
                .add(Attributes.MOVEMENT_SPEED, 0.34)
                .add(Attributes.FOLLOW_RANGE, 40.0)
                .add(Attributes.KNOCKBACK_RESISTANCE, 1.0)
                .add(Attributes.STEP_HEIGHT, 1.1)
    }
}
