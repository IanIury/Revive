package org.ian.revivemod.common

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.rescue.GuardianAction
import org.ian.revivemod.common.rescue.GuardianRescueLogic
import org.ian.revivemod.common.rescue.GuardianRuntimeState
import org.ian.revivemod.common.rescue.GuardianState
import org.ian.revivemod.common.state.DownedStateMachine
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test

class Phase78Test {

    @Test
    fun `GuardianRescueLogic prefers out-of-FOV behind-camera spawn points in 8 to 16 block range`() {
        val playerPos = Vec3d(0.0, 64.0, 0.0)
        // Player looking straight North (+Z)
        val lookDir = Vec3d(0.0, 0.0, 1.0)

        val candidates = listOf(
            Vec3d(0.0, 64.0, 11.0),   // Directly IN FRONT (dot = +1.0)
            Vec3d(10.0, 64.0, 5.0),   // Front-right (dot > 0)
            Vec3d(2.0, 64.0, -2.0),   // Too close (< 8 blocks)
            Vec3d(0.0, 64.0, -22.0),  // Too far (> 16 blocks)
            Vec3d(-1.0, 64.0, -11.5), // Directly BEHIND camera in ideal range (dot ~ -0.996)!
            Vec3d(8.0, 64.0, -6.0)    // Behind-right (dot ~ -0.6)
        )

        val selected = GuardianRescueLogic.selectBestSpawnPoint(playerPos, lookDir, candidates)
        assertNotNull(selected)
        assertEquals(-1.0, selected!!.x, 1e-4)
        assertEquals(-11.5, selected.z, 1e-4)
        assertTrue(GuardianRescueLogic.isOutsidePlayerFov(playerPos, lookDir, selected))
    }

    @Test
    fun `GuardianRescueLogic falls back cleanly when behind-camera points are all blocked`() {
        val playerPos = Vec3d(0.0, 64.0, 0.0)
        val lookDir = Vec3d(0.0, 0.0, 1.0)

        val frontOnly = listOf(
            Vec3d(0.0, 64.0, 11.0),  // Straight ahead (dot = +1.0)
            Vec3d(11.0, 64.0, 1.0)   // Off to the right side (dot ~ +0.09, most off-axis!)
        )
        val chosen = GuardianRescueLogic.selectBestSpawnPoint(playerPos, lookDir, frontOnly)
        assertNotNull(chosen)
        assertEquals(11.0, chosen!!.x, 1e-4)
    }

    @Test
    fun `GuardianRescueLogic triggers TELEPORT_TO_TARGET after 5s timeout if unable to reach downed player`() {
        var rt = GuardianRuntimeState()
        var triggeredTeleport = false

        for (t in 1..GuardianRescueLogic.APPROACH_TELEPORT_TIMEOUT_TICKS) {
            val res = GuardianRescueLogic.tick(
                current = rt,
                targetPresentAndAlive = true,
                targetStillDowned = true,
                distanceToTarget = 12.0,
                isCurrentlyRevivingTarget = false,
                isVisibleToTarget = true
            )
            rt = res.nextState
            if (t < GuardianRescueLogic.APPROACH_TELEPORT_TIMEOUT_TICKS) {
                assertEquals(GuardianState.APPROACHING, rt.state)
                assertEquals(GuardianAction.NONE, res.action)
            } else {
                assertEquals(GuardianState.REVIVING, rt.state)
                assertEquals(GuardianAction.TELEPORT_TO_TARGET, res.action)
                assertEquals(1, rt.teleportCount)
                triggeredTeleport = true
            }
        }
        assertTrue(triggeredTeleport)
    }

    @Test
    fun `GuardianRescueLogic completes revive then flees and despawns when out of sight or at 5s timeout`() {
        // 1. Reaches target immediately -> START_REVIVE
        val r1 = GuardianRescueLogic.tick(
            current = GuardianRuntimeState(),
            targetPresentAndAlive = true,
            targetStillDowned = true,
            distanceToTarget = 1.5,
            isCurrentlyRevivingTarget = false,
            isVisibleToTarget = true
        )
        assertEquals(GuardianState.REVIVING, r1.nextState.state)
        assertEquals(GuardianAction.START_REVIVE, r1.action)

        // 2. Target is now revived (ALIVE -> targetStillDowned == false) -> BEGIN_FLEE
        val r2 = GuardianRescueLogic.tick(
            current = r1.nextState,
            targetPresentAndAlive = true,
            targetStillDowned = false,
            distanceToTarget = 1.5,
            isCurrentlyRevivingTarget = false,
            isVisibleToTarget = true
        )
        assertEquals(GuardianState.FLEEING, r2.nextState.state)
        assertEquals(GuardianAction.BEGIN_FLEE, r2.action)

        // 3a. Escaping out of line-of-sight despawns cleanly after MIN_FLEE_TICKS_BEFORE_LOS_DESPAWN
        var fleeState = r2.nextState
        var despawnedByLos = false
        for (t in 1..GuardianRescueLogic.MIN_FLEE_TICKS_BEFORE_LOS_DESPAWN) {
            val step = GuardianRescueLogic.tick(
                current = fleeState,
                targetPresentAndAlive = true,
                targetStillDowned = false,
                distanceToTarget = 14.0,
                isCurrentlyRevivingTarget = false,
                isVisibleToTarget = false
            )
            fleeState = step.nextState
            if (step.action == GuardianAction.DESPAWN_PARTICLES) {
                despawnedByLos = true
                assertEquals(GuardianState.DESPAWNING, fleeState.state)
            }
        }
        assertTrue(despawnedByLos)

        // 3b. Even if rescued player stares directly at guardian the entire time, 5s (100t) timeout forces despawn!
        var watchedState = r2.nextState
        var despawnedByTimeout = false
        for (t in 1..GuardianRescueLogic.FLEE_DESPAWN_TIMEOUT_TICKS) {
            val step = GuardianRescueLogic.tick(
                current = watchedState,
                targetPresentAndAlive = true,
                targetStillDowned = false,
                distanceToTarget = 6.0,
                isCurrentlyRevivingTarget = false,
                isVisibleToTarget = true
            )
            watchedState = step.nextState
            if (step.action == GuardianAction.DESPAWN_PARTICLES) {
                despawnedByTimeout = true
            }
        }
        assertTrue(despawnedByTimeout)
        assertEquals(GuardianState.DESPAWNING, watchedState.state)
    }

    @Test
    fun `timerFrozen completely pauses downed countdown and resets cleanly upon revive`() {
        val cfg = ReviveConfigData.DEFAULT
        val downed = DownedStateMachine.forceStage(
            state = PlayerReviveState.initial(),
            targetStage = DownedStage.LIGHT,
            currentTick = 100L,
            config = cfg
        ).state
        val frozen = DownedStateMachine.setTimerFrozen(downed, true)
        assertTrue(frozen.timerFrozen)
        val startTicks = frozen.remainingStageTicks

        // Tick 200 times with no helpers: remainingStageTicks MUST stay 100% frozen!
        var cur = frozen
        for (i in 1..200) {
            cur = DownedStateMachine.tick(cur, 100L + i, cfg, isBeingRevived = false).state
        }
        assertEquals(startTicks, cur.remainingStageTicks)
        assertEquals(DownedStage.LIGHT, cur.stage)
        assertTrue(cur.timerFrozen)

        // Adjusting remaining ticks works cleanly and preserves frozen flag
        val edited = DownedStateMachine.setRemainingStageTicks(cur, 300)
        assertEquals(300, edited.remainingStageTicks)
        assertTrue(edited.timerFrozen)

        // Unfreezing resumes normal countdown
        val unfrozen = DownedStateMachine.setTimerFrozen(edited, false)
        assertFalse(unfrozen.timerFrozen)
        val afterUnfreeze = DownedStateMachine.tick(unfrozen, 301L, cfg).state
        assertTrue(afterUnfreeze.remainingStageTicks < 300)

        // Reviving always clears timerFrozen
        val revived = DownedStateMachine.revive(cur, 400L, cfg).state
        assertFalse(revived.timerFrozen)
        assertEquals(DownedStage.ALIVE, revived.stage)
    }
}
