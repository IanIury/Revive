package org.ian.revivemod.neoforge.client.network

import net.minecraft.sounds.SoundEvents
import net.minecraft.world.entity.player.Player
import net.neoforged.neoforge.network.handling.IPayloadContext
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.flare.ActiveFlare
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteState
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.client.ClientReviveStateCache
import org.ian.revivemod.neoforge.client.ClientScreenOpener
import org.ian.revivemod.neoforge.network.CorpseDissolvePayload
import org.ian.revivemod.neoforge.network.OpenAdminCorpseControlPayload
import org.ian.revivemod.neoforge.network.OpenAdminDownedControlPayload
import org.ian.revivemod.neoforge.network.OpenConfigGuiPayload
import org.ian.revivemod.neoforge.network.OpenStatusGuiPayload
import org.ian.revivemod.neoforge.network.SyncActiveFlarePayload
import org.ian.revivemod.neoforge.network.SyncCarryAnchorPayload
import org.ian.revivemod.neoforge.network.SyncCarrySessionPayload
import org.ian.revivemod.neoforge.network.SyncCorpseForensicsPayload
import org.ian.revivemod.neoforge.network.SyncDebugPosePayload
import org.ian.revivemod.neoforge.network.SyncDownedTimerPayload
import org.ian.revivemod.neoforge.network.SyncPlayerReviveStatePayload
import org.ian.revivemod.neoforge.network.SyncReviveConfigPayload
import org.ian.revivemod.neoforge.network.SyncReviveSessionPayload
import org.ian.revivemod.neoforge.network.SyncSelfReviveQtePayload
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.sound.ReviveSounds

/**
 * Strictly client-side implementation of [ReviveClientBridge] installed ONLY in `ReviveClientSetup.init()`.
 * Keeps all client UI openers and S2C packet handlers isolated under `client/` so dedicated servers
 * can NEVER accidentally load client-only classes.
 */
object ClientPacketHandlers : ReviveClientBridge {

    override fun openMedicalManual() {
        ClientScreenOpener.openMedicalManual()
    }

    override fun openConfigScreen(canEditServer: Boolean) {
        ClientScreenOpener.openConfigScreen(null, canEditServer)
    }

    override fun getClientSyncedConfig(): ReviveConfigData = ClientReviveStateCache.syncedConfig

    override fun canClientCarrierAttack(entityId: Int): Boolean {
        val carry = ClientReviveStateCache.getCarryByCarrierEntityId(entityId)
        return carry == null || (carry.mode == CarryMode.PIGGYBACK && ClientReviveStateCache.syncedConfig.carryPiggybackAllowAttack)
    }

    override fun canClientCarrierUseShield(entityId: Int): Boolean {
        val carry = ClientReviveStateCache.getCarryByCarrierEntityId(entityId)
        return carry == null || carry.mode != CarryMode.PRINCESS_CARRY
    }

    override fun isClientEntityCarried(entityId: Int): Boolean =
        ClientReviveStateCache.getCarryByCarriedEntityId(entityId) != null

    override fun getClientCarriedMode(entityId: Int): CarryMode? =
        ClientReviveStateCache.getCarryByCarriedEntityId(entityId)?.takeIf { !it.removed }?.mode

    override fun getClientLocalLedgeClimbState(): LedgeClimbState =
        ClientReviveStateCache.localLedgeClimbState

    override fun isClientEntityInActiveReviveSession(entityId: Int): Boolean {
        val asTarget = ClientReviveStateCache.getSessionByTargetEntityId(entityId)
        if (asTarget != null && !asTarget.removed && asTarget.effectiveHelperCount > 0) return true
        val asHelper = ClientReviveStateCache.getSessionForHelperEntityId(entityId)
        return asHelper != null && !asHelper.removed
    }

    override fun isClientEntityInAnyCarrySession(entityId: Int): Boolean =
        ClientReviveStateCache.isInAnyCarrySession(entityId)

    override fun handleSyncState(payload: SyncPlayerReviveStatePayload, context: IPayloadContext) {
        context.enqueueWork {
            val level = context.player().level()
            ClientReviveStateCache.put(payload.entityId, payload.state, level.gameTime)
            val entity = level.getEntity(payload.entityId)
            if (entity is Player) {
                val prev = entity.getReviveState()
                entity.setReviveState(payload.state)
                if (!payload.state.isDowned && entity.id == context.player().id) {
                    ClientReviveStateCache.localClimbState = ClimbState.IDLE
                    ClientReviveStateCache.localLedgeClimbState = LedgeClimbState.IDLE
                    ClientReviveStateCache.availableLedgeDirection = null
                    ClientReviveStateCache.localBackCrawlState = BackCrawlState.IDLE
                    ClientReviveStateCache.localProneCrawlState = org.ian.revivemod.common.state.ProneCrawlState.IDLE
                    ClientReviveStateCache.localGiveUpState = org.ian.revivemod.common.state.GiveUpState.IDLE
                    ClientReviveStateCache.localGiveUpNextStage = null
                    ClientReviveStateCache.localQteState = SelfReviveQteState.IDLE
                    ClientReviveStateCache.canExitCrampedNow = false
                }
                if (prev.isDowned && !payload.state.isDowned) {
                    val standingYaw = ArticulatedPoseSynthesizer.resolveStandingFacingYaw(prev.posture, prev.bodyYaw)
                    DownedPhysicsHelper.restoreStandingImmediately(entity, standingYaw)
                } else if (prev.isDowned != payload.state.isDowned ||
                    prev.posture != payload.state.posture ||
                    prev.bodyYaw != payload.state.bodyYaw
                ) {
                    DownedPhysicsHelper.syncPoseAndDimensions(entity, payload.state.isDowned)
                }
            }
        }
    }

    override fun handleSyncDownedTimer(payload: SyncDownedTimerPayload, context: IPayloadContext) {
        context.enqueueWork {
            val updated = ClientReviveStateCache.updateTimerDelta(
                entityId = payload.entityId,
                remainingStageTicks = payload.remainingStageTicks,
                maxStageTicks = payload.maxStageTicks,
                activeTimerReduction = payload.activeTimerReduction
            ) ?: return@enqueueWork
            val entity = context.player().level().getEntity(payload.entityId)
            if (entity is Player) {
                entity.setReviveState(updated)
            }
        }
    }

    override fun handleSyncConfig(payload: SyncReviveConfigPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientReviveStateCache.syncedConfig = payload.config
        }
    }

    override fun handleSyncSession(payload: SyncReviveSessionPayload, context: IPayloadContext) {
        context.enqueueWork {
            val localPlayer = context.player()
            ClientReviveStateCache.putSession(payload, localPlayer.level().gameTime, localPlayer.id)
        }
    }

    override fun handleSyncDebugPose(payload: SyncDebugPosePayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientReviveStateCache.putDebugPose(payload)
        }
    }

    override fun handleSyncSelfReviveQte(payload: SyncSelfReviveQtePayload, context: IPayloadContext) {
        context.enqueueWork {
            val player = context.player()
            val qteState = if (payload.active) {
                SelfReviveQteState(
                    active = true,
                    completedStages = payload.completedStages,
                    totalStages = payload.totalStages,
                    cursorPos = payload.stageAnchorPos,
                    cursorDirection = payload.stageAnchorDirection,
                    cursorSpeedPerTick = payload.cursorSpeedPerTick,
                    targetZoneStart = payload.targetZoneStart,
                    targetZoneEnd = payload.targetZoneEnd,
                    stageAnchorPos = payload.stageAnchorPos,
                    stageAnchorDirection = payload.stageAnchorDirection
                )
            } else {
                SelfReviveQteState.IDLE
            }
            ClientReviveStateCache.applySyncedQte(qteState, payload.feedbackOutcome)

            when (payload.feedbackOutcome) {
                QteAttemptOutcome.HIT_STAGE -> {
                    val pitch = 1.0f + payload.completedStages * 0.16f
                    player.playSound(SoundEvents.NOTE_BLOCK_BELL.value(), 0.50f, pitch)
                }
                QteAttemptOutcome.LUCK_SAVED -> {
                    player.playSound(SoundEvents.EXPERIENCE_ORB_PICKUP, 0.55f, 1.35f)
                }
                QteAttemptOutcome.SUCCESS_REVIVED -> {
                    player.playSound(ReviveSounds.REVIVE_COMPLETE.get(), 0.65f, 1.05f)
                    ClientReviveStateCache.reviveSuccessBannerUntilTick = player.level().gameTime + 30L
                }
                QteAttemptOutcome.FAILED_ESCALATED -> {
                    player.playSound(ReviveSounds.STAGE_WORSEN_MEDIUM.get(), 0.70f, 0.85f)
                }
                QteAttemptOutcome.NONE -> {}
            }
        }
    }

    override fun handleSyncCarrySession(payload: SyncCarrySessionPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientReviveStateCache.putCarrySession(payload)
            val level = context.player().level()
            val carried = if (payload.carriedEntityId >= 0) level.getEntity(payload.carriedEntityId) else null
            if (carried != null) {
                if (payload.removed) {
                    carried.isNoGravity = false
                    carried.refreshDimensions()
                } else {
                    carried.isNoGravity = true
                    carried.fallDistance = 0f
                    carried.setDeltaMovement(0.0, 0.0, 0.0)
                    carried.refreshDimensions()
                }
            }
        }
    }

    override fun handleSyncCarryAnchor(payload: SyncCarryAnchorPayload, context: IPayloadContext) {
        context.enqueueWork {
            val level = context.player().level()
            val entity = level.getEntity(payload.carriedEntityId) ?: return@enqueueWork
            val activeCarry = ClientReviveStateCache.getCarryByCarriedEntityId(entity.id)
            if (activeCarry != null && !activeCarry.removed) {
                val carrier = level.getEntity(activeCarry.carrierEntityId) as? net.minecraft.world.entity.LivingEntity
                if (carrier != null && carrier.isAlive) {
                    // Carrier is loaded locally: compute prev/curr anchor directly from carrier's xo/yo/zo & x/y/z
                    // so carried hitbox has ZERO jitter while stationary or walking!
                    val carrierScale = DownedPhysicsHelper.entityScaleOf(carrier)
                    val carriedScale = DownedPhysicsHelper.entityScaleOf(entity)
                    val prevAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                        carrierX = carrier.xo,
                        carrierY = carrier.yo,
                        carrierZ = carrier.zo,
                        carrierYawDegrees = carrier.yBodyRotO.toDouble(),
                        mode = activeCarry.mode,
                        previousMode = activeCarry.previousMode,
                        swapProgress = activeCarry.swapProgress,
                        pickupProgress = activeCarry.pickupProgress,
                        carrierScale = carrierScale,
                        carriedScale = carriedScale
                    )
                    val currAnchor = org.ian.revivemod.common.carry.CarryManager.computeCarriedAnchor(
                        carrierX = carrier.x,
                        carrierY = carrier.y,
                        carrierZ = carrier.z,
                        carrierYawDegrees = carrier.yBodyRot.toDouble(),
                        mode = activeCarry.mode,
                        previousMode = activeCarry.previousMode,
                        swapProgress = activeCarry.swapProgress,
                        pickupProgress = activeCarry.pickupProgress,
                        carrierScale = carrierScale,
                        carriedScale = carriedScale
                    )
                    entity.isNoGravity = true
                    entity.fallDistance = 0f
                    entity.setDeltaMovement(0.0, 0.0, 0.0)
                    entity.xo = prevAnchor.x
                    entity.yo = prevAnchor.y
                    entity.zo = prevAnchor.z
                    entity.xOld = prevAnchor.x
                    entity.yOld = prevAnchor.y
                    entity.zOld = prevAnchor.z
                    entity.setPos(currAnchor.x, currAnchor.y, currAnchor.z)
                    if (entity is Player && entity.id == context.player().id) {
                        entity.bob = 0f
                        entity.oBob = 0f
                    }
                    return@enqueueWork
                }
            }
            entity.fallDistance = 0f
            entity.setDeltaMovement(0.0, 0.0, 0.0)
            entity.setPos(payload.x, payload.y, payload.z)
            if (entity is Player && entity.id == context.player().id) {
                entity.xo = payload.x
                entity.yo = payload.y
                entity.zo = payload.z
                entity.bob = 0f
                entity.oBob = 0f
            }
        }
    }

    override fun handleCorpseDissolve(payload: CorpseDissolvePayload, context: IPayloadContext) {
        context.enqueueWork {
            val gameTime = context.player().level().gameTime
            ClientReviveStateCache.startCorpseDissolve(
                entityId = payload.corpseEntityId,
                clientGameTime = gameTime,
                durationTicks = payload.durationTicks,
                decompStageOrdinal = payload.decompStageOrdinal
            )
        }
    }

    override fun handleOpenConfigGui(payload: OpenConfigGuiPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientReviveStateCache.syncedConfig = payload.config
            ClientScreenOpener.openConfigScreen(null, payload.canEditServer)
        }
    }

    override fun handleOpenStatusGui(payload: OpenStatusGuiPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientScreenOpener.openStatusScreen(payload)
        }
    }

    override fun handleOpenAdminDowned(payload: OpenAdminDownedControlPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientScreenOpener.openOrUpdateAdminDownedScreen(payload)
        }
    }

    override fun handleOpenAdminCorpse(payload: OpenAdminCorpseControlPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientScreenOpener.openOrUpdateAdminCorpseScreen(payload)
        }
    }

    override fun handleSyncActiveFlare(payload: SyncActiveFlarePayload, context: IPayloadContext) {
        context.enqueueWork {
            if (payload.removed) {
                ClientReviveStateCache.removeActiveFlare(payload.flareId)
            } else {
                ClientReviveStateCache.putActiveFlare(
                    ActiveFlare(
                        id = payload.flareId,
                        dimensionId = payload.dimensionId,
                        x = payload.x,
                        y = payload.y,
                        z = payload.z,
                        colorArgb = payload.colorArgb,
                        startTick = payload.startTick,
                        durationTicks = payload.durationTicks,
                        maxHeightBlocks = payload.maxHeightBlocks
                    )
                )
            }
        }
    }

    override fun handleSyncCorpseForensics(payload: SyncCorpseForensicsPayload, context: IPayloadContext) {
        context.enqueueWork {
            ClientReviveStateCache.putCorpseForensics(payload)
        }
    }
}
