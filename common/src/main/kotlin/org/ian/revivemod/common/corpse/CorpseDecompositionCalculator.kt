package org.ian.revivemod.common.corpse

import org.ian.revivemod.common.config.ReviveConfigData

/**
 * 5 discrete visual decomposition stages cached on the client (never regenerated per frame!).
 */
enum class DecompositionStage(val index: Int, val erosionFraction: Double) {
    FRESH(0, 0.00),
    EARLY(1, 0.25),
    ADVANCED(2, 0.50),
    DECAYED(3, 0.75),
    SKELETON(4, 1.00);

    companion object {
        fun fromProgress(progress: Double): DecompositionStage {
            val p = progress.coerceIn(0.0, 1.0)
            return when {
                p < 0.125 -> FRESH
                p < 0.375 -> EARLY
                p < 0.625 -> ADVANCED
                p < 0.875 -> DECAYED
                else -> SKELETON
            }
        }
    }
}

/**
 * Pure Kotlin calculator for native `PlayerCorpseEntity` decomposition progression,
 * despawn rules, external `corpse` mod auto-disable policy, and deterministic skin-erosion masking.
 */
object CorpseDecompositionCalculator {
    const val TICKS_PER_MINUTE: Long = 1200L

    fun isNativeCorpseActive(config: ReviveConfigData, externalCorpseModLoaded: Boolean): Boolean {
        if (!config.enableNativeCorpse) return false
        if (externalCorpseModLoaded && config.disableNativeCorpseIfCorpseModLoaded) return false
        return true
    }

    fun computeProgress(ageTicks: Long, config: ReviveConfigData): Double {
        if (!config.enableCorpseDecomposition || config.corpseFullDecompositionMinutes <= 0) {
            return 0.0
        }
        val fullTicks = config.corpseFullDecompositionMinutes.toLong() * TICKS_PER_MINUTE
        if (fullTicks <= 0L) return 1.0
        return (ageTicks.coerceAtLeast(0L).toDouble() / fullTicks.toDouble()).coerceIn(0.0, 1.0)
    }

    fun resolveStage(ageTicks: Long, config: ReviveConfigData): DecompositionStage =
        DecompositionStage.fromProgress(computeProgress(ageTicks, config))

    fun shouldDespawn(ageTicks: Long, isEmpty: Boolean, config: ReviveConfigData): Boolean {
        if (isEmpty && config.corpseDespawnWhenEmpty) return true
        if (config.corpseDespawnMinutes > 0) {
            val maxTicks = config.corpseDespawnMinutes.toLong() * TICKS_PER_MINUTE
            if (ageTicks >= maxTicks) return true
        }
        return false
    }

    /**
     * Resolution-independent continuous erosion mask in normalized UV space `u, v in [0.0, 1.0]`
     * for `progress01 in [0.0, 1.0]` (`0.0 = 100% intact`, `1.0 = 100% eroded / skeleton only`).
     * Works identically for 64x64 vanilla skins and HD skins (128x128, 256x256, 512x512+).
     */
    fun shouldErodeNormalizedUv(u: Double, v: Double, progress01: Double, seed: Long): Boolean {
        val p = progress01.coerceIn(0.0, 1.0)
        if (p <= 0.0005) return false
        if (p >= 0.999) return true
        val nu = ((u % 1.0) + 1.0) % 1.0
        val nv = ((v % 1.0) + 1.0) % 1.0
        val coarse = hashToUnit((nu * 14.0).toInt(), (nv * 14.0).toInt(), seed)
        val mid = hashToUnit((nu * 32.0).toInt(), (nv * 32.0).toInt(), seed xor 0x517CC1B727220A95L)
        val fine = hashToUnit((nu * 72.0).toInt(), (nv * 72.0).toInt(), seed xor 0x9E3779B97F4A7C15uL.toLong())
        val raw = coarse * 0.56 + mid * 0.30 + fine * 0.14
        val maskVal = ((raw - 0.14) / 0.72).coerceIn(0.0, 1.0)
        return maskVal < p
    }

    /**
     * Deterministic organic patch erosion mask for 64x64 player skin textures:
     * returns `true` when pixel `(x, y)` should become transparent to reveal the internal articulated skeleton.
     */
    fun shouldErodeSkinPixel(x: Int, y: Int, stage: DecompositionStage, seed: Long): Boolean {
        if (stage == DecompositionStage.FRESH) return false
        if (stage == DecompositionStage.SKELETON) return true

        // Combine 2x2 coarse organic cluster noise with fine pixel jitter for natural torn/decayed edges
        val cx = x / 2
        val cy = y / 2
        val coarse = hashToUnit(cx, cy, seed)
        val fine = hashToUnit(x, y, seed xor 0x517CC1B727220A95L)
        val threshold = coarse * 0.72 + fine * 0.28
        return threshold < stage.erosionFraction
    }

    private fun hashToUnit(x: Int, y: Int, seed: Long): Double {
        var h = seed xor (x.toLong() * 0x9E3779B97F4A7C15uL.toLong()) xor (y.toLong() * 0xBF58476D1CE4E5B9uL.toLong())
        h = (h xor (h ushr 30)) * 0xBF58476D1CE4E5B9uL.toLong()
        h = (h xor (h ushr 27)) * 0x94D049BB133111EBuL.toLong()
        h = h xor (h ushr 31)
        val positive = (h ushr 11) and 0x1FFFFFFFFFFFFFL
        return positive.toDouble() / (1L shl 53).toDouble()
    }
}
