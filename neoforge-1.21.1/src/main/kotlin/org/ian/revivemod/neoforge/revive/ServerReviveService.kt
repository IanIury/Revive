package org.ian.revivemod.neoforge.revive

import net.minecraft.core.BlockPos
import net.minecraft.server.MinecraftServer
import net.minecraft.server.level.ServerLevel
import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.entity.LivingEntity
import net.minecraft.world.entity.MoverType
import net.minecraft.world.item.DiggerItem
import net.minecraft.world.item.ItemStack
import net.minecraft.world.item.ProjectileWeaponItem
import net.minecraft.world.item.ShieldItem
import net.minecraft.world.item.SwordItem
import net.minecraft.world.item.TieredItem
import net.minecraft.world.item.TridentItem
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.NeoForge
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.DropBackState
import org.ian.revivemod.common.revive.HelperPhase
import org.ian.revivemod.common.revive.MainHandItemKind
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.revive.ReviveManager
import org.ian.revivemod.common.revive.RevivePlacementMode
import org.ian.revivemod.common.revive.ReviveSession
import org.ian.revivemod.common.revive.ReviveSlotCalculator
import org.ian.revivemod.common.revive.ReviveTickStatus
import org.ian.revivemod.common.revive.SafeRevivePlacement
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.event.ReviveCompleteEvent
import org.ian.revivemod.neoforge.api.event.ReviveStartEvent
import org.ian.revivemod.neoforge.api.event.ReviveTickEvent
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getPlayerLuckValue
import org.ian.revivemod.neoforge.attribute.getReviveSpeedMultiplier
import org.ian.revivemod.neoforge.attribute.getRevivedSpeedMultiplier
import org.ian.revivemod.neoforge.attribute.getTraumaDurationMultiplier
import org.ian.revivemod.neoforge.attribute.getTraumaResistance
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.event.ReviveEventHandler
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.network.SyncReviveSessionPayload
import org.ian.revivemod.neoforge.network.SyncedHelperSlot
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.sound.ReviveSounds
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler
import java.util.UUID
import kotlin.math.floor
import kotlin.math.sqrt

private sealed class ReviveTargetHandle {
    abstract val targetUuid: UUID
    abstract val entity: LivingEntity
    abstract val serverLevel: ServerLevel
    abstract val stage: DownedStage
    abstract val posture: DownedPosture
    abstract val bodyYaw: Double
    abstract val entityScale: Double

    class OnlinePlayer(val player: ServerPlayer) : ReviveTargetHandle() {
        override val targetUuid: UUID get() = player.uuid
        override val entity: LivingEntity get() = player
        override val serverLevel: ServerLevel get() = player.serverLevel()
        override val stage: DownedStage get() = player.getReviveState().stage
        override val posture: DownedPosture get() = player.getReviveState().posture
        override val bodyYaw: Double get() = player.getReviveState().bodyYaw
        override val entityScale: Double get() = DownedPhysicsHelper.entityScaleOf(player)
    }

    class OfflineBody(val body: OfflineDownedEntity, override val targetUuid: UUID) : ReviveTargetHandle() {
        override val entity: LivingEntity get() = body
        override val serverLevel: ServerLevel get() = body.level() as ServerLevel
        override val stage: DownedStage get() = body.downedStage
        override val posture: DownedPosture get() = body.downedPosture
        override val bodyYaw: Double get() = body.bodyYaw
        override val entityScale: Double get() = DownedPhysicsHelper.entityScaleOf(body)
    }
}

/**
 * Server-side orchestrator bridging [ReviveManager], [ReviveSlotCalculator], and [ReviveSpaceAnalyzer]
 * to both live downed [ServerPlayer]s and disconnected [OfflineDownedEntity] bodies:
 * - 3x3x2 clearance check with up to 1-block horizontal shift away from walls (or cramped penalty)
 * - Short natural `APPROACHING` walk phase before entering `LIFTING` synchronized pose
 * - Smart closest-side slot selection, 50% LIGHT HALF_KNEELING checkpoint, fast gravity drop-back,
 *   instant Pose.STANDING + swimAmount reset on completion, and external mod API hooks.
 */
object ServerReviveService {
    private const val APPROACH_ARRIVAL_DISTANCE = 0.45
    private const val MAX_APPROACH_TICKS = 25

    private val manager = ReviveManager()
    private val npcHelpers = java.util.concurrent.ConcurrentHashMap<UUID, LivingEntity>()
    private var serverTickCounter = 0L

    fun getSessionForTarget(targetId: UUID): ReviveSession? = manager.getSessionForTarget(targetId)

    fun getSessionForHelper(helperId: UUID): ReviveSession? = manager.getSessionForHelper(helperId)

    fun isTargetActivelyBeingRevived(targetId: UUID): Boolean {
        val session = manager.getSessionForTarget(targetId) ?: return false
        return session.effectiveHelperCount > 0
    }

    fun handleReviveInteract(helper: ServerPlayer, targetEntityId: Int, active: Boolean) {
        val server = helper.server
        val config = ReviveServerConfig.toConfigData()
        if (!config.enabled) return

        if (!active) {
            handleCancelRevive(helper)
            return
        }

        if (!helper.isAlive || helper.isSpectator || helper.getReviveState().isDowned) return

        val rawTarget = helper.serverLevel().getEntity(targetEntityId) ?: return
        val handle: ReviveTargetHandle = when (rawTarget) {
            is ServerPlayer -> {
                if (rawTarget.uuid == helper.uuid || !rawTarget.isAlive || rawTarget.isSpectator) return
                if (!rawTarget.getReviveState().isDowned) return
                ReviveTargetHandle.OnlinePlayer(rawTarget)
            }

            is OfflineDownedEntity -> {
                val ownerUuid = rawTarget.ownerUuid ?: return
                if (!rawTarget.isAlive || !rawTarget.downedStage.isDowned) return
                if (!OfflineDownedService.isRecordActive(server, ownerUuid)) return
                ReviveTargetHandle.OfflineBody(rawTarget, ownerUuid)
            }

            else -> return
        }

        if (ServerCarryService.isEntityCarried(handle.targetUuid)) return
        if (ServerCarryService.isCarrying(helper.uuid)) return

        val helperScale = DownedPhysicsHelper.entityScaleOf(helper)
        val targetScale = handle.entityScale
        val maxRange = ScaleAwareMetrics.effectiveReviveReach(config, helperScale, targetScale, isServerValidation = true)
        if (helper.distanceToSqr(handle.entity) > maxRange * maxRange) return

        val startEvent = ReviveStartEvent(handle.entity, helper, handle.stage)
        NeoForge.EVENT_BUS.post(startEvent)
        if (startEvent.isCanceled) return

        val existing = manager.getSessionForTarget(handle.targetUuid)

        // Safe spatial validation (Phase 4.5 + Phase 5.9 scale-aware slot spacing):
        // - Never drags the downed player across blocks (only <= 0.25 block micro-shift if clipping a wall onto firm floor)
        // - Mandatory firm-floor check (rejects 2+ block drops / holes) & drop-free approach path
        // - Falls back cleanly to IN_PLACE_SAFE on 1x1 pillars, narrow bridges, and cliff edges
        val level = handle.serverLevel
        val cursor = BlockPos.MutableBlockPos()
        val isSolidBlock: (Int, Int, Int) -> Boolean = { bx, by, bz ->
            cursor.set(bx, by, bz)
            val blockState = level.getBlockState(cursor)
            !blockState.isAir && !blockState.getCollisionShape(level, cursor).isEmpty
        }

        val occupiedSides = existing?.helperSides?.values?.toSet() ?: emptySet()
        val projectedHelpers = (existing?.effectiveHelperCount ?: 0) + 1
        val projectedAnim = ReviveAnimationType.resolveWithScale(
            handle.stage, handle.posture, projectedHelpers, helperScale, targetScale
        )
        val helperIndex = existing?.helperIds?.size ?: 0

        val placement = SafeRevivePlacement.resolve(
            targetX = handle.entity.x,
            targetY = handle.entity.y,
            targetZ = handle.entity.z,
            targetYaw = handle.bodyYaw,
            helperX = helper.x,
            helperY = helper.y,
            helperZ = helper.z,
            animationType = projectedAnim,
            helperIndex = helperIndex,
            occupiedSides = occupiedSides,
            isSolidBlock = isSolidBlock,
            isHelperCollidingAt = { sx, _, sz -> DownedPhysicsHelper.isSlotBlockedForHelper(helper, sx, sz) },
            helperScale = helperScale,
            downedScale = targetScale
        )

        val crampedArea = existing?.crampedArea ?: placement.isCramped

        // Apply tiny safe wall-separation micro-shift (<= 0.25 blocks) only on brand-new session if needed
        if (existing == null && (placement.targetMicroShiftX != 0.0 || placement.targetMicroShiftZ != 0.0)) {
            handle.entity.move(MoverType.SELF, Vec3(placement.targetMicroShiftX, 0.0, placement.targetMicroShiftZ))
        }

        val inPlaceSafe = placement.mode == RevivePlacementMode.IN_PLACE_SAFE
        val initialPhase = if (inPlaceSafe) {
            HelperPhase.LIFTING
        } else {
            val dx = placement.helperSlotX - helper.x
            val dz = placement.helperSlotZ - helper.z
            if (sqrt(dx * dx + dz * dz) > APPROACH_ARRIVAL_DISTANCE) HelperPhase.APPROACHING else HelperPhase.LIFTING
        }
        val fixedHelperPos = if (inPlaceSafe) (helper.x to helper.z) else null

        // Preserve HALF_KNEELING checkpoint progress AND any co-op carry assist progress (zero 0% flicker!)
        val carryPreservedProgress = if (existing == null) ServerCarryService.consumePendingReviveProgress(handle.targetUuid) else 0.0
        val startProgress = maxOf(
            if (handle is ReviveTargetHandle.OnlinePlayer && handle.player.getReviveState().isHalfKneeling) {
                handle.player.getReviveState().checkpointProgress.coerceAtLeast(config.halfKneelingCheckpointProgress)
            } else {
                0.0
            },
            carryPreservedProgress
        )

        val targetMainHand = classifyMainHand(handle.entity.mainHandItem)
        val baseRevivedMult = if (handle is ReviveTargetHandle.OnlinePlayer) handle.player.getRevivedSpeedMultiplier() else 1.0
        val stabilizeDiscount = if (existing == null) ServerCarryService.consumePendingStabilizeDiscount(handle.targetUuid) else 0.0
        val stabilizeSpeedBoost = if (stabilizeDiscount > 0.0) (1.0 / (1.0 - stabilizeDiscount).coerceAtLeast(0.25)) else 1.0
        val targetRevivedMult = (baseRevivedMult * stabilizeSpeedBoost).coerceIn(0.1, 5.0)
        val session = manager.joinOrStartSession(
            targetId = handle.targetUuid,
            helperId = helper.uuid,
            targetStage = handle.stage,
            targetPosture = handle.posture,
            anchorX = handle.entity.x,
            anchorY = handle.entity.y,
            anchorZ = handle.entity.z,
            anchorYaw = handle.bodyYaw,
            config = config,
            initialProgress = startProgress,
            chosenSide = placement.chosenSide,
            helperMainHandKind = classifyMainHand(helper.mainHandItem),
            helperSpeedMultiplier = helper.getReviveSpeedMultiplier(),
            targetMainHandKind = targetMainHand,
            targetRevivedSpeedMultiplier = targetRevivedMult,
            initialPhase = initialPhase,
            crampedArea = crampedArea,
            inPlaceSafe = inPlaceSafe,
            fixedHelperPos = fixedHelperPos,
            helperScale = helperScale,
            targetScale = targetScale
        ) ?: return

        if (handle is ReviveTargetHandle.OnlinePlayer) {
            val targetState = handle.player.getReviveState()
            if (targetState.isDroppingBack) {
                val cleaned = targetState.copy(dropBack = DropBackState.NONE)
                handle.player.setReviveState(cleaned)
                ReviveNetwork.syncToTrackingAndSelf(handle.player, cleaned)
            }
        }

        broadcastSessionState(server, handle, session)
    }

    /**
     * Phase 7.8: Allows an RP NPC helper (e.g. `GuardianRescuerEntity`) to join or start a REAL
     * [ReviveSession] on [target] so the target gets full revive HUD progress, timer pause, and
     * synchronized articulated lifting animations!
     */
    fun startNpcHelperRevive(npc: LivingEntity, target: ServerPlayer): ReviveSession? {
        val server = target.server
        val config = ReviveServerConfig.toConfigData()
        val state = target.getReviveState()
        if (!config.enabled || !target.isAlive || !state.isDowned) return null
        if (ServerCarryService.isEntityCarried(target.uuid)) return null

        npcHelpers[npc.uuid] = npc
        val existing = manager.getSessionForTarget(target.uuid)
        val helperScale = DownedPhysicsHelper.entityScaleOf(npc)
        val targetScale = DownedPhysicsHelper.entityScaleOf(target)
        val level = target.serverLevel()
        val cursor = BlockPos.MutableBlockPos()
        val isSolidBlock: (Int, Int, Int) -> Boolean = { bx, by, bz ->
            cursor.set(bx, by, bz)
            val blockState = level.getBlockState(cursor)
            !blockState.isAir && !blockState.getCollisionShape(level, cursor).isEmpty
        }

        val occupiedSides = existing?.helperSides?.values?.toSet() ?: emptySet()
        val projectedHelpers = (existing?.effectiveHelperCount ?: 0) + 1
        val projectedAnim = ReviveAnimationType.resolveWithScale(
            state.stage, state.posture, projectedHelpers, helperScale, targetScale
        )
        val helperIndex = existing?.helperIds?.size ?: 0
        val placement = SafeRevivePlacement.resolve(
            targetX = target.x,
            targetY = target.y,
            targetZ = target.z,
            targetYaw = state.bodyYaw,
            helperX = npc.x,
            helperY = npc.y,
            helperZ = npc.z,
            animationType = projectedAnim,
            helperIndex = helperIndex,
            occupiedSides = occupiedSides,
            isSolidBlock = isSolidBlock,
            isHelperCollidingAt = { sx, _, sz ->
                val box = net.minecraft.world.entity.EntityDimensions.scalable(0.6f, 1.8f)
                    .scale(helperScale.toFloat())
                    .makeBoundingBox(sx, target.y + 0.05, sz)
                !level.noCollision(npc, box)
            },
            helperScale = helperScale,
            downedScale = targetScale
        )
        val inPlaceSafe = placement.mode == RevivePlacementMode.IN_PLACE_SAFE
        if (!inPlaceSafe) {
            npc.setPos(placement.helperSlotX, target.y, placement.helperSlotZ)
            npc.setDeltaMovement(0.0, 0.0, 0.0)
            val facing = placement.helperSlotYaw.toFloat()
            npc.yRot = facing
            npc.yRotO = facing
            npc.yBodyRot = facing
            npc.yBodyRotO = facing
            npc.yHeadRot = facing
            npc.yHeadRotO = facing
        }
        val startProgress = if (state.isHalfKneeling) {
            state.checkpointProgress.coerceAtLeast(config.halfKneelingCheckpointProgress)
        } else {
            existing?.progress ?: 0.0
        }
        val handle = ReviveTargetHandle.OnlinePlayer(target)
        val session = manager.joinOrStartSession(
            targetId = target.uuid,
            helperId = npc.uuid,
            targetStage = state.stage,
            targetPosture = state.posture,
            anchorX = target.x,
            anchorY = target.y,
            anchorZ = target.z,
            anchorYaw = state.bodyYaw,
            config = config,
            initialProgress = startProgress,
            chosenSide = placement.chosenSide,
            helperMainHandKind = MainHandItemKind.EMPTY,
            helperSpeedMultiplier = 1.0,
            targetMainHandKind = classifyMainHand(target.mainHandItem),
            targetRevivedSpeedMultiplier = target.getRevivedSpeedMultiplier(),
            initialPhase = HelperPhase.LIFTING,
            crampedArea = existing?.crampedArea ?: placement.isCramped,
            inPlaceSafe = inPlaceSafe,
            fixedHelperPos = if (inPlaceSafe) (npc.x to npc.z) else null,
            helperScale = helperScale,
            targetScale = targetScale
        ) ?: return null

        if (state.isDroppingBack) {
            val cleaned = state.copy(dropBack = DropBackState.NONE)
            target.setReviveState(cleaned)
            ReviveNetwork.syncToTrackingAndSelf(target, cleaned)
        }
        broadcastSessionState(server, handle, session)
        return session
    }

    fun cancelNpcHelperRevive(npc: LivingEntity) {
        npcHelpers.remove(npc.uuid)
        val srv = npc.level().server ?: return
        val session = manager.getSessionForHelper(npc.uuid) ?: return
        val config = ReviveServerConfig.toConfigData()
        val formerHelpers = session.helperIds.toList()
        val handle = resolveHandle(srv, session.targetId)
        if (handle != null) {
            val prevProgress = session.progress
            val updated = manager.leaveSession(handle.targetUuid, npc.uuid, handle.stage, handle.posture, config)
            if (updated == null || updated.effectiveHelperCount <= 0) {
                manager.cancelSession(handle.targetUuid)
                if (handle is ReviveTargetHandle.OnlinePlayer) {
                    handleAllHelpersLeft(handle.player, handle.player.getReviveState(), updated?.progress ?: prevProgress, config)
                }
                broadcastSessionEnded(srv, handle, formerHelpers, completedSuccess = false)
            } else {
                broadcastSessionState(srv, handle, updated)
            }
        } else {
            manager.removeHelper(npc.uuid)
        }
    }

    fun handleCancelRevive(helper: ServerPlayer) {
        val server = helper.server
        val config = ReviveServerConfig.toConfigData()
        val session = manager.getSessionForHelper(helper.uuid) ?: return
        val formerHelpers = session.helperIds.toList()
        val handle = resolveHandle(server, session.targetId)
        if (handle != null) {
            val prevProgress = session.progress
            val updated = manager.leaveSession(handle.targetUuid, helper.uuid, handle.stage, handle.posture, config)
            if (updated == null || updated.effectiveHelperCount <= 0) {
                manager.cancelSession(handle.targetUuid)
                if (handle is ReviveTargetHandle.OnlinePlayer) {
                    handleAllHelpersLeft(handle.player, handle.player.getReviveState(), updated?.progress ?: prevProgress, config)
                }
                broadcastSessionEnded(server, handle, formerHelpers, completedSuccess = false)
            } else {
                // Explicitly notify the helper who just left so their client releases immediately
                ReviveNetwork.syncSessionToPlayer(helper, toPayload(server, handle, updated))
                broadcastSessionState(server, handle, updated)
            }
        } else {
            manager.removeHelper(helper.uuid)
            ReviveNetwork.syncSessionToPlayer(helper, SyncReviveSessionPayload.removed(session.targetId, -1))
        }
    }

    fun cancelSessionByTargetUuid(server: MinecraftServer, targetUuid: UUID) {
        val cancelled = manager.cancelSession(targetUuid) ?: return
        val handle = resolveHandle(server, targetUuid)
        if (handle != null) {
            broadcastSessionEnded(server, handle, cancelled.helperIds, completedSuccess = false)
        } else {
            val removedPayload = SyncReviveSessionPayload.removed(targetUuid, -1)
            for (helperId in cancelled.helperIds) {
                val helper = server.playerList.getPlayer(helperId) ?: continue
                ReviveNetwork.syncSessionToPlayer(helper, removedPayload)
            }
        }
    }

    fun startSimulatedRevive(target: ServerPlayer, simulatedHelpers: Int): ReviveSession? {
        val config = ReviveServerConfig.toConfigData()
        val state = target.getReviveState()
        if (!state.isDowned) return null

        val initialProgress = if (state.isHalfKneeling) state.checkpointProgress else 0.0
        val session = manager.startSimulatedSession(
            targetId = target.uuid,
            simulatedHelpers = simulatedHelpers,
            targetStage = state.stage,
            targetPosture = state.posture,
            anchorX = target.x,
            anchorY = target.y,
            anchorZ = target.z,
            anchorYaw = state.bodyYaw,
            config = config,
            initialProgress = initialProgress
        ) ?: return null

        broadcastSessionState(target.server, ReviveTargetHandle.OnlinePlayer(target), session)
        return session
    }

    /** External mod API hook: advance revive progress in ANY stage (`LIGHT`, `MEDIUM`, `SEVERE`). */
    fun advanceProgressViaApi(target: ServerPlayer, deltaProgress: Double): Boolean {
        val state = target.getReviveState()
        if (!state.isDowned || deltaProgress <= 0.0) return false
        val config = ReviveServerConfig.toConfigData()

        val result = manager.advanceProgressProgrammatically(
            targetId = target.uuid,
            deltaProgress = deltaProgress,
            targetStage = state.stage,
            targetPosture = state.posture,
            anchorX = target.x,
            anchorY = target.y,
            anchorZ = target.z,
            anchorYaw = state.bodyYaw,
            existingCheckpointProgress = state.checkpointProgress
        )

        val handle = ReviveTargetHandle.OnlinePlayer(target)
        when (result.status) {
            ReviveTickStatus.COMPLETED -> {
                val helpers = result.session?.helperIds ?: emptyList()
                completeRevive(target, state, config, customHealth = null)
                broadcastSessionEnded(target.server, handle, helpers, completedSuccess = true)
            }

            ReviveTickStatus.IN_PROGRESS -> {
                val prog = result.session?.progress ?: 0.0
                if (state.stage == DownedStage.LIGHT && prog >= config.halfKneelingCheckpointProgress) {
                    val updated = DownedStateMachine.markHalfKneelingCheckpointReached(state, prog, config)
                    if (updated != state) {
                        target.setReviveState(updated)
                        ReviveNetwork.syncToTrackingAndSelf(target, updated)
                    }
                }
                broadcastSessionState(target.server, handle, result.session)
            }

            else -> return false
        }
        return true
    }

    /** External mod API hook: immediately revive a player from any stage. */
    fun revivePlayerViaApi(target: ServerPlayer, restoredHealth: Float?): Boolean {
        val state = target.getReviveState()
        if (!state.isDowned) return false
        val cancelled = manager.cancelSession(target.uuid)
        completeRevive(target, state, ReviveServerConfig.toConfigData(), customHealth = restoredHealth)
        broadcastSessionEnded(target.server, ReviveTargetHandle.OnlinePlayer(target), cancelled?.helperIds ?: emptyList(), completedSuccess = true)
        return true
    }

    fun onHelperDamaged(helper: ServerPlayer) {
        val config = ReviveServerConfig.toConfigData()
        if (!config.cancelReviveOnHelperDamage) return
        handleCancelRevive(helper)
    }

    fun onPlayerRemovedOrReset(player: ServerPlayer) {
        handleCancelRevive(player)
        val cancelled = manager.cancelSession(player.uuid)
        if (cancelled != null) {
            broadcastSessionEnded(player.server, ReviveTargetHandle.OnlinePlayer(player), cancelled.helperIds, completedSuccess = false)
        }
    }

    fun onServerTick(server: MinecraftServer) {
        serverTickCounter++
        val sessions = manager.allSessions()
        if (sessions.isEmpty()) return

        val config = ReviveServerConfig.toConfigData()
        val maxRangeSq = (config.reviveRangeBlocks + 1.15) * (config.reviveRangeBlocks + 1.15)

        for (session in sessions) {
            val handle = resolveHandle(server, session.targetId)
            if (handle == null || !handle.entity.isAlive || !handle.stage.isDowned) {
                manager.cancelSession(session.targetId)
                if (handle != null) {
                    broadcastSessionEnded(server, handle, session.helperIds, completedSuccess = false)
                } else {
                    val removedPayload = SyncReviveSessionPayload.removed(session.targetId, -1)
                    for (helperId in session.helperIds) {
                        val helper = server.playerList.getPlayer(helperId) ?: continue
                        ReviveNetwork.syncSessionToPlayer(helper, removedPayload)
                    }
                }
                continue
            }

            // Lock live downed player horizontal movement on ground while helpers are lifting
            if (handle is ReviveTargetHandle.OnlinePlayer && session.effectiveHelperCount > 0 &&
                handle.player.onGround() && !DownedPhysicsHelper.isExternalPhysicsActive(handle.player)
            ) {
                handle.player.setDeltaMovement(0.0, handle.player.deltaMovement.y, 0.0)
            }

            // Refresh downed target main-hand item/tool & revived_speed_multiplier live
            manager.updateTargetAttributes(
                targetId = handle.targetUuid,
                targetMainHandKind = classifyMainHand(handle.entity.mainHandItem),
                revivedSpeedMultiplier = if (handle is ReviveTargetHandle.OnlinePlayer) handle.player.getRevivedSpeedMultiplier() else 1.0
            )

            var currentSession: ReviveSession? = session
            var phaseChanged = false
            val helpersSnapshot = session.helperIds.toList()
            for ((slotIdx, helperId) in helpersSnapshot.withIndex()) {
                val helperPlayer = server.playerList.getPlayer(helperId)
                val npcHelper = if (helperPlayer == null) npcHelpers[helperId] else null
                val helperEntity: LivingEntity? = helperPlayer ?: npcHelper
                val hScale = if (helperEntity != null) DownedPhysicsHelper.entityScaleOf(helperEntity) else 1.0
                val dynamicMaxRange = ScaleAwareMetrics.reviveRangeForScales(config.reviveRangeBlocks, hScale, handle.entityScale) + 1.5
                val valid = when {
                    helperPlayer != null -> helperPlayer.isAlive &&
                        !helperPlayer.isSpectator &&
                        !helperPlayer.getReviveState().isDowned &&
                        helperPlayer.serverLevel() == handle.serverLevel &&
                        helperPlayer.distanceToSqr(handle.entity) <= dynamicMaxRange * dynamicMaxRange
                    npcHelper != null -> npcHelper.isAlive &&
                        !npcHelper.isRemoved &&
                        npcHelper.level() == handle.serverLevel &&
                        npcHelper.distanceToSqr(handle.entity) <= (dynamicMaxRange + 1.5) * (dynamicMaxRange + 1.5)
                    else -> false
                }

                if (!valid) {
                    npcHelpers.remove(helperId)
                    currentSession = manager.leaveSession(handle.targetUuid, helperId, handle.stage, handle.posture, config)
                } else if (currentSession != null && helperEntity != null) {
                    if (helperPlayer != null) {
                        manager.updateHelperMainHandKind(
                            targetId = handle.targetUuid,
                            helperId = helperId,
                            kind = classifyMainHand(helperPlayer.mainHandItem),
                            speedMultiplier = helperPlayer.getReviveSpeedMultiplier()
                        )
                    }
                    val inPlaceSafe = currentSession.isHelperInPlaceSafe(helperId)
                    val liveFacingYaw = ReviveSlotCalculator.calculateFacingYawTowardTarget(
                        fromX = helperEntity.x,
                        fromZ = helperEntity.z,
                        targetX = handle.entity.x,
                        targetZ = handle.entity.z,
                        fallbackYaw = handle.bodyYaw
                    )
                    if (helperPlayer != null) {
                        if (inPlaceSafe) {
                            // Safe 1x1 pillar / ledge mode: NEVER move helper X/Z, only rotate yaw toward target!
                            DownedPhysicsHelper.lockHelperInPlaceFacing(helperPlayer, liveFacingYaw)
                        } else {
                            val slot = ReviveSlotCalculator.calculateSlot(
                                anchorX = handle.entity.x,
                                anchorZ = handle.entity.z,
                                anchorYaw = handle.bodyYaw,
                                animationType = currentSession.animationType,
                                helperIndex = slotIdx,
                                preferredSide = currentSession.sideForHelper(helperId),
                                helperScale = hScale,
                                downedScale = handle.entityScale
                            )
                            DownedPhysicsHelper.guideHelperTowardCoordinates(helperPlayer, slot.x, slot.z, liveFacingYaw)

                            if (currentSession.phaseForHelper(helperId) == HelperPhase.APPROACHING) {
                                val dx = slot.x - helperPlayer.x
                                val dz = slot.z - helperPlayer.z
                                val arrived = sqrt(dx * dx + dz * dz) <= APPROACH_ARRIVAL_DISTANCE
                                val nextPhase = manager.tickHelperApproach(handle.targetUuid, helperId, arrived, MAX_APPROACH_TICKS)
                                if (nextPhase == HelperPhase.LIFTING) {
                                    phaseChanged = true
                                }
                            }
                        }
                    } else {
                        // Phase 7.9: Align & lock NPC helper flush onto the exact ReviveSlotCalculator slot
                        // so hands connect accurately with zero "telekinesis" gap!
                        if (!inPlaceSafe) {
                            val slot = ReviveSlotCalculator.calculateSlot(
                                anchorX = handle.entity.x,
                                anchorZ = handle.entity.z,
                                anchorYaw = handle.bodyYaw,
                                animationType = currentSession.animationType,
                                helperIndex = slotIdx,
                                preferredSide = currentSession.sideForHelper(helperId),
                                helperScale = hScale,
                                downedScale = handle.entityScale
                            )
                            val dx = slot.x - helperEntity.x
                            val dz = slot.z - helperEntity.z
                            val dist = sqrt(dx * dx + dz * dz)
                            if (dist > 0.03 && dist < 3.0) {
                                val step = (dist * 0.45).coerceAtMost(0.28)
                                helperEntity.move(MoverType.SELF, Vec3((dx / dist) * step, 0.0, (dz / dist) * step))
                            } else if (dist <= 0.03) {
                                helperEntity.setPos(slot.x, helperEntity.y, slot.z)
                            }
                            if (helperEntity.onGround()) {
                                helperEntity.setDeltaMovement(0.0, helperEntity.deltaMovement.y, 0.0)
                            }
                        } else if (helperEntity.onGround()) {
                            helperEntity.setDeltaMovement(0.0, helperEntity.deltaMovement.y, 0.0)
                        }
                        val facing = liveFacingYaw.toFloat()
                        helperEntity.yRot = facing
                        helperEntity.yRotO = facing
                        helperEntity.yBodyRot = facing
                        helperEntity.yBodyRotO = facing
                        helperEntity.yHeadRot = facing
                        helperEntity.yHeadRotO = facing
                    }
                }
            }

            if (currentSession == null) {
                if (handle is ReviveTargetHandle.OnlinePlayer) {
                    handleAllHelpersLeft(handle.player, handle.player.getReviveState(), session.progress, config)
                }
                broadcastSessionEnded(server, handle, helpersSnapshot, completedSuccess = false)
                continue
            }

            val liveHelpers = currentSession.helperIds.mapNotNull { server.playerList.getPlayer(it) }
            val extraSpeedMult = if (currentSession.effectiveHelperCount > 0) {
                val tickEvent = ReviveTickEvent(
                    target = handle.entity,
                    helpers = liveHelpers,
                    targetStage = handle.stage,
                    progress = currentSession.progress,
                    speedMultiplier = 1.0
                )
                NeoForge.EVENT_BUS.post(tickEvent)
                tickEvent.speedMultiplier
            } else {
                1.0
            }

            val tickResult = manager.tickSession(
                targetId = handle.targetUuid,
                targetStage = handle.stage,
                targetPosture = handle.posture,
                config = config,
                extraSpeedMultiplier = extraSpeedMult
            )
            when (tickResult.status) {
                ReviveTickStatus.COMPLETED -> {
                    val finishedHelpers = tickResult.session?.helperIds ?: helpersSnapshot
                    val finishedHelperPlayers = finishedHelpers.mapNotNull { server.playerList.getPlayer(it) }
                    // CRITICAL: Broadcast session end & release all helpers BEFORE discarding OfflineDownedEntity
                    // so every helper client receives the removal packet + 100% success banner and never freezes!
                    when (handle) {
                        is ReviveTargetHandle.OnlinePlayer -> {
                            completeRevive(handle.player, handle.player.getReviveState(), config, customHealth = null, helpers = finishedHelperPlayers)
                            broadcastSessionEnded(server, handle, finishedHelpers, completedSuccess = true)
                        }
                        is ReviveTargetHandle.OfflineBody -> {
                            val stageBefore = handle.stage
                            val restoredHp = config.reviveHealthFor(stageBefore)
                            broadcastSessionEnded(server, handle, finishedHelpers, completedSuccess = true)
                            OfflineDownedService.completeOfflineRevive(server, handle.targetUuid)
                            NeoForge.EVENT_BUS.post(ReviveCompleteEvent(handle.entity, finishedHelperPlayers, stageBefore, restoredHp))
                        }
                    }
                }

                ReviveTickStatus.CHECKPOINT_HELD -> {
                    if (handle is ReviveTargetHandle.OnlinePlayer) {
                        handleAllHelpersLeft(handle.player, handle.player.getReviveState(), tickResult.session?.progress ?: 0.5, config)
                    }
                    broadcastSessionEnded(server, handle, helpersSnapshot, completedSuccess = false)
                }

                ReviveTickStatus.CANCELLED -> {
                    if (handle is ReviveTargetHandle.OnlinePlayer) {
                        handleAllHelpersLeft(handle.player, handle.player.getReviveState(), tickResult.droppedFromProgress, config)
                    }
                    broadcastSessionEnded(server, handle, helpersSnapshot, completedSuccess = false)
                }

                ReviveTickStatus.IN_PROGRESS -> {
                    val prog = tickResult.session?.progress ?: 0.0
                    if (handle is ReviveTargetHandle.OnlinePlayer) {
                        val targetState = handle.player.getReviveState()
                        if (targetState.stage == DownedStage.LIGHT && !targetState.checkpointReached &&
                            prog >= config.halfKneelingCheckpointProgress
                        ) {
                            val updated = DownedStateMachine.markHalfKneelingCheckpointReached(targetState, prog, config)
                            handle.player.setReviveState(updated)
                            ReviveNetwork.syncToTrackingAndSelf(handle.player, updated)
                            handle.serverLevel.playSound(
                                null, handle.player.x, handle.player.y, handle.player.z,
                                ReviveSounds.CHECKPOINT_HALF.get(), SoundSource.PLAYERS, 0.55f, 1.15f
                            )
                        }
                    }
                    if (phaseChanged || serverTickCounter % 2L == 0L) {
                        broadcastSessionState(server, handle, tickResult.session)
                    }
                }

                ReviveTickStatus.DECAYING -> {
                    if (serverTickCounter % 2L == 0L) {
                        broadcastSessionState(server, handle, tickResult.session)
                    }
                }
            }
        }
    }

    fun syncActiveSessionsToPlayer(recipient: ServerPlayer) {
        val server = recipient.server
        for (session in manager.allSessions()) {
            val handle = resolveHandle(server, session.targetId) ?: continue
            if (handle.serverLevel != recipient.serverLevel()) continue
            val payload = toPayload(server, handle, session)
            ReviveNetwork.syncSessionToPlayer(recipient, payload)
        }
    }

    fun clear() {
        manager.clear()
        npcHelpers.clear()
        serverTickCounter = 0L
    }

    private fun resolveHandle(server: MinecraftServer, targetUuid: UUID): ReviveTargetHandle? {
        val online = server.playerList.getPlayer(targetUuid)
        if (online != null) return ReviveTargetHandle.OnlinePlayer(online)
        val offline = OfflineDownedService.findLoadedEntity(server, targetUuid)
        if (offline != null) return ReviveTargetHandle.OfflineBody(offline, targetUuid)
        return null
    }

    private fun applyTargetAlignedYaw(handle: ReviveTargetHandle, alignedYaw: Double) {
        when (handle) {
            is ReviveTargetHandle.OnlinePlayer -> {
                val updated = handle.player.getReviveState().copy(bodyYaw = alignedYaw)
                handle.player.setReviveState(updated)
                DownedPhysicsHelper.syncPoseAndDimensions(handle.player, true)
                ReviveNetwork.syncToTrackingAndSelf(handle.player, updated)
            }
            is ReviveTargetHandle.OfflineBody -> {
                handle.body.bodyYaw = alignedYaw
            }
        }
    }

    private fun handleAllHelpersLeft(
        target: ServerPlayer,
        targetState: org.ian.revivemod.common.model.PlayerReviveState,
        lastProgress: Double,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        if (!targetState.isDowned) return
        val gameTime = target.serverLevel().gameTime
        val checkpoint = config.halfKneelingCheckpointProgress.coerceIn(0.1, 0.95)

        if (targetState.stage == DownedStage.LIGHT && lastProgress >= checkpoint) {
            val res = DownedStateMachine.enterHalfKneelingCheckpoint(targetState, lastProgress, config)
            target.setReviveState(res.state)
            DownedPhysicsHelper.syncPoseAndDimensions(target, true)
            ReviveNetwork.syncToTrackingAndSelf(target, res.state)
        } else if (lastProgress > 0.05) {
            val dropped = DownedStateMachine.triggerDropBack(targetState, lastProgress, gameTime, config)
            target.setReviveState(dropped)
            ReviveNetwork.syncToTrackingAndSelf(target, dropped)
        }
    }

    private fun completeRevive(
        target: ServerPlayer,
        previousState: org.ian.revivemod.common.model.PlayerReviveState,
        config: org.ian.revivemod.common.config.ReviveConfigData,
        customHealth: Float?,
        helpers: List<ServerPlayer> = emptyList()
    ) {
        val previousStage = previousState.stage
        val standingYaw = ArticulatedPoseSynthesizer.resolveStandingFacingYaw(previousState.posture, previousState.bodyYaw)
        val gameTime = target.serverLevel().gameTime
        val result = DownedStateMachine.revive(
            state = previousState,
            currentTick = gameTime,
            config = config,
            luck = target.getPlayerLuckValue(),
            traumaDurationMultiplier = target.getTraumaDurationMultiplier(),
            traumaApplyRoll = target.random.nextDouble(),
            traumaAggravateRoll = target.random.nextDouble(),
            traumaResistance = target.getTraumaResistance(),
            traumaHook = { candidate -> ReviveEventHandler.fireTraumaAppliedPreEvent(target, candidate) }
        )

        target.setReviveState(result.state)
        val restoredHealth = (customHealth ?: config.reviveHealthFor(previousStage)).coerceIn(1.0f, target.maxHealth)
        target.health = restoredHealth
        TraumaAttributeHandler.syncPlayerActiveTraumas(target, result.state.resolvedActiveTraumas(), config)
        DownedPhysicsHelper.restoreStandingImmediately(target, standingYaw)

        ReviveNetwork.syncToTrackingAndSelf(target, result.state)
        target.serverLevel().playSound(
            null, target.x, target.y, target.z,
            ReviveSounds.REVIVE_COMPLETE.get(), SoundSource.PLAYERS, 0.7f, 1.05f
        )
        NeoForge.EVENT_BUS.post(ReviveCompleteEvent(target, helpers, previousStage, restoredHealth))

        ReviveMod.LOGGER.debug(
            "Revive completed for {} (from stage={}, restoredHealth={}, traumaActive={}, traumaCause={})",
            target.gameProfile.name,
            previousStage,
            restoredHealth,
            result.state.trauma.active,
            result.state.trauma.dominantCause
        )
    }

    /**
     * Broadcasts session termination to all tracking clients AND directly to every participating helper
     * (plus online target) so clients never remain stuck in a helper pose even if an `OfflineDownedEntity`
     * is discarded right afterward.
     */
    private fun broadcastSessionEnded(
        server: MinecraftServer,
        handle: ReviveTargetHandle,
        helperIds: List<UUID>,
        completedSuccess: Boolean
    ) {
        val payload = SyncReviveSessionPayload.removed(handle.targetUuid, handle.entity.id, completedSuccess)
        ReviveNetwork.syncSessionToTrackingEntity(handle.entity, payload)
        for (helperId in helperIds) {
            val helper = server.playerList.getPlayer(helperId) ?: continue
            ReviveNetwork.syncSessionToPlayer(helper, payload)
        }
        if (handle is ReviveTargetHandle.OnlinePlayer) {
            ReviveNetwork.syncSessionToPlayer(handle.player, payload)
        }
    }

    private fun broadcastSessionState(
        server: MinecraftServer,
        handle: ReviveTargetHandle,
        session: ReviveSession?
    ) {
        val payload = if (session == null) {
            SyncReviveSessionPayload.removed(handle.targetUuid, handle.entity.id)
        } else {
            toPayload(server, handle, session)
        }
        ReviveNetwork.syncSessionToTrackingEntity(handle.entity, payload)
    }

    private fun toPayload(
        server: MinecraftServer,
        handle: ReviveTargetHandle,
        session: ReviveSession
    ): SyncReviveSessionPayload {
        val targetYaw = handle.bodyYaw
        val syncedSlots = session.helperIds.mapIndexedNotNull { idx, helperId ->
            val helper: LivingEntity = server.playerList.getPlayer(helperId)
                ?: npcHelpers[helperId]?.takeIf { it.isAlive && !it.isRemoved }
                ?: return@mapIndexedNotNull null
            val inPlace = session.isHelperInPlaceSafe(helperId)
            val fixedPos = session.fixedPositionForHelper(helperId)
            val slotX: Double
            val slotZ: Double
            val fallbackYaw: Double
            val hScale = DownedPhysicsHelper.entityScaleOf(helper)
            if (inPlace) {
                slotX = fixedPos?.first ?: helper.x
                slotZ = fixedPos?.second ?: helper.z
                fallbackYaw = targetYaw
            } else {
                val slot = ReviveSlotCalculator.calculateSlot(
                    anchorX = handle.entity.x,
                    anchorZ = handle.entity.z,
                    anchorYaw = targetYaw,
                    animationType = session.animationType,
                    helperIndex = idx,
                    preferredSide = session.sideForHelper(helperId),
                    helperScale = hScale,
                    downedScale = handle.entityScale
                )
                slotX = slot.x
                slotZ = slot.z
                fallbackYaw = slot.yawDegrees
            }
            val liveFacingYaw = ReviveSlotCalculator.calculateFacingYawTowardTarget(
                fromX = helper.x,
                fromZ = helper.z,
                targetX = handle.entity.x,
                targetZ = handle.entity.z,
                fallbackYaw = fallbackYaw
            )
            SyncedHelperSlot(
                uuid = helperId,
                entityId = helper.id,
                slotX = slotX,
                slotY = helper.y,
                slotZ = slotZ,
                slotYaw = liveFacingYaw,
                deltaY = helper.y - handle.entity.y,
                phase = session.phaseForHelper(helperId),
                inPlaceSafe = inPlace,
                helperScale = hScale.toFloat()
            )
        }
        val breakdown = ReviveManager.computePenaltyBreakdown(session, handle.stage, ReviveServerConfig.toConfigData())
        return SyncReviveSessionPayload(
            targetUuid = session.targetId,
            targetEntityId = handle.entity.id,
            removed = false,
            helperSlots = syncedSlots,
            animationType = session.animationType,
            progress = session.progress,
            anchorX = handle.entity.x,
            anchorY = handle.entity.y,
            anchorZ = handle.entity.z,
            anchorYaw = targetYaw,
            crampedArea = session.crampedArea,
            simulatedHelperCount = session.simulatedHelperCount,
            targetStage = handle.stage,
            handAddedSeconds = breakdown.handAddedSeconds,
            crampedAddedSeconds = breakdown.crampedAddedSeconds,
            scaleAddedSeconds = breakdown.scaleAddedSeconds,
            hasToolPenalty = breakdown.hasToolPenalty,
            hasNormalItemPenalty = breakdown.hasNormalItemPenalty,
            targetScale = handle.entityScale.toFloat()
        )
    }

    /** Classifies an ItemStack as EMPTY, NORMAL_ITEM (+5%), or TOOL_OR_WEAPON (+10%). */
    fun classifyMainHand(stack: ItemStack): MainHandItemKind {
        if (stack.isEmpty) return MainHandItemKind.EMPTY
        val item = stack.item
        return if (item is TieredItem || item is DiggerItem || item is SwordItem ||
            item is ProjectileWeaponItem || item is TridentItem || item is ShieldItem
        ) {
            MainHandItemKind.TOOL_OR_WEAPON
        } else {
            MainHandItemKind.NORMAL_ITEM
        }
    }
}
