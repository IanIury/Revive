package org.ian.revivemod.common.revive

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class ReviveSessionTest {

    private val config = ReviveConfigData(
        lightReviveSeconds = 2.0,   // 40 ticks
        mediumReviveSeconds = 4.0,  // 80 ticks
        severeReviveSeconds = 6.0,  // 120 ticks
        extraHelperSpeedBonus = 0.5, // +50% per extra helper
        maxReviveHelpers = 3,
        reviveProgressDecayPerSecond = 0.5,
        resetReviveProgressOnCancel = false
    )

    @Test
    fun `selects animation type by stage and upgrades to DUAL_ASSIST when second helper joins`() {
        val manager = ReviveManager()
        val target = UUID.randomUUID()
        val helper1 = UUID.randomUUID()
        val helper2 = UUID.randomUUID()

        val s1 = manager.joinOrStartSession(
            target, helper1, DownedStage.LIGHT, DownedPosture.SUPINE,
            10.0, 64.0, 20.0, 0.0, config
        )
        assertNotNull(s1)
        assertEquals(ReviveAnimationType.HAND_PULL, s1!!.animationType)

        val s2 = manager.joinOrStartSession(
            target, helper2, DownedStage.LIGHT, DownedPosture.SUPINE,
            10.0, 64.0, 20.0, 0.0, config
        )
        assertNotNull(s2)
        assertEquals(ReviveAnimationType.DUAL_ASSIST, s2!!.animationType)
        assertEquals(listOf(helper1, helper2), s2.helperIds)

        // Single helper on LIGHT + PRONE selects SIDE_ARM_LIFT
        val proneTarget = UUID.randomUUID()
        val proneHelper = UUID.randomUUID()
        val sProne = manager.joinOrStartSession(
            proneTarget, proneHelper, DownedStage.LIGHT, DownedPosture.PRONE,
            0.0, 64.0, 0.0, 0.0, config
        )
        assertEquals(ReviveAnimationType.SIDE_ARM_LIFT, sProne!!.animationType)

        // Single helper on SEVERE selects HEAVY_TWO_HAND_LIFT
        val severeTarget = UUID.randomUUID()
        val severeHelper = UUID.randomUUID()
        val s3 = manager.joinOrStartSession(
            severeTarget, severeHelper, DownedStage.SEVERE, DownedPosture.PRONE,
            0.0, 64.0, 0.0, 90.0, config
        )
        assertEquals(ReviveAnimationType.HEAVY_TWO_HAND_LIFT, s3!!.animationType)
    }

    @Test
    fun `extra helpers accelerate revive progress according to extraHelperSpeedBonus`() {
        val singleManager = ReviveManager()
        val dualManager = ReviveManager()
        val target = UUID.randomUUID()
        val h1 = UUID.randomUUID()
        val h2 = UUID.randomUUID()

        singleManager.joinOrStartSession(target, h1, DownedStage.MEDIUM, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config)
        dualManager.joinOrStartSession(target, h1, DownedStage.MEDIUM, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config)
        dualManager.joinOrStartSession(target, h2, DownedStage.MEDIUM, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config)

        val singleRes = singleManager.tickSession(target, DownedStage.MEDIUM, DownedPosture.PRONE, config)
        val dualRes = dualManager.tickSession(target, DownedStage.MEDIUM, DownedPosture.PRONE, config)

        // Medium = 80 ticks; 1 helper = 1/80 = 0.0125; 2 helpers (+50%) = 1.5/80 = 0.01875
        assertEquals(1.0 / 80.0, singleRes.session!!.progress, 1e-6)
        assertEquals(1.5 / 80.0, dualRes.session!!.progress, 1e-6)
    }

    @Test
    fun `progress decays smoothly when all helpers leave and cancels at zero`() {
        val manager = ReviveManager()
        val target = UUID.randomUUID()
        val helper = UUID.randomUUID()

        manager.joinOrStartSession(target, helper, DownedStage.LIGHT, DownedPosture.SUPINE, 0.0, 64.0, 0.0, 0.0, config)

        // Advance 4 ticks -> progress = 4/40 = 0.10
        repeat(4) {
            manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        }
        assertEquals(0.10, manager.getSessionForTarget(target)!!.progress, 1e-6)

        // Helper leaves -> session remains for decay
        manager.leaveSession(target, helper, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        val decay1 = manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        assertEquals(ReviveTickStatus.DECAYING, decay1.status)
        assertEquals(0.075, decay1.session!!.progress, 1e-6)

        // 3 more decay ticks bring progress to 0 -> CANCELLED
        manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        val cancelled = manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
        assertEquals(ReviveTickStatus.CANCELLED, cancelled.status)
        assertNull(manager.getSessionForTarget(target))
    }

    @Test
    fun `simulated session progresses to completion for solo debug testing`() {
        val manager = ReviveManager()
        val target = UUID.randomUUID()

        val sim = manager.startSimulatedSession(
            target, simulatedHelpers = 2,
            DownedStage.LIGHT, DownedPosture.SUPINE,
            0.0, 64.0, 0.0, 0.0, config
        )
        assertNotNull(sim)
        assertEquals(ReviveAnimationType.DUAL_ASSIST, sim!!.animationType)
        assertEquals(2, sim.effectiveHelperCount)

        // Light = 40 ticks; 2 helpers (+50%) => ~27 ticks to complete
        var completed = false
        for (i in 1..30) {
            val res = manager.tickSession(target, DownedStage.LIGHT, DownedPosture.SUPINE, config)
            if (res.status == ReviveTickStatus.COMPLETED) {
                completed = true
                assertEquals(1.0, res.session!!.progress, 1e-6)
                break
            }
        }
        assertTrue(completed)
        assertNull(manager.getSessionForTarget(target))
    }

    @Test
    fun `enforces maxReviveHelpers cap`() {
        val manager = ReviveManager()
        val target = UUID.randomUUID()
        val h1 = UUID.randomUUID()
        val h2 = UUID.randomUUID()
        val h3 = UUID.randomUUID()
        val h4 = UUID.randomUUID()

        assertNotNull(manager.joinOrStartSession(target, h1, DownedStage.SEVERE, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config))
        assertNotNull(manager.joinOrStartSession(target, h2, DownedStage.SEVERE, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config))
        assertNotNull(manager.joinOrStartSession(target, h3, DownedStage.SEVERE, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config))
        assertNull(manager.joinOrStartSession(target, h4, DownedStage.SEVERE, DownedPosture.PRONE, 0.0, 64.0, 0.0, 0.0, config))
    }
}
