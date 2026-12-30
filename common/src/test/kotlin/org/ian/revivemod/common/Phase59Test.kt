package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarryOffsetCalculator
import org.ian.revivemod.common.carry.CarryTargetKind
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.DownedBoundingBoxCalculator
import org.ian.revivemod.common.math.ScaleAwareMetrics
import org.ian.revivemod.common.math.ScaleRatioTier
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.revive.ReviveManager
import org.ian.revivemod.common.revive.ReviveSlotCalculator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs
import kotlin.math.hypot

class Phase59Test {

    @Test
    fun `ScaleAwareMetrics clamps scales 0_5 to 2_0 and scales downed bounding box and revive slots proportionally`() {
        val clampedCfg = ReviveConfigData.DEFAULT.copy(clampAnimationScale = true, minAnimationScale = 0.5, maxAnimationScale = 2.0)
        assertEquals(0.5, ScaleAwareMetrics.clampScale(0.1, clampedCfg), 1e-6)
        assertEquals(2.0, ScaleAwareMetrics.clampScale(4.5, clampedCfg), 1e-6)
        assertEquals(1.25, ScaleAwareMetrics.clampScale(1.25, clampedCfg), 1e-6)
        // Phase 6B default: clampAnimationScale = false preserves real player size!
        assertEquals(0.1, ScaleAwareMetrics.clampScale(0.1), 1e-6)
        assertEquals(4.5, ScaleAwareMetrics.clampScale(4.5), 1e-6)

        val smallBox = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, 0.0, scale = 0.5)
        val normBox = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, 0.0, scale = 1.0)
        val giantBox = DownedBoundingBoxCalculator.calculate(0.0, 64.0, 0.0, 0.0, scale = 2.0)

        assertEquals(DownedBoundingBoxCalculator.BODY_LENGTH * 0.5, smallBox.sizeZ, 1e-6)
        assertEquals(DownedBoundingBoxCalculator.BODY_WIDTH * 0.5, smallBox.sizeX, 1e-6)
        assertEquals(DownedBoundingBoxCalculator.BODY_HEIGHT * 0.5, smallBox.sizeY, 1e-6)

        assertEquals(DownedBoundingBoxCalculator.BODY_LENGTH * 2.0, giantBox.sizeZ, 1e-6)
        assertEquals(DownedBoundingBoxCalculator.BODY_WIDTH * 2.0, giantBox.sizeX, 1e-6)
        assertEquals(DownedBoundingBoxCalculator.BODY_HEIGHT * 2.0, giantBox.sizeY, 1e-6)

        // Revive slot distance scales proportionally with (helperScale + downedScale) * 0.5
        val slotNorm = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.SIDE_ARM_LIFT, 0, helperScale = 1.0, downedScale = 1.0)
        val slotSmall = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.SIDE_ARM_LIFT, 0, helperScale = 0.5, downedScale = 0.5)
        val slotMixed = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.SIDE_ARM_LIFT, 0, helperScale = 2.0, downedScale = 1.0)
        val slotGiant = ReviveSlotCalculator.calculateSlot(0.0, 0.0, 0.0, ReviveAnimationType.SIDE_ARM_LIFT, 0, helperScale = 2.0, downedScale = 2.0)

        val dNorm = hypot(slotNorm.x, slotNorm.z)
        assertEquals(dNorm * 0.5, hypot(slotSmall.x, slotSmall.z), 1e-6)
        assertEquals(dNorm * 1.5, hypot(slotMixed.x, slotMixed.z), 1e-6)
        assertEquals(dNorm * 2.0, hypot(slotGiant.x, slotGiant.z), 1e-6)
        assertTrue(normBox.sizeZ > smallBox.sizeZ && giantBox.sizeZ > normBox.sizeZ)
    }

    @Test
    fun `ScaleRatioTier classifies 0_5 1_0 and 2_0 pairs and selects dedicated revive animations`() {
        // SIMILAR (0.75..1.35)
        assertEquals(ScaleRatioTier.SIMILAR, ScaleAwareMetrics.classifyRatio(1.0, 1.0))
        assertEquals(ScaleRatioTier.SIMILAR, ScaleAwareMetrics.classifyRatio(0.80, 1.0))
        assertEquals(ScaleRatioTier.SIMILAR, ScaleAwareMetrics.classifyRatio(1.30, 1.0))
        assertEquals(
            ReviveAnimationType.HAND_PULL,
            ReviveAnimationType.resolveWithScale(DownedStage.LIGHT, DownedPosture.SUPINE, 1, 1.0, 1.0)
        )

        // SMALL_HELPING_LARGE (< 0.75) -> TWO_HAND_BRACED_LIFT
        assertEquals(ScaleRatioTier.SMALL_HELPING_LARGE, ScaleAwareMetrics.classifyRatio(0.5, 1.0))
        assertEquals(ScaleRatioTier.SMALL_HELPING_LARGE, ScaleAwareMetrics.classifyRatio(1.0, 2.0))
        assertEquals(ScaleRatioTier.SMALL_HELPING_LARGE, ScaleAwareMetrics.classifyRatio(0.5, 2.0))
        assertEquals(
            ReviveAnimationType.TWO_HAND_BRACED_LIFT,
            ReviveAnimationType.resolveWithScale(DownedStage.LIGHT, DownedPosture.SUPINE, 1, 0.5, 2.0)
        )

        // LARGE_HELPING_SMALL (> 1.35) -> GENTLE_PICKUP_AND_DUST
        assertEquals(ScaleRatioTier.LARGE_HELPING_SMALL, ScaleAwareMetrics.classifyRatio(2.0, 1.0))
        assertEquals(ScaleRatioTier.LARGE_HELPING_SMALL, ScaleAwareMetrics.classifyRatio(1.0, 0.5))
        assertEquals(ScaleRatioTier.LARGE_HELPING_SMALL, ScaleAwareMetrics.classifyRatio(2.0, 0.5))
        assertEquals(
            ReviveAnimationType.GENTLE_PICKUP_AND_DUST,
            ReviveAnimationType.resolveWithScale(DownedStage.MEDIUM, DownedPosture.PRONE, 1, 2.0, 0.5)
        )
    }

    @Test
    fun `small helping large applies proportional extra revive time penalty and maxCarryScaleRatio gates carry`() {
        val cfg = ReviveConfigData.DEFAULT.copy(smallHelpingLargeRevivePenalty = 0.25, maxCarryScaleRatio = 1.60)
        val pSame = ScaleAwareMetrics.computeSmallHelpingLargePenalty(1.0, 1.0, cfg)
        val pLargeSmall = ScaleAwareMetrics.computeSmallHelpingLargePenalty(2.0, 0.5, cfg)
        val pHalfToNorm = ScaleAwareMetrics.computeSmallHelpingLargePenalty(0.5, 1.0, cfg)
        val pHalfToGiant = ScaleAwareMetrics.computeSmallHelpingLargePenalty(0.5, 2.0, cfg)

        assertEquals(0.0, pSame, 1e-6)
        assertEquals(0.0, pLargeSmall, 1e-6)
        assertEquals(0.25, pHalfToNorm, 1e-6)
        assertEquals(0.50, pHalfToGiant, 1e-6)

        val mgr = ReviveManager()
        val target = UUID.randomUUID()
        val smallHelper = UUID.randomUUID()
        val session = mgr.joinOrStartSession(
            targetId = target,
            helperId = smallHelper,
            targetStage = DownedStage.LIGHT,
            targetPosture = DownedPosture.SUPINE,
            anchorX = 0.0, anchorY = 64.0, anchorZ = 0.0, anchorYaw = 0.0,
            config = cfg,
            helperScale = 0.5,
            targetScale = 2.0
        )!!
        assertEquals(ReviveAnimationType.TWO_HAND_BRACED_LIFT, session.animationType)
        val speed = ReviveManager.computeEffectiveSpeedMultiplier(session, cfg)
        assertEquals(1.0 / 1.50, speed, 1e-4)
        val breakdown = ReviveManager.computePenaltyBreakdown(session, DownedStage.LIGHT, cfg)
        assertTrue(breakdown.scaleAddedSeconds > 0.5)

        // Carry scale ratio enforcement
        val carryMgr = CarryManager()
        val tinyCarrier = UUID.randomUUID()
        val giantTarget = UUID.randomUUID()
        assertNull(
            carryMgr.startCarry(
                tinyCarrier, giantTarget, CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT,
                config = cfg, carrierScale = 0.5, carriedScale = 2.0
            ),
            "0.5 tiny player must NOT carry 2.0 giant when maxCarryScaleRatio = 1.6"
        )
        assertNotNull(
            carryMgr.startCarry(
                giantTarget, tinyCarrier, CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT,
                config = cfg, carrierScale = 2.0, carriedScale = 0.5
            ),
            "2.0 giant CAN easily carry 0.5 tiny player"
        )
        assertFalse(ScaleAwareMetrics.canCarryByScale(1.0, 2.0, cfg))
        assertTrue(ScaleAwareMetrics.canCarryByScale(1.0, 1.5, cfg))
    }

    @Test
    fun `PRINCESS_CARRY keeps carrier hands strictly underneath carried body across 0_5 1_0 and 2_0 scales`() {
        val pairs = listOf(0.5 to 0.5, 1.0 to 1.0, 2.0 to 1.0, 2.0 to 0.5)
        for ((cScale, tScale) in pairs) {
            val carrierPose = ArticulatedPoseSynthesizer.calculateCarrierPose(
                mode = CarryMode.PRINCESS_CARRY,
                carrierYawDegrees = 0f
            )
            val handPos = ArticulatedPoseSynthesizer.computeRightHandWorldPos(
                entityX = 0.0,
                entityY = 0.0,
                entityZ = 0.0,
                pose = carrierPose,
                entityScale = cScale
            )
            val offset = CarryOffsetCalculator.computeCoupledLocalOffset(
                mode = CarryMode.PRINCESS_CARRY,
                carrierScale = cScale,
                carriedScale = tScale
            )
            val carriedCenterY = offset.up
            val carriedBellyTopY = offset.up + 0.117 * tScale

            assertTrue(
                handPos.y < carriedCenterY,
                "Scale ($cScale, $tScale): carrier hand Y (${handPos.y}) must be BELOW carried body center ($carriedCenterY)"
            )
            assertTrue(
                handPos.y < carriedBellyTopY - 0.08 * cScale,
                "Scale ($cScale, $tScale): carrier hand Y (${handPos.y}) must NEVER appear above carried belly ($carriedBellyTopY)"
            )
            assertTrue(offset.forward > 0.0, "PRINCESS_CARRY must hold carried body in front of carrier")
        }
    }

    @Test
    fun `dedicated scale animations brace wide for small helper and lift-then-dust for large helper`() {
        // SMALL_HELPING_LARGE: wide braced stance + both arms forward
        val bracedStart = ArticulatedPoseSynthesizer.calculateReviveHelperPose(
            animationType = ReviveAnimationType.TWO_HAND_BRACED_LIFT,
            slotIndex = 0,
            facingYawDegrees = 0f,
            progress = 0.20f,
            helperScale = 0.5f,
            targetScale = 2.0f
        )
        assertTrue(bracedStart.leftLeg.upper.zRot < -0.10f && bracedStart.rightLeg.upper.zRot > 0.10f)
        assertTrue(bracedStart.leftArm.upper.xRot < -1.3f && bracedStart.rightArm.upper.xRot < -1.3f)

        // LARGE_HELPING_SMALL: target stands upright by 55%, helper dusts shoulders across 55..100%
        val targetAt55 = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            stage = DownedStage.LIGHT,
            animationType = ReviveAnimationType.GENTLE_PICKUP_AND_DUST,
            initialPosture = DownedPosture.SUPINE,
            bodyYawDegrees = 0f,
            progress = 0.55f
        )
        assertEquals(0f, targetAt55.bodyPitch, 1e-4f, "Small target should be lifted fully upright by 55%")

        val helperDustA = ArticulatedPoseSynthesizer.calculateReviveHelperPose(
            animationType = ReviveAnimationType.GENTLE_PICKUP_AND_DUST,
            slotIndex = 0,
            facingYawDegrees = 0f,
            progress = 0.62f,
            helperScale = 2.0f,
            targetScale = 0.5f
        )
        val helperDustB = ArticulatedPoseSynthesizer.calculateReviveHelperPose(
            animationType = ReviveAnimationType.GENTLE_PICKUP_AND_DUST,
            slotIndex = 0,
            facingYawDegrees = 0f,
            progress = 0.72f,
            helperScale = 2.0f,
            targetScale = 0.5f
        )
        assertTrue(
            abs(helperDustA.rightArm.upper.xRot - helperDustB.rightArm.upper.xRot) > 0.05f,
            "Large helper should perform oscillating shoulder-dusting gesture across 55%..100%"
        )

        // SIMILAR tier dynamic arm pitch adjustment
        val tallerAdj = ScaleAwareMetrics.computeSimilarArmPitchAdjustment(1.25, 0.95, 0.25f)
        val shorterAdj = ScaleAwareMetrics.computeSimilarArmPitchAdjustment(0.85, 1.15, 0.25f)
        assertTrue(tallerAdj > 0f, "Taller helper in SIMILAR tier should aim slightly lower (+xRot)")
        assertTrue(shorterAdj < 0f, "Shorter helper in SIMILAR tier should aim slightly higher (-xRot)")
    }
}
