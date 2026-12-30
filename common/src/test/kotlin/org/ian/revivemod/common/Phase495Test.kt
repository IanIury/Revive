package org.ian.revivemod.common

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.revive.MainHandItemKind
import org.ian.revivemod.common.revive.ReviveManager
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.BodyRegionCalculator
import org.ian.revivemod.common.trauma.LuckTraumaCalculator
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.trauma.TraumaTreatmentType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase495Test {

    // -------------------------------------------------------------------------
    // 1. 6-Part BodyRegion + Worst-Per-Part Downed Duration Reduction (Cap 50%)
    // -------------------------------------------------------------------------

    @Test
    fun `BodyRegion has 6 distinct parts with left-right differentiation and legacy alias compatibility`() {
        assertEquals(6, BodyRegion.entries.size)
        assertEquals(BodyRegion.LEFT_ARM, BodyRegionCalculator.inferRegion(hitRelativeY = 0.55, isLateralHit = true, category = DamageCategory.PHYSICAL, lateralSide = -1))
        assertEquals(BodyRegion.RIGHT_ARM, BodyRegionCalculator.inferRegion(hitRelativeY = 0.55, isLateralHit = true, category = DamageCategory.PHYSICAL, lateralSide = 1))
        assertEquals(BodyRegion.LEFT_LEG, BodyRegionCalculator.inferRegion(hitRelativeY = 0.20, isLateralHit = false, category = DamageCategory.PHYSICAL, lateralSide = -1))
        assertEquals(BodyRegion.RIGHT_LEG, BodyRegionCalculator.inferRegion(hitRelativeY = 0.20, isLateralHit = false, category = DamageCategory.PHYSICAL, lateralSide = 1))
        assertEquals(BodyRegion.LEFT_LEG, BodyRegionCalculator.inferRegion(category = DamageCategory.FALL, lateralSide = -1))
        assertEquals(BodyRegion.RIGHT_LEG, BodyRegionCalculator.inferRegion(category = DamageCategory.FALL, lateralSide = 1))
        // Legacy aliases still deserialize cleanly
        assertEquals(BodyRegion.RIGHT_ARM, BodyRegion.fromName("arms"))
        assertEquals(BodyRegion.RIGHT_LEG, BodyRegion.fromName("legs"))
    }

    @Test
    fun `pre-existing traumas reduce base downed duration using worst trauma per body part capped at 50 percent`() {
        val config = ReviveConfigData.DEFAULT // LIGHT=3.3%, MEDIUM=5.0%, SEVERE=8.3%, cap=50%

        // Multiple traumas on the SAME part (HEAD: LIGHT + SEVERE) count ONLY the worst (SEVERE = 8.3%)!
        val mixed = ActiveTraumas(
            listOf(
                ActiveTraumaEntry(TraumaRegistry.ID_CONCUSSION, TraumaSeverity.LIGHT, BodyRegion.HEAD, DamageCategory.PHYSICAL, 1, 1000, 1000),
                ActiveTraumaEntry(TraumaRegistry.ID_CONCUSSION, TraumaSeverity.SEVERE, BodyRegion.HEAD, DamageCategory.EXPLOSION, 1, 5000, 5000),
                ActiveTraumaEntry(TraumaRegistry.ID_LACERATION, TraumaSeverity.MEDIUM, BodyRegion.LEFT_ARM, DamageCategory.PHYSICAL, 1, 2000, 2000),
                ActiveTraumaEntry(TraumaRegistry.ID_FRACTURE, TraumaSeverity.LIGHT, BodyRegion.RIGHT_LEG, DamageCategory.FALL, 1, 1000, 1000)
            )
        )
        // Expected: 0.083 (HEAD) + 0.050 (LEFT_ARM) + 0.033 (RIGHT_LEG) = 0.166
        assertEquals(0.166, mixed.computeDownedDurationReduction(config), 1e-4)

        // All 6 parts SEVERE -> 6 * 0.083 = 0.498 (within 50% cap); with higher per-part config it clamps strictly at 0.50!
        val allSixSevere = ActiveTraumas(
            BodyRegion.entries.map { region ->
                ActiveTraumaEntry(TraumaRegistry.ID_LACERATION, TraumaSeverity.SEVERE, region, DamageCategory.PHYSICAL, 1, 5000, 5000)
            }
        )
        assertEquals(0.498, allSixSevere.computeDownedDurationReduction(config), 1e-4)
        val highPerPartConfig = config.copy(traumaDownedReductionSevere = 0.15, traumaDownedReductionMaxCap = 0.50)
        assertEquals(0.50, allSixSevere.computeDownedDurationReduction(highPerPartConfig), 1e-4)

        // Applied on knockdown together with downed_duration_multiplier attribute!
        val stateWithTraumas = PlayerReviveState.initial().copy(activeTraumas = allSixSevere)
        val downedRes = DownedStateMachine.onLethalDamage(
            state = stateWithTraumas,
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, -1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 10.0,
            currentTick = 100L,
            config = highPerPartConfig,
            downedDurationMultiplier = 1.5
        )
        // Base LIGHT = 600 ticks * (1 - 0.50) * 1.5 = 450 ticks
        assertEquals(450, downedRes.state.maxStageTicks)
        assertEquals(0.50, downedRes.state.traumaDurationReductionApplied, 1e-4)
    }

    // -------------------------------------------------------------------------
    // 2. Luck & Unluck (Attributes.LUCK) Trauma & QTE Integration
    // -------------------------------------------------------------------------

    @Test
    fun `positive luck lowers trauma chance from 95 percent and grants QTE miss save chance`() {
        val config = ReviveConfigData.DEFAULT // base=0.95, -0.10/pt, floor=0.15; QTE save=0.05/pt, cap=0.35

        val neutral = LuckTraumaCalculator.evaluateTraumaRoll(0.0, TraumaSeverity.MEDIUM, config, applyRandomRoll = 0.94)
        assertTrue(neutral.shouldApplyTrauma)
        assertEquals(0.95, neutral.effectiveApplyChance, 1e-4)
        assertEquals(0.0, neutral.aggravationChance, 1e-4)

        val neutralMiss = LuckTraumaCalculator.evaluateTraumaRoll(0.0, TraumaSeverity.MEDIUM, config, applyRandomRoll = 0.96)
        assertFalse(neutralMiss.shouldApplyTrauma)

        // Luck +3 -> chance = 0.95 - 0.30 = 0.65
        val luckyDodge = LuckTraumaCalculator.evaluateTraumaRoll(3.0, TraumaSeverity.MEDIUM, config, applyRandomRoll = 0.70)
        assertFalse(luckyDodge.shouldApplyTrauma)
        assertEquals(0.65, luckyDodge.effectiveApplyChance, 1e-4)

        // High Luck (+20) clamps at floor 0.15
        val highLuck = LuckTraumaCalculator.evaluateTraumaRoll(20.0, TraumaSeverity.MEDIUM, config, applyRandomRoll = 0.10)
        assertEquals(0.15, highLuck.effectiveApplyChance, 1e-4)
        assertTrue(highLuck.shouldApplyTrauma)

        // QTE Luck miss-save: Luck +4 -> 20% save chance; Luck +10 -> capped at 35%
        assertEquals(0.20, LuckTraumaCalculator.qteMissSaveChance(4.0, config), 1e-4)
        assertEquals(0.35, LuckTraumaCalculator.qteMissSaveChance(10.0, config), 1e-4)

        val qte = SelfReviveQteController.start(config, seed = 7L).copy(cursorPos = 0.01) // outside target zone!
        val saved = SelfReviveQteController.submitPress(qte, seed = 7L, luck = 4.0, luckSaveRoll = 0.10, config = config)
        assertEquals(QteAttemptOutcome.LUCK_SAVED, saved.outcome)
        assertTrue(saved.state.active)
        assertTrue(saved.state.lastLuckSaved)

        val failed = SelfReviveQteController.submitPress(qte, seed = 7L, luck = 4.0, luckSaveRoll = 0.50, config = config)
        assertEquals(QteAttemptOutcome.FAILED_ESCALATED, failed.outcome)
        assertFalse(failed.state.active)
    }

    @Test
    fun `negative luck converts excess over 100 percent into aggravation, extends duration, and weakens treatments`() {
        val config = ReviveConfigData.DEFAULT // base=0.95, +0.10/neg pt, +12% dur/neg pt, -12% treat/neg pt

        // Luck -3 -> rawChance = 0.95 + 0.30 = 1.25 -> applyChance=1.0, aggravationChance=0.25!
        val aggravated = LuckTraumaCalculator.evaluateTraumaRoll(
            luck = -3.0,
            baseSeverity = TraumaSeverity.LIGHT,
            config = config,
            applyRandomRoll = 0.99,
            aggravateRandomRoll = 0.15 // < 0.25 -> spawns aggravated!
        )
        assertTrue(aggravated.shouldApplyTrauma)
        assertTrue(aggravated.aggravatedByUnluck)
        assertEquals(TraumaSeverity.MEDIUM, aggravated.resolvedSeverity)
        assertEquals(0.25, aggravated.aggravationChance, 1e-4)

        // Duration multiplier for Luck -2 -> 1.0 + 2 * 0.12 = 1.24x
        assertEquals(1.24, LuckTraumaCalculator.traumaDurationMultiplier(-2.0, config), 1e-4)

        // Treatment effectiveness for Luck -2 -> 1.0 - 2 * 0.12 = 0.76x
        assertEquals(0.76, LuckTraumaCalculator.treatmentEffectivenessMultiplier(-2.0, config), 1e-4)

        val poisoned = ActiveTraumas(
            listOf(ActiveTraumaEntry(TraumaRegistry.ID_POISONING, TraumaSeverity.MEDIUM, BodyRegion.TORSO, DamageCategory.POISON, 1, 4000, 4000))
        )
        val neutralTreat = poisoned.applyTreatment(TraumaTreatmentType.MILK, config, luck = 0.0)
        val unluckyTreat = poisoned.applyTreatment(TraumaTreatmentType.MILK, config, luck = -3.0)
        assertTrue(
            unluckyTreat.updated.entries.first().remainingRecoveryTicks > neutralTreat.updated.entries.first().remainingRecoveryTicks,
            "Negative luck should make Milk remove less trauma duration than neutral luck"
        )

        // Verify trauma_duration_multiplier + negative luck multiply together in DownedStateMachine.revive
        val downedMedium = PlayerReviveState.initial().copy(
            stage = DownedStage.MEDIUM,
            posture = DownedPosture.SUPINE,
            remainingStageTicks = 400
        )
        val revived = DownedStateMachine.revive(
            state = downedMedium,
            currentTick = 200L,
            config = config,
            luck = -2.0,
            traumaDurationMultiplier = 1.5,
            traumaApplyRoll = 0.1,
            traumaAggravateRoll = 0.9
        )
        // Base MEDIUM = 4800 * 1.24 (luck -2) * 1.5 (attribute) = 8928 ticks
        val inflicted = revived.state.resolvedActiveTraumas().entries.first()
        assertEquals(8928, inflicted.maxRecoveryTicks)
    }

    // -------------------------------------------------------------------------
    // 3. Helper + Target Main-Hand Normal Item (+5%) vs Tool (+10%) + RP Speed Attributes
    // -------------------------------------------------------------------------

    @Test
    fun `revive sums normal item and tool penalties from both helper and downed target plus RP speed attributes`() {
        val config = ReviveConfigData.DEFAULT // LIGHT = 3.0s, normal=+5%, tool=+10%, cramped=+5%
        val manager = ReviveManager()
        val targetId = UUID.randomUUID()
        val helperId = UUID.randomUUID()

        // Helper holds Sword (+10%) AND downed target holds Torch (+5%) -> total hand penalty = +15% (+0.45s on 3.0s!)
        val session = manager.joinOrStartSession(
            targetId = targetId,
            helperId = helperId,
            targetStage = DownedStage.LIGHT,
            targetPosture = DownedPosture.SUPINE,
            anchorX = 0.0,
            anchorY = 64.0,
            anchorZ = 0.0,
            anchorYaw = 0.0,
            config = config,
            helperMainHandKind = MainHandItemKind.TOOL_OR_WEAPON,
            targetMainHandKind = MainHandItemKind.NORMAL_ITEM,
            crampedArea = true // +5% (+0.15s)
        )!!

        val breakdown = ReviveManager.computePenaltyBreakdown(session, DownedStage.LIGHT, config)
        assertEquals(3.0, breakdown.baseSeconds, 1e-4)
        assertEquals(0.45, breakdown.handAddedSeconds, 1e-4)
        assertEquals(0.15, breakdown.crampedAddedSeconds, 1e-4)
        assertEquals(3.60, breakdown.effectiveTotalSeconds, 1e-4)
        assertTrue(breakdown.hasToolPenalty)
        assertTrue(breakdown.hasNormalItemPenalty)

        // Effective speed multiplier = 1.0 / (1.0 + 0.15 + 0.05) = 1.0 / 1.20
        assertEquals(1.0 / 1.20, ReviveManager.computeEffectiveSpeedMultiplier(session, config), 1e-4)

        // Applying revive_speed_multiplier=2.0 (helper) and revived_speed_multiplier=1.5 (target) -> 3.0x faster!
        manager.updateHelperMainHandKind(targetId, helperId, MainHandItemKind.EMPTY, speedMultiplier = 2.0)
        manager.updateTargetAttributes(targetId, MainHandItemKind.EMPTY, revivedSpeedMultiplier = 1.5)
        val fastSession = manager.getSessionForTarget(targetId)!!.copy(crampedArea = false)
        assertEquals(3.0, ReviveManager.computeEffectiveSpeedMultiplier(fastSession, config), 1e-4)
    }
}
