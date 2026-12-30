package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.TraumaState

data class TraumaTreatmentResult(
    val updated: TraumaState,
    val effective: Boolean,
    val cured: Boolean,
    val reductionFraction: Double
)

/**
 * Pure Kotlin calculator for trauma recovery rates (active, slow SEVERE mode, bed rest),
 * full-night sleep recovery bonuses, and cause-specific treatment acceleration.
 */
object TraumaRecoveryCalculator {
    const val SEVERE_ACTIVE_SLOW_RATE: Double = 0.25

    fun computeRecoveryRatePerTick(
        trauma: TraumaState,
        isSleepingInBed: Boolean,
        config: ReviveConfigData
    ): Double {
        if (!trauma.active) return 0.0
        if (isSleepingInBed) {
            return config.traumaBedRestMultiplier.coerceAtLeast(1.0)
        }
        if (trauma.severity == TraumaSeverity.SEVERE && config.severeRequiresRestOrTreatment) {
            return SEVERE_ACTIVE_SLOW_RATE
        }
        return 1.0
    }

    fun tickRecovery(
        trauma: TraumaState,
        isSleepingInBed: Boolean,
        config: ReviveConfigData
    ): TraumaState {
        if (!trauma.active) return trauma
        val rate = computeRecoveryRatePerTick(trauma, isSleepingInBed, config)
        return trauma.advanceRecovery(rate)
    }

    /**
     * Applies full-night sleep recovery bonus (`SleepFinishedTimeEvent`):
     * - `LIGHT` and `MEDIUM`: cures 100%.
     * - `SEVERE`: reduces remaining recovery by [ReviveConfigData.severeNightSleepReduction] (default 55%, configurable up to 100%).
     */
    fun applyFullNightSleep(
        trauma: TraumaState,
        config: ReviveConfigData
    ): TraumaTreatmentResult {
        if (!trauma.active) {
            return TraumaTreatmentResult(trauma, effective = false, cured = false, reductionFraction = 0.0)
        }
        val fraction = when (trauma.severity) {
            TraumaSeverity.NONE -> 0.0
            TraumaSeverity.LIGHT, TraumaSeverity.MEDIUM -> 1.0
            TraumaSeverity.SEVERE -> config.severeNightSleepReduction.coerceIn(0.0, 1.0)
        }
        val updated = trauma.reduceByFraction(fraction, countAsTreatment = true)
        return TraumaTreatmentResult(
            updated = updated,
            effective = fraction > 0.0,
            cured = !updated.active,
            reductionFraction = fraction
        )
    }

    fun isTreatmentEffective(cause: DamageCategory, treatment: TraumaTreatmentType): Boolean = when (treatment) {
        TraumaTreatmentType.BED_FULL_NIGHT -> true
        TraumaTreatmentType.MILK -> cause == DamageCategory.POISON ||
            cause == DamageCategory.EXPLOSION || cause == DamageCategory.MAGIC || cause == DamageCategory.OTHER
        TraumaTreatmentType.HONEY -> cause == DamageCategory.POISON
        TraumaTreatmentType.WATER_CONTACT,
        TraumaTreatmentType.WATER_BOTTLE,
        TraumaTreatmentType.FIRE_RESISTANCE_POTION -> cause == DamageCategory.FIRE
        TraumaTreatmentType.HEALING_POTION -> cause == DamageCategory.FALL ||
            cause == DamageCategory.PHYSICAL || cause == DamageCategory.OTHER
        TraumaTreatmentType.REGENERATION_POTION -> cause == DamageCategory.FALL ||
            cause == DamageCategory.PHYSICAL || cause == DamageCategory.EXPLOSION ||
            cause == DamageCategory.MAGIC || cause == DamageCategory.OTHER
        TraumaTreatmentType.GOLDEN_APPLE -> cause == DamageCategory.FALL ||
            cause == DamageCategory.PHYSICAL || cause == DamageCategory.EXPLOSION ||
            cause == DamageCategory.MAGIC || cause == DamageCategory.OTHER
        TraumaTreatmentType.HIGH_SATURATION_FOOD -> cause == DamageCategory.FALL || cause == DamageCategory.PHYSICAL
    }

    fun applyTreatment(
        trauma: TraumaState,
        treatment: TraumaTreatmentType,
        config: ReviveConfigData
    ): TraumaTreatmentResult {
        if (!trauma.active) {
            return TraumaTreatmentResult(trauma, effective = false, cured = false, reductionFraction = 0.0)
        }
        if (treatment == TraumaTreatmentType.BED_FULL_NIGHT) {
            return applyFullNightSleep(trauma, config)
        }
        if (!isTreatmentEffective(trauma.dominantCause, treatment)) {
            return TraumaTreatmentResult(trauma, effective = false, cured = false, reductionFraction = 0.0)
        }

        val base = config.treatmentReductionPercent.coerceIn(0.05, 1.0)
        val fraction = when (treatment) {
            TraumaTreatmentType.MILK,
            TraumaTreatmentType.HONEY,
            TraumaTreatmentType.FIRE_RESISTANCE_POTION,
            TraumaTreatmentType.HEALING_POTION,
            TraumaTreatmentType.REGENERATION_POTION,
            TraumaTreatmentType.GOLDEN_APPLE -> base
            TraumaTreatmentType.WATER_BOTTLE -> (base * 0.55).coerceIn(0.05, 1.0)
            TraumaTreatmentType.HIGH_SATURATION_FOOD -> (base * 0.40).coerceIn(0.05, 1.0)
            TraumaTreatmentType.WATER_CONTACT -> (base * 0.20).coerceIn(0.02, 0.50)
            TraumaTreatmentType.BED_FULL_NIGHT -> 1.0
        }

        val updated = trauma.reduceByFraction(fraction, countAsTreatment = true)
        return TraumaTreatmentResult(
            updated = updated,
            effective = true,
            cured = !updated.active,
            reductionFraction = fraction
        )
    }
}
