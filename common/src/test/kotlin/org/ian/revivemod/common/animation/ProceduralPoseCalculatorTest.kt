package org.ian.revivemod.common.animation

import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.PI
import kotlin.math.abs

class ProceduralPoseCalculatorTest {

    @Test
    fun `SUPINE uses +PI_2 pitch with centered zOffset and PRONE uses -PI_2 pitch with centered zOffset`() {
        val supineCombat = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 45f,
            rightArmCombatActive = true,
            leftArmCombatActive = true
        )
        assertEquals((PI / 2.0).toFloat(), supineCombat.bodyPitch, 1e-4f)
        assertEquals(-ProceduralPoseCalculator.TORSO_CENTER_OFFSET, supineCombat.zOffset, 1e-4f)
        assertTrue(supineCombat.preserveRightArm)
        assertTrue(supineCombat.preserveLeftArm)

        val mediumSupine = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.MEDIUM,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 45f,
            rightArmCombatActive = true,
            leftArmCombatActive = true
        )
        assertFalse(mediumSupine.preserveRightArm)
        assertFalse(mediumSupine.preserveLeftArm)

        val prone = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYawDegrees = 45f,
            walkDistance = 1.0f,
            moveSpeed = 1.0f
        )
        assertEquals(-(PI / 2.0).toFloat(), prone.bodyPitch, 1e-4f)
        assertEquals(ProceduralPoseCalculator.TORSO_CENTER_OFFSET, prone.zOffset, 1e-4f)
        assertNotEquals(prone.leftArm.xRot, prone.rightArm.xRot, "Crawling should alternate left and right arms")
    }

    @Test
    fun `roll transition spins continuously 0 to 180 degrees around spine without jumping pitch or center`() {
        val start = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 30f,
            rollProgress = 0.001f,
            rollFromPosture = DownedPosture.SUPINE,
            rollTargetPosture = DownedPosture.PRONE
        )
        val mid = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 30f,
            rollProgress = 0.5f,
            rollFromPosture = DownedPosture.SUPINE,
            rollTargetPosture = DownedPosture.PRONE
        )
        val end = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 30f,
            rollProgress = 1.0f,
            rollFromPosture = DownedPosture.SUPINE,
            rollTargetPosture = DownedPosture.PRONE
        )

        // Base pitch, yaw, and centering stay constant throughout the roll — zero jump!
        assertEquals(start.bodyPitch, mid.bodyPitch, 1e-4f)
        assertEquals(start.bodyPitch, end.bodyPitch, 1e-4f)
        assertEquals(start.zOffset, mid.zOffset, 1e-4f)
        assertEquals(start.bodyYawDegrees, end.bodyYawDegrees, 1e-4f)

        // Spine spin smoothly reaches 90° at mid and 180° at end
        assertEquals((PI / 2.0).toFloat(), mid.bodySpineSpin, 1e-3f)
        assertEquals(PI.toFloat(), end.bodySpineSpin, 1e-3f)
    }

    @Test
    fun `fallProgress interpolates smoothly from standing to SUPINE and PRONE`() {
        val supineStart = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 0f,
            fallProgress = 0f
        )
        val supineMid = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 0f,
            fallProgress = 0.5f
        )
        val supineEnd = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 0f,
            fallProgress = 1f
        )
        assertEquals(0f, supineStart.bodyPitch, 1e-4f)
        assertEquals(0f, supineStart.zOffset, 1e-4f)
        assertTrue(supineMid.bodyPitch > 0.2f && supineMid.bodyPitch < ProceduralPoseCalculator.HALF_PI)
        assertEquals(ProceduralPoseCalculator.HALF_PI, supineEnd.bodyPitch, 1e-4f)

        val proneMid = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYawDegrees = 0f,
            fallProgress = 0.5f
        )
        assertTrue(proneMid.bodyPitch < -0.2f && proneMid.bodyPitch > -ProceduralPoseCalculator.HALF_PI)
        assertTrue(proneMid.leftArm.xRot < -1.0f, "Falling PRONE should reach arms forward to cushion fall")
    }

    @Test
    fun `revive target animations rise smoothly to upright standing for all contextual variants`() {
        for (variant in ReviveAnimationType.entries) {
            val posture = if (variant == ReviveAnimationType.SIDE_ARM_LIFT) DownedPosture.PRONE else DownedPosture.SUPINE
            val start = ProceduralPoseCalculator.calculateReviveTargetPose(variant, posture, 0f, 0f)
            val quarter = ProceduralPoseCalculator.calculateReviveTargetPose(variant, posture, 0f, 0.25f)
            val end = ProceduralPoseCalculator.calculateReviveTargetPose(variant, posture, 0f, 1f)

            assertTrue(abs(start.bodyPitch) > 1.4f, "$variant should start lying down")
            if (variant == ReviveAnimationType.HAND_PULL) {
                assertTrue(quarter.rightArm.xRot < -1.8f, "HAND_PULL should raise target arm during 0-25% reach phase")
            }
            assertEquals(0f, end.bodyPitch, 1e-4f, "$variant should finish upright")
            assertEquals(0f, end.yOffset, 1e-4f)
            assertEquals(0f, end.zOffset, 1e-4f)
        }
    }

    @Test
    fun `helper CROUCH_REACH activates when deltaY is at least 0_45 blocks above downed player`() {
        assertFalse(ProceduralPoseCalculator.isCrouchReach(0.0f))
        assertFalse(ProceduralPoseCalculator.isCrouchReach(0.40f))
        assertTrue(ProceduralPoseCalculator.isCrouchReach(0.45f))
        assertTrue(ProceduralPoseCalculator.isCrouchReach(1.0f))

        val flatHelper = ProceduralPoseCalculator.calculateReviveHelperPose(
            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            slotIndex = 0,
            facingYawDegrees = 90f,
            progress = 0.2f,
            helperDeltaY = 0.0f
        )
        val pitHelper = ProceduralPoseCalculator.calculateReviveHelperPose(
            ReviveAnimationType.HEAVY_TWO_HAND_LIFT,
            slotIndex = 0,
            facingYawDegrees = 90f,
            progress = 0.2f,
            helperDeltaY = 1.0f
        )

        assertFalse(flatHelper.crouchReachActive)
        assertTrue(pitHelper.crouchReachActive)
        assertTrue(pitHelper.yOffset < flatHelper.yOffset, "CROUCH_REACH should crouch helper lower")
        assertTrue(pitHelper.body.xRot > flatHelper.body.xRot, "CROUCH_REACH should lean torso steeper downward")
        assertTrue(pitHelper.head.xRot > flatHelper.head.xRot, "CROUCH_REACH should look further down into pit")
        assertTrue(pitHelper.leftLeg.pivotOffsetZ > 0f, "Connected torso kinematics must offset leg Z with body bend")
    }

    @Test
    fun `CRAMPED and HALF_KNEELING postures produce valid connected poses and climb ignores progress below 8 percent`() {
        val cramped = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.CRAMPED,
            bodyYawDegrees = 0f
        )
        assertEquals(0f, cramped.bodyPitch, 1e-4f)
        assertTrue(cramped.yOffset < -0.3f)
        assertTrue(cramped.leftLeg.pivotOffsetZ > 0f)

        val kneeling = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.HALF_KNEELING,
            bodyYawDegrees = 0f,
            checkpointProgress = 0.50
        )
        assertEquals(0f, kneeling.bodyPitch, 1e-4f)
        assertTrue(kneeling.body.xRot > 0.2f, "HALF_KNEELING should lean torso slightly forward")
        assertTrue(kneeling.leftLeg.xRot > 0.5f && kneeling.rightLeg.xRot < -0.5f, "One knee planted, one foot forward")

        // Climb progress <= 0.08 must NOT disturb prone pose (eliminates 3% jitter!)
        val proneIdle = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.MEDIUM, posture = DownedPosture.PRONE, bodyYawDegrees = 0f, climbProgress = 0f
        )
        val proneJitter = ProceduralPoseCalculator.calculateDownedPose(
            stage = DownedStage.MEDIUM, posture = DownedPosture.PRONE, bodyYawDegrees = 0f, climbProgress = 0.03f
        )
        assertEquals(proneIdle, proneJitter)
    }
}
