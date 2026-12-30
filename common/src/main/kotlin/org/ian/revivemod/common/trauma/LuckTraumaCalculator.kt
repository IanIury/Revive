package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.config.ReviveConfigData

data class LuckTraumaRollResult(
    val shouldApplyTrauma: Boolean,
    val resolvedSeverity: TraumaSeverity,
    val aggravatedByUnluck: Boolean,
    val effectiveApplyChance: Double,
    val aggravationChance: Double
)

/**
 * Pure Kotlin calculator integrating vanilla `Attributes.LUCK` (positive Luck & negative Unluck)
 * into trauma generation, initial severity aggravation, recovery duration, treatment effectiveness,
 * and Self-Revive QTE miss forgiveness.
 *
 * Rules:
 * - Base trauma chance on knockdown/revive: `95%` (configurable via `config.traumaBaseChance`).
 * - **`luck > 0` (Luck):**
 *   - Reduces base chance by `luckTraumaChanceReductionPerPoint` (default `-10%` per point) down to `luckMinTraumaChance`.
 *   - Grants a small chance (`5%` per point, capped at `35%`) to save a missed Self-Revive QTE press without failing.
 * - **`luck < 0` (Unluck):**
 *   - Raises trauma chance above `95%`. Any excess **above `100%`** becomes the probability that the trauma
 *     spawns **aggravated (+1 severity tier)** immediately!
 *   - Increases trauma recovery duration (`+12%` per negative point, configurable).
 *   - Reduces treatment item effectiveness (milk/potions/food deduct less remaining time).
 */
object LuckTraumaCalculator {

    fun evaluateTraumaRoll(
        luck: Double,
        baseSeverity: TraumaSeverity,
        config: ReviveConfigData,
        applyRandomRoll: Double,
        aggravateRandomRoll: Double = 0.5,
        traumaResistance: Double = 0.0
    ): LuckTraumaRollResult {
        if (!baseSeverity.isActive) {
            return LuckTraumaRollResult(
                shouldApplyTrauma = false,
                resolvedSeverity = TraumaSeverity.NONE,
                aggravatedByUnluck = false,
                effectiveApplyChance = 0.0,
                aggravationChance = 0.0
            )
        }

        val baseChance = config.traumaBaseChance.coerceIn(0.0, 1.0)
        val luckAdjusted = if (luck >= 0.0) {
            (baseChance - luck * config.luckTraumaChanceReductionPerPoint.coerceAtLeast(0.0))
                .coerceAtLeast(config.luckMinTraumaChance.coerceIn(0.0, 1.0))
        } else {
            baseChance + (-luck) * config.unluckTraumaChanceIncreasePerPoint.coerceAtLeast(0.0)
        }

        // Combine custom `trauma_resistance` attribute ([-1.0, 1.0]) cleanly with Luck:
        // Positive resistance directly lowers trauma chance (down to 0.0 at +1.0);
        // Negative resistance increases trauma chance (excess > 1.0 feeds aggravation!).
        val clampedRes = traumaResistance.coerceIn(-1.0, 1.0)
        val rawChance = (luckAdjusted - clampedRes).coerceAtLeast(0.0)

        val effectiveApplyChance = rawChance.coerceIn(0.0, 1.0)
        val aggravationChance = (rawChance - 1.0).coerceIn(0.0, 1.0)
        val shouldApply = applyRandomRoll.coerceIn(0.0, 0.999999) < effectiveApplyChance

        if (!shouldApply) {
            return LuckTraumaRollResult(
                shouldApplyTrauma = false,
                resolvedSeverity = TraumaSeverity.NONE,
                aggravatedByUnluck = false,
                effectiveApplyChance = effectiveApplyChance,
                aggravationChance = aggravationChance
            )
        }

        val aggravated = aggravationChance > 0.0 && aggravateRandomRoll.coerceIn(0.0, 0.999999) < aggravationChance
        val finalLevel = if (aggravated) {
            (baseSeverity.level + 1).coerceAtMost(TraumaSeverity.SEVERE.level)
        } else {
            baseSeverity.level
        }
        return LuckTraumaRollResult(
            shouldApplyTrauma = true,
            resolvedSeverity = TraumaSeverity.fromLevel(finalLevel),
            aggravatedByUnluck = aggravated && finalLevel > baseSeverity.level,
            effectiveApplyChance = effectiveApplyChance,
            aggravationChance = aggravationChance
        )
    }

    /** Duration multiplier applied when a new trauma is created (`luck < 0` extends duration by +12% per point). */
    fun traumaDurationMultiplier(luck: Double, config: ReviveConfigData): Double {
        if (luck >= 0.0) return 1.0
        val step = config.unluckTraumaDurationIncreasePerPoint.coerceAtLeast(0.0)
        return (1.0 + (-luck) * step).coerceIn(1.0, 4.0)
    }

    /** Treatment effectiveness multiplier (`luck < 0` weakens consumable treatments). */
    fun treatmentEffectivenessMultiplier(luck: Double, config: ReviveConfigData): Double {
        if (luck >= 0.0) return 1.0
        val step = config.unluckTreatmentPenaltyPerPoint.coerceAtLeast(0.0)
        val floor = config.unluckMinTreatmentEffectiveness.coerceIn(0.10, 1.0)
        return (1.0 - (-luck) * step).coerceIn(floor, 1.0)
    }

    /** Probability that positive `luck > 0` forgives a missed press in the Self-Revive QTE (default 5%/pt, cap 35%). */
    fun qteMissSaveChance(luck: Double, config: ReviveConfigData): Double {
        if (luck <= 0.0) return 0.0
        val step = config.luckQteSaveChancePerPoint.coerceAtLeast(0.0)
        val cap = config.luckQteSaveChanceCap.coerceIn(0.0, 0.90)
        return (luck * step).coerceIn(0.0, cap)
    }
}
