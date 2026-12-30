package org.ian.revivemod.common

import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.ui.ConfigCategory
import org.ian.revivemod.common.forensics.AutopsyDegradationTier
import org.ian.revivemod.common.forensics.AutopsyReportBuilder
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.state.DownedWaterController
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

/**
 * Phase 7.5A unit test suite covering:
 * - Permission-aware ConfigCategory sidebar ordering (CLIENT first for non-OPs)
 * - Unified client/server interaction reach metrics
 * - DownedWaterController swimming, sinking, unarmored SEVERE partial buoyancy, and Life Vest inflation
 * - Dog Tag preserving identity at >= 75% skeletal decomposition
 * - Rescue Harness cutting carry weight slowdown penalty in half
 */
class Phase75ATest {

    @Test
    fun `ConfigCategory orderedForPermission pins CLIENT first for non-OPs and OVERVIEW first for OPs`() {
        val opOrder = ConfigCategory.orderedForPermission(canEditServer = true)
        assertEquals(ConfigCategory.OVERVIEW, opOrder.first())
        assertEquals(ConfigCategory.CLIENT, opOrder.last())
        assertEquals(ConfigCategory.entries.size, opOrder.size)

        val playerOrder = ConfigCategory.orderedForPermission(canEditServer = false)
        assertEquals(ConfigCategory.CLIENT, playerOrder.first())
        assertEquals(ConfigCategory.OVERVIEW, playerOrder[1])
        assertEquals(ConfigCategory.entries.size, playerOrder.size)
    }

    @Test
    fun `unified interaction reach metrics keep server latency tolerance strictly above client HUD reach`() {
        val cfg = ReviveConfigData.DEFAULT.copy(reviveRangeBlocks = 1.7)
        val clientRevive = ScaleAwareMetrics.effectiveReviveReach(cfg, 1.0, 1.0, isServerValidation = false)
        val serverRevive = ScaleAwareMetrics.effectiveReviveReach(cfg, 1.0, 1.0, isServerValidation = true)
        assertEquals(1.7, clientRevive, 1e-6)
        assertEquals(1.7 + ScaleAwareMetrics.SERVER_REACH_LATENCY_MARGIN, serverRevive, 1e-6)

        val clientCarry = ScaleAwareMetrics.effectiveCarryReach(1.0, 1.0, cfg, isServerValidation = false)
        val serverCarry = ScaleAwareMetrics.effectiveCarryReach(1.0, 1.0, cfg, isServerValidation = true)
        assertEquals(ScaleAwareMetrics.BASE_CARRY_REACH_BLOCKS, clientCarry, 1e-6)
        assertTrue(serverCarry > clientCarry)
    }

    @Test
    fun `DownedWaterController supports LIGHT PRONE swimming, MEDIUM reduced control, and SEVERE sinking vs unarmored buoyancy`() {
        val cfg = ReviveConfigData.DEFAULT

        // 1. LIGHT + PRONE swims horizontally at ~70% vanilla swim speed and rises with Space
        val lightProneUp = DownedWaterController.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            holdingUp = true,
            holdingDown = false,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertTrue(lightProneUp.vy > 0.04)
        assertEquals(DownedWaterController.BASE_VANILLA_SWIM_SPEED * 0.70, lightProneUp.vz, 1e-5)

        // 2. LIGHT + SUPINE sinks faster with Shift and drifts slowly horizontally
        val lightSupineDown = DownedWaterController.calculate(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            holdingUp = false,
            holdingDown = true,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertTrue(lightSupineDown.vy < -0.05)
        assertTrue(lightSupineDown.vz > 0.0 && lightSupineDown.vz < lightProneUp.vz)

        // 3. MEDIUM has strictly lower swim speed & upward lift than LIGHT
        val mediumUp = DownedWaterController.calculate(
            stage = DownedStage.MEDIUM,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 1.0,
            holdingUp = true,
            holdingDown = false,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertTrue(mediumUp.vz > 0.0 && mediumUp.vz < lightProneUp.vz)
        assertTrue(mediumUp.vy > 0.0 && mediumUp.vy < lightProneUp.vy)

        // 4. SEVERE cannot swim horizontally; armored sinks much faster than unarmored SUPINE partial buoyancy
        val severeArmored = DownedWaterController.calculate(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 1.0,
            desiredMoveZ = 1.0,
            holdingUp = true,
            holdingDown = false,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 20.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        val severeUnarmoredSupine = DownedWaterController.calculate(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.SUPINE,
            bodyYaw = 0.0,
            desiredMoveX = 1.0,
            desiredMoveZ = 1.0,
            holdingUp = false,
            holdingDown = false,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 0.0,
            hasLifeVestEquipped = false,
            lifeVestInflated = false,
            config = cfg
        )
        assertEquals(0.0, severeArmored.vx, 1e-6)
        assertEquals(0.0, severeArmored.vz, 1e-6)
        assertTrue(severeArmored.vy < severeUnarmoredSupine.vy)
    }

    @Test
    fun `inflated Life Vest brings even heavily armored SEVERE players up to the water surface`() {
        val cfg = ReviveConfigData.DEFAULT
        val inflatedSevere = DownedWaterController.calculate(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.PRONE,
            bodyYaw = 0.0,
            desiredMoveX = 0.0,
            desiredMoveZ = 0.0,
            holdingUp = false,
            holdingDown = true,
            isSubmerged = true,
            isAtWaterSurface = false,
            armorPoints = 20.0,
            hasLifeVestEquipped = true,
            lifeVestInflated = true,
            config = cfg
        )
        assertTrue(inflatedSevere.vy > 0.07)
        assertFalse(inflatedSevere.canInflateLifeVest)

        assertTrue(DownedWaterController.canManuallyInflateLifeVest(DownedStage.LIGHT, true, true, false))
        assertTrue(DownedWaterController.canManuallyInflateLifeVest(DownedStage.MEDIUM, true, true, false))
        assertFalse(DownedWaterController.canManuallyInflateLifeVest(DownedStage.SEVERE, true, true, false))
        assertTrue(DownedWaterController.shouldAutoInflateLifeVest(DownedStage.SEVERE, true, true, false, cfg.copy(autoInflateLifeVestInWater = true)))
    }

    @Test
    fun `Dog Tag preserves victim identification flag even at skeletal decomposition and Rescue Harness mitigates carry weight`() {
        val report = AutopsyReportBuilder.build(
            events = listOf(ForensicEventRecord("death", "Bandit", true, ForensicWeaponClass.BLADED_SWORD)),
            decompositionProgress = 0.92,
            detailLevel = ForensicDetailLevel.FULL,
            hasDogTag = true
        )
        assertEquals(AutopsyDegradationTier.SKELETAL_ONLY, report.degradationTier)
        assertTrue(report.dogTagPreservedIdentity)

        val heavyWeight = 2.4
        val withoutHarness = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(
            mode = CarryMode.PRINCESS_CARRY,
            carriedWeight = heavyWeight,
            carrierHasRescueHarness = false
        )
        val withHarness = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(
            mode = CarryMode.PRINCESS_CARRY,
            carriedWeight = heavyWeight,
            carrierHasRescueHarness = true
        )
        assertTrue(withHarness > withoutHarness)
    }
}
