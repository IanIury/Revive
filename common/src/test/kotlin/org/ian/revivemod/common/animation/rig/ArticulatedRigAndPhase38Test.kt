package org.ian.revivemod.common.animation.rig

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.revive.ReviveAnimationType
import org.ian.revivemod.common.revive.ReviveManager
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.MobAggroPolicy
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs

class ArticulatedRigAndPhase38Test {

    @Test
    fun `LIGHT revive curve 0 to 50 to 100 is strictly continuous across HALF_KNEELING without jumps`() {
        val exact50 = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            stage = DownedStage.LIGHT,
            animationType = ReviveAnimationType.HAND_PULL,
            initialPosture = DownedPosture.SUPINE,
            bodyYawDegrees = 0f,
            progress = 0.50f
        )
        val kneelingRef = ArticulatedPoseSynthesizer.buildHalfKneelingKeyframe(bodyYawDegrees = 180f)

        // At progress = 0.50, pose must match HALF_KNEELING keyframe identically
        assertEquals(kneelingRef.bodyPitch, exact50.bodyPitch, 1e-4f)
        assertEquals(kneelingRef.groundOffsetY, exact50.groundOffsetY, 1e-4f)
        assertEquals(kneelingRef.leftLeg.lowerBend, exact50.leftLeg.lowerBend, 1e-4f)
        assertEquals(kneelingRef.rightLeg.upper.xRot, exact50.rightLeg.upper.xRot, 1e-4f)

        // Just below and just above 0.50 must be continuous (no snap/pop!)
        val below50 = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            DownedStage.LIGHT, ReviveAnimationType.HAND_PULL, DownedPosture.SUPINE, 0f, 0.499f
        )
        val above50 = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            DownedStage.LIGHT, ReviveAnimationType.HAND_PULL, DownedPosture.SUPINE, 0f, 0.501f
        )
        assertTrue(abs(below50.groundOffsetY - exact50.groundOffsetY) < 0.02f)
        assertTrue(abs(above50.groundOffsetY - exact50.groundOffsetY) < 0.02f)
        assertTrue(abs(below50.bodyPitch - exact50.bodyPitch) < 0.02f)
        assertTrue(abs(above50.bodyPitch - exact50.bodyPitch) < 0.02f)

        // At 1.00, player reaches exact upright STANDING
        val at100 = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            DownedStage.LIGHT, ReviveAnimationType.HAND_PULL, DownedPosture.SUPINE, 0f, 1.00f
        )
        assertEquals(0f, at100.bodyPitch, 1e-4f)
        assertEquals(0f, at100.groundOffsetY, 1e-4f)
        assertEquals(0f, at100.leftLeg.lowerBend, 1e-4f)
        assertEquals(0f, at100.rightLeg.lowerBend, 1e-4f)
    }

    @Test
    fun `releasing above 0_50 in LIGHT decays smoothly down to 0_50 HALF_KNEELING floor`() {
        val config = ReviveConfigData(
            lightDurationTicks = 600,
            halfKneelingCheckpointProgress = 0.50,
            reviveProgressDecayPerSecond = 0.40 // 0.02 per tick
        )
        var state = PlayerReviveState(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.HALF_KNEELING,
            remainingStageTicks = 600,
            maxStageTicks = 600,
            checkpointProgress = 0.65,
            checkpointReached = true,
            selfStandingUp = false
        )

        // After 5 ticks: 0.65 - 5 * 0.02 = 0.55
        for (t in 1..5) {
            state = DownedStateMachine.tick(state, t.toLong(), config).state
        }
        assertEquals(0.55, state.checkpointProgress, 1e-5)

        // After 10 more ticks: clamped cleanly at exact 0.50 floor
        for (t in 6..15) {
            state = DownedStateMachine.tick(state, t.toLong(), config).state
        }
        assertEquals(0.50, state.checkpointProgress, 1e-5)
        assertEquals(DownedPosture.HALF_KNEELING, state.posture)
    }

    @Test
    fun `HALF_KNEELING has realistic 90-degree kneeling and planted leg angles on ground`() {
        val pose = ArticulatedPoseSynthesizer.buildHalfKneelingKeyframe(bodyYawDegrees = 0f)
        assertEquals(ArticulatedPoseSynthesizer.HALF_KNEELING_GROUND_Y, pose.groundOffsetY, 1e-4f)
        // Left knee bent ~90° backward; right thigh ~90° forward with shin ~90° backward (= vertical!)
        assertTrue(pose.leftLeg.lowerBend > 1.4f && pose.leftLeg.lowerBend < 1.65f)
        assertTrue(pose.rightLeg.upper.xRot < -1.4f && pose.rightLeg.lowerBend > 1.4f)
        assertTrue(pose.torso.pitch > 0.15f && pose.torso.spineBend > 0.10f)
        assertTrue(pose.rightArm.lowerBend > 0.3f)
    }

    @Test
    fun `mainHandNormalItemRevivePenalty adds 5 percent revive time per helper holding a normal item`() {
        val config = ReviveConfigData(
            lightReviveSeconds = 2.0, // 40 ticks
            extraHelperSpeedBonus = 0.50,
            mainHandNormalItemRevivePenalty = 0.05
        )
        val managerEmpty = ReviveManager()
        val managerHeld = ReviveManager()
        val target = UUID.randomUUID()
        val h1 = UUID.randomUUID()
        val h2 = UUID.randomUUID()

        // 1 helper: empty = 1.0/40, holding normal item (+5% time) = (1.0 / 1.05) / 40
        managerEmpty.joinOrStartSession(target, h1, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 64.0, 0.0, 0.0, config, helperHasMainHandItem = false)
        managerHeld.joinOrStartSession(target, h1, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 64.0, 0.0, 0.0, config, helperHasMainHandItem = true)

        val pEmpty = managerEmpty.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config).session!!.progress
        val pHeld = managerHeld.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config).session!!.progress
        assertEquals(1.0 / 40.0, pEmpty, 1e-6)
        assertEquals((1.0 / 1.05) / 40.0, pHeld, 1e-6)

        // Add 2nd helper holding normal item to managerEmpty: speed = (1.0 + 0.50) / 1.05
        managerEmpty.joinOrStartSession(target, h2, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 64.0, 0.0, 0.0, config, helperHasMainHandItem = true)
        val pMixed = managerEmpty.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config).session!!.progress - pEmpty
        assertEquals((1.50 / 1.05) / 40.0, pMixed, 1e-6)
    }

    @Test
    fun `MobAggroPolicy respects stage flags in ReviveConfigData`() {
        val defaults = ReviveConfigData.DEFAULT
        assertFalse(MobAggroPolicy.shouldMobsIgnore(DownedStage.ALIVE, defaults))
        assertFalse(MobAggroPolicy.shouldMobsIgnore(DownedStage.LIGHT, defaults))
        assertTrue(MobAggroPolicy.shouldMobsIgnore(DownedStage.MEDIUM, defaults))
        assertTrue(MobAggroPolicy.shouldMobsIgnore(DownedStage.SEVERE, defaults))

        val custom = defaults.copy(mobsIgnoreLight = true, mobsIgnoreMedium = false)
        assertTrue(MobAggroPolicy.shouldMobsIgnore(DownedStage.LIGHT, custom))
        assertFalse(MobAggroPolicy.shouldMobsIgnore(DownedStage.MEDIUM, custom))
    }
}
