package org.ian.revivemod.common.model

import org.ian.revivemod.common.config.ReviveConfigData
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class RelapseAndIncidentLogTest {

    private val config = ReviveConfigData(
        relapseWindowTicks = 1200L, // 60s
        relapseLight2ndFallChance = 0.25,
        relapseLight3rdFallChance = 0.50,
        relapseLight4thFallChance = 0.75,
        relapseLightGuaranteedFallCount = 5
    )

    @Test
    fun `relapse vulnerability clears when reaching 100 percent health or after 60s window`() {
        val state = RelapseState(
            lastRevivedStage = DownedStage.LIGHT,
            lastReviveTick = 100L,
            lightFallCount = 1,
            reachedFullHealthSinceRevive = false
        )
        assertTrue(state.isVulnerable(currentTick = 500L, windowTicks = 1200L))
        assertFalse(state.isVulnerable(currentTick = 1301L, windowTicks = 1200L))

        val clearedByHealth = state.clearIfRecovered(currentTick = 200L, atFullHealth = true, windowTicks = 1200L)
        assertEquals(RelapseState.NONE, clearedByHealth)

        val clearedByTime = state.clearIfRecovered(currentTick = 1400L, atFullHealth = false, windowTicks = 1200L)
        assertEquals(RelapseState.NONE, clearedByTime)
    }

    @Test
    fun `relapse from LIGHT escalates to MEDIUM at 25pct on 2nd fall, 50pct on 3rd, and 100pct on 5th`() {
        val afterFirstRevive = RelapseState(
            lastRevivedStage = DownedStage.LIGHT,
            lastReviveTick = 100L,
            lightFallCount = 1,
            reachedFullHealthSinceRevive = false
        )
        // 2nd fall: chance = 0.25 -> roll 0.20 triggers MEDIUM, roll 0.30 stays LIGHT
        assertEquals(DownedStage.MEDIUM, RelapseCalculator.resolveInitialStage(afterFirstRevive, 200L, config, 0.20).first)
        assertEquals(DownedStage.LIGHT, RelapseCalculator.resolveInitialStage(afterFirstRevive, 200L, config, 0.30).first)

        // 3rd fall: chance = 0.50
        val afterSecond = afterFirstRevive.copy(lightFallCount = 2)
        assertEquals(DownedStage.MEDIUM, RelapseCalculator.resolveInitialStage(afterSecond, 200L, config, 0.45).first)
        assertEquals(DownedStage.LIGHT, RelapseCalculator.resolveInitialStage(afterSecond, 200L, config, 0.55).first)

        // 5th fall: guaranteed 100% MEDIUM even on roll 0.999
        val afterFourth = afterFirstRevive.copy(lightFallCount = 4)
        assertEquals(DownedStage.MEDIUM, RelapseCalculator.resolveInitialStage(afterFourth, 200L, config, 0.999).first)
    }

    @Test
    fun `relapse from MEDIUM falls directly into MEDIUM and from SEVERE directly into SEVERE`() {
        val fromMedium = RelapseState(DownedStage.MEDIUM, 100L, 1, false)
        assertEquals(DownedStage.MEDIUM, RelapseCalculator.resolveInitialStage(fromMedium, 300L, config, 0.99).first)

        val fromSevere = RelapseState(DownedStage.SEVERE, 100L, 1, false)
        assertEquals(DownedStage.SEVERE, RelapseCalculator.resolveInitialStage(fromSevere, 300L, config, 0.99).first)
    }

    @Test
    fun `DownedIncidentLog resolves real culprit through fallback chain skipping timeout markers`() {
        val empty = DownedIncidentLog.EMPTY
        assertNull(empty.resolveFinalCulprit())

        // Downed by Zombie -> worsened to MEDIUM by timeout -> worsened to SEVERE by timeout -> died by timeout
        val bleedoutLog = DownedIncidentLog.EMPTY
            .recordDowned("Zombie")
            .recordWorsenedToMedium(null, byTimeout = true)
            .recordWorsenedToSevere(null, byTimeout = true)
            .recordKilled(null, byTimeout = true)
        assertEquals("Zombie", bleedoutLog.resolveFinalCulprit())

        // Downed by Zombie -> worsened to SEVERE by Skeleton -> died by timeout => Skeleton is culprit
        val skeletonEscalated = DownedIncidentLog.EMPTY
            .recordDowned("Zombie")
            .recordWorsenedToMedium(null, byTimeout = true)
            .recordWorsenedToSevere("Skeleton", byTimeout = false)
            .recordKilled(null, byTimeout = true)
        assertEquals("Skeleton", skeletonEscalated.resolveFinalCulprit())

        // Finished in SEVERE by Creeper => Creeper is culprit
        val creeperKill = skeletonEscalated.recordKilled("Creeper", byTimeout = false)
        assertEquals("Creeper", creeperKill.resolveFinalCulprit())
    }
}
