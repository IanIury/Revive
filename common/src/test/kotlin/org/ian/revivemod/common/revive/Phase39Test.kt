package org.ian.revivemod.common.revive

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.damage.DamageLedger
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.offline.OfflineDownedManager
import org.ian.revivemod.common.offline.OfflineDownedRecord
import org.ian.revivemod.common.offline.OfflineResolutionStatus
import org.ian.revivemod.common.offline.OfflineTransitionOutcome
import org.ian.revivemod.common.state.DownedStateMachine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs

class Phase39Test {

    @Test
    fun `config defaults reflect Phase 3_9 speed, range, cramped penalty and offline persistence`() {
        val cfg = ReviveConfigData()
        assertEquals(0.18, cfg.lightProneSpeed, 1e-6)
        assertEquals(1.7, cfg.reviveRangeBlocks, 1e-6)
        assertEquals(0.05, cfg.crampedRevivePenalty, 1e-6)
        assertTrue(cfg.persistOfflineDownedPlayer)
    }

    @Test
    fun `ReviveSpaceAnalyzer returns unshifted non-cramped when 3x3x2 is clear`() {
        val result = ReviveSpaceAnalyzer.analyze(10, 64, 20, bodyYaw = 45.0) { _, _, _ -> false }
        assertFalse(result.isCramped)
        assertEquals(0, result.shiftX)
        assertEquals(0, result.shiftZ)
        assertEquals(45.0, result.recommendedYaw, 1e-6)
    }

    @Test
    fun `ReviveSpaceAnalyzer shifts 1 block away horizontally from wall along X`() {
        // Wall at x = 9 (one block west of origin x = 10)
        val result = ReviveSpaceAnalyzer.analyze(10, 64, 20, bodyYaw = 0.0) { x, y, _ ->
            x <= 9 && (y == 64 || y == 65)
        }
        assertFalse(result.isCramped)
        assertEquals(1, result.shiftX)
        assertEquals(0, result.shiftZ)
    }

    @Test
    fun `ReviveSpaceAnalyzer shifts diagonally by 1 block away from corner walls`() {
        // Walls at x <= 9 and z <= 19
        val result = ReviveSpaceAnalyzer.analyze(10, 64, 20, bodyYaw = 0.0) { x, y, z ->
            (x <= 9 || z <= 19) && (y == 64 || y == 65)
        }
        assertFalse(result.isCramped)
        assertEquals(1, result.shiftX)
        assertEquals(1, result.shiftZ)
    }

    @Test
    fun `ReviveSpaceAnalyzer reports cramped in 2-block-wide corridor where no 3x3x2 fits`() {
        // Solid walls at x <= 8 and x >= 11 -> open corridor is only x in {9, 10} (width 2 < 3)
        val result = ReviveSpaceAnalyzer.analyze(10, 64, 20, bodyYaw = 0.0) { x, y, _ ->
            (x <= 8 || x >= 11) && (y == 64 || y == 65)
        }
        assertTrue(result.isCramped)
        assertEquals(0, result.shiftX)
        assertEquals(0, result.shiftZ)
    }

    @Test
    fun `ReviveSpaceAnalyzer reports cramped when ceiling at y+1 blocks every candidate`() {
        val result = ReviveSpaceAnalyzer.analyze(10, 64, 20, bodyYaw = 0.0) { _, y, _ ->
            y == 65
        }
        assertTrue(result.isCramped)
    }

    @Test
    fun `APPROACHING helper pauses revive progress until arriving and entering LIFTING`() {
        val manager = ReviveManager()
        val config = ReviveConfigData(lightReviveSeconds = 4.0)
        val targetId = UUID.randomUUID()
        val helperId = UUID.randomUUID()

        val started = manager.joinOrStartSession(
            targetId = targetId,
            helperId = helperId,
            targetStage = DownedStage.LIGHT,
            targetPosture = DownedPosture.SUPINE,
            anchorX = 0.0, anchorY = 64.0, anchorZ = 0.0, anchorYaw = 0.0,
            config = config,
            initialPhase = HelperPhase.APPROACHING
        )
        assertNotNull(started)
        assertEquals(HelperPhase.APPROACHING, started!!.phaseForHelper(helperId))
        assertEquals(0, started.liftingHelperCount)

        // While approaching, progress holds at 0.0
        val waitTick = manager.tickSession(targetId, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        assertEquals(ReviveTickStatus.IN_PROGRESS, waitTick.status)
        assertEquals(0.0, waitTick.session!!.progress, 1e-6)

        // Arrival promotes to LIFTING
        val phaseAfterArrival = manager.tickHelperApproach(targetId, helperId, arrived = true)
        assertEquals(HelperPhase.LIFTING, phaseAfterArrival)

        val liftTick = manager.tickSession(targetId, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        assertEquals(ReviveTickStatus.IN_PROGRESS, liftTick.status)
        assertTrue(liftTick.session!!.progress > 0.0)
    }

    @Test
    fun `crampedArea applies crampedRevivePenalty to effective revive speed`() {
        val config = ReviveConfigData(crampedRevivePenalty = 0.05, mainHandNormalItemRevivePenalty = 0.05)
        val targetId = UUID.randomUUID()
        val helperId = UUID.randomUUID()

        val openSession = ReviveSession(
            targetId = targetId,
            helperIds = listOf(helperId),
            helperPhases = mapOf(helperId to HelperPhase.LIFTING),
            animationType = ReviveAnimationType.HAND_PULL,
            crampedArea = false
        )
        val crampedSession = openSession.copy(crampedArea = true)

        assertEquals(1.0, ReviveManager.computeEffectiveSpeedMultiplier(openSession, config), 1e-6)
        assertEquals(1.0 / 1.05, ReviveManager.computeEffectiveSpeedMultiplier(crampedSession, config), 1e-6)
    }

    @Test
    fun `crossing 49 to 50 percent from SUPINE keeps identical visual bodyYaw without 180 flip`() {
        val config = ReviveConfigData()
        val supineYaw = 35.0
        val supineState = PlayerReviveState(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            bodyYaw = supineYaw,
            remainingStageTicks = 1200,
            maxStageTicks = 1200
        )

        val poseAt50DuringRevive = ArticulatedPoseSynthesizer.calculateReviveTargetPose(
            stage = DownedStage.LIGHT,
            animationType = ReviveAnimationType.HAND_PULL,
            initialPosture = DownedPosture.SUPINE,
            bodyYawDegrees = supineYaw.toFloat(),
            progress = 0.50f
        )

        val entered = DownedStateMachine.enterHalfKneelingCheckpoint(supineState, 0.50, config).state
        assertEquals(DownedPosture.HALF_KNEELING, entered.posture)

        val poseAfterCheckpoint = ArticulatedPoseSynthesizer.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = entered.posture,
            bodyYawDegrees = entered.bodyYaw.toFloat(),
            checkpointProgress = entered.checkpointProgress
        )

        assertEquals(
            poseAt50DuringRevive.effectiveFacingYawDegrees(),
            poseAfterCheckpoint.effectiveFacingYawDegrees(),
            0.01f
        )

        // Dropping back down to SUPINE restores original supine visual orientation too
        val dropped = DownedStateMachine.dropToGroundFromHalfKneeling(entered, currentTick = 100L, config = config).state
        assertEquals(DownedPosture.SUPINE, dropped.posture)
        val poseBackInSupine = ArticulatedPoseSynthesizer.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = dropped.posture,
            bodyYawDegrees = dropped.bodyYaw.toFloat()
        )
        assertTrue(
            abs(poseBackInSupine.effectiveFacingYawDegrees() - poseAt50DuringRevive.effectiveFacingYawDegrees()) < 0.01f
        )
    }

    @Test
    fun `turning over SUPINE to PRONE and PRONE to SUPINE keeps bodyPitch flat with zero jump after completion`() {
        val config = ReviveConfigData(rollDurationTicks = 12, rollCooldownTicks = 20)

        for ((startPosture, endPosture) in listOf(
            DownedPosture.SUPINE to DownedPosture.PRONE,
            DownedPosture.PRONE to DownedPosture.SUPINE
        )) {
            var state = PlayerReviveState(
                stage = DownedStage.LIGHT,
                posture = startPosture,
                bodyYaw = 42.0,
                remainingStageTicks = 600,
                maxStageTicks = 600
            )

            // Start turn
            state = DownedStateMachine.requestRoll(state, config, currentTick = 10L).state
            assertTrue(state.isRolling)
            assertEquals(startPosture, state.posture)
            assertEquals(endPosture, state.roll.targetPosture)

            var prevPose = ArticulatedPoseSynthesizer.calculateDownedPose(
                stage = state.stage,
                posture = state.posture,
                bodyYawDegrees = state.bodyYaw.toFloat()
            )
            assertEquals(-ArticulatedPoseSynthesizer.HALF_PI, prevPose.bodyPitch, 1e-5f)

            val maxExpectedSpinStep = 0.80f // easeInOutCubic max derivative at t=0.5 is 3.0 -> 3.0 * PI / 12 ≈ 0.7854 rad/tick

            // Step through ticks 1..11 while turning (and evaluate exact progress = 1.0 right before completion)
            for (step in 1..config.rollDurationTicks) {
                val progress = step.toFloat() / config.rollDurationTicks.toFloat()
                val pose = ArticulatedPoseSynthesizer.calculateDownedPose(
                    stage = state.stage,
                    posture = state.posture,
                    bodyYawDegrees = state.bodyYaw.toFloat(),
                    rollProgress = progress,
                    rollFromPosture = startPosture,
                    rollTargetPosture = endPosture
                )
                // NEVER returns bodyPitch near 0 (standing up)!
                assertEquals(-ArticulatedPoseSynthesizer.HALF_PI, pose.bodyPitch, 1e-5f)
                assertEquals(ArticulatedPoseSynthesizer.TORSO_CENTER_OFFSET, pose.zOffset, 1e-5f)
                assertEquals(prevPose.bodyYawDegrees, pose.bodyYawDegrees, 1e-5f)
                assertTrue(
                    abs(pose.bodySpineSpin - prevPose.bodySpineSpin) <= maxExpectedSpinStep,
                    "Unexpected spine spin jump at step $step: ${prevPose.bodySpineSpin} -> ${pose.bodySpineSpin}"
                )
                prevPose = pose

                // Advance state machine atomically
                state = DownedStateMachine.tick(state, currentTick = 10L + step, config = config).state
            }

            // Atomic completion check: posture switched to endPosture, isRolling == false
            assertFalse(state.isRolling)
            assertEquals(endPosture, state.posture)

            // First tick AFTER isTurning = false must have 0.0 rad difference from progress = 1.0!
            val firstSettledPose = ArticulatedPoseSynthesizer.calculateDownedPose(
                stage = state.stage,
                posture = state.posture,
                bodyYawDegrees = state.bodyYaw.toFloat()
            )
            assertEquals(prevPose.bodyPitch, firstSettledPose.bodyPitch, 1e-5f)
            assertEquals(prevPose.bodySpineSpin, firstSettledPose.bodySpineSpin, 1e-5f)
            assertEquals(prevPose.bodyYawDegrees, firstSettledPose.bodyYawDegrees, 1e-5f)
            assertEquals(prevPose.groundOffsetY, firstSettledPose.groundOffsetY, 1e-5f)
            assertEquals(prevPose.zOffset, firstSettledPose.zOffset, 1e-5f)
            assertEquals(prevPose.head.xRot, firstSettledPose.head.xRot, 1e-5f)
            assertEquals(prevPose.rightArm.lowerBend, firstSettledPose.rightArm.lowerBend, 1e-5f)
            assertEquals(prevPose.leftLeg.lowerBend, firstSettledPose.leftLeg.lowerBend, 1e-5f)
        }
    }

    @Test
    fun `OfflineDownedManager ticks through LIGHT to MEDIUM to SEVERE to DIED_OFFLINE`() {
        val config = ReviveConfigData(
            lightDurationTicks = 20,
            mediumDurationTicks = 20,
            severeDurationTicks = 20
        )
        val manager = OfflineDownedManager()
        val uuid = UUID.randomUUID()
        manager.putRecord(
            OfflineDownedRecord(
                playerUuid = uuid,
                playerName = "Steve",
                stage = DownedStage.LIGHT,
                posture = DownedPosture.SUPINE,
                bodyYaw = 90.0,
                remainingTicks = 2,
                maxTicks = 20,
                health = 6f,
                incidentLog = DownedIncidentLog.EMPTY.recordDowned("Zombie")
            )
        )

        // Paused while being revived
        val paused = manager.tickRecord(uuid, config, isBeingRevived = true)!!
        assertEquals(2, paused.record.remainingTicks)
        assertEquals(OfflineTransitionOutcome.NONE, paused.outcome)

        // Tick 1 -> remaining 1; Tick 2 -> escalate to MEDIUM
        assertEquals(OfflineTransitionOutcome.NONE, manager.tickRecord(uuid, config)!!.outcome)
        val toMedium = manager.tickRecord(uuid, config)!!
        assertEquals(OfflineTransitionOutcome.ESCALATED_STAGE, toMedium.outcome)
        assertEquals(DownedStage.MEDIUM, toMedium.record.stage)
        assertTrue(toMedium.byTimeout)

        // Escalate MEDIUM -> SEVERE by lethal blow
        val toSevere = manager.applyDamage(uuid, 10f, DamageCategory.FIRE, "Blaze", 50L, config)!!
        assertEquals(OfflineTransitionOutcome.ESCALATED_STAGE, toSevere.outcome)
        assertEquals(DownedStage.SEVERE, toSevere.record.stage)
        assertFalse(toSevere.byTimeout)

        // Finish in SEVERE -> DIED_OFFLINE
        val died = manager.applyDamage(uuid, 10f, DamageCategory.FIRE, "Blaze", 60L, config)!!
        assertEquals(OfflineTransitionOutcome.DIED_OFFLINE, died.outcome)
        assertEquals(OfflineResolutionStatus.DIED_OFFLINE, died.record.status)
        assertEquals("Blaze", died.record.incidentLog.resolveFinalCulprit())
    }

    @Test
    fun `OfflineDownedManager completeOfflineRevive from SEVERE attaches TraumaState and marks REVIVED_OFFLINE`() {
        val config = ReviveConfigData(severePunishmentsEnabled = true, severeReviveHealth = 4.0f)
        val manager = OfflineDownedManager()
        val uuid = UUID.randomUUID()
        val ledger = DamageLedger.EMPTY.record(DamageCategory.POISON, 12.0, currentTick = 100L, windowTicks = 600)

        manager.putRecord(
            OfflineDownedRecord(
                playerUuid = uuid,
                playerName = "Alex",
                stage = DownedStage.SEVERE,
                posture = DownedPosture.PRONE,
                bodyYaw = 180.0,
                remainingTicks = 200,
                maxTicks = 400,
                health = 6f,
                damageLedger = ledger
            )
        )

        val result = manager.completeOfflineRevive(uuid, currentTick = 120L, config = config)!!
        assertEquals(OfflineTransitionOutcome.REVIVED_OFFLINE, result.outcome)
        assertEquals(OfflineResolutionStatus.REVIVED_OFFLINE, result.record.status)
        assertEquals(4.0f, result.record.revivedHealth, 1e-4f)
        assertTrue(result.record.traumaOnRevive.active)
        assertEquals(DamageCategory.POISON, result.record.traumaOnRevive.dominantCause)
    }
}
