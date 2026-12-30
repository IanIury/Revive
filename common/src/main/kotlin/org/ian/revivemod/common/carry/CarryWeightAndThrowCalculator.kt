package org.ian.revivemod.common.carry

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import kotlin.math.sqrt

/**
 * Pure Kotlin physics & balance calculator for:
 * - Effective carry weight (`revivemod:body_weight` + optional equipped armor weight)
 * - Carrier movement speed scaling with Strength (`DAMAGE_BOOST`) & Weakness (`WEAKNESS`)
 * - Charged carry throw (`Shift + Hold C`) velocity vector scaled by charge, weight, Strength, and Weakness
 */
object CarryWeightAndThrowCalculator {
    const val BASE_BODY_WEIGHT: Double = 1.0
    const val MIN_BODY_WEIGHT: Double = 0.3
    const val MAX_BODY_WEIGHT: Double = 3.0
    const val THROW_FULL_CHARGE_TICKS: Int = 24 // 1.2s at 20 TPS

    fun computeEffectiveWeight(
        baseBodyWeight: Double,
        armorPoints: Double,
        config: ReviveConfigData
    ): Double {
        val clampedBase = baseBodyWeight.coerceIn(MIN_BODY_WEIGHT, MAX_BODY_WEIGHT)
        val armorBonus = if (config.armorAddsCarryWeight) {
            armorPoints.coerceIn(0.0, 30.0) * config.armorWeightPerPoint.coerceIn(0.0, 0.25)
        } else {
            0.0
        }
        return (clampedBase + armorBonus).coerceIn(MIN_BODY_WEIGHT, 4.5)
    }

    /**
     * Computes carrier horizontal speed multiplier taking into account:
     * - Base mode speed (`PRINCESS_CARRY` / `PIGGYBACK` / stabilizing)
     * - Carried target's [carriedWeight] (`1.0` = neutral; heavier slows down, lighter slightly speeds up)
     * - Carrier's `strengthLevel` (`0` = none, `1` = Strength I, `2` = Strength II...) reducing weight penalty
     * - Carrier's `weaknessLevel` (`0` = none, `1` = Weakness I...) increasing weight penalty
     */
    fun computeCarrierSpeedMultiplier(
        mode: CarryMode,
        carriedWeight: Double,
        strengthLevel: Int = 0,
        weaknessLevel: Int = 0,
        stabilizing: Boolean = false,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        carrierHasRescueHarness: Boolean = false
    ): Double {
        val base = CarryManager.carrierSpeedMultiplier(mode, config, stabilizing)
        val rawW = carriedWeight.coerceIn(MIN_BODY_WEIGHT, 4.5)
        // Phase 7.5A: Rescue Harness distributes load cleanly, cutting excess body_weight penalty by 50%!
        val w = if (carrierHasRescueHarness && rawW > 1.0) {
            1.0 + (rawW - 1.0) * 0.50
        } else {
            rawW
        }
        val str = strengthLevel.coerceAtLeast(0)
        val weak = weaknessLevel.coerceAtLeast(0)

        val weightFactor = if (w >= 1.0) {
            val excess = w - 1.0
            val strengthMitigation = (1.0 - str * 0.28).coerceAtLeast(0.20)
            val weaknessAmplifier = 1.0 + weak * 0.35
            val penalty = excess * 0.24 * strengthMitigation * weaknessAmplifier
            (1.0 - penalty).coerceIn(0.38, 1.0)
        } else {
            val lightness = 1.0 - w
            val boost = lightness * 0.16 * (1.0 + str * 0.10) / (1.0 + weak * 0.25)
            (1.0 + boost).coerceIn(1.0, 1.15)
        }

        // Direct weakness fatigue even at neutral 1.0 weight; mild strength comfort bonus
        val effectAdjust = (1.0 + str * 0.04 - weak * 0.08).coerceIn(0.65, 1.20)
        return (base * weightFactor * effectAdjust).coerceIn(0.25, 1.25)
    }

    /**
     * Computes the 3D launch velocity vector when throwing a carried player or corpse on `Shift + Release C`.
     * - Scales smoothly with [charge] (`0.0 .. 1.0`)
     * - Scales inversely with [carriedWeight]
     * - Amplified by carrier's [strengthLevel] and dampened by [weaknessLevel]
     */
    fun computeThrowVelocity(
        lookDirection: Vec3d,
        charge: Double,
        carriedWeight: Double,
        strengthLevel: Int = 0,
        weaknessLevel: Int = 0,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        carrierHasRescueHarness: Boolean = false
    ): Vec3d {
        val c = charge.coerceIn(0.0, 1.0)
        val easedCharge = 1.0 - (1.0 - c) * (1.0 - c) // easeOutQuad
        val rawW = carriedWeight.coerceIn(MIN_BODY_WEIGHT, 4.5)
        val w = if (carrierHasRescueHarness && rawW > 1.0) 1.0 + (rawW - 1.0) * 0.55 else rawW
        val str = strengthLevel.coerceAtLeast(0)
        val weak = weaknessLevel.coerceAtLeast(0)

        val strengthMult = 1.0 + str * 0.25
        val weaknessDiv = 1.0 + weak * 0.28
        val weightDiv = 0.55 + 0.45 * w // 1.0 -> 1.0, 2.0 -> 1.45, 0.5 -> 0.775
        val power = config.carryThrowBasePower.coerceIn(0.2, 2.5) *
            (0.42 + 0.58 * easedCharge) *
            (strengthMult / (weaknessDiv * weightDiv))

        val horizLen = sqrt(lookDirection.x * lookDirection.x + lookDirection.z * lookDirection.z)
        val dirX = if (horizLen > 1e-4) lookDirection.x / horizLen else 0.0
        val dirZ = if (horizLen > 1e-4) lookDirection.z / horizLen else 1.0

        val horizImpulse = (power * 0.92).coerceIn(0.18, 1.85)
        val pitchLift = lookDirection.y.coerceIn(-0.15, 0.70) * 0.42
        val vertImpulse = ((0.26 + 0.30 * easedCharge + pitchLift) * (strengthMult / (weaknessDiv * weightDiv)))
            .coerceIn(0.16, 0.95)

        return Vec3d(dirX * horizImpulse, vertImpulse, dirZ * horizImpulse)
    }

    /** Computes charge fraction (`0.0 .. 1.0`) from held ticks. */
    fun chargeFraction(heldTicks: Int): Double =
        (heldTicks.coerceAtLeast(0).toDouble() / THROW_FULL_CHARGE_TICKS.toDouble()).coerceIn(0.0, 1.0)
}
