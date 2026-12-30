package org.ian.revivemod.common

import org.ian.revivemod.common.config.ReviveConfigData
import org.ian.revivemod.common.corpse.CorpseLifecycleManager
import org.ian.revivemod.common.corpse.CorpseMetadataRecord
import org.ian.revivemod.common.corpse.CorpseRegistryManager
import org.ian.revivemod.common.corpse.CorpseSlotCategory
import org.ian.revivemod.common.corpse.CorpseStructuredLayout
import org.ian.revivemod.common.corpse.ResurrectionInventoryMerger
import org.ian.revivemod.common.corpse.StoredCorpseItem
import org.ian.revivemod.common.forensics.AutopsyDegradationTier
import org.ian.revivemod.common.forensics.AutopsyReportBuilder
import org.ian.revivemod.common.forensics.ChatAudience
import org.ian.revivemod.common.forensics.CommonForensicsRegistry
import org.ian.revivemod.common.forensics.EmbeddedProjectile
import org.ian.revivemod.common.forensics.ForensicDetailLevel
import org.ian.revivemod.common.forensics.ForensicEventRecord
import org.ian.revivemod.common.forensics.ForensicWeaponClass
import org.ian.revivemod.common.model.DownedIncidentLog
import org.ian.revivemod.common.model.DownedStage
import org.ian.revivemod.common.model.PlayerReviveState
import org.ian.revivemod.common.state.DownedStateMachine
import org.ian.revivemod.common.trauma.BodyRegion
import org.junit.jupiter.api.Assertions.assertEquals
import org.junit.jupiter.api.Assertions.assertFalse
import org.junit.jupiter.api.Assertions.assertNull
import org.junit.jupiter.api.Assertions.assertTrue
import org.junit.jupiter.api.Test
import java.util.UUID

class Phase595Test {

    @Test
    fun `autopsy report preserves full details at 0-49 percent and masks player names in FORENSIC_ANONYMOUS`() {
        val events = listOf(
            ForensicEventRecord(
                stageKey = "downed",
                actorName = "Steve",
                actorIsPlayer = true,
                weaponClass = ForensicWeaponClass.TOXIC_POISON,
                bodyRegion = BodyRegion.TORSO
            ),
            ForensicEventRecord(
                stageKey = "death",
                actorName = "Alex",
                actorIsPlayer = true,
                weaponClass = ForensicWeaponClass.BLADED_SWORD,
                bodyRegion = BodyRegion.TORSO
            )
        )

        val fullReport = AutopsyReportBuilder.build(
            events = events,
            fallbackPrimaryWeapon = ForensicWeaponClass.BLADED_SWORD,
            fallbackIncidentLog = DownedIncidentLog(downedBy = "Steve", killedBy = "Alex"),
            decompositionProgress = 0.20,
            detailLevel = ForensicDetailLevel.FULL,
            embeddedArrows = emptyList()
        )
        assertEquals(AutopsyDegradationTier.INTACT, fullReport.degradationTier)
        assertFalse(fullReport.primaryInconclusive)
        assertEquals("Alex", fullReport.killerDisplay)
        assertEquals(ForensicWeaponClass.BLADED_SWORD, fullReport.primaryWeaponClass)
        assertEquals(2, fullReport.timeline.size)
        assertFalse(fullReport.timeline[0].inconclusive)
        assertEquals("Steve", fullReport.timeline[0].actorDisplay)

        val anonReport = AutopsyReportBuilder.build(
            events = events,
            fallbackPrimaryWeapon = ForensicWeaponClass.BLADED_SWORD,
            fallbackIncidentLog = DownedIncidentLog(downedBy = "Steve", killedBy = "Alex"),
            decompositionProgress = 0.20,
            detailLevel = ForensicDetailLevel.FORENSIC_ANONYMOUS,
            embeddedArrows = emptyList()
        )
        assertEquals("?", anonReport.killerDisplay)
        assertEquals("?", anonReport.timeline[0].actorDisplay)
        assertEquals(ForensicWeaponClass.TOXIC_POISON, anonReport.timeline[0].weaponClass)

        // Non-player actors (e.g. Creeper) are preserved while player actors are masked with "?"
        assertEquals(
            "Creeper",
            AutopsyReportBuilder.formatActorForDetailLevel("Creeper", actorIsPlayer = false, ForensicDetailLevel.FORENSIC_ANONYMOUS)
        )
        assertNull(
            AutopsyReportBuilder.formatActorForDetailLevel("Alex", actorIsPlayer = true, ForensicDetailLevel.NONE)
        )

        val hiddenReport = AutopsyReportBuilder.build(
            events = events,
            detailLevel = ForensicDetailLevel.NONE
        )
        assertFalse(hiddenReport.visible)
    }

    @Test
    fun `autopsy report degrades soft tissue at 60 percent and keeps only skeletal evidence at 90 percent`() {
        val softEvent = ForensicEventRecord(
            stageKey = "downed",
            actorName = "Witch",
            actorIsPlayer = false,
            weaponClass = ForensicWeaponClass.TOXIC_POISON,
            bodyRegion = BodyRegion.TORSO
        )
        val swordEvent = ForensicEventRecord(
            stageKey = "medium",
            actorName = "Bandit",
            actorIsPlayer = true,
            weaponClass = ForensicWeaponClass.BLADED_SWORD,
            bodyRegion = BodyRegion.TORSO
        )
        val blastEvent = ForensicEventRecord(
            stageKey = "death",
            actorName = "Creeper",
            actorIsPlayer = false,
            weaponClass = ForensicWeaponClass.EXPLOSIVE_BLAST,
            bodyRegion = BodyRegion.HEAD
        )

        // 60% Moderate decay: soft tissue (poison) becomes inconclusive, sword & blast remain readable
        val moderate = AutopsyReportBuilder.build(
            events = listOf(softEvent, swordEvent, blastEvent),
            fallbackPrimaryWeapon = ForensicWeaponClass.EXPLOSIVE_BLAST,
            decompositionProgress = 0.60,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertEquals(AutopsyDegradationTier.MODERATELY_DEGRADED, moderate.degradationTier)
        assertTrue(moderate.timeline[0].inconclusive) // TOXIC_POISON degraded
        assertFalse(moderate.timeline[1].inconclusive) // BLADED_SWORD still readable
        assertFalse(moderate.timeline[2].inconclusive) // EXPLOSIVE_BLAST still readable

        // 90% Skeleton: ONLY skeletal evidence (blast/blunt/fall/piercing/axe) remains; sword & poison are inconclusive!
        val skeletal = AutopsyReportBuilder.build(
            events = listOf(softEvent, swordEvent, blastEvent),
            fallbackPrimaryWeapon = ForensicWeaponClass.EXPLOSIVE_BLAST,
            decompositionProgress = 0.90,
            detailLevel = ForensicDetailLevel.FULL,
            embeddedArrows = listOf(EmbeddedProjectile(BodyRegion.TORSO, 0f, 0f, 0f, 10f, 20f))
        )
        assertEquals(AutopsyDegradationTier.SKELETAL_ONLY, skeletal.degradationTier)
        assertTrue(skeletal.timeline[0].inconclusive) // TOXIC_POISON gone
        assertTrue(skeletal.timeline[1].inconclusive) // BLADED_SWORD soft-tissue slash gone
        assertFalse(skeletal.timeline[2].inconclusive) // EXPLOSIVE_BLAST bone fractures remain!
        assertFalse(skeletal.primaryInconclusive)
        assertEquals(1, skeletal.embeddedArrowCount)

        // Pure poison skeleton has inconclusive primary cause!
        val poisonSkeleton = AutopsyReportBuilder.build(
            events = listOf(softEvent),
            fallbackPrimaryWeapon = ForensicWeaponClass.TOXIC_POISON,
            decompositionProgress = 0.88,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertTrue(poisonSkeleton.primaryInconclusive)
        assertEquals(ForensicWeaponClass.UNKNOWN, poisonSkeleton.primaryWeaponClass)
    }

    @Test
    fun `chat audience gating and custom forensics registry behave deterministically`() {
        assertTrue(ChatAudience.ALL.allows(isAdmin = false))
        assertTrue(ChatAudience.ALL.allows(isAdmin = true))
        assertFalse(ChatAudience.ADMINS_ONLY.allows(isAdmin = false))
        assertTrue(ChatAudience.ADMINS_ONLY.allows(isAdmin = true))
        assertFalse(ChatAudience.NONE.allows(isAdmin = true))

        CommonForensicsRegistry.clearContributors()
        CommonForensicsRegistry.registerContributor { _, decomp, _ ->
            if (decomp < 0.75) listOf("Trace of Crimson Mana") else emptyList()
        }
        val reportFresh = AutopsyReportBuilder.build(
            events = emptyList(),
            fallbackPrimaryWeapon = ForensicWeaponClass.MAGIC_ARCANE,
            decompositionProgress = 0.15,
            detailLevel = ForensicDetailLevel.FULL
        )
        assertEquals(listOf("Trace of Crimson Mana"), reportFresh.extraEvidence)
        CommonForensicsRegistry.clearContributors()
    }

    @Test
    fun `corpse lifecycle allows empty corpses, enforces maxEmptyCorpsesPerPlayer, and gates resurrection at 75 percent`() {
        val config = ReviveConfigData.DEFAULT.copy(
            enableNativeCorpse = true,
            maxEmptyCorpsesPerPlayer = 2,
            corpseDuplicateItemThreshold = 5,
            maxResurrectDecomposition = 0.75
        )
        assertTrue(CorpseLifecycleManager.shouldAllowEmptyCorpseSpawn(config))
        assertFalse(CorpseLifecycleManager.shouldAllowEmptyCorpseSpawn(config.copy(enableNativeCorpse = false)))

        assertTrue(CorpseLifecycleManager.canResurrectAtDecomposition(0.0, config))
        assertTrue(CorpseLifecycleManager.canResurrectAtDecomposition(0.74, config))
        assertFalse(CorpseLifecycleManager.canResurrectAtDecomposition(0.75, config))
        assertFalse(CorpseLifecycleManager.canResurrectAtDecomposition(0.95, config))

        val manager = CorpseRegistryManager()
        val owner = UUID.randomUUID()
        val c1 = UUID.randomUUID()
        val c2 = UUID.randomUUID()
        val c3 = UUID.randomUUID()

        val p1 = manager.registerCorpseAndEvaluateCleanup(
            CorpseMetadataRecord(c1, owner, 100L, "minecraft:overworld", 0.0, 64.0, 0.0, hasItems = false),
            config
        )
        val p2 = manager.registerCorpseAndEvaluateCleanup(
            CorpseMetadataRecord(c2, owner, 200L, "minecraft:overworld", 0.0, 64.0, 0.0, hasItems = false),
            config
        )
        assertFalse(p1.hasAny)
        assertFalse(p2.hasAny)

        // 3rd empty corpse exceeds cap of 2 -> oldest (c1) scheduled for dust dissolution without item drop!
        val p3 = manager.registerCorpseAndEvaluateCleanup(
            CorpseMetadataRecord(c3, owner, 300L, "minecraft:overworld", 0.0, 64.0, 0.0, hasItems = false),
            config
        )
        assertEquals(listOf(c1), p3.removeWithoutDrop)
        assertTrue(p3.removeAndDropItems.isEmpty())

        // Duplicate dominant item >= 5 -> oldest matching corpse removed WITH item drop
        val dupMgr = CorpseRegistryManager()
        val ids = List(5) { UUID.randomUUID() }
        for (i in 0..3) {
            val plan = dupMgr.registerCorpseAndEvaluateCleanup(
                CorpseMetadataRecord(
                    corpseUuid = ids[i],
                    ownerUuid = owner,
                    createdAtTick = (i + 1) * 100L,
                    dimensionId = "minecraft:overworld",
                    x = 0.0, y = 64.0, z = 0.0,
                    hasItems = true,
                    dominantItemSignature = "minecraft:dirt"
                ),
                config
            )
            assertFalse(plan.hasAny)
        }
        val fifthPlan = dupMgr.registerCorpseAndEvaluateCleanup(
            CorpseMetadataRecord(
                corpseUuid = ids[4],
                ownerUuid = owner,
                createdAtTick = 500L,
                dimensionId = "minecraft:overworld",
                x = 0.0, y = 64.0, z = 0.0,
                hasItems = true,
                dominantItemSignature = "minecraft:dirt"
            ),
            config,
            loadedCorpseUuids = ids.toSet()
        )
        assertEquals(listOf(ids[0]), fifthPlan.removeAndDropItems)
    }

    @Test
    fun `resurrection inventory merger restores exact slots and NEVER overwrites spectator items`() {
        val corpseItems = listOf(
            StoredCorpseItem(CorpseSlotCategory.ARMOR, 0, "diamond_helmet"),
            StoredCorpseItem(CorpseSlotCategory.ARMOR, 1, "diamond_chestplate"),
            StoredCorpseItem(CorpseSlotCategory.OFFHAND, 0, "totem"),
            StoredCorpseItem(CorpseSlotCategory.HOTBAR, 0, "netherite_sword"),
            StoredCorpseItem(CorpseSlotCategory.HOTBAR, 4, "golden_apple"),
            StoredCorpseItem(CorpseSlotCategory.MAIN_INVENTORY, 12, "torch_stack"),
            StoredCorpseItem(CorpseSlotCategory.CURIOS, 0, "ring_of_life", curiosSlotId = "ring"),
            StoredCorpseItem(CorpseSlotCategory.EXTRA, 0, "overflow_gem")
        )

        // Spectator player already holds an item in hotbar slot 0 AND wears chestplate slot 1!
        val plan = ResurrectionInventoryMerger.computeMergePlan(
            corpseItems = corpseItems,
            occupiedArmorIndices = setOf(1),
            offhandOccupied = false,
            occupiedHotbarIndices = setOf(0),
            occupiedMainIndices = emptySet(),
            isCuriosSlotFree = { id, idx -> id == "ring" && idx == 0 }
        )

        assertTrue(plan.groundDrops.isEmpty())
        val helmet = plan.placements.first { it.item == "diamond_helmet" }
        assertEquals(CorpseSlotCategory.ARMOR, helmet.targetCategory)
        assertEquals(0, helmet.targetIndex)
        assertFalse(helmet.relocatedFromOccupiedSlot)

        val offhand = plan.placements.first { it.item == "totem" }
        assertEquals(CorpseSlotCategory.OFFHAND, offhand.targetCategory)

        val ring = plan.placements.first { it.item == "ring_of_life" }
        assertEquals(CorpseSlotCategory.CURIOS, ring.targetCategory)
        assertEquals("ring", ring.curiosSlotId)
        assertEquals(0, ring.targetIndex)

        val apple = plan.placements.first { it.item == "golden_apple" }
        assertEquals(CorpseSlotCategory.HOTBAR, apple.targetCategory)
        assertEquals(4, apple.targetIndex)
        assertFalse(apple.relocatedFromOccupiedSlot)

        // Sword (wanted hotbar 0, OCCUPIED!) -> relocated, NEVER overwrites slot 0!
        val sword = plan.placements.first { it.item == "netherite_sword" }
        assertTrue(sword.relocatedFromOccupiedSlot)
        assertFalse(sword.targetCategory == CorpseSlotCategory.HOTBAR && sword.targetIndex == 0)

        // Chestplate (wanted armor 1, OCCUPIED!) -> relocated safely, NEVER overwrites armor 1!
        val chest = plan.placements.first { it.item == "diamond_chestplate" }
        assertTrue(chest.relocatedFromOccupiedSlot)
        assertFalse(chest.targetCategory == CorpseSlotCategory.ARMOR && chest.targetIndex == 1)

        assertTrue(plan.placements.none { it.targetCategory == CorpseSlotCategory.HOTBAR && it.targetIndex == 0 })
        assertTrue(plan.placements.none { it.targetCategory == CorpseSlotCategory.ARMOR && it.targetIndex == 1 })
        assertEquals(3, plan.relocatedCount)
    }

    @Test
    fun `resurrection merger drops overflow safely on ground when spectator inventory is completely full`() {
        val allHotbar = (0 until CorpseStructuredLayout.HOTBAR_COUNT).toSet()
        val allMain = (0 until CorpseStructuredLayout.MAIN_COUNT).toSet()
        val plan = ResurrectionInventoryMerger.computeMergePlan(
            corpseItems = listOf(
                StoredCorpseItem(CorpseSlotCategory.HOTBAR, 0, "sword"),
                StoredCorpseItem(CorpseSlotCategory.MAIN_INVENTORY, 5, "pickaxe")
            ),
            occupiedHotbarIndices = allHotbar,
            occupiedMainIndices = allMain
        )
        assertTrue(plan.placements.isEmpty())
        assertEquals(listOf("sword", "pickaxe"), plan.groundDrops)
    }

    @Test
    fun `embedded projectiles are capped at 6 and cleared cleanly on revive`() {
        var state = PlayerReviveState.initial().copy(stage = DownedStage.LIGHT)
        for (i in 1..10) {
            state = state.addEmbeddedProjectile(
                EmbeddedProjectile(BodyRegion.TORSO, i * 0.01f, 0f, 0f, 15f, i * 10f)
            )
        }
        assertEquals(EmbeddedProjectile.MAX_EMBEDDED_PER_BODY, state.embeddedProjectiles.size)

        val revived = DownedStateMachine.revive(state, currentTick = 500L, config = ReviveConfigData.DEFAULT)
        assertTrue(revived.state.embeddedProjectiles.isEmpty())
        assertTrue(revived.state.forensicEvents.isEmpty())
    }
}
