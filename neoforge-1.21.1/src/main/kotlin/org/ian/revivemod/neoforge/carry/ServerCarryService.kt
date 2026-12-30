package org.ian.revivemod.neoforge.carry

import net.minecraft.ChatFormatting
import net.minecraft.network.chat.Component
import net.minecraft.resources.ResourceLocation
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.ai.attributes.AttributeModifier
import net.minecraft.world.entity.ai.attributes.Attributes
import net.minecraft.world.phys.AABB
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.network.PacketDistributor
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarrySession
import org.ian.revivemod.common.carry.CarrySevereOutcome
import org.ian.revivemod.common.carry.CarryTargetKind
import org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.event.CarryLifecycleEvent
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getBodyWeight
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.event.ReviveEventHandler
import org.ian.revivemod.neoforge.network.CarryClientAction
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.network.SyncCarryAnchorPayload
import org.ian.revivemod.neoforge.network.SyncCarrySessionPayload
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

/**
 * Server-authoritative orchestrator for Phase 5/5.5 Carry system (`PRINCESS_CARRY` & `PIGGYBACK`):
 * - Dedicated Carry key (`[C]`) pickup / voluntary drop & Swap key (`[X]`)
 * - Smooth pickup (`pickupProgress`), shoulder-arc swap (`swapProgress`), and zero-flicker position sync
 *   (NEVER calls `connection.teleport` per tick, preserving carried player's mouse `yRot`/`xRot` 100%!)
 * - Tactical rescue mechanics: voluntary `LIGHT` drop -> `HALF_KNEELING` (50%), crouched `PRINCESS_CARRY`
 *   stabilization (`0.25x` timer + up to `-30%` revive time), and 2nd-player cooperative assist on the move
 * - Seamless `CarrySession` transfer on logout (`ONLINE_PLAYER -> OFFLINE_BODY`) and login (`OFFLINE_BODY -> ONLINE_PLAYER`)
 */
object ServerCarryService {
    private const val MAX_PICKUP_RANGE = 2.65
    private const val MAX_COOP_ASSIST_RANGE = 2.60
    private val CARRY_SPEED_MODIFIER_ID: ResourceLocation =
        ResourceLocation.fromNamespaceAndPath(ReviveMod.ID, "carry_speed_modifier")

    private val manager = CarryManager()
    private val carriedEntityIds = ConcurrentHashMap<UUID, Int>()
    private val carriedLevels = ConcurrentHashMap<UUID, ServerLevel>()
    private val pendingStabilizeDiscounts = ConcurrentHashMap<UUID, Double>()
    private val pendingCoopReviveProgress = ConcurrentHashMap<UUID, Double>()
    private val lastSafeCarrierPositions = ConcurrentHashMap<UUID, Vec3>()
    private var tickCounter = 0L

    fun getSessionByCarrier(carrierUuid: UUID): CarrySession? = manager.getByCarrier(carrierUuid)

    fun getSessionByCarried(carriedUuid: UUID): CarrySession? = manager.getByCarried(carriedUuid)

    fun isEntityCarried(entityUuid: UUID): Boolean = manager.getByCarried(entityUuid) != null

    fun isCarrying(carrierUuid: UUID): Boolean = manager.getByCarrier(carrierUuid) != null

    fun areInSameCarrySession(a: UUID, b: UUID): Boolean {
        val byA = manager.getByCarrier(a)
        if (byA != null && byA.carriedId == b) return true
        val byB = manager.getByCarrier(b)
        return byB != null && byB.carriedId == a
    }

    fun consumePendingStabilizeDiscount(targetUuid: UUID): Double =
        pendingStabilizeDiscounts.remove(targetUuid)?.coerceIn(0.0, 0.75) ?: 0.0

    fun consumePendingReviveProgress(targetUuid: UUID): Double =
        pendingCoopReviveProgress.remove(targetUuid)?.coerceIn(0.0, 0.90) ?: 0.0

    fun getTimerMultiplierForCarried(carriedUuid: UUID): Double {
        val session = manager.getByCarried(carriedUuid) ?: return 1.0
        return CarryManager.carriedTimerRateMultiplier(
            mode = session.mode,
            config = ReviveServerConfig.toConfigData(),
            stabilizing = session.stabilizing,
            coopAssisted = session.coopHelperId != null
        )
    }

    fun canCarrierAttack(carrierUuid: UUID): Boolean {
        val session = manager.getByCarrier(carrierUuid) ?: return true
        return CarryManager.canCarrierAttack(session.mode, ReviveServerConfig.toConfigData())
    }

    fun canCarrierUseShield(carrierUuid: UUID): Boolean {
        val session = manager.getByCarrier(carrierUuid) ?: return true
        return CarryManager.canCarrierUseShield(session.mode, ReviveServerConfig.toConfigData())
    }

    fun handleClientAction(carrier: ServerPlayer, action: CarryClientAction, targetEntityId: Int) {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled || !config.enableCarrySystem) return

        when (action) {
            CarryClientAction.DROP -> {
                dropByCarrier(carrier, voluntary = true)
            }

            CarryClientAction.SWAP -> {
                val existing = manager.getByCarrier(carrier.uuid) ?: return
                val stage = resolveTargetStage(carrier.server, existing)
                val swapped = manager.requestSwapMode(carrier.uuid, stage, config) ?: return
                val carriedEntity = findCarriedEntity(carrier.server, swapped)
                if (carriedEntity != null) {
                    carriedEntity.refreshDimensions()
                    broadcastSession(carrier, carriedEntity, swapped, removed = false)
                    if (carriedEntity is LivingEntity) {
                        NeoForge.EVENT_BUS.post(
                            CarryLifecycleEvent(carrier, carriedEntity, CarryLifecycleEvent.Action.MODE_SWAPPED, swapped.mode, carrier.position())
                        )
                    }
                }
                carrier.serverLevel().playSound(
                    null, carrier.x, carrier.y, carrier.z,
                    SoundEvents.ARMOR_EQUIP_LEATHER.value(), SoundSource.PLAYERS, 0.55f, 0.95f
                )
            }

            CarryClientAction.PICKUP -> {
                if (manager.getByCarrier(carrier.uuid) != null) {
                    dropByCarrier(carrier, voluntary = true)
                    return
                }
                val rawTarget = if (targetEntityId >= 0) {
                    carrier.serverLevel().getEntity(targetEntityId)
                } else {
                    findClosestCarryableEntity(carrier)
                } ?: return
                tryStartCarry(carrier, rawTarget)
            }
        }
    }

    fun handleStabilizeToggle(carrier: ServerPlayer, active: Boolean) {
        val config = ReviveServerConfig.toConfigData()
        val updated = manager.setStabilizing(carrier.uuid, active, config) ?: return
        val carried = findCarriedEntity(carrier.server, updated) ?: return
        applyCarrierSpeedModifier(carrier, updated, carried, config)
        broadcastSession(carrier, carried, updated, removed = false)
    }

    /**
     * Phase 5.8: Charged Throw (`Shift + Release C`).
     * Launches the carried downed player / offline body / corpse forward/upward along carrier's look vector,
     * scaled by `charge`, `revivemod:body_weight` + armor, Strength, and Weakness (no automatic `HALF_KNEELING`!).
     */
    fun handleThrowAction(carrier: ServerPlayer, charge: Double) {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled || !config.enableCarrySystem || !config.enableCarryThrow) {
            dropByCarrier(carrier, voluntary = true)
            return
        }
        val existing = manager.getByCarrier(carrier.uuid) ?: return
        val carriedEntity = findCarriedEntity(carrier.server, existing)
        val carriedWeight = computeEntityCarryWeight(carriedEntity, config)
        val stage = resolveTargetStage(carrier.server, existing)

        val dropResult = manager.dropByCarrierWithResult(carrier.uuid, stage, voluntary = false, config = config) ?: return
        val removed = dropResult.session
        clearCarrierSpeedModifier(carrier)
        lastSafeCarrierPositions.remove(carrier.uuid)
        carriedEntityIds.remove(removed.carriedId)
        carriedLevels.remove(removed.carriedId)

        if (carriedEntity != null && carriedEntity.isAlive) {
            val strengthLvl = carrier.getEffect(MobEffects.DAMAGE_BOOST)?.let { it.amplifier + 1 } ?: 0
            val weaknessLvl = carrier.getEffect(MobEffects.WEAKNESS)?.let { it.amplifier + 1 } ?: 0
            val look = carrier.lookAngle
            val vel = CarryWeightAndThrowCalculator.computeThrowVelocity(
                lookDirection = Vec3d(look.x, look.y, look.z),
                charge = charge.coerceIn(0.0, 1.0),
                carriedWeight = carriedWeight,
                strengthLevel = strengthLvl,
                weaknessLevel = weaknessLvl,
                config = config,
                carrierHasRescueHarness = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasRescueHarnessEquipped(carrier)
            )

            // Spawn slightly ahead of carrier's chest so the thrown body doesn't clip carrier or floor
            val forward = Vec3d.fromYawDegrees(carrier.yRot.toDouble())
            val startX = carrier.x + forward.x * 0.55
            val startY = carrier.y + 0.95
            val startZ = carrier.z + forward.z * 0.55
            val testBox = AABB(startX - 0.25, startY, startZ - 0.25, startX + 0.25, startY + 0.50, startZ + 0.25)
            val launchX = if (carrier.serverLevel().noCollision(carriedEntity, testBox)) startX else carrier.x
            val launchZ = if (carrier.serverLevel().noCollision(carriedEntity, testBox)) startZ else carrier.z

            carriedEntity.isNoGravity = false
            carriedEntity.refreshDimensions()
            carriedEntity.setPos(launchX, startY, launchZ)
            carriedEntity.fallDistance = 0f
            carriedEntity.setOnGround(false)
            carriedEntity.setDeltaMovement(vel.x, vel.y, vel.z)
            carriedEntity.hasImpulse = true
            if (carriedEntity is LivingEntity) {
                carriedEntity.hurtMarked = true
            }
            if (carriedEntity is ServerPlayer) {
                ReviveEventHandler.grantClimbGraceTicks(carriedEntity.uuid, carrier.serverLevel().gameTime, 30L)
                PacketDistributor.sendToPlayer(carriedEntity, SyncCarryAnchorPayload(carriedEntity.id, launchX, startY, launchZ))
            }
            broadcastSession(carrier, carriedEntity, removed, removed = true)
            if (carriedEntity is LivingEntity) {
                NeoForge.EVENT_BUS.post(
                    CarryLifecycleEvent(carrier, carriedEntity, CarryLifecycleEvent.Action.THROWN, removed.mode, carriedEntity.position())
                )
            }
            carrier.serverLevel().playSound(
                null, carrier.x, carrier.y, carrier.z,
                SoundEvents.PLAYER_ATTACK_SWEEP, SoundSource.PLAYERS, 0.75f, 0.80f + (charge.toFloat() * 0.25f)
            )
        } else {
            broadcastRemovedByIds(carrier, removed)
        }
    }

    /**
     * Phase 5.8: Immediate post-movement hitbox sync & optional `PRINCESS_CARRY` wide door collision check
     * called right inside `ReviveEventHandler.onPlayerTickPost` so the carried hitbox NEVER lags behind a sprinting carrier!
     */
    fun syncCarriedHitboxAfterCarrierTick(carrier: ServerPlayer) {
        val session = manager.getByCarrier(carrier.uuid) ?: run {
            lastSafeCarrierPositions.remove(carrier.uuid)
            return
        }
        val config = ReviveServerConfig.toConfigData()

        val carried = findCarriedEntity(carrier.server, session) ?: return
        if (!carried.isAlive || carried.isRemoved || carried.level() != carrier.level()) return
        val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
        val carriedScale = DownedPhysicsHelper.entityScaleOf(carried)

        // Optional wide door collision check in PRINCESS_CARRY (scaled by carriedScale!)
        if (config.princessCarryWideCollision && session.mode == CarryMode.PRINCESS_CARRY && !session.isPickingUp) {
            val prevPos = lastSafeCarrierPositions[carrier.uuid]
            if (isPrincessWideBodyBlocked(carrier, carrierScale, carriedScale)) {
                if (prevPos != null && prevPos.distanceToSqr(carrier.position()) > 1e-5) {
                    carrier.setPos(prevPos.x, carrier.y, prevPos.z)
                    carrier.setDeltaMovement(0.0, carrier.deltaMovement.y, 0.0)
                    carrier.hurtMarked = true
                }
            } else {
                lastSafeCarrierPositions[carrier.uuid] = carrier.position()
            }
        } else {
            lastSafeCarrierPositions[carrier.uuid] = carrier.position()
        }

        anchorCarriedEntity(carrier, carried, session, carrierScale, carriedScale)
    }

    private fun isPrincessWideBodyBlocked(carrier: ServerPlayer, carrierScale: Double = 1.0, carriedScale: Double = 1.0): Boolean {
        val level = carrier.serverLevel()
        val forward = Vec3d.fromYawDegrees(carrier.yRot.toDouble())
        val right = forward.horizontalRight()
        val lateralReach = 0.62 * carriedScale
        val centerX = carrier.x + forward.x * (0.34 * carrierScale)
        val centerZ = carrier.z + forward.z * (0.34 * carrierScale)
        val yLow = carrier.y + 0.65 * carrierScale
        val yHigh = carrier.y + 1.50 * carrierScale
        val leftBox = AABB(
            centerX - right.x * lateralReach - 0.16, yLow, centerZ - right.z * lateralReach - 0.16,
            centerX - right.x * lateralReach + 0.16, yHigh, centerZ - right.z * lateralReach + 0.16
        )
        val rightBox = AABB(
            centerX + right.x * lateralReach - 0.16, yLow, centerZ + right.z * lateralReach - 0.16,
            centerX + right.x * lateralReach + 0.16, yHigh, centerZ + right.z * lateralReach + 0.16
        )
        return !level.noCollision(carrier, leftBox) && !level.noCollision(carrier, rightBox)
    }

    fun handleCoopAssistToggle(helper: ServerPlayer, carriedEntityId: Int, active: Boolean) {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled || !config.enableCoopCarryAssist) return

        if (!active) {
            for (session in manager.allSessions()) {
                if (session.coopHelperId == helper.uuid) {
                    val stage = resolveTargetStage(helper.server, session)
                    val cleared = manager.setCoopHelper(session.carriedId, null, stage, config) ?: continue
                    val carrier = helper.server.playerList.getPlayer(cleared.carrierId)
                    val carried = findCarriedEntity(helper.server, cleared)
                    if (carrier != null && carried != null) {
                        broadcastSession(carrier, carried, cleared, removed = false)
                    }
                }
            }
            return
        }

        if (!helper.isAlive || helper.isSpectator || helper.getReviveState().isDowned) return
        val target = helper.serverLevel().getEntity(carriedEntityId) ?: return
        if (helper.distanceTo(target) > MAX_COOP_ASSIST_RANGE) return

        val targetUuid = when (target) {
            is ServerPlayer -> target.uuid
            is OfflineDownedEntity -> target.ownerUuid ?: return
            else -> return
        }
        val session = manager.getByCarried(targetUuid) ?: return
        val stage = resolveTargetStage(helper.server, session)
        val updated = manager.setCoopHelper(targetUuid, helper.uuid, stage, config) ?: return
        val carrier = helper.server.playerList.getPlayer(updated.carrierId) ?: return
        broadcastSession(carrier, target, updated, removed = false)
    }

    fun tryStartCarry(carrier: ServerPlayer, target: Entity): Boolean {
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled || !config.enableCarrySystem) return false
        if (!carrier.isAlive || carrier.isSpectator || carrier.getReviveState().isDowned) return false
        if (manager.getByCarrier(carrier.uuid) != null || manager.getByCarried(carrier.uuid) != null) return false
        if (target.id == carrier.id || !target.isAlive || target.isRemoved) return false
        val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
        val carriedScale = DownedPhysicsHelper.entityScaleOf(target)
        val maxPickupRange = ScaleAwareMetrics.effectiveCarryReach(carrierScale, carriedScale, config, isServerValidation = true)
        if (carrier.distanceTo(target) > maxPickupRange) return false
        if (!ScaleAwareMetrics.canCarryByScale(carrierScale, carriedScale, config)) return false

        val targetUuid: UUID
        val kind: CarryTargetKind
        val stage: DownedStage

        when (target) {
            is ServerPlayer -> {
                if (target.isSpectator) return false
                val st = target.getReviveState()
                if (!st.isDowned) return false
                targetUuid = target.uuid
                kind = CarryTargetKind.ONLINE_PLAYER
                stage = st.stage
            }

            is OfflineDownedEntity -> {
                val owner = target.ownerUuid ?: return false
                if (!target.downedStage.isDowned) return false
                targetUuid = owner
                kind = CarryTargetKind.OFFLINE_BODY
                stage = target.downedStage
            }

            is PlayerCorpseEntity -> {
                if (target.isLockedForProcedure) {
                    carrier.displayClientMessage(
                        Component.translatable("revivemod.corpse.locked_procedure").withStyle(ChatFormatting.GOLD),
                        true
                    )
                    return false
                }
                targetUuid = target.uuid
                kind = CarryTargetKind.CORPSE
                stage = DownedStage.ALIVE
            }

            else -> return false
        }

        // Cancel any active revive session or QTE on target/carrier before picking up
        ServerReviveService.handleCancelRevive(carrier)
        if (kind == CarryTargetKind.ONLINE_PLAYER || kind == CarryTargetKind.OFFLINE_BODY) {
            ServerReviveService.cancelSessionByTargetUuid(carrier.server, targetUuid)
            ReviveNetwork.clearServerQteSession(targetUuid)
        }

        val session = manager.startCarry(
            carrierId = carrier.uuid,
            carriedId = targetUuid,
            targetKind = kind,
            targetStage = stage,
            desiredMode = CarryMode.PRINCESS_CARRY,
            currentTick = carrier.serverLevel().gameTime,
            config = config,
            instantPickup = false,
            carrierScale = carrierScale,
            carriedScale = carriedScale
        ) ?: return false

        carriedEntityIds[targetUuid] = target.id
        carriedLevels[targetUuid] = carrier.serverLevel()
        lastSafeCarrierPositions[carrier.uuid] = carrier.position()
        target.isNoGravity = true
        target.fallDistance = 0f
        target.setDeltaMovement(0.0, 0.0, 0.0)
        target.refreshDimensions()
        applyCarrierSpeedModifier(carrier, session, target, config)
        broadcastSession(carrier, target, session, removed = false)
        NeoForge.EVENT_BUS.post(
            CarryLifecycleEvent(carrier, target as LivingEntity, CarryLifecycleEvent.Action.PICKED_UP, session.mode, carrier.position())
        )

        carrier.serverLevel().playSound(
            null, carrier.x, carrier.y, carrier.z,
            SoundEvents.ARMOR_EQUIP_GENERIC.value(), SoundSource.PLAYERS, 0.60f, 0.85f
        )
        return true
    }

    fun dropByCarrier(carrier: ServerPlayer, voluntary: Boolean = true): Boolean {
        val existing = manager.getByCarrier(carrier.uuid) ?: return false
        val config = ReviveServerConfig.toConfigData()
        val stage = resolveTargetStage(carrier.server, existing)
        val dropResult = manager.dropByCarrierWithResult(carrier.uuid, stage, voluntary, config) ?: return false
        val removed = dropResult.session

        clearCarrierSpeedModifier(carrier)
        lastSafeCarrierPositions.remove(carrier.uuid)
        val carriedEntity = findCarriedEntity(carrier.server, removed)
        carriedEntityIds.remove(removed.carriedId)
        carriedLevels.remove(removed.carriedId)

        if (dropResult.stabilizeReviveDiscount > 0.005) {
            pendingStabilizeDiscounts[removed.carriedId] = dropResult.stabilizeReviveDiscount
        }
        if (dropResult.preservedReviveProgress > 0.005) {
            pendingCoopReviveProgress[removed.carriedId] = dropResult.preservedReviveProgress
        }

        if (carriedEntity != null && carriedEntity.isAlive) {
            placeSafelyOnGround(carrier, carriedEntity)
            // Apply voluntary LIGHT -> HALF_KNEELING (or co-op 50% checkpoint) seamlessly!
            if (carriedEntity is ServerPlayer && dropResult.shouldEnterHalfKneeling) {
                val cur = carriedEntity.getReviveState()
                if (cur.stage == DownedStage.LIGHT) {
                    val halfKneel = cur.copy(
                        posture = DownedPosture.HALF_KNEELING,
                        checkpointReached = true,
                        checkpointProgress = maxOf(cur.checkpointProgress, dropResult.preservedReviveProgress)
                            .coerceIn(config.halfKneelingCheckpointProgress, 0.95),
                        remainingStageTicks = maxOf(cur.remainingStageTicks, config.halfKneelingTimerTicks),
                        maxStageTicks = maxOf(cur.maxStageTicks, config.halfKneelingTimerTicks)
                    )
                    carriedEntity.setReviveState(halfKneel)
                    DownedPhysicsHelper.syncPoseAndDimensions(carriedEntity, true)
                    ReviveNetwork.syncToTrackingAndSelf(carriedEntity, halfKneel)
                }
            } else if (carriedEntity is OfflineDownedEntity && dropResult.shouldEnterHalfKneeling &&
                carriedEntity.downedStage == DownedStage.LIGHT
            ) {
                carriedEntity.downedPosture = DownedPosture.HALF_KNEELING
            }
            broadcastSession(carrier, carriedEntity, removed, removed = true)
            if (carriedEntity is LivingEntity) {
                NeoForge.EVENT_BUS.post(
                    CarryLifecycleEvent(carrier, carriedEntity, CarryLifecycleEvent.Action.DROPPED, removed.mode, carriedEntity.position())
                )
            }
        } else {
            broadcastRemovedByIds(carrier, removed)
        }
        carrier.serverLevel().playSound(
            null, carrier.x, carrier.y, carrier.z,
            SoundEvents.WOOL_PLACE, SoundSource.PLAYERS, 0.55f, 0.90f
        )
        return true
    }

    /**
     * Phase 5.5: Seamless carry transfer when a carried player logs out -> `OfflineDownedEntity`.
     * The carrier keeps holding the offline body without interruption!
     */
    fun transferCarriedToOfflineBody(server: MinecraftServer, playerUuid: UUID, body: OfflineDownedEntity): Boolean {
        val transferred = manager.transferCarriedTarget(playerUuid, playerUuid, CarryTargetKind.OFFLINE_BODY) ?: return false
        carriedEntityIds[playerUuid] = body.id
        (body.level() as? ServerLevel)?.let { carriedLevels[playerUuid] = it }
        body.isNoGravity = true
        body.setDeltaMovement(0.0, 0.0, 0.0)
        body.refreshDimensions()
        val carrier = server.playerList.getPlayer(transferred.carrierId)
        if (carrier != null) {
            broadcastSession(carrier, body, transferred, removed = false)
        }
        return true
    }

    /**
     * Phase 5.5: Seamless carry transfer when a carried `OfflineDownedEntity`'s owner logs back in!
     * Transfers the active carry session directly back onto the live `ServerPlayer` BEFORE discarding the offline body.
     */
    fun transferCarriedBackToOnlinePlayer(server: MinecraftServer, player: ServerPlayer): Boolean {
        val existing = manager.getByCarried(player.uuid) ?: return false
        if (existing.targetKind != CarryTargetKind.OFFLINE_BODY) return false
        val transferred = manager.transferCarriedTarget(player.uuid, player.uuid, CarryTargetKind.ONLINE_PLAYER) ?: return false
        carriedEntityIds[player.uuid] = player.id
        carriedLevels[player.uuid] = player.serverLevel()
        player.isNoGravity = true
        player.setDeltaMovement(0.0, 0.0, 0.0)
        player.refreshDimensions()
        val carrier = server.playerList.getPlayer(transferred.carrierId)
        if (carrier != null) {
            broadcastSession(carrier, player, transferred, removed = false)
        }
        return true
    }

    fun onCarrierDamaged(carrier: ServerPlayer, damageAmount: Float) {
        val session = manager.getByCarrier(carrier.uuid) ?: return
        val config = ReviveServerConfig.toConfigData()
        if (CarryManager.shouldDropOnCarrierDamage(damageAmount.toDouble(), config)) {
            dropByCarrier(carrier, voluntary = false)
        } else {
            applyCarrierSpeedModifier(carrier, session, findCarriedEntity(carrier.server, session), config)
        }
    }

    fun onCarriedEscalatedToSevere(server: MinecraftServer, carriedUuid: UUID) {
        val config = ReviveServerConfig.toConfigData()
        val (outcome, session) = manager.onCarriedEscalatedToSevere(carriedUuid, config)
        if (session == null && outcome == CarrySevereOutcome.UNCHANGED) return
        val activeSession = session ?: return
        val carrier = server.playerList.getPlayer(activeSession.carrierId)
        val carriedEntity = findCarriedEntity(server, activeSession)

        when (outcome) {
            CarrySevereOutcome.SWITCHED_TO_PRINCESS -> {
                if (carrier != null) {
                    applyCarrierSpeedModifier(carrier, activeSession, carriedEntity, config)
                    if (carriedEntity != null) {
                        carriedEntity.refreshDimensions()
                        broadcastSession(carrier, carriedEntity, activeSession, removed = false)
                    }
                }
            }

            CarrySevereOutcome.DROPPED -> {
                carriedEntityIds.remove(activeSession.carriedId)
                carriedLevels.remove(activeSession.carriedId)
                if (carrier != null) {
                    clearCarrierSpeedModifier(carrier)
                    if (carriedEntity != null) {
                        placeSafelyOnGround(carrier, carriedEntity)
                        broadcastSession(carrier, carriedEntity, activeSession, removed = true)
                    } else {
                        broadcastRemovedByIds(carrier, activeSession)
                    }
                }
            }

            CarrySevereOutcome.UNCHANGED -> {
                if (carrier != null && carriedEntity != null) {
                    broadcastSession(carrier, carriedEntity, activeSession, removed = false)
                }
            }
        }
    }

    fun onEntityRemovedOrInvalid(server: MinecraftServer, entityUuid: UUID) {
        val asCarrier = manager.dropByCarrier(entityUuid)
        if (asCarrier != null) {
            val carrier = server.playerList.getPlayer(asCarrier.carrierId)
            if (carrier != null) clearCarrierSpeedModifier(carrier)
            val carried = findCarriedEntity(server, asCarrier)
            carriedEntityIds.remove(asCarrier.carriedId)
            carriedLevels.remove(asCarrier.carriedId)
            if (carrier != null && carried != null) {
                placeSafelyOnGround(carrier, carried)
                broadcastSession(carrier, carried, asCarrier, removed = true)
            } else {
                if (carried != null) {
                    carried.isNoGravity = false
                    carried.refreshDimensions()
                }
                broadcastRemovedGlobal(asCarrier)
            }
        }
        val asCarried = manager.dropByCarried(entityUuid)
        if (asCarried != null) {
            val carrier = server.playerList.getPlayer(asCarried.carrierId)
            if (carrier != null) clearCarrierSpeedModifier(carrier)
            carriedEntityIds.remove(asCarried.carriedId)
            carriedLevels.remove(asCarried.carriedId)
            if (carrier != null) {
                broadcastRemovedByIds(carrier, asCarried)
            } else {
                broadcastRemovedGlobal(asCarried)
            }
        }
    }

    fun onServerTick(server: MinecraftServer) {
        tickCounter++
        val sessions = manager.allSessions()
        if (sessions.isEmpty()) return

        val config = ReviveServerConfig.toConfigData()

        // Validate active co-op helpers are still alive & within range before ticking progress
        for (session in sessions) {
            val helperId = session.coopHelperId ?: continue
            val helper = server.playerList.getPlayer(helperId)
            val carried = findCarriedEntity(server, session)
            if (helper == null || !helper.isAlive || helper.getReviveState().isDowned ||
                carried == null || helper.level() != carried.level() ||
                helper.distanceTo(carried) > MAX_COOP_ASSIST_RANGE + 0.6
            ) {
                manager.setCoopHelper(session.carriedId, null, resolveTargetStage(server, session), config)
            }
        }

        val ticked = manager.tickSessions(config)
        val dirtySet = ticked.map { it.carrierId }.toSet()

        for (session in manager.allSessions()) {
            val carrier = server.playerList.getPlayer(session.carrierId)
            val carried = findCarriedEntity(server, session)

            if (carrier == null || !carrier.isAlive || carrier.isSpectator || carrier.getReviveState().isDowned ||
                carried == null || !carried.isAlive || carried.isRemoved ||
                carried.level() != carrier.level()
            ) {
                onEntityRemovedOrInvalid(server, session.carrierId)
                continue
            }

            if (carried is ServerPlayer && !carried.getReviveState().isDowned) {
                dropByCarrier(carrier, voluntary = false)
                continue
            }
            if (carried is OfflineDownedEntity && !carried.downedStage.isDowned) {
                dropByCarrier(carrier, voluntary = false)
                continue
            }

            // Enforce carrier movement speed (weight + armor + Strength/Weakness!) & sprint policy
            applyCarrierSpeedModifier(carrier, session, carried, config)
            if (!CarryManager.canCarrierSprint(session.mode, config, session.stabilizing) && carrier.isSprinting) {
                carrier.isSprinting = false
            }

            // Anchor carried entity smoothly WITHOUT calling connection.teleport (0 camera flicker!)
            anchorCarriedEntity(
                carrier = carrier,
                carried = carried,
                session = session,
                carrierScale = DownedPhysicsHelper.entityScaleOf(carrier),
                carriedScale = DownedPhysicsHelper.entityScaleOf(carried)
            )

            if (session.carrierId in dirtySet || tickCounter % 15L == 0L) {
                broadcastSession(carrier, carried, session, removed = false)
            }
        }
    }

    fun syncActiveSessionsToPlayer(recipient: ServerPlayer) {
        val server = recipient.server
        for (session in manager.allSessions()) {
            val carrier = server.playerList.getPlayer(session.carrierId) ?: continue
            val carried = findCarriedEntity(server, session) ?: continue
            PacketDistributor.sendToPlayer(recipient, buildPayload(carrier, carried, session, removed = false))
        }
    }

    fun clear() {
        manager.clear()
        carriedEntityIds.clear()
        carriedLevels.clear()
        pendingStabilizeDiscounts.clear()
        pendingCoopReviveProgress.clear()
        lastSafeCarrierPositions.clear()
        tickCounter = 0L
    }

    /**
     * Updates logical server coordinates without `connection.teleport` (which resets client `yRot`/`xRot`
     * and causes mouse camera flicker!). Sends a lightweight position-only [SyncCarryAnchorPayload] to
     * the carried player so client physics & hitboxes track cleanly while mouse look stays 100% free.
     */
    private fun anchorCarriedEntity(
        carrier: ServerPlayer,
        carried: Entity,
        session: CarrySession,
        carrierScale: Double,
        carriedScale: Double
    ) {
        val prevAnchor = CarryManager.computeCarriedAnchor(
            carrierX = carrier.xo,
            carrierY = carrier.yo,
            carrierZ = carrier.zo,
            carrierYawDegrees = carrier.yBodyRotO.toDouble(),
            mode = session.mode,
            previousMode = session.previousMode,
            swapProgress = session.swapProgress,
            pickupProgress = session.pickupProgress,
            carrierScale = carrierScale,
            carriedScale = carriedScale
        )
        val currAnchor = CarryManager.computeCarriedAnchor(
            carrierX = carrier.x,
            carrierY = carrier.y,
            carrierZ = carrier.z,
            carrierYawDegrees = carrier.yBodyRot.toDouble(),
            mode = session.mode,
            previousMode = session.previousMode,
            swapProgress = session.swapProgress,
            pickupProgress = session.pickupProgress,
            carrierScale = carrierScale,
            carriedScale = carriedScale
        )
        val rawX = currAnchor.x
        val rawY = currAnchor.y
        val rawZ = currAnchor.z
        val yawDeg = currAnchor.bodyYawDegrees

        val level = carrier.serverLevel()
        val compactBox = AABB(rawX - 0.25, rawY, rawZ - 0.25, rawX + 0.25, rawY + 0.55, rawZ + 0.25)
        val finalX: Double
        val finalZ: Double
        if (level.noCollision(carried, compactBox)) {
            finalX = rawX
            finalZ = rawZ
        } else {
            finalX = carrier.x + (rawX - carrier.x) * 0.25
            finalZ = carrier.z + (rawZ - carrier.z) * 0.25
        }

        carried.isNoGravity = true
        carried.fallDistance = 0f
        carried.setDeltaMovement(0.0, 0.0, 0.0)
        carried.setOnGround(false)
        carried.xo = prevAnchor.x
        carried.yo = prevAnchor.y
        carried.zo = prevAnchor.z
        carried.xOld = prevAnchor.x
        carried.yOld = prevAnchor.y
        carried.zOld = prevAnchor.z
        carried.setPos(finalX, rawY, finalZ)

        if (carried is ServerPlayer) {
            // Lightweight position-only sync — NEVER resets yRot/xRot camera!
            PacketDistributor.sendToPlayer(carried, SyncCarryAnchorPayload(carried.id, finalX, rawY, finalZ))
        } else {
            carried.yRot = yawDeg.toFloat()
            if (carried is LivingEntity) {
                carried.yBodyRot = yawDeg.toFloat()
                carried.yHeadRot = yawDeg.toFloat()
            }
            if (carried is OfflineDownedEntity) {
                carried.ownerUuid?.let {
                    OfflineDownedService.syncEntityLocation(
                        carrier.server, it, level.dimension().location().toString(), finalX, rawY, finalZ
                    )
                }
            }
        }
    }

    private fun placeSafelyOnGround(carrier: ServerPlayer, carried: Entity) {
        val level = carrier.serverLevel()
        val forward = Vec3d.fromYawDegrees(carrier.yRot.toDouble())
        val right = forward.horizontalRight()

        val candidates = listOf(
            carrier.x + forward.x * 0.85 to carrier.z + forward.z * 0.85,
            carrier.x + forward.x * 0.45 to carrier.z + forward.z * 0.45,
            carrier.x + right.x * 0.70 to carrier.z + right.z * 0.70,
            carrier.x - right.x * 0.70 to carrier.z - right.z * 0.70,
            carrier.x to carrier.z
        )

        var chosenX = carrier.x
        var chosenZ = carrier.z
        for ((cx, cz) in candidates) {
            val testBox = AABB(cx - 0.30, carrier.y + 0.02, cz - 0.30, cx + 0.30, carrier.y + 0.65, cz + 0.30)
            if (level.noCollision(carried, testBox)) {
                chosenX = cx
                chosenZ = cz
                break
            }
        }

        carried.isNoGravity = false
        carried.fallDistance = 0f
        carried.setDeltaMovement(0.0, 0.0, 0.0)
        carried.setPos(chosenX, carrier.y, chosenZ)
        carried.refreshDimensions()
        if (carried is ServerPlayer) {
            PacketDistributor.sendToPlayer(carried, SyncCarryAnchorPayload(carried.id, chosenX, carrier.y, chosenZ))
            val state = carried.getReviveState()
            if (state.isDowned) {
                DownedPhysicsHelper.resolveFitPostureAndPushOut(carried, state.posture, state.bodyYaw)
                DownedPhysicsHelper.syncPoseAndDimensions(carried, true)
            }
        } else {
            if (carried is PlayerCorpseEntity) {
                carried.bodyYaw = Vec3d.normalizeYawDegrees(carrier.yRot.toDouble())
            } else if (carried is OfflineDownedEntity) {
                carried.ownerUuid?.let {
                    OfflineDownedService.syncEntityLocation(
                        carrier.server, it, level.dimension().location().toString(), chosenX, carrier.y, chosenZ
                    )
                }
            }
        }
    }

    private fun computeEntityCarryWeight(
        entity: Entity?,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ): Double {
        val baseWeight = when (entity) {
            is ServerPlayer -> entity.getBodyWeight()
            is PlayerCorpseEntity -> entity.bodyWeight
            else -> CarryWeightAndThrowCalculator.BASE_BODY_WEIGHT
        }
        val armorPoints = if (entity is LivingEntity) entity.armorValue.toDouble() else 0.0
        return CarryWeightAndThrowCalculator.computeEffectiveWeight(baseWeight, armorPoints, config)
    }

    private fun applyCarrierSpeedModifier(
        carrier: ServerPlayer,
        session: CarrySession,
        carriedEntity: Entity?,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        val attr = carrier.getAttribute(Attributes.MOVEMENT_SPEED) ?: return
        val carriedWeight = computeEntityCarryWeight(carriedEntity, config)
        val strengthLvl = carrier.getEffect(MobEffects.DAMAGE_BOOST)?.let { it.amplifier + 1 } ?: 0
        val weaknessLvl = carrier.getEffect(MobEffects.WEAKNESS)?.let { it.amplifier + 1 } ?: 0
        val mult = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(
            mode = session.mode,
            carriedWeight = carriedWeight,
            strengthLevel = strengthLvl,
            weaknessLevel = weaknessLvl,
            stabilizing = session.stabilizing,
            config = config,
            carrierHasRescueHarness = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasRescueHarnessEquipped(carrier)
        )
        val delta = (mult - 1.0).coerceIn(-0.85, 0.5)
        val existing = attr.getModifier(CARRY_SPEED_MODIFIER_ID)
        if (existing == null || kotlin.math.abs(existing.amount - delta) > 0.001) {
            attr.removeModifier(CARRY_SPEED_MODIFIER_ID)
            attr.addTransientModifier(
                AttributeModifier(CARRY_SPEED_MODIFIER_ID, delta, AttributeModifier.Operation.ADD_MULTIPLIED_TOTAL)
            )
        }
    }

    private fun clearCarrierSpeedModifier(carrier: ServerPlayer) {
        carrier.getAttribute(Attributes.MOVEMENT_SPEED)?.removeModifier(CARRY_SPEED_MODIFIER_ID)
    }

    private fun findCarriedEntity(server: MinecraftServer, session: CarrySession): Entity? = when (session.targetKind) {
        CarryTargetKind.ONLINE_PLAYER -> server.playerList.getPlayer(session.carriedId)
        CarryTargetKind.OFFLINE_BODY -> OfflineDownedService.findLoadedEntity(server, session.carriedId)
        CarryTargetKind.CORPSE -> {
            val lvl = carriedLevels[session.carriedId]
            val id = carriedEntityIds[session.carriedId]
            if (lvl != null && id != null) {
                lvl.getEntity(id)
            } else {
                server.allLevels.firstNotNullOfOrNull { it.getEntity(session.carriedId) }
            }
        }
    }

    private fun resolveTargetStage(server: MinecraftServer, session: CarrySession): DownedStage = when (session.targetKind) {
        CarryTargetKind.ONLINE_PLAYER -> server.playerList.getPlayer(session.carriedId)?.getReviveState()?.stage ?: DownedStage.SEVERE
        CarryTargetKind.OFFLINE_BODY -> OfflineDownedService.findLoadedEntity(server, session.carriedId)?.downedStage ?: DownedStage.SEVERE
        CarryTargetKind.CORPSE -> DownedStage.ALIVE
    }

    private fun findClosestCarryableEntity(carrier: ServerPlayer): Entity? {
        val box = carrier.boundingBox.inflate(MAX_PICKUP_RANGE)
        val candidates = carrier.serverLevel().getEntities(carrier, box) { entity ->
            when (entity) {
                is ServerPlayer -> entity.isAlive && !entity.isSpectator && entity.getReviveState().isDowned
                is OfflineDownedEntity -> entity.isAlive && entity.downedStage.isDowned
                is PlayerCorpseEntity -> entity.isAlive
                else -> false
            }
        }
        return candidates.minByOrNull { it.distanceToSqr(carrier) }
    }

    private fun buildPayload(carrier: ServerPlayer, carried: Entity, session: CarrySession, removed: Boolean): SyncCarrySessionPayload =
        SyncCarrySessionPayload(
            carrierEntityId = carrier.id,
            carriedEntityId = carried.id,
            carrierUuid = session.carrierId,
            carriedUuid = session.carriedId,
            targetKind = session.targetKind,
            mode = session.mode,
            previousMode = session.previousMode,
            pickupProgress = session.pickupProgress,
            swapProgress = session.swapProgress,
            stabilizing = session.stabilizing,
            stabilizeBonus = session.stabilizeBonus,
            coopAssistProgress = session.coopAssistProgress,
            coopActive = session.coopHelperId != null,
            removed = removed
        )

    private fun broadcastSession(carrier: ServerPlayer, carried: Entity, session: CarrySession, removed: Boolean) {
        val payload = buildPayload(carrier, carried, session, removed)
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(carrier, payload)
        if (carried is ServerPlayer) {
            PacketDistributor.sendToPlayer(carried, payload)
        }
    }

    private fun broadcastRemovedByIds(carrier: ServerPlayer, session: CarrySession) {
        val payload = SyncCarrySessionPayload(
            carrierEntityId = carrier.id,
            carriedEntityId = carriedEntityIds[session.carriedId] ?: -1,
            carrierUuid = session.carrierId,
            carriedUuid = session.carriedId,
            targetKind = session.targetKind,
            mode = session.mode,
            previousMode = session.previousMode,
            pickupProgress = 1.0,
            swapProgress = 1.0,
            stabilizing = false,
            stabilizeBonus = 0.0,
            coopAssistProgress = 0.0,
            coopActive = false,
            removed = true
        )
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(carrier, payload)
    }

    private fun broadcastRemovedGlobal(session: CarrySession) {
        val payload = SyncCarrySessionPayload(
            carrierEntityId = -1,
            carriedEntityId = -1,
            carrierUuid = session.carrierId,
            carriedUuid = session.carriedId,
            targetKind = session.targetKind,
            mode = session.mode,
            previousMode = session.previousMode,
            pickupProgress = 1.0,
            swapProgress = 1.0,
            stabilizing = false,
            stabilizeBonus = 0.0,
            coopAssistProgress = 0.0,
            coopActive = false,
            removed = true
        )
        PacketDistributor.sendToAllPlayers(payload)
    }
}
