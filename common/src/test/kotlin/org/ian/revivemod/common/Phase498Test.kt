package org.ian.revivemod.common

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.BackCrawlController
import org.ian.revivemod.common.state.BackCrawlState
import org.ian.revivemod.common.state.DownedMovementCalculator
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.ProneCrawlController
import org.ian.revivemod.common.state.ProneCrawlState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.state.TimerModifierCalculator
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.LuckTraumaCalculator
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.trauma.TraumaTreatmentType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase498Test {

    // -------------------------------------------------------------------------
    // PART 1: downed_timer_resistance Fix + 6 New RP Attributes
    // -------------------------------------------------------------------------

    @Test
    fun `downed_timer_resistance supports positive and negative values cleanly and never freezes timer at zero`() {
        val config = ReviveConfigData.DEFAULT

        // Pure attribute speed multiplier curve
        assertEquals(1.0, TimerModifierCalculator.computeAttributeSpeedMultiplier(0.0), 1e-6)
        assertEquals(0.5, TimerModifierCalculator.computeAttributeSpeedMultiplier(0.5), 1e-6)
        assertEquals(0.15, TimerModifierCalculator.computeAttributeSpeedMultiplier(0.85), 1e-6)
        assertEquals(0.15, TimerModifierCalculator.computeAttributeSpeedMultiplier(1.0), 1e-6)
        assertEquals(0.15, TimerModifierCalculator.computeAttributeSpeedMultiplier(5.0), 1e-6)
        assertEquals(1.5, TimerModifierCalculator.computeAttributeSpeedMultiplier(-0.5), 1e-6)
        assertEquals(2.0, TimerModifierCalculator.computeAttributeSpeedMultiplier(-1.0), 1e-6)
        assertEquals(3.0, TimerModifierCalculator.computeAttributeSpeedMultiplier(-2.0), 1e-6)
        assertEquals(3.0, TimerModifierCalculator.computeAttributeSpeedMultiplier(-3.0), 1e-6)

        // Full calculate() with extreme resistance (+1.0 + stationary + full HP + full food) still >= 0.15x!
        val extremeSlow = TimerModifierCalculator.calculate(
            isBeingRevived = false,
            isStationary = true,
            hasFullStageHealth = true,
            hasFullFood = true,
            attributeResistance = 1.0,
            config = config
        )
        assertFalse(extremeSlow.paused)
        assertEquals(0.15, extremeSlow.tickRate, 1e-6)

        // Negative resistance (-1.0) with no survival bonuses -> 2.0x bleedout rate!
        val fastBleed = TimerModifierCalculator.calculate(
            isBeingRevived = false,
            isStationary = false,
            hasFullStageHealth = false,
            hasFullFood = false,
            attributeResistance = -1.0,
            config = config
        )
        assertEquals(2.0, fastBleed.tickRate, 1e-6)

        // End-to-end DownedStateMachine tick check: even at resistance=1.0, timer continues ticking down!
        var state = PlayerReviveState.initial().copy(
            stage = DownedStage.LIGHT,
            remainingStageTicks = 100,
            maxStageTicks = 100
        )
        for (t in 1L..20L) {
            state = DownedStateMachine.tick(state, t, config, attributeResistance = 1.0).state
        }
        assertTrue(state.remainingStageTicks < 100, "Timer MUST keep ticking even when downed_timer_resistance >= 1.0")
        assertEquals(97, state.remainingStageTicks) // 20 * 0.15 = 3 ticks deducted

        // Negative resistance (-1.0) deducts 2 ticks per server tick (20 ticks -> 40 deducted!)
        var fastState = PlayerReviveState.initial().copy(
            stage = DownedStage.LIGHT,
            remainingStageTicks = 100,
            maxStageTicks = 100
        )
        for (t in 1L..20L) {
            fastState = DownedStateMachine.tick(fastState, t, config, attributeResistance = -1.0).state
        }
        assertEquals(60, fastState.remainingStageTicks)
    }

    @Test
    fun `new RP attributes scale crawl speed, climb speed, entry health with 1f floor, trauma resistance, treatment efficacy, and QTE window`() {
        val config = ReviveConfigData.DEFAULT

        // 1. downed_crawl_speed_multiplier (PRONE + SUPINE Back Crawl)
        val proneBase = ProneCrawlController.tick(ProneCrawlState.IDLE, DownedStage.LIGHT, DownedPosture.PRONE, 0.0, 0.0, 1.0, config, crawlSpeedMultiplier = 1.0)
        val proneFast = ProneCrawlController.tick(ProneCrawlState.IDLE, DownedStage.LIGHT, DownedPosture.PRONE, 0.0, 0.0, 1.0, config, crawlSpeedMultiplier = 2.0)
        assertEquals(proneBase.velocity.length() * 2.0, proneFast.velocity.length(), 1e-5)

        val bcBase = BackCrawlController.tickFromForwardBackwardInput(BackCrawlState.IDLE, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 1.0, config, crawlSpeedMultiplier = 1.0)
        val bcFast = BackCrawlController.tickFromForwardBackwardInput(BackCrawlState.IDLE, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 1.0, config, crawlSpeedMultiplier = 2.0)
        assertEquals(bcBase.velocity.length() * 2.0, bcFast.velocity.length(), 1e-5)
        assertTrue(
            DownedMovementCalculator.maxAllowedSpeed(DownedStage.LIGHT, DownedPosture.PRONE, config, crawlSpeedMultiplier = 2.0) >
                DownedMovementCalculator.maxAllowedSpeed(DownedStage.LIGHT, DownedPosture.PRONE, config, crawlSpeedMultiplier = 1.0)
        )

        // 2. downed_climb_speed_multiplier
        val climbSlow = LedgeClimbController.tick(
            LedgeClimbState.IDLE, DownedStage.LIGHT, DownedPosture.PRONE, 0.0, 0.0, true, true, 1.0, true,
            0.0, 64.0, 0.0, 0.0, 1.0, config, climbSpeedMultiplier = 1.0
        )
        val climbFast = LedgeClimbController.tick(
            LedgeClimbState.IDLE, DownedStage.LIGHT, DownedPosture.PRONE, 0.0, 0.0, true, true, 1.0, true,
            0.0, 64.0, 0.0, 0.0, 1.0, config, climbSpeedMultiplier = 2.0
        )
        assertEquals(climbSlow.state.progress * 2.0, climbFast.state.progress, 1e-6)

        // 3. downed_health_bonus (minimum 1.0f = half heart!)
        assertEquals(10.0f, config.entryHealthFor(DownedStage.LIGHT, downedHealthBonus = 4.0), 1e-4f)
        assertEquals(2.0f, config.entryHealthFor(DownedStage.LIGHT, downedHealthBonus = -4.0), 1e-4f)
        val lowBaseCfg = config.copy(lightEntryHealth = 2.0f)
        assertEquals(1.0f, lowBaseCfg.entryHealthFor(DownedStage.LIGHT, downedHealthBonus = -4.0), 1e-4f)

        // 4. trauma_resistance combined with Luck
        val immune = LuckTraumaCalculator.evaluateTraumaRoll(
            luck = 0.0, baseSeverity = TraumaSeverity.MEDIUM, config = config, applyRandomRoll = 0.01, traumaResistance = 1.0
        )
        assertFalse(immune.shouldApplyTrauma)
        assertEquals(0.0, immune.effectiveApplyChance, 1e-6)

        val vulnerable = LuckTraumaCalculator.evaluateTraumaRoll(
            luck = 0.0, baseSeverity = TraumaSeverity.LIGHT, config = config,
            applyRandomRoll = 0.5, aggravateRandomRoll = 0.2, traumaResistance = -0.50
        )
        // base 0.95 - (-0.50) = 1.45 -> applyChance=1.0, aggravationChance=0.45 -> aggravates to MEDIUM!
        assertTrue(vulnerable.shouldApplyTrauma)
        assertTrue(vulnerable.aggravatedByUnluck)
        assertEquals(TraumaSeverity.MEDIUM, vulnerable.resolvedSeverity)
        assertEquals(0.45, vulnerable.aggravationChance, 1e-4)

        // 5. treatment_efficacy_multiplier (consumables + bed rest)
        val injured = ActiveTraumas(
            listOf(ActiveTraumaEntry(TraumaRegistry.ID_POISONING, TraumaSeverity.MEDIUM, BodyRegion.TORSO, DamageCategory.POISON, 1, 2000, 2000))
        )
        val normTreat = injured.applyTreatment(TraumaTreatmentType.MILK, config, treatmentEfficacyMultiplier = 1.0)
        val boostedTreat = injured.applyTreatment(TraumaTreatmentType.MILK, config, treatmentEfficacyMultiplier = 2.0)
        assertTrue(boostedTreat.updated.entries.first().remainingRecoveryTicks < normTreat.updated.entries.first().remainingRecoveryTicks)

        val bedNorm = injured.tickAll(isSleepingInBed = true, config = config, treatmentEfficacyMultiplier = 1.0)
        val bedBoost = injured.tickAll(isSleepingInBed = true, config = config, treatmentEfficacyMultiplier = 2.0)
        assertEquals(2000 - 5, bedNorm.entries.first().remainingRecoveryTicks)
        assertEquals(2000 - 10, bedBoost.entries.first().remainingRecoveryTicks)

        // 6. self_revive_window_bonus
        val (sNorm, eNorm) = SelfReviveQteController.buildTargetZone(0, seed = 10L, windowBonus = 0.0)
        val (sWide, eWide) = SelfReviveQteController.buildTargetZone(0, seed = 10L, windowBonus = 0.5)
        val (sNarrow, eNarrow) = SelfReviveQteController.buildTargetZone(0, seed = 10L, windowBonus = -0.5)
        assertTrue((eWide - sWide) > (eNorm - sNorm))
        assertTrue((eNarrow - sNarrow) < (eNorm - sNorm))
    }

    // -------------------------------------------------------------------------
    // PART 3: QTE Monotonic Clock, Hit Forgiveness Margin & Server Validation
    // -------------------------------------------------------------------------

    @Test
    fun `SelfReviveQteController uses continuous monotonic clock, forgiveness margin, and latency-validated client pos`() {
        val config = ReviveConfigData.DEFAULT.copy(selfReviveHitForgiveness = 0.025)
        val started = SelfReviveQteController.start(config, seed = 123L)

        // Monotonic cursor advances continuously and bounces cleanly inside [0.0, 1.0]
        val pos0 = SelfReviveQteController.evaluateCursorPos(started, 0.0)
        val posQuarterSec = SelfReviveQteController.evaluateCursorPos(started, 0.25)
        val posAfterBounce = SelfReviveQteController.evaluateCursorPos(started, 1.80)
        assertEquals(started.stageAnchorPos, pos0, 1e-6)
        assertTrue(posQuarterSec > pos0 && posQuarterSec <= 1.0)
        assertTrue(posAfterBounce in 0.0..1.0)

        // Forgiveness margin (~0.025 + 2/172 ≈ 0.0366) makes touching the edge of the green zone count as a fair hit!
        val slightlyOutsideLeft = started.targetZoneStart - 0.020
        val slightlyOutsideRight = started.targetZoneEnd + 0.020
        val clearlyOutside = started.targetZoneStart - 0.12
        assertTrue(SelfReviveQteController.isHit(slightlyOutsideLeft, started.targetZoneStart, started.targetZoneEnd, config))
        assertTrue(SelfReviveQteController.isHit(slightlyOutsideRight, started.targetZoneStart, started.targetZoneEnd, config))
        assertFalse(SelfReviveQteController.isHit(clearlyOutside, started.targetZoneStart, started.targetZoneEnd, config))

        // Server latency validation: if server cursor has moved slightly past zone due to ping,
        // but clientCursorPos was inside the zone AND within latency tolerance -> accepts clientCursorPos as HIT!
        val zoneMid = (started.targetZoneStart + started.targetZoneEnd) * 0.5
        val exactTimeToZoneMid = (zoneMid - started.stageAnchorPos) / started.cursorSpeedPerSecond
        val serverLateTime = exactTimeToZoneMid + 0.14 // 140ms ping delay on server
        val serverEvalFair = SelfReviveQteController.evaluateServerAttempt(
            serverState = started,
            serverElapsedSeconds = serverLateTime,
            clientCursorPos = zoneMid,
            seed = 123L,
            config = config
        )
        assertTrue(serverEvalFair.usedClientPosition, "Fair ping delay should be accepted within latency tolerance")
        assertEquals(QteAttemptOutcome.HIT_STAGE, serverEvalFair.outcome)

        // Anti-cheat: if server is way off at elapsed=0.0 (pos=0.04) and client spoofs zoneMid (e.g. >0.45 away), reject spoof!
        val spoofedState = started.copy(targetZoneStart = 0.70, targetZoneEnd = 0.85, stageAnchorPos = 0.04)
        val serverEvalSpoof = SelfReviveQteController.evaluateServerAttempt(
            serverState = spoofedState,
            serverElapsedSeconds = 0.01,
            clientCursorPos = 0.77,
            seed = 123L,
            config = config
        )
        assertFalse(serverEvalSpoof.usedClientPosition, "Blatantly spoofed cursor position outside latency tolerance must be rejected")
        assertEquals(QteAttemptOutcome.FAILED_ESCALATED, serverEvalSpoof.outcome)
    }
}
