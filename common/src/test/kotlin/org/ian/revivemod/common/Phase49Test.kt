package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.config.SelfReviveQteMode
import org.ian.revivemod.common.damage.DamageCategory
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.ClimbDirection
import org.ian.revivemod.common.model.ClimbHitboxPhase
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.state.GiveUpController
import org.ian.revivemod.common.state.GiveUpState
import org.ian.revivemod.common.state.LedgeClimbController
import org.ian.revivemod.common.state.LedgeClimbState
import org.ian.revivemod.common.state.QteAttemptOutcome
import org.ian.revivemod.common.state.SelfReviveQteController
import org.ian.revivemod.common.state.TransitionOutcome
import org.ian.revivemod.common.trauma.ActiveTraumaEntry
import org.ian.revivemod.common.trauma.ActiveTraumas
import org.ian.revivemod.common.trauma.BodyRegion
import org.ian.revivemod.common.trauma.TraumaRegistry
import org.ian.revivemod.common.trauma.TraumaSeverity
import org.ian.revivemod.common.ui.MedicalManualLayoutCalculator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotEquals
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase49Test {

    // -------------------------------------------------------------------------
    // PART 1: 3-Phase Dynamic Climb Hitbox + CRAMPED Exit & Pit-Exit Climb
    // -------------------------------------------------------------------------

    @Test
    fun `ledge climb transitions through 3 dynamic hitbox phases cleanly`() {
        assertEquals(ClimbHitboxPhase.PREPARE_LYING, LedgeClimbController.resolveHitboxPhase(0.05, active = true))
        assertEquals(ClimbHitboxPhase.WALL_COMPACT_VERTICAL, LedgeClimbController.resolveHitboxPhase(0.20, active = true))
        assertEquals(ClimbHitboxPhase.WALL_COMPACT_VERTICAL, LedgeClimbController.resolveHitboxPhase(0.55, active = true))
        assertEquals(ClimbHitboxPhase.TOP_SETTLE_PRONE, LedgeClimbController.resolveHitboxPhase(0.70, active = true))
        assertEquals(ClimbHitboxPhase.TOP_SETTLE_PRONE, LedgeClimbController.resolveHitboxPhase(0.98, active = true))

        val phase2Box = LedgeClimbController.hitboxForPhase(0.0, 64.0, 0.0, 0.0, ClimbHitboxPhase.WALL_COMPACT_VERTICAL)
        assertEquals(0.60, phase2Box.maxX - phase2Box.minX, 1e-4)
        assertEquals(1.25, phase2Box.maxY - phase2Box.minY, 1e-4)
        assertEquals(0.60, phase2Box.maxZ - phase2Box.minZ, 1e-4)

        val phase3Box = LedgeClimbController.hitboxForPhase(0.0, 65.0, 1.0, 0.0, ClimbHitboxPhase.TOP_SETTLE_PRONE)
        assertEquals(0.60, phase3Box.maxX - phase3Box.minX, 1e-4)
        assertEquals(0.50, phase3Box.maxY - phase3Box.minY, 1e-4)
        assertEquals(1.65, phase3Box.maxZ - phase3Box.minZ, 1e-4)
    }

    @Test
    fun `cramped player can exit to prone via roll only when adjacent space is clear`() {
        val config = ReviveConfigData.DEFAULT
        val cramped = PlayerReviveState.initial().copy(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.CRAMPED,
            remainingStageTicks = 600
        )

        assertFalse(DownedStateMachine.canRoll(cramped, config, hasSpaceToExitCramped = false))
        assertTrue(DownedStateMachine.canRoll(cramped, config, hasSpaceToExitCramped = true))

        val blockedRes = DownedStateMachine.requestRoll(
            state = cramped,
            config = config,
            currentTick = 100L,
            hasSpaceToExitCramped = false
        )
        assertEquals(TransitionOutcome.NONE, blockedRes.outcome)
        assertEquals(DownedPosture.CRAMPED, blockedRes.state.posture)

        val clearRes = DownedStateMachine.requestRoll(
            state = cramped,
            config = config,
            currentTick = 100L,
            hasSpaceToExitCramped = true
        )
        assertEquals(TransitionOutcome.POSTURE_CHANGED, clearRes.outcome)
        assertEquals(DownedPosture.PRONE, clearRes.state.posture)
    }

    @Test
    fun `cramped player can start and complete 1-block pit-exit climb to prone`() {
        val config = ReviveConfigData.DEFAULT.copy(climbDurationTicks = 20)
        assertTrue(LedgeClimbController.canStartClimb(DownedStage.LIGHT, DownedPosture.CRAMPED, config))
        assertTrue(LedgeClimbController.canStartClimb(DownedStage.MEDIUM, DownedPosture.CRAMPED, config))
        assertFalse(LedgeClimbController.canStartClimb(DownedStage.SEVERE, DownedPosture.CRAMPED, config))

        // Any look direction from CRAMPED resolves to FORWARD
        assertEquals(ClimbDirection.FORWARD, LedgeClimbController.resolveClimbDirection(0.0, 175.0, DownedPosture.CRAMPED))

        var state = LedgeClimbState.IDLE
        var sawWallCompact = false
        var sawTopSettle = false
        var completed = false

        for (tick in 0 until 40) {
            val res = LedgeClimbController.tick(
                current = state,
                stage = DownedStage.LIGHT,
                posture = DownedPosture.CRAMPED,
                bodyYawDegrees = 0.0,
                lookYawDegrees = 90.0,
                holdingClimbKey = tick < 15, // release after commit point (55%)!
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
            state = res.state
            if (tick == 0) {
                assertTrue(res.started)
                assertTrue(state.fromCramped)
            }
            if (state.active && state.hitboxPhase == ClimbHitboxPhase.WALL_COMPACT_VERTICAL) sawWallCompact = true
            if (state.active && state.hitboxPhase == ClimbHitboxPhase.TOP_SETTLE_PRONE) sawTopSettle = true
            if (res.completed) {
                completed = true
                assertEquals(65.04, res.desiredY!!, 1e-3)
                break
            }
        }
        assertTrue(sawWallCompact, "Should enter WALL_COMPACT_VERTICAL phase during climb")
        assertTrue(sawTopSettle, "Should enter TOP_SETTLE_PRONE phase before landing")
        assertTrue(completed, "Should auto-complete climb after passing 55% commit threshold")

        // Verify CRAMPED -> PRONE procedural pose synthesizes without NaNs and rises smoothly
        val poseMid = ArticulatedPoseSynthesizer.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.CRAMPED,
            bodyYawDegrees = 90f,
            climbProgress = 0.50f,
            climbFromCramped = true
        )
        val poseEnd = ArticulatedPoseSynthesizer.calculateDownedPose(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.CRAMPED,
            bodyYawDegrees = 90f,
            climbProgress = 0.95f,
            climbFromCramped = true
        )
        assertFalse(poseMid.bodyPitch.isNaN())
        assertFalse(poseEnd.bodyPitch.isNaN())
        assertNotEquals(poseMid.bodyPitch, poseEnd.bodyPitch)
    }

    // -------------------------------------------------------------------------
    // PART 2: Hold-to-Give-Up + Kill Credit Preservation
    // -------------------------------------------------------------------------

    @Test
    fun `give up from LIGHT takes 3s to MEDIUM, +3s to SEVERE, +3s to DEATH (9s total)`() {
        val config = ReviveConfigData.DEFAULT // 3.0s / 3.0s / 3.0s (direct severe 6.0s)
        var gu = GiveUpState.IDLE
        var stage = DownedStage.LIGHT
        var mediumAt = -1
        var severeAt = -1
        var deathAt = -1

        for (tick in 1..200) {
            val res = GiveUpController.tick(gu, stage, holdingKey = true, config = config)
            gu = res.state
            if (res.steppedToNextStage) {
                stage = res.targetNextStage!!
                if (stage == DownedStage.MEDIUM) mediumAt = tick
                if (stage == DownedStage.SEVERE) severeAt = tick
            }
            if (res.triggeredDeath) {
                deathAt = tick
                break
            }
        }

        assertEquals(60, mediumAt, "LIGHT -> MEDIUM should take 3.0s (60 ticks)")
        assertEquals(120, severeAt, "MEDIUM -> SEVERE should take +3.0s (120 ticks total)")
        assertEquals(180, deathAt, "SEVERE -> DEATH after starting in LIGHT should take +3.0s (180 ticks / 9s total)")
    }

    @Test
    fun `give up starting directly in SEVERE takes 6s and releasing resets progress`() {
        val config = ReviveConfigData.DEFAULT
        var gu = GiveUpState.IDLE

        // Hold 50 ticks then release
        for (i in 1..50) {
            gu = GiveUpController.tick(gu, DownedStage.SEVERE, holdingKey = true, config = config).state
        }
        assertTrue(gu.holding)
        assertEquals(50, gu.holdTicks)
        assertEquals(120, gu.requiredTicks)

        // Release resets immediately
        gu = GiveUpController.tick(gu, DownedStage.SEVERE, holdingKey = false, config = config).state
        assertFalse(gu.holding)
        assertEquals(0, gu.holdTicks)

        // Now hold continuously from SEVERE -> 120 ticks (6s) to death
        var deathAt = -1
        for (tick in 1..150) {
            val res = GiveUpController.tick(gu, DownedStage.SEVERE, holdingKey = true, config = config)
            gu = res.state
            if (res.triggeredDeath) {
                deathAt = tick
                break
            }
        }
        assertEquals(120, deathAt, "Direct SEVERE -> DEATH should take 6.0s (120 ticks)")
    }

    @Test
    fun `give up preserves original attacker kill credit in DownedIncidentLog`() {
        val config = ReviveConfigData.DEFAULT
        val downed = DownedStateMachine.onLethalDamage(
            state = PlayerReviveState.initial(),
            look = Vec3d(0.0, 0.0, 1.0),
            velocity = Vec3d.ZERO,
            damageSourceDir = Vec3d(0.0, 0.0, -1.0),
            damageCategory = DamageCategory.PHYSICAL,
            damageAmount = 10.0,
            currentTick = 100L,
            config = config,
            attackerName = "Skeleton"
        ).state

        val step1 = DownedStateMachine.applyGiveUpStep(downed, DownedStage.MEDIUM, currentTick = 160L, config = config)
        assertEquals(DownedStage.MEDIUM, step1.state.stage)
        assertEquals(DownedIncidentLog.GIVE_UP_MARKER, step1.state.incidentLog.worsenedToMediumBy)
        assertEquals("Skeleton", step1.state.incidentLog.resolveFinalCulprit())

        val step2 = DownedStateMachine.applyGiveUpStep(step1.state, DownedStage.SEVERE, currentTick = 220L, config = config)
        assertEquals(DownedStage.SEVERE, step2.state.stage)
        assertEquals(DownedIncidentLog.GIVE_UP_MARKER, step2.state.incidentLog.worsenedToSevereBy)

        val step3 = DownedStateMachine.applyGiveUpStep(step2.state, null, currentTick = 280L, config = config)
        assertEquals(TransitionOutcome.DIED, step3.outcome)
        assertEquals(DownedIncidentLog.GIVE_UP_MARKER, step3.incidentLogAtDeath?.killedBy)
        assertEquals("Skeleton", step3.incidentLogAtDeath?.resolveFinalCulprit(), "Original attacker credit must NEVER be erased by Give Up!")
    }

    // -------------------------------------------------------------------------
    // PART 2B: Self-Revive QTE Mini-Challenge in LIGHT
    // -------------------------------------------------------------------------

    @Test
    fun `self-revive QTE respects mode, blocks severe trauma, succeeds after N hits, and penalizes failure`() {
        val config = ReviveConfigData.DEFAULT.copy(
            selfReviveQteMode = SelfReviveQteMode.SINGLEPLAYER_ONLY,
            selfReviveQteStagesCount = 4,
            selfReviveQteFailureTraumaPenalty = 1
        )
        val lightState = PlayerReviveState.initial().copy(
            stage = DownedStage.LIGHT,
            posture = DownedPosture.SUPINE,
            remainingStageTicks = 600
        )

        assertTrue(SelfReviveQteController.isEligible(lightState, config, isSingleplayerOrSolo = true))
        assertFalse(SelfReviveQteController.isEligible(lightState, config, isSingleplayerOrSolo = false))
        assertTrue(
            SelfReviveQteController.isEligible(
                lightState,
                config.copy(selfReviveQteMode = SelfReviveQteMode.ALWAYS),
                isSingleplayerOrSolo = false
            )
        )
        assertFalse(
            SelfReviveQteController.isEligible(
                lightState,
                config.copy(selfReviveQteMode = SelfReviveQteMode.DISABLED),
                isSingleplayerOrSolo = true
            )
        )

        // Blocked when carrying an active SEVERE trauma
        val severeTraumaState = lightState.copy(
            activeTraumas = ActiveTraumas(
                listOf(
                    ActiveTraumaEntry(
                        definitionId = TraumaRegistry.ID_FRACTURE,
                        region = BodyRegion.LEFT_LEG,
                        severity = TraumaSeverity.SEVERE,
                        dominantCause = DamageCategory.FALL,
                        remainingRecoveryTicks = 6000,
                        maxRecoveryTicks = 6000
                    )
                )
            )
        )
        assertFalse(SelfReviveQteController.isEligible(severeTraumaState, config, isSingleplayerOrSolo = true))

        // 4 consecutive hits inside target zone -> SUCCESS_REVIVED
        var qte = SelfReviveQteController.start(config, seed = 42L)
        for (hit in 1..4) {
            val midZone = (qte.targetZoneStart + qte.targetZoneEnd) * 0.5
            qte = qte.copy(cursorPos = midZone)
            val res = SelfReviveQteController.submitPress(qte, seed = 42L + hit)
            qte = res.state
            if (hit < 4) {
                assertEquals(QteAttemptOutcome.HIT_STAGE, res.outcome)
                assertEquals(hit, qte.completedStages)
            } else {
                assertEquals(QteAttemptOutcome.SUCCESS_REVIVED, res.outcome)
                assertFalse(qte.active)
            }
        }

        // Miss outside target zone -> FAILED_ESCALATED + escalates to MEDIUM with +1 trauma severity bonus
        val missStart = SelfReviveQteController.start(config, seed = 99L).copy(cursorPos = 0.01)
        val missRes = SelfReviveQteController.submitPress(missStart)
        assertEquals(QteAttemptOutcome.FAILED_ESCALATED, missRes.outcome)

        val escalated = DownedStateMachine.applySelfReviveQteFailure(lightState, currentTick = 200L, config = config)
        assertEquals(DownedStage.MEDIUM, escalated.state.stage)
        assertEquals(1, escalated.state.extraTraumaSeverityBonus)
        assertEquals(DownedIncidentLog.QTE_FAILED_MARKER, escalated.state.incidentLog.worsenedToMediumBy)

        // When revived from MEDIUM after QTE failure, trauma is promoted MEDIUM -> SEVERE (+1 tier)!
        val revivedRes = DownedStateMachine.revive(escalated.state, currentTick = 260L, config = config)
        assertEquals(DownedStage.ALIVE, revivedRes.state.stage)
        assertEquals(0, revivedRes.state.extraTraumaSeverityBonus)
        assertEquals(TraumaSeverity.SEVERE, revivedRes.state.resolvedActiveTraumas().highestSeverity())
    }

    // -------------------------------------------------------------------------
    // PART 3: Responsive Dark Glass Medical Manual Layout Calculator
    // -------------------------------------------------------------------------

    @Test
    fun `medical manual layout adapts cleanly across GUI scales 1 to 4 without overlap`() {
        val viewports = listOf(320 to 240, 427 to 240, 640 to 360, 960 to 540, 1280 to 720)
        for ((w, h) in viewports) {
            val layout = MedicalManualLayoutCalculator.compute(w, h)
            assertTrue(layout.panelX >= 0 && layout.panelX + layout.panelW <= w, "Panel X out of bounds for ${w}x$h")
            assertTrue(layout.panelY >= 0 && layout.panelY + layout.panelH <= h, "Panel Y out of bounds for ${w}x$h")
            assertTrue(layout.contentX > layout.panelX)
            assertTrue(layout.contentY > layout.tabY + layout.tabH)
            assertTrue(layout.footerY >= layout.contentY + layout.contentH)
            assertTrue(layout.rightColX > layout.leftColX + layout.leftColW)
            assertTrue(layout.tabW > 30)
        }
    }
}
