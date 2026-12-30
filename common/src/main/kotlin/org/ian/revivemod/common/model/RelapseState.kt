package org.ian.revivemod.common.model

import org.ian.revivemod.common.config.ReviveConfigData

/**
 * Tracks post-revive vulnerability (relapse window).
 * Cleared automatically once the player reaches 100% health or the relapse window expires.
 */
data class RelapseState(
    val lastRevivedStage: DownedStage = DownedStage.ALIVE,
    val lastReviveTick: Long = -1L,
    val lightFallCount: Int = 0,
    val reachedFullHealthSinceRevive: Boolean = true
) {
    fun isVulnerable(currentTick: Long, windowTicks: Long): Boolean {
        if (lastRevivedStage == DownedStage.ALIVE || reachedFullHealthSinceRevive || lastReviveTick < 0L) {
            return false
        }
        val elapsed = currentTick - lastReviveTick
        return elapsed in 0L..windowTicks.coerceAtLeast(0L)
    }

    fun clearIfRecovered(currentTick: Long, atFullHealth: Boolean, windowTicks: Long): RelapseState {
        if (lastRevivedStage == DownedStage.ALIVE) return this
        if (atFullHealth || !isVulnerable(currentTick, windowTicks)) {
            return NONE
        }
        return this
    }

    companion object {
        val NONE = RelapseState()
    }
}

/**
 * Pure Kotlin calculator resolving the starting [DownedStage] when a recently revived player
 * falls again inside the vulnerability window without reaching 100% health.
 */
object RelapseCalculator {

    /**
     * Probability `[0.0, 1.0]` of escalating straight from `LIGHT` to `MEDIUM` on relapse fall #[nextFallCount].
     */
    fun lightEscalationChance(nextFallCount: Int, config: ReviveConfigData): Double {
        if (nextFallCount <= 1) return 0.0
        val guaranteedAt = config.relapseLightGuaranteedFallCount.coerceAtLeast(2)
        if (nextFallCount >= guaranteedAt) return 1.0
        return when (nextFallCount) {
            2 -> config.relapseLight2ndFallChance.coerceIn(0.0, 1.0)
            3 -> config.relapseLight3rdFallChance.coerceIn(0.0, 1.0)
            4 -> config.relapseLight4thFallChance.coerceIn(0.0, 1.0)
            else -> 1.0
        }
    }

    /**
     * Resolves the stage to enter on lethal damage given [relapseState], [currentTick], [config],
     * and a uniform random draw [randomRoll] in `[0.0, 1.0)`.
     */
    fun resolveInitialStage(
        relapseState: RelapseState,
        currentTick: Long,
        config: ReviveConfigData,
        randomRoll: Double
    ): Pair<DownedStage?, RelapseState> {
        val baseInitial = config.resolveInitialStage() ?: return null to RelapseState.NONE

        if (!relapseState.isVulnerable(currentTick, config.relapseWindowTicks)) {
            val nextCount = if (baseInitial == DownedStage.LIGHT) 1 else 0
            return baseInitial to RelapseState(
                lastRevivedStage = DownedStage.ALIVE,
                lastReviveTick = -1L,
                lightFallCount = nextCount,
                reachedFullHealthSinceRevive = false
            )
        }

        return when (relapseState.lastRevivedStage) {
            DownedStage.SEVERE -> {
                val stage = resolveAtOrNearest(DownedStage.SEVERE, config)
                stage to relapseState
            }

            DownedStage.MEDIUM -> {
                val stage = resolveAtOrNearest(DownedStage.MEDIUM, config)
                stage to relapseState
            }

            DownedStage.LIGHT -> {
                val nextCount = relapseState.lightFallCount + 1
                val chance = lightEscalationChance(nextCount, config)
                val escalateToMedium = chance > 0.0 && randomRoll < chance
                val chosen = if (escalateToMedium) {
                    resolveAtOrNearest(DownedStage.MEDIUM, config)
                } else {
                    baseInitial
                }
                chosen to relapseState.copy(lightFallCount = nextCount)
            }

            DownedStage.ALIVE -> baseInitial to relapseState
        }
    }

    private fun resolveAtOrNearest(preferred: DownedStage, config: ReviveConfigData): DownedStage? {
        if (config.isStageEnabled(preferred)) return preferred
        return config.nextStageAfter(preferred) ?: config.resolveInitialStage()
    }
}
