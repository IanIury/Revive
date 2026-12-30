package org.ian.revivemod.neoforge.network

import net.minecraft.server.level.ServerPlayer
import net.minecraft.world.entity.Entity
import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.network.PacketDistributor
import net.neoforged.neoforge.network.event.RegisterPayloadHandlersEvent
import net.neoforged.neoforge.network.handling.IPayloadContext
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService

import net.minecraft.sounds.SoundEvents
import net.minecraft.sounds.SoundSource
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.state.SelfReviveQteState
import org.ian.revivemod.common.state.TransitionOutcome
import org.ian.revivemod.neoforge.attribute.getDownedHealthBonus
import org.ian.revivemod.neoforge.attribute.getPlayerLuckValue
import org.ian.revivemod.neoforge.attribute.getSelfReviveWindowBonus
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.chat.ReviveChatBroadcaster
import org.ian.revivemod.neoforge.event.MobAggroHandler
import org.ian.revivemod.neoforge.event.ReviveEventHandler
import org.ian.revivemod.neoforge.menu.CorpseContainerMenu
import org.ian.revivemod.neoforge.sound.ReviveSounds
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap

private data class ServerQteSession(
    val state: SelfReviveQteState,
    val stageStartNanos: Long,
    val seed: Long
)

/**
 * Network payload registration and server<->client synchronization helpers (Protocol v17).
 */
object ReviveNetwork {
    private const val PROTOCOL_VERSION = "23"
    private val serverQteSessions = ConcurrentHashMap<UUID, ServerQteSession>()

    fun clearServerQteSession(playerUuid: UUID) {
        serverQteSessions.remove(playerUuid)
    }

    fun clearAllServerQteSessions() {
        serverQteSessions.clear()
    }

    fun registerPayloads(event: RegisterPayloadHandlersEvent) {
        val registrar = event.registrar(PROTOCOL_VERSION)
        registrar.playToClient(
            SyncPlayerReviveStatePayload.TYPE,
            SyncPlayerReviveStatePayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncState(p, ctx) }
        )
        registrar.playToClient(
            SyncDownedTimerPayload.TYPE,
            SyncDownedTimerPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncDownedTimer(p, ctx) }
        )
        registrar.playToClient(
            SyncReviveConfigPayload.TYPE,
            SyncReviveConfigPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncConfig(p, ctx) }
        )
        registrar.playToClient(
            SyncReviveSessionPayload.TYPE,
            SyncReviveSessionPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncSession(p, ctx) }
        )
        registrar.playToClient(
            SyncDebugPosePayload.TYPE,
            SyncDebugPosePayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncDebugPose(p, ctx) }
        )
        registrar.playToClient(
            SyncSelfReviveQtePayload.TYPE,
            SyncSelfReviveQtePayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncSelfReviveQte(p, ctx) }
        )
        registrar.playToClient(
            SyncCarrySessionPayload.TYPE,
            SyncCarrySessionPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncCarrySession(p, ctx) }
        )
        registrar.playToClient(
            SyncCarryAnchorPayload.TYPE,
            SyncCarryAnchorPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncCarryAnchor(p, ctx) }
        )
        registrar.playToClient(
            CorpseDissolvePayload.TYPE,
            CorpseDissolvePayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleCorpseDissolve(p, ctx) }
        )
        registrar.playToClient(
            OpenConfigGuiPayload.TYPE,
            OpenConfigGuiPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleOpenConfigGui(p, ctx) }
        )
        registrar.playToClient(
            OpenStatusGuiPayload.TYPE,
            OpenStatusGuiPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleOpenStatusGui(p, ctx) }
        )
        registrar.playToClient(
            OpenAdminDownedControlPayload.TYPE,
            OpenAdminDownedControlPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleOpenAdminDowned(p, ctx) }
        )
        registrar.playToClient(
            OpenAdminCorpseControlPayload.TYPE,
            OpenAdminCorpseControlPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleOpenAdminCorpse(p, ctx) }
        )
        registrar.playToClient(
            SyncActiveFlarePayload.TYPE,
            SyncActiveFlarePayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncActiveFlare(p, ctx) }
        )
        registrar.playToClient(
            SyncCorpseForensicsPayload.TYPE,
            SyncCorpseForensicsPayload.STREAM_CODEC,
            { p, ctx -> ReviveClientBridge.INSTANCE.handleSyncCorpseForensics(p, ctx) }
        )
        registrar.playToServer(
            UpdateServerConfigPayload.TYPE,
            UpdateServerConfigPayload.STREAM_CODEC,
            ::handleUpdateServerConfigOnServer
        )
        registrar.playToServer(
            RequestRollPayload.TYPE,
            RequestRollPayload.STREAM_CODEC,
            ::handleRequestRollOnServer
        )
        registrar.playToServer(
            InflateLifeVestPayload.TYPE,
            InflateLifeVestPayload.STREAM_CODEC,
            ::handleInflateLifeVestOnServer
        )
        registrar.playToServer(
            AdminDownedActionPayload.TYPE,
            AdminDownedActionPayload.STREAM_CODEC,
            ServerAdminControlHandlers::handleAdminDownedAction
        )
        registrar.playToServer(
            AdminCorpseActionPayload.TYPE,
            AdminCorpseActionPayload.STREAM_CODEC,
            ServerAdminControlHandlers::handleAdminCorpseAction
        )
        registrar.playToServer(
            SyncLedgeClimbPayload.TYPE,
            SyncLedgeClimbPayload.STREAM_CODEC,
            ::handleSyncLedgeClimbOnServer
        )
        registrar.playToServer(
            SyncTightTurnPayload.TYPE,
            SyncTightTurnPayload.STREAM_CODEC,
            ::handleSyncTightTurnOnServer
        )
        registrar.playToServer(
            GiveUpHoldPayload.TYPE,
            GiveUpHoldPayload.STREAM_CODEC,
            ::handleGiveUpHoldOnServer
        )
        registrar.playToServer(
            SelfReviveQteResultPayload.TYPE,
            SelfReviveQteResultPayload.STREAM_CODEC,
            ::handleSelfReviveQteResultOnServer
        )
        registrar.playToServer(
            SelfReviveAttemptPayload.TYPE,
            SelfReviveAttemptPayload.STREAM_CODEC,
            ::handleSelfReviveAttemptOnServer
        )
        registrar.playToServer(
            ReviveInteractPayload.TYPE,
            ReviveInteractPayload.STREAM_CODEC,
            ::handleReviveInteractOnServer
        )
        registrar.playToServer(
            CancelRevivePayload.TYPE,
            CancelRevivePayload.STREAM_CODEC,
            ::handleCancelReviveOnServer
        )
        registrar.playToServer(
            UpdateProneYawPayload.TYPE,
            UpdateProneYawPayload.STREAM_CODEC,
            ::handleUpdateProneYawOnServer
        )
        registrar.playToServer(
            SelfStandupPayload.TYPE,
            SelfStandupPayload.STREAM_CODEC,
            ::handleSelfStandupOnServer
        )
        registrar.playToServer(
            DropToGroundPayload.TYPE,
            DropToGroundPayload.STREAM_CODEC,
            ::handleDropToGroundOnServer
        )
        registrar.playToServer(
            CarryActionPayload.TYPE,
            CarryActionPayload.STREAM_CODEC,
            ::handleCarryActionOnServer
        )
        registrar.playToServer(
            CarryStabilizePayload.TYPE,
            CarryStabilizePayload.STREAM_CODEC,
            ::handleCarryStabilizeOnServer
        )
        registrar.playToServer(
            CarryCoopAssistPayload.TYPE,
            CarryCoopAssistPayload.STREAM_CODEC,
            ::handleCarryCoopAssistOnServer
        )
        registrar.playToServer(
            CarryThrowPayload.TYPE,
            CarryThrowPayload.STREAM_CODEC,
            ::handleCarryThrowOnServer
        )
        registrar.playToServer(
            CorpseTransferAllPayload.TYPE,
            CorpseTransferAllPayload.STREAM_CODEC,
            ::handleCorpseTransferAllOnServer
        )
        registrar.playToServer(
            CorpseViewModePayload.TYPE,
            CorpseViewModePayload.STREAM_CODEC,
            ::handleCorpseViewModeOnServer
        )
        ReviveMod.LOGGER.info("Registered ReviveMod network payloads (protocol v$PROTOCOL_VERSION).")
    }

    fun syncToTrackingAndSelf(player: ServerPlayer, state: PlayerReviveState) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(player, SyncPlayerReviveStatePayload(player.id, state))
    }

    /** Lightweight 20-byte delta packet for periodic downed timer ticks (saves ~75% bandwidth). */
    fun syncTimerDeltaToTrackingAndSelf(player: ServerPlayer, state: PlayerReviveState) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(
            player,
            SyncDownedTimerPayload(
                entityId = player.id,
                remainingStageTicks = state.remainingStageTicks,
                maxStageTicks = state.maxStageTicks,
                activeTimerReduction = state.activeTimerReduction
            )
        )
    }

    fun syncCorpseForensicsToPlayer(recipient: ServerPlayer, payload: SyncCorpseForensicsPayload) {
        PacketDistributor.sendToPlayer(recipient, payload)
    }

    fun syncToPlayer(recipient: ServerPlayer, subject: ServerPlayer, state: PlayerReviveState) {
        PacketDistributor.sendToPlayer(recipient, SyncPlayerReviveStatePayload(subject.id, state))
    }

    fun syncConfigToPlayer(recipient: ServerPlayer, config: ReviveConfigData) {
        PacketDistributor.sendToPlayer(recipient, SyncReviveConfigPayload(config))
    }

    fun broadcastConfigToAll(config: ReviveConfigData) {
        PacketDistributor.sendToAllPlayers(SyncReviveConfigPayload(config))
    }

    fun syncSessionToTrackingAndSelf(target: ServerPlayer, payload: SyncReviveSessionPayload) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(target, payload)
    }

    fun syncSessionToTrackingEntity(target: Entity, payload: SyncReviveSessionPayload) {
        if (target is ServerPlayer) {
            PacketDistributor.sendToPlayersTrackingEntityAndSelf(target, payload)
        } else {
            PacketDistributor.sendToPlayersTrackingEntity(target, payload)
        }
    }

    fun syncSessionToPlayer(recipient: ServerPlayer, payload: SyncReviveSessionPayload) {
        PacketDistributor.sendToPlayer(recipient, payload)
    }

    fun syncDebugPoseToTrackingAndSelf(target: ServerPlayer, payload: SyncDebugPosePayload) {
        PacketDistributor.sendToPlayersTrackingEntityAndSelf(target, payload)
    }

    private fun syncQteToPlayer(player: ServerPlayer, state: SelfReviveQteState, outcome: QteAttemptOutcome) {
        PacketDistributor.sendToPlayer(
            player,
            SyncSelfReviveQtePayload(
                active = state.active,
                completedStages = state.completedStages,
                totalStages = state.totalStages,
                cursorSpeedPerTick = state.cursorSpeedPerTick,
                targetZoneStart = state.targetZoneStart,
                targetZoneEnd = state.targetZoneEnd,
                stageAnchorPos = state.stageAnchorPos,
                stageAnchorDirection = state.stageAnchorDirection,
                feedbackOutcome = outcome
            )
        )
    }

    private fun handleRequestRollOnServer(payload: RequestRollPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) return@enqueueWork

            val config = ReviveServerConfig.toConfigData()
            val currentState = player.getReviveState()
            val gameTime = player.serverLevel().gameTime
            val exitSpot = if (currentState.posture == DownedPosture.CRAMPED) {
                DownedPhysicsHelper.findCrampedExitSpot(player, currentState.bodyYaw)
            } else {
                null
            }
            val result = DownedStateMachine.requestRoll(currentState, config, gameTime, hasSpaceToExitCramped = exitSpot != null)
            if (result.shouldSyncImmediately) {
                var finalState = result.state
                if (exitSpot != null && finalState.posture == DownedPosture.PRONE) {
                    // Move smoothly into the opened cardinal corridor and align bodyYaw so PRONE fits immediately!
                    player.setPos(exitSpot.x, player.y, exitSpot.z)
                    finalState = finalState.copy(
                        bodyYaw = exitSpot.alignedYaw,
                        canExitCramped = false,
                        canClimbFromCramped = false
                    )
                } else if (finalState.posture.isLyingFlat) {
                    val fit = DownedPhysicsHelper.resolveFitPostureAndPushOut(player, finalState.posture, finalState.bodyYaw)
                    if (fit != finalState.posture) finalState = finalState.copy(posture = fit)
                }
                player.setReviveState(finalState)
                DownedPhysicsHelper.syncPoseAndDimensions(player, finalState.isDowned)
                syncToTrackingAndSelf(player, finalState)
                if (result.outcome == TransitionOutcome.ROLL_STARTED || result.outcome == TransitionOutcome.POSTURE_CHANGED) {
                    player.serverLevel().playSound(
                        null, player.x, player.y, player.z,
                        ReviveSounds.TURN_OVER.get(), SoundSource.PLAYERS, 0.55f, 1.0f
                    )
                }
            }
        }
    }

    private fun handleReviveInteractOnServer(payload: ReviveInteractPayload, context: IPayloadContext) {
        context.enqueueWork {
            val helper = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerReviveService.handleReviveInteract(helper, payload.targetEntityId, payload.active)
        }
    }

    private fun handleCancelReviveOnServer(payload: CancelRevivePayload, context: IPayloadContext) {
        context.enqueueWork {
            val helper = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerReviveService.handleCancelRevive(helper)
        }
    }

    private fun handleSyncLedgeClimbOnServer(payload: SyncLedgeClimbPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) return@enqueueWork
            val config = ReviveServerConfig.toConfigData()
            val state = player.getReviveState()
            if (!LedgeClimbController.canStartClimb(state.stage, state.posture, config)) {
                if (state.isClimbing) {
                    val cleared = state.copy(climb = ClimbState.IDLE)
                    player.setReviveState(cleared)
                    syncToTrackingAndSelf(player, cleared)
                }
                return@enqueueWork
            }

            if (payload.completed) {
                val dx = payload.targetX - player.x
                val dy = payload.targetY - player.y
                val dz = payload.targetZ - player.z
                if (dx * dx + dz * dz <= 2.4 * 2.4 && dy >= -0.4 && dy <= 1.35) {
                    player.fallDistance = 0f
                    player.setPos(payload.targetX, payload.targetY, payload.targetZ)
                    player.setDeltaMovement(0.0, 0.0, 0.0)
                    player.setOnGround(true)
                    ReviveEventHandler.grantClimbGraceTicks(player.uuid, player.serverLevel().gameTime, 10L)
                }
                val landedPosture = if (payload.fromCramped || state.posture == DownedPosture.CRAMPED) {
                    DownedPhysicsHelper.resolveFitPostureAndPushOut(player, DownedPosture.PRONE, player.yRot.toDouble())
                } else {
                    state.posture
                }
                val landedYaw = if (payload.fromCramped || state.posture == DownedPosture.CRAMPED) {
                    Vec3d.normalizeYawDegrees(player.yRot.toDouble())
                } else {
                    state.bodyYaw
                }
                val cleared = state.copy(posture = landedPosture, bodyYaw = landedYaw, climb = ClimbState.IDLE)
                player.setReviveState(cleared)
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
                syncToTrackingAndSelf(player, cleared)
                return@enqueueWork
            }

            val nextClimb = if (payload.active) {
                ReviveEventHandler.grantClimbGraceTicks(player.uuid, player.serverLevel().gameTime, 12L)
                ClimbState(
                    active = true,
                    progress = payload.progress.coerceIn(0.0, 1.0),
                    startY = player.y,
                    targetY = payload.targetY,
                    dirX = 0.0,
                    dirZ = 0.0,
                    graceTicksRemaining = 0,
                    direction = payload.direction,
                    committed = payload.committed,
                    cancelDropping = payload.cancelDropping,
                    cancelDropProgress = payload.cancelDropProgress.coerceIn(0.0, 1.0),
                    cancelledFromProgress = payload.cancelledFromProgress.coerceIn(0.0, 1.0),
                    fromCramped = payload.fromCramped,
                    hitboxPhase = payload.hitboxPhase
                )
            } else {
                ClimbState.IDLE
            }
            val updated = state.copy(climb = nextClimb)
            player.setReviveState(updated)
            DownedPhysicsHelper.syncPoseAndDimensions(player, true)
            syncToTrackingAndSelf(player, updated)
        }
    }

    private fun handleSyncTightTurnOnServer(payload: SyncTightTurnPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) return@enqueueWork
            val state = player.getReviveState()
            if (!state.isDowned || state.stage == org.ian.revivemod.common.model.DownedStage.SEVERE || state.posture != DownedPosture.PRONE) {
                if (state.tightTurnActive) {
                    val cleared = state.copy(tightTurnActive = false)
                    player.setReviveState(cleared)
                    DownedPhysicsHelper.syncPoseAndDimensions(player, state.isDowned)
                    syncToTrackingAndSelf(player, cleared)
                }
                return@enqueueWork
            }
            // Only expand back to full box if it fits cleanly without shoving into walls!
            val wantTight = if (!payload.active) {
                val fullBox = DownedPhysicsHelper.makeDownedBoxAt(player.x, player.y, player.z, state.bodyYaw, DownedPosture.PRONE)
                !player.level().noCollision(player, fullBox)
            } else {
                true
            }
            if (state.tightTurnActive != wantTight) {
                val updated = state.copy(tightTurnActive = wantTight)
                player.setReviveState(updated)
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
                syncToTrackingAndSelf(player, updated)
            }
        }
    }

    private fun handleGiveUpHoldOnServer(payload: GiveUpHoldPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            ReviveEventHandler.setGiveUpHolding(player.uuid, payload.holding)
        }
    }

    private fun handleSelfReviveAttemptOnServer(payload: SelfReviveAttemptPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) {
                serverQteSessions.remove(player.uuid)
                return@enqueueWork
            }
            val config = ReviveServerConfig.toConfigData()
            val state = player.getReviveState()
            val solo = player.server.playerList.playerCount <= 1
            val beingRevived = ServerReviveService.isTargetActivelyBeingRevived(player.uuid)
            val beingCarried = ServerCarryService.isEntityCarried(player.uuid)

            if (beingRevived || beingCarried || state.isHalfKneeling || !SelfReviveQteController.isEligible(state, config, solo)) {
                if (serverQteSessions.remove(player.uuid) != null) {
                    syncQteToPlayer(player, SelfReviveQteState.IDLE, QteAttemptOutcome.NONE)
                }
                return@enqueueWork
            }

            val nowNanos = System.nanoTime()
            when (payload.action) {
                QteClientAction.START -> {
                    val seed = player.serverLevel().gameTime xor player.uuid.leastSignificantBits
                    val windowBonus = player.getSelfReviveWindowBonus()
                    val started = SelfReviveQteController.start(config, seed = seed, windowBonus = windowBonus)
                    serverQteSessions[player.uuid] = ServerQteSession(started, nowNanos, seed)
                    syncQteToPlayer(player, started, QteAttemptOutcome.NONE)
                }

                QteClientAction.CANCEL_FAIL -> {
                    val existing = serverQteSessions.remove(player.uuid) ?: return@enqueueWork
                    if (config.selfReviveCancelCountsAsFail && existing.state.active) {
                        applyServerQteFailure(player, state, config)
                        syncQteToPlayer(player, SelfReviveQteState.IDLE, QteAttemptOutcome.FAILED_ESCALATED)
                    } else {
                        syncQteToPlayer(player, SelfReviveQteState.IDLE, QteAttemptOutcome.NONE)
                    }
                }

                QteClientAction.PRESS -> {
                    val session = serverQteSessions[player.uuid] ?: return@enqueueWork
                    val elapsedSec = ((nowNanos - session.stageStartNanos) / 1_000_000_000.0).coerceAtLeast(0.0)
                    val eval = SelfReviveQteController.evaluateServerAttempt(
                        serverState = session.state,
                        serverElapsedSeconds = elapsedSec,
                        clientCursorPos = payload.clientCursorPos,
                        seed = session.seed + player.serverLevel().gameTime,
                        luck = player.getPlayerLuckValue(),
                        luckSaveRoll = player.random.nextDouble(),
                        windowBonus = player.getSelfReviveWindowBonus(),
                        config = config
                    )
                    when (eval.outcome) {
                        QteAttemptOutcome.HIT_STAGE, QteAttemptOutcome.LUCK_SAVED -> {
                            serverQteSessions[player.uuid] = session.copy(state = eval.state, stageStartNanos = nowNanos)
                            syncQteToPlayer(player, eval.state, eval.outcome)
                        }
                        QteAttemptOutcome.SUCCESS_REVIVED -> {
                            serverQteSessions.remove(player.uuid)
                            ServerReviveService.revivePlayerViaApi(player, restoredHealth = null)
                            syncQteToPlayer(player, SelfReviveQteState.IDLE, QteAttemptOutcome.SUCCESS_REVIVED)
                        }
                        QteAttemptOutcome.FAILED_ESCALATED -> {
                            serverQteSessions.remove(player.uuid)
                            applyServerQteFailure(player, state, config)
                            syncQteToPlayer(player, SelfReviveQteState.IDLE, QteAttemptOutcome.FAILED_ESCALATED)
                        }
                        QteAttemptOutcome.NONE -> {}
                    }
                }
            }
        }
    }

    private fun applyServerQteFailure(player: ServerPlayer, state: PlayerReviveState, config: ReviveConfigData) {
        val gameTime = player.serverLevel().gameTime
        val result = DownedStateMachine.applySelfReviveQteFailure(state, gameTime, config)
        if (result.outcome == TransitionOutcome.ESCALATED_STAGE) {
            player.health = config.entryHealthFor(result.state.stage, player.getDownedHealthBonus()).coerceIn(1.0f, player.maxHealth)
            player.setReviveState(result.state)
            DownedPhysicsHelper.syncPoseAndDimensions(player, true)
            MobAggroHandler.clearNearbyMobAggroIfIgnored(player)
            syncToTrackingAndSelf(player, result.state)
            player.serverLevel().playSound(
                null, player.x, player.y, player.z,
                ReviveSounds.STAGE_WORSEN_MEDIUM.get(), SoundSource.PLAYERS, 0.85f, 0.8f
            )
            ReviveChatBroadcaster.broadcastWorsened(
                victim = player,
                newStage = result.state.stage,
                attackerName = null,
                byTimeout = true,
                culpritPlayer = null,
                config = config
            )
        }
    }

    private fun handleSelfReviveQteResultOnServer(payload: SelfReviveQteResultPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) return@enqueueWork
            val config = ReviveServerConfig.toConfigData()
            val state = player.getReviveState()
            val solo = player.server.playerList.playerCount <= 1
            if (!SelfReviveQteController.isEligible(state, config, solo)) return@enqueueWork

            serverQteSessions.remove(player.uuid)
            if (payload.succeeded) {
                ServerReviveService.revivePlayerViaApi(player, restoredHealth = null)
            } else {
                applyServerQteFailure(player, state, config)
            }
        }
    }

    private fun handleUpdateProneYawOnServer(payload: UpdateProneYawPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.isAlive || player.isSpectator) return@enqueueWork
            val state = player.getReviveState()
            if (!DownedStateMachine.canRotateBodyYaw(state)) return@enqueueWork
            if (ServerReviveService.isTargetActivelyBeingRevived(player.uuid)) return@enqueueWork

            val normalizedYaw = Vec3d.normalizeYawDegrees(payload.bodyYaw)
            if (DownedPhysicsHelper.canRotateProneYawSafely(player, state.bodyYaw, normalizedYaw)) {
                val updated = state.copy(bodyYaw = normalizedYaw)
                player.setReviveState(updated)
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
                syncToTrackingAndSelf(player, updated)
            }
        }
    }

    private fun handleSelfStandupOnServer(payload: SelfStandupPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (ServerCarryService.isEntityCarried(player.uuid)) return@enqueueWork
            val state = player.getReviveState()
            if (!state.isHalfKneeling) return@enqueueWork
            if (state.selfStandingUp != payload.active) {
                val updated = state.copy(selfStandingUp = payload.active)
                player.setReviveState(updated)
                syncToTrackingAndSelf(player, updated)
            }
        }
    }

    private fun handleDropToGroundOnServer(payload: DropToGroundPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            val state = player.getReviveState()
            if (!state.isHalfKneeling) return@enqueueWork
            val config = ReviveServerConfig.toConfigData()
            val result = DownedStateMachine.dropToGroundFromHalfKneeling(state, player.serverLevel().gameTime, config)
            if (result.shouldSyncImmediately) {
                var finalState = result.state
                val fit = DownedPhysicsHelper.resolveFitPostureAndPushOut(player, finalState.posture, finalState.bodyYaw)
                if (fit != finalState.posture) finalState = finalState.copy(posture = fit)
                player.setReviveState(finalState)
                DownedPhysicsHelper.syncPoseAndDimensions(player, true)
                syncToTrackingAndSelf(player, finalState)
            }
        }
    }

    private fun handleCarryActionOnServer(payload: CarryActionPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerCarryService.handleClientAction(player, payload.action, payload.targetEntityId)
        }
    }

    private fun handleCarryStabilizeOnServer(payload: CarryStabilizePayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerCarryService.handleStabilizeToggle(player, payload.active)
        }
    }

    private fun handleCarryCoopAssistOnServer(payload: CarryCoopAssistPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerCarryService.handleCoopAssistToggle(player, payload.carriedEntityId, payload.active)
        }
    }

    private fun handleCarryThrowOnServer(payload: CarryThrowPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            ServerCarryService.handleThrowAction(player, payload.charge)
        }
    }

    private fun handleCorpseTransferAllOnServer(payload: CorpseTransferAllPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            val menu = player.containerMenu as? CorpseContainerMenu ?: return@enqueueWork
            if (menu.containerId != payload.containerId) return@enqueueWork
            menu.transferAllToPlayer(player)
        }
    }

    private fun handleCorpseViewModeOnServer(payload: CorpseViewModePayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            val menu = player.containerMenu as? CorpseContainerMenu ?: return@enqueueWork
            if (menu.containerId != payload.containerId) return@enqueueWork
            menu.applyViewMode(payload.curiosDrawerOpen, payload.showExtrasTab)
        }
    }

    private fun handleInflateLifeVestOnServer(payload: InflateLifeVestPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            val state = player.getReviveState()
            if (!state.isDowned || !player.isInWater) return@enqueueWork
            val hasVest = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasLifeVestEquipped(player)
            if (!org.ian.revivemod.common.state.DownedWaterController.canManuallyInflateLifeVest(
                    stage = state.stage,
                    inWater = true,
                    hasLifeVestEquipped = hasVest,
                    lifeVestInflated = state.lifeVestInflated
                )
            ) return@enqueueWork
            val updated = state.copy(lifeVestInflated = true)
            player.setReviveState(updated)
            syncToTrackingAndSelf(player, updated)
            player.serverLevel().playSound(
                null, player.x, player.y, player.z,
                SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, SoundSource.PLAYERS, 0.75f, 1.25f
            )
        }
    }

    fun openConfigGuiForPlayer(recipient: ServerPlayer) {
        val canEdit = recipient.hasPermissions(2)
        PacketDistributor.sendToPlayer(recipient, OpenConfigGuiPayload(canEdit, ReviveServerConfig.toConfigData()))
    }

    private fun handleUpdateServerConfigOnServer(payload: UpdateServerConfigPayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player() as? ServerPlayer ?: return@enqueueWork
            if (!player.hasPermissions(2)) {
                player.sendSystemMessage(
                    net.minecraft.network.chat.Component.translatable("config.revivemod.msg.no_permission")
                        .withStyle(net.minecraft.ChatFormatting.RED)
                )
                return@enqueueWork
            }
            ReviveServerConfig.applyFromConfigData(payload.config)
            val authoritative = ReviveServerConfig.toConfigData()
            broadcastConfigToAll(authoritative)
            ReviveMod.LOGGER.info("Server config updated live via GUI by {} and synced to all players.", player.gameProfile.name)
            player.sendSystemMessage(
                net.minecraft.network.chat.Component.translatable("config.revivemod.msg.server_saved")
                    .withStyle(net.minecraft.ChatFormatting.GREEN)
            )
        }
    }
}
