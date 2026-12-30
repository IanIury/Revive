package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarryTargetKind
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.offline.OfflineDownedManager
import org.ian.revivemod.common.offline.OfflineDownedRecord
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase55Test {

    @Test
    fun `CarryManager transfers CarrySession seamlessly between ONLINE_PLAYER and OFFLINE_BODY`() {
        val manager = CarryManager()
        val cfg = ReviveConfigData.DEFAULT
        val carrier = UUID.randomUUID()
        val victim = UUID.randomUUID()

        val started = manager.startCarry(carrier, victim, CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)
        assertNotNull(started)
        manager.setStabilizing(carrier, true, cfg)
        repeat(50) { manager.tickSessions(cfg) }
        val bonusBeforeLogout = manager.getByCarrier(carrier)!!.stabilizeBonus
        assertTrue(bonusBeforeLogout > 0.10)

        // Player logs out -> transfer onto OfflineDownedEntity without dropping!
        val offlineSession = manager.transferCarriedTarget(victim, victim, CarryTargetKind.OFFLINE_BODY)
        assertNotNull(offlineSession)
        assertEquals(CarryTargetKind.OFFLINE_BODY, offlineSession!!.targetKind)
        assertEquals(carrier, offlineSession.carrierId)
        assertEquals(bonusBeforeLogout, offlineSession.stabilizeBonus, 1e-6)
        assertTrue(manager.isCarrying(carrier))

        // Player logs back in -> transfer back onto ServerPlayer seamlessly!
        val onlineSession = manager.transferCarriedTarget(victim, victim, CarryTargetKind.ONLINE_PLAYER)
        assertNotNull(onlineSession)
        assertEquals(CarryTargetKind.ONLINE_PLAYER, onlineSession!!.targetKind)
        assertEquals(carrier, onlineSession.carrierId)
        assertEquals(bonusBeforeLogout, onlineSession.stabilizeBonus, 1e-6)
    }

    @Test
    fun `OfflineDownedManager updates continuous moved coordinates and dimension`() {
        val manager = OfflineDownedManager()
        val uuid = UUID.randomUUID()
        manager.putRecord(
            OfflineDownedRecord(
                playerUuid = uuid,
                playerName = "Alex",
                stage = DownedStage.LIGHT,
                posture = DownedPosture.SUPINE,
                bodyYaw = 0.0,
                remainingTicks = 400,
                maxTicks = 600,
                health = 6.0f,
                dimensionId = "minecraft:overworld",
                x = 10.0,
                y = 64.0,
                z = 10.0
            )
        )

        manager.updateLocation(uuid, "minecraft:the_nether", 125.5, 70.0, -44.25)
        val updated = manager.getRecord(uuid)!!
        assertEquals("minecraft:the_nether", updated.dimensionId)
        assertEquals(125.5, updated.x, 1e-6)
        assertEquals(70.0, updated.y, 1e-6)
        assertEquals(-44.25, updated.z, 1e-6)
    }

    @Test
    fun `Crouched stabilization slows bleedout to 0_25x and accumulates up to 30pct revive discount`() {
        val manager = CarryManager()
        val cfg = ReviveConfigData.DEFAULT
        val carrier = UUID.randomUUID()
        val victim = UUID.randomUUID()

        manager.startCarry(carrier, victim, CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)
        val stabilizing = manager.setStabilizing(carrier, true, cfg)!!
        assertTrue(stabilizing.stabilizing)
        assertEquals(0.25, CarryManager.carriedTimerRateMultiplier(stabilizing.mode, cfg, stabilizing = true), 1e-6)
        assertFalse(CarryManager.canCarrierSprint(stabilizing.mode, cfg, stabilizing = true))

        repeat(CarryManager.STABILIZE_FULL_TICKS + 10) { manager.tickSessions(cfg) }
        val finalSession = manager.getByCarrier(carrier)!!
        assertEquals(0.30, finalSession.stabilizeBonus, 1e-6)

        val drop = manager.dropByCarrierWithResult(carrier, DownedStage.MEDIUM, voluntary = true, config = cfg)!!
        assertEquals(0.30, drop.stabilizeReviveDiscount, 1e-6)
        assertFalse(drop.shouldEnterHalfKneeling) // MEDIUM does not enter HALF_KNEELING
    }

    @Test
    fun `Coop 2nd-player carry assist accumulates 50pct progress and voluntary LIGHT drop enters HALF_KNEELING`() {
        val manager = CarryManager()
        val cfg = ReviveConfigData.DEFAULT
        val carrier = UUID.randomUUID()
        val victim = UUID.randomUUID()
        val helper2 = UUID.randomUUID()

        // 1. Voluntary drop of LIGHT enters HALF_KNEELING directly (even without co-op helper)
        manager.startCarry(carrier, victim, CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)
        val voluntaryDrop = manager.dropByCarrierWithResult(carrier, DownedStage.LIGHT, voluntary = true, config = cfg)!!
        assertTrue(voluntaryDrop.shouldEnterHalfKneeling)
        assertEquals(0.50, voluntaryDrop.preservedReviveProgress, 1e-6)

        // 2. Forced (damage) drop of LIGHT does NOT enter HALF_KNEELING unless co-op assist reached 50%
        manager.startCarry(carrier, victim, CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)
        val forcedDrop = manager.dropByCarrierWithResult(carrier, DownedStage.LIGHT, voluntary = false, config = cfg)!!
        assertFalse(forcedDrop.shouldEnterHalfKneeling)

        // 3. Co-op helper holding RMB on a carried MEDIUM ally builds 50% progress preserved on drop!
        manager.startCarry(carrier, victim, CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)
        val assisted = manager.setCoopHelper(victim, helper2, DownedStage.MEDIUM, cfg)!!
        assertEquals(helper2, assisted.coopHelperId)
        assertEquals(0.20, CarryManager.carriedTimerRateMultiplier(assisted.mode, cfg, coopAssisted = true), 1e-6)

        repeat(CarryManager.COOP_ASSIST_FULL_TICKS + 10) { manager.tickSessions(cfg) }
        val dropAfterCoop = manager.dropByCarrierWithResult(carrier, DownedStage.MEDIUM, voluntary = true, config = cfg)!!
        assertEquals(0.50, dropAfterCoop.preservedReviveProgress, 1e-6)
    }

    @Test
    fun `Pickup animation rises smoothly from ground and PRINCESS_CARRY centers torso over chest`() {
        val groundLocal = CarryManager.computeCoupledLocalOffset(CarryMode.PRINCESS_CARRY, CarryMode.PRINCESS_CARRY, pickupProgress = 0.0)
        val chestLocal = CarryManager.computeCoupledLocalOffset(CarryMode.PRINCESS_CARRY, CarryMode.PRINCESS_CARRY, pickupProgress = 1.0)
        assertTrue(chestLocal.up > groundLocal.up + 0.60, "Pickup must lift carried body cleanly from ground to chest")

        // Swap arc pushes out along +right shoulder so carried body clears carrier's torso
        val midSwap = CarryManager.computeCoupledLocalOffset(CarryMode.PIGGYBACK, CarryMode.PRINCESS_CARRY, pickupProgress = 1.0, swapProgress = 0.5)
        assertTrue(midSwap.right > 0.35, "Mid-swap shoulder arc should clear carrier torso laterally")

        // PRINCESS_CARRY pose uses full TORSO_CENTER_OFFSET (0.85f) so torso (not feet!) is held in front of chest
        val carriedPrincess = ArticulatedPoseSynthesizer.calculateCarriedPose(CarryMode.PRINCESS_CARRY, carrierYawDegrees = 0f)
        assertEquals(ArticulatedPoseSynthesizer.TORSO_CENTER_OFFSET, carriedPrincess.zOffset, 1e-4f)

        // Carried first-person head camera sits smoothly elevated relative to carrier
        val headPos = CarryManager.computeCarriedHeadWorldPosition(0.0, 64.0, 0.0, 0.0, CarryMode.PRINCESS_CARRY)
        assertTrue(headPos.y > 65.0, "Carried head camera should sit at chest/shoulder height above ground")
    }
}
