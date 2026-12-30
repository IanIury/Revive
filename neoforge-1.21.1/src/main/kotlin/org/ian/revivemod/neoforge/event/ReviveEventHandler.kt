package org.ian.revivemod.neoforge.event

import net.minecraft.server.level.ServerPlayer
import net.minecraft.sounds.SoundSource
import net.minecraft.world.InteractionResult
import net.minecraft.world.effect.MobEffects
import net.minecraft.world.entity.RelativeMovement
import net.minecraft.world.entity.player.Player
import net.minecraft.world.entity.projectile.AbstractArrow
import net.minecraft.world.phys.Vec3
import net.neoforged.neoforge.common.ItemAbilities
import net.neoforged.neoforge.common.NeoForge
import net.neoforged.neoforge.event.entity.EntityEvent
import net.neoforged.neoforge.event.entity.EntityMountEvent
import net.neoforged.neoforge.event.entity.living.LivingDamageEvent
import net.neoforged.neoforge.event.entity.living.LivingDeathEvent
import net.neoforged.neoforge.event.entity.living.LivingEntityUseItemEvent
import net.neoforged.neoforge.event.entity.player.AttackEntityEvent
import net.neoforged.neoforge.event.entity.player.PlayerEvent
import net.neoforged.neoforge.event.entity.player.PlayerInteractEvent
import net.neoforged.neoforge.event.level.BlockEvent
import net.neoforged.neoforge.event.server.ServerStoppingEvent
import net.neoforged.neoforge.event.tick.PlayerTickEvent
import net.neoforged.neoforge.event.tick.ServerTickEvent
import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedMovementCalculator
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.DownedWaterController
import org.ian.revivemod.common.state.GiveUpController
import org.ian.revivemod.common.state.GiveUpState
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.PendingTraumaCandidate
import org.ian.revivemod.common.state.TransitionOutcome
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.api.ReviveForensicsApi
import org.ian.revivemod.neoforge.api.ReviveTraumaApi
import org.ian.revivemod.neoforge.api.event.DownedMovementTraceEvent
import org.ian.revivemod.neoforge.api.event.DownedTimerTickEvent
import org.ian.revivemod.neoforge.api.event.PlayerDownedPostEvent
import org.ian.revivemod.neoforge.api.event.PlayerDownedPreEvent
import org.ian.revivemod.neoforge.api.event.ReviveCompleteEvent
import org.ian.revivemod.neoforge.api.event.StageEscalatedPreEvent
import org.ian.revivemod.neoforge.api.event.TraumaAppliedPreEvent
import org.ian.revivemod.neoforge.attachment.getReviveState
import org.ian.revivemod.neoforge.attachment.setReviveState
import org.ian.revivemod.neoforge.attribute.getDownedCrawlSpeedMultiplier
import org.ian.revivemod.neoforge.attribute.getDownedDurationMultiplier
import org.ian.revivemod.neoforge.attribute.getDownedHealthBonus
import org.ian.revivemod.neoforge.attribute.getDownedTimerResistance
import org.ian.revivemod.neoforge.attribute.getPlayerLuckValue
import org.ian.revivemod.neoforge.attribute.getTraumaDurationMultiplier
import org.ian.revivemod.neoforge.attribute.getTraumaResistance
import org.ian.revivemod.neoforge.attribute.getTreatmentEfficacyMultiplier
import org.ian.revivemod.neoforge.bridge.ReviveClientBridge
import org.ian.revivemod.neoforge.carry.ServerCarryService
import org.ian.revivemod.neoforge.chat.ReviveChatBroadcaster
import org.ian.revivemod.neoforge.config.ReviveServerConfig
import org.ian.revivemod.neoforge.corpse.ServerCorpseService
import org.ian.revivemod.neoforge.entity.OfflineDownedEntity
import org.ian.revivemod.neoforge.entity.PlayerCorpseEntity
import org.ian.revivemod.neoforge.network.ReviveNetwork
import org.ian.revivemod.neoforge.offline.OfflineDownedService
import org.ian.revivemod.neoforge.physics.DownedPhysicsHelper
import org.ian.revivemod.neoforge.revive.ServerReviveService
import org.ian.revivemod.neoforge.sound.ReviveSounds
import org.ian.revivemod.neoforge.trauma.TraumaAttributeHandler
import org.ian.revivemod.neoforge.trauma.TraumaEventHandler
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.sqrt

/**
 * Adapts NeoForge gameplay, physics, combat, interaction, relapse, incident chat broadcasts,
 * and player lifecycle events to the pure Kotlin `:common` state machine.
 */
object ReviveEventHandler {
    private const val PERIODIC_SYNC_INTERVAL_TICKS = 20L
    private const val TRAUMA_SYNC_INTERVAL_TICKS = 40L

    private val bleedingOutPlayers = ConcurrentHashMap.newKeySet<UUID>()
    private val suppressedVanillaDeathMessages = ConcurrentHashMap.newKeySet<UUID>()
    private val lastDownedPositions = ConcurrentHashMap<UUID, Vec3>()
    private val lastTracePositions = ConcurrentHashMap<UUID, Vec3>()
    private const val MOVEMENT_TRACE_DISTANCE_SQ = 0.75 * 0.75

    @JvmStatic
    fun consumeSuppressedVanillaDeathMessage(playerUuid: UUID): Boolean =
        suppressedVanillaDeathMessages.remove(playerUuid)
    private val climbGraceUntilTick = ConcurrentHashMap<UUID, Long>()
    private val giveUpHoldingFlags = ConcurrentHashMap<UUID, Boolean>()
    private val giveUpStates = ConcurrentHashMap<UUID, GiveUpState>()

    fun grantClimbGraceTicks(playerUuid: UUID, currentTick: Long, durationTicks: Long) {
        climbGraceUntilTick[playerUuid] = currentTick + durationTicks
    }

    fun setGiveUpHolding(playerUuid: UUID, holding: Boolean) {
        if (holding) {
            giveUpHoldingFlags[playerUuid] = true
        } else {
            giveUpHoldingFlags.remove(playerUuid)
            giveUpStates.remove(playerUuid)
        }
    }

    fun onEntitySize(event: EntityEvent.Size) {
        val player = event.entity as? Player ?: return
        val state = player.getReviveState()
        if (state.isDowned) {
            val carriedMode = DownedPhysicsHelper.getCarriedModeForPlayer(player)
            event.newSize = if (carriedMode != null) {
                DownedPhysicsHelper.dimensionsForCarried(carriedMode)
            } else {
                DownedPhysicsHelper.dimensionsForPosture(state.posture)
            }
        }
    }

    fun onServerTickPost(event: ServerTickEvent.Post) {
        ServerReviveService.onServerTick(event.server)
        ServerCarryService.onServerTick(event.server)
        OfflineDownedService.onServerTick(event.server)
        org.ian.revivemod.neoforge.flare.ServerFlareService.onServerTick(event.server)
    }

    fun onServerStopping(event: ServerStoppingEvent) {
        ServerReviveService.clear()
        ServerCarryService.clear()
        ServerCorpseService.clear()
        org.ian.revivemod.neoforge.flare.ServerFlareService.clear()
        org.ian.revivemod.neoforge.flare.FlareLightManager.clearAll()
        OfflineDownedService.onServerStopping(event.server)
        bleedingOutPlayers.clear()
        suppressedVanillaDeathMessages.clear()
        lastDownedPositions.clear()
        lastTracePositions.clear()
        climbGraceUntilTick.clear()
        giveUpHoldingFlags.clear()
        giveUpStates.clear()
        TraumaEventHandler.clearAllCaches()
        TraumaAttributeHandler.clearAllTracking()
        org.ian.revivemod.neoforge.item.ArtifactOffhandHandler.clearAll()
        ReviveNetwork.clearAllServerQteSessions()
    }

    fun onLivingDamagePost(event: LivingDamageEvent.Post) {
        val player = event.entity as? ServerPlayer ?: return
        if (event.newDamage <= 0f) return

        ServerReviveService.onHelperDamaged(player)
        ServerCarryService.onCarrierDamaged(player, event.newDamage)

        val config = ReviveServerConfig.toConfigData()
        val currentState = player.getReviveState()
        val category = DamageSourceMapper.categorize(event.source, player)
        val hints = DamageSourceMapper.extractHitRegionHints(event.source, player)
        val gameTime = player.serverLevel().gameTime

        var updated = DownedStateMachine.recordDamage(
            state = currentState,
            category = category,
            amount = event.newDamage.toDouble(),
            currentTick = gameTime,
            config = config,
            hitRelativeY = hints.relativeY,
            isLateralHit = hints.isLateral,
            lateralSide = hints.lateralSide
        )
        val directArrow = event.source.directEntity as? AbstractArrow
        if (directArrow != null) {
            updated = updated.addEmbeddedProjectile(buildEmbeddedArrow(directArrow, player, updated.pendingTraumaRegion))
        }
        player.setReviveState(updated)
    }

    private fun buildEmbeddedArrow(
        arrow: AbstractArrow,
        victim: ServerPlayer,
        region: BodyRegion
    ): EmbeddedProjectile {
        val relX = (arrow.x - victim.x).toFloat().coerceIn(-0.22f, 0.22f)
        val relY = (arrow.y - (victim.y + victim.bbHeight * 0.5)).toFloat().coerceIn(-0.28f, 0.28f)
        val relZ = (arrow.z - victim.z).toFloat().coerceIn(-0.22f, 0.22f)
        return EmbeddedProjectile(
            region = region,
            offsetX = relX,
            offsetY = relY,
            offsetZ = relZ,
            pitchDeg = arrow.xRot.coerceIn(-80f, 80f),
            yawDeg = (arrow.yRot - victim.yBodyRot).coerceIn(-180f, 180f)
        )
    }

    fun onLivingDeath(event: LivingDeathEvent) {
        val player = event.entity as? ServerPlayer ?: return

        if (bleedingOutPlayers.remove(player.uuid) || OfflineDownedService.consumePendingOfflineDeath(player.uuid)) {
            val resetState = PlayerReviveState.initial()
            player.setReviveState(resetState)
            TraumaAttributeHandler.clearAll(player)
            lastDownedPositions.remove(player.uuid)
            ServerReviveService.onPlayerRemovedOrReset(player)
            ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
            DownedPhysicsHelper.restoreStandingImmediately(player)
            ReviveNetwork.syncToTrackingAndSelf(player, resetState)
            return
        }

        val config = ReviveServerConfig.toConfigData()
        val currentState = player.getReviveState()
        val gameTime = player.serverLevel().gameTime

        val look = player.lookAngle.let { Vec3d(it.x, it.y, it.z) }
        val velocity = player.deltaMovement.let { Vec3d(it.x, it.y, it.z) }
        val damageDir = DamageSourceMapper.computeDamageOriginDirection(event.source, player)
        val category = DamageSourceMapper.categorize(event.source, player)
        val hints = DamageSourceMapper.extractHitRegionHints(event.source, player)
        val bypassesDowned = DamageSourceMapper.isBypassingDowned(event.source)
        val attackerName = ReviveChatBroadcaster.extractCauseName(event.source)
        val culpritPlayer = (event.source.entity as? ServerPlayer) ?: (event.source.directEntity as? ServerPlayer)
        val actorIsPlayer = ReviveChatBroadcaster.isPlayerActor(event.source)
        val weaponClass = ReviveForensicsApi.get().classifyDamage(event.source, player)
        val directArrow = event.source.directEntity as? AbstractArrow

        val fallbackAmount = if (currentState.damageLedger.isEmpty()) 1.0 else 0.0

        val preFallState = when {
            player.isFallFlying -> org.ian.revivemod.common.model.PreFallState.ELYTRA_GLIDING
            player.isSwimming || player.isVisuallySwimming -> org.ian.revivemod.common.model.PreFallState.SWIMMING
            player.isVisuallyCrawling || player.pose == net.minecraft.world.entity.Pose.SWIMMING -> org.ian.revivemod.common.model.PreFallState.CRAWLING
            player.isSprinting -> org.ian.revivemod.common.model.PreFallState.SPRINTING
            player.isCrouching || player.isShiftKeyDown -> org.ian.revivemod.common.model.PreFallState.CROUCHING
            else -> org.ian.revivemod.common.model.PreFallState.STANDING
        }

        val result = DownedStateMachine.onLethalDamage(
            state = currentState,
            look = look,
            velocity = velocity,
            damageSourceDir = damageDir,
            damageCategory = category,
            damageAmount = fallbackAmount,
            currentTick = gameTime,
            config = config,
            bypassesDowned = bypassesDowned,
            attackerName = attackerName,
            relapseRandomRoll = player.random.nextDouble(),
            hitRelativeY = hints.relativeY,
            activeNegativeEffects = extractActiveNegativeEffectIds(player),
            lateralSide = hints.lateralSide,
            downedDurationMultiplier = player.getDownedDurationMultiplier(),
            preFallState = preFallState
        )

        var finalState = result.state
        var effectiveWeaponClass = weaponClass
        var customEntryHealth: Float? = null

        if (result.shouldCancelDeath) {
            if (result.outcome == TransitionOutcome.ENTERED_DOWNED) {
                val defaultEntryHp = config.entryHealthFor(finalState.stage, player.getDownedHealthBonus())
                    .coerceIn(1.0f, player.maxHealth)
                val preDowned = PlayerDownedPreEvent(
                    player = player,
                    source = event.source,
                    targetStage = finalState.stage,
                    entryHealth = defaultEntryHp,
                    weaponClass = weaponClass
                )
                NeoForge.EVENT_BUS.post(preDowned)
                if (preDowned.isCanceled) {
                    return
                }
                effectiveWeaponClass = preDowned.weaponClass
                customEntryHealth = preDowned.entryHealth.coerceIn(1.0f, player.maxHealth)
                if (preDowned.targetStage.isDowned && preDowned.targetStage != finalState.stage) {
                    val overrideDur = (config.durationTicksFor(preDowned.targetStage).toDouble() *
                        (1.0 - finalState.traumaDurationReductionApplied) *
                        player.getDownedDurationMultiplier().coerceIn(0.1, 5.0)).toInt().coerceAtLeast(1)
                    finalState = finalState.copy(
                        stage = preDowned.targetStage,
                        remainingStageTicks = overrideDur,
                        maxStageTicks = overrideDur
                    )
                }
            } else if (result.outcome == TransitionOutcome.ESCALATED_STAGE) {
                val preEsc = StageEscalatedPreEvent(
                    player = player,
                    fromStage = currentState.stage,
                    toStage = finalState.stage,
                    byTimeout = false,
                    source = event.source
                )
                NeoForge.EVENT_BUS.post(preEsc)
                if (preEsc.isCanceled) {
                    event.isCanceled = true
                    player.health = maxOf(1.0f, player.health)
                    return
                }
                if (preEsc.toStage.isDowned && preEsc.toStage != finalState.stage) {
                    val overrideDur = (config.durationTicksFor(preEsc.toStage).toDouble() *
                        player.getDownedDurationMultiplier().coerceIn(0.1, 5.0)).toInt().coerceAtLeast(1)
                    finalState = finalState.copy(
                        stage = preEsc.toStage,
                        remainingStageTicks = overrideDur,
                        maxStageTicks = overrideDur
                    )
                }
            }

            if (directArrow != null) {
                finalState = finalState.addEmbeddedProjectile(buildEmbeddedArrow(directArrow, player, finalState.pendingTraumaRegion))
            }
            if (result.outcome == TransitionOutcome.ENTERED_DOWNED || result.outcome == TransitionOutcome.ESCALATED_STAGE) {
                val stageKey = when (result.outcome) {
                    TransitionOutcome.ENTERED_DOWNED -> "downed"
                    else -> finalState.stage.serializedName
                }
                finalState = finalState.recordForensicEvent(
                    ForensicEventRecord(
                        stageKey = stageKey,
                        actorName = attackerName,
                        actorIsPlayer = actorIsPlayer,
                        weaponClass = effectiveWeaponClass,
                        bodyRegion = finalState.pendingTraumaRegion
                    )
                )
            }
        }

        if (result.shouldCancelDeath) {
            event.isCanceled = true

            // Configurable stage entry health + downed_health_bonus (minimum 1.0f = half heart!)
            val entryHealth = customEntryHealth
                ?: config.entryHealthFor(finalState.stage, player.getDownedHealthBonus()).coerceIn(1.0f, player.maxHealth)
            if (result.outcome == TransitionOutcome.ENTERED_DOWNED || result.outcome == TransitionOutcome.ESCALATED_STAGE) {
                player.health = entryHealth
            } else {
                player.health = maxOf(1.0f, player.health)
            }

            ServerReviveService.onHelperDamaged(player)

            if (result.outcome == TransitionOutcome.ENTERED_DOWNED) {
                ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
                val fitPosture = DownedPhysicsHelper.resolveFitPostureAndPushOut(player, finalState.posture, finalState.bodyYaw)
                if (fitPosture != finalState.posture) {
                    finalState = finalState.copy(posture = fitPosture)
                }
                if (finalState.isCramped) {
                    finalState = finalState.copy(
                        canExitCramped = DownedPhysicsHelper.canExitCrampedToProne(player, finalState.bodyYaw),
                        canClimbFromCramped = DownedPhysicsHelper.canClimbAnyDirectionFromCramped(player)
                    )
                }
            } else if (result.outcome == TransitionOutcome.ESCALATED_STAGE && finalState.stage == DownedStage.SEVERE) {
                ServerCarryService.onCarriedEscalatedToSevere(player.server, player.uuid)
            }

            player.setReviveState(finalState)
            DownedPhysicsHelper.syncPoseAndDimensions(player, finalState.isDowned)
            MobAggroHandler.clearNearbyMobAggroIfIgnored(player)
            lastDownedPositions[player.uuid] = player.position()
            lastTracePositions[player.uuid] = player.position()

            if (result.shouldSyncImmediately) {
                ReviveNetwork.syncToTrackingAndSelf(player, finalState)
                when (result.outcome) {
                    TransitionOutcome.ENTERED_DOWNED -> {
                        player.serverLevel().playSound(
                            null, player.x, player.y, player.z,
                            ReviveSounds.FALL_IMPACT.get(), SoundSource.PLAYERS, 0.75f, 0.92f
                        )
                        ReviveChatBroadcaster.broadcastDowned(player, finalState.stage, attackerName, culpritPlayer, config, effectiveWeaponClass)
                        NeoForge.EVENT_BUS.post(
                            PlayerDownedPostEvent(
                                player = player,
                                source = event.source,
                                stage = finalState.stage,
                                posture = finalState.posture,
                                hitRegion = finalState.pendingTraumaRegion,
                                weaponClass = effectiveWeaponClass,
                                position = player.position()
                            )
                        )
                    }

                    TransitionOutcome.ESCALATED_STAGE -> {
                        playStageWorsenSound(player, finalState.stage)
                        ReviveChatBroadcaster.broadcastWorsened(
                            victim = player,
                            newStage = finalState.stage,
                            attackerName = attackerName,
                            byTimeout = false,
                            culpritPlayer = culpritPlayer,
                            config = config,
                            weaponClass = effectiveWeaponClass
                        )
                    }

                    else -> {}
                }
            }
        } else {
            val deathLog = result.incidentLogAtDeath ?: currentState.incidentLog
            val deathPosture = if (currentState.isDowned) currentState.posture else org.ian.revivemod.common.model.DownedPosture.SUPINE
            val deathYaw = if (currentState.isDowned) currentState.bodyYaw else player.yRot.toDouble()
            val deathEmbedded = if (directArrow != null) {
                currentState.addEmbeddedProjectile(buildEmbeddedArrow(directArrow, player, currentState.pendingTraumaRegion)).embeddedProjectiles
            } else {
                currentState.embeddedProjectiles
            }
            val deathForensics = currentState.recordForensicEvent(
                ForensicEventRecord(
                    stageKey = "death",
                    actorName = attackerName,
                    actorIsPlayer = actorIsPlayer,
                    weaponClass = weaponClass,
                    bodyRegion = currentState.pendingTraumaRegion
                )
            ).forensicEvents
            ServerCorpseService.captureDeathSnapshot(
                player = player,
                posture = deathPosture,
                bodyYaw = deathYaw,
                incidentLog = deathLog,
                deathCauseSummary = event.source.getLocalizedDeathMessage(player).string,
                primaryWeaponClass = weaponClass,
                forensicEvents = deathForensics,
                embeddedProjectiles = deathEmbedded
            )
            player.setReviveState(finalState)
            TraumaAttributeHandler.clearAll(player)
            lastDownedPositions.remove(player.uuid)
            lastTracePositions.remove(player.uuid)
            ServerReviveService.onPlayerRemovedOrReset(player)
            ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
            DownedPhysicsHelper.restoreStandingImmediately(player)
            ReviveNetwork.syncToTrackingAndSelf(player, finalState)
            if (!deathLog.isEmpty) {
                suppressedVanillaDeathMessages.add(player.uuid)
                ReviveChatBroadcaster.broadcastFinalDeath(player, deathLog, culpritPlayer, config, deathForensics)
            }
        }
    }

    fun onPlayerTickPost(event: PlayerTickEvent.Post) {
        val player = event.entity as? ServerPlayer ?: return
        if (!player.isAlive || player.isSpectator) return

        val currentState = player.getReviveState()
        val config = ReviveServerConfig.toConfigData()
        val gameTime = player.serverLevel().gameTime

        if (gameTime % 10L == 0L) {
            org.ian.revivemod.neoforge.item.ArtifactOffhandHandler.syncPlayerOffhandArtifact(player)
        }

        if (!currentState.isDowned) {
            lastDownedPositions.remove(player.uuid)
            lastTracePositions.remove(player.uuid)
            giveUpHoldingFlags.remove(player.uuid)
            giveUpStates.remove(player.uuid)
            if (player.forcedPose != null) {
                DownedPhysicsHelper.restoreStandingImmediately(player)
            }
            // Clear relapse vulnerability once full health is reached or 60s expires, and advance multi-trauma recovery
            if (currentState.relapse.lastRevivedStage.isDowned || currentState.hasAnyTrauma) {
                val isSleeping = player.isSleeping
                val isResting = isSleeping ||
                    (player.onGround() && player.deltaMovement.horizontalDistanceSqr() < 0.0004)
                val traumaApi = ReviveTraumaApi.get()
                val customBedMult = if (isSleeping) {
                    player.sleepingPos.orElse(null)?.let { traumaApi.resolveBedRecoveryMultiplier(player, it) }
                } else {
                    null
                }
                val res = DownedStateMachine.tick(
                    state = currentState,
                    currentTick = gameTime,
                    config = config,
                    isResting = isResting,
                    atFullMaxHealth = player.health >= player.maxHealth - 0.01f,
                    isSleepingInBed = isSleeping,
                    treatmentEfficacyMultiplier = player.getTreatmentEfficacyMultiplier(),
                    bedRestMultiplierOverride = customBedMult,
                    perEntryDecayMultiplier = { entry ->
                        traumaApi.getBehavior(entry.definitionId)?.passiveDecayMultiplier(player, entry) ?: 1.0
                    }
                )
                val prevTraumas = currentState.resolvedActiveTraumas()
                val nextTraumas = res.state.resolvedActiveTraumas()
                val traumaChanged = prevTraumas.entries.size != nextTraumas.entries.size ||
                    prevTraumas.highestSeverity() != nextTraumas.highestSeverity()
                if (res.state != currentState) {
                    player.setReviveState(res.state)
                    if (traumaChanged) {
                        TraumaAttributeHandler.syncPlayerActiveTraumas(player, nextTraumas, config)
                    }
                    if (res.shouldSyncImmediately || (res.state.hasAnyTrauma && gameTime % TRAUMA_SYNC_INTERVAL_TICKS == 0L)) {
                        ReviveNetwork.syncToTrackingAndSelf(player, res.state)
                    }
                }
                // Water cooling for burn/fire traumas, external TraumaBehavior server ticks, and sprint block
                if (res.state.hasAnyTrauma) {
                    TraumaEventHandler.tickWaterCoolingIfApplicable(player, gameTime)
                    if (gameTime % 20L == 0L) {
                        for (entry in nextTraumas.entries) {
                            traumaApi.getBehavior(entry.definitionId)?.onServerTick(player, entry, gameTime)
                        }
                    }
                    if (nextTraumas.blocksSprint() && player.isSprinting) {
                        player.isSprinting = false
                    }
                    if (gameTime % TRAUMA_SYNC_INTERVAL_TICKS == 0L) {
                        TraumaAttributeHandler.syncPlayerActiveTraumas(player, nextTraumas, config)
                    }
                }
            }
            // Phase 5.8: Immediate post-movement carried hitbox sync & wide PRINCESS_CARRY doorway collision!
            ServerCarryService.syncCarriedHitboxAfterCarrierTick(player)
            return
        }

        DownedPhysicsHelper.syncPoseAndDimensions(player, true)

        val prevPos = lastDownedPositions[player.uuid]
        val movedHorizSq = if (prevPos != null) {
            val dx = player.x - prevPos.x
            val dz = player.z - prevPos.z
            dx * dx + dz * dz
        } else {
            0.0
        }

        val isBeingRevived = ServerReviveService.isTargetActivelyBeingRevived(player.uuid)

        // Phase 4.9: Process hold-to-Give-Up progression (3s/3s/3s from LIGHT, 6s direct from SEVERE)
        val holdingGiveUp = giveUpHoldingFlags[player.uuid] == true && !isBeingRevived
        if (holdingGiveUp || giveUpStates.containsKey(player.uuid)) {
            val prevGiveUp = giveUpStates[player.uuid] ?: GiveUpState.IDLE
            val guRes = GiveUpController.tick(prevGiveUp, currentState.stage, holdingGiveUp, config)
            if (guRes.state.holding) {
                giveUpStates[player.uuid] = guRes.state
            } else {
                giveUpStates.remove(player.uuid)
            }
            if (guRes.triggeredDeath || guRes.steppedToNextStage) {
                var targetNext = if (guRes.triggeredDeath) null else guRes.targetNextStage
                if (targetNext != null && targetNext.isDowned) {
                    val preEsc = StageEscalatedPreEvent(
                        player = player,
                        fromStage = currentState.stage,
                        toStage = targetNext,
                        byTimeout = false,
                        source = null
                    )
                    NeoForge.EVENT_BUS.post(preEsc)
                    if (preEsc.isCanceled) {
                        return
                    }
                    targetNext = preEsc.toStage
                }
                val transition = DownedStateMachine.applyGiveUpStep(
                    state = currentState,
                    targetNextStage = targetNext,
                    currentTick = gameTime,
                    config = config
                )
                player.setReviveState(transition.state)
                if (transition.outcome == TransitionOutcome.DIED) {
                    val deathLog = transition.incidentLogAtDeath ?: currentState.incidentLog
                    val giveUpForensics = currentState.recordForensicEvent(
                        ForensicEventRecord(
                            stageKey = "death",
                            actorName = null,
                            actorIsPlayer = false,
                            weaponClass = currentState.forensicEvents.lastOrNull()?.weaponClass ?: ForensicWeaponClass.UNKNOWN,
                            bodyRegion = currentState.pendingTraumaRegion,
                            specialMarker = org.ian.revivemod.common.model.DownedIncidentLog.GIVE_UP_MARKER
                        )
                    ).forensicEvents
                    val primaryWep = giveUpForensics.lastOrNull { it.weaponClass != ForensicWeaponClass.UNKNOWN }?.weaponClass
                        ?: ForensicWeaponClass.UNKNOWN
                    ServerCorpseService.captureDeathSnapshot(
                        player = player,
                        posture = currentState.posture,
                        bodyYaw = currentState.bodyYaw,
                        incidentLog = deathLog,
                        deathCauseSummary = deathLog.resolveFinalCulprit() ?: "Give Up",
                        primaryWeaponClass = primaryWep,
                        forensicEvents = giveUpForensics,
                        embeddedProjectiles = currentState.embeddedProjectiles
                    )
                    giveUpHoldingFlags.remove(player.uuid)
                    giveUpStates.remove(player.uuid)
                    bleedingOutPlayers.add(player.uuid)
                    lastDownedPositions.remove(player.uuid)
                    ServerReviveService.onPlayerRemovedOrReset(player)
                    ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
                    DownedPhysicsHelper.restoreStandingImmediately(player)
                    ReviveNetwork.syncToTrackingAndSelf(player, transition.state)
                    if (!deathLog.isEmpty) {
                        suppressedVanillaDeathMessages.add(player.uuid)
                        ReviveChatBroadcaster.broadcastFinalDeath(player, deathLog, null, config, giveUpForensics)
                    }
                    player.kill()
                    bleedingOutPlayers.remove(player.uuid)
                    suppressedVanillaDeathMessages.remove(player.uuid)
                    return
                } else if (transition.outcome == TransitionOutcome.ESCALATED_STAGE) {
                    if (transition.state.stage == DownedStage.SEVERE) {
                        ServerCarryService.onCarriedEscalatedToSevere(player.server, player.uuid)
                    }
                    player.health = config.entryHealthFor(transition.state.stage, player.getDownedHealthBonus()).coerceIn(1.0f, player.maxHealth)
                    MobAggroHandler.clearNearbyMobAggroIfIgnored(player)
                    playStageWorsenSound(player, transition.state.stage)
                    ReviveNetwork.syncToTrackingAndSelf(player, transition.state)
                    ReviveChatBroadcaster.broadcastWorsened(
                        victim = player,
                        newStage = transition.state.stage,
                        attackerName = null,
                        byTimeout = true,
                        culpritPlayer = null,
                        config = config
                    )
                    return
                }
            }
        }

        val isStationary = movedHorizSq < 0.0004 && !currentState.isRolling && !currentState.isFalling
        val stageEntryHp = config.entryHealthFor(currentState.stage, player.getDownedHealthBonus()).coerceIn(1.0f, player.maxHealth)
        val hasFullStageHealth = player.health >= stageEntryHp - 0.05f
        val hasFullFood = player.foodData.foodLevel >= 20
        val attrResistance = player.getDownedTimerResistance()

        val timerEvent = DownedTimerTickEvent(player, currentState.stage, speedMultiplier = 1.0)
        NeoForge.EVENT_BUS.post(timerEvent)

        val result = DownedStateMachine.tick(
            state = currentState,
            currentTick = gameTime,
            config = config,
            isResting = false,
            isBeingRevived = isBeingRevived,
            isStationary = isStationary,
            hasFullStageHealth = hasFullStageHealth,
            hasFullFood = hasFullFood,
            attributeResistance = attrResistance,
            downedDurationMultiplier = player.getDownedDurationMultiplier(),
            luck = player.getPlayerLuckValue(),
            traumaDurationMultiplier = player.getTraumaDurationMultiplier(),
            traumaApplyRoll = player.random.nextDouble(),
            traumaAggravateRoll = player.random.nextDouble(),
            traumaResistance = player.getTraumaResistance(),
            treatmentEfficacyMultiplier = player.getTreatmentEfficacyMultiplier(),
            carryTimerMultiplier = ServerCarryService.getTimerMultiplierForCarried(player.uuid),
            extraTimerSpeedMultiplier = timerEvent.speedMultiplier,
            traumaHook = { candidate -> fireTraumaAppliedPreEvent(player, candidate) }
        )

        var syncedState = result.state
        var effectiveOutcome = result.outcome
        if (effectiveOutcome == TransitionOutcome.ESCALATED_STAGE) {
            val preEsc = StageEscalatedPreEvent(
                player = player,
                fromStage = currentState.stage,
                toStage = syncedState.stage,
                byTimeout = result.escalatedByTimeout,
                source = null
            )
            NeoForge.EVENT_BUS.post(preEsc)
            if (preEsc.isCanceled) {
                syncedState = currentState.copy(remainingStageTicks = 1, stageTimerAccumulator = 0.0)
                effectiveOutcome = TransitionOutcome.NONE
            } else if (preEsc.toStage.isDowned && preEsc.toStage != syncedState.stage) {
                val overrideDur = (config.durationTicksFor(preEsc.toStage).toDouble() *
                    player.getDownedDurationMultiplier().coerceIn(0.1, 5.0)).toInt().coerceAtLeast(1)
                syncedState = syncedState.copy(
                    stage = preEsc.toStage,
                    remainingStageTicks = overrideDur,
                    maxStageTicks = overrideDur
                )
            }
        }

        var crampedAvailabilityChanged = false
        var lifeVestChanged = false
        val transitionEnded = (currentState.isFalling && !syncedState.isFalling) ||
            (currentState.isDroppingBack && !syncedState.isDroppingBack) ||
            (currentState.isRolling && !syncedState.isRolling) ||
            (currentState.roll.cooldownTicks > 0 && syncedState.roll.cooldownTicks <= 0)

        if (syncedState.isDowned && syncedState.isCramped && gameTime % 5L == 0L) {
            val exitNow = DownedPhysicsHelper.canExitCrampedToProne(player, syncedState.bodyYaw)
            val climbNow = DownedPhysicsHelper.canClimbAnyDirectionFromCramped(player)
            if (exitNow != syncedState.canExitCramped || climbNow != syncedState.canClimbFromCramped) {
                syncedState = syncedState.copy(canExitCramped = exitNow, canClimbFromCramped = climbNow)
                crampedAvailabilityChanged = true
            }
        }

        // Phase 7.5A: Life Vest auto-inflate in water (when configured) and safe deflate when out of water / unequipped
        if (syncedState.isDowned) {
            val inWater = player.isInWater
            val hasVest = org.ian.revivemod.neoforge.item.RpEquipmentHelper.hasLifeVestEquipped(player)
            if (inWater && hasVest) {
                if (DownedWaterController.shouldAutoInflateLifeVest(syncedState.stage, true, true, syncedState.lifeVestInflated, config)) {
                    syncedState = syncedState.copy(lifeVestInflated = true)
                    lifeVestChanged = true
                    player.serverLevel().playSound(
                        null, player.x, player.y, player.z,
                        net.minecraft.sounds.SoundEvents.BUBBLE_COLUMN_UPWARDS_AMBIENT, SoundSource.PLAYERS, 0.70f, 1.25f
                    )
                }
            } else if (syncedState.lifeVestInflated) {
                syncedState = syncedState.copy(lifeVestInflated = false)
                lifeVestChanged = true
            }
        }

        if (syncedState != currentState) {
            player.setReviveState(syncedState)
        }

        if (effectiveOutcome == TransitionOutcome.DIED) {
            val deathLog = result.incidentLogAtDeath ?: currentState.incidentLog
            val bleedForensics = currentState.recordForensicEvent(
                ForensicEventRecord(
                    stageKey = "death",
                    actorName = null,
                    actorIsPlayer = false,
                    weaponClass = currentState.forensicEvents.lastOrNull()?.weaponClass ?: ForensicWeaponClass.UNKNOWN,
                    bodyRegion = currentState.pendingTraumaRegion,
                    specialMarker = org.ian.revivemod.common.model.DownedIncidentLog.TIME_EXPIRED_MARKER
                )
            ).forensicEvents
            val primaryWep = bleedForensics.lastOrNull { it.weaponClass != ForensicWeaponClass.UNKNOWN }?.weaponClass
                ?: ForensicWeaponClass.UNKNOWN
            ServerCorpseService.captureDeathSnapshot(
                player = player,
                posture = currentState.posture,
                bodyYaw = currentState.bodyYaw,
                incidentLog = deathLog,
                deathCauseSummary = deathLog.resolveFinalCulprit() ?: "Bleedout",
                primaryWeaponClass = primaryWep,
                forensicEvents = bleedForensics,
                embeddedProjectiles = currentState.embeddedProjectiles
            )
            bleedingOutPlayers.add(player.uuid)
            lastDownedPositions.remove(player.uuid)
            lastTracePositions.remove(player.uuid)
            ServerReviveService.onPlayerRemovedOrReset(player)
            ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
            DownedPhysicsHelper.restoreStandingImmediately(player)
            ReviveNetwork.syncToTrackingAndSelf(player, syncedState)
            if (!deathLog.isEmpty) {
                suppressedVanillaDeathMessages.add(player.uuid)
                ReviveChatBroadcaster.broadcastFinalDeath(player, deathLog, null, config, bleedForensics)
            }
            player.kill()
            bleedingOutPlayers.remove(player.uuid)
            suppressedVanillaDeathMessages.remove(player.uuid)
            return
        }

        if (effectiveOutcome == TransitionOutcome.REVIVED) {
            // Self-standup from HALF_KNEELING completed!
            val standingYaw = ArticulatedPoseSynthesizer.resolveStandingFacingYaw(currentState.posture, currentState.bodyYaw)
            val restoredHp = config.reviveHealthFor(currentState.stage).coerceIn(1.0f, player.maxHealth)
            player.health = restoredHp
            TraumaAttributeHandler.syncPlayerActiveTraumas(player, syncedState.resolvedActiveTraumas(), config)
            lastDownedPositions.remove(player.uuid)
            lastTracePositions.remove(player.uuid)
            ServerReviveService.onPlayerRemovedOrReset(player)
            DownedPhysicsHelper.restoreStandingImmediately(player, standingYaw)
            ReviveNetwork.syncToTrackingAndSelf(player, syncedState)
            player.serverLevel().playSound(
                null, player.x, player.y, player.z,
                ReviveSounds.REVIVE_COMPLETE.get(), SoundSource.PLAYERS, 0.7f, 1.05f
            )
            NeoForge.EVENT_BUS.post(ReviveCompleteEvent(player, emptyList(), currentState.stage, restoredHp))
            return
        }

        if (effectiveOutcome == TransitionOutcome.ESCALATED_STAGE) {
            ReviveNetwork.clearServerQteSession(player.uuid)
            if (syncedState.stage == DownedStage.SEVERE) {
                ServerCarryService.onCarriedEscalatedToSevere(player.server, player.uuid)
            }
            player.health = config.entryHealthFor(syncedState.stage, player.getDownedHealthBonus()).coerceIn(1.0f, player.maxHealth)
            MobAggroHandler.clearNearbyMobAggroIfIgnored(player)
            playStageWorsenSound(player, syncedState.stage)
            ReviveChatBroadcaster.broadcastWorsened(
                victim = player,
                newStage = syncedState.stage,
                attackerName = null,
                byTimeout = result.escalatedByTimeout,
                culpritPlayer = null,
                config = config
            )
        }

        if (syncedState.isDowned) {
            if (!ServerCarryService.isEntityCarried(player.uuid)) {
                validateServerDownedMovement(player, syncedState, config)
                val nowPos = player.position()
                val prevTrace = lastTracePositions.putIfAbsent(player.uuid, nowPos)
                if (prevTrace != null && prevTrace.distanceToSqr(nowPos) >= MOVEMENT_TRACE_DISTANCE_SQ) {
                    lastTracePositions[player.uuid] = nowPos
                    NeoForge.EVENT_BUS.post(
                        DownedMovementTraceEvent(
                            player = player,
                            stage = syncedState.stage,
                            posture = syncedState.posture,
                            fromPos = prevTrace,
                            toPos = nowPos
                        )
                    )
                }
            }
            // P0 optimization: full 48-block clear runs only on stage transitions; periodic safety-net is 20 blocks every 60 ticks (3s)
            if (gameTime % 60L == 0L) {
                MobAggroHandler.clearNearbyMobAggroIfIgnored(player, radius = 20.0)
            }
        } else {
            lastDownedPositions.remove(player.uuid)
            lastTracePositions.remove(player.uuid)
            DownedPhysicsHelper.restoreStandingImmediately(player)
        }

        // Avoid redundant periodic syncs mid-roll / mid-fall / mid-dropBack so client interpolation never flickers.
        // Send full state on structural transitions / HALF_KNEELING animation, and lightweight 20-byte delta packet on pure timer ticks!
        val inSmoothTransition = syncedState.isRolling || syncedState.isFalling || syncedState.isDroppingBack
        val halfKneelingAnimating = syncedState.isHalfKneeling &&
            (syncedState.selfStandingUp || syncedState.checkpointProgress > config.halfKneelingCheckpointProgress + 0.002)

        if (effectiveOutcome != TransitionOutcome.NONE || transitionEnded || crampedAvailabilityChanged || lifeVestChanged || (halfKneelingAnimating && gameTime % 2L == 0L)) {
            ReviveNetwork.syncToTrackingAndSelf(player, syncedState)
        } else if (!inSmoothTransition && syncedState.isDowned && gameTime % PERIODIC_SYNC_INTERVAL_TICKS == 0L) {
            ReviveNetwork.syncTimerDeltaToTrackingAndSelf(player, syncedState)
        }
    }

    private fun validateServerDownedMovement(
        player: ServerPlayer,
        state: PlayerReviveState,
        config: org.ian.revivemod.common.config.ReviveConfigData
    ) {
        val currentPos = player.position()
        val prevPos = lastDownedPositions.put(player.uuid, currentPos) ?: return

        // Preserve vanilla external physics completely: Levitation, Slime blocks, Pistons, Knockback, Water/Air
        if (DownedPhysicsHelper.isExternalPhysicsActive(player)) {
            return
        }

        // Allow dedicated-key PRONE 1-block ledge climb elevation & landing without server rubberbanding
        val gameTime = player.serverLevel().gameTime
        val climbGraceUntil = climbGraceUntilTick[player.uuid] ?: -1L
        if (state.isClimbing || gameTime <= climbGraceUntil) {
            player.fallDistance = 0f
            return
        }

        val dx = currentPos.x - prevPos.x
        val dy = currentPos.y - prevPos.y
        val dz = currentPos.z - prevPos.z
        val horizDist = sqrt(dx * dx + dz * dz)

        val canClimb = LedgeClimbController.canClimb(state.stage, state.posture, config)
        if (canClimb && dy > 0.0 && dy <= 0.25) {
            player.fallDistance = 0f
        }

        val maxSpeed = if (player.isInWater) {
            DownedWaterController.maxHorizontalWaterSpeed(
                stage = state.stage,
                posture = state.posture,
                config = config,
                crawlSpeedMultiplier = player.getDownedCrawlSpeedMultiplier()
            )
        } else {
            DownedMovementCalculator.maxAllowedSpeed(
                stage = state.stage,
                posture = state.posture,
                config = config,
                isRolling = state.isRolling || state.isFalling,
                crawlSpeedMultiplier = player.getDownedCrawlSpeedMultiplier()
            )
        }

        // External dash/roll/parkour velocity spike guard (preserving deltaMovement.y and vanilla physics!)
        val vel = player.deltaMovement
        val horizVel = sqrt(vel.x * vel.x + vel.z * vel.z)
        if (horizVel > maxSpeed + 0.06) {
            val scale = if (maxSpeed <= 0.0) 0.0 else maxSpeed / horizVel
            player.setDeltaMovement(vel.x * scale, vel.y, vel.z * scale)
        }

        val allowedDisplacement = if (maxSpeed <= 0.0) {
            0.05
        } else {
            val climbBonus = if (canClimb) 0.40 else 0.0
            maxSpeed * 2.5 + 0.12 + climbBonus
        }

        if (horizDist > allowedDisplacement) {
            val pullX = if (maxSpeed <= 0.0) prevPos.x else prevPos.x + (dx / horizDist) * maxSpeed
            val pullZ = if (maxSpeed <= 0.0) prevPos.z else prevPos.z + (dz / horizDist) * maxSpeed
            // Relative Y_ROT & X_ROT (+0f) guarantees position pull-back NEVER flickers or resets the player's mouse camera!
            player.connection.teleport(
                pullX,
                currentPos.y,
                pullZ,
                0f,
                0f,
                setOf(RelativeMovement.Y_ROT, RelativeMovement.X_ROT)
            )
            lastDownedPositions[player.uuid] = Vec3(pullX, currentPos.y, pullZ)
        }
    }

    // --- Combat & Interaction Rules ---

    fun onAttackEntity(event: AttackEntityEvent) {
        val player = event.entity
        val state = player.getReviveState()
        if (!state.isDowned) {
            val canAttack = if (player.level().isClientSide) {
                ReviveClientBridge.INSTANCE.canClientCarrierAttack(player.id)
            } else {
                ServerCarryService.canCarrierAttack(player.uuid)
            }
            if (!canAttack) event.isCanceled = true
            return
        }

        val config = resolveConfigForPlayer(player)
        if (!DownedStateMachine.canAttack(state, config)) {
            event.isCanceled = true
        }
    }

    fun onLivingUseItemStart(event: LivingEntityUseItemEvent.Start) {
        val player = event.entity as? Player ?: return
        val state = player.getReviveState()
        val isShield = event.item.canPerformAction(ItemAbilities.SHIELD_BLOCK)
        if (!state.isDowned) {
            if (isShield) {
                val canShield = if (player.level().isClientSide) {
                    ReviveClientBridge.INSTANCE.canClientCarrierUseShield(player.id)
                } else {
                    ServerCarryService.canCarrierUseShield(player.uuid)
                }
                if (!canShield) event.isCanceled = true
            }
            return
        }

        val config = resolveConfigForPlayer(player)
        val usableWhileDowned = (state.stage == DownedStage.LIGHT || state.stage == DownedStage.MEDIUM) &&
            event.item.`is`(org.ian.revivemod.neoforge.item.ReviveItemTags.USABLE_WHILE_DOWNED)
        val allowed = if (usableWhileDowned) {
            true
        } else if (isShield) {
            DownedStateMachine.canUseShield(state, config)
        } else {
            DownedStateMachine.canUseItemsOrInteract(state)
        }
        if (!allowed) event.isCanceled = true
    }

    fun onRightClickItem(event: PlayerInteractEvent.RightClickItem) {
        val player = event.entity
        val state = player.getReviveState()
        val isShield = event.itemStack.canPerformAction(ItemAbilities.SHIELD_BLOCK)
        if (!state.isDowned) {
            if (isShield) {
                val canShield = if (player.level().isClientSide) {
                    ReviveClientBridge.INSTANCE.canClientCarrierUseShield(player.id)
                } else {
                    ServerCarryService.canCarrierUseShield(player.uuid)
                }
                if (!canShield) {
                    event.isCanceled = true
                    event.cancellationResult = InteractionResult.FAIL
                }
            }
            return
        }

        val config = resolveConfigForPlayer(player)
        val usableWhileDowned = (state.stage == DownedStage.LIGHT || state.stage == DownedStage.MEDIUM) &&
            event.itemStack.`is`(org.ian.revivemod.neoforge.item.ReviveItemTags.USABLE_WHILE_DOWNED)
        val allowed = if (usableWhileDowned) {
            true
        } else if (isShield) {
            DownedStateMachine.canUseShield(state, config)
        } else {
            DownedStateMachine.canUseItemsOrInteract(state)
        }
        if (!allowed) {
            event.isCanceled = true
            event.cancellationResult = InteractionResult.FAIL
        }
    }

    fun onRightClickBlock(event: PlayerInteractEvent.RightClickBlock) {
        val player = event.entity
        val state = player.getReviveState()
        if (!state.isDowned) return

        val config = resolveConfigForPlayer(player)
        val usableWhileDowned = (state.stage == DownedStage.LIGHT || state.stage == DownedStage.MEDIUM) &&
            event.itemStack.`is`(org.ian.revivemod.neoforge.item.ReviveItemTags.USABLE_WHILE_DOWNED)
        if (usableWhileDowned) return
        val isShield = event.itemStack.canPerformAction(ItemAbilities.SHIELD_BLOCK)
        if (!DownedStateMachine.canUseItemsOrInteract(state)) {
            event.isCanceled = true
            event.cancellationResult = InteractionResult.FAIL
            return
        }
        if (isShield && !DownedStateMachine.canUseShield(state, config)) {
            event.isCanceled = true
            event.cancellationResult = InteractionResult.FAIL
        }
    }

    fun onLeftClickBlock(event: PlayerInteractEvent.LeftClickBlock) {
        val player = event.entity
        val state = player.getReviveState()
        if (!state.isDowned) return
        if (!DownedStateMachine.canModifyBlocks(state)) event.isCanceled = true
    }

    fun onEntityInteract(event: PlayerInteractEvent.EntityInteract) {
        val player = event.entity
        val state = player.getReviveState()
        if (!state.isDowned) return
        if (!DownedStateMachine.canUseItemsOrInteract(state)) {
            event.isCanceled = true
            event.cancellationResult = InteractionResult.FAIL
        }
    }

    fun onBlockBreak(event: BlockEvent.BreakEvent) {
        val player = event.player
        val state = player.getReviveState()
        if (!state.isDowned) return
        if (!DownedStateMachine.canModifyBlocks(state)) event.isCanceled = true
    }

    fun onBlockPlace(event: BlockEvent.EntityPlaceEvent) {
        val player = event.entity as? Player ?: return
        val state = player.getReviveState()
        if (!state.isDowned) return
        if (!DownedStateMachine.canModifyBlocks(state)) event.isCanceled = true
    }

    fun onEntityMount(event: EntityMountEvent) {
        if (!event.isMounting) return
        val player = event.entityMounting as? Player ?: return
        val state = player.getReviveState()
        if (!DownedStateMachine.canMountOrGlide(state)) event.isCanceled = true
    }

    // --- Sync & Player Lifecycle ---

    fun onPlayerLoggedIn(event: PlayerEvent.PlayerLoggedInEvent) {
        val player = event.entity as? ServerPlayer ?: return
        OfflineDownedService.onPlayerLoggedIn(player)
        val state = player.getReviveState()
        val config = ReviveServerConfig.toConfigData()
        TraumaAttributeHandler.syncPlayerActiveTraumas(player, state.resolvedActiveTraumas(), config)
        DownedPhysicsHelper.syncPoseAndDimensions(player, state.isDowned)
        ReviveNetwork.syncConfigToPlayer(player, config)
        ReviveNetwork.syncToTrackingAndSelf(player, state)
        ServerReviveService.syncActiveSessionsToPlayer(player)
        ServerCarryService.syncActiveSessionsToPlayer(player)
        org.ian.revivemod.neoforge.flare.ServerFlareService.syncActiveFlaresToPlayer(player)
    }

    fun onPlayerLoggedOut(event: PlayerEvent.PlayerLoggedOutEvent) {
        val player = event.entity as? ServerPlayer
        if (player != null) {
            ServerReviveService.onPlayerRemovedOrReset(player)
            // Phase 5.5: Run OfflineDownedService FIRST so if this downed player was being carried,
            // their CarrySession transfers cleanly onto the spawned OfflineDownedEntity without dropping!
            OfflineDownedService.onPlayerLoggedOut(player)
            // If this player was the CARRIER (or offline persistence is disabled), release cleanly:
            if (ServerCarryService.isCarrying(player.uuid) ||
                ServerCarryService.getSessionByCarried(player.uuid)?.targetKind == org.ian.revivemod.common.carry.CarryTargetKind.ONLINE_PLAYER
            ) {
                ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
            }
        }
        bleedingOutPlayers.remove(event.entity.uuid)
        suppressedVanillaDeathMessages.remove(event.entity.uuid)
        lastDownedPositions.remove(event.entity.uuid)
        lastTracePositions.remove(event.entity.uuid)
        climbGraceUntilTick.remove(event.entity.uuid)
        giveUpHoldingFlags.remove(event.entity.uuid)
        giveUpStates.remove(event.entity.uuid)
        TraumaEventHandler.clearPlayerCache(event.entity.uuid)
        TraumaAttributeHandler.clearPlayerTracking(event.entity.uuid)
        org.ian.revivemod.neoforge.item.ArtifactOffhandHandler.onPlayerLoggedOut(event.entity.uuid)
        ReviveNetwork.clearServerQteSession(event.entity.uuid)
    }

    fun onPlayerChangedDimension(event: PlayerEvent.PlayerChangedDimensionEvent) {
        val player = event.entity as? ServerPlayer ?: return
        ServerCarryService.onEntityRemovedOrInvalid(player.server, player.uuid)
        val state = player.getReviveState()
        lastDownedPositions.remove(player.uuid)
        lastTracePositions.remove(player.uuid)
        DownedPhysicsHelper.syncPoseAndDimensions(player, state.isDowned)
        ReviveNetwork.syncToTrackingAndSelf(player, state)
        org.ian.revivemod.neoforge.flare.ServerFlareService.syncActiveFlaresToPlayer(player)
    }

    fun onPlayerRespawn(event: PlayerEvent.PlayerRespawnEvent) {
        val player = event.entity as? ServerPlayer ?: return
        val state = player.getReviveState()
        TraumaAttributeHandler.syncPlayerActiveTraumas(player, state.resolvedActiveTraumas(), ReviveServerConfig.toConfigData())
        lastDownedPositions.remove(player.uuid)
        lastTracePositions.remove(player.uuid)
        DownedPhysicsHelper.syncPoseAndDimensions(player, state.isDowned)
        ReviveNetwork.syncToTrackingAndSelf(player, state)
        org.ian.revivemod.neoforge.flare.ServerFlareService.syncActiveFlaresToPlayer(player)
    }

    /**
     * Captures active non-lethal negative status effects (`POISON`, `WITHER`, burning, and any
     * registered harmful modded MobEffect IDs) so falling under Poison/Wither always registers
     * the corresponding trauma even if the final blow was physical.
     */
    private fun extractActiveNegativeEffectIds(player: ServerPlayer): Set<String> {
        val ids = HashSet<String>()
        if (player.hasEffect(MobEffects.POISON)) ids.add("poison")
        if (player.hasEffect(MobEffects.WITHER)) ids.add("wither")
        if (player.isOnFire) ids.add("burning")
        for (inst in player.activeEffects) {
            if (!inst.effect.value().isBeneficial) {
                inst.effect.unwrapKey().ifPresent { key ->
                    ids.add(key.location().toString())
                    ids.add(key.location().path)
                }
            }
        }
        return ids
    }

    private fun playStageWorsenSound(player: ServerPlayer, newStage: DownedStage) {
        val sound = when (newStage) {
            DownedStage.MEDIUM -> ReviveSounds.STAGE_WORSEN_MEDIUM.get()
            DownedStage.SEVERE -> ReviveSounds.STAGE_WORSEN_SEVERE.get()
            else -> return
        }
        player.serverLevel().playSound(null, player.x, player.y, player.z, sound, SoundSource.PLAYERS, 0.8f, 0.85f)
    }

    fun onPlayerClone(event: PlayerEvent.Clone) {
        val newPlayer = event.entity
        if (event.isWasDeath) {
            newPlayer.setReviveState(PlayerReviveState.initial())
        } else {
            newPlayer.setReviveState(event.original.getReviveState())
        }
    }

    fun onStartTracking(event: PlayerEvent.StartTracking) {
        val tracker = event.entity as? ServerPlayer ?: return
        val target = event.target as? ServerPlayer ?: return
        ReviveNetwork.syncToPlayer(tracker, target, target.getReviveState())
    }

    fun fireTraumaAppliedPreEvent(
        player: ServerPlayer,
        candidate: PendingTraumaCandidate
    ): PendingTraumaCandidate? {
        val pre = TraumaAppliedPreEvent(
            player = player,
            definitionId = candidate.definitionId,
            severity = candidate.severity,
            region = candidate.region,
            durationTicks = candidate.durationTicks
        )
        NeoForge.EVENT_BUS.post(pre)
        if (pre.isCanceled || !pre.severity.isActive || pre.durationTicks <= 0) return null
        return candidate.copy(
            definitionId = pre.definitionId,
            severity = pre.severity,
            region = pre.region,
            durationTicks = pre.durationTicks
        )
    }

    private fun resolveConfigForPlayer(player: Player): org.ian.revivemod.common.config.ReviveConfigData =
        if (player.level().isClientSide) {
            ReviveClientBridge.INSTANCE.getClientSyncedConfig()
        } else {
            ReviveServerConfig.toConfigData()
        }
}
