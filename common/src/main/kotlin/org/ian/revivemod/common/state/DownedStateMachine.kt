package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbState
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.DropBackState
import org.ian.revivemod.common.model.FallResult
import org.ian.revivemod.common.model.FallTransitionState
import org.ian.revivemod.common.model.FallTransitionType
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.PreFallState
import org.ian.revivemod.common.model.RelapseCalculator
import org.ian.revivemod.common.model.RelapseState
import org.ian.revivemod.common.model.RollState
import org.ian.revivemod.common.model.TraumaState
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.BodyRegionCalculator
import org.ian.revivemod.common.trauma.LuckTraumaCalculator
import org.ian.revivemod.common.trauma.PendingTraumaTrigger
import org.ian.revivemod.common.trauma.TraumaRecoveryCalculator
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity

enum class TransitionOutcome {
    NONE,
    ENTERED_DOWNED,
    ESCALATED_STAGE,
    DIED,
    REVIVED,
    POSTURE_CHANGED,
    ROLL_STARTED,
    ROLL_COMPLETED,
    ENTERED_HALF_KNEELING,
    DROPPED_TO_GROUND,
    TRAUMA_RECOVERED,
    RESET
}

data class PendingTraumaCandidate(
    val definitionId: String,
    val severity: TraumaSeverity,
    val region: BodyRegion,
    val cause: DamageCategory,
    val durationTicks: Int
)

data class StateTransitionResult(
    val state: PlayerReviveState,
    val outcome: TransitionOutcome,
    val fallResult: FallResult? = null,
    val incidentLogAtDeath: DownedIncidentLog? = null,
    val escalatedByTimeout: Boolean = false
) {
    val shouldCancelDeath: Boolean
        get() = outcome != TransitionOutcome.DIED

    val shouldSyncImmediately: Boolean
        get() = outcome != TransitionOutcome.NONE
}

/**
 * Pure Kotlin state machine managing:
 * - Downed timers with pause during revive + survival modifiers + attribute resistance
 * - Fall transition (`fallProgress`) & fast drop-back (`dropBackProgress`)
 * - Stage escalation (`LIGHT -> MEDIUM -> SEVERE -> DEAD`) & relapse vulnerability window
 * - Zero-flicker rolling (`fromPosture` -> `targetPosture`)
 * - LIGHT 50% `HALF_KNEELING` checkpoint, self-standup, and drop-to-ground
 * - `DownedIncidentLog` timeline tracking & post-SEVERE trauma
 */
object DownedStateMachine {

    fun recordDamage(
        state: PlayerReviveState,
        category: DamageCategory,
        amount: Double,
        currentTick: Long,
        config: ReviveConfigData,
        hitRelativeY: Double? = null,
        isLateralHit: Boolean = false,
        lateralSide: Int = 0
    ): PlayerReviveState {
        val updatedLedger = state.damageLedger.record(
            category = category,
            amount = amount,
            currentTick = currentTick,
            windowTicks = config.damageLedgerWindowTicks
        )
        val inferredRegion = BodyRegionCalculator.inferRegion(
            hitRelativeY = hitRelativeY,
            isLateralHit = isLateralHit,
            category = category,
            lateralSide = lateralSide,
            tieBreakerSeed = currentTick
        )
        return state.copy(
            damageLedger = updatedLedger,
            pendingTraumaRegion = inferredRegion
        )
    }

    fun onLethalDamage(
        state: PlayerReviveState,
        look: Vec3d,
        velocity: Vec3d,
        damageSourceDir: Vec3d,
        damageCategory: DamageCategory,
        damageAmount: Double,
        currentTick: Long,
        config: ReviveConfigData,
        bypassesDowned: Boolean = false,
        attackerName: String? = null,
        relapseRandomRoll: Double = 0.5,
        hitRelativeY: Double? = null,
        activeNegativeEffects: Set<String> = emptySet(),
        lateralSide: Int = 0,
        downedDurationMultiplier: Double = 1.0,
        preFallState: PreFallState = PreFallState.STANDING
    ): StateTransitionResult {
        if (!config.enabled || (bypassesDowned && config.bypassOnUnblockableKill)) {
            val deathLog = state.incidentLog.recordKilled(attackerName, byTimeout = false)
            return StateTransitionResult(
                state = PlayerReviveState.initial(),
                outcome = TransitionOutcome.DIED,
                incidentLogAtDeath = deathLog
            )
        }

        val updatedLedger = if (damageAmount > 0.0) {
            state.damageLedger.record(
                category = damageCategory,
                amount = damageAmount,
                currentTick = currentTick,
                windowTicks = config.damageLedgerWindowTicks
            )
        } else {
            state.damageLedger.prune(currentTick, config.damageLedgerWindowTicks)
        }

        if (state.stage == DownedStage.ALIVE) {
            val (resolvedStage, nextRelapse) = RelapseCalculator.resolveInitialStage(
                relapseState = state.relapse,
                currentTick = currentTick,
                config = config,
                randomRoll = relapseRandomRoll
            )
            if (resolvedStage == null) {
                val deathLog = DownedIncidentLog.EMPTY.recordKilled(attackerName, byTimeout = false)
                return StateTransitionResult(
                    state = PlayerReviveState.initial(),
                    outcome = TransitionOutcome.DIED,
                    incidentLogAtDeath = deathLog
                )
            }

            val fallResult = FallDirectionCalculator.calculate(look, velocity, damageSourceDir)
            val isLateral = fallResult.hitSide == org.ian.revivemod.common.model.HitSide.LEFT ||
                fallResult.hitSide == org.ian.revivemod.common.model.HitSide.RIGHT
            val resolvedSide = when {
                lateralSide != 0 -> lateralSide
                fallResult.hitSide == org.ian.revivemod.common.model.HitSide.LEFT -> -1
                fallResult.hitSide == org.ian.revivemod.common.model.HitSide.RIGHT -> 1
                else -> 0
            }
            val inferredRegion = BodyRegionCalculator.inferRegion(
                hitRelativeY = hitRelativeY,
                isLateralHit = isLateral,
                category = damageCategory,
                lateralSide = resolvedSide,
                tieBreakerSeed = currentTick
            )
            val dominantAtFall = updatedLedger.dominantCategory(currentTick, config.damageLedgerWindowTicks)
            val effectiveCauseAtFall = if (activeNegativeEffects.any { it.contains("poison", ignoreCase = true) || it.contains("wither", ignoreCase = true) }) {
                DamageCategory.POISON
            } else if (dominantAtFall != DamageCategory.OTHER) {
                dominantAtFall
            } else {
                damageCategory
            }
            val initialDef = TraumaRegistry.resolveForCause(
                category = effectiveCauseAtFall,
                region = inferredRegion,
                activeNegativeEffects = activeNegativeEffects,
                isEscalatedSevere = resolvedStage == DownedStage.SEVERE
            )
            val initialTrigger = PendingTraumaTrigger(
                definitionId = initialDef.id,
                region = if (initialDef.id == TraumaRegistry.ID_POISONING) initialDef.defaultRegion else inferredRegion,
                cause = effectiveCauseAtFall
            )
            val traumaDurationReduction = state.resolvedActiveTraumas().computeDownedDurationReduction(config)
            val baseDuration = config.durationTicksFor(resolvedStage)
            val duration = (baseDuration.toDouble() * (1.0 - traumaDurationReduction) * downedDurationMultiplier.coerceIn(0.1, 5.0))
                .toInt().coerceAtLeast(1)
            val fallDuration = config.fallDurationTicks.coerceAtLeast(0)
            val initialYaw = look.horizontalNormalized().let {
                if (it.isHorizontalNearZero()) fallResult.bodyYaw else it.toYawDegrees()
            }
            val fallType = FallTransitionType.resolve(
                hitSide = fallResult.hitSide,
                targetPosture = fallResult.posture,
                preFallState = preFallState
            )
            val fallState = if (fallDuration > 0) {
                FallTransitionState(
                    active = true,
                    startTick = currentTick,
                    elapsedTicks = 0,
                    durationTicks = fallDuration,
                    transitionType = fallType,
                    preFallState = preFallState,
                    initialYawDegrees = initialYaw
                )
            } else {
                FallTransitionState.NONE
            }

            var incidentLog = DownedIncidentLog.EMPTY.recordDowned(attackerName)
            if (resolvedStage == DownedStage.MEDIUM) {
                incidentLog = incidentLog.recordWorsenedToMedium(attackerName, byTimeout = false)
            } else if (resolvedStage == DownedStage.SEVERE) {
                incidentLog = incidentLog.recordWorsenedToSevere(attackerName, byTimeout = false)
            }

            val nextState = state.copy(
                stage = resolvedStage,
                posture = fallResult.posture,
                remainingStageTicks = duration,
                maxStageTicks = duration,
                stageTimerAccumulator = 0.0,
                activeTimerReduction = 0.0,
                traumaDurationReductionApplied = traumaDurationReduction,
                canExitCramped = false,
                canClimbFromCramped = false,
                fallDirection = fallResult.fallDirection,
                bodyYaw = fallResult.bodyYaw,
                fall = fallState,
                dropBack = DropBackState.NONE,
                roll = RollState.IDLE,
                climb = ClimbState.IDLE,
                checkpointProgress = 0.0,
                checkpointReached = false,
                tightTurnActive = false,
                pendingTraumaRegion = initialTrigger.region,
                pendingTraumaTriggers = listOf(initialTrigger),
                selfStandingUp = false,
                lastTransitionTick = currentTick,
                relapse = nextRelapse,
                incidentLog = incidentLog,
                damageLedger = updatedLedger
            )
            return StateTransitionResult(
                state = nextState,
                outcome = TransitionOutcome.ENTERED_DOWNED,
                fallResult = fallResult
            )
        }

        val elapsedSinceTransition = currentTick - state.lastTransitionTick
        if (state.lastTransitionTick >= 0L && elapsedSinceTransition in 0 until config.lethalGraceTicks) {
            return StateTransitionResult(
                state = state.copy(damageLedger = updatedLedger),
                outcome = TransitionOutcome.NONE
            )
        }

        val nextStage = config.nextStageAfter(state.stage)
            ?: run {
                val deathLog = state.incidentLog.recordKilled(attackerName, byTimeout = false)
                return StateTransitionResult(
                    state = PlayerReviveState.initial(),
                    outcome = TransitionOutcome.DIED,
                    incidentLogAtDeath = deathLog
                )
            }

        val traumaReduction = state.resolvedActiveTraumas().computeDownedDurationReduction(config)
        val nextDuration = (config.durationTicksFor(nextStage).toDouble() * (1.0 - traumaReduction) * downedDurationMultiplier.coerceIn(0.1, 5.0))
            .toInt().coerceAtLeast(1)
        val nextRoll = if (canStageRoll(nextStage, config)) state.roll else RollState.IDLE
        val nextPosture = if (state.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else state.posture
        val updatedLog = when (nextStage) {
            DownedStage.MEDIUM -> state.incidentLog.recordWorsenedToMedium(attackerName, byTimeout = false)
            DownedStage.SEVERE -> state.incidentLog.recordWorsenedToSevere(attackerName, byTimeout = false)
            else -> state.incidentLog
        }
        val escRegion = BodyRegionCalculator.inferRegion(
            hitRelativeY = hitRelativeY,
            isLateralHit = lateralSide != 0,
            category = damageCategory,
            lateralSide = lateralSide,
            tieBreakerSeed = currentTick
        )
        val escCause = if (activeNegativeEffects.any { it.contains("poison", ignoreCase = true) || it.contains("wither", ignoreCase = true) }) {
            DamageCategory.POISON
        } else {
            damageCategory
        }
        val escDef = TraumaRegistry.resolveForCause(
            category = escCause,
            region = escRegion,
            activeNegativeEffects = activeNegativeEffects,
            isEscalatedSevere = nextStage == DownedStage.SEVERE
        )
        val escTrigger = PendingTraumaTrigger(
            definitionId = escDef.id,
            region = if (escDef.id == TraumaRegistry.ID_POISONING) escDef.defaultRegion else escRegion,
            cause = escCause
        )
        val updatedTriggers = if (state.pendingTraumaTriggers.any { it.definitionId == escTrigger.definitionId && it.region == escTrigger.region }) {
            state.pendingTraumaTriggers
        } else {
            state.pendingTraumaTriggers + escTrigger
        }
        val escalatedState = state.copy(
            stage = nextStage,
            posture = nextPosture,
            remainingStageTicks = nextDuration,
            maxStageTicks = nextDuration,
            stageTimerAccumulator = 0.0,
            roll = nextRoll,
            climb = ClimbState.IDLE,
            tightTurnActive = false,
            dropBack = DropBackState.NONE,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            pendingTraumaRegion = escTrigger.region,
            pendingTraumaTriggers = updatedTriggers,
            lastTransitionTick = currentTick,
            incidentLog = updatedLog,
            damageLedger = updatedLedger
        )
        return StateTransitionResult(
            state = escalatedState,
            outcome = TransitionOutcome.ESCALATED_STAGE
        )
    }

    fun canRoll(
        state: PlayerReviveState,
        config: ReviveConfigData,
        hasSpaceToExitCramped: Boolean = false
    ): Boolean {
        if (!config.enabled || !state.isDowned || state.isFalling || state.isDroppingBack) return false
        if (state.posture == DownedPosture.HALF_KNEELING) return false
        if (state.posture == DownedPosture.CRAMPED && !hasSpaceToExitCramped) return false
        if (!canStageRoll(state.stage, config)) return false
        return state.roll.canStartRoll
    }

    fun requestRoll(
        state: PlayerReviveState,
        config: ReviveConfigData,
        currentTick: Long = 0L,
        hasSpaceToExitCramped: Boolean = false
    ): StateTransitionResult {
        // In HALF_KNEELING, pressing Roll drops the player cleanly back to the ground (0%)
        if (state.isHalfKneeling) {
            return dropToGroundFromHalfKneeling(state, currentTick, config)
        }

        // In CRAMPED (LIGHT or MEDIUM), pressing Turn Over when space around opens transitions smoothly into PRONE!
        if (state.posture == DownedPosture.CRAMPED) {
            if (!hasSpaceToExitCramped || !canStageRoll(state.stage, config) || !state.roll.canStartRoll) {
                return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
            }
            val updated = state.copy(
                posture = DownedPosture.PRONE,
                roll = RollState(
                    active = false,
                    fromPosture = DownedPosture.PRONE,
                    targetPosture = DownedPosture.PRONE,
                    startTick = -1L,
                    elapsedTicks = 0,
                    durationTicks = 0,
                    cooldownTicks = config.rollCooldownTicks.coerceAtLeast(0)
                ),
                climb = ClimbState.IDLE
            )
            return StateTransitionResult(state = updated, outcome = TransitionOutcome.POSTURE_CHANGED)
        }

        if (!canRoll(state, config, hasSpaceToExitCramped)) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }

        val fromPosture = state.posture
        val targetPosture = fromPosture.opposite()
        val duration = config.rollDurationTicks.coerceAtLeast(1)
        val updatedState = state.copy(
            roll = RollState(
                active = true,
                fromPosture = fromPosture,
                targetPosture = targetPosture,
                startTick = currentTick,
                elapsedTicks = 0,
                durationTicks = duration,
                cooldownTicks = 0
            ),
            climb = ClimbState.IDLE
        )
        return StateTransitionResult(
            state = updatedState,
            outcome = TransitionOutcome.ROLL_STARTED
        )
    }

    /**
     * Enters the LIGHT-exclusive `HALF_KNEELING` checkpoint posture when helpers stop at >= 50%.
     */
    fun enterHalfKneelingCheckpoint(
        state: PlayerReviveState,
        progress: Double,
        config: ReviveConfigData
    ): StateTransitionResult {
        if (state.stage != DownedStage.LIGHT) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }
        val clampedProgress = progress.coerceIn(config.halfKneelingCheckpointProgress, 0.999)
        val adjustedRemaining = if (!state.checkpointReached) {
            config.halfKneelingTimerTicks.coerceAtLeast(1)
        } else {
            state.remainingStageTicks
        }
        // Standardize bodyYaw so SUPINE -> HALF_KNEELING faces the exact same direction (no 180° flip at 50%!)
        val alignedYaw = if (state.posture == DownedPosture.SUPINE) {
            Vec3d.normalizeYawDegrees(state.bodyYaw + 180.0)
        } else {
            state.bodyYaw
        }
        val updated = state.copy(
            posture = DownedPosture.HALF_KNEELING,
            bodyYaw = alignedYaw,
            remainingStageTicks = adjustedRemaining,
            maxStageTicks = maxOf(state.maxStageTicks, adjustedRemaining),
            checkpointProgress = clampedProgress,
            checkpointReached = true,
            roll = RollState.IDLE,
            climb = ClimbState.IDLE,
            dropBack = DropBackState.NONE
        )
        return StateTransitionResult(state = updated, outcome = TransitionOutcome.ENTERED_HALF_KNEELING)
    }

    /**
     * Called when a revive in LIGHT crosses 50% while helpers are still lifting,
     * adjusting remaining stage time to `halfKneelingTimerTicks` (default 30s) once.
     */
    fun markHalfKneelingCheckpointReached(
        state: PlayerReviveState,
        progress: Double,
        config: ReviveConfigData
    ): PlayerReviveState {
        if (state.stage != DownedStage.LIGHT || state.checkpointReached) return state
        if (progress < config.halfKneelingCheckpointProgress) return state
        val targetTimer = config.halfKneelingTimerTicks.coerceAtLeast(1)
        return state.copy(
            remainingStageTicks = targetTimer,
            maxStageTicks = maxOf(state.maxStageTicks, targetTimer),
            checkpointProgress = progress.coerceIn(0.0, 0.999),
            checkpointReached = true
        )
    }

    /**
     * Drops a `HALF_KNEELING` player back to the floor (`SUPINE`, 0% progress) so they can
     * crawl/defend again while the stage timer keeps running.
     */
    fun dropToGroundFromHalfKneeling(
        state: PlayerReviveState,
        currentTick: Long,
        config: ReviveConfigData,
        targetPosture: DownedPosture = DownedPosture.SUPINE
    ): StateTransitionResult {
        if (!state.isHalfKneeling) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }
        val resolvedPosture = if (targetPosture.isLyingFlat) targetPosture else DownedPosture.SUPINE
        // Keep visual facing consistent when lying back down into SUPINE (which renders at bodyYaw + 180°)
        val alignedYaw = if (resolvedPosture == DownedPosture.SUPINE) {
            Vec3d.normalizeYawDegrees(state.bodyYaw + 180.0)
        } else {
            state.bodyYaw
        }
        val dropState = startDropBackState(state.checkpointProgress.coerceAtLeast(0.5), currentTick, config)
        val updated = state.copy(
            posture = resolvedPosture,
            bodyYaw = alignedYaw,
            checkpointProgress = 0.0,
            selfStandingUp = false,
            dropBack = dropState,
            roll = RollState.IDLE,
            climb = ClimbState.IDLE
        )
        return StateTransitionResult(state = updated, outcome = TransitionOutcome.DROPPED_TO_GROUND)
    }

    /**
     * Triggers a fast gravity-accelerated drop-back animation when a revive cancels below checkpoint.
     */
    fun triggerDropBack(
        state: PlayerReviveState,
        fromProgress: Double,
        currentTick: Long,
        config: ReviveConfigData
    ): PlayerReviveState {
        if (!state.isDowned || fromProgress <= 0.05) return state
        return state.copy(dropBack = startDropBackState(fromProgress, currentTick, config))
    }

    private fun startDropBackState(
        fromProgress: Double,
        currentTick: Long,
        config: ReviveConfigData
    ): DropBackState {
        val duration = config.dropBackDurationTicks.coerceAtLeast(1)
        return DropBackState(
            active = true,
            fromProgress = fromProgress.coerceIn(0.05, 1.0),
            startTick = currentTick,
            elapsedTicks = 0,
            durationTicks = duration
        )
    }

    /**
     * Advances timers (stage countdown with pause/modifiers/attribute resistance,
     * fall transition, drop-back, roll transition & cooldown, HALF_KNEELING self-standup,
     * relapse recovery, and trauma rest) by one server tick.
     */
    fun tick(
        state: PlayerReviveState,
        currentTick: Long,
        config: ReviveConfigData,
        isResting: Boolean = false,
        isSleepingInBed: Boolean = false,
        isBeingRevived: Boolean = false,
        isStationary: Boolean = false,
        hasFullStageHealth: Boolean = false,
        hasFullFood: Boolean = false,
        attributeResistance: Double = 0.0,
        atFullMaxHealth: Boolean = false,
        downedDurationMultiplier: Double = 1.0,
        luck: Double = 0.0,
        traumaDurationMultiplier: Double = 1.0,
        traumaApplyRoll: Double = 0.0,
        traumaAggravateRoll: Double = 0.5,
        traumaResistance: Double = 0.0,
        treatmentEfficacyMultiplier: Double = 1.0,
        carryTimerMultiplier: Double = 1.0,
        extraTimerSpeedMultiplier: Double = 1.0,
        bedRestMultiplierOverride: Double? = null,
        perEntryDecayMultiplier: (ActiveTraumaEntry) -> Double = { 1.0 },
        traumaHook: ((PendingTraumaCandidate) -> PendingTraumaCandidate?)? = null
    ): StateTransitionResult {
        if (!state.isDowned) {
            val cleanedRelapse = state.relapse.clearIfRecovered(
                currentTick = currentTick,
                atFullHealth = atFullMaxHealth,
                windowTicks = config.relapseWindowTicks
            )
            var nextState = if (cleanedRelapse != state.relapse) state.copy(relapse = cleanedRelapse) else state

            if (nextState.hasAnyTrauma) {
                val currentList = nextState.resolvedActiveTraumas()
                val updatedList = if (isSleepingInBed) {
                    currentList.tickAll(
                        isSleepingInBed = true,
                        config = config,
                        treatmentEfficacyMultiplier = treatmentEfficacyMultiplier,
                        bedRestMultiplierOverride = bedRestMultiplierOverride,
                        perEntryDecayMultiplier = perEntryDecayMultiplier
                    )
                } else if (isResting) {
                    val entries = currentList.entries.mapNotNull { entry ->
                        val passiveMult = entry.definition.passiveRecoveryMultiplier.coerceAtLeast(0.0) *
                            perEntryDecayMultiplier(entry).coerceAtLeast(0.0)
                        if (passiveMult <= 0.0) {
                            if (entry.active) entry else null
                        } else {
                            entry.advanceRecovery(1.0 * passiveMult)
                        }
                    }
                    if (entries.isEmpty()) ActiveTraumas.EMPTY else ActiveTraumas(entries)
                } else {
                    currentList.tickAll(
                        isSleepingInBed = false,
                        config = config,
                        treatmentEfficacyMultiplier = treatmentEfficacyMultiplier,
                        bedRestMultiplierOverride = bedRestMultiplierOverride,
                        perEntryDecayMultiplier = perEntryDecayMultiplier
                    )
                }
                val recovered = updatedList.isEmpty
                nextState = nextState.copy(
                    activeTraumas = updatedList,
                    trauma = updatedList.toPrimaryTraumaState()
                )
                return StateTransitionResult(
                    state = nextState,
                    outcome = if (recovered) TransitionOutcome.TRAUMA_RECOVERED else TransitionOutcome.NONE
                )
            }
            return StateTransitionResult(state = nextState, outcome = TransitionOutcome.NONE)
        }

        if (!config.enabled) {
            return StateTransitionResult(
                state = state.copy(
                    stage = DownedStage.ALIVE,
                    remainingStageTicks = 0,
                    maxStageTicks = 0,
                    stageTimerAccumulator = 0.0,
                    activeTimerReduction = 0.0,
                    fallDirection = Vec3d.ZERO,
                    bodyYaw = 0.0,
                    fall = FallTransitionState.NONE,
                    dropBack = DropBackState.NONE,
                    roll = RollState.IDLE,
                    climb = ClimbState.IDLE,
                    checkpointProgress = 0.0,
                    checkpointReached = false,
                    selfStandingUp = false,
                    timerFrozen = false,
                    incidentLog = DownedIncidentLog.EMPTY,
                    lastTransitionTick = currentTick
                ),
                outcome = TransitionOutcome.RESET
            )
        }

        // 1. Advance initial fall transition
        var currentFall = state.fall
        if (currentFall.active) {
            val nextFallElapsed = currentFall.elapsedTicks + 1
            currentFall = if (nextFallElapsed >= currentFall.durationTicks.coerceAtLeast(1)) {
                FallTransitionState.NONE
            } else {
                currentFall.copy(elapsedTicks = nextFallElapsed)
            }
        }

        // 2. Advance fast drop-back transition
        var currentDropBack = state.dropBack
        if (currentDropBack.active) {
            val nextDropElapsed = currentDropBack.elapsedTicks + 1
            currentDropBack = if (nextDropElapsed >= currentDropBack.durationTicks.coerceAtLeast(1)) {
                DropBackState.NONE
            } else {
                currentDropBack.copy(elapsedTicks = nextDropElapsed)
            }
        }

        // 3. Advance active roll or cooldown
        var currentPosture = state.posture
        var currentRoll = state.roll
        var rollCompleted = false

        if (currentRoll.active) {
            val nextElapsed = currentRoll.elapsedTicks + 1
            if (nextElapsed >= currentRoll.durationTicks.coerceAtLeast(1)) {
                currentPosture = currentRoll.targetPosture
                currentRoll = RollState(
                    active = false,
                    fromPosture = currentPosture,
                    targetPosture = currentPosture,
                    startTick = -1L,
                    elapsedTicks = 0,
                    durationTicks = 0,
                    cooldownTicks = config.rollCooldownTicks.coerceAtLeast(0)
                )
                rollCompleted = true
            } else {
                currentRoll = currentRoll.copy(elapsedTicks = nextElapsed)
            }
        } else if (currentRoll.cooldownTicks > 0) {
            currentRoll = currentRoll.copy(cooldownTicks = currentRoll.cooldownTicks - 1)
        }

        // 4. Advance HALF_KNEELING self-standup in LIGHT (4x slower than 1 helper),
        //    OR smoothly decay excess progress (> 0.50, e.g. released at 0.65) down to the 0.50 floor!
        var currentCheckpointProgress = state.checkpointProgress
        if (state.stage == DownedStage.LIGHT && currentPosture == DownedPosture.HALF_KNEELING && !isBeingRevived) {
            val shouldAdvanceSelf = state.selfStandingUp || config.autoSelfStandupInHalfKneeling
            val checkpointFloor = config.halfKneelingCheckpointProgress.coerceIn(0.1, 0.95)
            if (shouldAdvanceSelf) {
                val slowFactor = config.selfStandupSlowFactor.coerceAtLeast(1.0)
                val baseTicks = config.reviveDurationTicksFor(DownedStage.LIGHT)
                val step = 1.0 / (baseTicks * slowFactor)
                currentCheckpointProgress = (currentCheckpointProgress + step).coerceAtMost(1.0)
                if (currentCheckpointProgress >= 1.0 - 1e-6) {
                    return revive(
                        state = state.copy(posture = currentPosture),
                        currentTick = currentTick,
                        config = config,
                        luck = luck,
                        traumaDurationMultiplier = traumaDurationMultiplier,
                        traumaApplyRoll = traumaApplyRoll,
                        traumaAggravateRoll = traumaAggravateRoll,
                        traumaResistance = traumaResistance,
                        traumaHook = traumaHook
                    )
                }
            } else if (currentCheckpointProgress > checkpointFloor + 1e-6) {
                val decayStep = config.reviveProgressDecayPerSecond.coerceAtLeast(0.05) / 20.0
                currentCheckpointProgress = (currentCheckpointProgress - decayStep).coerceAtLeast(checkpointFloor)
            }
        }

        // 5. Compute timer tick rate (paused while being revived or admin timerFrozen; reduced by survival bonuses + attribute)
        val timerRate = TimerModifierCalculator.calculate(
            isBeingRevived = isBeingRevived || state.timerFrozen,
            isStationary = isStationary,
            hasFullStageHealth = hasFullStageHealth,
            hasFullFood = hasFullFood,
            attributeResistance = attributeResistance,
            config = config,
            carryTimerMultiplier = carryTimerMultiplier
        )

        val effectiveTickRate = timerRate.tickRate * extraTimerSpeedMultiplier.coerceAtLeast(0.0)
        var accumulator = state.stageTimerAccumulator + effectiveTickRate
        val ticksToDeduct = accumulator.toInt()
        accumulator -= ticksToDeduct.toDouble()
        val nextRemaining = (state.remainingStageTicks - ticksToDeduct).coerceAtLeast(0)

        if (nextRemaining > 0) {
            val updated = state.copy(
                posture = currentPosture,
                remainingStageTicks = nextRemaining,
                stageTimerAccumulator = accumulator,
                activeTimerReduction = if (timerRate.paused) 0.0 else timerRate.totalReduction,
                fall = currentFall,
                dropBack = currentDropBack,
                roll = currentRoll,
                checkpointProgress = currentCheckpointProgress
            )
            return StateTransitionResult(
                state = updated,
                outcome = if (rollCompleted) TransitionOutcome.ROLL_COMPLETED else TransitionOutcome.NONE
            )
        }

        val nextStage = config.nextStageAfter(state.stage)
            ?: run {
                val deathLog = state.incidentLog.recordKilled(null, byTimeout = true)
                return StateTransitionResult(
                    state = PlayerReviveState.initial(),
                    outcome = TransitionOutcome.DIED,
                    incidentLogAtDeath = deathLog,
                    escalatedByTimeout = true
                )
            }

        val traumaReduction = state.resolvedActiveTraumas().computeDownedDurationReduction(config)
        val nextDuration = (config.durationTicksFor(nextStage).toDouble() * (1.0 - traumaReduction) * downedDurationMultiplier.coerceIn(0.1, 5.0))
            .toInt().coerceAtLeast(1)
        val finalRoll = if (canStageRoll(nextStage, config)) currentRoll else RollState.IDLE
        val escalatedPosture = if (currentPosture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else currentPosture
        val escalatedYaw = if (currentPosture == DownedPosture.HALF_KNEELING) {
            Vec3d.normalizeYawDegrees(state.bodyYaw + 180.0)
        } else {
            state.bodyYaw
        }
        val updatedLog = when (nextStage) {
            DownedStage.MEDIUM -> state.incidentLog.recordWorsenedToMedium(null, byTimeout = true)
            DownedStage.SEVERE -> state.incidentLog.recordWorsenedToSevere(null, byTimeout = true)
            else -> state.incidentLog
        }
        val escalatedState = state.copy(
            stage = nextStage,
            posture = escalatedPosture,
            bodyYaw = escalatedYaw,
            remainingStageTicks = nextDuration,
            maxStageTicks = nextDuration,
            stageTimerAccumulator = 0.0,
            activeTimerReduction = 0.0,
            fall = currentFall,
            dropBack = DropBackState.NONE,
            roll = finalRoll,
            climb = ClimbState.IDLE,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            incidentLog = updatedLog,
            lastTransitionTick = currentTick
        )
        return StateTransitionResult(
            state = escalatedState,
            outcome = TransitionOutcome.ESCALATED_STAGE,
            escalatedByTimeout = true
        )
    }

    /**
     * Revives a downed player back to [DownedStage.ALIVE].
     * Applies configurable 6-part trauma respecting `Attributes.LUCK` (base 95%, luck reduces chance,
     * unluck excess >100% aggravates severity +1 tier and increases duration +12%/pt) and `trauma_duration_multiplier`.
     */
    fun revive(
        state: PlayerReviveState,
        currentTick: Long,
        config: ReviveConfigData,
        luck: Double = 0.0,
        traumaDurationMultiplier: Double = 1.0,
        traumaApplyRoll: Double = 0.0,
        traumaAggravateRoll: Double = 0.5,
        traumaResistance: Double = 0.0,
        traumaHook: ((PendingTraumaCandidate) -> PendingTraumaCandidate?)? = null
    ): StateTransitionResult {
        if (!state.isDowned) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }

        val nextLightCount = if (state.stage == DownedStage.LIGHT) {
            state.relapse.lightFallCount.coerceAtLeast(1)
        } else {
            state.relapse.lightFallCount
        }

        val dominant = state.damageLedger.dominantCategory(currentTick, config.damageLedgerWindowTicks)
        val resolvedRegion = if (state.pendingTraumaRegion != BodyRegion.TORSO) {
            state.pendingTraumaRegion
        } else {
            BodyRegionCalculator.inferRegion(
                hitRelativeY = null,
                isLateralHit = false,
                category = dominant,
                tieBreakerSeed = currentTick
            )
        }

        val (shouldApplyTrauma, stageSeverity, baseStageDuration) = if (config.enableTraumaSystem) {
            when (state.stage) {
                DownedStage.LIGHT -> {
                    val minDowns = config.lightTraumaMinRepeatedDowns.coerceAtLeast(1)
                    Triple(
                        config.lightTraumaEnabled && nextLightCount >= minDowns,
                        TraumaSeverity.LIGHT,
                        config.lightTraumaDurationTicks
                    )
                }
                DownedStage.MEDIUM -> Triple(
                    config.mediumTraumaEnabled,
                    TraumaSeverity.MEDIUM,
                    config.mediumTraumaDurationTicks
                )
                DownedStage.SEVERE -> Triple(
                    config.severeTraumaEnabled && config.severePunishmentsEnabled,
                    TraumaSeverity.SEVERE,
                    config.severeTraumaDurationTicks
                )
                DownedStage.ALIVE -> Triple(false, TraumaSeverity.NONE, 0)
            }
        } else {
            Triple(false, TraumaSeverity.NONE, 0)
        }

        val luckDurMult = LuckTraumaCalculator.traumaDurationMultiplier(luck, config)
        val effectiveDuration = (baseStageDuration.toDouble() * luckDurMult * traumaDurationMultiplier.coerceIn(0.1, 5.0))
            .toInt().coerceAtLeast(1)

        var accumulatedTraumas = state.resolvedActiveTraumas()
        if (shouldApplyTrauma && stageSeverity.isActive) {
            val luckRoll = LuckTraumaCalculator.evaluateTraumaRoll(
                luck = luck,
                baseSeverity = stageSeverity,
                config = config,
                applyRandomRoll = traumaApplyRoll,
                aggravateRandomRoll = traumaAggravateRoll,
                traumaResistance = traumaResistance
            )
            if (luckRoll.shouldApplyTrauma) {
                val triggers = if (state.pendingTraumaTriggers.isNotEmpty()) {
                    state.pendingTraumaTriggers
                } else {
                    val def = TraumaRegistry.resolveForCause(
                        category = dominant,
                        region = resolvedRegion,
                        isEscalatedSevere = state.stage == DownedStage.SEVERE
                    )
                    listOf(PendingTraumaTrigger(def.id, resolvedRegion, dominant))
                }
                val unluckBonus = if (luckRoll.aggravatedByUnluck) 1 else 0
                for ((idx, trigger) in triggers.withIndex()) {
                    val baseLevel = if (idx == triggers.lastIndex) {
                        stageSeverity.level
                    } else {
                        (stageSeverity.level - 1).coerceAtLeast(1)
                    }
                    val penalizedLevel = (baseLevel + state.extraTraumaSeverityBonus.coerceAtLeast(0) + unluckBonus)
                        .coerceAtMost(TraumaSeverity.SEVERE.level)
                    val entrySeverity = TraumaSeverity.fromLevel(penalizedLevel)
                    val initialCandidate = PendingTraumaCandidate(
                        definitionId = trigger.definitionId,
                        severity = entrySeverity,
                        region = trigger.region,
                        cause = trigger.cause,
                        durationTicks = effectiveDuration
                    )
                    val finalCandidate = if (traumaHook != null) traumaHook(initialCandidate) else initialCandidate
                    if (finalCandidate != null && finalCandidate.severity.isActive && finalCandidate.durationTicks > 0) {
                        accumulatedTraumas = accumulatedTraumas.addOrStack(
                            definitionId = finalCandidate.definitionId,
                            severity = finalCandidate.severity,
                            region = finalCandidate.region,
                            cause = finalCandidate.cause,
                            durationTicks = finalCandidate.durationTicks,
                            config = config
                        )
                    }
                }
            }
        }

        val nextRelapse = RelapseState(
            lastRevivedStage = state.stage,
            lastReviveTick = currentTick,
            lightFallCount = nextLightCount,
            reachedFullHealthSinceRevive = false
        )

        val revivedState = state.copy(
            stage = DownedStage.ALIVE,
            posture = DownedPosture.SUPINE,
            remainingStageTicks = 0,
            maxStageTicks = 0,
            stageTimerAccumulator = 0.0,
            activeTimerReduction = 0.0,
            traumaDurationReductionApplied = 0.0,
            canExitCramped = false,
            canClimbFromCramped = false,
            fallDirection = Vec3d.ZERO,
            bodyYaw = 0.0,
            fall = FallTransitionState.NONE,
            dropBack = DropBackState.NONE,
            roll = RollState.IDLE,
            climb = ClimbState.IDLE,
            tightTurnActive = false,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            lastTransitionTick = currentTick,
            trauma = accumulatedTraumas.toPrimaryTraumaState(),
            activeTraumas = accumulatedTraumas,
            pendingTraumaTriggers = emptyList(),
            extraTraumaSeverityBonus = 0,
            relapse = nextRelapse,
            incidentLog = DownedIncidentLog.EMPTY,
            damageLedger = DamageLedger.EMPTY,
            embeddedProjectiles = emptyList(),
            forensicEvents = emptyList(),
            lifeVestInflated = false,
            timerFrozen = false
        )
        return StateTransitionResult(
            state = revivedState,
            outcome = TransitionOutcome.REVIVED
        )
    }

    /** Phase 7.8: Admin RP toggle to freeze/unfreeze the downed stage timer without requiring a helper. */
    fun setTimerFrozen(state: PlayerReviveState, frozen: Boolean): PlayerReviveState =
        if (!state.isDowned) state.copy(timerFrozen = false) else state.copy(timerFrozen = frozen)

    /** Phase 7.8: Admin RP adjustment of the downed player's remaining stage ticks (and optional max ticks). */
    fun setRemainingStageTicks(
        state: PlayerReviveState,
        remainingTicks: Int,
        maxTicksOverride: Int? = null
    ): PlayerReviveState {
        if (!state.isDowned) return state
        val safeRem = remainingTicks.coerceAtLeast(20)
        val safeMax = (maxTicksOverride ?: maxOf(state.maxStageTicks, safeRem)).coerceAtLeast(safeRem)
        return state.copy(
            remainingStageTicks = safeRem,
            maxStageTicks = safeMax,
            stageTimerAccumulator = 0.0
        )
    }

    fun forceStage(
        state: PlayerReviveState,
        targetStage: DownedStage,
        currentTick: Long,
        config: ReviveConfigData,
        bodyYaw: Double? = null,
        causeName: String? = null
    ): StateTransitionResult {
        if (targetStage == DownedStage.ALIVE) {
            return if (state.isDowned) {
                revive(state, currentTick, config)
            } else {
                StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
            }
        }

        val duration = config.durationTicksFor(targetStage)
        val entering = state.stage == DownedStage.ALIVE
        val outcome = if (entering) {
            TransitionOutcome.ENTERED_DOWNED
        } else {
            TransitionOutcome.ESCALATED_STAGE
        }

        val resolvedBodyYaw = if (entering && bodyYaw != null) {
            Vec3d.normalizeYawDegrees(bodyYaw)
        } else {
            state.bodyYaw
        }
        val resolvedFallDir = if (entering && bodyYaw != null) {
            Vec3d.fromYawDegrees(resolvedBodyYaw)
        } else {
            state.fallDirection
        }
        val fallState = if (entering && config.fallDurationTicks > 0) {
            FallTransitionState(
                active = true,
                startTick = currentTick,
                elapsedTicks = 0,
                durationTicks = config.fallDurationTicks
            )
        } else {
            state.fall
        }
        val updatedLog = if (entering) {
            DownedIncidentLog.EMPTY.recordDowned(causeName)
        } else {
            when (targetStage) {
                DownedStage.MEDIUM -> state.incidentLog.recordWorsenedToMedium(causeName)
                DownedStage.SEVERE -> state.incidentLog.recordWorsenedToSevere(causeName)
                else -> state.incidentLog
            }
        }

        val resolvedPosture = if (state.posture == DownedPosture.HALF_KNEELING && targetStage != DownedStage.LIGHT) {
            DownedPosture.SUPINE
        } else {
            state.posture
        }
        val finalBodyYaw = if (state.posture == DownedPosture.HALF_KNEELING && resolvedPosture == DownedPosture.SUPINE) {
            Vec3d.normalizeYawDegrees(resolvedBodyYaw + 180.0)
        } else {
            resolvedBodyYaw
        }

        val updated = state.copy(
            stage = targetStage,
            posture = resolvedPosture,
            remainingStageTicks = duration,
            maxStageTicks = duration,
            stageTimerAccumulator = 0.0,
            fallDirection = resolvedFallDir,
            bodyYaw = finalBodyYaw,
            fall = fallState,
            dropBack = DropBackState.NONE,
            roll = RollState.IDLE,
            climb = ClimbState.IDLE,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            incidentLog = updatedLog,
            lastTransitionTick = currentTick
        )
        return StateTransitionResult(state = updated, outcome = outcome)
    }

    fun setPosture(
        state: PlayerReviveState,
        posture: DownedPosture
    ): StateTransitionResult {
        if (state.posture == posture && !state.isRolling) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }
        val cp = if (posture == DownedPosture.HALF_KNEELING) state.checkpointProgress.coerceAtLeast(0.5) else 0.0
        return StateTransitionResult(
            state = state.copy(
                posture = posture,
                checkpointProgress = cp,
                checkpointReached = state.checkpointReached || posture == DownedPosture.HALF_KNEELING,
                selfStandingUp = false,
                roll = RollState.IDLE,
                climb = ClimbState.IDLE,
                dropBack = DropBackState.NONE
            ),
            outcome = TransitionOutcome.POSTURE_CHANGED
        )
    }

    fun reset(): StateTransitionResult = StateTransitionResult(
        state = PlayerReviveState.initial(),
        outcome = TransitionOutcome.RESET
    )

    /**
     * Applies a Give Up step (escalating `LIGHT -> MEDIUM -> SEVERE` or triggering final `DIED`)
     * while recording `GIVE_UP_MARKER` in [DownedIncidentLog] and preserving the original attacker's kill credit.
     */
    fun applyGiveUpStep(
        state: PlayerReviveState,
        targetNextStage: DownedStage?,
        currentTick: Long,
        config: ReviveConfigData
    ): StateTransitionResult {
        if (!state.isDowned) return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)

        val updatedLog = state.incidentLog.recordGiveUpStep(targetNextStage)
        if (targetNextStage == null || !targetNextStage.isDowned) {
            return StateTransitionResult(
                state = PlayerReviveState.initial(),
                outcome = TransitionOutcome.DIED,
                incidentLogAtDeath = updatedLog
            )
        }

        val nextDuration = config.durationTicksFor(targetNextStage)
        val nextPosture = if (state.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else state.posture
        val nextRoll = if (canStageRoll(targetNextStage, config)) state.roll else RollState.IDLE
        val escalated = state.copy(
            stage = targetNextStage,
            posture = nextPosture,
            remainingStageTicks = nextDuration,
            maxStageTicks = nextDuration,
            stageTimerAccumulator = 0.0,
            activeTimerReduction = 0.0,
            roll = nextRoll,
            climb = ClimbState.IDLE,
            tightTurnActive = false,
            dropBack = DropBackState.NONE,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            incidentLog = updatedLog,
            lastTransitionTick = currentTick
        )
        return StateTransitionResult(
            state = escalated,
            outcome = TransitionOutcome.ESCALATED_STAGE
        )
    }

    /**
     * Applies Self-Revive QTE failure in `LIGHT`:
     * Immediately escalates to `MEDIUM` and adds `+selfReviveQteFailureTraumaPenalty` (+1 trauma severity tier)
     * so failing the QTE has a real medical consequence.
     */
    fun applySelfReviveQteFailure(
        state: PlayerReviveState,
        currentTick: Long,
        config: ReviveConfigData
    ): StateTransitionResult {
        if (state.stage != DownedStage.LIGHT) {
            return StateTransitionResult(state = state, outcome = TransitionOutcome.NONE)
        }
        val nextStage = config.nextStageAfter(DownedStage.LIGHT) ?: DownedStage.MEDIUM
        val nextDuration = config.durationTicksFor(nextStage)
        val nextPosture = if (state.posture == DownedPosture.HALF_KNEELING) DownedPosture.SUPINE else state.posture
        val penalty = config.selfReviveQteFailureTraumaPenalty.coerceAtLeast(0)
        val updatedLog = state.incidentLog.recordQteFailed()

        val escalated = state.copy(
            stage = nextStage,
            posture = nextPosture,
            remainingStageTicks = nextDuration,
            maxStageTicks = nextDuration,
            stageTimerAccumulator = 0.0,
            activeTimerReduction = 0.0,
            roll = if (canStageRoll(nextStage, config)) state.roll else RollState.IDLE,
            climb = ClimbState.IDLE,
            tightTurnActive = false,
            dropBack = DropBackState.NONE,
            checkpointProgress = 0.0,
            checkpointReached = false,
            selfStandingUp = false,
            extraTraumaSeverityBonus = state.extraTraumaSeverityBonus + penalty,
            incidentLog = updatedLog,
            lastTransitionTick = currentTick
        )
        return StateTransitionResult(
            state = escalated,
            outcome = TransitionOutcome.ESCALATED_STAGE
        )
    }

    fun canAttack(state: PlayerReviveState, config: ReviveConfigData): Boolean = when (state.stage) {
        DownedStage.ALIVE -> true
        DownedStage.LIGHT -> config.canDefendInLight && config.allowAttackInLight &&
            !state.isRolling && !state.isFalling && !state.isHalfKneeling
        DownedStage.MEDIUM, DownedStage.SEVERE -> false
    }

    fun canUseShield(state: PlayerReviveState, config: ReviveConfigData): Boolean = when (state.stage) {
        DownedStage.ALIVE -> true
        DownedStage.LIGHT -> config.canDefendInLight && config.allowShieldInLight &&
            !state.isRolling && !state.isFalling && !state.isHalfKneeling
        DownedStage.MEDIUM, DownedStage.SEVERE -> false
    }

    fun canUseItemsOrInteract(state: PlayerReviveState): Boolean = when (state.stage) {
        DownedStage.ALIVE, DownedStage.LIGHT -> !state.isRolling && !state.isFalling && !state.isHalfKneeling
        DownedStage.MEDIUM, DownedStage.SEVERE -> false
    }

    fun canModifyBlocks(state: PlayerReviveState): Boolean = when (state.stage) {
        DownedStage.ALIVE, DownedStage.LIGHT -> !state.isRolling && !state.isFalling && !state.isHalfKneeling
        DownedStage.MEDIUM, DownedStage.SEVERE -> false
    }

    fun canMountOrGlide(state: PlayerReviveState): Boolean = !state.isDowned

    fun canDefend(state: PlayerReviveState, config: ReviveConfigData): Boolean =
        canAttack(state, config) || canUseShield(state, config)

    /**
     * Body yaw / hitbox orientation may only rotate while crawling in `PRONE` outside `SEVERE`.
     * In `SEVERE`, body yaw and hitbox orientation are 100% frozen at entry values.
     */
    fun canRotateBodyYaw(state: PlayerReviveState): Boolean =
        state.isDowned &&
            state.stage != DownedStage.SEVERE &&
            state.posture == DownedPosture.PRONE &&
            !state.isRolling &&
            !state.isFalling &&
            !state.isDroppingBack &&
            !state.isClimbing

    private fun canStageRoll(stage: DownedStage, config: ReviveConfigData): Boolean = when (stage) {
        DownedStage.LIGHT -> true
        DownedStage.MEDIUM -> config.allowRollInMedium
        DownedStage.ALIVE, DownedStage.SEVERE -> false
    }
}
