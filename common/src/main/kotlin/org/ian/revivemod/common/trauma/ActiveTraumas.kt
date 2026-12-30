package org.ian.revivemod.common.trauma

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.TraumaState
import java.util.UUID
import java.util.concurrent.CopyOnWriteArrayList

/**
 * Pending injury cause captured during knockdown or stage escalation (`LIGHT -> MEDIUM -> SEVERE`)
 * so reviving accumulates BOTH the initial knockdown injury and any additional escalating injury causes.
 */
data class PendingTraumaTrigger(
    val definitionId: String,
    val region: BodyRegion,
    val cause: DamageCategory
)

/**
 * Single active injury instance inside a player's stackable [ActiveTraumas] list.
 */
data class ActiveTraumaEntry(
    val definitionId: String,
    val severity: TraumaSeverity,
    val region: BodyRegion,
    val dominantCause: DamageCategory,
    val stacks: Int = 1,
    val remainingRecoveryTicks: Int = 0,
    val maxRecoveryTicks: Int = 0,
    val treatmentAppliedCount: Int = 0,
    val recoveryAccumulator: Double = 0.0
) {
    val active: Boolean
        get() = severity.isActive && remainingRecoveryTicks > 0

    val definition: TraumaDefinition
        get() = TraumaRegistry.getOrDefault(definitionId)

    val progressRatio: Double
        get() = if (maxRecoveryTicks <= 0) 1.0 else {
            ((maxRecoveryTicks - remainingRecoveryTicks).toDouble() / maxRecoveryTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    fun advanceRecovery(ratePerTick: Double): ActiveTraumaEntry? {
        if (!active || ratePerTick <= 0.0) return if (active) this else null
        val total = recoveryAccumulator + ratePerTick
        val whole = total.toInt()
        val nextAccum = total - whole.toDouble()
        if (whole <= 0) return copy(recoveryAccumulator = nextAccum)
        val nextRem = (remainingRecoveryTicks - whole).coerceAtLeast(0)
        return if (nextRem <= 0) null else copy(remainingRecoveryTicks = nextRem, recoveryAccumulator = nextAccum)
    }

    fun reduceByFraction(fraction: Double, countAsTreatment: Boolean = true): ActiveTraumaEntry? {
        if (!active || fraction <= 0.0) return if (active) this else null
        val clamped = fraction.coerceIn(0.0, 1.0)
        if (clamped >= 0.999) return null
        val deduction = maxOf(
            (remainingRecoveryTicks * clamped).toInt(),
            (maxRecoveryTicks * clamped * 0.65).toInt(),
            1
        )
        val nextRem = (remainingRecoveryTicks - deduction).coerceAtLeast(0)
        return if (nextRem <= 0) null else copy(
            remainingRecoveryTicks = nextRem,
            treatmentAppliedCount = if (countAsTreatment) treatmentAppliedCount + 1 else treatmentAppliedCount
        )
    }

    fun toLegacyTraumaState(): TraumaState = if (!active) {
        TraumaState.NONE
    } else {
        TraumaState(
            active = true,
            severity = severity,
            region = region,
            dominantCause = dominantCause,
            remainingRecoveryTicks = remainingRecoveryTicks,
            maxRecoveryTicks = maxRecoveryTicks,
            treatmentAppliedCount = treatmentAppliedCount,
            recoveryAccumulator = recoveryAccumulator
        )
    }
}

data class MultiTraumaTreatmentResult(
    val updated: ActiveTraumas,
    val effective: Boolean,
    val anyCured: Boolean,
    val allCured: Boolean,
    val blockedBySpecialist: Boolean = false,
    val affectedCount: Int = 0
)

/**
 * Stackable multi-injury container supporting simultaneous traumas across the same or different [BodyRegion]s.
 */
data class ActiveTraumas(
    val entries: List<ActiveTraumaEntry> = emptyList()
) {
    val isEmpty: Boolean get() = entries.isEmpty()
    val hasAny: Boolean get() = entries.isNotEmpty()
    val size: Int get() = entries.size

    fun highestSeverity(): TraumaSeverity =
        entries.maxByOrNull { it.severity.level }?.severity ?: TraumaSeverity.NONE

    fun highestSeverityForRegion(region: BodyRegion): TraumaSeverity =
        entries.filter { it.region == region }.maxByOrNull { it.severity.level }?.severity ?: TraumaSeverity.NONE

    fun forRegion(region: BodyRegion): List<ActiveTraumaEntry> =
        entries.filter { it.region == region }

    fun hasCause(cause: DamageCategory): Boolean =
        entries.any { it.dominantCause == cause }

    fun hasTreatmentTag(treatment: TraumaTreatmentType): Boolean =
        entries.any { treatment in it.definition.treatmentTags }

    fun blocksSprint(): Boolean =
        entries.any {
            it.severity == TraumaSeverity.SEVERE &&
                (it.region.isLeg || it.definition.modifiers.blocksSprintInSevere)
        }

    fun hasSevereHeadTrauma(): Boolean =
        entries.any { it.severity == TraumaSeverity.SEVERE && it.region == BodyRegion.HEAD }

    /**
     * Computes the total base downed-duration reduction from pre-existing traumas across the 6 body parts.
     * Only the **worst** trauma per body part is counted (`LIGHT = 3.3%`, `MEDIUM = 5.0%`, `SEVERE = 8.3%`),
     * capped at `config.traumaDownedReductionMaxCap` (default `50%`).
     */
    fun computeDownedDurationReduction(config: ReviveConfigData): Double {
        if (!config.enableTraumaSystem || entries.isEmpty()) return 0.0
        var total = 0.0
        for (region in BodyRegion.entries) {
            total += when (highestSeverityForRegion(region)) {
                TraumaSeverity.NONE -> 0.0
                TraumaSeverity.LIGHT -> config.traumaDownedReductionLight.coerceAtLeast(0.0)
                TraumaSeverity.MEDIUM -> config.traumaDownedReductionMedium.coerceAtLeast(0.0)
                TraumaSeverity.SEVERE -> config.traumaDownedReductionSevere.coerceAtLeast(0.0)
            }
        }
        return total.coerceIn(0.0, config.traumaDownedReductionMaxCap.coerceIn(0.0, 0.90))
    }

    /**
     * Adds a new trauma or stacks/escalates an existing trauma of the same `definitionId` and `region`:
     * - Increments `stacks` up to `definition.maxStacks`.
     * - Escalates severity (`LIGHT -> MEDIUM -> SEVERE`) when re-afflicted before healing.
     * - Sums/extends recovery duration up to `config.maxTraumaDurationTicks`.
     */
    fun addOrStack(
        definitionId: String,
        severity: TraumaSeverity,
        region: BodyRegion,
        cause: DamageCategory,
        durationTicks: Int,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): ActiveTraumas {
        if (!severity.isActive || durationTicks <= 0) return this
        val def = TraumaRegistry.getOrDefault(definitionId)
        val cap = config.maxTraumaDurationTicks.coerceAtLeast(durationTicks)
        val normalizedId = def.id

        val idx = entries.indexOfFirst { it.definitionId == normalizedId && it.region == region }
        if (idx < 0) {
            val clampedDur = durationTicks.coerceIn(1, cap)
            val created = ActiveTraumaEntry(
                definitionId = normalizedId,
                severity = severity,
                region = region,
                dominantCause = cause,
                stacks = 1,
                remainingRecoveryTicks = clampedDur,
                maxRecoveryTicks = clampedDur
            )
            return ActiveTraumas(entries + created)
        }

        val existing = entries[idx]
        val nextStacks = (existing.stacks + 1).coerceAtMost(def.maxStacks.coerceAtLeast(1))
        val escalatedSeverity = TraumaSeverity.fromLevel(
            maxOf(existing.severity.level + 1, severity.level).coerceAtMost(TraumaSeverity.SEVERE.level)
        )
        val addedTicks = (durationTicks * 0.75).toInt().coerceAtLeast(20)
        val nextRemaining = (existing.remainingRecoveryTicks + addedTicks).coerceIn(1, cap)
        val nextMax = maxOf(existing.maxRecoveryTicks, nextRemaining).coerceAtMost(cap)

        val merged = existing.copy(
            severity = escalatedSeverity,
            stacks = nextStacks,
            remainingRecoveryTicks = nextRemaining,
            maxRecoveryTicks = nextMax
        )
        val mutable = entries.toMutableList()
        mutable[idx] = merged
        return ActiveTraumas(mutable)
    }

    fun removeById(definitionId: String, region: BodyRegion? = null): ActiveTraumas {
        val norm = definitionId.trim().lowercase()
        return ActiveTraumas(
            entries.filterNot { it.definitionId == norm && (region == null || it.region == region) }
        )
    }

    fun tickAll(
        isSleepingInBed: Boolean,
        config: ReviveConfigData,
        treatmentEfficacyMultiplier: Double = 1.0,
        bedRestMultiplierOverride: Double? = null,
        perEntryDecayMultiplier: (ActiveTraumaEntry) -> Double = { 1.0 }
    ): ActiveTraumas {
        if (entries.isEmpty()) return this
        val efficacy = treatmentEfficacyMultiplier.coerceIn(0.2, 3.0)
        val bedMult = (bedRestMultiplierOverride ?: config.traumaBedRestMultiplier).coerceAtLeast(1.0)
        val updated = entries.mapNotNull { entry ->
            val passiveMult = entry.definition.passiveRecoveryMultiplier.coerceAtLeast(0.0) *
                perEntryDecayMultiplier(entry).coerceAtLeast(0.0)
            if (passiveMult <= 0.0) {
                if (entry.active) entry else null
            } else {
                val baseRate = when {
                    isSleepingInBed -> bedMult * efficacy
                    entry.severity == TraumaSeverity.SEVERE && config.severeRequiresRestOrTreatment ->
                        TraumaRecoveryCalculator.SEVERE_ACTIVE_SLOW_RATE
                    else -> 1.0
                }
                entry.advanceRecovery(baseRate * passiveMult)
            }
        }
        return if (updated.isEmpty()) EMPTY else ActiveTraumas(updated)
    }

    fun applyFullNightSleep(
        config: ReviveConfigData,
        canBedSleepCureEntry: (ActiveTraumaEntry) -> Boolean = { true }
    ): MultiTraumaTreatmentResult {
        if (entries.isEmpty()) {
            return MultiTraumaTreatmentResult(this, effective = false, anyCured = false, allCured = false)
        }
        var anyEffective = false
        var anyCured = false
        var affected = 0
        val next = mutableListOf<ActiveTraumaEntry>()
        for (entry in entries) {
            if (!entry.definition.curableByBedSleep || !canBedSleepCureEntry(entry)) {
                next.add(entry)
                continue
            }
            val fraction = when (entry.severity) {
                TraumaSeverity.NONE -> 0.0
                TraumaSeverity.LIGHT, TraumaSeverity.MEDIUM -> 1.0
                TraumaSeverity.SEVERE -> config.severeNightSleepReduction.coerceIn(0.0, 1.0)
            }
            if (fraction > 0.0) {
                anyEffective = true
                affected++
                val reduced = entry.reduceByFraction(fraction, countAsTreatment = true)
                if (reduced == null) anyCured = true else next.add(reduced)
            } else {
                next.add(entry)
            }
        }
        val resultTraumas = if (next.isEmpty()) EMPTY else ActiveTraumas(next)
        return MultiTraumaTreatmentResult(
            updated = resultTraumas,
            effective = anyEffective,
            anyCured = anyCured,
            allCured = anyEffective && resultTraumas.isEmpty,
            affectedCount = affected
        )
    }

    /**
     * Applies an open, per-entry reduction fraction returned by [fractionForEntry] (`null` or `<= 0` skips the entry).
     * Used by `ReviveTraumaApi.applyTreatment` for custom `ResourceLocation` medical procedures and event-driven treatments.
     */
    fun applyTargetedReduction(
        countAsTreatment: Boolean = true,
        fractionForEntry: (ActiveTraumaEntry) -> Double?
    ): MultiTraumaTreatmentResult {
        if (entries.isEmpty()) {
            return MultiTraumaTreatmentResult(this, effective = false, anyCured = false, allCured = false)
        }
        var anyEffective = false
        var anyCured = false
        var affected = 0
        val next = mutableListOf<ActiveTraumaEntry>()
        for (entry in entries) {
            val frac = fractionForEntry(entry)
            if (frac == null || frac <= 0.0) {
                next.add(entry)
                continue
            }
            anyEffective = true
            affected++
            val reduced = entry.reduceByFraction(frac, countAsTreatment = countAsTreatment)
            if (reduced == null) anyCured = true else next.add(reduced)
        }
        val resultTraumas = if (next.isEmpty()) EMPTY else ActiveTraumas(next)
        return MultiTraumaTreatmentResult(
            updated = resultTraumas,
            effective = anyEffective,
            anyCured = anyCured,
            allCured = anyEffective && resultTraumas.isEmpty,
            affectedCount = affected
        )
    }

    fun applyTreatment(
        treatment: TraumaTreatmentType,
        config: ReviveConfigData,
        patientUuid: UUID? = null,
        healerUuid: UUID? = null,
        luck: Double = 0.0,
        treatmentEfficacyMultiplier: Double = 1.0
    ): MultiTraumaTreatmentResult {
        if (entries.isEmpty()) {
            return MultiTraumaTreatmentResult(this, effective = false, anyCured = false, allCured = false)
        }
        if (treatment == TraumaTreatmentType.BED_FULL_NIGHT) {
            return applyFullNightSleep(config)
        }

        val luckMult = LuckTraumaCalculator.treatmentEffectivenessMultiplier(luck, config)
        val efficacy = treatmentEfficacyMultiplier.coerceIn(0.2, 3.0)
        val base = (config.treatmentReductionPercent.coerceIn(0.05, 1.0) * luckMult * efficacy).coerceIn(0.02, 1.0)
        val fraction = when (treatment) {
            TraumaTreatmentType.MILK,
            TraumaTreatmentType.HONEY,
            TraumaTreatmentType.FIRE_RESISTANCE_POTION,
            TraumaTreatmentType.HEALING_POTION,
            TraumaTreatmentType.REGENERATION_POTION,
            TraumaTreatmentType.GOLDEN_APPLE -> base
            TraumaTreatmentType.WATER_BOTTLE -> (base * 0.55).coerceIn(0.02, 1.0)
            TraumaTreatmentType.HIGH_SATURATION_FOOD -> (base * 0.40).coerceIn(0.02, 1.0)
            TraumaTreatmentType.WATER_CONTACT -> (base * 0.20).coerceIn(0.02, 0.50)
            TraumaTreatmentType.BED_FULL_NIGHT -> 1.0
        }

        var anyEffective = false
        var anyCured = false
        var blockedBySpecialist = false
        var affected = 0
        val next = mutableListOf<ActiveTraumaEntry>()

        for (entry in entries) {
            val def = entry.definition
            val matches = treatment in def.treatmentTags ||
                TraumaRecoveryCalculator.isTreatmentEffective(entry.dominantCause, treatment)
            if (!matches) {
                next.add(entry)
                continue
            }
            if (!CommonTraumaApi.canTreatTrauma(patientUuid, healerUuid, entry, treatment)) {
                blockedBySpecialist = true
                next.add(entry)
                continue
            }
            anyEffective = true
            affected++
            val reduced = entry.reduceByFraction(fraction, countAsTreatment = true)
            if (reduced == null) anyCured = true else next.add(reduced)
        }

        val resultTraumas = if (next.isEmpty()) EMPTY else ActiveTraumas(next)
        return MultiTraumaTreatmentResult(
            updated = resultTraumas,
            effective = anyEffective,
            anyCured = anyCured,
            allCured = anyEffective && resultTraumas.isEmpty,
            blockedBySpecialist = blockedBySpecialist && !anyEffective,
            affectedCount = affected
        )
    }

    /** Projects the most severe active injury into the backwards-compatible single [TraumaState]. */
    fun toPrimaryTraumaState(): TraumaState {
        val primary = entries.maxWithOrNull(
            compareBy<ActiveTraumaEntry> { it.severity.level }.thenBy { it.remainingRecoveryTicks }
        ) ?: return TraumaState.NONE
        return primary.toLegacyTraumaState()
    }

    companion object {
        val EMPTY = ActiveTraumas(emptyList())

        fun fromLegacyTraumaState(legacy: TraumaState): ActiveTraumas {
            if (!legacy.active) return EMPTY
            val def = TraumaRegistry.resolveForCause(legacy.dominantCause, legacy.region)
            return ActiveTraumas(
                listOf(
                    ActiveTraumaEntry(
                        definitionId = def.id,
                        severity = legacy.severity,
                        region = legacy.region,
                        dominantCause = legacy.dominantCause,
                        stacks = 1,
                        remainingRecoveryTicks = legacy.remainingRecoveryTicks,
                        maxRecoveryTicks = legacy.maxRecoveryTicks,
                        treatmentAppliedCount = legacy.treatmentAppliedCount,
                        recoveryAccumulator = legacy.recoveryAccumulator
                    )
                )
            )
        }
    }
}

/**
 * Pure Kotlin treatment permission validator hook for external medical/RP addons.
 * Returning `false` blocks the treatment attempt; returning `true` allows it.
 */
fun interface TraumaTreatmentValidator {
    fun canTreat(
        patientUuid: UUID?,
        healerUuid: UUID?,
        trauma: ActiveTraumaEntry,
        treatment: TraumaTreatmentType
    ): Boolean
}

/**
 * Pure Kotlin extensible trauma registry & treatment validation API shared across `:common` and platform adapters.
 * Future Medical/RP addons can register custom [TraumaDefinition]s (e.g. radiation) and attach
 * [TraumaTreatmentValidator] hooks controlling who can treat specialist injuries.
 */
object CommonTraumaApi {
    private val validators = CopyOnWriteArrayList<TraumaTreatmentValidator>()

    fun registerTrauma(definition: TraumaDefinition): TraumaDefinition =
        TraumaRegistry.register(definition)

    fun getDefinition(id: String): TraumaDefinition? = TraumaRegistry.get(id)

    fun allDefinitions(): List<TraumaDefinition> = TraumaRegistry.all()

    fun registerTreatmentValidator(validator: TraumaTreatmentValidator) {
        validators.add(validator)
    }

    fun unregisterTreatmentValidator(validator: TraumaTreatmentValidator) {
        validators.remove(validator)
    }

    fun clearValidators() {
        validators.clear()
    }

    /**
     * Checks whether [healerUuid] (or self when `healerUuid == null || healerUuid == patientUuid`)
     * is permitted to apply [treatment] to [trauma].
     *
     * - If `validators` are registered, ALL validators must return `true`.
     * - If `trauma.definition.requiresSpecialistTreatment` is `true` and NO custom validator approved it,
     *   blocks self-treatment by default so medical addons have safe fail-closed semantics!
     */
    fun canTreatTrauma(
        patientUuid: UUID?,
        healerUuid: UUID?,
        trauma: ActiveTraumaEntry,
        treatment: TraumaTreatmentType
    ): Boolean {
        if (validators.isNotEmpty()) {
            return validators.all { it.canTreat(patientUuid, healerUuid, trauma, treatment) }
        }
        return !trauma.definition.requiresSpecialistTreatment
    }
}
