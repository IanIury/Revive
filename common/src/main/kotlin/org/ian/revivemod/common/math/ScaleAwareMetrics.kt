package org.ian.revivemod.common.math

import org.ian.revivemod.common.config.ReviveConfigData

/**
 * Scale difference band between revive helper and downed player (`ratio = helperScale / downedScale`):
 * - [SIMILAR] (`0.75..1.35`): standard animations with dynamic arm pitch aiming at `targetHandHeight`.
 * - [SMALL_HELPING_LARGE] (`ratio < 0.75`): braced two-hand effort (`TWO_HAND_BRACED_LIFT`) + extra time penalty.
 * - [LARGE_HELPING_SMALL] (`ratio > 1.35`): effortless pickup & shoulder-dusting (`GENTLE_PICKUP_AND_DUST`).
 */
enum class ScaleRatioTier(val serializedName: String) {
    SIMILAR("similar"),
    SMALL_HELPING_LARGE("small_helping_large"),
    LARGE_HELPING_SMALL("large_helping_small");

    companion object {
        fun fromName(name: String): ScaleRatioTier? =
            entries.firstOrNull { it.serializedName.equals(name, ignoreCase = true) || it.name.equals(name, ignoreCase = true) }
    }
}

/**
 * Pure Kotlin scale-aware spatial & gameplay helper supporting arbitrary `Attributes.SCALE` values
 * (preserving real player size by default when `clampAnimationScale = false`, with optional clamping
 * to `[minAnimationScale, maxAnimationScale]` when explicitly enabled in config).
 */
object ScaleAwareMetrics {
    /** Technical safety floor preventing division-by-zero / degenerate AABBs (never forces 0.5!). */
    const val ABSOLUTE_MIN_SAFE_SCALE: Double = 0.05
    const val ABSOLUTE_MAX_SAFE_SCALE: Double = 64.0

    const val MIN_POSE_SCALE: Double = 0.5
    const val MAX_POSE_SCALE: Double = 2.0
    const val SMALL_RATIO_THRESHOLD: Double = 0.75
    const val LARGE_RATIO_THRESHOLD: Double = 1.35

    /** Unified base interaction distances shared between Client Target HUD, Client Input, and Server validation. */
    const val BASE_CARRY_REACH_BLOCKS: Double = 2.65
    const val BASE_CORPSE_INSPECT_REACH_BLOCKS: Double = 3.0
    const val SERVER_REACH_LATENCY_MARGIN: Double = 0.25

    fun effectiveReviveReach(
        config: ReviveConfigData,
        helperScale: Double,
        downedScale: Double,
        isServerValidation: Boolean = false
    ): Double {
        val base = reviveRangeForScales(config.reviveRangeBlocks, helperScale, downedScale, config)
        return if (isServerValidation) base + SERVER_REACH_LATENCY_MARGIN else base
    }

    fun effectiveCarryReach(
        carrierScale: Double,
        carriedScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT,
        isServerValidation: Boolean = false
    ): Double {
        val base = reviveRangeForScales(BASE_CARRY_REACH_BLOCKS, carrierScale, carriedScale, config)
        return if (isServerValidation) base + SERVER_REACH_LATENCY_MARGIN else base
    }

    fun effectiveCorpseInspectReach(
        actorScale: Double,
        corpseScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Double = reviveRangeForScales(BASE_CORPSE_INSPECT_REACH_BLOCKS, actorScale, corpseScale, config)

    fun resolveScale(scale: Double, config: ReviveConfigData = ReviveConfigData.DEFAULT): Double {
        if (!scale.isFinite()) return 1.0
        return if (config.clampAnimationScale) {
            val lo = config.minAnimationScale.coerceIn(ABSOLUTE_MIN_SAFE_SCALE, ABSOLUTE_MAX_SAFE_SCALE)
            val hi = config.maxAnimationScale.coerceIn(lo, ABSOLUTE_MAX_SAFE_SCALE)
            scale.coerceIn(lo, hi)
        } else {
            scale.coerceIn(ABSOLUTE_MIN_SAFE_SCALE, ABSOLUTE_MAX_SAFE_SCALE)
        }
    }

    fun clampScale(scale: Double, config: ReviveConfigData = ReviveConfigData.DEFAULT): Double =
        resolveScale(scale, config)

    fun clampScaleFloat(scale: Float, config: ReviveConfigData = ReviveConfigData.DEFAULT): Float =
        resolveScale(scale.toDouble(), config).toFloat()

    fun ratio(
        helperScale: Double,
        downedScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Double = resolveScale(helperScale, config) / resolveScale(downedScale, config)

    fun classifyRatio(
        helperScale: Double,
        downedScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): ScaleRatioTier {
        val r = ratio(helperScale, downedScale, config)
        return when {
            r < SMALL_RATIO_THRESHOLD -> ScaleRatioTier.SMALL_HELPING_LARGE
            r > LARGE_RATIO_THRESHOLD -> ScaleRatioTier.LARGE_HELPING_SMALL
            else -> ScaleRatioTier.SIMILAR
        }
    }

    /** Average scale factor `(helperScale + downedScale) * 0.5` used to scale revive slot spacing. */
    fun reviveSlotScaleFactor(
        helperScale: Double,
        downedScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Double = (resolveScale(helperScale, config) + resolveScale(downedScale, config)) * 0.5

    /** Effective interaction range scaled up smoothly for larger entities without shrinking below base range. */
    fun reviveRangeForScales(
        baseRange: Double,
        helperScale: Double,
        downedScale: Double,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Double = baseRange * maxOf(1.0, reviveSlotScaleFactor(helperScale, downedScale, config))

    fun computeSmallHelpingLargePenalty(
        helperScale: Double,
        downedScale: Double,
        config: ReviveConfigData
    ): Double {
        val basePenalty = config.smallHelpingLargeRevivePenalty.coerceIn(0.0, 2.0)
        if (basePenalty <= 0.0) return 0.0
        val r = ratio(helperScale, downedScale, config)
        if (r >= SMALL_RATIO_THRESHOLD) return 0.0
        val deficitUnits = ((SMALL_RATIO_THRESHOLD - r) / 0.25).coerceAtLeast(0.0)
        return (deficitUnits * basePenalty).coerceIn(0.0, 3.0)
    }

    fun canCarryByScale(
        carrierScale: Double,
        carriedScale: Double,
        config: ReviveConfigData
    ): Boolean {
        val maxRatio = config.maxCarryScaleRatio
        if (maxRatio <= 0.0) return true
        val carriedToCarrier = resolveScale(carriedScale, config) / resolveScale(carrierScale, config)
        return carriedToCarrier <= maxRatio + 1e-6
    }

    fun computeTargetHandHeight(
        downedScale: Double,
        progress: Float,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Double {
        val s = resolveScale(downedScale, config)
        val p = progress.coerceIn(0f, 1f).toDouble()
        return (0.28 + p * 0.96) * s
    }

    fun computeSimilarArmPitchAdjustment(
        helperScale: Double,
        downedScale: Double,
        progress: Float,
        config: ReviveConfigData = ReviveConfigData.DEFAULT
    ): Float {
        val hs = resolveScale(helperScale, config)
        val ds = resolveScale(downedScale, config)
        // Normalize relative to average scale so `0.1 vs 0.1` and `5.0 vs 5.5` behave proportionally!
        val avg = ((hs + ds) * 0.5).coerceAtLeast(ABSOLUTE_MIN_SAFE_SCALE)
        val relH = hs / avg
        val relD = ds / avg
        val helperShoulderY = 1.28 * relH
        val targetHandY = computeTargetHandHeight(relD, progress)
        val refDeltaY = 1.28 - computeTargetHandHeight(1.0, progress)
        val actualDeltaY = helperShoulderY - targetHandY
        return ((actualDeltaY - refDeltaY) * 0.55).toFloat().coerceIn(-0.42f, 0.42f)
    }
}
