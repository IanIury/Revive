package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import kotlin.math.sqrt

/**
 * Pure Kotlin result of downed water physics calculation for one tick.
 */
data class WaterMotionResult(
    val vx: Double,
    val vy: Double,
    val vz: Double,
    val isFloatingAtSurface: Boolean,
    val canInflateLifeVest: Boolean
) {
    companion object {
        val ZERO = WaterMotionResult(0.0, 0.0, 0.0, isFloatingAtSurface = false, canInflateLifeVest = false)
    }
}

/**
 * Pure Kotlin downed swimming & buoyancy controller (Phase 7.5A):
 * - **Inflated Life Vest (`hasLifeVestEquipped && lifeVestInflated`):** strong positive buoyancy bringing
 *   and keeping the player safely afloat at the water surface EVEN in `SEVERE` and with heavy armor!
 * - **`LIGHT` in water:**
 *   - `SUPINE`: `Space` ascends/floats, `Shift` sinks faster, slow horizontal backstroke drift.
 *   - `PRONE`: `Space` ascends, `Shift` descends, horizontal swimming at `lightProneSwimSpeedFactor` (default 70% of normal swim).
 * - **`MEDIUM` in water:** same controls with reduced horizontal speed & upward thrust (`mediumWaterSpeedFactor`).
 * - **`SEVERE` in water (without inflated vest):** unable to swim horizontally (`vx = vz = 0`). Heavy armor sinks faster;
 *   without armor in `SUPINE` when `severeSupinePartialBuoyancy = true`, sinking is greatly slowed / partially buoyant.
 */
object DownedWaterController {
    /** Approximate vanilla player horizontal swim speed in blocks/tick (tuned to overcome vanilla 0.8 water drag). */
    const val BASE_VANILLA_SWIM_SPEED: Double = 0.145

    fun canManuallyInflateLifeVest(
        stage: DownedStage,
        inWater: Boolean,
        hasLifeVestEquipped: Boolean,
        lifeVestInflated: Boolean
    ): Boolean = inWater && hasLifeVestEquipped && !lifeVestInflated &&
        (stage == DownedStage.LIGHT || stage == DownedStage.MEDIUM)

    fun shouldAutoInflateLifeVest(
        stage: DownedStage,
        inWater: Boolean,
        hasLifeVestEquipped: Boolean,
        lifeVestInflated: Boolean,
        config: ReviveConfigData
    ): Boolean = inWater && stage.isDowned && hasLifeVestEquipped && !lifeVestInflated && config.autoInflateLifeVestInWater

    fun maxHorizontalWaterSpeed(
        stage: DownedStage,
        posture: DownedPosture,
        config: ReviveConfigData,
        crawlSpeedMultiplier: Double = 1.0
    ): Double {
        val attrMult = crawlSpeedMultiplier.coerceIn(0.1, 3.0)
        return when (stage) {
            DownedStage.ALIVE -> BASE_VANILLA_SWIM_SPEED * 1.5
            DownedStage.SEVERE -> 0.0
            DownedStage.LIGHT -> when (posture) {
                DownedPosture.PRONE -> BASE_VANILLA_SWIM_SPEED * config.lightProneSwimSpeedFactor.coerceIn(0.3, 1.0) * attrMult
                DownedPosture.SUPINE -> BASE_VANILLA_SWIM_SPEED * 0.36 * attrMult
                DownedPosture.CRAMPED, DownedPosture.HALF_KNEELING -> BASE_VANILLA_SWIM_SPEED * 0.20 * attrMult
            }
            DownedStage.MEDIUM -> {
                val baseLight = when (posture) {
                    DownedPosture.PRONE -> BASE_VANILLA_SWIM_SPEED * config.lightProneSwimSpeedFactor.coerceIn(0.3, 1.0)
                    else -> BASE_VANILLA_SWIM_SPEED * 0.34
                }
                baseLight * config.mediumWaterSpeedFactor.coerceIn(0.1, 0.8) * attrMult
            }
        }
    }

    fun calculate(
        stage: DownedStage,
        posture: DownedPosture,
        bodyYaw: Double,
        desiredMoveX: Double,
        desiredMoveZ: Double,
        holdingUp: Boolean,
        holdingDown: Boolean,
        isSubmerged: Boolean,
        isAtWaterSurface: Boolean,
        armorPoints: Double,
        hasLifeVestEquipped: Boolean,
        lifeVestInflated: Boolean,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        crawlSpeedMultiplier: Double = 1.0
    ): WaterMotionResult {
        if (!stage.isDowned) return WaterMotionResult.ZERO

        val canInflate = canManuallyInflateLifeVest(stage, inWater = true, hasLifeVestEquipped, lifeVestInflated)
        val vestActive = hasLifeVestEquipped && lifeVestInflated

        // 1. Horizontal swimming velocity
        val maxHoriz = maxHorizontalWaterSpeed(stage, posture, config, crawlSpeedMultiplier)
        val inputLen = sqrt(desiredMoveX * desiredMoveX + desiredMoveZ * desiredMoveZ)
        val (vx, vz) = if (maxHoriz <= 0.0 || inputLen < 1e-4) {
            0.0 to 0.0
        } else {
            val nx = desiredMoveX / inputLen
            val nz = desiredMoveZ / inputLen
            if (posture == DownedPosture.SUPINE) {
                // Slow horizontal backstroke slightly biased along body axis
                val headDir = Vec3d.fromYawDegrees(bodyYaw)
                val headDot = nx * headDir.x + nz * headDir.z
                val scale = if (headDot >= 0.0) 1.0 else 0.65
                (nx * maxHoriz * scale) to (nz * maxHoriz * scale)
            } else {
                (nx * maxHoriz) to (nz * maxHoriz)
            }
        }

        // 2. Vertical buoyancy / swimming control
        if (vestActive) {
            // Inflated Life Vest overrides heavy armor and SEVERE unconsciousness to bring & hold player at surface!
            val vy = when {
                isAtWaterSurface -> 0.012
                isSubmerged -> 0.088
                else -> 0.042
            }
            return WaterMotionResult(
                vx = vx,
                vy = vy,
                vz = vz,
                isFloatingAtSurface = isAtWaterSurface,
                canInflateLifeVest = false
            )
        }

        val clampedArmor = armorPoints.coerceIn(0.0, 24.0)
        val armorSinkPenalty = (clampedArmor / 20.0) * 0.028

        val vy = when (stage) {
            DownedStage.LIGHT -> when {
                holdingUp -> {
                    val baseLift = if (posture == DownedPosture.PRONE) 0.098 else 0.088
                    val lift = (baseLift - armorSinkPenalty * 0.45).coerceAtLeast(0.048)
                    if (isAtWaterSurface) 0.022 else lift
                }
                holdingDown -> -(0.082 + armorSinkPenalty * 0.6)
                else -> {
                    // Neutral water drift: natural gentle float in LIGHT without heavy armor (never drags player down!)
                    if (clampedArmor <= 6.0 && (posture == DownedPosture.SUPINE || posture == DownedPosture.PRONE)) {
                        if (isAtWaterSurface) 0.008 else -0.004
                    } else {
                        -(0.014 + armorSinkPenalty * 0.5)
                    }
                }
            }

            DownedStage.MEDIUM -> {
                val medFactor = config.mediumWaterSpeedFactor.coerceIn(0.1, 0.8)
                when {
                    holdingUp -> {
                        val lift = (0.048 * medFactor + 0.012 - armorSinkPenalty * 0.55).coerceAtLeast(0.012)
                        if (isAtWaterSurface) 0.008 else lift
                    }
                    holdingDown -> -(0.072 + armorSinkPenalty * 0.65)
                    else -> -(0.020 + armorSinkPenalty * 0.65)
                }
            }

            DownedStage.SEVERE -> {
                // Unconscious: cannot swim! Heavy armor sinks firmly; unarmored SUPINE can partially float if configured.
                if (clampedArmor <= 0.5 && posture == DownedPosture.SUPINE && config.severeSupinePartialBuoyancy) {
                    if (isAtWaterSurface) 0.002 else -0.007
                } else {
                    -(0.036 + armorSinkPenalty * 1.15)
                }
            }

            DownedStage.ALIVE -> 0.0
        }

        val floatingSurface = isAtWaterSurface && vy >= -0.005
        return WaterMotionResult(
            vx = vx,
            vy = vy,
            vz = vz,
            isFloatingAtSurface = floatingSurface,
            canInflateLifeVest = canInflate
        )
    }
}
