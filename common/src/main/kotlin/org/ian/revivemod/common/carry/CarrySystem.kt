package org.ian.revivemod.common.carry

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedStage
import java.util.UUID
import kotlin.math.PI
import kotlin.math.sin

/**
 * Carry style for transporting downed players, offline bodies, and player corpses.
 */
enum class CarryMode(val serializedName: String) {
    /**
     * Princess / bridal carry across the chest:
     * - Allowed for ANY downed stage (`LIGHT`, `MEDIUM`, `SEVERE`) and corpses.
     * - Faster movement (can sprint), disables attacks & shield, slows carried bleedout timer (`0.6x`),
     *   supports crouched stabilization (`0.25x` timer + up to `-30%` next revive time).
     */
    PRINCESS_CARRY("princess_carry"),

    /**
     * Piggyback carry on the back:
     * - Allowed ONLY when the carried player is conscious (`LIGHT` or `MEDIUM`).
     * - Reduced walk speed (no sprint), allows carrier to attack, carried timer runs at `1.0x`.
     */
    PIGGYBACK("piggyback");

    fun opposite(): CarryMode = if (this == PRINCESS_CARRY) PIGGYBACK else PRINCESS_CARRY

    companion object {
        fun fromName(name: String): CarryMode? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

enum class CarryTargetKind(val serializedName: String) {
    ONLINE_PLAYER("online_player"),
    OFFLINE_BODY("offline_body"),
    CORPSE("corpse")
}

enum class CarrySevereOutcome {
    UNCHANGED,
    SWITCHED_TO_PRINCESS,
    DROPPED
}

data class CarriedWorldAnchor(
    val x: Double,
    val y: Double,
    val z: Double,
    val bodyYawDegrees: Double
)

/**
 * Local offset in the carrier's yaw-aligned coordinate frame (`+right`, `+up`, `+forward`) used for
 * coupled zero-lag rendering directly inside the carrier's `PoseStack` and for carried first-person head camera!
 */
data class CarryCoupledOffset(
    val right: Double,
    val up: Double,
    val forward: Double,
    val relativeYawDegrees: Double
)

/**
 * Summary returned when dropping a carried player, encoding tactical rescue rewards:
 * - Voluntary drop of `LIGHT` -> settles cleanly into `HALF_KNEELING` (`0.50`)
 * - Stabilize bonus (`0.0 .. 0.30`) -> speeds up next revive by up to `-30%`
 * - Co-op carry assist progress (`0.0 .. 0.50`) -> preserved on next revive (or `HALF_KNEELING` for `LIGHT`)
 */
data class CarryDropResult(
    val session: CarrySession,
    val voluntary: Boolean,
    val shouldEnterHalfKneeling: Boolean,
    val preservedReviveProgress: Double,
    val stabilizeReviveDiscount: Double
)

/**
 * Active carry pairing between a live carrier and a downed player, offline body, or corpse.
 */
data class CarrySession(
    val carrierId: UUID,
    val carriedId: UUID,
    val targetKind: CarryTargetKind,
    val mode: CarryMode,
    val previousMode: CarryMode = mode,
    val pickupProgress: Double = 0.0,
    val pickupDurationTicks: Int = CarryManager.DEFAULT_PICKUP_DURATION_TICKS,
    val swapProgress: Double = 1.0,
    val swapDurationTicks: Int = CarryManager.DEFAULT_SWAP_DURATION_TICKS,
    val startedAtTick: Long = 0L,
    val stabilizing: Boolean = false,
    val stabilizeBonus: Double = 0.0,
    val coopHelperId: UUID? = null,
    val coopAssistProgress: Double = 0.0
) {
    val isPickingUp: Boolean get() = pickupProgress < 1.0 - 1e-5
    val isSwapping: Boolean get() = swapProgress < 1.0 - 1e-5
}

/**
 * Pure Kotlin manager for all active carry sessions (`PRINCESS_CARRY` & `PIGGYBACK`),
 * pickup/swap animations, crouched stabilization, 2nd-player cooperative assist on the move,
 * offline/online session transfer, transition rules on `SEVERE` escalation, and coupled anchor math.
 */
class CarryManager {
    private val byCarrier = LinkedHashMap<UUID, CarrySession>()
    private val byCarried = LinkedHashMap<UUID, CarrySession>()

    fun getByCarrier(carrierId: UUID): CarrySession? = byCarrier[carrierId]

    fun getByCarried(carriedId: UUID): CarrySession? = byCarried[carriedId]

    fun isCarrying(carrierId: UUID): Boolean = byCarrier.containsKey(carrierId)

    fun isBeingCarried(carriedId: UUID): Boolean = byCarried.containsKey(carriedId)

    fun allSessions(): List<CarrySession> = byCarrier.values.toList()

    fun canStartCarry(
        carrierId: UUID,
        carriedId: UUID,
        targetKind: CarryTargetKind,
        targetStage: DownedStage,
        desiredMode: CarryMode,
        config: ReviveConfigData,
        carrierScale: Double = 1.0,
        carriedScale: Double = 1.0
    ): Boolean {
        if (!config.enableCarrySystem) return false
        if (carrierId == carriedId) return false
        if (isCarrying(carrierId) || isBeingCarried(carrierId)) return false
        if (isCarrying(carriedId) || isBeingCarried(carriedId)) return false
        if (targetKind != CarryTargetKind.CORPSE && !targetStage.isDowned) return false
        if (desiredMode == CarryMode.PIGGYBACK && !isConsciousForPiggyback(targetKind, targetStage)) return false
        if (!ScaleAwareMetrics.canCarryByScale(carrierScale, carriedScale, config)) return false
        return true
    }

    fun startCarry(
        carrierId: UUID,
        carriedId: UUID,
        targetKind: CarryTargetKind,
        targetStage: DownedStage,
        desiredMode: CarryMode = CarryMode.PRINCESS_CARRY,
        currentTick: Long = 0L,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        instantPickup: Boolean = false,
        carrierScale: Double = 1.0,
        carriedScale: Double = 1.0
    ): CarrySession? {
        if (!config.enableCarrySystem) return null
        val resolvedMode = if (desiredMode == CarryMode.PIGGYBACK && !isConsciousForPiggyback(targetKind, targetStage)) {
            CarryMode.PRINCESS_CARRY
        } else {
            desiredMode
        }
        if (!canStartCarry(carrierId, carriedId, targetKind, targetStage, resolvedMode, config, carrierScale, carriedScale)) {
            return null
        }
        val session = CarrySession(
            carrierId = carrierId,
            carriedId = carriedId,
            targetKind = targetKind,
            mode = resolvedMode,
            previousMode = resolvedMode,
            pickupProgress = if (instantPickup) 1.0 else 0.0,
            pickupDurationTicks = DEFAULT_PICKUP_DURATION_TICKS,
            swapProgress = 1.0,
            swapDurationTicks = DEFAULT_SWAP_DURATION_TICKS,
            startedAtTick = currentTick
        )
        byCarrier[carrierId] = session
        byCarried[carriedId] = session
        return session
    }

    /**
     * Toggles `PRINCESS_CARRY <-> PIGGYBACK` with smooth animated shoulder-arc swap (`swapProgress: 0.0 -> 1.0`).
     * Switching to `PIGGYBACK` is permitted ONLY when the carried player is conscious (`LIGHT` or `MEDIUM`).
     */
    fun requestSwapMode(
        carrierId: UUID,
        currentTargetStage: DownedStage,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): CarrySession? {
        val current = byCarrier[carrierId] ?: return null
        if (!config.enableCarrySystem || current.isSwapping || current.isPickingUp) return null
        val nextMode = current.mode.opposite()
        if (nextMode == CarryMode.PIGGYBACK && !isConsciousForPiggyback(current.targetKind, currentTargetStage)) {
            return null
        }
        val updated = current.copy(
            previousMode = current.mode,
            mode = nextMode,
            swapProgress = 0.0,
            swapDurationTicks = DEFAULT_SWAP_DURATION_TICKS,
            stabilizing = false
        )
        byCarrier[carrierId] = updated
        byCarried[updated.carriedId] = updated
        return updated
    }

    /**
     * Updates crouched stabilization (`PRINCESS_CARRY` + Shift + Right-Click) for [carrierId].
     */
    fun setStabilizing(
        carrierId: UUID,
        active: Boolean,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): CarrySession? {
        val current = byCarrier[carrierId] ?: return null
        val allowed = active &&
            config.enableCarryStabilize &&
            current.mode == CarryMode.PRINCESS_CARRY &&
            current.targetKind != CarryTargetKind.CORPSE &&
            !current.isPickingUp &&
            !current.isSwapping
        if (current.stabilizing == allowed) return current
        val updated = current.copy(stabilizing = allowed)
        byCarrier[carrierId] = updated
        byCarried[updated.carriedId] = updated
        return updated
    }

    /**
     * Updates 2nd-player cooperative assist on the move for the session carrying [carriedId].
     */
    fun setCoopHelper(
        carriedId: UUID,
        helperId: UUID?,
        targetStage: DownedStage,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): CarrySession? {
        val current = byCarried[carriedId] ?: return null
        val validHelper = if (helperId != null &&
            config.enableCoopCarryAssist &&
            helperId != current.carrierId &&
            helperId != current.carriedId &&
            current.targetKind != CarryTargetKind.CORPSE &&
            (targetStage == DownedStage.LIGHT || targetStage == DownedStage.MEDIUM)
        ) {
            helperId
        } else {
            null
        }
        if (current.coopHelperId == validHelper) return current
        val updated = current.copy(coopHelperId = validHelper)
        byCarrier[updated.carrierId] = updated
        byCarried[carriedId] = updated
        return updated
    }

    /**
     * Seamlessly transfers the carried target of an active session between `ONLINE_PLAYER` and `OFFLINE_BODY`
     * on player logout/login WITHOUT dropping the body!
     */
    fun transferCarriedTarget(
        oldCarriedId: UUID,
        newCarriedId: UUID,
        newTargetKind: CarryTargetKind
    ): CarrySession? {
        val existing = byCarried.remove(oldCarriedId) ?: return null
        val transferred = existing.copy(
            carriedId = newCarriedId,
            targetKind = newTargetKind,
            pickupProgress = 1.0
        )
        byCarrier[transferred.carrierId] = transferred
        byCarried[newCarriedId] = transferred
        return transferred
    }

    /**
     * Handles a carried player escalating to `SEVERE` (unconscious) while being carried:
     * - If in `PIGGYBACK`: automatically switches to `PRINCESS_CARRY` (if `carryAutoSwitchToPrincessOnSevere == true`),
     *   or safely drops the carried player to the ground (`DROPPED`).
     * - If already in `PRINCESS_CARRY`: clears any `LIGHT`/`MEDIUM` co-op assist helper and continues carrying.
     */
    fun onCarriedEscalatedToSevere(
        carriedId: UUID,
        config: ReviveConfigData
    ): Pair<CarrySevereOutcome, CarrySession?> {
        val current = byCarried[carriedId] ?: return CarrySevereOutcome.UNCHANGED to null
        if (current.mode != CarryMode.PIGGYBACK) {
            val cleaned = current.copy(coopHelperId = null)
            byCarrier[cleaned.carrierId] = cleaned
            byCarried[carriedId] = cleaned
            return CarrySevereOutcome.UNCHANGED to cleaned
        }
        return if (config.carryAutoSwitchToPrincessOnSevere) {
            val switched = current.copy(
                previousMode = CarryMode.PIGGYBACK,
                mode = CarryMode.PRINCESS_CARRY,
                swapProgress = 0.0,
                swapDurationTicks = DEFAULT_SWAP_DURATION_TICKS,
                coopHelperId = null
            )
            byCarrier[switched.carrierId] = switched
            byCarried[carriedId] = switched
            CarrySevereOutcome.SWITCHED_TO_PRINCESS to switched
        } else {
            dropByCarried(carriedId)
            CarrySevereOutcome.DROPPED to null
        }
    }

    /**
     * Advances pickup, swap, stabilization bonus, and cooperative assist progress by 1 server tick.
     * Returns all sessions whose synced visual/tactical state changed this tick.
     */
    fun tickSessions(config: ReviveConfigData = ReviveConfigData.DEFAULT): List<CarrySession> {
        val changed = mutableListOf<CarrySession>()
        for ((carrierId, session) in byCarrier) {
            var next = session
            var dirty = false

            if (next.isPickingUp) {
                val step = 1.0 / next.pickupDurationTicks.coerceAtLeast(1).toDouble()
                next = next.copy(pickupProgress = (next.pickupProgress + step).coerceAtMost(1.0))
                dirty = true
            }

            if (next.isSwapping) {
                val step = 1.0 / next.swapDurationTicks.coerceAtLeast(1).toDouble()
                next = next.copy(swapProgress = (next.swapProgress + step).coerceAtMost(1.0))
                dirty = true
            }

            if (next.stabilizing && config.enableCarryStabilize && next.mode == CarryMode.PRINCESS_CARRY) {
                val maxBonus = config.carryStabilizeMaxReviveSpeedBonus.coerceIn(0.0, 0.75)
                if (next.stabilizeBonus < maxBonus) {
                    // Reaches max stabilization bonus (~30%) over 100 ticks (~5 seconds)
                    val gain = maxBonus / STABILIZE_FULL_TICKS.toDouble()
                    next = next.copy(stabilizeBonus = (next.stabilizeBonus + gain).coerceAtMost(maxBonus))
                    dirty = true
                }
            }

            if (next.coopHelperId != null && config.enableCoopCarryAssist && next.targetKind != CarryTargetKind.CORPSE) {
                val maxProg = config.coopCarryAssistMaxProgress.coerceIn(0.0, 0.90)
                if (next.coopAssistProgress < maxProg) {
                    // Reaches 50% checkpoint over ~60 ticks (~3 seconds) while moving!
                    val gain = maxProg / COOP_ASSIST_FULL_TICKS.toDouble()
                    next = next.copy(coopAssistProgress = (next.coopAssistProgress + gain).coerceAtMost(maxProg))
                    dirty = true
                }
            }

            if (dirty) {
                byCarrier[carrierId] = next
                byCarried[next.carriedId] = next
                changed.add(next)
            }
        }
        return changed
    }

    /** Backwards-compatible alias for ticking swap/pickup animations. */
    fun tickSwaps(): List<CarrySession> = tickSessions(ReviveConfigData.DEFAULT)

    fun dropByCarrier(carrierId: UUID): CarrySession? {
        val removed = byCarrier.remove(carrierId) ?: return null
        byCarried.remove(removed.carriedId)
        return removed
    }

    /**
     * Drops a carried target and computes tactical rescue rewards (e.g. voluntary `LIGHT` drop -> `HALF_KNEELING`,
     * co-op assist progress preservation, and stabilization revive speed discount).
     */
    fun dropByCarrierWithResult(
        carrierId: UUID,
        targetStage: DownedStage,
        voluntary: Boolean,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): CarryDropResult? {
        val removed = dropByCarrier(carrierId) ?: return null
        val enterHalfKneeling = removed.targetKind != CarryTargetKind.CORPSE &&
            targetStage == DownedStage.LIGHT &&
            ((voluntary && config.dropLightCarryIntoHalfKneeling) ||
                removed.coopAssistProgress >= config.halfKneelingCheckpointProgress - 1e-4)

        val preservedProgress = when {
            removed.targetKind == CarryTargetKind.CORPSE -> 0.0
            enterHalfKneeling -> maxOf(config.halfKneelingCheckpointProgress, removed.coopAssistProgress).coerceIn(0.0, 0.95)
            else -> removed.coopAssistProgress.coerceIn(0.0, config.coopCarryAssistMaxProgress)
        }
        val discount = if (removed.targetKind == CarryTargetKind.CORPSE) 0.0 else removed.stabilizeBonus.coerceIn(0.0, 0.75)

        return CarryDropResult(
            session = removed,
            voluntary = voluntary,
            shouldEnterHalfKneeling = enterHalfKneeling,
            preservedReviveProgress = preservedProgress,
            stabilizeReviveDiscount = discount
        )
    }

    fun dropByCarried(carriedId: UUID): CarrySession? {
        val removed = byCarried.remove(carriedId) ?: return null
        byCarrier.remove(removed.carrierId)
        return removed
    }

    fun clear() {
        byCarrier.clear()
        byCarried.clear()
    }

    companion object {
        const val DEFAULT_PICKUP_DURATION_TICKS: Int = 14
        const val DEFAULT_SWAP_DURATION_TICKS: Int = 14
        const val STABILIZE_FULL_TICKS: Int = 100
        const val COOP_ASSIST_FULL_TICKS: Int = 60

        fun isConsciousForPiggyback(kind: CarryTargetKind, stage: DownedStage): Boolean =
            kind != CarryTargetKind.CORPSE && (stage == DownedStage.LIGHT || stage == DownedStage.MEDIUM)

        fun carrierSpeedMultiplier(mode: CarryMode, config: ReviveConfigData, stabilizing: Boolean = false): Double {
            if (stabilizing && mode == CarryMode.PRINCESS_CARRY && config.enableCarryStabilize) {
                return (config.carryPrincessSpeedMultiplier * 0.45).coerceIn(0.2, 0.6)
            }
            return when (mode) {
                CarryMode.PRINCESS_CARRY -> config.carryPrincessSpeedMultiplier.coerceIn(0.2, 1.2)
                CarryMode.PIGGYBACK -> config.carryPiggybackSpeedMultiplier.coerceIn(0.2, 1.2)
            }
        }

        fun canCarrierSprint(mode: CarryMode, config: ReviveConfigData, stabilizing: Boolean = false): Boolean = when {
            stabilizing -> false
            mode == CarryMode.PRINCESS_CARRY -> config.carryPrincessAllowSprint
            else -> false
        }

        fun canCarrierAttack(mode: CarryMode, config: ReviveConfigData): Boolean = when (mode) {
            CarryMode.PRINCESS_CARRY -> false
            CarryMode.PIGGYBACK -> config.carryPiggybackAllowAttack
        }

        fun canCarrierUseShield(mode: CarryMode, config: ReviveConfigData): Boolean = when (mode) {
            CarryMode.PRINCESS_CARRY -> false
            CarryMode.PIGGYBACK -> config.carryPiggybackAllowAttack
        }

        fun carriedTimerRateMultiplier(
            mode: CarryMode,
            config: ReviveConfigData,
            stabilizing: Boolean = false,
            coopAssisted: Boolean = false
        ): Double {
            val base = when (mode) {
                CarryMode.PRINCESS_CARRY -> config.carryPrincessTimerMultiplier.coerceIn(0.15, 1.5)
                CarryMode.PIGGYBACK -> 1.0
            }
            val stabMult = if (stabilizing && mode == CarryMode.PRINCESS_CARRY && config.enableCarryStabilize) {
                config.carryStabilizeTimerMultiplier.coerceIn(0.15, 1.0)
            } else {
                base
            }
            return if (coopAssisted && config.enableCoopCarryAssist) {
                minOf(stabMult, 0.20)
            } else {
                stabMult
            }
        }

        fun shouldDropOnCarrierDamage(damageAmount: Double, config: ReviveConfigData): Boolean {
            val threshold = config.dropCarryOnHeavyDamageThreshold
            return threshold > 0.0 && damageAmount >= threshold
        }

        /**
         * Computes the exact scale-aware coupled local offset `(right, up, forward, relativeYawDegrees)` inside
         * the carrier's yaw-aligned `PoseStack`:
         * - **`PRINCESS_CARRY` (Phase 5.9 FK-exact):** `up = 1.06 * carrierScale + 0.12 * carriedScale`,
         *   `forward = 0.24 * carrierScale + 0.10 * carriedScale` — places the carried player's back/shoulders
         *   and posterior thighs/knees cleanly **ON TOP** of the carrier's lowered horizontal forearms
         *   (carrier hands remain underneath the back, never poking above the belly!).
         * - **`PIGGYBACK`:** nestled snugly on carrier's back scaled by both carrier & carried scale.
         * - **`pickupProgress` (`0 -> 1`):** rises smoothly from ground up into the cradle.
         * - **`swapProgress` (`0 -> 1`):** glides smoothly around carrier's right shoulder with zero torso clipping.
         */
        fun computeCoupledLocalOffset(
            mode: CarryMode,
            previousMode: CarryMode = mode,
            pickupProgress: Double = 1.0,
            swapProgress: Double = 1.0,
            carrierScale: Double = 1.0,
            carriedScale: Double = 1.0
        ): CarryCoupledOffset = CarryOffsetCalculator.computeCoupledLocalOffset(
            mode = mode,
            previousMode = previousMode,
            pickupProgress = pickupProgress,
            swapProgress = swapProgress,
            carrierScale = carrierScale,
            carriedScale = carriedScale
        )

        /**
         * Computes the smooth world-space anchor for server logic & hitbox placement using the exact
         * same scale-aware coupled geometry as the renderer.
         */
        fun computeCarriedAnchor(
            carrierX: Double,
            carrierY: Double,
            carrierZ: Double,
            carrierYawDegrees: Double,
            mode: CarryMode,
            previousMode: CarryMode = mode,
            swapProgress: Double = 1.0,
            pickupProgress: Double = 1.0,
            carrierScale: Double = 1.0,
            carriedScale: Double = 1.0
        ): CarriedWorldAnchor {
            val local = computeCoupledLocalOffset(mode, previousMode, pickupProgress, swapProgress, carrierScale, carriedScale)
            val forward = Vec3d.fromYawDegrees(carrierYawDegrees)
            val right = forward.horizontalRight()

            return CarriedWorldAnchor(
                x = carrierX + forward.x * local.forward + right.x * local.right,
                y = carrierY + local.up,
                z = carrierZ + forward.z * local.forward + right.z * local.right,
                bodyYawDegrees = Vec3d.normalizeYawDegrees(carrierYawDegrees + local.relativeYawDegrees)
            )
        }

        /**
         * Computes the exact scale-aware world-space head position for the carried player's free first-person camera,
         * derived directly from the carrier's interpolated coordinates and yaw (zero flicker!).
         */
        fun computeCarriedHeadWorldPosition(
            carrierX: Double,
            carrierY: Double,
            carrierZ: Double,
            carrierYawDegrees: Double,
            mode: CarryMode,
            previousMode: CarryMode = mode,
            pickupProgress: Double = 1.0,
            swapProgress: Double = 1.0,
            carrierScale: Double = 1.0,
            carriedScale: Double = 1.0
        ): Vec3d {
            val cScale = carrierScale.coerceAtLeast(ScaleAwareMetrics.ABSOLUTE_MIN_SAFE_SCALE)
            val tScale = carriedScale.coerceAtLeast(ScaleAwareMetrics.ABSOLUTE_MIN_SAFE_SCALE)
            val local = computeCoupledLocalOffset(mode, previousMode, pickupProgress, swapProgress, cScale, tScale)
            val forward = Vec3d.fromYawDegrees(carrierYawDegrees)
            val right = forward.horizontalRight()

            // FK-exact rendered eye positions:
            // - PRINCESS_CARRY: local.up (~1.18) + 0.22 = ~1.40 (right at carried head eyes beside carrier's chest)
            // - PIGGYBACK: local.up (~0.62) + 1.32 = ~1.94 (above carrier's head), shifted forward (+0.24)
            //   to sit squarely over the carried player's neck/head pivot (not behind their back!)
            fun headLocalFor(m: CarryMode): Triple<Double, Double, Double> = when (m) {
                CarryMode.PRINCESS_CARRY -> Triple(0.56 * tScale, 0.22 * tScale, 0.04 * tScale)
                CarryMode.PIGGYBACK -> Triple(0.0, 1.32 * tScale, 0.24 * tScale)
            }

            val targetHead = headLocalFor(mode)
            val swapT = swapProgress.coerceIn(0.0, 1.0)
            val (headRightOffset, headUpOffset, headForwardOffset) = if (mode != previousMode && swapT < 0.999) {
                val prevHead = headLocalFor(previousMode)
                val smooth = swapT * swapT * (3.0 - 2.0 * swapT)
                Triple(
                    prevHead.first + (targetHead.first - prevHead.first) * smooth,
                    prevHead.second + (targetHead.second - prevHead.second) * smooth,
                    prevHead.third + (targetHead.third - prevHead.third) * smooth
                )
            } else {
                val pickT = pickupProgress.coerceIn(0.0, 1.0)
                if (pickT < 0.999) {
                    val smoothPick = pickT * pickT * (3.0 - 2.0 * pickT)
                    Triple(
                        targetHead.first * smoothPick,
                        0.32 * tScale + (targetHead.second - 0.32 * tScale) * smoothPick,
                        targetHead.third * smoothPick
                    )
                } else {
                    targetHead
                }
            }

            val totalRight = local.right + headRightOffset
            val totalUp = local.up + headUpOffset
            val totalForward = local.forward + headForwardOffset

            return Vec3d(
                x = carrierX + forward.x * totalForward + right.x * totalRight,
                y = carrierY + totalUp,
                z = carrierZ + forward.z * totalForward + right.z * totalRight
            )
        }
    }
}

/**
 * Pure Kotlin scale-aware carry offset calculator for `PRINCESS_CARRY` and `PIGGYBACK` across `0.5..2.0` scales.
 */
object CarryOffsetCalculator {
    fun computeCoupledLocalOffset(
        mode: CarryMode,
        previousMode: CarryMode = mode,
        pickupProgress: Double = 1.0,
        swapProgress: Double = 1.0,
        carrierScale: Double = 1.0,
        carriedScale: Double = 1.0
    ): CarryCoupledOffset {
        val cScale = ScaleAwareMetrics.clampScale(carrierScale)
        val tScale = ScaleAwareMetrics.clampScale(carriedScale)
        val avgScale = (cScale + tScale) * 0.5

        fun settledFor(m: CarryMode): CarryCoupledOffset = when (m) {
            // Phase 5.9 FK-verified: carrier forearm center sits at ~0.985*cScale (top ~1.09*cScale),
            // while carried torso underside sits at up - 0.117*tScale = 1.06*cScale + 0.003*tScale ->
            // carried back & thighs rest squarely ON TOP of carrier's lowered forearms across ALL scales!
            CarryMode.PRINCESS_CARRY -> CarryCoupledOffset(
                right = 0.02 * cScale,
                up = 1.06 * cScale + 0.12 * tScale,
                forward = 0.26 * cScale + 0.12 * tScale,
                relativeYawDegrees = 90.0
            )
            CarryMode.PIGGYBACK -> CarryCoupledOffset(
                right = 0.0,
                up = (0.72 * cScale - 0.10 * tScale).coerceAtLeast(0.25 * cScale),
                forward = -(0.24 * cScale + 0.14 * tScale),
                relativeYawDegrees = 0.0
            )
        }

        // 1. Active pickup from ground (0 -> 1)
        val pickT = pickupProgress.coerceIn(0.0, 1.0)
        if (pickT < 0.999) {
            val target = settledFor(mode)
            val ground = CarryCoupledOffset(
                right = target.right,
                up = 0.06 * tScale,
                forward = 0.72 * avgScale,
                relativeYawDegrees = target.relativeYawDegrees
            )
            val liftPhase = ((pickT - 0.30) / 0.70).coerceIn(0.0, 1.0)
            val smoothLift = liftPhase * liftPhase * (3.0 - 2.0 * liftPhase)
            return CarryCoupledOffset(
                right = ground.right + (target.right - ground.right) * smoothLift,
                up = ground.up + (target.up - ground.up) * smoothLift,
                forward = ground.forward + (target.forward - ground.forward) * smoothLift,
                relativeYawDegrees = target.relativeYawDegrees
            )
        }

        // 2. Active Chest <-> Back shoulder-arc swap (0 -> 1)
        val swapT = swapProgress.coerceIn(0.0, 1.0)
        if (mode == previousMode || swapT >= 0.999) {
            return settledFor(mode)
        }
        val a0 = settledFor(previousMode)
        val a1 = settledFor(mode)
        val smooth = swapT * swapT * (3.0 - 2.0 * swapT)
        val arc = sin(smooth * PI)
        val yawDiff = Vec3d.normalizeYawDegrees(a1.relativeYawDegrees - a0.relativeYawDegrees)

        return CarryCoupledOffset(
            right = a0.right + (a1.right - a0.right) * smooth + arc * 0.44 * avgScale,
            up = a0.up + (a1.up - a0.up) * smooth + arc * 0.24 * cScale,
            forward = a0.forward + (a1.forward - a0.forward) * smooth,
            relativeYawDegrees = Vec3d.normalizeYawDegrees(a0.relativeYawDegrees + yawDiff * smooth)
        )
    }
}
