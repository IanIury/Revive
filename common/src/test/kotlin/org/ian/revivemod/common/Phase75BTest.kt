package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.animation.rig.DownedCameraCalculator
import org.ian.revivemod.common.animation.rig.HeadRotationClamp
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.FallTransitionType
import org.ian.revivemod.common.model.HitSide
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.model.PreFallState
import org.ian.revivemod.common.state.DownedStateMachine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import kotlin.math.abs

class Phase75BTest {

    @Test
    fun `CORPSE_CARRY_LIMP hangs arms downward by gravity and is visually distinct from live carry poses`() {
        val corpsePose = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.SEVERE,
            isCorpse = true,
            carrierYawDegrees = 0f,
            ageSeconds = 5.0f
        )
        val liveLightPose = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.LIGHT,
            isCorpse = false,
            carrierYawDegrees = 0f,
            ageSeconds = 5.0f
        )
        val liveSeverePose = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.SEVERE,
            isCorpse = false,
            carrierYawDegrees = 0f,
            ageSeconds = 5.0f
        )

        assertNotEquals(liveLightPose, corpsePose)
        assertNotEquals(liveSeverePose, corpsePose)

        // Head deeply lolled backward & to the side
        assertTrue(corpsePose.head.xRot <= -0.60f, "Corpse head should loll backward, got ${corpsePose.head.xRot}")
        assertTrue(corpsePose.head.zRot >= 0.35f, "Corpse head should tilt limply to the side, got ${corpsePose.head.zRot}")

        // Lower legs dangle sharply downward over carrier's forearm
        assertTrue(corpsePose.leftLeg.lowerBend >= 1.60f, "Corpse left knee should hang downward")
        assertTrue(corpsePose.rightLeg.lowerBend >= 1.60f, "Corpse right knee should hang downward")

        // Forward kinematics check: right hand hangs noticeably BELOW the carried body's torso height (gravity!)
        val handWorld = ArticulatedPoseSynthesizer.computeRightHandWorldPos(
            entityX = 0.0,
            entityY = 1.18,
            entityZ = 0.0,
            pose = corpsePose
        )
        assertTrue(
            handWorld.y < 1.18 - 0.35,
            "Corpse right hand should hang downward by gravity below torso Y=1.18, got y=${handWorld.y}"
        )

        // Zero breathing motion regardless of ageSeconds
        val corpseLater = ArticulatedPoseSynthesizer.calculateCarriedPose(
            mode = CarryMode.PRINCESS_CARRY,
            stage = DownedStage.SEVERE,
            isCorpse = true,
            carrierYawDegrees = 0f,
            ageSeconds = 12.34f
        )
        assertEquals(corpsePose, corpseLater)
    }

    @Test
    fun `SUPINE shield blocking arm tucks tightly across chest and face`() {
        val rightBlock = ArticulatedPoseSynthesizer.buildSupineShieldBlockingArm(isRightArm = true)
        val leftBlock = ArticulatedPoseSynthesizer.buildSupineShieldBlockingArm(isRightArm = false)

        assertTrue(rightBlock.lowerBend >= 1.10f, "Shield elbow must bend tightly close to chest")
        assertTrue(abs(rightBlock.upper.yRot) >= 0.60f, "Shield arm must angle inward across torso")
        assertEquals(-rightBlock.upper.yRot, leftBlock.upper.yRot, 1e-4f)
        assertEquals(-rightBlock.upper.zRot, leftBlock.upper.zRot, 1e-4f)
    }

    @Test
    fun `FallTransitionType resolves directional lateral hits and pre-fall movement states`() {
        assertEquals(
            FallTransitionType.LATERAL_RIGHT_ROLL,
            FallTransitionType.resolve(HitSide.LEFT, DownedPosture.SUPINE, PreFallState.STANDING)
        )
        assertEquals(
            FallTransitionType.LATERAL_LEFT_ROLL,
            FallTransitionType.resolve(HitSide.RIGHT, DownedPosture.PRONE, PreFallState.STANDING)
        )
        assertEquals(
            FallTransitionType.SPRINT_SLIDE,
            FallTransitionType.resolve(HitSide.BACK, DownedPosture.PRONE, PreFallState.SPRINTING)
        )
        assertEquals(
            FallTransitionType.CROUCH_SLUMP,
            FallTransitionType.resolve(HitSide.FRONT, DownedPosture.SUPINE, PreFallState.CROUCHING)
        )
        assertEquals(
            FallTransitionType.LOW_SETTLE,
            FallTransitionType.resolve(HitSide.FRONT, DownedPosture.SUPINE, PreFallState.SWIMMING)
        )
        assertEquals(
            FallTransitionType.LOW_SETTLE,
            FallTransitionType.resolve(HitSide.BACK, DownedPosture.PRONE, PreFallState.CRAWLING)
        )
        assertEquals(
            FallTransitionType.ELYTRA_CRASH,
            FallTransitionType.resolve(HitSide.FRONT, DownedPosture.PRONE, PreFallState.ELYTRA_GLIDING)
        )
    }

    @Test
    fun `contextual fall animations avoid yaw snap on lateral hits and never stand up from low states`() {
        // 1. Lateral hit starts at initialYawDegrees (0°) with organic sideways bodyRoll before settling at 90°
        val settledSupine = ArticulatedPoseSynthesizer.buildSupinePose(DownedStage.LIGHT, 90f)
        val lateralStart = ArticulatedPoseSynthesizer.buildFallPose(
            targetPosture = DownedPosture.SUPINE,
            settledPose = settledSupine,
            fallProgress = 0.0f,
            transitionType = FallTransitionType.LATERAL_LEFT_ROLL,
            preFallState = PreFallState.STANDING,
            initialYawDegrees = 0f
        )
        val lateralMid = ArticulatedPoseSynthesizer.buildFallPose(
            targetPosture = DownedPosture.SUPINE,
            settledPose = settledSupine,
            fallProgress = 0.45f,
            transitionType = FallTransitionType.LATERAL_LEFT_ROLL,
            preFallState = PreFallState.STANDING,
            initialYawDegrees = 0f
        )
        assertEquals(0f, lateralStart.bodyYawDegrees, 0.5f, "Lateral fall must not snap bodyYaw on frame 0")
        assertTrue(abs(lateralMid.bodyRoll) > 0.70f, "Lateral fall must tilt organically sideways via bodyRoll")

        // 2. LOW_SETTLE (SWIMMING / CRAWLING) stays horizontal across 0.0 -> 1.0 (never stands up!)
        val settledProne = ArticulatedPoseSynthesizer.buildPronePose(DownedStage.LIGHT, 0f)
        for (i in 0..10) {
            val p = i / 10f
            val lowPose = ArticulatedPoseSynthesizer.buildFallPose(
                targetPosture = DownedPosture.PRONE,
                settledPose = settledProne,
                fallProgress = p,
                transitionType = FallTransitionType.LOW_SETTLE,
                preFallState = PreFallState.CRAWLING,
                initialYawDegrees = 0f
            )
            assertTrue(
                abs(lowPose.bodyPitch) >= 1.25f,
                "LOW_SETTLE must stay horizontal at p=$p, got bodyPitch=${lowPose.bodyPitch}"
            )
        }

        // 3. CROUCH_SLUMP starts low and camera never pops up to standing eye height (1.62)
        val crouchStart = ArticulatedPoseSynthesizer.buildFallPose(
            targetPosture = DownedPosture.SUPINE,
            settledPose = settledSupine,
            fallProgress = 0.0f,
            transitionType = FallTransitionType.CROUCH_SLUMP,
            preFallState = PreFallState.CROUCHING
        )
        assertTrue(crouchStart.groundOffsetY <= -0.25f, "CROUCH_SLUMP must start low near ground")
        val camCrouchStart = DownedCameraCalculator.calculateHeadOffset(
            posture = DownedPosture.SUPINE,
            bodyYawDegrees = 0.0,
            fallProgress = 0.0f,
            preFallState = PreFallState.CROUCHING
        )
        assertTrue(camCrouchStart.y < 1.35, "Crouching knockdown camera should not pop up to standing eye height")

        // 4. DownedStateMachine stores preFallState & resolved FallTransitionType on knockdown
        val res = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d(0.0, 0.0, 0.4),
            damageSourceDir = Vec3d(0.0, 0.0, 1.0),
            damageCategory = DamageCategory.FALL,
            damageAmount = 20.0,
            currentTick = 100L,
            config = ReviveConfigData.DEFAULT,
            preFallState = PreFallState.ELYTRA_GLIDING
        )
        assertTrue(res.state.fall.active)
        assertEquals(PreFallState.ELYTRA_GLIDING, res.state.fall.preFallState)
        assertEquals(FallTransitionType.ELYTRA_CRASH, res.state.fall.transitionType)
    }

    @Test
    fun `HeadRotationClamp enforces anatomical SUPINE, PRONE, carried, CRAMPED, and SEVERE limits smoothly`() {
        // 1. SUPINE: bodyYaw=0 -> head along +Z, feet along -Z (refYaw = 180°). Blocks looking into floor (+80°), allows sky (-85°)!
        val supineBounds = HeadRotationClamp.resolveBounds(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYawDeg = 0.0
        )
        assertNotNull(supineBounds)
        val supineFloor = HeadRotationClamp.clampHard(180.0, 80.0, supineBounds!!)
        assertTrue(supineFloor.wasClamped)
        assertEquals(HeadRotationClamp.SUPINE_MAX_PITCH_DEG, supineFloor.pitchDeg, 1e-4)

        val supineSky = HeadRotationClamp.clampHard(180.0, -85.0, supineBounds)
        assertFalse(supineSky.wasClamped, "SUPINE should freely allow looking up at the sky")

        val supineTwist = HeadRotationClamp.clampHard(180.0 + 130.0, 0.0, supineBounds)
        assertTrue(supineTwist.wasClamped)
        assertEquals(80.0, abs(Vec3d.normalizeYawDegrees(supineTwist.yawDeg - 180.0)), 1e-4)

        // 2. PRONE: allows looking down at floor (+75°), blocks bending neck straight up into sky (-80°)!
        val proneBounds = HeadRotationClamp.resolveBounds(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.PRONE,
            bodyYawDeg = 0.0
        )!!
        val proneSky = HeadRotationClamp.clampHard(0.0, -80.0, proneBounds)
        assertTrue(proneSky.wasClamped)
        assertEquals(HeadRotationClamp.PRONE_MIN_PITCH_DEG, proneSky.pitchDeg, 1e-4)

        val proneFloor = HeadRotationClamp.clampHard(0.0, 75.0, proneBounds)
        assertFalse(proneFloor.wasClamped, "PRONE should allow looking down at the ground")

        // 3. Soft spring clamp converges smoothly toward limit without jumping outside safety margin
        var pitch = 60.0
        repeat(15) {
            val step = HeadRotationClamp.clampSoft(180.0, pitch, supineBounds, dtSec = 0.016)
            assertTrue(step.pitchDeg <= HeadRotationClamp.SUPINE_MAX_PITCH_DEG + 5.001)
            pitch = step.pitchDeg
        }
        assertTrue(pitch <= HeadRotationClamp.SUPINE_MAX_PITCH_DEG + 0.5, "Soft clamp should converge smoothly to limit, got $pitch")

        // 4. Being carried (PRINCESS_CARRY & PIGGYBACK) clamps relative to carrierYawDeg
        // In PRINCESS_CARRY, neutral gaze faces upward toward sky/carrier face (-58°), refYaw = carrierYaw - 90°
        val princessBounds = HeadRotationClamp.resolveBounds(
            stage = DownedStage.MEDIUM,
            posture = DownedPosture.SUPINE,
            bodyYawDeg = 0.0,
            carryMode = CarryMode.PRINCESS_CARRY,
            carrierYawDeg = 90.0
        )!!
        assertEquals(0.0, princessBounds.referenceYawDeg, 1e-4)
        assertEquals(HeadRotationClamp.PRINCESS_CARRIED_NEUTRAL_PITCH_DEG, princessBounds.neutralPitchDeg)
        val princessFloor = HeadRotationClamp.clampHard(0.0, 75.0, princessBounds)
        assertTrue(princessFloor.wasClamped)
        assertEquals(HeadRotationClamp.PRINCESS_CARRIED_MAX_PITCH_DEG, princessFloor.pitchDeg, 1e-4)
        val princessSky = HeadRotationClamp.clampHard(0.0, -82.0, princessBounds)
        assertFalse(princessSky.wasClamped, "PRINCESS_CARRY should allow looking freely upward at sky/carrier")
        val princessBehind = HeadRotationClamp.clampHard(180.0, -20.0, princessBounds)
        assertTrue(princessBehind.wasClamped, "PRINCESS_CARRY must block twisting head backward through nape/back")
        assertEquals(HeadRotationClamp.PRINCESS_CARRIED_MAX_YAW_DEG, abs(Vec3d.normalizeYawDegrees(princessBehind.yawDeg - 0.0)), 1e-4)

        // 5. SEVERE keeps strict lock; CRAMPED keeps free 360° yaw
        val severeBounds = HeadRotationClamp.resolveBounds(
            stage = DownedStage.SEVERE,
            posture = DownedPosture.SUPINE,
            bodyYawDeg = 45.0,
            lockCameraInSevere = true
        )!!
        assertTrue(severeBounds.strict)
        val severeClamped = HeadRotationClamp.clampHard(120.0, 60.0, severeBounds)
        assertEquals(18.0, abs(Vec3d.normalizeYawDegrees(severeClamped.yawDeg - 45.0)), 1e-4)
        assertEquals(35.0, severeClamped.pitchDeg, 1e-4)

        val crampedBounds = HeadRotationClamp.resolveBounds(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.CRAMPED,
            bodyYawDeg = 0.0
        )!!
        assertTrue(crampedBounds.yawUnconstrained)
    }

    @Test
    fun `CarryManager computeCarriedHeadWorldPosition smoothly interpolates across PRINCESS to PIGGYBACK swap`() {
        val hStart = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0, carrierY = 64.0, carrierZ = 0.0, carrierYawDegrees = 0.0,
            mode = CarryMode.PIGGYBACK, previousMode = CarryMode.PRINCESS_CARRY,
            pickupProgress = 1.0, swapProgress = 0.0
        )
        val hPrincessSettled = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0, carrierY = 64.0, carrierZ = 0.0, carrierYawDegrees = 0.0,
            mode = CarryMode.PRINCESS_CARRY, previousMode = CarryMode.PRINCESS_CARRY,
            pickupProgress = 1.0, swapProgress = 1.0
        )
        val hMid = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0, carrierY = 64.0, carrierZ = 0.0, carrierYawDegrees = 0.0,
            mode = CarryMode.PIGGYBACK, previousMode = CarryMode.PRINCESS_CARRY,
            pickupProgress = 1.0, swapProgress = 0.5
        )
        val hEnd = CarryManager.computeCarriedHeadWorldPosition(
            carrierX = 0.0, carrierY = 64.0, carrierZ = 0.0, carrierYawDegrees = 0.0,
            mode = CarryMode.PIGGYBACK, previousMode = CarryMode.PRINCESS_CARRY,
            pickupProgress = 1.0, swapProgress = 1.0
        )

        // Zero jump at exact start of swap (swapProgress = 0.0 matches PRINCESS_CARRY settled head!)
        assertEquals(hPrincessSettled.x, hStart.x, 1e-4)
        assertEquals(hPrincessSettled.y, hStart.y, 1e-4)
        assertEquals(hPrincessSettled.z, hStart.z, 1e-4)

        // Smooth midpoint lies between start and end (plus gentle arc lift) without abrupt discontinuity
        assertTrue(hMid.y > hStart.y && hMid.y > hEnd.y - 0.5)
    }
}
