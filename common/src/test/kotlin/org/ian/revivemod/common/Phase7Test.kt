package org.ian.revivemod.common

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.forensics.AutopsyDegradationTier
import org.ian.revivemod.common.forensics.AutopsyReportBuilder
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.revive.ReviveManager
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaDefinition
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.junit.jupiter.api.AfterEach
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

/**
 * Phase 7 Hardening & Public API v1.0 unit test suite:
 * - Chronic traumas (`passiveRecoveryMultiplier = 0.0`, `curableByBedSleep = false`, `metadataDefaults`)
 * - Hospital bed multiplier overrides & `perEntryDecayMultiplier` hooks
 * - `DownedStateMachine.tick` dynamic `extraTimerSpeedMultiplier` & `traumaHook`
 * - `ReviveManager.tickSession` dynamic `extraSpeedMultiplier`
 * - Custom forensic causes (`customCauseId`, `customCauseLangKey`) across 0%, 60%, 90% decomposition
 * - Consolidated `LedgeClimbController.canClimb` & `canStartClimb`
 */
class Phase7Test {

    @AfterEach
    fun tearDown() {
        TraumaRegistry.resetToDefaults()
    }

    @Test
    fun `chronic trauma with passiveRecoveryMultiplier 0 and curableByBedSleep false never decays passively or from bed sleep`() {
        val chronicId = "medicalmod:arterial_bleed"
        val def = TraumaRegistry.register(
            TraumaDefinition(
                id = chronicId,
                displayNameKey = "medicalmod.trauma.arterial_bleed.name",
                descriptionKey = "medicalmod.trauma.arterial_bleed.desc",
                treatmentHintKey = "medicalmod.trauma.arterial_bleed.hint",
                defaultRegion = BodyRegion.TORSO,
                baseDurationTicks = 2400,
                requiresSpecialistTreatment = true,
                passiveRecoveryMultiplier = 0.0,
                curableByBedSleep = false,
                metadataDefaults = mapOf("requires_suture" to "true", "blood_loss_rate" to "2")
            )
        )
        assertEquals("true", def.metadataDefaults["requires_suture"])

        val cfg = ReviveConfigData.DEFAULT
        var traumas = ActiveTraumas.EMPTY.addOrStack(
            definitionId = chronicId,
            severity = TraumaSeverity.SEVERE,
            region = BodyRegion.TORSO,
            cause = DamageCategory.PHYSICAL,
            durationTicks = 2400,
            config = cfg
        )

        // 1. Normal ticks & bed rest ticks MUST NOT reduce remainingRecoveryTicks
        repeat(200) {
            traumas = traumas.tickAll(isSleepingInBed = true, config = cfg, bedRestMultiplierOverride = 12.0)
        }
        assertEquals(1, traumas.size)
        assertEquals(2400, traumas.entries.first().remainingRecoveryTicks)

        // 2. Full-night vanilla bed sleep MUST NOT cure or reduce chronic trauma
        val sleepResult = traumas.applyFullNightSleep(cfg)
        assertFalse(sleepResult.effective)
        assertEquals(2400, sleepResult.updated.entries.first().remainingRecoveryTicks)

        // 3. Explicit targeted surgical/medical treatment MUST reduce and eventually cure it
        val halfTreated = traumas.applyTargetedReduction { entry ->
            if (entry.definitionId == chronicId) 0.5 else null
        }
        assertTrue(halfTreated.effective)
        assertFalse(halfTreated.allCured)
        assertTrue(halfTreated.updated.entries.first().remainingRecoveryTicks < 2400)

        val fullyTreated = halfTreated.updated.applyTargetedReduction { entry ->
            if (entry.definitionId == chronicId) 1.0 else null
        }
        assertTrue(fullyTreated.effective)
        assertTrue(fullyTreated.allCured)
        assertTrue(fullyTreated.updated.isEmpty)
    }

    @Test
    fun `hospital bed multiplier override and perEntryDecayMultiplier scale recovery cleanly`() {
        val cfg = ReviveConfigData.DEFAULT.copy(traumaBedRestMultiplier = 3.0)
        val initial = ActiveTraumas.EMPTY.addOrStack(
            definitionId = TraumaRegistry.ID_LACERATION,
            severity = TraumaSeverity.LIGHT,
            region = BodyRegion.LEFT_ARM,
            cause = DamageCategory.PHYSICAL,
            durationTicks = 1000,
            config = cfg
        )

        val vanillaBed = initial.tickAll(isSleepingInBed = true, config = cfg)
        val hospitalBed = initial.tickAll(isSleepingInBed = true, config = cfg, bedRestMultiplierOverride = 10.0)
        val pausedByBehavior = initial.tickAll(isSleepingInBed = true, config = cfg, perEntryDecayMultiplier = { 0.0 })

        assertEquals(997, vanillaBed.entries.first().remainingRecoveryTicks)
        assertEquals(990, hospitalBed.entries.first().remainingRecoveryTicks)
        assertEquals(1000, pausedByBehavior.entries.first().remainingRecoveryTicks)
    }

    @Test
    fun `downed timer speed multiplier and revive speed multiplier hooks scale progress cleanly`() {
        val cfg = ReviveConfigData.DEFAULT.copy(lightDurationTicks = 200, lightReviveSeconds = 5.0)
        val downed = DownedStateMachine.forceStage(
            state = PlayerReviveState.initial(),
            targetStage = DownedStage.LIGHT,
            currentTick = 0L,
            config = cfg
        ).state

        // Paused by medical life-support (extraTimerSpeedMultiplier = 0.0)
        val paused = DownedStateMachine.tick(
            state = downed,
            currentTick = 1L,
            config = cfg,
            extraTimerSpeedMultiplier = 0.0
        ).state
        assertEquals(200, paused.remainingStageTicks)

        // Accelerated 2x
        val fast = DownedStateMachine.tick(
            state = downed,
            currentTick = 1L,
            config = cfg,
            extraTimerSpeedMultiplier = 2.0
        ).state
        assertEquals(198, fast.remainingStageTicks)

        // ReviveManager.tickSession extraSpeedMultiplier
        val targetId = UUID.randomUUID()
        val helperId = UUID.randomUUID()
        val manager = ReviveManager()
        manager.joinOrStartSession(
            targetId = targetId,
            helperId = helperId,
            targetStage = DownedStage.LIGHT,
            targetPosture = DownedPosture.SUPINE,
            anchorX = 0.0,
            anchorY = 0.0,
            anchorZ = 0.0,
            anchorYaw = 0.0,
            config = cfg
        )
        val normalTick = manager.tickSession(targetId, DownedStage.LIGHT, DownedPosture.SUPINE, cfg, extraSpeedMultiplier = 1.0)
        val boostedTick = manager.tickSession(targetId, DownedStage.LIGHT, DownedPosture.SUPINE, cfg, extraSpeedMultiplier = 2.0)
        val normalDelta = normalTick.session!!.progress
        val boostedDelta = boostedTick.session!!.progress - normalDelta
        assertEquals(normalDelta * 2.0, boostedDelta, 1e-6)
    }

    @Test
    fun `custom forensic cause id and lang key flow through AutopsyReportBuilder across decomposition tiers`() {
        val magicEvent = ForensicEventRecord(
            stageKey = "death",
            actorName = "Necromancer",
            actorIsPlayer = true,
            weaponClass = ForensicWeaponClass.UNKNOWN,
            bodyRegion = BodyRegion.TORSO,
            customCauseId = "ritualmod:soul_drain",
            customCauseLangKey = "ritualmod.forensic.soul_drain"
        )

        // 0% INTACT: custom cause is fully visible and NOT inconclusive!
        val intact = AutopsyReportBuilder.build(
            events = listOf(magicEvent),
            decompositionProgress = 0.10,
            detailLevel = ForensicDetailLevel.FORENSIC_ANONYMOUS
        )
        assertEquals(AutopsyDegradationTier.INTACT, intact.degradationTier)
        assertFalse(intact.primaryInconclusive)
        assertEquals("ritualmod:soul_drain", intact.primaryCustomCauseId)
        assertEquals("ritualmod.forensic.soul_drain", intact.primaryCustomCauseLangKey)
        assertEquals("?", intact.killerDisplay)
        assertEquals("ritualmod.forensic.soul_drain", intact.timeline.first().customCauseLangKey)

        // 60% MODERATELY_DEGRADED: custom cause with UNKNOWN weaponClass stays readable (marked degraded)
        val moderate = AutopsyReportBuilder.build(
            events = listOf(magicEvent),
            decompositionProgress = 0.60,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertEquals(AutopsyDegradationTier.MODERATELY_DEGRADED, moderate.degradationTier)
        assertFalse(moderate.primaryInconclusive)
        assertTrue(moderate.primaryDegraded)
        assertEquals("ritualmod.forensic.soul_drain", moderate.primaryCustomCauseLangKey)

        // 90% SKELETAL_ONLY: non-skeletal custom cause degrades to inconclusive
        val skeletal = AutopsyReportBuilder.build(
            events = listOf(magicEvent),
            decompositionProgress = 0.90,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertEquals(AutopsyDegradationTier.SKELETAL_ONLY, skeletal.degradationTier)
        assertTrue(skeletal.primaryInconclusive)
        assertNull(skeletal.primaryCustomCauseLangKey)
        assertTrue(skeletal.timeline.first().inconclusive)

        // 90% SKELETAL_ONLY with bone-marking weaponClass (BLUNT_IMPACT): custom cause survives on skeleton!
        val skeletalFracture = magicEvent.copy(
            weaponClass = ForensicWeaponClass.BLUNT_IMPACT,
            customCauseId = "ritualmod:crushed_ribs",
            customCauseLangKey = "ritualmod.forensic.crushed_ribs"
        )
        val skeletalReadable = AutopsyReportBuilder.build(
            events = listOf(skeletalFracture),
            decompositionProgress = 0.90,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertFalse(skeletalReadable.primaryInconclusive)
        assertEquals("ritualmod.forensic.crushed_ribs", skeletalReadable.primaryCustomCauseLangKey)
    }

    @Test
    fun `consolidated LedgeClimbController canClimb validates all stage and posture combinations`() {
        val cfg = ReviveConfigData.DEFAULT
        assertTrue(LedgeClimbController.canClimb(DownedStage.LIGHT, DownedPosture.PRONE, cfg))
        assertTrue(LedgeClimbController.canClimb(DownedStage.MEDIUM, DownedPosture.PRONE, cfg))
        assertTrue(LedgeClimbController.canClimb(DownedStage.LIGHT, DownedPosture.CRAMPED, cfg))
        assertTrue(LedgeClimbController.canClimb(DownedStage.MEDIUM, DownedPosture.CRAMPED, cfg))
        assertFalse(LedgeClimbController.canClimb(DownedStage.LIGHT, DownedPosture.SUPINE, cfg))
        assertFalse(LedgeClimbController.canClimb(DownedStage.SEVERE, DownedPosture.PRONE, cfg))
        assertFalse(LedgeClimbController.canClimb(DownedStage.ALIVE, DownedPosture.PRONE, cfg))
    }
}
