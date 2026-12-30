package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.DownedBoundingBoxCalculator
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.revive.RevivePlacementMode
import org.ian.revivemod.common.revive.SafeRevivePlacement
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.LedgeClimbPhase
import org.ian.revivemod.common.state.LedgeClimbState
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class Phase45Test {

    @Test
    fun `SafeRevivePlacement falls back to IN_PLACE_SAFE on a 1x1 pillar without moving target or helper`() {
        // 1x1 pillar at (0, 63, 0) surrounded by a deep void/hole on all sides
        val isSolid: (Int, Int, Int) -> Boolean = { bx, by, bz ->
            bx == 0 && bz == 0 && by <= 63
        }

        val result = SafeRevivePlacement.resolve(
            targetX = 0.5,
            targetY = 64.0,
            targetZ = 0.5,
            targetYaw = 0.0,
            helperX = 0.4,
            helperY = 64.0,
            helperZ = 0.6,
            animationType = ReviveAnimationType.HAND_PULL,
            helperIndex = 0,
            isSolidBlock = isSolid
        )

        assertEquals(RevivePlacementMode.IN_PLACE_SAFE, result.mode)
        assertFalse(result.shouldMoveHelper)
        assertTrue(result.useInPlaceCrouchPose)
        assertEquals(0.0, result.targetMicroShiftX, 1e-6)
        assertEquals(0.0, result.targetMicroShiftZ, 1e-6)
        assertEquals(0.4, result.helperSlotX, 1e-6)
        assertEquals(0.6, result.helperSlotZ, 1e-6)
    }

    @Test
    fun `SafeRevivePlacement rejects slots over 2-block pits and chooses firm floor slot`() {
        // Solid ground everywhere at y <= 63 EXCEPT a 2+ block deep pit on the -Z and -X sides of (0, 64, 0)
        // Target at (0.5, 64.0, 0.5) facing South (yaw=0 -> forward=+Z, right=-X).
        // FRONT slot is at (-forward*0.72 - right*0.56) -> (+0.56, -0.72) => block (1, -1)
        // Put a deep 3-block hole at z < 0 so FRONT is over a pit, while RIGHT/LEFT on z >= 0 have firm floor!
        val isSolid: (Int, Int, Int) -> Boolean = { bx, by, bz ->
            if (bz < 0) by <= 60 else by <= 63
        }

        val result = SafeRevivePlacement.resolve(
            targetX = 0.5,
            targetY = 64.0,
            targetZ = 0.5,
            targetYaw = 0.0,
            helperX = 1.4,
            helperY = 64.0,
            helperZ = 0.5,
            animationType = ReviveAnimationType.HAND_PULL,
            helperIndex = 0,
            isSolidBlock = isSolid
        )

        assertEquals(RevivePlacementMode.STANDARD_SLOT, result.mode)
        assertTrue(result.shouldMoveHelper)
        assertTrue(
            SafeRevivePlacement.hasFirmFloor(result.helperSlotX, 64, result.helperSlotZ, isSolid),
            "Chosen slot (${result.helperSlotX}, ${result.helperSlotZ}) must have firm floor"
        )
        assertTrue(result.helperSlotZ >= 0.0, "Slot must avoid the 2+ block deep pit at z < 0")
    }

    @Test
    fun `SafeRevivePlacement rejects approach path crossing a 2-block hole even if far slot has floor`() {
        // Two separate islands: helper on x=0..0, target on x=0..0, deep chasm at x=-1, island again at x=-2
        // All surrounding slots except across the chasm or over the chasm are unsupported
        val isSolid: (Int, Int, Int) -> Boolean = { bx, by, bz ->
            bx == 0 && bz == 0 && by <= 63
        }
        assertFalse(
            SafeRevivePlacement.isApproachPathSafe(
                startX = 0.5,
                startZ = 0.5,
                endX = -1.5,
                endZ = 0.5,
                helperY = 64.0,
                baseY = 64,
                isSolidBlock = isSolid
            )
        )
        // 1-block step down (floor at baseY - 2) is tolerated
        val oneBlockStepFloor: (Int, Int, Int) -> Boolean = { _, by, _ -> by <= 62 }
        assertTrue(SafeRevivePlacement.hasFirmFloor(0.5, 64, 0.5, oneBlockStepFloor))
        // 2-block drop (floor only at baseY - 3) is rejected
        val twoBlockDropFloor: (Int, Int, Int) -> Boolean = { _, by, _ -> by <= 61 }
        assertFalse(SafeRevivePlacement.hasFirmFloor(0.5, 64, 0.5, twoBlockDropFloor))
    }

    @Test
    fun `SEVERE stage completely locks bodyYaw rotation and freezes head yaw`() {
        val severeProne = PlayerReviveState(stage = DownedStage.SEVERE, posture = DownedPosture.PRONE, bodyYaw = 73.0)
        val lightProne = PlayerReviveState(stage = DownedStage.LIGHT, posture = DownedPosture.PRONE, bodyYaw = 73.0)
        val mediumProne = PlayerReviveState(stage = DownedStage.MEDIUM, posture = DownedPosture.PRONE, bodyYaw = 73.0)
        val lightSupine = PlayerReviveState(stage = DownedStage.LIGHT, posture = DownedPosture.SUPINE, bodyYaw = 73.0)

        assertFalse(DownedStateMachine.canRotateBodyYaw(severeProne))
        assertTrue(DownedStateMachine.canRotateBodyYaw(lightProne))
        assertTrue(DownedStateMachine.canRotateBodyYaw(mediumProne))
        assertFalse(DownedStateMachine.canRotateBodyYaw(lightSupine))

        val severePose = ArticulatedPoseSynthesizer.buildPronePose(
            stage = DownedStage.SEVERE,
            bodyYawDegrees = 73.0f,
            headYawOffsetDeg = 40f
        )
        assertEquals(73.0f, severePose.bodyYawDegrees, 1e-4f)
        assertEquals(0f, severePose.head.yRot, 1e-4f)
    }

    @Test
    fun `CRAMPED centers cleanly at block center and uses compact fetal pose with zero zOffset`() {
        val (cx, cz) = DownedBoundingBoxCalculator.crampedBlockCenter(10.12, -3.88)
        assertEquals(10.5, cx, 1e-6)
        assertEquals(-3.5, cz, 1e-6)

        val pose = ArticulatedPoseSynthesizer.buildCrampedPose(DownedStage.LIGHT, bodyYawDegrees = 45f)
        assertEquals(0f, pose.bodyPitch, 1e-5f)
        assertEquals(0f, pose.zOffset, 1e-5f)
        assertTrue(pose.groundOffsetY < -0.50f, "Hips should rest low on the floor in fetal sit")
        assertTrue(pose.leftLeg.lowerBend >= 1.9f && pose.rightLeg.lowerBend >= 1.9f, "Knees must be tightly tucked")
        assertTrue(pose.torso.spineBend >= 0.30f, "Spine must curve forward over tucked knees")
        assertTrue(pose.head.xRot >= 0.45f, "Head should bow down protectively")
    }

    @Test
    fun `LedgeClimbController resolves FORWARD, LEFT, RIGHT cones and blocks looking backward`() {
        val bodyYaw = 0.0 // Facing South (+Z)
        assertEquals(ClimbDirection.FORWARD, LedgeClimbController.resolveClimbDirection(bodyYaw, 0.0))
        assertEquals(ClimbDirection.FORWARD, LedgeClimbController.resolveClimbDirection(bodyYaw, 40.0))
        assertEquals(ClimbDirection.FORWARD, LedgeClimbController.resolveClimbDirection(bodyYaw, -40.0))

        assertEquals(ClimbDirection.RIGHT, LedgeClimbController.resolveClimbDirection(bodyYaw, 90.0))
        assertEquals(ClimbDirection.RIGHT, LedgeClimbController.resolveClimbDirection(bodyYaw, 130.0))

        assertEquals(ClimbDirection.LEFT, LedgeClimbController.resolveClimbDirection(bodyYaw, -90.0))
        assertEquals(ClimbDirection.LEFT, LedgeClimbController.resolveClimbDirection(bodyYaw, -130.0))

        assertNull(LedgeClimbController.resolveClimbDirection(bodyYaw, 180.0))
        assertNull(LedgeClimbController.resolveClimbDirection(bodyYaw, -160.0))
        assertNull(LedgeClimbController.resolveClimbDirection(bodyYaw, 150.0))

        // Only PRONE in allowed stages can start
        val config = ReviveConfigData.DEFAULT
        assertTrue(LedgeClimbController.canStartClimb(DownedStage.LIGHT, DownedPosture.PRONE, config))
        assertTrue(LedgeClimbController.canStartClimb(DownedStage.MEDIUM, DownedPosture.PRONE, config))
        assertFalse(LedgeClimbController.canStartClimb(DownedStage.LIGHT, DownedPosture.SUPINE, config))
        assertFalse(LedgeClimbController.canStartClimb(DownedStage.MEDIUM, DownedPosture.SUPINE, config))
        assertFalse(LedgeClimbController.canStartClimb(DownedStage.SEVERE, DownedPosture.PRONE, config))
    }

    @Test
    fun `LedgeClimbController cancels with rapid drop-back before 55pct and auto-completes after 55pct commit`() {
        val config = ReviveConfigData.DEFAULT.copy(climbDurationTicks = 20, climbCommitThreshold = 0.55)

        // Scenario A: release at 40% (< 55%) -> enters CANCEL_DROPPING and returns to startY
        var climb = LedgeClimbState.IDLE
        repeat(8) {
            val res = LedgeClimbController.tick(
                current = climb,
                stage = DownedStage.LIGHT,
                posture = DownedPosture.PRONE,
                bodyYawDegrees = 0.0,
                lookYawDegrees = 0.0,
                holdingClimbKey = true,
                hasValidLedge = true,
                ledgeHeight = 1.0,
                hasTopHeadroom = true,
                currentX = 0.5,
                currentY = 64.0,
                currentZ = 0.5,
                targetTopX = 0.5,
                targetTopZ = 1.5,
                config = config
            )
            climb = res.state
        }
        assertEquals(LedgeClimbPhase.PULLING_UP, climb.phase)
        assertTrue(climb.progress < 0.55)

        // Release key -> starts CANCEL_DROPPING
        val cancelStart = LedgeClimbController.tick(
            current = climb,
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYawDegrees = 0.0,
            lookYawDegrees = 0.0,
            holdingClimbKey = false,
            hasValidLedge = true,
            ledgeHeight = 1.0,
            hasTopHeadroom = true,
            currentX = 0.5,
            currentY = 64.5,
            currentZ = 0.5,
            targetTopX = 0.5,
            targetTopZ = 1.5,
            config = config
        )
        assertTrue(cancelStart.cancelDropStarted)
        assertEquals(LedgeClimbPhase.CANCEL_DROPPING, cancelStart.state.phase)

        // Finish rapid drop-back back to startY = 64.0
        var dropState = cancelStart.state
        var lastY = cancelStart.desiredY!!
        repeat(10) {
            if (!dropState.active) return@repeat
            val r = LedgeClimbController.tick(
                current = dropState,
                stage = DownedStage.LIGHT,
                posture = DownedPosture.PRONE,
                bodyYawDegrees = 0.0,
                lookYawDegrees = 0.0,
                holdingClimbKey = false,
                hasValidLedge = false,
                ledgeHeight = 0.0,
                hasTopHeadroom = true,
                currentX = 0.5,
                currentY = lastY,
                currentZ = 0.5,
                targetTopX = 0.5,
                targetTopZ = 1.5,
                config = config
            )
            dropState = r.state
            r.desiredY?.let { lastY = it }
        }
        assertEquals(LedgeClimbPhase.IDLE, dropState.phase)
        assertEquals(64.0, lastY, 1e-4)

        // Scenario B: hold past 55% (12 ticks -> 60%) -> COMMITTED, then release key -> still completes onto top!
        climb = LedgeClimbState.IDLE
        repeat(12) {
            val res = LedgeClimbController.tick(
                current = climb,
                stage = DownedStage.MEDIUM,
                posture = DownedPosture.PRONE,
                bodyYawDegrees = 0.0,
                lookYawDegrees = 90.0, // RIGHT ledge climb!
                holdingClimbKey = true,
                hasValidLedge = true,
                ledgeHeight = 1.0,
                hasTopHeadroom = true,
                currentX = 0.5,
                currentY = 64.0,
                currentZ = 0.5,
                targetTopX = -0.5,
                targetTopZ = 0.5,
                config = config
            )
            climb = res.state
        }
        assertEquals(LedgeClimbPhase.COMMITTED, climb.phase)
        assertEquals(ClimbDirection.RIGHT, climb.direction)

        // Release climb key -> must finish automatically to (targetTopX=-0.5, targetY=65.04, targetTopZ=0.5)!
        var completed = false
        var finalX = 0.5
        var finalY = 64.0
        repeat(20) {
            if (completed) return@repeat
            val res = LedgeClimbController.tick(
                current = climb,
                stage = DownedStage.MEDIUM,
                posture = DownedPosture.PRONE,
                bodyYawDegrees = 0.0,
                lookYawDegrees = 90.0,
                holdingClimbKey = false,
                hasValidLedge = false,
                ledgeHeight = 0.0,
                hasTopHeadroom = true,
                currentX = finalX,
                currentY = finalY,
                currentZ = 0.5,
                targetTopX = -0.5,
                targetTopZ = 0.5,
                config = config
            )
            climb = res.state
            res.desiredX?.let { finalX = it }
            res.desiredY?.let { finalY = it }
            if (res.completed) completed = true
        }
        assertTrue(completed, "Committed climb past 55% must complete automatically after releasing key")
        assertEquals(-0.5, finalX, 1e-4)
        assertEquals(65.04, finalY, 1e-4)

        // Verify 2-stage directional poses differ cleanly between LEFT and RIGHT
        val baseProne = ArticulatedPoseSynthesizer.buildPronePose(DownedStage.LIGHT, 0f)
        val leftPose = ArticulatedPoseSynthesizer.applyDirectionalLedgeClimbPose(baseProne, ClimbDirection.LEFT, 0.50f)
        val rightPose = ArticulatedPoseSynthesizer.applyDirectionalLedgeClimbPose(baseProne, ClimbDirection.RIGHT, 0.50f)
        assertTrue(leftPose.bodyRoll < -0.1f && rightPose.bodyRoll > 0.1f, "LEFT and RIGHT climbs should roll lead shoulders oppositely")
        assertTrue(abs(leftPose.torso.yaw + rightPose.torso.yaw) < 1e-4f, "LEFT and RIGHT torso twists should mirror symmetrically")
    }
}
