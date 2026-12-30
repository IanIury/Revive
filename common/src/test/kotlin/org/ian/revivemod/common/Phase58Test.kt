package org.ian.revivemod.common

import org.ian.revivemod.common.animation.rig.ArticulatedPoseSynthesizer
import org.ian.revivemod.common.carry.CarryManager
import org.ian.revivemod.common.carry.CarryMode
import org.ian.revivemod.common.carry.CarryWeightAndThrowCalculator
import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.corpse.CorpseMetadataRecord
import org.ian.revivemod.common.corpse.CorpseRegistryManager
import org.ian.revivemod.common.corpse.DecompositionStage
import org.ian.revivemod.common.math.Vec3d
import org.ian.revivemod.common.model.DownedPosture
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID
import kotlin.math.abs

class Phase58Test {

    @Test
    fun `Body weight, armor, Strength, and Weakness scale carrier speed and throw impulse`() {
        val cfg = ReviveConfigData.DEFAULT

        // Armor adds weight when enabled
        val bareWeight = CarryWeightAndThrowCalculator.computeEffectiveWeight(1.0, 0.0, cfg)
        val fullArmorWeight = CarryWeightAndThrowCalculator.computeEffectiveWeight(1.0, 20.0, cfg)
        assertEquals(1.0, bareWeight, 1e-6)
        assertEquals(1.5, fullArmorWeight, 1e-6)
        assertEquals(1.0, CarryWeightAndThrowCalculator.computeEffectiveWeight(1.0, 20.0, cfg.copy(armorAddsCarryWeight = false)), 1e-6)

        // Heavy body slows carrier; Strength reduces weight penalty; Weakness worsens it
        val normalSpd = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(CarryMode.PRINCESS_CARRY, 1.0, 0, 0, false, cfg)
        val heavySpd = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(CarryMode.PRINCESS_CARRY, 2.5, 0, 0, false, cfg)
        val heavyWithStr = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(CarryMode.PRINCESS_CARRY, 2.5, 2, 0, false, cfg)
        val heavyWithWeak = CarryWeightAndThrowCalculator.computeCarrierSpeedMultiplier(CarryMode.PRINCESS_CARRY, 2.5, 0, 1, false, cfg)

        assertTrue(heavySpd < normalSpd, "Heavy body must slow carrier")
        assertTrue(heavyWithStr > heavySpd, "Strength must offset heavy carry weight")
        assertTrue(heavyWithWeak < heavySpd, "Weakness must worsen carry speed penalty")

        // Throw velocity scales with charge, inversely with weight, boosted by Strength and reduced by Weakness
        val look = Vec3d(0.0, 0.25, 1.0)
        val lowCharge = CarryWeightAndThrowCalculator.computeThrowVelocity(look, 0.1, 1.0, 0, 0, cfg)
        val fullCharge = CarryWeightAndThrowCalculator.computeThrowVelocity(look, 1.0, 1.0, 0, 0, cfg)
        val fullHeavy = CarryWeightAndThrowCalculator.computeThrowVelocity(look, 1.0, 2.5, 0, 0, cfg)
        val fullStr = CarryWeightAndThrowCalculator.computeThrowVelocity(look, 1.0, 1.0, 2, 0, cfg)
        val fullWeak = CarryWeightAndThrowCalculator.computeThrowVelocity(look, 1.0, 1.0, 0, 1, cfg)

        assertTrue(fullCharge.z > lowCharge.z && fullCharge.y > lowCharge.y)
        assertTrue(fullHeavy.z < fullCharge.z, "Heavier body should fly shorter distance")
        assertTrue(fullStr.z > fullCharge.z, "Strength should increase throw impulse")
        assertTrue(fullWeak.z < fullCharge.z, "Weakness should decrease throw impulse")
    }

    @Test
    fun `CorpseLifecycleManager decomposes over MC days and keeps bodies with items indefinitely by default`() {
        val cfg = ReviveConfigData.DEFAULT // 3.0 days full decomp, +2.0 days after skeleton when empty, 0.0 for bodies with items
        val day = CorpseLifecycleManager.TICKS_PER_MC_DAY // 24,000 ticks

        // Corpses WITH items never despawn naturally by default
        assertFalse(CorpseLifecycleManager.shouldDespawn(ageTicks = 100L * day, hasItems = true, config = cfg))
        // When configured to 10 days, despawns at day 10
        assertTrue(CorpseLifecycleManager.shouldDespawn(ageTicks = 10L * day, hasItems = true, config = cfg.copy(corpseWithItemsDespawnDays = 10.0)))

        // Decomposition across 3.0 MC days (72,000 ticks)
        assertEquals(DecompositionStage.FRESH, CorpseLifecycleManager.resolveDecompositionStage(0L, cfg))
        assertEquals(DecompositionStage.EARLY, CorpseLifecycleManager.resolveDecompositionStage((0.75 * day).toLong(), cfg))
        assertEquals(DecompositionStage.ADVANCED, CorpseLifecycleManager.resolveDecompositionStage((1.5 * day).toLong(), cfg))
        assertEquals(DecompositionStage.DECAYED, CorpseLifecycleManager.resolveDecompositionStage((2.25 * day).toLong(), cfg))
        assertEquals(DecompositionStage.SKELETON, CorpseLifecycleManager.resolveDecompositionStage(3L * day, cfg))

        // Empty corpse stays through 3 days decomp + 2 days skeleton = 5 MC days total!
        assertFalse(CorpseLifecycleManager.shouldDespawn(ageTicks = 3L * day, hasItems = false, config = cfg))
        assertFalse(CorpseLifecycleManager.shouldDespawn(ageTicks = (4.9 * day).toLong(), hasItems = false, config = cfg))
        assertTrue(CorpseLifecycleManager.shouldDespawn(ageTicks = 5L * day, hasItems = false, config = cfg))
    }

    @Test
    fun `CorpseRegistryManager enforces maxEmptyCorpsesPerPlayer by removing oldest empty corpse`() {
        val registry = CorpseRegistryManager()
        val cfg = ReviveConfigData.DEFAULT.copy(maxEmptyCorpsesPerPlayer = 2)
        val owner = UUID.randomUUID()

        val c1 = UUID.randomUUID()
        val c2 = UUID.randomUUID()
        val c3 = UUID.randomUUID()

        val p1 = registry.registerCorpseAndEvaluateCleanup(CorpseMetadataRecord(c1, owner, 100L, "minecraft:overworld", 0.0, 64.0, 0.0, hasItems = false), cfg)
        val p2 = registry.registerCorpseAndEvaluateCleanup(CorpseMetadataRecord(c2, owner, 200L, "minecraft:overworld", 5.0, 64.0, 0.0, hasItems = false), cfg)
        assertFalse(p1.hasAny)
        assertFalse(p2.hasAny)

        // 3rd empty corpse exceeds limit of 2 -> oldest (c1) is marked for removal without dropping!
        val p3 = registry.registerCorpseAndEvaluateCleanup(CorpseMetadataRecord(c3, owner, 300L, "minecraft:overworld", 10.0, 64.0, 0.0, hasItems = false), cfg)
        assertEquals(listOf(c1), p3.removeWithoutDrop)
        assertTrue(p3.removeAndDropItems.isEmpty())
        assertTrue(registry.getRecord(c1)!!.markedForRemoval)
    }

    @Test
    fun `CorpseRegistryManager anti-spam triggers at 5 duplicate dominant item corpses and drops oldest items`() {
        val registry = CorpseRegistryManager()
        val cfg = ReviveConfigData.DEFAULT.copy(corpseDuplicateItemThreshold = 5, corpseDuplicateCheckGlobal = false)
        val owner = UUID.randomUUID()
        val loadedIds = mutableSetOf<UUID>()
        val ids = List(5) { UUID.randomUUID() }

        val sig = CorpseLifecycleManager.computeDominantItemSignature(mapOf("minecraft:dirt" to 1))
        assertEquals("minecraft:dirt", sig)

        for (i in 0 until 4) {
            val id = ids[i]
            loadedIds.add(id)
            val plan = registry.registerCorpseAndEvaluateCleanup(
                CorpseMetadataRecord(id, owner, 100L * (i + 1), "minecraft:overworld", i.toDouble(), 64.0, 0.0, hasItems = true, dominantItemSignature = sig),
                cfg,
                loadedIds
            )
            assertFalse(plan.hasAny, "Should not trigger cleanup below threshold 5")
        }

        // 5th dirt-spam corpse triggers cleanup of the oldest matching corpse (ids[0]) WITH item drop!
        loadedIds.add(ids[4])
        val plan5 = registry.registerCorpseAndEvaluateCleanup(
            CorpseMetadataRecord(ids[4], owner, 500L, "minecraft:overworld", 4.0, 64.0, 0.0, hasItems = true, dominantItemSignature = sig),
            cfg,
            loadedIds
        )
        assertEquals(listOf(ids[0]), plan5.removeAndDropItems)
        assertTrue(registry.getRecord(ids[0])!!.markedForRemoval)
        assertTrue(registry.getRecord(ids[0])!!.dropItemsOnRemoval)
    }

    @Test
    fun `PRINCESS_CARRY lowers carrier arms below face and CORPSE_LIMP lies flat without raised limbs`() {
        val carrierPose = ArticulatedPoseSynthesizer.calculateCarrierPose(CarryMode.PRINCESS_CARRY)
        // Arms lowered to chest/waist (NOT up in front of face!) with ~90 deg bent elbows
        assertTrue(carrierPose.rightArm.upper.xRot > -0.50f, "Upper arm should be lowered to chest/waist height")
        assertTrue(carrierPose.rightArm.lowerBend in 1.40f..1.70f, "Elbow should bend ~85-95 deg horizontally forward")
        val offset = CarryManager.computeCoupledLocalOffset(CarryMode.PRINCESS_CARRY)
        assertTrue(offset.up >= 0.95, "Carried body should rest elevated on top of carrier's forearms")

        // CORPSE_LIMP SUPINE & PRONE: flat arms and flat legs with zero raised knees
        val corpseSupine = ArticulatedPoseSynthesizer.calculateCorpsePose(DownedPosture.SUPINE, 0f)
        assertTrue(abs(corpseSupine.rightArm.upper.xRot) < 0.15f, "Corpse right arm must rest flat, not raised")
        assertTrue(corpseSupine.leftLeg.lowerBend < 0.15f && corpseSupine.rightLeg.lowerBend < 0.15f, "Corpse knees must rest flat")

        val corpseProne = ArticulatedPoseSynthesizer.calculateCorpsePose(DownedPosture.PRONE, 0f)
        assertTrue(corpseProne.leftLeg.lowerBend < 0.15f && corpseProne.rightLeg.lowerBend < 0.15f)
    }
}
