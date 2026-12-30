package org.ian.revivemod.common.model

import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaSeverity

/**
 * Post-revive injury/trauma state supporting configurable recovery for `LIGHT`, `MEDIUM`, and `SEVERE`
 * with localized [BodyRegion], dominant [DamageCategory], remaining recovery ticks, and treatment tracking.
 */
data class TraumaState(
    val active: Boolean = false,
    val severity: TraumaSeverity = TraumaSeverity.NONE,
    val region: BodyRegion = BodyRegion.TORSO,
    val dominantCause: DamageCategory = DamageCategory.OTHER,
    val remainingRecoveryTicks: Int = 0,
    val maxRecoveryTicks: Int = 0,
    val treatmentAppliedCount: Int = 0,
    val recoveryAccumulator: Double = 0.0
) {
    /** Numeric severity level (`0=NONE, 1=LIGHT, 2=MEDIUM, 3=SEVERE`). */
    val severityLevel: Int
        get() = if (active) severity.level.coerceAtLeast(1) else 0

    /** Compatibility alias for total recovery target ticks. */
    val restTargetTicks: Int
        get() = maxRecoveryTicks

    /** Compatibility alias for elapsed recovery ticks (`maxRecoveryTicks - remainingRecoveryTicks`). */
    val restProgressTicks: Int
        get() = (maxRecoveryTicks - remainingRecoveryTicks).coerceIn(0, maxRecoveryTicks.coerceAtLeast(0))

    /** Recovery completion ratio in `[0.0, 1.0]` (`1.0` = fully recovered). */
    val progressRatio: Double
        get() = when {
            !active -> 1.0
            maxRecoveryTicks <= 0 -> 1.0
            else -> (restProgressTicks.toDouble() / maxRecoveryTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    /** Remaining injury ratio in `[0.0, 1.0]` (`1.0` = freshly injured, `0.0` = recovered). */
    val remainingRatio: Double
        get() = when {
            !active -> 0.0
            maxRecoveryTicks <= 0 -> 0.0
            else -> (remainingRecoveryTicks.toDouble() / maxRecoveryTicks.toDouble()).coerceIn(0.0, 1.0)
        }

    val isRecovered: Boolean
        get() = !active || remainingRecoveryTicks <= 0

    /**
     * Advances recovery by [deltaTicks] whole ticks.
     */
    fun advanceRest(deltaTicks: Int): TraumaState =
        advanceRecovery(deltaTicks.toDouble())

    /**
     * Advances recovery by a fractional [ratePerTick] (e.g. `0.25x` active, `5.0x` bed rest).
     */
    fun advanceRecovery(ratePerTick: Double): TraumaState {
        if (!active || ratePerTick <= 0.0) return this
        val total = recoveryAccumulator + ratePerTick
        val wholeTicks = total.toInt()
        val nextAccum = total - wholeTicks.toDouble()
        if (wholeTicks <= 0) {
            return copy(recoveryAccumulator = nextAccum)
        }
        val nextRemaining = (remainingRecoveryTicks - wholeTicks).coerceAtLeast(0)
        return if (nextRemaining <= 0) {
            NONE
        } else {
            copy(
                remainingRecoveryTicks = nextRemaining,
                recoveryAccumulator = nextAccum
            )
        }
    }

    /**
     * Reduces [remainingRecoveryTicks] by [fractionOfMax] (e.g. `0.45` = `-45%` of total or remaining recovery).
     * Uses `max(remaining * fraction, maxRecoveryTicks * fraction * 0.5)` so treatments feel rewarding even late!
     */
    fun reduceByFraction(fraction: Double, countAsTreatment: Boolean = true): TraumaState {
        if (!active || fraction <= 0.0) return this
        val clamped = fraction.coerceIn(0.0, 1.0)
        if (clamped >= 0.999) return NONE
        val deduction = maxOf(
            (remainingRecoveryTicks * clamped).toInt(),
            (maxRecoveryTicks * clamped * 0.65).toInt(),
            1
        )
        val nextRemaining = (remainingRecoveryTicks - deduction).coerceAtLeast(0)
        return if (nextRemaining <= 0) {
            NONE
        } else {
            copy(
                remainingRecoveryTicks = nextRemaining,
                treatmentAppliedCount = if (countAsTreatment) treatmentAppliedCount + 1 else treatmentAppliedCount
            )
        }
    }

    companion object {
        val NONE = TraumaState()

        fun create(
            dominantCause: DamageCategory,
            severity: TraumaSeverity = TraumaSeverity.SEVERE,
            region: BodyRegion = BodyRegion.TORSO,
            durationTicks: Int = 2400
        ): TraumaState {
            if (!severity.isActive) return NONE
            val dur = durationTicks.coerceAtLeast(1)
            return TraumaState(
                active = true,
                severity = severity,
                region = region,
                dominantCause = dominantCause,
                remainingRecoveryTicks = dur,
                maxRecoveryTicks = dur,
                treatmentAppliedCount = 0,
                recoveryAccumulator = 0.0
            )
        }

        /** Backwards-compatible factory overload used by Phase 1–3 tests. */
        fun create(
            dominantCause: DamageCategory,
            severityLevel: Int,
            restTargetTicks: Int = 2400
        ): TraumaState = create(
            dominantCause = dominantCause,
            severity = TraumaSeverity.fromLevel(severityLevel.coerceAtLeast(1)),
            region = BodyRegion.TORSO,
            durationTicks = restTargetTicks
        )
    }
}
