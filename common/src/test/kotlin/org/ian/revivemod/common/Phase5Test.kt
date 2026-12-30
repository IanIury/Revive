package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarrySevereOutcome
import org.ian.revivemod.common.carry.CarryTargetKind
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.corpse.CorpseDecompositionCalculator
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.model.DownedPosture
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.state.TimerModifierCalculator
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNotNull
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase5Test {

    @Test
    fun `PRINCESS_CARRY allows all stages and corpses while PIGGYBACK only allows conscious LIGHT and MEDIUM`() {
        val manager = CarryManager()
        val cfg = ReviveConfigData.DEFAULT
        val carrier = UUID.randomUUID()
        val target = UUID.randomUUID()

        assertTrue(CarryManager.isConsciousForPiggyback(CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT))
        assertTrue(CarryManager.isConsciousForPiggyback(CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM))
        assertFalse(CarryManager.isConsciousForPiggyback(CarryTargetKind.ONLINE_PLAYER, DownedStage.SEVERE))
        assertFalse(CarryManager.isConsciousForPiggyback(CarryTargetKind.CORPSE, DownedStage.ALIVE))

        assertTrue(manager.canStartCarry(carrier, target, CarryTargetKind.ONLINE_PLAYER, DownedStage.SEVERE, CarryMode.PRINCESS_CARRY, cfg))
        assertTrue(manager.canStartCarry(carrier, target, CarryTargetKind.CORPSE, DownedStage.ALIVE, CarryMode.PRINCESS_CARRY, cfg))
        assertFalse(manager.canStartCarry(carrier, target, CarryTargetKind.ONLINE_PLAYER, DownedStage.SEVERE, CarryMode.PIGGYBACK, cfg))
        assertFalse(manager.canStartCarry(carrier, target, CarryTargetKind.CORPSE, DownedStage.ALIVE, CarryMode.PIGGYBACK, cfg))

        // Requesting PIGGYBACK on a corpse automatically falls back to PRINCESS_CARRY
        val corpseCarry = manager.startCarry(carrier, target, CarryTargetKind.CORPSE, DownedStage.ALIVE, CarryMode.PIGGYBACK, 0L, cfg)
        assertNotNull(corpseCarry)
        assertEquals(CarryMode.PRINCESS_CARRY, corpseCarry!!.mode)
        assertNull(manager.requestSwapMode(carrier, DownedStage.ALIVE, cfg))
    }

    @Test
    fun `Carry mode policies enforce speed, sprint, combat, timer slowdown, and heavy damage drop`() {
        val cfg = ReviveConfigData.DEFAULT

        // PRINCESS_CARRY: faster, can sprint, NO attack, NO shield, 0.6x bleedout timer
        assertEquals(0.88, CarryManager.carrierSpeedMultiplier(CarryMode.PRINCESS_CARRY, cfg), 1e-6)
        assertTrue(CarryManager.canCarrierSprint(CarryMode.PRINCESS_CARRY, cfg))
        assertFalse(CarryManager.canCarrierAttack(CarryMode.PRINCESS_CARRY, cfg))
        assertFalse(CarryManager.canCarrierUseShield(CarryMode.PRINCESS_CARRY, cfg))
        assertEquals(0.60, CarryManager.carriedTimerRateMultiplier(CarryMode.PRINCESS_CARRY, cfg), 1e-6)

        // PIGGYBACK: slower, NO sprint, CAN attack, CAN shield, 1.0x bleedout timer
        assertEquals(0.68, CarryManager.carrierSpeedMultiplier(CarryMode.PIGGYBACK, cfg), 1e-6)
        assertFalse(CarryManager.canCarrierSprint(CarryMode.PIGGYBACK, cfg))
        assertTrue(CarryManager.canCarrierAttack(CarryMode.PIGGYBACK, cfg))
        assertTrue(CarryManager.canCarrierUseShield(CarryMode.PIGGYBACK, cfg))
        assertEquals(1.0, CarryManager.carriedTimerRateMultiplier(CarryMode.PIGGYBACK, cfg), 1e-6)

        // TimerModifierCalculator integrates carryTimerMultiplier cleanly
        val princessRate = TimerModifierCalculator.calculate(
            isBeingRevived = false,
            isStationary = false,
            hasFullStageHealth = false,
            hasFullFood = false,
            attributeResistance = 0.0,
            config = cfg,
            carryTimerMultiplier = 0.60
        )
        assertEquals(0.60, princessRate.tickRate, 1e-6)

        // Heavy damage drops carried target
        assertFalse(CarryManager.shouldDropOnCarrierDamage(5.5, cfg))
        assertTrue(CarryManager.shouldDropOnCarrierDamage(6.0, cfg))
        assertFalse(CarryManager.shouldDropOnCarrierDamage(99.0, cfg.copy(dropCarryOnHeavyDamageThreshold = 0.0)))
    }

    @Test
    fun `Escalating to SEVERE while in PIGGYBACK auto-switches to PRINCESS_CARRY or drops safely per config`() {
        val carrier = UUID.randomUUID()
        val carried = UUID.randomUUID()

        val manager1 = CarryManager()
        val autoSwitchCfg = ReviveConfigData.DEFAULT.copy(carryAutoSwitchToPrincessOnSevere = true)
        manager1.startCarry(carrier, carried, CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM, CarryMode.PIGGYBACK, 0L, autoSwitchCfg)

        val (outcome1, session1) = manager1.onCarriedEscalatedToSevere(carried, autoSwitchCfg)
        assertEquals(CarrySevereOutcome.SWITCHED_TO_PRINCESS, outcome1)
        assertNotNull(session1)
        assertEquals(CarryMode.PRINCESS_CARRY, session1!!.mode)
        assertEquals(CarryMode.PIGGYBACK, session1.previousMode)
        assertTrue(session1.isSwapping)

        // Tick swap animation to completion
        repeat(CarryManager.DEFAULT_SWAP_DURATION_TICKS + 2) { manager1.tickSwaps() }
        val completed = manager1.getByCarrier(carrier)!!
        assertFalse(completed.isSwapping)
        assertEquals(1.0, completed.swapProgress, 1e-6)

        // With auto-switch disabled -> drops safely
        val manager2 = CarryManager()
        val dropCfg = ReviveConfigData.DEFAULT.copy(carryAutoSwitchToPrincessOnSevere = false)
        manager2.startCarry(carrier, carried, CarryTargetKind.ONLINE_PLAYER, DownedStage.MEDIUM, CarryMode.PIGGYBACK, 0L, dropCfg)
        val (outcome2, _) = manager2.onCarriedEscalatedToSevere(carried, dropCfg)
        assertEquals(CarrySevereOutcome.DROPPED, outcome2)
        assertNull(manager2.getByCarrier(carrier))
    }

    @Test
    fun `Carry anchor smoothly moves between chest in front and back behind carrier`() {
        val manager = CarryManager()
        val cfg = ReviveConfigData.DEFAULT
        val carrier = UUID.randomUUID()
        val carried = UUID.randomUUID()

        val princess = manager.startCarry(carrier, carried, CarryTargetKind.ONLINE_PLAYER, DownedStage.LIGHT, CarryMode.PRINCESS_CARRY, 0L, cfg, instantPickup = true)!!
        // Carrier yaw = 0° (facing +Z in Minecraft)
        val frontAnchor = CarryManager.computeCarriedAnchor(0.0, 64.0, 0.0, 0.0, princess.mode, princess.previousMode, princess.swapProgress)
        assertTrue(frontAnchor.z > 0.35, "PRINCESS_CARRY anchor should sit in front of carrier (+Z)")

        val swapping = manager.requestSwapMode(carrier, DownedStage.LIGHT, cfg)!!
        repeat(CarryManager.DEFAULT_SWAP_DURATION_TICKS + 2) { manager.tickSwaps() }
        val piggyback = manager.getByCarrier(carrier)!!
        assertEquals(CarryMode.PIGGYBACK, piggyback.mode)
        val backAnchor = CarryManager.computeCarriedAnchor(0.0, 64.0, 0.0, 0.0, piggyback.mode, piggyback.previousMode, piggyback.swapProgress)
        assertTrue(backAnchor.z < -0.35, "PIGGYBACK anchor should sit behind carrier (-Z)")
        assertTrue(swapping.isSwapping)
    }

    @Test
    fun `Native corpse disables automatically when external corpse mod is loaded unless override is disabled`() {
        val defaultCfg = ReviveConfigData.DEFAULT
        assertTrue(CorpseDecompositionCalculator.isNativeCorpseActive(defaultCfg, externalCorpseModLoaded = false))
        assertFalse(CorpseDecompositionCalculator.isNativeCorpseActive(defaultCfg, externalCorpseModLoaded = true))

        val forceCfg = defaultCfg.copy(disableNativeCorpseIfCorpseModLoaded = false)
        assertTrue(CorpseDecompositionCalculator.isNativeCorpseActive(forceCfg, externalCorpseModLoaded = true))

        val disabledCfg = defaultCfg.copy(enableNativeCorpse = false)
        assertFalse(CorpseDecompositionCalculator.isNativeCorpseActive(disabledCfg, externalCorpseModLoaded = false))
    }

    @Test
    fun `Corpse decomposition resolves 5 discrete stages and monotonic deterministic pixel erosion`() {
        val cfg = ReviveConfigData.DEFAULT.copy(corpseFullDecompositionMinutes = 20) // 24000 ticks
        val fullTicks = 20L * 60L * 20L

        assertEquals(DecompositionStage.FRESH, CorpseDecompositionCalculator.resolveStage(0L, cfg))
        assertEquals(DecompositionStage.EARLY, CorpseDecompositionCalculator.resolveStage(fullTicks / 4, cfg))
        assertEquals(DecompositionStage.ADVANCED, CorpseDecompositionCalculator.resolveStage(fullTicks / 2, cfg))
        assertEquals(DecompositionStage.DECAYED, CorpseDecompositionCalculator.resolveStage((fullTicks * 3) / 4, cfg))
        assertEquals(DecompositionStage.SKELETON, CorpseDecompositionCalculator.resolveStage(fullTicks, cfg))

        // Erosion count increases monotonically across stages and is deterministic for the same seed
        fun countEroded(stage: DecompositionStage): Int {
            var count = 0
            for (y in 0 until 64) {
                for (x in 0 until 64) {
                    if (CorpseDecompositionCalculator.shouldErodeSkinPixel(x, y, stage, seed = 42L)) {
                        count++
                    }
                }
            }
            return count
        }

        val c0 = countEroded(DecompositionStage.FRESH)
        val c1 = countEroded(DecompositionStage.EARLY)
        val c2 = countEroded(DecompositionStage.ADVANCED)
        val c3 = countEroded(DecompositionStage.DECAYED)
        val c4 = countEroded(DecompositionStage.SKELETON)

        assertEquals(0, c0)
        assertTrue(c1 in 400..1800, "25% erosion should open organic patches (got $c1)")
        assertTrue(c2 > c1)
        assertTrue(c3 > c2)
        assertEquals(64 * 64, c4)
        assertEquals(c2, countEroded(DecompositionStage.ADVANCED))
    }

    @Test
    fun `Corpse despawn rules respect empty despawn toggle and zero infinite despawn minutes`() {
        val cfg = ReviveConfigData.DEFAULT.copy(corpseDespawnMinutes = 60, corpseDespawnWhenEmpty = true)
        assertTrue(CorpseDecompositionCalculator.shouldDespawn(100L, isEmpty = true, config = cfg))
        assertFalse(CorpseDecompositionCalculator.shouldDespawn(100L, isEmpty = false, config = cfg))
        assertTrue(CorpseDecompositionCalculator.shouldDespawn(60L * 60L * 20L, isEmpty = false, config = cfg))

        val neverExpireCfg = cfg.copy(corpseDespawnMinutes = 0, corpseDespawnWhenEmpty = false)
        assertFalse(CorpseDecompositionCalculator.shouldDespawn(10_000_000L, isEmpty = true, config = neverExpireCfg))
    }

    @Test
    fun `Articulated carry and corpse poses produce valid finite joints without breathing on corpses`() {
        val carrierPrincess = ArticulatedPoseSynthesizer.calculateCarrierPose(CarryMode.PRINCESS_CARRY, walkDistance = 2.0f, moveSpeed = 0.8f)
        val carrierPiggy = ArticulatedPoseSynthesizer.calculateCarrierPose(CarryMode.PIGGYBACK, walkDistance = 2.0f, moveSpeed = 0.6f)
        val carriedPrincess = ArticulatedPoseSynthesizer.calculateCarriedPose(CarryMode.PRINCESS_CARRY, stage = DownedStage.SEVERE, isCorpse = false, carrierYawDegrees = 45f)
        val carriedPiggy = ArticulatedPoseSynthesizer.calculateCarriedPose(CarryMode.PIGGYBACK, stage = DownedStage.LIGHT, isCorpse = false, carrierYawDegrees = 45f)
        val corpseSupine = ArticulatedPoseSynthesizer.calculateCorpsePose(DownedPosture.SUPINE, 90f)
        val corpseProne = ArticulatedPoseSynthesizer.calculateCorpsePose(DownedPosture.PRONE, 90f)

        assertTrue(carrierPrincess.rightArm.lowerBend > 0.8f)
        assertTrue(carrierPiggy.torso.pitch > 0.15f)
        assertEquals(-ArticulatedPoseSynthesizer.HALF_PI, carriedPrincess.bodyPitch, 1e-4f)
        assertEquals(0f, carriedPiggy.bodyPitch, 1e-4f)
        assertEquals(0f, corpseSupine.torso.spineBend, 1e-5f)
        assertEquals(-ArticulatedPoseSynthesizer.HALF_PI, corpseProne.bodyPitch, 1e-4f)
    }
}
