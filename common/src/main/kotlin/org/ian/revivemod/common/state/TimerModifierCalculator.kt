package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData

/**
 * Breakdown of active timer speed/slow-down modifiers for a downed player.
 */
data class TimerRateResult(
    val paused: Boolean,
    val tickRate: Double,
    val totalReduction: Double,
    val stationaryActive: Boolean,
    val fullHealthActive: Boolean,
    val fullFoodActive: Boolean,
    val attributeBonus: Double
) {
    val hasActiveReduction: Boolean
        get() = !paused && totalReduction > 1e-4
}

/**
 * Pure Kotlin calculator for downed bleedout timer speed, pause while being revived,
 * survival bonuses (stationary, full stage health, full hunger), and `downed_timer_resistance`.
 *
 * Safe continuous formula (Phase 4.98):
 * - `effectiveResistance = clamp(attributeResistance, -2.0, 0.85)`
 * - `timerSpeedMultiplier = clamp(1.0 - effectiveResistance, 0.15, 3.0)`
 * - Positive values slow the timer down to a safe `0.15x` floor (NEVER freezes at `0.0x`!).
 * - Negative values speed up bleedout cleanly up to `3.0x` (`-0.5 -> 1.5x`, `-1.0 -> 2.0x`).
 */
object TimerModifierCalculator {
    const val MIN_ATTRIBUTE_RESISTANCE: Double = -2.0
    const val MAX_ATTRIBUTE_RESISTANCE: Double = 0.85
    const val MIN_TIMER_SPEED: Double = 0.15
    const val MAX_TIMER_SPEED: Double = 3.0

    /** Pure attribute speed multiplier without survival bonuses (`clamp(1 - clamp(res, -2.0, 0.85), 0.15, 3.0)`). */
    fun computeAttributeSpeedMultiplier(attributeResistance: Double): Double {
        val effective = attributeResistance.coerceIn(MIN_ATTRIBUTE_RESISTANCE, MAX_ATTRIBUTE_RESISTANCE)
        return (1.0 - effective).coerceIn(MIN_TIMER_SPEED, MAX_TIMER_SPEED)
    }

    fun calculate(
        isBeingRevived: Boolean,
        isStationary: Boolean,
        hasFullStageHealth: Boolean,
        hasFullFood: Boolean,
        attributeResistance: Double,
        config: ReviveConfigData,
        carryTimerMultiplier: Double = 1.0
    ): TimerRateResult {
        if (isBeingRevived) {
            return TimerRateResult(
                paused = true,
                tickRate = 0.0,
                totalReduction = 1.0,
                stationaryActive = false,
                fullHealthActive = false,
                fullFoodActive = false,
                attributeBonus = 0.0
            )
        }

        val statBonus = if (isStationary) config.stationaryTimerReduction.coerceIn(0.0, 0.85) else 0.0
        val healthBonus = if (hasFullStageHealth) config.fullHealthTimerReduction.coerceIn(0.0, 0.85) else 0.0
        val foodBonus = if (hasFullFood) config.fullFoodTimerReduction.coerceIn(0.0, 0.85) else 0.0
        val effectiveResistance = attributeResistance.coerceIn(MIN_ATTRIBUTE_RESISTANCE, MAX_ATTRIBUTE_RESISTANCE)

        val totalReduction = (statBonus + healthBonus + foodBonus + effectiveResistance)
            .coerceIn(MIN_ATTRIBUTE_RESISTANCE, MAX_ATTRIBUTE_RESISTANCE)
        val baseTickRate = (1.0 - totalReduction).coerceIn(MIN_TIMER_SPEED, MAX_TIMER_SPEED)
        val tickRate = (baseTickRate * carryTimerMultiplier.coerceIn(0.15, 2.0)).coerceIn(MIN_TIMER_SPEED, MAX_TIMER_SPEED)

        return TimerRateResult(
            paused = false,
            tickRate = tickRate,
            totalReduction = (1.0 - tickRate).coerceIn(MIN_ATTRIBUTE_RESISTANCE, MAX_ATTRIBUTE_RESISTANCE),
            stationaryActive = statBonus > 0.0,
            fullHealthActive = healthBonus > 0.0,
            fullFoodActive = foodBonus > 0.0,
            attributeBonus = effectiveResistance
        )
    }
}
