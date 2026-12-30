package org.ian.revivemod.neoforge.item

import net.minecraft.world.item.CreativeModeTabs
import net.minecraft.world.item.Rarity
import net.neoforged.fml.ModList
import net.neoforged.neoforge.event.BuildCreativeModeTabContentsEvent
import net.neoforged.neoforge.registries.DeferredItem
import net.neoforged.neoforge.registries.DeferredRegister
import org.ian.revivemod.common.config.ArtifactsMode
import org.ian.revivemod.neoforge.ReviveMod
import org.ian.revivemod.neoforge.attribute.ReviveAttributes
import org.ian.revivemod.neoforge.config.ReviveServerConfig

/**
 * Registers ReviveMod items:
 * - First Aid Manual (`revivemod:medical_manual`)
 * - Emergency Distress Flare (`revivemod:distress_flare`, usable while downed in LIGHT/MEDIUM)
 * - 5 Optional Curios Attribute Artifacts (shown in creative tabs only when Curios is loaded or `ALWAYS_ENABLED`)
 */
object ReviveItems {
    val REGISTRY: DeferredRegister.Items = DeferredRegister.createItems(ReviveMod.ID)

    val MEDICAL_MANUAL: DeferredItem<MedicalManualItem> = REGISTRY.registerItem("medical_manual") { props ->
        MedicalManualItem(props.stacksTo(1))
    }

    val DISTRESS_FLARE: DeferredItem<DistressFlareItem> = REGISTRY.registerItem("distress_flare") { props ->
        DistressFlareItem(props.stacksTo(16).rarity(Rarity.UNCOMMON))
    }

    val LIFE_VEST: DeferredItem<LifeVestItem> = REGISTRY.registerItem("life_vest") { props ->
        LifeVestItem(props.stacksTo(1).rarity(Rarity.UNCOMMON))
    }

    val DOG_TAG: DeferredItem<DogTagItem> = REGISTRY.registerItem("dog_tag") { props ->
        DogTagItem(props.stacksTo(1).rarity(Rarity.COMMON))
    }

    val RESCUE_HARNESS: DeferredItem<RescueHarnessItem> = REGISTRY.registerItem("rescue_harness") { props ->
        RescueHarnessItem(props.stacksTo(1).rarity(Rarity.UNCOMMON))
    }

    val RP_SCENE_CLIPBOARD: DeferredItem<RpSceneClipboardItem> = REGISTRY.registerItem("rp_scene_clipboard") { props ->
        RpSceneClipboardItem(props.stacksTo(1).rarity(Rarity.EPIC))
    }

    val STASIS_HOURGLASS: DeferredItem<ReviveArtifactItem> = REGISTRY.registerItem("stasis_hourglass") { props ->
        ReviveArtifactItem(
            artifactId = "stasis_hourglass",
            preferredCurioSlot = "charm",
            bonuses = listOf(
                ArtifactAttributeBonus(ReviveAttributes.DOWNED_TIMER_RESISTANCE, 0.20)
            ),
            properties = props.stacksTo(1).rarity(Rarity.RARE)
        )
    }

    val LAST_BREATH_CHARM: DeferredItem<ReviveArtifactItem> = REGISTRY.registerItem("last_breath_charm") { props ->
        ReviveArtifactItem(
            artifactId = "last_breath_charm",
            preferredCurioSlot = "charm",
            bonuses = listOf(
                ArtifactAttributeBonus(ReviveAttributes.DOWNED_DURATION_MULTIPLIER, 0.25),
                ArtifactAttributeBonus(ReviveAttributes.DOWNED_HEALTH_BONUS, 4.0)
            ),
            properties = props.stacksTo(1).rarity(Rarity.RARE)
        )
    }

    val MEDIC_INSIGNIA: DeferredItem<ReviveArtifactItem> = REGISTRY.registerItem("medic_insignia") { props ->
        ReviveArtifactItem(
            artifactId = "medic_insignia",
            preferredCurioSlot = "charm",
            bonuses = listOf(
                ArtifactAttributeBonus(ReviveAttributes.REVIVE_SPEED_MULTIPLIER, 0.30),
                ArtifactAttributeBonus(ReviveAttributes.TREATMENT_EFFICACY_MULTIPLIER, 0.25)
            ),
            properties = props.stacksTo(1).rarity(Rarity.RARE)
        )
    }

    val WILLPOWER_TALISMAN: DeferredItem<ReviveArtifactItem> = REGISTRY.registerItem("willpower_talisman") { props ->
        ReviveArtifactItem(
            artifactId = "willpower_talisman",
            preferredCurioSlot = "charm",
            bonuses = listOf(
                ArtifactAttributeBonus(ReviveAttributes.SELF_REVIVE_WINDOW_BONUS, 0.25),
                ArtifactAttributeBonus(ReviveAttributes.TRAUMA_RESISTANCE, 0.15)
            ),
            properties = props.stacksTo(1).rarity(Rarity.RARE)
        )
    }

    val TACTICAL_BRACERS: DeferredItem<ReviveArtifactItem> = REGISTRY.registerItem("tactical_bracers") { props ->
        ReviveArtifactItem(
            artifactId = "tactical_bracers",
            preferredCurioSlot = "bracelet",
            bonuses = listOf(
                ArtifactAttributeBonus(ReviveAttributes.DOWNED_CRAWL_SPEED_MULTIPLIER, 0.30),
                ArtifactAttributeBonus(ReviveAttributes.DOWNED_CLIMB_SPEED_MULTIPLIER, 0.35)
            ),
            properties = props.stacksTo(1).rarity(Rarity.RARE)
        )
    }

    val ALL_ARTIFACTS: List<ReviveArtifactItem>
        get() = listOf(
            STASIS_HOURGLASS.get(),
            LAST_BREATH_CHARM.get(),
            MEDIC_INSIGNIA.get(),
            WILLPOWER_TALISMAN.get(),
            TACTICAL_BRACERS.get()
        )

    fun onBuildCreativeTab(event: BuildCreativeModeTabContentsEvent) {
        if (event.tabKey == CreativeModeTabs.OP_BLOCKS) {
            event.accept(RP_SCENE_CLIPBOARD.get())
        }
        if (event.tabKey == CreativeModeTabs.TOOLS_AND_UTILITIES || event.tabKey == CreativeModeTabs.COMBAT) {
            event.accept(MEDICAL_MANUAL.get())
            event.accept(DISTRESS_FLARE.get())
            event.accept(LIFE_VEST.get())
            event.accept(DOG_TAG.get())
            event.accept(RESCUE_HARNESS.get())
            event.accept(RP_SCENE_CLIPBOARD.get())

            val mode = ReviveServerConfig.toConfigData().artifactsMode
            val curiosLoaded = ModList.get().isLoaded("curios")
            val showArtifacts = when (mode) {
                ArtifactsMode.CURIOS_ONLY -> curiosLoaded
                ArtifactsMode.ALWAYS_ENABLED -> true
                ArtifactsMode.DISABLED -> false
            }
            if (showArtifacts) {
                for (artifact in ALL_ARTIFACTS) {
                    event.accept(artifact)
                }
            }
        }
    }
}
