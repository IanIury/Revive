package org.ian.revivemod.common.state

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class TimerModifierAndCheckpointTest {

    private val config = ReviveConfigData(
        lightDurationTicks = 600,
        halfKneelingCheckpointProgress = 0.50,
        halfKneelingTimerTicks = 600, // 30s
        lightReviveSeconds = 2.0,     // 40 ticks
        selfStandupSlowFactor = 4.0,  // 160 ticks full, 80 ticks from 50%
        stationaryTimerReduction = 0.25,
        fullHealthTimerReduction = 0.05,
        fullFoodTimerReduction = 0.05
    )

    @Test
    fun `timer pauses completely when being revived and applies survival and attribute reductions otherwise`() {
        val paused = TimerModifierCalculator.calculate(
            isBeingRevived = true,
            isStationary = true,
            hasFullStageHealth = true,
            hasFullFood = true,
            attributeResistance = 0.20,
            config = config
        )
        assertTrue(paused.paused)
        assertEquals(0.0, paused.tickRate, 1e-6)

        val bonuses = TimerModifierCalculator.calculate(
            isBeingRevived = false,
            isStationary = true,
            hasFullStageHealth = true,
            hasFullFood = true,
            attributeResistance = 0.10,
            config = config
        )
        assertFalse(bonuses.paused)
        // 0.25 + 0.05 + 0.05 + 0.10 = 0.45 reduction -> 0.55 tickRate
        assertEquals(0.45, bonuses.totalReduction, 1e-6)
        assertEquals(0.55, bonuses.tickRate, 1e-6)
        assertTrue(bonuses.hasActiveReduction)
    }

    @Test
    fun `DownedStateMachine pauses timer during revive and slows down with stationary plus attribute bonuses`() {
        var state = DownedStateMachine.forceStage(
            PlayerReviveState.initial(),
            DownedStage.LIGHT,
            currentTick = 0L,
            config = config
        ).state
        assertEquals(600, state.remainingStageTicks)

        // 10 ticks being revived -> remaining ticks MUST stay 600!
        for (i in 1..10) {
            state = DownedStateMachine.tick(state, i.toLong(), config, isBeingRevived = true).state
        }
        assertEquals(600, state.remainingStageTicks)

        // 20 ticks stationary (0.75x rate) -> deducts exactly 15 ticks (600 -> 585)
        for (i in 11..30) {
            state = DownedStateMachine.tick(state, i.toLong(), config, isBeingRevived = false, isStationary = true).state
        }
        assertEquals(585, state.remainingStageTicks)
    }

    @Test
    fun `LIGHT 50pct HALF_KNEELING checkpoint sets timer to 30s, allows slow self-standup, and drop back to ground`() {
        val downed = PlayerReviveState(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            remainingStageTicks = 120,
            maxStageTicks = 600
        )

        val entered = DownedStateMachine.enterHalfKneelingCheckpoint(downed, progress = 0.52, config = config)
        assertEquals(TransitionOutcome.ENTERED_HALF_KNEELING, entered.outcome)
        assertEquals(DownedPosture.HALF_KNEELING, entered.state.posture)
        assertEquals(600, entered.state.remainingStageTicks) // adjusted to 30s
        assertTrue(entered.state.checkpointReached)

        // Pressing Roll in HALF_KNEELING drops cleanly back to ground at 0% with drop-back animation
        val dropped = DownedStateMachine.requestRoll(entered.state, config, currentTick = 50L)
        assertEquals(TransitionOutcome.DROPPED_TO_GROUND, dropped.outcome)
        assertEquals(DownedPosture.SUPINE, dropped.state.posture)
        assertEquals(0.0, dropped.state.checkpointProgress, 1e-6)
        assertTrue(dropped.state.isDroppingBack)

        // Self-standup from 50% in LIGHT completes revive at 4x slower speed (80 ticks from 0.50 -> 1.0)
        var kneeling = entered.state.copy(checkpointProgress = 0.50, selfStandingUp = true)
        var revived = false
        for (t in 1..85) {
            val res = DownedStateMachine.tick(kneeling, t.toLong(), config)
            if (res.outcome == TransitionOutcome.REVIVED) {
                revived = true
                assertEquals(DownedStage.ALIVE, res.state.stage)
                break
            }
            kneeling = res.state
        }
        assertTrue(revived, "Self-standup from HALF_KNEELING should complete revive to ALIVE")
    }
}
