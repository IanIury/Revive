package org.ian.revivemod.common.revive

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import java.util.UUID

enum class HelperPhase(val serializedName: String) {
    /** Helper is walking naturally toward their slot (normal step animation, progress paused). */
    APPROACHING("approaching"),

    /** Helper has reached their slot and is actively performing the synchronized revive animation. */
    LIFTING("lifting");
}

/**
 * Classifies the main-hand item held by a helper or downed player for additive revive time penalties:
 * - `EMPTY`: `+0%`
 * - `NORMAL_ITEM`: `+5%` (`config.mainHandNormalItemRevivePenalty`)
 * - `TOOL_OR_WEAPON`: `+10%` (`config.mainHandToolRevivePenalty` — tools, weapons, shields, tridents, bows)
 */
enum class MainHandItemKind(val serializedName: String) {
    EMPTY("empty"),
    NORMAL_ITEM("normal_item"),
    TOOL_OR_WEAPON("tool_or_weapon");

    val isOccupied: Boolean get() = this != EMPTY

    fun penaltyFraction(config: ReviveConfigData): Double = when (this) {
        EMPTY -> 0.0
        NORMAL_ITEM -> config.mainHandNormalItemRevivePenalty.coerceIn(0.0, 2.0)
        TOOL_OR_WEAPON -> config.mainHandToolRevivePenalty.coerceIn(0.0, 2.0)
    }
}

/**
 * Exact time breakdown (in seconds) exposed to the HUD during an active revive session
 * so players see concrete `+0.6s` / `+0.3s` indicators instead of abstract percentages.
 */
data class RevivePenaltyBreakdown(
    val baseSeconds: Double,
    val handAddedSeconds: Double,
    val crampedAddedSeconds: Double,
    val scaleAddedSeconds: Double = 0.0,
    val hasToolPenalty: Boolean,
    val hasNormalItemPenalty: Boolean,
    val effectiveTotalSeconds: Double
)

/**
 * Active revive session for a single downed player (or offline downed body), supporting
 * `APPROACHING` -> `LIFTING` phases, per-helper chosen sides, helper + target main-hand item/tool penalties,
 * `revive_speed_multiplier` & `revived_speed_multiplier` RP attributes, and 3x3x2 cramped penalty.
 */
data class ReviveSession(
    val targetId: UUID,
    val helperIds: List<UUID>,
    val helperSides: Map<UUID, HelperSlotSide> = emptyMap(),
    val helperMainHandKinds: Map<UUID, MainHandItemKind> = emptyMap(),
    val helperSpeedMultipliers: Map<UUID, Double> = emptyMap(),
    val targetMainHandKind: MainHandItemKind = MainHandItemKind.EMPTY,
    val targetRevivedSpeedMultiplier: Double = 1.0,
    val targetScale: Double = 1.0,
    val helperScales: Map<UUID, Double> = emptyMap(),
    val helperPhases: Map<UUID, HelperPhase> = emptyMap(),
    val helperApproachTicks: Map<UUID, Int> = emptyMap(),
    val helperInPlace: Map<UUID, Boolean> = emptyMap(),
    val helperFixedPositions: Map<UUID, Pair<Double, Double>> = emptyMap(),
    val animationType: ReviveAnimationType,
    val progress: Double = 0.0,
    val anchorX: Double = 0.0,
    val anchorY: Double = 0.0,
    val anchorZ: Double = 0.0,
    val anchorYaw: Double = 0.0,
    val crampedArea: Boolean = false,
    val simulatedHelperCount: Int = 0
) {
    val effectiveHelperCount: Int
        get() = helperIds.size + simulatedHelperCount.coerceAtLeast(0)

    val liftingHelperCount: Int
        get() = helperIds.count { phaseForHelper(it) == HelperPhase.LIFTING } + simulatedHelperCount.coerceAtLeast(0)

    fun helperSlotIndex(helperId: UUID): Int = helperIds.indexOf(helperId)

    fun sideForHelper(helperId: UUID): HelperSlotSide? = helperSides[helperId]

    fun helperMainHandKind(helperId: UUID): MainHandItemKind = helperMainHandKinds[helperId] ?: MainHandItemKind.EMPTY

    fun isHelperMainHandOccupied(helperId: UUID): Boolean = helperMainHandKind(helperId).isOccupied

    fun helperSpeedMultiplier(helperId: UUID): Double = (helperSpeedMultipliers[helperId] ?: 1.0).coerceIn(0.1, 5.0)

    fun helperScale(helperId: UUID): Double = ScaleAwareMetrics.clampScale(helperScales[helperId] ?: 1.0)

    fun primaryHelperScale(): Double {
        val firstLifting = helperIds.firstOrNull { phaseForHelper(it) == HelperPhase.LIFTING } ?: helperIds.firstOrNull()
        return if (firstLifting != null) helperScale(firstLifting) else 1.0
    }

    fun phaseForHelper(helperId: UUID): HelperPhase = helperPhases[helperId] ?: HelperPhase.LIFTING

    fun isHelperInPlaceSafe(helperId: UUID): Boolean = helperInPlace[helperId] == true

    fun fixedPositionForHelper(helperId: UUID): Pair<Double, Double>? = helperFixedPositions[helperId]
}

enum class ReviveTickStatus {
    IN_PROGRESS,
    DECAYING,
    COMPLETED,
    CANCELLED,
    CHECKPOINT_HELD
}

data class ReviveTickResult(
    val status: ReviveTickStatus,
    val session: ReviveSession? = null,
    val droppedFromProgress: Double = 0.0
)

/**
 * Pure Kotlin manager tracking all active [ReviveSession]s indexed by downed target UUID.
 */
class ReviveManager {
    private val sessions = LinkedHashMap<UUID, ReviveSession>()

    fun getSessionForTarget(targetId: UUID): ReviveSession? = sessions[targetId]

    fun getSessionForHelper(helperId: UUID): ReviveSession? =
        sessions.values.firstOrNull { helperId in it.helperIds }

    fun allSessions(): Collection<ReviveSession> = sessions.values.toList()

    /**
     * Adds [helperId] to an existing session for [targetId], or starts a new session
     * starting from [initialProgress] (e.g. preserving `HALF_KNEELING` checkpoint progress >= 0.50).
     */
    fun joinOrStartSession(
        targetId: UUID,
        helperId: UUID,
        targetStage: DownedStage,
        targetPosture: DownedPosture,
        anchorX: Double,
        anchorY: Double,
        anchorZ: Double,
        anchorYaw: Double,
        config: ReviveConfigData,
        initialProgress: Double = 0.0,
        chosenSide: HelperSlotSide? = null,
        helperHasMainHandItem: Boolean = false,
        helperMainHandKind: MainHandItemKind = if (helperHasMainHandItem) MainHandItemKind.NORMAL_ITEM else MainHandItemKind.EMPTY,
        helperSpeedMultiplier: Double = 1.0,
        targetMainHandKind: MainHandItemKind = MainHandItemKind.EMPTY,
        targetRevivedSpeedMultiplier: Double = 1.0,
        initialPhase: HelperPhase = HelperPhase.LIFTING,
        crampedArea: Boolean = false,
        inPlaceSafe: Boolean = false,
        fixedHelperPos: Pair<Double, Double>? = null,
        helperScale: Double = 1.0,
        targetScale: Double = 1.0
    ): ReviveSession? {
        if (!targetStage.isDowned || targetId == helperId) return null

        val clampedHelperScale = ScaleAwareMetrics.clampScale(helperScale)
        val clampedTargetScale = ScaleAwareMetrics.clampScale(targetScale)
        val maxHelpers = config.maxReviveHelpers.coerceAtLeast(1)
        val existing = sessions[targetId]

        if (existing != null) {
            if (helperId in existing.helperIds) {
                val updated = existing.copy(
                    helperMainHandKinds = existing.helperMainHandKinds + (helperId to helperMainHandKind),
                    helperSpeedMultipliers = existing.helperSpeedMultipliers + (helperId to helperSpeedMultiplier.coerceIn(0.1, 5.0)),
                    helperScales = existing.helperScales + (helperId to clampedHelperScale),
                    targetMainHandKind = targetMainHandKind,
                    targetRevivedSpeedMultiplier = targetRevivedSpeedMultiplier.coerceIn(0.1, 5.0),
                    targetScale = clampedTargetScale
                )
                sessions[targetId] = updated
                return updated
            }
            if (existing.effectiveHelperCount >= maxHelpers) {
                return null
            }
            val updatedHelpers = existing.helperIds + helperId
            val updatedSides = if (chosenSide != null) {
                existing.helperSides + (helperId to chosenSide)
            } else {
                existing.helperSides
            }
            val updatedHands = existing.helperMainHandKinds + (helperId to helperMainHandKind)
            val updatedSpeeds = existing.helperSpeedMultipliers + (helperId to helperSpeedMultiplier.coerceIn(0.1, 5.0))
            val updatedScales = existing.helperScales + (helperId to clampedHelperScale)
            val updatedPhases = existing.helperPhases + (helperId to initialPhase)
            val updatedApproachTicks = existing.helperApproachTicks + (helperId to 0)
            val updatedInPlace = existing.helperInPlace + (helperId to inPlaceSafe)
            val updatedFixed = if (fixedHelperPos != null) {
                existing.helperFixedPositions + (helperId to fixedHelperPos)
            } else {
                existing.helperFixedPositions - helperId
            }
            val primaryScale = updatedScales[updatedHelpers.first()] ?: clampedHelperScale
            val anim = ReviveAnimationType.resolveWithScale(
                targetStage,
                targetPosture,
                updatedHelpers.size + existing.simulatedHelperCount,
                primaryScale,
                clampedTargetScale
            )
            val updated = existing.copy(
                helperIds = updatedHelpers,
                helperSides = updatedSides,
                helperMainHandKinds = updatedHands,
                helperSpeedMultipliers = updatedSpeeds,
                helperScales = updatedScales,
                targetMainHandKind = targetMainHandKind,
                targetRevivedSpeedMultiplier = targetRevivedSpeedMultiplier.coerceIn(0.1, 5.0),
                targetScale = clampedTargetScale,
                helperPhases = updatedPhases,
                helperApproachTicks = updatedApproachTicks,
                helperInPlace = updatedInPlace,
                helperFixedPositions = updatedFixed,
                animationType = anim
            )
            sessions[targetId] = updated
            return updated
        }

        removeHelper(helperId)

        val anim = ReviveAnimationType.resolveWithScale(targetStage, targetPosture, 1, clampedHelperScale, clampedTargetScale)
        val sides = if (chosenSide != null) mapOf(helperId to chosenSide) else emptyMap()
        val hands = mapOf(helperId to helperMainHandKind)
        val speeds = mapOf(helperId to helperSpeedMultiplier.coerceIn(0.1, 5.0))
        val scales = mapOf(helperId to clampedHelperScale)
        val phases = mapOf(helperId to initialPhase)
        val approachTicks = mapOf(helperId to 0)
        val inPlaceMap = mapOf(helperId to inPlaceSafe)
        val fixedMap = if (fixedHelperPos != null) mapOf(helperId to fixedHelperPos) else emptyMap()
        val created = ReviveSession(
            targetId = targetId,
            helperIds = listOf(helperId),
            helperSides = sides,
            helperMainHandKinds = hands,
            helperSpeedMultipliers = speeds,
            helperScales = scales,
            targetMainHandKind = targetMainHandKind,
            targetRevivedSpeedMultiplier = targetRevivedSpeedMultiplier.coerceIn(0.1, 5.0),
            targetScale = clampedTargetScale,
            helperPhases = phases,
            helperApproachTicks = approachTicks,
            helperInPlace = inPlaceMap,
            helperFixedPositions = fixedMap,
            animationType = anim,
            progress = initialProgress.coerceIn(0.0, 0.999),
            anchorX = anchorX,
            anchorY = anchorY,
            anchorZ = anchorZ,
            anchorYaw = anchorYaw,
            crampedArea = crampedArea,
            simulatedHelperCount = 0
        )
        sessions[targetId] = created
        return created
    }

    /** Marks a helper as having arrived at their slot (transitioning `APPROACHING` -> `LIFTING`). */
    fun setHelperPhase(targetId: UUID, helperId: UUID, phase: HelperPhase) {
        val existing = sessions[targetId] ?: return
        if (helperId !in existing.helperIds) return
        if (existing.helperPhases[helperId] == phase) return
        sessions[targetId] = existing.copy(helperPhases = existing.helperPhases + (helperId to phase))
    }

    /** Increments approach ticks for an `APPROACHING` helper and auto-promotes to `LIFTING` after timeout. */
    fun tickHelperApproach(targetId: UUID, helperId: UUID, arrived: Boolean, maxApproachTicks: Int = 25): HelperPhase {
        val existing = sessions[targetId] ?: return HelperPhase.LIFTING
        if (existing.phaseForHelper(helperId) == HelperPhase.LIFTING) return HelperPhase.LIFTING
        val nextTicks = (existing.helperApproachTicks[helperId] ?: 0) + 1
        val nextPhase = if (arrived || nextTicks >= maxApproachTicks) HelperPhase.LIFTING else HelperPhase.APPROACHING
        sessions[targetId] = existing.copy(
            helperPhases = existing.helperPhases + (helperId to nextPhase),
            helperApproachTicks = existing.helperApproachTicks + (helperId to nextTicks)
        )
        return nextPhase
    }

    /** Backwards-compatible boolean main-hand update. */
    fun updateHelperMainHand(targetId: UUID, helperId: UUID, occupied: Boolean) {
        updateHelperMainHandKind(targetId, helperId, if (occupied) MainHandItemKind.NORMAL_ITEM else MainHandItemKind.EMPTY)
    }

    /** Updates helper main-hand item/tool classification and live `revive_speed_multiplier`. */
    fun updateHelperMainHandKind(
        targetId: UUID,
        helperId: UUID,
        kind: MainHandItemKind,
        speedMultiplier: Double = 1.0
    ) {
        val existing = sessions[targetId] ?: return
        if (helperId !in existing.helperIds) return
        val clampedMult = speedMultiplier.coerceIn(0.1, 5.0)
        if (existing.helperMainHandKinds[helperId] == kind && existing.helperSpeedMultipliers[helperId] == clampedMult) return
        sessions[targetId] = existing.copy(
            helperMainHandKinds = existing.helperMainHandKinds + (helperId to kind),
            helperSpeedMultipliers = existing.helperSpeedMultipliers + (helperId to clampedMult)
        )
    }

    /** Updates downed target main-hand item/tool classification and live `revived_speed_multiplier`. */
    fun updateTargetAttributes(
        targetId: UUID,
        targetMainHandKind: MainHandItemKind,
        revivedSpeedMultiplier: Double = 1.0
    ) {
        val existing = sessions[targetId] ?: return
        val clampedMult = revivedSpeedMultiplier.coerceIn(0.1, 5.0)
        if (existing.targetMainHandKind == targetMainHandKind && existing.targetRevivedSpeedMultiplier == clampedMult) return
        sessions[targetId] = existing.copy(
            targetMainHandKind = targetMainHandKind,
            targetRevivedSpeedMultiplier = clampedMult
        )
    }

    fun startSimulatedSession(
        targetId: UUID,
        simulatedHelpers: Int,
        targetStage: DownedStage,
        targetPosture: DownedPosture,
        anchorX: Double,
        anchorY: Double,
        anchorZ: Double,
        anchorYaw: Double,
        config: ReviveConfigData,
        initialProgress: Double = 0.0
    ): ReviveSession? {
        if (!targetStage.isDowned) return null
        val clampedHelpers = simulatedHelpers.coerceIn(1, config.maxReviveHelpers.coerceAtLeast(1))
        val anim = ReviveAnimationType.resolve(targetStage, targetPosture, clampedHelpers)
        val existingProgress = sessions[targetId]?.progress ?: initialProgress
        val session = ReviveSession(
            targetId = targetId,
            helperIds = emptyList(),
            helperSides = emptyMap(),
            animationType = anim,
            progress = existingProgress.coerceIn(0.0, 0.999),
            anchorX = anchorX,
            anchorY = anchorY,
            anchorZ = anchorZ,
            anchorYaw = anchorYaw,
            simulatedHelperCount = clampedHelpers
        )
        sessions[targetId] = session
        return session
    }

    /**
     * Programmatically advances progress for an external mod API call.
     */
    fun advanceProgressProgrammatically(
        targetId: UUID,
        deltaProgress: Double,
        targetStage: DownedStage,
        targetPosture: DownedPosture,
        anchorX: Double,
        anchorY: Double,
        anchorZ: Double,
        anchorYaw: Double,
        existingCheckpointProgress: Double = 0.0
    ): ReviveTickResult {
        if (!targetStage.isDowned || deltaProgress <= 0.0) {
            return ReviveTickResult(ReviveTickStatus.CANCELLED, null)
        }
        val current = sessions[targetId] ?: ReviveSession(
            targetId = targetId,
            helperIds = emptyList(),
            animationType = ReviveAnimationType.resolve(targetStage, targetPosture, 1),
            progress = existingCheckpointProgress.coerceIn(0.0, 0.999),
            anchorX = anchorX,
            anchorY = anchorY,
            anchorZ = anchorZ,
            anchorYaw = anchorYaw
        )
        val nextProgress = (current.progress + deltaProgress).coerceAtMost(1.0)
        val updated = current.copy(progress = nextProgress)
        return if (nextProgress >= 1.0 - 1e-6) {
            sessions.remove(targetId)
            ReviveTickResult(ReviveTickStatus.COMPLETED, updated)
        } else {
            sessions[targetId] = updated
            ReviveTickResult(ReviveTickStatus.IN_PROGRESS, updated)
        }
    }

    fun leaveSession(
        targetId: UUID,
        helperId: UUID,
        targetStage: DownedStage,
        targetPosture: DownedPosture,
        config: ReviveConfigData
    ): ReviveSession? {
        val existing = sessions[targetId] ?: return null
        if (helperId !in existing.helperIds) return existing

        val remainingHelpers = existing.helperIds.filterNot { it == helperId }
        val remainingSides = existing.helperSides - helperId
        val totalRemaining = remainingHelpers.size + existing.simulatedHelperCount
        if (totalRemaining <= 0 && (config.resetReviveProgressOnCancel || config.reviveProgressDecayPerSecond <= 0.0)) {
            sessions.remove(targetId)
            return null
        }

        val updatedAnim = if (totalRemaining > 0) {
            val nextPrimaryScale = remainingHelpers.firstOrNull()?.let { existing.helperScale(it) } ?: 1.0
            ReviveAnimationType.resolveWithScale(targetStage, targetPosture, totalRemaining, nextPrimaryScale, existing.targetScale)
        } else {
            existing.animationType
        }
        val updated = existing.copy(
            helperIds = remainingHelpers,
            helperSides = remainingSides,
            helperMainHandKinds = existing.helperMainHandKinds - helperId,
            helperSpeedMultipliers = existing.helperSpeedMultipliers - helperId,
            helperScales = existing.helperScales - helperId,
            helperPhases = existing.helperPhases - helperId,
            helperApproachTicks = existing.helperApproachTicks - helperId,
            helperInPlace = existing.helperInPlace - helperId,
            helperFixedPositions = existing.helperFixedPositions - helperId,
            animationType = updatedAnim
        )
        sessions[targetId] = updated
        return updated
    }

    fun removeHelper(helperId: UUID): UUID? {
        val session = getSessionForHelper(helperId) ?: return null
        val remaining = session.helperIds.filterNot { it == helperId }
        sessions[session.targetId] = session.copy(
            helperIds = remaining,
            helperSides = session.helperSides - helperId,
            helperMainHandKinds = session.helperMainHandKinds - helperId,
            helperSpeedMultipliers = session.helperSpeedMultipliers - helperId,
            helperScales = session.helperScales - helperId,
            helperPhases = session.helperPhases - helperId,
            helperApproachTicks = session.helperApproachTicks - helperId,
            helperInPlace = session.helperInPlace - helperId,
            helperFixedPositions = session.helperFixedPositions - helperId
        )
        return session.targetId
    }

    fun cancelSession(targetId: UUID): ReviveSession? = sessions.remove(targetId)

    fun tickSession(
        targetId: UUID,
        targetStage: DownedStage,
        targetPosture: DownedPosture,
        config: ReviveConfigData,
        extraSpeedMultiplier: Double = 1.0
    ): ReviveTickResult {
        val current = sessions[targetId]
            ?: return ReviveTickResult(ReviveTickStatus.CANCELLED, null)

        if (!config.enabled || !targetStage.isDowned) {
            sessions.remove(targetId)
            return ReviveTickResult(ReviveTickStatus.CANCELLED, null, droppedFromProgress = current.progress)
        }

        val helpers = current.effectiveHelperCount
        if (helpers > 0) {
            val anim = ReviveAnimationType.resolveWithScale(
                targetStage, targetPosture, helpers, current.primaryHelperScale(), current.targetScale
            )
            val speedMultiplier = computeEffectiveSpeedMultiplier(current, config) * extraSpeedMultiplier.coerceAtLeast(0.0)
            if (speedMultiplier <= 0.0) {
                val waiting = current.copy(animationType = anim)
                sessions[targetId] = waiting
                return ReviveTickResult(ReviveTickStatus.IN_PROGRESS, waiting)
            }
            val baseTicks = config.reviveDurationTicksFor(targetStage)
            val step = speedMultiplier / baseTicks
            val nextProgress = (current.progress + step).coerceAtMost(1.0)

            val updated = current.copy(
                animationType = anim,
                progress = nextProgress
            )
            return if (nextProgress >= 1.0 - 1e-6) {
                sessions.remove(targetId)
                ReviveTickResult(ReviveTickStatus.COMPLETED, updated)
            } else {
                sessions[targetId] = updated
                ReviveTickResult(ReviveTickStatus.IN_PROGRESS, updated)
            }
        }

        val checkpoint = config.halfKneelingCheckpointProgress.coerceIn(0.1, 0.95)
        if (targetStage == DownedStage.LIGHT && current.progress >= checkpoint) {
            sessions.remove(targetId)
            return ReviveTickResult(ReviveTickStatus.CHECKPOINT_HELD, current)
        }

        if (config.resetReviveProgressOnCancel || config.reviveProgressDecayPerSecond <= 0.0) {
            sessions.remove(targetId)
            return ReviveTickResult(ReviveTickStatus.CANCELLED, null, droppedFromProgress = current.progress)
        }

        val decayStep = config.reviveProgressDecayPerSecond / 20.0
        val decayedProgress = current.progress - decayStep
        return if (decayedProgress <= 1e-6) {
            sessions.remove(targetId)
            ReviveTickResult(ReviveTickStatus.CANCELLED, null, droppedFromProgress = current.progress)
        } else {
            val updated = current.copy(progress = decayedProgress)
            sessions[targetId] = updated
            ReviveTickResult(ReviveTickStatus.DECAYING, updated)
        }
    }

    fun clear() {
        sessions.clear()
    }

    companion object {
        /**
         * Computes total revive speed multiplier accounting for:
         * - Primary helper (`1.0`) + extra helpers (`extraHelperSpeedBonus`), each scaled by their `revive_speed_multiplier` attribute
         * - Target's `revived_speed_multiplier` attribute
         * - Additive main-hand time penalties from **both** every lifting helper AND the downed target
         *   (`+5%` normal item, `+10%` tool/weapon/shield) + cramped-area penalty (`+5%`).
         */
        fun computeEffectiveSpeedMultiplier(session: ReviveSession, config: ReviveConfigData): Double {
            val extraBonus = config.extraHelperSpeedBonus.coerceAtLeast(0.0)
            var helperContribution = 0.0
            var handTimePenaltySum = 0.0
            var liftingIndex = 0

            for (helperId in session.helperIds) {
                if (session.phaseForHelper(helperId) != HelperPhase.LIFTING) continue
                val base = if (liftingIndex == 0) 1.0 else extraBonus
                val attrMult = session.helperSpeedMultiplier(helperId)
                helperContribution += base * attrMult
                handTimePenaltySum += session.helperMainHandKind(helperId).penaltyFraction(config)
                liftingIndex++
            }
            for (s in 0 until session.simulatedHelperCount.coerceAtLeast(0)) {
                val base = if (liftingIndex == 0) 1.0 else extraBonus
                helperContribution += base
                liftingIndex++
            }
            if (helperContribution <= 0.0) return 0.0

            // Sum downed target's main-hand item/tool penalty + cramped penalty + small-helping-large scale penalty!
            handTimePenaltySum += session.targetMainHandKind.penaltyFraction(config)
            val crampedPenalty = if (session.crampedArea) config.crampedRevivePenalty.coerceIn(0.0, 2.0) else 0.0
            val scalePenalty = computeSessionScalePenalty(session, config)
            val totalTimeMultiplier = (1.0 + handTimePenaltySum + crampedPenalty + scalePenalty).coerceAtLeast(1.0)

            val targetMult = session.targetRevivedSpeedMultiplier.coerceIn(0.1, 5.0)
            return ((helperContribution * targetMult) / totalTimeMultiplier).coerceAtLeast(0.0)
        }

        /**
         * Computes the average small-helper-reviving-large-target time penalty across active lifting helpers
         * (zero when helpers are similar size or larger than the downed player).
         */
        fun computeSessionScalePenalty(session: ReviveSession, config: ReviveConfigData): Double {
            val liftingHelpers = session.helperIds.filter { session.phaseForHelper(it) == HelperPhase.LIFTING }
            val activeList = liftingHelpers.ifEmpty { session.helperIds }
            if (activeList.isEmpty()) return 0.0
            val avgScale = activeList.map { session.helperScale(it) }.average()
            return ScaleAwareMetrics.computeSmallHelpingLargePenalty(avgScale, session.targetScale, config)
        }

        /**
         * Computes exact added seconds from main-hand items/tools (helper + target), cramped space,
         * and small-helping-large scale difference for crisp HUD indicators during an active revive.
         */
        fun computePenaltyBreakdown(
            session: ReviveSession,
            targetStage: DownedStage,
            config: ReviveConfigData
        ): RevivePenaltyBreakdown {
            val baseSec = config.reviveDurationTicksFor(targetStage) / 20.0
            val extraBonus = config.extraHelperSpeedBonus.coerceAtLeast(0.0)
            var helperContribution = 0.0
            var handPenaltyFrac = 0.0
            var hasTool = false
            var hasNormal = false
            var liftingIndex = 0

            for (helperId in session.helperIds) {
                val kind = session.helperMainHandKind(helperId)
                if (kind == MainHandItemKind.TOOL_OR_WEAPON) hasTool = true
                if (kind == MainHandItemKind.NORMAL_ITEM) hasNormal = true
                if (session.phaseForHelper(helperId) == HelperPhase.LIFTING) {
                    val base = if (liftingIndex == 0) 1.0 else extraBonus
                    helperContribution += base * session.helperSpeedMultiplier(helperId)
                    handPenaltyFrac += kind.penaltyFraction(config)
                    liftingIndex++
                } else {
                    // Include approaching helper's hand in preview once they're part of the session
                    handPenaltyFrac += kind.penaltyFraction(config)
                }
            }
            for (s in 0 until session.simulatedHelperCount.coerceAtLeast(0)) {
                val base = if (liftingIndex == 0) 1.0 else extraBonus
                helperContribution += base
                liftingIndex++
            }

            if (session.targetMainHandKind == MainHandItemKind.TOOL_OR_WEAPON) hasTool = true
            if (session.targetMainHandKind == MainHandItemKind.NORMAL_ITEM) hasNormal = true
            handPenaltyFrac += session.targetMainHandKind.penaltyFraction(config)

            val crampedFrac = if (session.crampedArea) config.crampedRevivePenalty.coerceIn(0.0, 2.0) else 0.0
            val scaleFrac = computeSessionScalePenalty(session, config)
            val denom = (helperContribution.coerceAtLeast(1.0) * session.targetRevivedSpeedMultiplier.coerceIn(0.1, 5.0))
            val unpenalizedSec = baseSec / denom
            val handAddedSec = unpenalizedSec * handPenaltyFrac
            val crampedAddedSec = unpenalizedSec * crampedFrac
            val scaleAddedSec = unpenalizedSec * scaleFrac
            return RevivePenaltyBreakdown(
                baseSeconds = unpenalizedSec,
                handAddedSeconds = handAddedSec,
                crampedAddedSeconds = crampedAddedSec,
                scaleAddedSeconds = scaleAddedSec,
                hasToolPenalty = hasTool,
                hasNormalItemPenalty = hasNormal,
                effectiveTotalSeconds = unpenalizedSec + handAddedSec + crampedAddedSec + scaleAddedSec
            )
        }
    }
}
